/**
 * Owner 2026-12-17 ("Ben emir vermeyeceğim, sen vereceksin" → "Ayarla"): APEX takes F-SPEED jobs from GitHub issues,
 * so an order can be given without the phone. Every APEX_ISSUE_POLL_MIN minutes it reads open issues that carry the
 * label APEX_ISSUE_LABEL ("apex") and were opened by the repo owner (APEX_ISSUE_AUTHORS), starts one task per issue
 * (the F-SPEED rule in repolanes.ts: ChatGPT, feature/… or fix/… branch, PR, 8 turns, never main), takes the label
 * off and comments. At most APEX_ISSUE_DAILY_MAX issues a day; the rest keep their label for the next day.
 */
import { db } from "./db.js";
import { log, sanitizeError } from "./logger.js";
import { commentIssue, listIssueJobs, removeIssueLabel, type IssueJob } from "./github.js";
import { createTask } from "./worker.js";
import { stateStore } from "./blobstore.js";

export const ISSUE_MARK = "APEX-ISSUE";
const list = (v: string | undefined, d: string) => (v ?? d).split(",").map(s => s.trim()).filter(Boolean);

export function issueConfig() {
  const repos = list(process.env.APEX_ISSUE_REPOS, "F-SPEED").filter(r => r.toLowerCase() !== "none");
  return {
    repos,
    label: (process.env.APEX_ISSUE_LABEL || "apex").trim(),
    authors: list(process.env.APEX_ISSUE_AUTHORS, ""),
    dailyMax: Math.max(0, Number(process.env.APEX_ISSUE_DAILY_MAX ?? 5) || 0),
    pollMin: Math.max(1, Number(process.env.APEX_ISSUE_POLL_MIN ?? 5) || 5),
  };
}

/** The order text the task runs; carries a marker so the PR can close the issue. */
export function issueOrder(job: IssueJob) {
  const short = job.repo.split("/").pop()!;
  return `${short} deposu için GitHub issue #${job.number} (${ISSUE_MARK} ${job.repo}#${job.number}): ${job.title.trim()}\n\n${job.body.trim().slice(0, 6000)}`;
}
export function issueRefFrom(order: string): { repo: string; number: number } | null {
  const m = order.match(new RegExp(`${ISSUE_MARK} ([\\w.-]+\\/[\\w.-]+)#(\\d+)`));
  return m ? { repo: m[1], number: Number(m[2]) } : null;
}
export function issueJobsToday(now = new Date()): number {
  const day = now.toISOString().slice(0, 10);
  const row = db.prepare("SELECT COUNT(*) AS n FROM tasks WHERE created_at >= ? AND instruction LIKE ?").get(`${day}T00:00:00`, `%${ISSUE_MARK} %`) as any;
  return Number(row?.n || 0);
}

/**
 * Issues already turned into tasks, kept in the state store (R2), so an issue runs once even when the token
 * cannot take its label off (2026-12-17: Render's GITHUB_TOKEN has no Issues permission → "Resource not accessible").
 */
const HANDLED_KEY = "issues/handled.json";
async function loadHandled(): Promise<Set<string>> {
  const raw = await stateStore().get(HANDLED_KEY);
  return new Set(raw ? (JSON.parse(raw.toString("utf8")) as string[]) : []);
}
async function saveHandled(set: Set<string>) {
  await stateStore().put(HANDLED_KEY, Buffer.from(JSON.stringify([...set].slice(-500))), "application/json");
}

export type IssueDeps = {
  list: typeof listIssueJobs; unlabel: typeof removeIssueLabel; comment: typeof commentIssue; create: (order: string) => string;
  handled: () => Promise<Set<string>>; saveHandled: (set: Set<string>) => Promise<void>;
};
const realDeps: IssueDeps = { list: listIssueJobs, unlabel: removeIssueLabel, comment: commentIssue, create: o => createTask(o), handled: loadHandled, saveHandled };
let running = false;
/** Last pass, shown in /health (no secrets, error text sanitized). */
export const issueStatus: { lastRun: string | null; lastError: string | null; started: number } = { lastRun: null, lastError: null, started: 0 };

/** One pass; returns the started task ids. */
export async function pollIssueJobs(deps: IssueDeps = realDeps): Promise<string[]> {
  if (running) return [];
  running = true;
  const started: string[] = [];
  try {
    const cfg = issueConfig();
    issueStatus.lastRun = new Date().toISOString(); issueStatus.lastError = null;
    let left = cfg.dailyMax - issueJobsToday();
    const handled = await deps.handled();
    for (const repo of cfg.repos) {
      if (left <= 0) break;
      let jobs: IssueJob[];
      try { jobs = await deps.list(repo, cfg.label, cfg.authors.length ? cfg.authors : undefined); }
      catch (e) { issueStatus.lastError = `liste ${repo}: ${sanitizeError(e, 160)}`; log.warn("issues.list_failed", { repo, error: sanitizeError(e) }); continue; }
      for (const job of jobs) {
        if (left <= 0) break;
        const key = `${job.repo}#${job.number}`.toLowerCase();
        if (handled.has(key)) { await deps.unlabel(job.repo, job.number, cfg.label).catch(() => undefined); continue; }
        // Record it first: if that fails the issue could run again on every pass, so it waits.
        handled.add(key);
        try { await deps.saveHandled(handled); }
        catch (e) { handled.delete(key); issueStatus.lastError = `kayıt #${job.number}: ${sanitizeError(e, 160)}`; log.warn("issues.save_failed", { issue: job.number, error: sanitizeError(e) }); continue; }
        // The label is also taken off where the token may (needs Issues: write); without it the record above is enough.
        await deps.unlabel(job.repo, job.number, cfg.label)
          .catch(e => log.warn("issues.unlabel_failed", { repo: job.repo, issue: job.number, error: sanitizeError(e) }));
        const id = deps.create(issueOrder(job));
        started.push(id); left--; issueStatus.started++;
        log.info("issues.task_started", { repo: job.repo, issue: job.number, taskId: id });
        await deps.comment(job.repo, job.number, `APEX bu işi aldı (görev \`${id}\`). Kod ayrı bir dalda yazılacak, iş bitince PR bağlantısı buraya eklenecek. \`main\`'e doğrudan yazılmaz.`)
          .catch(e => { issueStatus.lastError = `yorum #${job.number}: ${sanitizeError(e, 160)}`; log.warn("issues.comment_failed", { issue: job.number, error: sanitizeError(e) }); });
      }
    }
  } finally { running = false; }
  return started;
}

export function startIssueJobs() {
  const cfg = issueConfig();
  if (!cfg.repos.length || process.env.APEX_ISSUE_JOBS === "false") return;
  const tick = () => { void pollIssueJobs().catch(e => { issueStatus.lastError = sanitizeError(e, 160); log.warn("issues.poll_failed", { error: sanitizeError(e) }); }); };
  setTimeout(tick, 30_000).unref();
  setInterval(tick, cfg.pollMin * 60_000).unref();
}
