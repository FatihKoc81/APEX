// APEX Klon (owner 2026-12-10: "Profesyonel ses klonu teknolojisini Apex'in içine koy. Benim yüklediğim seslerden profesyonel ses
// klonunu sen yap. Eleven ne yapsın, yaptığı kadar iyi olsun"): a voice model TRAINED on all of the owner's real recordings
// (modal/clone_app.py: RVC v2 via Applio on the owner's Modal account), like ElevenLabs' Professional Voice Clone instead of an
// instant clone. The dub's speech-to-speech uses it first (media/scripts/eleven_self.py → /dub/voice/<link>/convert).
// The training set is the voice library without synthetic audio (ElevenLabs tone readings); a new set retrains once.
import { createHash } from "node:crypto";
import { log } from "./logger.js";
import { listSamples, sampleAudio } from "./voicelib.js";

const DEFAULT_URL = "https://fatihkoc7--apex-klon-web.us-east.modal.run";
export const CLONE_EPOCHS = () => Math.max(50, Math.min(600, Number(process.env.APEX_KLON_EPOCHS) || 250));

export function cloneUrl(): string { return (process.env.APEX_KLON_URL?.trim() || DEFAULT_URL).replace(/\/+$/, ""); }
export function cloneConfigured(): boolean {
  return process.env.APEX_KLON !== "false" && Boolean(process.env.HERETIC_API_KEY?.trim());
}
const auth = () => ({ authorization: `Bearer ${process.env.HERETIC_API_KEY!.trim()}` });

export class CloneError extends Error { constructor(public status: number, public code: string, msg: string) { super(msg); } }

/** Real recordings only (synthetic ElevenLabs readings would teach the model a copy of a copy). */
export async function trainingSet(): Promise<{ id: string; name: string }[]> {
  return (await listSamples()).filter(s => s.source !== "eleven-tts").map(s => ({ id: s.id, name: s.name }))
    .sort((a, b) => a.id.localeCompare(b.id));
}
export function setVersion(ids: string[]): string {
  return createHash("sha256").update(ids.slice().sort().join(",")).digest("hex").slice(0, 16);
}

export interface CloneStatus {
  ready: boolean; version: string; epochs?: number; seconds?: number;
  status?: { state?: string; step?: string; version?: string; error?: string; updated?: number };
}
export async function cloneStatus(timeoutMs = 150_000): Promise<CloneStatus> {
  const r = await fetch(cloneUrl() + "/health", { signal: AbortSignal.timeout(timeoutMs) });
  if (!r.ok) throw new CloneError(502, "clone_unreachable", `Klon servisi HTTP ${r.status}`);
  return (await r.json()) as CloneStatus;
}

let watching: NodeJS.Timeout | null = null;
/** While a training runs, logs its state every 10 minutes (proclone.status) until it is ready or failed. */
export function watchTraining(everyMs = 10 * 60_000): void {
  if (watching || process.env.NODE_ENV === "test") return;
  watching = setInterval(async () => {
    try {
      const st = await cloneStatus(60_000);
      const s = st.status || {};
      log.info("proclone.status", { state: s.state || "", step: s.step || "", ready: st.ready, epochs: st.epochs, seconds: st.seconds, error: (s.error || "").slice(0, 200) });
      if (s.state !== "training") { clearInterval(watching!); watching = null; }
    } catch { /* next tick */ }
  }, everyMs);
  watching.unref();
}

let syncing: Promise<string> | null = null;
/** Starts training when the model is missing or older than the recordings. Returns what happened; never throws. */
export function syncProClone(force = false): Promise<string> {
  if (!cloneConfigured()) return Promise.resolve("off");
  if (syncing) return syncing;
  syncing = (async () => {
    try {
      const set = await trainingSet();
      if (!set.length) return "no_samples";
      const version = setVersion(set.map(s => s.id));
      const st = await cloneStatus();
      const s = st.status || {};
      if (s.state === "training" && Date.now() / 1000 - (s.updated || 0) < 6 * 3600) { watchTraining(); return "training"; }
      if (!force && st.ready && st.version === version) return "ready";
      // A failed run is not repeated for the same recordings within a day (no GPU money burnt in a loop).
      if (!force && s.state === "failed" && s.version === version && Date.now() / 1000 - (s.updated || 0) < 24 * 3600) return "failed";
      const ids: string[] = [];
      for (const it of set) {
        const audio = await sampleAudio(it.id);
        if (!audio) continue;
        const r = await fetch(cloneUrl() + "/upload", {
          method: "POST", headers: { ...auth(), "content-type": "application/octet-stream" }, body: new Uint8Array(audio),
          signal: AbortSignal.timeout(300_000),
        });
        if (!r.ok) throw new CloneError(502, "clone_upload_failed", `Kayıt yüklenemedi (HTTP ${r.status})`);
        ids.push(String(((await r.json()) as any).id));
      }
      const t = await fetch(cloneUrl() + "/train", {
        method: "POST", headers: { ...auth(), "content-type": "application/json" },
        body: JSON.stringify({ ids, version, epochs: CLONE_EPOCHS() }), signal: AbortSignal.timeout(120_000),
      });
      log.info("proclone.train", { status: t.status, samples: ids.length, epochs: CLONE_EPOCHS() });
      if (t.ok || t.status === 409) watchTraining();
      return t.ok ? "started" : t.status === 409 ? "training" : "train_failed";
    } catch (e: any) { log.warn("proclone.sync_failed", { code: e?.code || e?.name || "error" }); return "error"; }
    finally { syncing = null; }
  })();
  return syncing;
}

/** Speech → the owner's voice with the trained model (WAV). `pitch` in semitones. */
export async function convertWithClone(audio: Buffer, opts: { pitch?: number; timeoutMs?: number } = {}): Promise<Buffer> {
  if (!cloneConfigured()) throw new CloneError(503, "clone_off", "Profesyonel klon ayarlı değil");
  const pitch = Math.max(-12, Math.min(12, Math.round(Number(opts.pitch) || 0)));
  const r = await fetch(`${cloneUrl()}/convert?pitch=${pitch}`, {
    method: "POST", headers: { ...auth(), "content-type": "application/octet-stream" }, body: new Uint8Array(audio),
    signal: AbortSignal.timeout(opts.timeoutMs ?? 600_000),
  }).catch(() => null);
  if (!r) throw new CloneError(504, "clone_timeout", "Profesyonel klon yetişmedi");
  if (r.status === 409) throw new CloneError(409, "clone_not_trained", "Profesyonel klon henüz eğitilmedi");
  if (!r.ok) throw new CloneError(502, "clone_failed", `Profesyonel klon HTTP ${r.status}`);
  return Buffer.from(await r.arrayBuffer());
}

/** Owner 2026-12-15 ("şarkıya bir defa dokunacağım, APEX benim sesimle okuyacak, müziği de şarkıdan alacak, telefona kaydedecek"):
 *  a song (or a poem recitation) the phone fetched goes to Modal, which separates vocals/music (Demucs), converts the vocals with the
 *  trained clone and mixes them over the music. Stateless: the job id is Modal's call id, so a Render restart loses nothing. */
/** "Sesim" (owner 2026-12-20): auto = the style closest to the source's tone and feeling; or one style for this job only. */
export const COVER_STYLES = ["auto", "dogal", "fikret", "kiper"] as const;
export const coverStyle = (v: unknown) => (COVER_STYLES as readonly string[]).includes(String(v)) ? String(v) : "auto";

export async function startCover(audio: Buffer, style = "auto"): Promise<string> {
  if (!cloneConfigured()) throw new CloneError(503, "clone_off", "Ses klonu ayarlı değil");
  const r = await fetch(`${cloneUrl()}/cover/start?style=${coverStyle(style)}`, {
    method: "POST", headers: { ...auth(), "content-type": "application/octet-stream" }, body: new Uint8Array(audio),
    signal: AbortSignal.timeout(180_000),
  }).catch(() => null);
  if (!r) throw new CloneError(504, "clone_timeout", "Ses klonu yanıt vermedi");
  if (r.status === 409) throw new CloneError(409, "clone_not_trained", "Ses klonun henüz eğitilmedi");
  if (!r.ok) throw new CloneError(502, "clone_failed", `Ses klonu HTTP ${r.status}`);
  const id = String(((await r.json().catch(() => ({}))) as any).id || "");
  if (!/^fc-[A-Za-z0-9]+$/.test(id)) throw new CloneError(502, "clone_failed", "Ses klonu iş kimliği vermedi");
  return id;
}

/** Owner 2026-12-20 ("Sil ve durdur"): stops the Modal job too. Best effort. */
export async function cancelCover(id: string): Promise<boolean> {
  if (!cloneConfigured()) return false;
  const r = await fetch(`${cloneUrl()}/cover/cancel?id=${encodeURIComponent(id)}`, { method: "POST", headers: auth(), signal: AbortSignal.timeout(30_000) })
    .catch(() => null);
  return Boolean(r?.ok);
}

/** null while running, the MP3 (and the style used, when the job had one) when ready. */
export async function coverResult(id: string): Promise<{ mp3: Buffer; style: string; auto: boolean } | null> {
  if (!cloneConfigured()) throw new CloneError(503, "clone_off", "Ses klonu ayarlı değil");
  const r = await fetch(`${cloneUrl()}/cover/result?id=${encodeURIComponent(id)}`, { headers: auth(), signal: AbortSignal.timeout(60_000) })
    .catch(() => null);
  if (!r) throw new CloneError(504, "clone_timeout", "Ses klonu yanıt vermedi");
  if (r.status === 202) return null;
  if (!r.ok) throw new CloneError(502, "cover_failed", "Şarkı senin sesinle hazırlanamadı");
  return { mp3: Buffer.from(await r.arrayBuffer()), style: r.headers.get("x-apex-style") || "", auto: r.headers.get("x-apex-style-auto") === "1" };
}
