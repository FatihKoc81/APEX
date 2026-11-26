// Video generation (formerly the separate NEXORA app): the app's Video panel asks for a short
// video, the server dispatches APEX `generate-video.yml` (media/video_pipeline.py) and reads its state back from
// GitHub. Stateless like dubbing: the job id lives in the run name "Video <id>", the result in the
// artifact "video-<id>".
import { randomBytes } from "node:crypto";
import { DubError, extractFromZip, gh, ghJson } from "./dubbing.js";

export const VIDEO_ID_RE = /^[a-f0-9]{12}$/;
const workflow = () => process.env.VIDEO_WORKFLOW || "generate-video.yml";
const ref = () => process.env.VIDEO_GITHUB_REF || process.env.DUB_GITHUB_REF || "main";
const maxVideoBytes = () => Number(process.env.VIDEO_MAX_MB || 150) * 1024 * 1024;

export interface VideoRequest { prompt: string; aspect: "9:16" | "16:9"; durationSeconds: number; voice: "erkek" | "kadın" }

export async function startVideo(req: VideoRequest): Promise<{ id: string }> {
  const id = randomBytes(6).toString("hex");
  const res = await gh(`actions/workflows/${encodeURIComponent(workflow())}/dispatches`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      ref: ref(),
      inputs: { job_id: id, prompt: req.prompt, aspect: req.aspect, duration: String(req.durationSeconds), voice: req.voice },
    }),
  }, "Video iş akışı bulunamadı (generate-video.yml main dalında olmalı).");
  if (!res.ok) throw new DubError(502, "video_dispatch_failed", `Video başlatılamadı (GitHub HTTP ${res.status}).`);
  return { id };
}

export type VideoState = "pending" | "queued" | "running" | "done" | "failed";
export interface VideoStatus { id: string; status: VideoState; step?: string; conclusion?: string; runUrl?: string; videoReady?: boolean }

async function findRun(id: string): Promise<any | undefined> {
  const data = await ghJson(`actions/workflows/${encodeURIComponent(workflow())}/runs?event=workflow_dispatch&per_page=50`);
  return (data.workflow_runs || []).find((r: any) => r.display_title === `Video ${id}`);
}

async function findArtifact(runId: number, id: string): Promise<any | undefined> {
  const data = await ghJson(`actions/runs/${runId}/artifacts?per_page=20`);
  return (data.artifacts || []).find((a: any) => a.name === `video-${id}` && !a.expired);
}

export async function videoStatus(id: string): Promise<VideoStatus> {
  const run = await findRun(id);
  if (!run) return { id, status: "pending" };
  const base = { id, runUrl: run.html_url };
  if (run.status !== "completed") {
    if (run.status !== "in_progress") return { ...base, status: "queued" };
    let step: string | undefined;
    try {
      const jobs = await ghJson(`actions/runs/${run.id}/jobs`);
      step = jobs.jobs?.[0]?.steps?.find((s: any) => s.status === "in_progress")?.name;
    } catch { /* step is a nicety */ }
    return { ...base, status: "running", step };
  }
  if (run.conclusion !== "success") return { ...base, status: "failed", conclusion: run.conclusion };
  return { ...base, status: "done", videoReady: Boolean(await findArtifact(run.id, id)) };
}

export async function videoFile(id: string): Promise<Buffer> {
  const run = await findRun(id);
  if (!run || run.status !== "completed" || run.conclusion !== "success") throw new DubError(409, "video_not_ready", "Video henüz hazır değil.");
  const artifact = await findArtifact(run.id, id);
  if (!artifact) throw new DubError(410, "video_expired", "Video bulunamadı veya süresi doldu (7 gün saklanır).");
  if (artifact.size_in_bytes > maxVideoBytes()) throw new DubError(413, "video_too_large", "Video uygulamaya indirilemeyecek kadar büyük; GitHub Actions sayfasından indir.");
  const res = await gh(`actions/artifacts/${artifact.id}/zip`);
  if (!res.ok) throw new DubError(502, "video_download_failed", `Video indirilemedi (HTTP ${res.status}).`);
  const video = extractFromZip(Buffer.from(await res.arrayBuffer()), "video.mp4");
  if (!video) throw new DubError(502, "video_missing", "Artifact içinde video yok.");
  return video;
}
