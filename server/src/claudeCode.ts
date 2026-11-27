// Claude Code on demand (owner request 2026-11-27): "Claude, ARENA deposunda giriş ekranını düzelt"
// in the app dispatches APEX `claude-task.yml`, which runs Claude Code on that repository and opens a
// PR on branch claude/<id>. Stateless like dubbing: the run name is "Claude <id> <repo>", the PR is
// looked up on GitHub. Merging stays the owner's decision.
import { randomBytes } from "node:crypto";
import { DubError, gh, ghJson } from "./dubbing.js";

export const CLAUDE_ID_RE = /^[a-f0-9]{12}$/;
const OWNER = () => (process.env.GITHUB_REPOSITORY || "FatihKoc81/APEX").split("/")[0];
const workflow = () => process.env.CLAUDE_TASK_WORKFLOW || "claude-task.yml";
const ref = () => process.env.CLAUDE_TASK_REF || process.env.DUB_GITHUB_REF || "main";

export interface ClaudeOrder { repo: string; prompt: string }

const REPO_WORD = "([A-Za-z0-9._-]{1,100})";
const REPO_SUFFIX = "(?:deposunda|deposuna|deposunu|deposu|reposunda|reposuna|repoda|repo'?sunda|projesinde|projesine|projesini|uygulamasında|uygulamasına|uygulamasını)";

/**
 * "Claude, ARENA deposunda X yap" / "/claude ARENA: X" / "claude code F-SPEED projesinde X" → order.
 * Only messages that START by addressing Claude; questions about Claude stay chat. Without a repo
 * name the order goes to APEX itself.
 */
export function parseClaudeOrder(text: string): ClaudeOrder | null {
  const m = text.trim().match(/^\/?claude(?:\s+code)?\s*[,:;!-]?\s+([\s\S]+)$/i);
  if (!m) return null;
  let rest = m[1].trim();
  if (!rest || /\?\s*$/.test(rest)) return null;
  let repo = "APEX";
  const colon = rest.match(new RegExp(`^${REPO_WORD}\\s*:\\s+([\\s\\S]+)$`));
  const suffix = rest.match(new RegExp(`(?:^|\\s)${REPO_WORD}(?:\\s+|['’])${REPO_SUFFIX}(?=\\s|$|[,.])`, "i"));
  if (colon) { repo = colon[1]; rest = colon[2].trim(); }
  else if (suffix) repo = suffix[1];
  repo = repo.replace(/^.*\//, "").replace(/\.git$/, "");
  if (/^(apex|kendi|kendin|kendini)$/i.test(repo)) repo = "APEX";
  if (rest.length < 3) return null;
  return { repo, prompt: rest.slice(0, 6000) };
}

export async function startClaude(order: ClaudeOrder): Promise<{ id: string; repo: string }> {
  if (!/^[A-Za-z0-9._-]{1,100}$/.test(order.repo)) throw new DubError(400, "invalid_repo", "Geçersiz depo adı.");
  const id = randomBytes(6).toString("hex");
  const res = await gh(`actions/workflows/${encodeURIComponent(workflow())}/dispatches`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ ref: ref(), inputs: { job_id: id, repo: order.repo, prompt: order.prompt } }),
  }, "Claude iş akışı bulunamadı (claude-task.yml APEX main dalında olmalı).");
  if (!res.ok) throw new DubError(502, "claude_dispatch_failed", `Claude başlatılamadı (GitHub HTTP ${res.status}).`);
  return { id, repo: order.repo };
}

export type ClaudeState = "pending" | "queued" | "running" | "done" | "failed";
export interface ClaudeStatus { id: string; status: ClaudeState; repo?: string; step?: string; conclusion?: string; runUrl?: string; pullRequest?: string }

export async function claudeStatus(id: string): Promise<ClaudeStatus> {
  const data = await ghJson(`actions/workflows/${encodeURIComponent(workflow())}/runs?event=workflow_dispatch&per_page=50`);
  const run = (data.workflow_runs || []).find((r: any) => String(r.display_title || "").startsWith(`Claude ${id} `));
  if (!run) return { id, status: "pending" };
  const repo = String(run.display_title).split(" ")[2] || "APEX";
  const base = { id, repo, runUrl: run.html_url };
  if (run.status !== "completed") {
    if (run.status !== "in_progress") return { ...base, status: "queued" };
    let step: string | undefined;
    try { step = (await ghJson(`actions/runs/${run.id}/jobs`)).jobs?.[0]?.steps?.find((s: any) => s.status === "in_progress")?.name; } catch { /* nicety */ }
    return { ...base, status: "running", step };
  }
  if (run.conclusion !== "success") return { ...base, status: "failed", conclusion: run.conclusion };
  let pullRequest: string | undefined;
  try {
    const res = await gh(`https://api.github.com/repos/${OWNER()}/${repo}/pulls?head=${encodeURIComponent(`${OWNER()}:claude/${id}`)}&state=all`);
    if (res.ok) pullRequest = (await res.json())?.[0]?.html_url;
  } catch { /* the PR link is a nicety; the run page has it too */ }
  return { ...base, status: "done", pullRequest };
}

export function claudeReply(id: string, repo: string): string {
  return `Claude Code'a ilettim (iş ${id}, depo ${repo}). Claude CEO olarak işi önce APEX'in ücretsiz ekibine ` +
    `(OpenCode, Groq, Gemini, OpenRouter) dağıtacak; onların yapamadığını OpenAI ya da kendisi yapacak. Bitince` claude/${id} dalında bir PR açacak; ` +
    `birleştirme kararı sende. Durumu sormak için “claude durum ${id}” yaz.`;
}

/** "claude durum <id>" → id */
export function parseClaudeStatusQuery(text: string): string | null {
  const m = text.trim().match(/^\/?claude\s+(?:durum|durumu|status)\s+([a-f0-9]{12})\b/i);
  return m ? m[1] : null;
}

export function describeClaudeStatus(s: ClaudeStatus): string {
  switch (s.status) {
    case "pending": return `İş ${s.id} henüz GitHub'da görünmüyor; birkaç saniye sonra tekrar sor.`;
    case "queued": return `İş ${s.id} (${s.repo}) sırada bekliyor. ${s.runUrl}`;
    case "running": return `Claude ${s.repo} deposunda çalışıyor${s.step ? ` (adım: ${s.step})` : ""}. ${s.runUrl}`;
    case "failed": return `İş ${s.id} başarısız oldu (${s.conclusion}). Kayıtlar: ${s.runUrl}`;
    case "done": return s.pullRequest ? `Claude bitirdi. PR: ${s.pullRequest}` : `Claude bitirdi ama PR yok (değişiklik gerekmedi ya da açılamadı). ${s.runUrl}`;
  }
}
