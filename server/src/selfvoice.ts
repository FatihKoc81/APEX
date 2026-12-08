// The owner's own ElevenLabs voice recording (owner 2026-12-03: "ElevenLabs'teki ses klonunu Kaggle'a da kaydet, APEX'e de").
// The sample of the owner's cloned voice is copied once into APEX's private store (R2, `voice/self.bin`) and handed to
// dubbing jobs as their voice reference, so a Kaggle job still has the owner's voice when ElevenLabs credit runs out.
// Served to GitHub's runner at /dub/voice/<key>; the key is an HMAC of the server secret (no device token there).
import { createDecipheriv, createHash, createHmac, randomBytes } from "node:crypto";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { blobStore } from "./blobstore.js";
import { log } from "./logger.js";

const API = () => (process.env.ELEVENLABS_BASE_URL || "https://api.elevenlabs.io").replace(/\/$/, "") + "/v1";
export const SELF_VOICE_BLOB = "voice/self.bin";
const REF_TEXT = "Merhaba, ben bu videoyu kendi sesimle yeniden seslendiriyorum. Bugün size kısa bir hikâye anlatacağım. " +
  "Sabah erkenden kalktım, kahvemi içtim ve işe koyuldum. Hayat bazen hızlı akar, bazen de durup düşünmek gerekir. " +
  "Önemli olan, her gün biraz daha iyisini yapmaya çalışmak ve sevdiklerimizle vakit geçirmektir.";
const META_BLOB = "voice/self.json";

export interface SelfVoiceMeta { voiceId: string; name: string; bytes: number; mimeType: string; savedAt: string; source?: string; kaggleSaved?: string }

/** The owner's own recording (owner 2026-12-03, "Kullan işte bunu"): `assets/ses_klonu.enc`, AES-256-GCM
 * (nonce 12 | ciphertext | tag 16); the key `SES_KLONU_KEY` (hex) lives only in Render, the repo is public. */
export function ownerRecording(file = process.env.SES_KLONU_FILE || join(process.cwd(), "assets", "ses_klonu.enc")): Buffer | null {
  return decryptAsset(file);
}

/** The owner's face photo (owner 2026-12-03, "Yüzümü de ekle"): `assets/yuz.enc`, same key and format. */
export function ownerFace(file = process.env.YUZ_FILE || join(process.cwd(), "assets", "yuz.enc")): Buffer | null {
  return decryptAsset(file);
}

export function decryptAsset(file: string): Buffer | null {
  const hex = process.env.SES_KLONU_KEY?.trim();
  if (!hex || !existsSync(file)) return null;
  try {
    const raw = readFileSync(file);
    const d = createDecipheriv("aes-256-gcm", Buffer.from(hex, "hex"), raw.subarray(0, 12));
    d.setAuthTag(raw.subarray(raw.length - 16));
    return Buffer.concat([d.update(raw.subarray(12, raw.length - 16)), d.final()]);
  } catch (e: any) { log.warn("selfvoice.decrypt_failed", { error: String(e?.code || "error") }); return null; }
}

// Workflow inputs show in the public repo's Actions, so the runner gets a short-lived link, not a permanent one.
const links = new Map<string, { until: number; uses: number; kind: "voice" | "face" }>();
export function issueVoiceLink(base: string, ttlMs = 6 * 3600_000, uses = 3, kind: "voice" | "face" = "voice"): string {
  const id = randomBytes(16).toString("hex");
  links.set(id, { until: Date.now() + ttlMs, uses, kind });
  return `${base}/dub/${kind}/${id}`;
}
export function useVoiceLink(id: string, kind: "voice" | "face" = "voice"): boolean {
  if (kind === "voice" && id === selfVoiceKey()) return true;
  const l = links.get(id);
  if (!l || l.kind !== kind || l.until < Date.now() || l.uses <= 0) { if (l && l.kind === kind) links.delete(id); return false; }
  l.uses -= 1;
  return true;
}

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

async function storeOwnerRecording(audio: Buffer, old: SelfVoiceMeta | null, source: string): Promise<SelfVoiceMeta> {
  const meta: SelfVoiceMeta = { voiceId: old?.voiceId || "", name: "Sahibin kaydı", bytes: audio.length, mimeType: "audio/mpeg",
    savedAt: new Date().toISOString(), source };
  await blobStore().put(SELF_VOICE_BLOB, audio, meta.mimeType);
  await blobStore().put(META_BLOB, Buffer.from(JSON.stringify(meta)), "application/json");
  log.info("selfvoice.saved", { source: "owner-file", bytes: audio.length });
  return meta;
}

export async function saveSelfVoiceMeta(meta: SelfVoiceMeta) {
  await blobStore().put(META_BLOB, Buffer.from(JSON.stringify(meta)), "application/json");
}

/** Saved recording: the owner's own file first, else synced from ElevenLabs when missing. Never throws. */
export async function ensureSelfVoice(): Promise<SelfVoiceMeta | null> {
  try {
    const meta = await selfVoiceMeta();
    const own = ownerRecording();
    if (own) {
      const source = "owner-file:" + createHash("sha256").update(own).digest("hex").slice(0, 16);
      return meta?.source === source ? meta : await storeOwnerRecording(own, meta, source);
    }
    return meta || await syncSelfVoice();
  }
  catch (e: any) { log.warn("selfvoice.unavailable", { code: e?.code || "error" }); return null; }
}

/** Dispatches ses-klonu-kaggle.yml with a short-lived link once per recording (meta.kaggleSaved). Never throws. */
export async function saveSelfVoiceToKaggle(): Promise<boolean> {
  try {
    const meta = await ensureSelfVoice();
    const base = (process.env.RENDER_EXTERNAL_URL || "").replace(/\/+$/, "");
    if (!meta || !base.startsWith("https://")) return false;
    const { gh, ghJson } = await import("./dubbing.js");
    if (meta.kaggleSaved === (meta.source || meta.savedAt)) {
      // Sent before: send again only when that run failed (e.g. the Kaggle key was wrong).
      const last = (await ghJson("actions/workflows/ses-klonu-kaggle.yml/runs?per_page=1")).workflow_runs?.[0];
      if (!last || last.status !== "completed" || last.conclusion === "success") return false;
    }
    const r = await gh("actions/workflows/ses-klonu-kaggle.yml/dispatches", {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ ref: process.env.DUB_GITHUB_REF || "main", inputs: { voice_url: issueVoiceLink(base, 2 * 3600_000, 2) } }),
    });
    if (!r.ok) { log.warn("selfvoice.kaggle_dispatch_failed", { status: r.status }); return false; }
    await saveSelfVoiceMeta({ ...meta, kaggleSaved: meta.source || meta.savedAt });
    log.info("selfvoice.kaggle_dispatched", {});
    return true;
  } catch (e: any) { log.warn("selfvoice.kaggle_failed", { code: e?.code || "error" }); return false; }
}

// Owner 2026-12-08 ("ElevenLabs'in ürettiği sesleri de referans olarak sisteme entegre et ki sesimiz gelişsin"): every own-voice
// dub ElevenLabs makes sends a clean piece of the owner's voice (Turkish, background removed) back here. APEX's own clone
// (Chatterbox) averages the speaker embedding over the recording and these pieces. Kept in a ring of REFS_MAX slots in the store.
const REFS_INDEX = "voice/refs.json";
export const REFS_MAX = Math.max(1, Number(process.env.SELF_VOICE_REFS_MAX) || 12);
export interface VoiceRef { slot: number; bytes: number; savedAt: string; source: string }
interface RefsIndex { next: number; items: VoiceRef[] }

async function refsIndex(): Promise<RefsIndex> {
  const raw = await blobStore().get(REFS_INDEX);
  try { const j = raw ? JSON.parse(raw.toString("utf8")) : null; if (j && Array.isArray(j.items)) return j; } catch { /* new */ }
  return { next: 0, items: [] };
}

/** Newest first. */
export async function listVoiceRefs(): Promise<VoiceRef[]> {
  return (await refsIndex()).items.slice().sort((a, b) => b.savedAt.localeCompare(a.savedAt));
}

export async function addVoiceRef(audio: Buffer, source = "elevenlabs"): Promise<VoiceRef> {
  const idx = await refsIndex();
  const slot = idx.next % REFS_MAX;
  const ref: VoiceRef = { slot, bytes: audio.length, savedAt: new Date().toISOString(), source };
  await blobStore().put(`voice/refs/${slot}.mp3`, audio, "audio/mpeg");
  idx.items = idx.items.filter(r => r.slot !== slot).concat(ref);
  idx.next = (slot + 1) % REFS_MAX;
  await blobStore().put(REFS_INDEX, Buffer.from(JSON.stringify(idx)), "application/json");
  log.info("selfvoice.ref_saved", { slot, bytes: audio.length });
  return ref;
}

export async function voiceRefAudio(slot: number): Promise<Buffer | null> {
  if (!Number.isInteger(slot) || slot < 0 || slot >= REFS_MAX) return null;
  return blobStore().get(`voice/refs/${slot}.mp3`);
}

/** A voice link is still valid (not expired), without using one of its downloads. At most `maxRefs` uploads per link. */
const refUploads = new Map<string, number>();
export function peekVoiceLink(id: string, forUpload = false, maxRefs = 2): boolean {
  const own = id === selfVoiceKey();
  const l = links.get(id);
  if (!own && (!l || l.kind !== "voice" || l.until < Date.now())) return false;
  if (!forUpload) return true;
  const n = refUploads.get(id) || 0;
  if (n >= maxRefs) return false;
  refUploads.set(id, n + 1);
  return true;
}
