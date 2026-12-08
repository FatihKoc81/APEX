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
import { existsSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { decryptAsset, listVoiceRefs, ownerRecording, pickOwnVoice, selfVoiceAudio, voiceRefAudio } from "./selfvoice.js";

/** The owner's recordings sent in chat (owner 2026-12-08, 7 files, "bunları kullan"): `assets/ses_kayitlari/ses_NN.enc`,
 * same AES-256-GCM key/format as `ses_klonu.enc` (the repo is public). */
export function ownerRecordings(dir = process.env.SES_KAYITLARI_DIR || join(process.cwd(), "assets", "ses_kayitlari")): { name: string; audio: Buffer }[] {
  if (!existsSync(dir)) return [];
  return readdirSync(dir).filter(f => /^ses_\d+\.enc$/.test(f)).sort().flatMap(f => {
    const audio = decryptAsset(join(dir, f));
    return audio ? [{ name: "Ses kaydı " + Number(f.match(/\d+/)![0]), audio }] : [];
  });
}

const INDEX = "voice/lib.json";
const OWN_FILE_RE = /^Ses_\d+\.mp3$/i;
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
  // Real recordings also go to the ElevenLabs clone (more samples = better clone); best effort, needs voices_write.
  for (const r of ownerRecordings()) {
    try {
      const { sample, added: isNew } = await addSample(r.audio, { name: r.name, source: "owner-file", mimeType: "audio/mpeg" });
      if (isNew) { added++; if (await pushToEleven(r.audio, "audio/mpeg", r.name)) await markSample(sample.id, { eleven: true }); }
    } catch (e: any) { errors.push(String(e?.code || "store")); }
  }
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
          // The owner's own recordings were added to the clone as Ses_NN.mp3; ElevenLabs returns them re-encoded, so they
          // would be stored twice and crowd the ≤ 16 sent to the clone. The originals are already in the library.
          if (OWN_FILE_RE.test(String(s.file_name || ""))) continue;
          const a = await fetch(`${API()}/voices/${v.voice_id}/samples/${s.sample_id}/audio`, { headers: { "xi-api-key": key } }).catch(() => null);
          if (!a?.ok) continue;
          eleven++;
          await take(Buffer.from(await a.arrayBuffer()), `ElevenLabs ${String(v.name || "").slice(0, 30)} ${String(s.file_name || "").slice(0, 30)}`.trim(),
            "elevenlabs", String(s.mime_type || "audio/mpeg"));
        }
      }
    } catch (e: any) { errors.push("elevenlabs:" + String(e?.message || "error").slice(0, 60)); }
  }
  for (const d of (await index()).filter(x => x.source === "elevenlabs" && OWN_FILE_RE.test(x.name.split(" ").pop() || ""))) {
    await deleteSample(d.id);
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
export const MATERIAL_MAX = 16;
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

// Owner 2026-12-08 ("ElevenLabs'te sadece bir sesim var, mevcut sesimle daha fazla ses ürettirelim"): his cloned ElevenLabs voice
// reads Turkish texts in different moods, so the library has one recording per tone for voice_match to choose from.
// Kept in APEX only: synthetic audio is not added back to the ElevenLabs clone (it would train the clone on itself).
export const TONE_TEXTS: { name: string; stability: number; style: number; text: string }[] = [
  { name: "Sakin anlatım", stability: 0.75, style: 0.0, text: "Bugün size sakin bir şekilde, adım adım anlatmak istiyorum. Acele etmeden, her ayrıntıyı tek tek konuşalım. Önemli olan konuyu gerçekten anlamak." },
  { name: "Coşkulu", stability: 0.3, style: 0.65, text: "Arkadaşlar, inanılmaz bir haberim var! Bunu gördüğünüzde siz de çok şaşıracaksınız. Hadi hemen başlayalım, kaçırmayın!" },
  { name: "Gür ve net", stability: 0.45, style: 0.4, text: "Dikkat! Şimdi söyleyeceklerimi iyi dinleyin. Bu iş ciddi, kararlı olacağız ve sonuna kadar gideceğiz. Herkes yerini alsın!" },
  { name: "Sohbet", stability: 0.5, style: 0.2, text: "Valla ne diyeyim, geçen gün bir arkadaşla oturduk, çay içtik, laflarken aklıma bu geldi. Sen ne düşünüyorsun bu konuda?" },
  { name: "Ciddi haber", stability: 0.8, style: 0.1, text: "Son dakika gelişmesi. Yetkililerin yaptığı açıklamaya göre çalışmalar planlandığı gibi devam ediyor. Ayrıntılar netleştikçe sizlerle paylaşacağız." },
  { name: "Duygulu hikâye", stability: 0.35, style: 0.55, text: "Yıllar önce, küçük bir köyde yaşarken annem bana hep aynı şeyi söylerdi: Hayat zor olabilir oğlum, ama sen asla umudunu kaybetme." },
];

export async function generateToneSamples(): Promise<{ added: number; total: number; errors: string[] }> {
  const key = process.env.ELEVENLABS_API_KEY?.trim();
  if (!key) throw Object.assign(new Error("Sunucuda ELEVENLABS_API_KEY yok."), { status: 503, code: "eleven_not_configured" });
  const voices: any[] = ((await (await fetch(API() + "/voices", { headers: { "xi-api-key": key } })).json()) as any).voices || [];
  const voice = pickOwnVoice(voices, process.env.ELEVENLABS_SELF_VOICE_ID?.trim() || "");
  if (!voice?.voice_id) throw Object.assign(new Error("ElevenLabs hesabında kendi sesin bulunamadı."), { status: 404, code: "eleven_no_voice" });
  const have = new Set((await index()).filter(s => s.source === "eleven-tts").map(s => s.name));
  let added = 0;
  const errors: string[] = [];
  for (const t of TONE_TEXTS) {
    const name = "ElevenLabs · " + t.name;
    if (have.has(name)) continue;
    try {
      const r = await fetch(`${API()}/text-to-speech/${voice.voice_id}?output_format=mp3_44100_128`, {
        method: "POST", headers: { "xi-api-key": key, "content-type": "application/json" },
        body: JSON.stringify({ text: t.text, model_id: process.env.ELEVENLABS_TTS_MODEL || "eleven_multilingual_v2",
          voice_settings: { stability: t.stability, similarity_boost: 1.0, style: t.style, use_speaker_boost: true } }),
      });
      if (!r.ok) { errors.push(`HTTP ${r.status}`); if (r.status === 401 || r.status === 402 || r.status === 429) break; continue; }
      if ((await addSample(Buffer.from(await r.arrayBuffer()), { name, source: "eleven-tts", mimeType: "audio/mpeg" })).added) added++;
    } catch (e: any) { errors.push(String(e?.code || e?.name || "error")); }
  }
  log.info("voicelib.tones", { added, errors: errors.length });
  return { added, total: (await index()).length, errors };
}
