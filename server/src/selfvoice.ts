// The owner's own ElevenLabs voice recording (owner 2026-12-03: "ElevenLabs'teki ses klonunu Kaggle'a da kaydet, APEX'e de").
// The sample of the owner's cloned voice is copied once into APEX's private store (R2, `voice/self.bin`) and handed to
// dubbing jobs as their voice reference, so a Kaggle job still has the owner's voice when ElevenLabs credit runs out.
// Served to GitHub's runner at /dub/voice/<key>; the key is an HMAC of the server secret (no device token there).
import { createHmac } from "node:crypto";
import { blobStore } from "./blobstore.js";
import { log } from "./logger.js";

const API = () => (process.env.ELEVENLABS_BASE_URL || "https://api.elevenlabs.io").replace(/\/$/, "") + "/v1";
export const SELF_VOICE_BLOB = "voice/self.bin";
const REF_TEXT = "Merhaba, ben bu videoyu kendi sesimle yeniden seslendiriyorum. Bugün size kısa bir hikâye anlatacağım. " +
  "Sabah erkenden kalktım, kahvemi içtim ve işe koyuldum. Hayat bazen hızlı akar, bazen de durup düşünmek gerekir. " +
  "Önemli olan, her gün biraz daha iyisini yapmaya çalışmak ve sevdiklerimizle vakit geçirmektir.";
const META_BLOB = "voice/self.json";

export interface SelfVoiceMeta { voiceId: string; name: string; bytes: number; mimeType: string; savedAt: string }

export function selfVoiceKey(): string | null {
  const secret = process.env.APEX_TOKEN_SECRET?.trim() || process.env.APEX_ENROLLMENT_CODE?.trim();
  return secret ? createHmac("sha256", secret).update("apex-self-voice").digest("hex").slice(0, 32) : null;
}

export function pickOwnVoice(voices: any[], wanted = ""): any | undefined {
  if (wanted) return voices.find(v => v?.voice_id === wanted) || { voice_id: wanted, samples: [] };
  const cat = (v: any) => String(v?.category || "").toLowerCase();
  // The owner's own clone first; professional voices only when the owner made them (library voices like "Jessica" are not his).
  return voices.find(v => cat(v) === "cloned" && v?.is_owner !== false && !v?.sharing?.original_voice_id)
    || voices.find(v => cat(v) === "professional" && v?.is_owner === true);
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
  let samples: any[] = [];
  try { samples = ((await (await call(`/voices/${voice.voice_id}`)).json()) as any).samples || []; } catch { /* list below */ }
  if (!samples.length) samples = voice.samples || [];
  let audio: Buffer | null = null, mimeType = "audio/mpeg";
  for (const s of samples) {   // a listed sample can be gone on ElevenLabs' side ("does not exist")
    const r = await fetch(`${API()}/voices/${voice.voice_id}/samples/${s.sample_id}/audio`, { headers: { "xi-api-key": key } });
    if (!r.ok) continue;
    const b = Buffer.from(await r.arrayBuffer());
    if (b.length > 1024) { audio = b; mimeType = String(s.mime_type || "audio/mpeg"); break; }
  }
  if (!audio) {   // no downloadable recording: ~30 s of Turkish spoken by the cloned voice itself
    const r = await fetch(`${API()}/text-to-speech/${voice.voice_id}?output_format=mp3_44100_128`, {
      method: "POST", headers: { "xi-api-key": key, "content-type": "application/json" },
      body: JSON.stringify({ text: REF_TEXT, model_id: process.env.ELEVENLABS_TTS_MODEL || "eleven_multilingual_v2" }),
    });
    if (!r.ok) throw Object.assign(new Error(`ElevenLabs HTTP ${r.status}`), { code: "eleven_failed", status: 502 });
    audio = Buffer.from(await r.arrayBuffer()); mimeType = "audio/mpeg";
  }
  if (audio.length < 1024) throw Object.assign(new Error("ElevenLabs ses örneği boş."), { code: "eleven_no_sample", status: 502 });
  const meta: SelfVoiceMeta = { voiceId: voice.voice_id, name: String(voice.name || ""), bytes: audio.length,
    mimeType, savedAt: new Date().toISOString() };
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
