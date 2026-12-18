// Video generation (formerly the separate NEXORA app): the app's Video panel asks for a short
// video, the server dispatches APEX `generate-video.yml` (media/video_pipeline.py) and reads its state back from
// GitHub. Stateless like dubbing: the job id lives in the run name "Video <id>", the result in the
// artifact "video-<id>".
import { randomBytes } from "node:crypto";
import { DubError, type VideoStream, extractFromZip, gh, ghJson, streamArtifactFile } from "./dubbing.js";
import { HAPPYWAN_ID_RE, happyWanFile, happyWanStatus, startHappyWan } from "./happywan.js";

const GH_VIDEO_ID_RE = /^[a-f0-9]{12}$/;
/** GitHub workflow jobs (12 hex) or HappyWan jobs on fal ("hw-" + request id). */
export const VIDEO_ID_RE = { test: (id: string) => GH_VIDEO_ID_RE.test(id) || HAPPYWAN_ID_RE.test(id) };
const workflow = () => process.env.VIDEO_WORKFLOW || "generate-video.yml";
const ref = () => process.env.VIDEO_GITHUB_REF || process.env.DUB_GITHUB_REF || "main";
const maxVideoBytes = () => Number(process.env.VIDEO_MAX_MB || 2048) * 1024 * 1024;

export interface VideoRequest { prompt: string; aspect: "9:16" | "16:9"; durationSeconds: number; voice: "erkek" | "kadın"; publish?: boolean; style?: "story" | "shorts" | "explainer" | "kinetic" | "happywan"; imageUrl?: string }

export async function startVideo(req: VideoRequest): Promise<{ id: string }> {
  // "HappyWan ile …" in a chat order picks it too (owner 2026-12-09).
  if (req.style === "happywan" || (!req.style && /happy\s*-?wan/i.test(req.prompt || ""))) return startHappyWan(req);
  const id = randomBytes(6).toString("hex");
  const res = await gh(`actions/workflows/${encodeURIComponent(workflow())}/dispatches`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      ref: ref(),
      // `publish` and `style` are only sent when asked, so an older generate-video.yml without that input keeps working.
      inputs: { job_id: id, prompt: req.prompt, aspect: req.aspect, duration: String(req.durationSeconds), voice: req.voice, ...(req.publish ? { publish: "true" } : {}), ...(req.style ? { style: req.style } : {}), ...(req.imageUrl ? { image_url: req.imageUrl } : {}) },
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
  if (HAPPYWAN_ID_RE.test(id)) return happyWanStatus(id);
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

export async function videoFile(id: string): Promise<VideoStream> {
  if (HAPPYWAN_ID_RE.test(id)) return happyWanFile(id);
  const run = await findRun(id);
  const usable = run?.status === "completed" && (run.conclusion === "success" || (run.conclusion === "failure" && await onlyPublishFailed(run.id)));
  if (!usable) throw new DubError(409, "video_not_ready", "Video henüz hazır değil.");
  const artifact = await findArtifact(run.id, id);
  if (!artifact) throw new DubError(410, "video_expired", "Video bulunamadı veya süresi doldu (7 gün saklanır).");
  if (artifact.size_in_bytes > maxVideoBytes()) throw new DubError(413, "video_too_large", "Video 2 GB'tan büyük.");
  return streamArtifactFile(artifact.id, "video.mp4", new DubError(502, "video_missing", "Artifact içinde video yok."));
}

// Autopilot (APEX autopilot.yml): every 4 hours a 60 s video on a current topic goes to the owner's
// TikTok, Reels and Shorts (public, owner decision 2026-11-26). OFF until the owner presses Başla
// (owner 2026-12-18): only the repository variable AUTOPILOT_ON="true" lets it run. The app's Başla/Durdur
// sets that variable, enables/disables the workflow and, on Başla, starts one run now (token needs Actions +
// Variables read/write on the repo). Everything runs on GitHub; the video never passes through Render.
const autopilotWorkflow = () => process.env.VIDEO_AUTOPILOT_WORKFLOW || "autopilot.yml";
const AUTOPILOT_VAR = "AUTOPILOT_ON";
const AUTOPILOT_ON_TITLE = "Otomatik video";

export interface AutopilotRun { status: VideoState; at: string; runUrl: string; conclusion?: string }
export interface AutopilotStatus { available: boolean; enabled: boolean; runs: AutopilotRun[] }

const runState = (r: any): VideoState =>
  r.status !== "completed" ? (r.status === "in_progress" ? "running" : "queued") : r.conclusion === "success" ? "done" : "failed";

const variablesDenied = () => new DubError(502, "autopilot_denied", "GitHub reddetti: token'a APEX için Variables okuma/yazma izni ekle.");

async function autopilotVar(): Promise<boolean> {
  const res = await gh(`actions/variables/${AUTOPILOT_VAR}`).catch(e => { if (e instanceof DubError && e.code === "dub_github_denied") throw variablesDenied(); throw e; });
  // Off until the owner presses Başla (owner 2026-12-18: "ben başla dediğim zaman başlayacak").
  if (res.status === 404) return false;
  if (!res.ok) throw new DubError(502, "video_github_error", `GitHub API HTTP ${res.status}`);
  return String((await res.json()).value).trim() === "true";
}

export async function autopilotStatus(): Promise<AutopilotStatus> {
  const wf = await gh(`actions/workflows/${encodeURIComponent(autopilotWorkflow())}`);
  if (wf.status === 404) return { available: false, enabled: false, runs: [] };
  if (!wf.ok) throw new DubError(502, "video_github_error", `GitHub API HTTP ${wf.status}`);
  const info = await wf.json();
  const on = await autopilotVar();
  const data = await ghJson(`actions/workflows/${encodeURIComponent(autopilotWorkflow())}/runs?per_page=20`);
  // Runs while the switch was off are named "Otomatik video (kapalı)" and made nothing: leave them out.
  const runs = (data.workflow_runs || []).filter((r: any) => r.display_title === AUTOPILOT_ON_TITLE).slice(0, 5).map((r: any) => ({
    status: runState(r), at: r.run_started_at || r.created_at, runUrl: r.html_url,
    ...(r.status === "completed" && r.conclusion !== "success" ? { conclusion: r.conclusion } : {}),
  }));
  return { available: true, enabled: on && info.state === "active", runs };
}

export async function setAutopilot(enabled: boolean): Promise<AutopilotStatus> {
  const wfPath = `actions/workflows/${encodeURIComponent(autopilotWorkflow())}`;
  const wf = await gh(wfPath);
  if (wf.status === 404) throw new DubError(409, "autopilot_missing", "Otomatik video iş akışı (autopilot.yml) henüz APEX main dalında yok.");
  const value = enabled ? "true" : "false";
  const send = (path: string, method: string) => gh(path, { method, headers: { "content-type": "application/json" }, body: JSON.stringify({ name: AUTOPILOT_VAR, value }) })
    .catch(e => { if (e instanceof DubError && e.code === "dub_github_denied") throw variablesDenied(); throw e; });
  let res = await send(`actions/variables/${AUTOPILOT_VAR}`, "PATCH");
  if (res.status === 404) res = await send("actions/variables", "POST");
  if (!res.ok) throw new DubError(502, "autopilot_failed", `Otomatik video ${enabled ? "açılamadı" : "kapatılamadı"} (GitHub HTTP ${res.status}).`);
  const sw = await gh(`${wfPath}/${enabled ? "enable" : "disable"}`, { method: "PUT" });
  if (!sw.ok) throw new DubError(502, "autopilot_failed", `Otomatik video ${enabled ? "açılamadı" : "kapatılamadı"} (GitHub HTTP ${sw.status}).`);
  // Başla makes the first video right away instead of waiting for the next 4-hour slot.
  if (enabled) {
    const run = await gh(`${wfPath}/dispatches`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ ref: ref() }) });
    if (!run.ok) throw new DubError(502, "autopilot_failed", `Otomatik video açıldı ama ilk video başlatılamadı (GitHub HTTP ${run.status}).`);
  }
  return autopilotStatus();
}
