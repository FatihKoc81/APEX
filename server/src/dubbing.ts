// Dubbing jobs: the app asks for a dub, the server dispatches APEX's own workflow
// `dub-kaggle.yml` (scripts in media/, moved from VIDEO-OTOMASYON on 2026-11-26;
// DUB_GITHUB_REPOSITORY still overrides the repo; the workflow runs on the owner's free Kaggle GPU) and later reads its state back
// from GitHub. Nothing is stored here: Render's disk is ephemeral, so the job id is carried in
// the workflow run name ("Dublaj <id>") and every lookup asks GitHub.
import { randomBytes } from "node:crypto";
import { createInflateRaw, inflateRawSync } from "node:zlib";
import { createReadStream, createWriteStream, promises as fsp } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";
import { githubToken } from "./githubAuth.js";

export const DUB_ID_RE = /^[a-f0-9]{12}$/;
const repo = () => (process.env.DUB_GITHUB_REPOSITORY || "FatihKoc81/APEX").trim();
const workflow = () => process.env.DUB_WORKFLOW || "dub-kaggle.yml";
const ref = () => process.env.DUB_GITHUB_REF || "main";
const token = () => (process.env.DUB_GITHUB_TOKEN?.trim() || githubToken() || "").trim();
const maxVideoBytes = () => Number(process.env.DUB_MAX_VIDEO_MB || 2048) * 1024 * 1024;

export class DubError extends Error {
  constructor(public status: number, public code: string, message: string) { super(message); }
}

export const dubConfigured = () => Boolean(token());

export async function gh(path: string, init: RequestInit = {}, missing = "Dublaj iş akışı bulunamadı (dub-kaggle.yml main dalında olmalı)."): Promise<Response> {
  if (!token()) throw new DubError(503, "dub_not_configured", "Dublaj için sunucuda DUB_GITHUB_TOKEN (veya GITHUB_TOKEN) tanımlı değil.");
  const url = path.startsWith("https://") ? path : `https://api.github.com/repos/${repo()}/${path}`;
  const res = await fetch(url, {
    ...init,
    headers: { authorization: `Bearer ${token()}`, accept: "application/vnd.github+json", "x-github-api-version": "2022-11-28", "user-agent": "apex-server", ...(init.headers || {}) },
  });
  if (res.status === 401 || res.status === 403) throw new DubError(502, "dub_github_denied", "GitHub erişimi reddedildi: token'ın APEX deposunda Actions okuma/yazma izni olmalı.");
  if (res.status === 404 && init.method === "POST") throw new DubError(502, "dub_workflow_missing", missing);
  return res;
}
export async function ghJson(path: string): Promise<any> {
  const res = await gh(path);
  if (!res.ok) throw new DubError(502, "dub_github_error", `GitHub API HTTP ${res.status}`);
  return res.json();
}

export interface DubRequest { sourceUrl: string; sourceLang?: string; voiceUrl?: string; faceUrl?: string; selfVoice?: boolean; voiceStyle?: string }

/** Streaming services encrypt their films (DRM): the video cannot be downloaded, so the Kaggle dub always fails. */
export const DRM_HOSTS = /(^|\.)(netflix\.com|hbomax\.com|max\.com|disneyplus\.com|primevideo\.com|tv\.apple\.com|blutv\.com|exxen\.com|gain\.tv|tabii\.com|mubi\.com)$/i;

export async function startDub(req: DubRequest): Promise<{ id: string }> {
  let host = "";
  try { host = new URL(req.sourceUrl).hostname; } catch { /* zod already checked the URL */ }
  if (DRM_HOSTS.test(host)) throw new DubError(422, "drm_source", "Netflix, HBO Max gibi platformların filmleri indirilemez. Bu filmler için Canlı Dublaj uygulamasındaki “Film dublajı”nı kullanın.");
  const id = randomBytes(6).toString("hex");
  const res = await gh(`actions/workflows/${encodeURIComponent(workflow())}/dispatches`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      ref: ref(),
      inputs: { job_id: id, source_url: req.sourceUrl, source_lang: req.sourceLang || "", consent: "true",
        // Owner's own voice / face (optional; the workflow downloads them next to the source).
        ...(req.voiceUrl ? { voice_url: req.voiceUrl } : {}), ...(req.faceUrl ? { face_url: req.faceUrl } : {}),
        ...(req.selfVoice ? { self_voice: "eleven" } : {}),
        ...(req.selfVoice && req.voiceStyle ? { voice_style: req.voiceStyle } : {}) },
    }),
  });
  if (!res.ok) throw new DubError(502, "dub_dispatch_failed", `Dublaj başlatılamadı (GitHub HTTP ${res.status}).`);
  return { id };
}

export type DubState = "pending" | "queued" | "running" | "done" | "failed";
export interface DubStatus { id: string; status: DubState; step?: string; conclusion?: string; reason?: string; runUrl?: string; videoReady?: boolean; startedAt?: string }

/** Turns the failed workflow step into a short Turkish reason for the app. */
export function failureReason(stepName: string | undefined): string | undefined {
  if (!stepName) return undefined;
  if (stepName.startsWith("Telefondan yüklenen videoyu")) return "Yüklenen video sunucuda bulunamadı; videoyu tekrar seçip başlatın.";
  if (stepName.startsWith("Kaynak videoyu indir")) return "Video bağlantıdan indirilemedi (YouTube sunucuyu bot sanıp engelliyor; videoyu telefondan seçip yükleyin ya da doğrudan MP4 bağlantısı verin).";
  if (stepName.startsWith("Kaggle GPU'da dublaj")) return "Kaggle'daki dublaj adımı hata verdi.";
  if (stepName.startsWith("Kaggle GPU'ya gönder")) return "Kaggle'a gönderilemedi (KAGGLE_USERNAME/KAGGLE_KEY?).";
  return `${stepName} adımı başarısız.`;
}

async function findRun(id: string): Promise<any | undefined> {
  const data = await ghJson(`actions/workflows/${encodeURIComponent(workflow())}/runs?event=workflow_dispatch&per_page=50`);
  return (data.workflow_runs || []).find((r: any) => r.display_title === `Dublaj ${id}`);
}

/** Uygulamada silinen iş GitHub'da sürmesin: koşu bitmemişse iptal edilir (sıradaki işler kilidi bekler). */
export async function cancelDub(id: string): Promise<{ id: string; cancelled: boolean; status?: string }> {
  const run = await findRun(id);
  if (!run) return { id, cancelled: false };
  if (run.status === "completed") return { id, cancelled: false, status: "completed" };
  const res = await gh(`actions/runs/${run.id}/cancel`, { method: "POST" });
  if (!res.ok && res.status !== 409) throw new DubError(502, "dub_cancel_failed", `Dublaj durdurulamadı (GitHub HTTP ${res.status}).`);
  return { id, cancelled: true, status: run.status };
}

async function findArtifact(runId: number, id: string): Promise<any | undefined> {
  const data = await ghJson(`actions/runs/${runId}/artifacts?per_page=20`);
  return (data.artifacts || []).find((a: any) => a.name === `dublaj-${id}` && !a.expired);
}

export async function dubStatus(id: string): Promise<DubStatus> {
  const run = await findRun(id);
  if (!run) return { id, status: "pending" };
  const base = { id, runUrl: run.html_url, startedAt: run.run_started_at || run.created_at };
  if (run.status !== "completed") {
    if (run.status !== "in_progress") return { ...base, status: "queued" };
    let step: string | undefined;
    try {
      const jobs = await ghJson(`actions/runs/${run.id}/jobs`);
      // İş akışı birkaç işten oluşur (kaynak, sira, dub): o an süren adım hangisindeyse.
      step = (jobs.jobs || []).flatMap((j: any) => j.steps || []).find((s: any) => s.status === "in_progress")?.name;
    } catch { /* step is a nicety */ }
    return { ...base, status: "running", step };
  }
  if (run.conclusion !== "success") {
    let reason: string | undefined;
    try {
      const jobs = await ghJson(`actions/runs/${run.id}/jobs`);
      reason = failureReason((jobs.jobs || []).flatMap((j: any) => j.steps || []).find((s: any) => s.conclusion === "failure")?.name);
    } catch { /* reason is a nicety */ }
    return { ...base, status: "failed", conclusion: run.conclusion, reason };
  }
  const artifact = await findArtifact(run.id, id);
  return { ...base, status: "done", videoReady: Boolean(artifact) };
}

/** Reads one file out of a ZIP (stored or deflated entries; GitHub artifacts are ZIPs). */
export function extractFromZip(zip: Buffer, name: string): Buffer | undefined {
  let eocd = -1;
  for (let i = zip.length - 22; i >= Math.max(0, zip.length - 65_557); i--) {
    if (zip.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error("Geçersiz ZIP");
  const count = zip.readUInt16LE(eocd + 10);
  let p = zip.readUInt32LE(eocd + 16);
  for (let n = 0; n < count; n++) {
    if (zip.readUInt32LE(p) !== 0x02014b50) throw new Error("Geçersiz ZIP dizini");
    const method = zip.readUInt16LE(p + 10);
    const compSize = zip.readUInt32LE(p + 20);
    const nameLen = zip.readUInt16LE(p + 28), extraLen = zip.readUInt16LE(p + 30), commentLen = zip.readUInt16LE(p + 32);
    const local = zip.readUInt32LE(p + 42);
    const entryName = zip.subarray(p + 46, p + 46 + nameLen).toString("utf8");
    if (entryName === name || entryName.endsWith("/" + name)) {
      if (zip.readUInt32LE(local) !== 0x04034b50) throw new Error("Geçersiz ZIP kaydı");
      const start = local + 30 + zip.readUInt16LE(local + 26) + zip.readUInt16LE(local + 28);
      const data = zip.subarray(start, start + compSize);
      if (method === 0) return Buffer.from(data);
      if (method === 8) return inflateRawSync(data);
      throw new Error("Desteklenmeyen ZIP sıkıştırması");
    }
    p += 46 + nameLen + extraLen + commentLen;
  }
  return undefined;
}

export async function dubVideo(id: string): Promise<Buffer> {
  const run = await findRun(id);
  if (!run || run.status !== "completed" || run.conclusion !== "success") throw new DubError(409, "dub_not_ready", "Dublaj henüz hazır değil.");
  const artifact = await findArtifact(run.id, id);
  if (!artifact) throw new DubError(410, "dub_expired", "Video bulunamadı veya süresi doldu (7 gün saklanır).");
  if (artifact.size_in_bytes > maxVideoBytes()) throw new DubError(413, "dub_too_large", "Video 2 GB'tan büyük.");
  // GitHub answers with a redirect to blob storage; fetch drops the Authorization header on the
  // cross-origin hop, so the token never leaves api.github.com.
  const res = await gh(`actions/artifacts/${artifact.id}/zip`);
  if (!res.ok) throw new DubError(502, "dub_download_failed", `Video indirilemedi (HTTP ${res.status}).`);
  const zip = Buffer.from(await res.arrayBuffer());
  const video = extractFromZip(zip, "video_dublaj.mp4");
  if (!video) throw new DubError(502, "dub_video_missing", "Artifact içinde video yok.");
  return video;
}

export interface VideoStream { size: number; stream: Readable }

/**
 * Owner 2026-12-08 ("İndiremiyorum diyor. Demesin."): a dub of a phone video was 413 MB, too big to hold in
 * Render's 512 MB memory. The artifact ZIP is streamed to the temp disk, the entry is streamed back out and
 * the file is deleted when the stream ends.
 */
export async function streamArtifactFile(artifactId: number, name: string | ((entry: string) => boolean), notFound: DubError, prefetched?: Response): Promise<VideoStream> {
  const res = prefetched ?? await gh(`actions/artifacts/${artifactId}/zip`);
  if (!res.ok || !res.body) throw new DubError(502, "dub_download_failed", `Video indirilemedi (HTTP ${res.status}).`);
  const file = join(process.env.APEX_PLAY_OWNER_SCRATCH || tmpdir(), `apex-art-${randomBytes(8).toString("hex")}.zip`);
  const drop = () => { fsp.unlink(file).catch(() => {}); };
  try {
    await pipeline(Readable.fromWeb(res.body as any), createWriteStream(file));
    const fh = await fsp.open(file, "r");
    try {
      const { size } = await fh.stat();
      const tailLen = Math.min(size, 65_557);
      const tail = Buffer.alloc(tailLen);
      await fh.read(tail, 0, tailLen, size - tailLen);
      let e = -1;
      for (let i = tailLen - 22; i >= 0; i--) if (tail.readUInt32LE(i) === 0x06054b50) { e = i; break; }
      if (e < 0) throw new Error("Geçersiz ZIP");
      const count = tail.readUInt16LE(e + 10), dirSize = tail.readUInt32LE(e + 12), dirOff = tail.readUInt32LE(e + 16);
      const dir = Buffer.alloc(dirSize);
      await fh.read(dir, 0, dirSize, dirOff);
      let p = 0;
      for (let n = 0; n < count; n++) {
        if (dir.readUInt32LE(p) !== 0x02014b50) throw new Error("Geçersiz ZIP dizini");
        const method = dir.readUInt16LE(p + 10), compSize = dir.readUInt32LE(p + 20), rawSize = dir.readUInt32LE(p + 24);
        const nameLen = dir.readUInt16LE(p + 28), extraLen = dir.readUInt16LE(p + 30), commentLen = dir.readUInt16LE(p + 32);
        const local = dir.readUInt32LE(p + 42);
        const entryName = dir.subarray(p + 46, p + 46 + nameLen).toString("utf8");
        if (typeof name === "function" ? name(entryName) : entryName === name || entryName.endsWith("/" + name)) {
          const head = Buffer.alloc(30);
          await fh.read(head, 0, 30, local);
          if (head.readUInt32LE(0) !== 0x04034b50) throw new Error("Geçersiz ZIP kaydı");
          const start = local + 30 + head.readUInt16LE(26) + head.readUInt16LE(28);
          if (method !== 0 && method !== 8) throw new Error("Desteklenmeyen ZIP sıkıştırması");
          if (compSize === 0) throw notFound;
          const raw = createReadStream(file, { start, end: start + compSize - 1 });
          const stream: Readable = method === 0 ? raw : raw.pipe(createInflateRaw());
          stream.once("close", drop); raw.once("close", drop);
          return { size: rawSize, stream };
        }
        p += 46 + nameLen + extraLen + commentLen;
      }
      throw notFound;
    } finally { await fh.close(); }
  } catch (err) { drop(); throw err; }
}

// Owner 2026-12-08 ("413 MB'lık dublaj indirme takıldı, iptal et, indirmesin"): background saves skip videos above
// DUB_AUTO_MAX_MB (old pre-720p dubs); only an explicit "İndir" (?full=1) still streams them.
const autoMaxBytes = () => Number(process.env.DUB_AUTO_MAX_MB || 200) * 1024 * 1024;

export async function dubVideoStream(id: string, full = false): Promise<VideoStream> {
  const run = await findRun(id);
  if (!run || run.status !== "completed" || run.conclusion !== "success") throw new DubError(409, "dub_not_ready", "Dublaj henüz hazır değil.");
  const artifact = await findArtifact(run.id, id);
  if (!artifact) throw new DubError(410, "dub_expired", "Video bulunamadı veya süresi doldu (7 gün saklanır).");
  if (artifact.size_in_bytes > maxVideoBytes()) throw new DubError(413, "dub_too_large", "Video 2 GB'tan büyük.");
  if (!full && artifact.size_in_bytes > autoMaxBytes()) throw new DubError(410, "dub_skipped", "Video çok büyük; otomatik indirilmedi.");
  return streamArtifactFile(artifact.id, "video_dublaj.mp4", new DubError(502, "dub_video_missing", "Artifact içinde video yok."));
}

/**
 * Owner 2026-12-18 ("telefon indirince video sunucudan silinsin"): the phone calls this once it has saved the dub
 * to Movies/APEX; the artifact is deleted so the same video is never downloaded again. Only after a finished run.
 */
export async function dropDubVideo(id: string): Promise<{ id: string; deleted: boolean }> {
  const run = await findRun(id);
  if (!run || run.status !== "completed" || run.conclusion !== "success") throw new DubError(409, "dub_not_ready", "Dublaj henüz hazır değil.");
  const artifact = await findArtifact(run.id, id);
  if (!artifact) return { id, deleted: false };
  const res = await gh(`actions/artifacts/${artifact.id}`, { method: "DELETE" });
  if (!res.ok && res.status !== 404) throw new DubError(502, "dub_delete_failed", `Video sunucudan silinemedi (GitHub HTTP ${res.status}).`);
  return { id, deleted: true };
}
