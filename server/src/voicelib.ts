// The owner's voice library (owner 2026-12-08: "Ses kaydı yapacağım … ElevenLabs'teki sesimi al, başka yerde seslerim varsa
// hepsini al, ara sıra ilave edeyim; hepsinden her videoya uygun ses tonunu ayarlayacak bir sistem yap, APEX'e ekle").
// Every recording of the owner's own voice lives in the store (R2) as `voice/lib/<id>` + index `voice/lib.json`:
// recordings sent from the app, the owner's file (`ses_klonu.enc`) and every sample of his ElevenLabs voices.
// APEX's own clone (Modal GPU and the dub's CPU path) gets all of them; per video the dub picks the sample whose
// delivery (intonation, dynamics, brightness) is closest to the video's speech as the timbre prompt (media/voice_match.py)
// and blends the speaker signature over the rest.
import { createHash } from "node:crypto";
import { blobStore } from "./blobstore.js";
import { log } from "./logger.js";
import { listVoiceRefs, ownerRecording, pickOwnVoice, selfVoiceAudio, voiceRefAudio } from "./selfvoice.js";

const INDEX = "voice/lib.json";
export const LIB_MAX = Math.max(1, Number(process.env.VOICE_LIB_MAX) || 40);
export const SAMPLE_MAX_BYTES = 25 * 1024 * 1024;
const API = () => (process.env.ELEVENLABS_BASE_URL || "https://api.elevenlabs.io").replace(/\/$/, "") + "/v1";

export interface VoiceSample { id: string; name: string; bytes: number; mimeType: string; savedAt: string; source: string; eleven?: boolean }

async function index(): Promise<VoiceSample[]> {
  const raw = await blobStore().get(INDEX);
  try { const j = raw ? JSON.parse(raw.toString("utf8")) : null; if (Array.isArray(j?.items)) return j.items; } catch { /* new */ }
  return [];
}
async function saveIndex(items: VoiceSample[]) {
  await blobStore().put(INDEX, Buffer.from(JSON.stringify({ items })), "application/json");
}
const sampleId = (audio: Buffer) => createHash("sha256").update(audio).digest("hex").slice(0, 16);

/** Newest first. */
export async function listSamples(): Promise<VoiceSample[]> {
  return (await index()).slice().sort((a, b) => b.savedAt.localeCompare(a.savedAt));
}

export async function sampleAudio(id: string): Promise<Buffer | null> {
  return /^[a-f0-9]{16}$/.test(id) ? blobStore().get(`voice/lib/${id}`) : null;
}

/** Stores one recording; the same audio twice is kept once. The oldest app recording goes when the library is full. */
export async function addSample(audio: Buffer, opts: { name?: string; mimeType?: string; source?: string } = {}): Promise<{ sample: VoiceSample; added: boolean }> {
  if (audio.length < 4096) throw Object.assign(new Error("Ses kaydı boş ya da çok kısa."), { status: 400, code: "empty_sample" });
  if (audio.length > SAMPLE_MAX_BYTES) throw Object.assign(new Error("Ses kaydı 25 MB'tan büyük."), { status: 413, code: "sample_too_big" });
  const items = await index();
  const id = sampleId(audio);
  const had = items.find(s => s.id === id);
  if (had) return { sample: had, added: false };
  const sample: VoiceSample = {
    id, bytes: audio.length, savedAt: new Date().toISOString(), source: opts.source || "app",
    name: (opts.name || "").replace(/[\r\n]+/g, " ").trim().slice(0, 80) || `Kayıt ${items.length + 1}`,
    mimeType: /^(audio|video)\/[\w.+-]+$/.test(opts.mimeType || "") ? opts.mimeType! : "audio/mpeg",
  };
  await blobStore().put(`voice/lib/${id}`, audio, sample.mimeType);
  let next = items.concat(sample);
  while (next.length > LIB_MAX) {
    const old = next.filter(s => s.source === "app").sort((a, b) => a.savedAt.localeCompare(b.savedAt))[0]
      || next.slice().sort((a, b) => a.savedAt.localeCompare(b.savedAt))[0];
    next = next.filter(s => s !== old);
  }
  await saveIndex(next);
  log.info("voicelib.added", { source: sample.source, bytes: sample.bytes });
  return { sample, added: true };
}

export async function deleteSample(id: string): Promise<boolean> {
  const items = await index();
  if (!items.some(s => s.id === id)) return false;
  await saveIndex(items.filter(s => s.id !== id));
  return true;
}

export async function markSample(id: string, patch: Partial<VoiceSample>) {
  const items = await index();
  const i = items.findIndex(s => s.id === id);
  if (i >= 0) { items[i] = { ...items[i], ...patch, id }; await saveIndex(items); }
}

/** Collects every recording of the owner APEX can reach: his own file, the saved recording and all samples of his ElevenLabs voices. */
export async function importAllVoices(): Promise<{ added: number; total: number; eleven: number; errors: string[] }> {
  let added = 0, eleven = 0;
  const errors: string[] = [];
  const take = async (audio: Buffer | null, name: string, source: string, mimeType = "audio/mpeg") => {
    if (!audio || audio.length < 4096) return;
    try { if ((await addSample(audio, { name, source, mimeType })).added) added++; } catch (e: any) { errors.push(String(e?.code || "store")); }
  };
  await take(ownerRecording(), "Sahibin kaydı", "owner-file");
  await take(await selfVoiceAudio(), "Kayıtlı ses", "saved");
  const key = process.env.ELEVENLABS_API_KEY?.trim();
  if (key) {
    try {
      const r = await fetch(API() + "/voices", { headers: { "xi-api-key": key } });
      if (!r.ok) throw new Error(`HTTP ${r.status}`);
      const voices: any[] = ((await r.json()) as any).voices || [];
      const own = voices.filter(v => pickOwnVoice([v], "") === v);
      const wanted = process.env.ELEVENLABS_SELF_VOICE_ID?.trim();
      if (wanted && !own.some(v => v.voice_id === wanted)) own.unshift({ voice_id: wanted, samples: [] });
      for (const v of own) {
        let samples: any[] = v.samples || [];
        try {
          const d = await fetch(`${API()}/voices/${v.voice_id}`, { headers: { "xi-api-key": key } });
          if (d.ok) samples = ((await d.json()) as any).samples || samples;
        } catch { /* listed samples */ }
        for (const s of samples) {
          const a = await fetch(`${API()}/voices/${v.voice_id}/samples/${s.sample_id}/audio`, { headers: { "xi-api-key": key } }).catch(() => null);
          if (!a?.ok) continue;
          eleven++;
          await take(Buffer.from(await a.arrayBuffer()), `ElevenLabs ${String(v.name || "").slice(0, 30)} ${String(s.file_name || "").slice(0, 30)}`.trim(),
            "elevenlabs", String(s.mime_type || "audio/mpeg"));
        }
      }
    } catch (e: any) { errors.push("elevenlabs:" + String(e?.message || "error").slice(0, 60)); }
  }
  log.info("voicelib.imported", { added, eleven, errors: errors.length });
  return { added, total: (await index()).length, eleven, errors };
}

/** Adds an app recording to the owner's ElevenLabs voice too (needs voices_write on the key). Never throws. */
export async function pushToEleven(audio: Buffer, mimeType: string, name: string): Promise<boolean> {
  const key = process.env.ELEVENLABS_API_KEY?.trim();
  if (!key || process.env.VOICE_LIB_ELEVEN_PUSH === "false") return false;
  try {
    const voices: any[] = ((await (await fetch(API() + "/voices", { headers: { "xi-api-key": key } })).json()) as any).voices || [];
    const voice = pickOwnVoice(voices, process.env.ELEVENLABS_SELF_VOICE_ID?.trim() || "");
    if (!voice?.voice_id || !voice.name) return false;
    const form = new FormData();
    form.append("name", String(voice.name));
    form.append("files", new Blob([new Uint8Array(audio)], { type: mimeType }), (name || "kayit").replace(/[^\w.-]+/g, "_") + ".m4a");
    const r = await fetch(`${API()}/voices/${voice.voice_id}/edit`, { method: "POST", headers: { "xi-api-key": key }, body: form });
    log.info("voicelib.eleven_push", { status: r.status });
    return r.ok;
  } catch { return false; }
}

// What APEX's own clone gets, in a fixed order the dub runner and Modal share: 0 = the saved recording (voice.bin),
// then library samples (newest first, without the recording itself), then ElevenLabs result pieces. At most 12.
export const MATERIAL_MAX = 12;
export type MaterialItem = { kind: "rec" } | { kind: "lib"; id: string } | { kind: "ref"; slot: number };

export async function materialList(): Promise<MaterialItem[]> {
  const rec = await selfVoiceAudio();
  if (!rec) return [];
  const recId = sampleId(rec);
  const out: MaterialItem[] = [{ kind: "rec" }];
  for (const s of await listSamples()) if (s.id !== recId && out.length < MATERIAL_MAX) out.push({ kind: "lib", id: s.id });
  for (const r of await listVoiceRefs()) if (out.length < MATERIAL_MAX) out.push({ kind: "ref", slot: r.slot });
  return out;
}

export async function materialAudio(item: MaterialItem): Promise<Buffer | null> {
  if (item.kind === "rec") return selfVoiceAudio();
  if (item.kind === "lib") return sampleAudio(item.id);
  return voiceRefAudio(item.slot);
}
