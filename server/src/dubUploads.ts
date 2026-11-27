// Dubbing source uploads (2026-11-27): YouTube blocks GitHub's and Kaggle's datacenter IPs and the owner
// has no computer to export cookies, so the app can send the video file itself. The file is streamed to
// the instance's temp disk under an unguessable name and served back at /dub/source/<name>.mp4 for the
// workflow's "Kaynak videoyu indir" step, which copies it into a private Kaggle dataset within seconds.
// Render's disk is ephemeral; the file only has to live until that step runs (deleted after a few hours).
import { createReadStream, createWriteStream, mkdirSync, readdirSync, statSync, unlinkSync } from "node:fs";
import { randomBytes } from "node:crypto";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { Readable } from "node:stream";

export const UPLOAD_NAME_RE = /^[a-f0-9]{32}\.mp4$/;
export const uploadDir = () => process.env.DUB_UPLOAD_DIR || join(tmpdir(), "apex-dub-uploads");
export const maxUploadBytes = () => Number(process.env.DUB_UPLOAD_MAX_MB || 300) * 1024 * 1024;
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

/** Streams the request body to disk; rejects bodies over the size limit without buffering them. */
export async function saveUpload(body: Readable, declaredLength?: number): Promise<{ name: string; bytes: number }> {
  const limit = maxUploadBytes();
  if (declaredLength && declaredLength > limit) throw new UploadError(413, "upload_too_large", `Video en fazla ${Math.round(limit / 1048576)} MB olabilir.`);
  sweepUploads();
  mkdirSync(uploadDir(), { recursive: true });
  const name = `${randomBytes(16).toString("hex")}.mp4`;
  const path = join(uploadDir(), name);
  const out = createWriteStream(path);
  let bytes = 0;
  try {
    await new Promise<void>((resolve, reject) => {
      body.on("data", (chunk: Buffer) => {
        bytes += chunk.length;
        if (bytes > limit) {
          body.pause();
          reject(new UploadError(413, "upload_too_large", `Video en fazla ${Math.round(limit / 1048576)} MB olabilir.`));
          return;
        }
        if (!out.write(chunk)) { body.pause(); out.once("drain", () => body.resume()); }
      });
      body.on("end", () => out.end(() => resolve()));
      body.on("error", reject);
      out.on("error", reject);
    });
  } catch (e) {
    out.destroy();
    try { unlinkSync(path); } catch { /* not written */ }
    throw e;
  }
  if (bytes < 1024) {
    try { unlinkSync(path); } catch { /* ignore */ }
    throw new UploadError(400, "upload_empty", "Video dosyası boş ya da çok küçük.");
  }
  return { name, bytes };
}

export function openUpload(name: string): { stream: Readable; bytes: number } | undefined {
  if (!UPLOAD_NAME_RE.test(name)) return undefined;
  const path = join(uploadDir(), name);
  try {
    const st = statSync(path);
    return { stream: createReadStream(path), bytes: st.size };
  } catch { return undefined; }
}
