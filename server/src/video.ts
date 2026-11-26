// Video generation (formerly the separate NEXORA app): the app's Video panel asks for a short
// video, the server dispatches VIDEO-OTOMASYON `generate-video.yml` and reads its state back from
// GitHub. Stateless like dubbing: the job id lives in the run name "Video <id>", the result in the
// artifact "video-<id>".
import { randomBytes } from "node:crypto";
import { DubError, extractFromZip, gh, ghJson } from "./dubbing.js";

export const VIDEO_ID_RE = /^[a-f0-9]{12}$/;
const workflow = () => process.env.VIDEO_WORKFLOW || "generate-video.yml";
const ref = () => process.env.VIDEO_GITHUB_REF || process.env.DUB_GITHUB_REF || "main";
const maxVideoBytes = () => Number(process.env.VIDEO_MAX_MB || 150) * 1024 * 1024;

export interface VideoRequest { prompt: string; aspect: "9:16" | "16:9"; durationSeconds: number; voice: "erkek" | "kadın"; publish?: boolean }

export async function startVideo(req: VideoRequest): Promise<{ id: string }> {
  const id = randomBytes(6).toString("hex");
  const res = await gh(`actions/workflows/${encodeURIComponent(workflow())}/dispatches`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      ref: ref(),
      // `publish` is only sent when asked, so an older generate-video.yml without that input keeps working.
      inputs: { job_id: id, prompt: req.prompt, aspect: req.aspect, duration: String(req.durationSeconds), voice: req.voice, ...(req.publish ? { publish: "true" } : {}) },
    }),
  }, "Video iş akışı bulunamadı (generate-video.yml main dalında olmalı).");
  if (!res.ok) throw new DubError(502, "video_dispatch_failed", `Video başlatılamadı (GitHub HTTP ${res.status}).`);
  return { id };
}

export type VideoState = "pending" | "queued" | "running" | "done" | "failed";
export interface VideoStatus { id: string; status: VideoState; step?: string; conclusion?: string; runUrl?: string; videoReady?: boolean; publishFailed?: boolean }

// The publish step of generate-video.yml; when only it failed the video itself is still usable.
const PUBLISH_STEP = /^Yayınla/;

async function onlyPublishFailed(runId: number): Promise<boolean> {
  try {
    const jobs = await ghJson(`actions/runs/${runId}/jobs`);
    const failed = (jobs.jobs || []).flatMap((j: any) => j.steps || []).filter((st: any) => st.conclusion === "failure");
    return failed.length > 0 && failed.every((st: any) => PUBLISH_STEP.test(st.name || ""));
  } catch { return false; }
}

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
  if (run.conclusion !== "success") {
    if (run.conclusion === "failure" && await onlyPublishFailed(run.id)) {
      return { ...base, status: "done", publishFailed: true, videoReady: Boolean(await findArtifact(run.id, id)) };
    }
    return { ...base, status: "failed", conclusion: run.conclusion };
  }
  return { ...base, status: "done", videoReady: Boolean(await findArtifact(run.id, id)) };
}

export async function videoFile(id: string): Promise<Buffer> {
  const run = await findRun(id);
  const usable = run?.status === "completed" && (run.conclusion === "success" || (run.conclusion === "failure" && await onlyPublishFailed(run.id)));
  if (!usable) throw new DubError(409, "video_not_ready", "Video henüz hazır değil.");
  const artifact = await findArtifact(run.id, id);
  if (!artifact) throw new DubError(410, "video_expired", "Video bulunamadı veya süresi doldu (7 gün saklanır).");
  if (artifact.size_in_bytes > maxVideoBytes()) throw new DubError(413, "video_too_large", "Video uygulamaya indirilemeyecek kadar büyük; GitHub Actions sayfasından indir.");
  const res = await gh(`actions/artifacts/${artifact.id}/zip`);
  if (!res.ok) throw new DubError(502, "video_download_failed", `Video indirilemedi (HTTP ${res.status}).`);
  const video = extractFromZip(Buffer.from(await res.arrayBuffer()), "video.mp4");
  if (!video) throw new DubError(502, "video_missing", "Artifact içinde video yok.");
  return video;
}

// Hourly autopilot (VIDEO-OTOMASYON autopilot.yml): it makes a video every hour and uploads it to the
// owner's TikTok, Reels and Shorts. The app switches it on/off by enabling/disabling that workflow
// (Actions write, the same token as dispatching).
const autopilotWorkflow = () => process.env.VIDEO_AUTOPILOT_WORKFLOW || "autopilot.yml";

export interface AutopilotRun { status: VideoState; at: string; runUrl: string; conclusion?: string }
export interface AutopilotStatus { available: boolean; enabled: boolean; runs: AutopilotRun[] }

const runState = (r: any): VideoState =>
  r.status !== "completed" ? (r.status === "in_progress" ? "running" : "queued") : r.conclusion === "success" ? "done" : "failed";

export async function autopilotStatus(): Promise<AutopilotStatus> {
  const wf = await gh(`actions/workflows/${encodeURIComponent(autopilotWorkflow())}`);
  if (wf.status === 404) return { available: false, enabled: false, runs: [] };
  if (!wf.ok) throw new DubError(502, "video_github_error", `GitHub API HTTP ${wf.status}`);
  const info = await wf.json();
  const data = await ghJson(`actions/workflows/${encodeURIComponent(autopilotWorkflow())}/runs?per_page=5`);
  const runs = (data.workflow_runs || []).map((r: any) => ({
    status: runState(r), at: r.run_started_at || r.created_at, runUrl: r.html_url,
    ...(r.status === "completed" && r.conclusion !== "success" ? { conclusion: r.conclusion } : {}),
  }));
  return { available: true, enabled: info.state === "active", runs };
}

export async function setAutopilot(enabled: boolean): Promise<AutopilotStatus> {
  const res = await gh(`actions/workflows/${encodeURIComponent(autopilotWorkflow())}/${enabled ? "enable" : "disable"}`, { method: "PUT" });
  if (res.status === 404) throw new DubError(409, "autopilot_missing", "Saatlik otomatik video iş akışı (autopilot.yml) henüz VIDEO-OTOMASYON main dalında yok.");
  if (!res.ok) throw new DubError(502, "autopilot_failed", `Otomatik video ${enabled ? "açılamadı" : "kapatılamadı"} (GitHub HTTP ${res.status}).`);
  return autopilotStatus();
}
