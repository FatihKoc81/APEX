// Dubbing source uploads (2026-11-27): YouTube blocks GitHub's and Kaggle's datacenter IPs and the owner
// has no computer to export cookies, so the app can send the video file itself. The file is streamed to
// the instance's temp disk under an unguessable name and served back at /dub/source/<name>.mp4 for the
// workflow's "Kaynak videoyu indir" step, which copies it into a private Kaggle dataset within seconds.
// Render's disk is ephemeral; the file only has to live until that step runs (deleted after a few hours).
import { createReadStream, createWriteStream, mkdirSync, readdirSync, statSync, truncateSync, unlinkSync, utimesSync } from "node:fs";
import { randomBytes } from "node:crypto";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { Readable } from "node:stream";

export const UPLOAD_NAME_RE = /^[a-f0-9]{32}\.mp4$/;
export const uploadDir = () => process.env.DUB_UPLOAD_DIR || join(tmpdir(), "apex-dub-uploads");
// Total size of one video (sent in parts); one request carries at most one part.
export const maxUploadBytes = () => Number(process.env.DUB_UPLOAD_MAX_MB || 2048) * 1024 * 1024;
export const maxPartBytes = () => Number(process.env.DUB_UPLOAD_PART_MB || 64) * 1024 * 1024;
const ttlMs = () => Number(process.env.DUB_UPLOAD_TTL_HOURS || 6) * 3_600_000;

export class UploadError extends Error {
  constructor(public status: number, public code: string, message: string) { super(message); }
}

/** Deletes uploads older than the TTL. */
export function sweepUploads(now = Date.now()): number {
  let removed = 0;
  try {
    for (const f of readdirSync(uploadDir())) {
      const p = join(uploadDir(), f);
      try { if (now - statSync(p).mtimeMs > ttlMs()) { unlinkSync(p); removed++; } } catch { /* gone */ }
    }
  } catch { /* no folder yet */ }
  return removed;
}

/**
 * Streams one part of a video to disk without buffering it. Without [name] a new file is started; with it the
 * part is appended, and only if [offset] equals the bytes already stored (a retried part answers 409 with the
 * stored size, so the phone resumes from there). Parts keep big videos within Render's memory and survive a
 * dropped mobile connection.
 */
export async function saveUpload(body: Readable, declaredLength?: number, name?: string, offset = 0): Promise<{ name: string; bytes: number }> {
  const limit = maxUploadBytes();
  const partLimit = maxPartBytes();
  const tooLarge = () => new UploadError(413, "upload_too_large", `Video en fazla ${Math.round(limit / 1048576)} MB olabilir.`);
  if (declaredLength && declaredLength > partLimit) throw new UploadError(413, "part_too_large", `Bir parça en fazla ${Math.round(partLimit / 1048576)} MB olabilir.`);
  let stored = 0;
  if (name) {
    if (!UPLOAD_NAME_RE.test(name)) throw new UploadError(404, "upload_not_found", "Yükleme bulunamadı ya da süresi doldu; baştan yükleyin.");
    try { stored = statSync(join(uploadDir(), name)).size; } catch { throw new UploadError(404, "upload_not_found", "Yükleme bulunamadı ya da süresi doldu; baştan yükleyin."); }
    if (offset !== stored) throw Object.assign(new UploadError(409, "upload_offset", "Parça sırası uyuşmuyor"), { stored });
  } else {
    sweepUploads();
    mkdirSync(uploadDir(), { recursive: true });
    name = `${randomBytes(16).toString("hex")}.mp4`;
  }
  if (declaredLength && stored + declaredLength > limit) throw tooLarge();
  const path = join(uploadDir(), name);
  const out = createWriteStream(path, { flags: stored ? "a" : "w" });
  let bytes = 0;
  try {
    await new Promise<void>((resolve, reject) => {
      body.on("data", (chunk: Buffer) => {
        bytes += chunk.length;
        if (bytes > partLimit || stored + bytes > limit) {
          body.pause();
          reject(bytes > partLimit ? new UploadError(413, "part_too_large", `Bir parça en fazla ${Math.round(partLimit / 1048576)} MB olabilir.`) : tooLarge());
          return;
        }
        if (!out.write(chunk)) { body.pause(); out.once("drain", () => body.resume()); }
      });
      let ended = false;
      body.on("end", () => { ended = true; out.end(() => resolve()); });
      body.on("error", reject);
      // A dropped connection closes the request without "end": undo the half part so the retry starts clean.
      body.on("close", () => { if (!ended) reject(new UploadError(400, "upload_aborted", "Yükleme yarıda kesildi")); });
      out.on("error", (e: any) => reject(e?.code === "ENOSPC" ? new UploadError(507, "upload_no_space", "Sunucuda yer kalmadı; daha kısa bir video deneyin.") : e));
    });
  } catch (e) {
    out.destroy();
    if (stored) { try { truncateSync(path, stored); } catch { /* keep what was there */ } }
    else { try { unlinkSync(path); } catch { /* not written */ } }
    throw e;
  }
  const total = stored + bytes;
  if (!stored && bytes < 1024) {
    try { unlinkSync(path); } catch { /* ignore */ }
    throw new UploadError(400, "upload_empty", "Video dosyası boş ya da çok küçük.");
  }
  try { const now = new Date(); utimesSync(path, now, now); } catch { /* ttl only */ }
  return { name, bytes: total };
}

export function openUpload(name: string): { stream: Readable; bytes: number } | undefined {
  if (!UPLOAD_NAME_RE.test(name)) return undefined;
  const path = join(uploadDir(), name);
  try {
    const st = statSync(path);
    return { stream: createReadStream(path), bytes: st.size };
  } catch { return undefined; }
}
