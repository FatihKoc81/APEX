// HappyWan (Alibaba, Wan 4; owner 2026-12-09 after a 45 s single-shot clip on X): real AI video with sound,
// 2–45 s in one pass. Runs on fal.ai's queue (FAL_KEY, pay per second of video), so no GitHub workflow is involved.
// Stateless: the job id is "hw-" + fal's request id; status and the MP4 are read back from fal.
import { Readable } from "node:stream";
import { DubError, type VideoStream } from "./dubbing.js";

export const HAPPYWAN_ID_RE = /^hw-[0-9a-f-]{36}$/;
const APP = "alibaba/happy-wan";
const base = () => (process.env.FAL_QUEUE_URL || "https://queue.fal.run").replace(/\/+$/, "");
const key = () => process.env.FAL_KEY?.trim() || process.env.FAL_API_KEY?.trim();
const resolution = () => (process.env.HAPPYWAN_RESOLUTION === "480p" ? "480p" : "720p");

export interface HappyWanRequest { prompt: string; aspect: "9:16" | "16:9"; durationSeconds: number; imageUrl?: string }

function auth(): Record<string, string> {
  const k = key();
  if (!k) throw new DubError(503, "happywan_unconfigured", "HappyWan için Render'a FAL_KEY eklenmeli (fal.ai → API Keys).");
  return { authorization: `Key ${k}` };
}

async function fal(path: string, init: RequestInit = {}): Promise<any> {
  const res = await fetch(`${base()}/${path}`, { ...init, headers: { ...auth(), ...(init.headers as any) }, signal: AbortSignal.timeout(30_000) });
  if (res.status === 401 || res.status === 402 || res.status === 403) {
    // fal answers 403 "User is locked. Reason: Exhausted balance" when the account has no credit.
    const text = (await res.text().catch(() => "")).toLowerCase();
    if (res.status === 402 || /balance|credit|locked|billing|payment/.test(text)) throw new DubError(402, "happywan_no_credit", "fal.ai bakiyesi yok: fal.ai → Billing'den bakiye yükle.");
    throw new DubError(502, "happywan_denied", "fal.ai anahtarı reddedildi (FAL_KEY yanlış ya da eksik kopyalanmış).");
  }
  if (!res.ok) throw new DubError(502, "happywan_failed", `HappyWan hatası (fal HTTP ${res.status}).`);
  return res.json();
}

export async function startHappyWan(req: HappyWanRequest): Promise<{ id: string }> {
  const endpoint = req.imageUrl ? "image-to-video" : "text-to-video";
  const body: Record<string, unknown> = {
    prompt: req.prompt || "Sinematik, gerçekçi kısa bir sahne",
    duration: Math.max(2, Math.min(45, Math.round(req.durationSeconds))),
    resolution: resolution(),
    aspect_ratio: req.aspect,
    ...(req.imageUrl ? { start_image_url: req.imageUrl } : {}),
  };
  const data = await fal(`${APP}/${endpoint}`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body) });
  const rid = String(data.request_id || "");
  if (!/^[0-9a-f-]{36}$/.test(rid)) throw new DubError(502, "happywan_failed", "HappyWan iş kimliği alınamadı.");
  return { id: `hw-${rid}` };
}

const rid = (id: string) => id.slice(3);

export async function happyWanStatus(id: string): Promise<{ id: string; status: "queued" | "running" | "done" | "failed"; step?: string; videoReady?: boolean }> {
  const s = await fal(`${APP}/requests/${rid(id)}/status`);
  if (s.status === "IN_QUEUE") return { id, status: "queued", step: s.queue_position != null ? `Sırada (${s.queue_position})` : "Sırada" };
  if (s.status === "IN_PROGRESS") return { id, status: "running", step: "HappyWan video üretiyor" };
  if (s.status === "COMPLETED") {
    if (s.error) return { id, status: "failed", step: String(s.error).slice(0, 200) };
    return { id, status: "done", videoReady: true };
  }
  return { id, status: "failed" };
}

export async function happyWanFile(id: string): Promise<VideoStream> {
  const out = await fal(`${APP}/requests/${rid(id)}`);
  const url = out?.video?.url;
  if (!url) throw new DubError(409, "video_not_ready", "Video henüz hazır değil.");
  const res = await fetch(url, { signal: AbortSignal.timeout(10 * 60_000) });
  if (!res.ok || !res.body) throw new DubError(410, "video_expired", "HappyWan videosu indirilemedi.");
  return { size: Number(res.headers.get("content-length") || 0), stream: Readable.fromWeb(res.body as any) };
}
