// The owner's own ElevenLabs voice recording (owner 2026-12-03: "ElevenLabs'teki ses klonunu Kaggle'a da kaydet, APEX'e de").
// The sample of the owner's cloned voice is copied once into APEX's private store (R2, `voice/self.bin`) and handed to
// dubbing jobs as their voice reference, so a Kaggle job still has the owner's voice when ElevenLabs credit runs out.
// Served to GitHub's runner at /dub/voice/<key>; the key is an HMAC of the server secret (no device token there).
import { createHmac } from "node:crypto";
import { blobStore } from "./blobstore.js";
import { log } from "./logger.js";

const API = () => (process.env.ELEVENLABS_BASE_URL || "https://api.elevenlabs.io").replace(/\/$/, "") + "/v1";
const OWN = new Set(["cloned", "professional", "generated"]);
export const SELF_VOICE_BLOB = "voice/self.bin";
const META_BLOB = "voice/self.json";

export interface SelfVoiceMeta { voiceId: string; name: string; bytes: number; mimeType: string; savedAt: string }

export function selfVoiceKey(): string | null {
  const secret = process.env.APEX_TOKEN_SECRET?.trim() || process.env.APEX_ENROLLMENT_CODE?.trim();
  return secret ? createHmac("sha256", secret).update("apex-self-voice").digest("hex").slice(0, 32) : null;
}

export function pickOwnVoice(voices: any[], wanted = ""): any | undefined {
  if (wanted) return voices.find(v => v?.voice_id === wanted) || { voice_id: wanted, samples: [] };
  return voices.find(v => OWN.has(String(v?.category || "").toLowerCase()));
}

export async function selfVoiceMeta(): Promise<SelfVoiceMeta | null> {
  const raw = await blobStore().get(META_BLOB);
  try { return raw ? JSON.parse(raw.toString("utf8")) : null; } catch { return null; }
}

export async function selfVoiceAudio(): Promise<Buffer | null> { return blobStore().get(SELF_VOICE_BLOB); }

/** Downloads the sample of the owner's own ElevenLabs voice and keeps it in the store. */
export async function syncSelfVoice(): Promise<SelfVoiceMeta> {
  const key = process.env.ELEVENLABS_API_KEY?.trim();
  if (!key) throw Object.assign(new Error("Sunucuda ELEVENLABS_API_KEY yok."), { code: "eleven_not_configured", status: 503 });
  const call = async (path: string) => {
    const r = await fetch(API() + path, { headers: { "xi-api-key": key } });
    if (!r.ok) throw Object.assign(new Error(`ElevenLabs HTTP ${r.status}`), { code: "eleven_failed", status: 502 });
    return r;
  };
  const voices = (await (await call("/voices")).json() as any).voices || [];
  const voice = pickOwnVoice(voices, process.env.ELEVENLABS_SELF_VOICE_ID?.trim() || "");
  if (!voice) throw Object.assign(new Error("ElevenLabs hesabında kendi sesin bulunamadı."), { code: "eleven_no_voice", status: 404 });
  let samples: any[] = voice.samples || [];
  if (!samples.length) samples = ((await (await call(`/voices/${voice.voice_id}`)).json()) as any).samples || [];
  if (!samples.length) throw Object.assign(new Error("ElevenLabs sesinin kayıt örneği yok."), { code: "eleven_no_sample", status: 404 });
  const s = samples[0];
  const audio = Buffer.from(await (await call(`/voices/${voice.voice_id}/samples/${s.sample_id}/audio`)).arrayBuffer());
  if (audio.length < 1024) throw Object.assign(new Error("ElevenLabs ses örneği boş."), { code: "eleven_no_sample", status: 502 });
  const meta: SelfVoiceMeta = { voiceId: voice.voice_id, name: String(voice.name || ""), bytes: audio.length,
    mimeType: String(s.mime_type || "audio/mpeg"), savedAt: new Date().toISOString() };
  await blobStore().put(SELF_VOICE_BLOB, audio, meta.mimeType);
  await blobStore().put(META_BLOB, Buffer.from(JSON.stringify(meta)), "application/json");
  log.info("selfvoice.saved", { voiceId: meta.voiceId, bytes: meta.bytes });
  return meta;
}

/** Saved recording, synced from ElevenLabs when it is missing. Never throws. */
export async function ensureSelfVoice(): Promise<SelfVoiceMeta | null> {
  try { return (await selfVoiceMeta()) || await syncSelfVoice(); }
  catch (e: any) { log.warn("selfvoice.unavailable", { code: e?.code || "error" }); return null; }
}
