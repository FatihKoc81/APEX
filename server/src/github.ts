// GitHub tools for the APEX executor (owner decision, 2026-11-24):
//  - Every app the owner orders lives in its own new repository under the owner's account
//    (create_repo, then write_files / upload_files to its main branch).
//  - "Kendini güncelle" works on APEX itself (repo "APEX"), but never on main: writes go to a
//    task branch `apex/<task>` and open_pull_request opens a PR. APEX Ship reviews it and the
//    owner merges it (merging stays the owner's approval).
import dotenv from "dotenv";
import { AsyncLocalStorage } from "node:async_hooks";
import { createHash } from "node:crypto";
import {matchOwnerRepository,normalizeOwnerRepoRows,validSourceBranch} from "./ownerTest/repository-catalog.mjs";
import {extractVerifiedOwnerApk,verifyOwnerApk,OWNER_APK_LIMIT} from "./ownerMultiApk.js";
const ownerMultiToken = new AsyncLocalStorage<string>();
import { unzipSync } from "fflate";
import { githubToken } from "./githubAuth.js";
dotenv.config();

const SELF = (process.env.GITHUB_REPOSITORY || "FatihKoc81/APEX").trim();
const OWNER = SELF.split("/")[0];
const SELF_NAME = SELF.split("/")[1];
const BASE = process.env.GITHUB_BRANCH || "main";
// Owner decision (2026-11-24): APEX may change any path of any of the owner's repositories, APEX
// included; the owner's final "birleştir"/"yap" is the only gate. Secret files are still never written
// so keys cannot leak into a repository.
const SECRET_FILE = /(^|\/)(\.env(\.[^/]*)?|[^/]*\.(keystore|jks|pem|key|p12)|id_rsa[^/]*|credentials[^/]*\.json|local\.properties)$/i;
const LIMITS = { fileBytes: 900_000, commitFiles: 300, commitBytes: 40_000_000 };

export type Upload = { name: string; mimeType: string; data: string };
// createdRepos: repositories create_repo made in THIS task; only those take direct writes to main.
export type TaskPullRequest = { repo: string; number: number; url: string; branch: string };
export type ToolContext = { taskId?: string; uploads?: Upload[]; createdRepos?: Set<string>; onPullRequest?: (pr: TaskPullRequest) => void;
  /** Named task branch (repolanes.ts: feature/… or fix/…); default apex/<task>. */ branch?: string };

function token() {
  const t = ownerMultiToken.getStore() || githubToken();
  if (!t) throw new Error("GitHub bağlı değil: APEX menüsünden \"GitHub'a Bağlan\"a dokun.");
  return t;
}
async function gh(path: string, init: RequestInit = {}) {
  const response = await fetch(`https://api.github.com/${path}`, {
    ...init,
    headers: { authorization: `Bearer ${token()}`, accept: "application/vnd.github+json", "x-github-api-version": "2022-11-28", "content-type": "application/json", ...(init.headers || {}) },
  });
  const data: any = await response.json().catch(() => ({}));
  if (!response.ok) {
    const hint = response.status === 403 || response.status === 404
      ? " (GITHUB_TOKEN bu işlem için yetkili olmayabilir: yeni depo için 'Administration: Read and write', dosyalar için 'Contents: Read and write', tüm depolar seçili olmalı)"
      : "";
    throw new Error(`${data.message || `GitHub API HTTP ${response.status}`}${hint}`);
  }
  return data;
}

/** Repository name under the owner's account; "APEX"/"self" means APEX itself. */
export function resolveRepo(raw: unknown): { full: string; self: boolean } {
  const name = String(raw ?? "").trim().replace(/^https?:\/\/github\.com\//i, "").replace(/\.git$/, "");
  const short = name.includes("/") ? name.split("/").pop()! : name;
  if (!short || /^(self|apex)$/i.test(short) || short.toLowerCase() === SELF_NAME.toLowerCase()) return { full: SELF, self: true };
  if (name.includes("/") && name.split("/")[0].toLowerCase() !== OWNER.toLowerCase()) throw new Error(`Yalnızca ${OWNER} hesabındaki depolarda işlem yapılabilir.`);
  if (!/^[A-Za-z0-9._-]{1,100}$/.test(short)) throw new Error("Geçersiz depo adı (harf, rakam, nokta, tire, alt çizgi).");
  return { full: `${OWNER}/${short}`, self: false };
}
export function checkPath(path: string, self: boolean): string {
  const p = String(path || "").replace(/\\/g, "/").replace(/^\.\//, "");
  if (!p || p.startsWith("/") || p.split("/").includes("..")) throw new Error(`Geçersiz dosya yolu: ${path}`);
  if (SECRET_FILE.test(p)) throw new Error(`Gizli bilgi içerebilecek dosya yazılamaz: ${p}`);
  return p;
}
/**
 * Where writes go (owner decision 2026-11-24): main only for a repository APEX created in this
 * task; APEX itself and every existing project (e.g. VIDEO-OTOMASYON) get a task branch + PR.
 */
export function targetBranch(self: boolean, ctx: ToolContext, full?: string) {
  const fresh = !self && !!full && !!ctx.createdRepos?.has(full.toLowerCase());
  return fresh ? BASE : (ctx.branch || `apex/${(ctx.taskId || "gorev").slice(0, 8)}`);
}

/**
 * Owner 2026-12-17 ("iş bitince PR aç"): when a task ends, open the PR for its branch if the executor wrote commits
 * there but never called open_pull_request. Returns null when the branch does not exist or has nothing new.
 */
export async function ensureTaskPullRequest(repo: string, branch: string, title: string, taskId: string, issue?: number): Promise<TaskPullRequest | null> {
  const { full } = resolveRepo(repo);
  if (branch === BASE) return null;
  try { await gh(`repos/${full}/git/ref/heads/${encodeURIComponent(branch)}`); } catch { return null; }
  const cmp = await gh(`repos/${full}/compare/${encodeURIComponent(BASE)}...${encodeURIComponent(branch)}`);
  if (!Number(cmp?.ahead_by)) return null;
  const open = await gh(`repos/${full}/pulls?head=${encodeURIComponent(`${OWNER}:${branch}`)}&state=open`);
  if (Array.isArray(open) && open.length) return { repo: full, number: open[0].number, url: open[0].html_url, branch };
  const pr = await gh(`repos/${full}/pulls`, { method: "POST", body: JSON.stringify({
    title: title.slice(0, 200), head: branch, base: BASE,
    body: `APEX görevi \`${taskId}\` bitti; değişiklikler \`${branch}\` dalında.${issue ? `\n\nCloses #${issue}` : ""}\n\n---\nBirleştirme kararı sahibindir.`,
  }) });
  return { repo: full, number: pr.number, url: pr.html_url, branch };
}

/**
 * Owner 2026-12-17 ("Ayarla"): jobs arrive as GitHub issues. Open issues (not PRs) with `label`,
 * opened by one of `authors` (default the repo owner), oldest first.
 */
export type IssueJob = { repo: string; number: number; title: string; body: string; author: string; url: string };
export async function listIssueJobs(repo: string, label: string, authors: string[] = [OWNER]): Promise<IssueJob[]> {
  const { full } = resolveRepo(repo);
  const list = await gh(`repos/${full}/issues?state=open&labels=${encodeURIComponent(label)}&sort=created&direction=asc&per_page=30`);
  const allowed = new Set(authors.map(a => a.toLowerCase()));
  return (Array.isArray(list) ? list : [])
    .filter((i: any) => !i.pull_request && allowed.has(String(i.user?.login || "").toLowerCase()))
    .map((i: any) => ({ repo: full, number: i.number, title: String(i.title || ""), body: String(i.body || ""), author: i.user.login, url: i.html_url }));
}
/** Takes the label off (so the issue runs once); a missing label is fine. */
export async function removeIssueLabel(repo: string, number: number, label: string) {
  const { full } = resolveRepo(repo);
  try { await gh(`repos/${full}/issues/${number}/labels/${encodeURIComponent(label)}`, { method: "DELETE" }); }
  catch (e: any) { if (!/Label does not exist|Not Found/i.test(e.message)) throw e; }
}
export async function commentIssue(repo: string, number: number, body: string) {
  const { full } = resolveRepo(repo);
  await gh(`repos/${full}/issues/${number}/comments`, { method: "POST", body: JSON.stringify({ body }) });
}
const enc = (p: string) => p.split("/").map(encodeURIComponent).join("/");

async function ensureBranch(repo: string, branch: string, sourceSha?:string) {
  try { return (await gh(`repos/${repo}/git/ref/heads/${encodeURIComponent(branch)}`)).object.sha as string; }
  catch (e: any) { if (!/Not Found/i.test(e.message)) throw e; }
  const sha=sourceSha??String((await gh(`repos/${repo}/git/ref/heads/${encodeURIComponent(BASE)}`)).object.sha);
  if(!/^[a-f0-9]{40}$/.test(sha))throw new Error("invalid_source_sha");
  await gh(`repos/${repo}/git/refs`, { method: "POST", body: JSON.stringify({ ref: `refs/heads/${branch}`, sha }) });
  return sha;
}

/** One commit with many files through the Git data API (text or base64 binary). */
async function commitFiles(repo: string, branch: string, files: { path: string; content: Buffer }[], message: string) {
  if (!files.length) throw new Error("Yazılacak dosya yok.");
  if (files.length > LIMITS.commitFiles) throw new Error(`Bir commit'te en fazla ${LIMITS.commitFiles} dosya.`);
  const total = files.reduce((n, f) => n + f.content.length, 0);
  if (total > LIMITS.commitBytes) throw new Error("Commit 40 MB sınırını aşıyor.");
  const head = await ensureBranch(repo, branch);
  const baseCommit = await gh(`repos/${repo}/git/commits/${head}`);
  const tree = [];
  for (const f of files) {
    if (f.content.length > LIMITS.fileBytes * 50) throw new Error(`Dosya çok büyük: ${f.path}`);
    const blob = await gh(`repos/${repo}/git/blobs`, { method: "POST", body: JSON.stringify({ content: f.content.toString("base64"), encoding: "base64" }) });
    tree.push({ path: f.path, mode: "100644", type: "blob", sha: blob.sha });
  }
  const newTree = await gh(`repos/${repo}/git/trees`, { method: "POST", body: JSON.stringify({ base_tree: baseCommit.tree.sha, tree }) });
  const commit = await gh(`repos/${repo}/git/commits`, { method: "POST", body: JSON.stringify({ message: message.slice(0, 200), tree: newTree.sha, parents: [head] }) });
  await gh(`repos/${repo}/git/refs/heads/${encodeURIComponent(branch)}`, { method: "PATCH", body: JSON.stringify({ sha: commit.sha }) });
  return commit;
}

const READ_WINDOW = 40_000;
/** File text on `ref` (falls back to main for a task branch that does not exist yet); null if missing. */
async function readText(full: string, path: string, ref: string): Promise<string | null> {
  const get = async (r: string) => {
    try { return await gh(`repos/${full}/contents/${enc(path)}?ref=${encodeURIComponent(r)}`); }
    catch (e: any) { if (/Not Found|No commit found/i.test(e.message)) return null; throw e; }
  };
  let data: any = await get(ref);
  if (!data && ref !== BASE) data = await get(BASE);
  if (!data) return null;
  if (data.type !== "file") throw new Error("İstenen yol bir dosya değil.");
  if (!data.content && data.download_url) { const r = await fetch(data.download_url, { headers: { authorization: `Bearer ${token()}` } }); return r.ok ? r.text() : null; }
  return Buffer.from(data.content || "", "base64").toString("utf8");
}

export async function executeGithubTool(name: string, args: any, ctx: ToolContext = {}): Promise<string> {
  if (name === "create_repo") {
    const { full, self } = resolveRepo(args.name);
    if (self) throw new Error("APEX deposu zaten var; yeni uygulama için başka bir ad seçin.");
    try {
      const existing = await gh(`repos/${full}`);
      // Existing project: not "fresh", so later writes go to a branch + PR.
      return JSON.stringify({ success: true, repo: full, url: existing.html_url, existed: true, note: "Depo zaten vardı; değişiklikler görev dalına gider, open_pull_request ile PR aç." });
    } catch (e: any) { if (!/Not Found/i.test(e.message)) throw e; }
    const repo = await gh("user/repos", { method: "POST", body: JSON.stringify({
      name: full.split("/")[1], description: String(args.description || "APEX tarafından oluşturuldu").slice(0, 300),
      private: args.private !== false, auto_init: true,
    }) });
    (ctx.createdRepos ??= new Set()).add(String(repo.full_name).toLowerCase());
    return JSON.stringify({ success: true, repo: repo.full_name, url: repo.html_url, branch: repo.default_branch });
  }

  if (name === "list_files") {
    const { full, self } = resolveRepo(args.repo);
    const branch = self ? BASE : String(args.branch || BASE);
    const data = await gh(`repos/${full}/git/trees/${encodeURIComponent(branch)}?recursive=1`);
    const prefix = String(args.path || "").replace(/^\/+/, "");
    const paths = (data.tree || []).filter((t: any) => t.type === "blob" && t.path.startsWith(prefix)).map((t: any) => t.path);
    return JSON.stringify({ repo: full, branch, count: paths.length, files: paths.slice(0, 500) });
  }

  if (name === "read_file") {
    const { full, self } = resolveRepo(args.repo);
    const path = checkPath(args.path, self);
    const text = await readText(full, path, targetBranch(self, ctx, full));
    if (text === null) throw new Error("Dosya bulunamadı.");
    // Big files (MainActivity.kt is ~130 KB) come in line windows: a cut-off copy must never be written back whole.
    const lines = text.split("\n");
    const start = Math.max(1, Number(args.start_line) || 1);
    let end = Math.min(lines.length, Number(args.end_line) || lines.length);
    let out = lines.slice(start - 1, end).join("\n");
    if (out.length > READ_WINDOW) { out = out.slice(0, READ_WINDOW); end = start - 1 + out.split("\n").length - 1; out = lines.slice(start - 1, end).join("\n"); }
    const partial = start > 1 || end < lines.length;
    return JSON.stringify({ repo: full, path, total_lines: lines.length, start_line: start, end_line: end, content: out,
      ...(partial ? { note: `Dosyanın yalnızca ${start}-${end}. satırları. Devamı için start_line=${end + 1}. Bu dosyayı write_files ile BAŞTAN YAZMA; değişiklik için edit_file kullan.` } : {}) });
  }

  if (name === "edit_file") {
    // Exact search/replace on an existing file: the safe way to change a few lines of a big file.
    const { full, self } = resolveRepo(args.repo);
    const path = checkPath(args.path, self);
    const branch = targetBranch(self, ctx, full);
    let text = await readText(full, path, branch);
    if (text === null) throw new Error("Dosya bulunamadı; yeni dosya için write_files kullan.");
    const edits = Array.isArray(args.edits) ? args.edits : [];
    if (!edits.length) throw new Error("edits boş.");
    for (const [i, e] of edits.entries()) {
      const from = String(e?.old ?? ""), to = String(e?.new ?? "");
      if (!from) throw new Error(`edits[${i}].old boş.`);
      const count = text.split(from).length - 1;
      if (count !== 1) throw new Error(`edits[${i}].old dosyada ${count} kez geçiyor; tam olarak 1 kez geçen, satırları birebir kopyalanmış bir parça ver.`);
      text = text.replace(from, () => to);
    }
    const commit = await commitFiles(full, branch, [{ path, content: Buffer.from(text, "utf8") }], String(args.message || `APEX: ${path} düzenlendi`));
    return JSON.stringify({ success: true, repo: full, branch, path, edits: edits.length, commit: commit.html_url,
      note: branch !== BASE ? "Değişiklik görev dalında. Bitince open_pull_request ile PR aç." : undefined });
  }

  if (name === "write_file" || name === "write_files") {
    const { full, self } = resolveRepo(args.repo);
    const list = name === "write_file" ? [{ path: args.path, content: args.content }] : Array.isArray(args.files) ? args.files : [];
    const files = list.map((f: any) => {
      const content = Buffer.from(String(f?.content ?? ""), "utf8");
      if (content.length > LIMITS.fileBytes) throw new Error(`Dosya 900 KB sınırını aşıyor: ${f?.path}`);
      return { path: checkPath(f?.path, self), content };
    });
    const branch = targetBranch(self, ctx, full);
    // 2026-11-27 (APEX #64): the executor rewrote MainActivity.kt from a 50 KB cut-off read and deleted ~1400 lines.
    for (const f of files) {
      const before = await readText(full, f.path, branch);
      if (before === null) continue;
      const oldLines = before.split("\n").length, newLines = f.content.toString("utf8").split("\n").length;
      if (oldLines > 150 && newLines < oldLines * 0.8)
        throw new Error(`${f.path}: ${oldLines} satırlık dosya ${newLines} satıra iniyor; kod silinmesin diye reddedildi. Mevcut dosyada değişiklik için edit_file kullan.`);
    }
    const commit = await commitFiles(full, branch, files, String(args.message || "APEX: güncelleme"));
    return JSON.stringify({ success: true, repo: full, branch, files: files.length, commit: commit.html_url,
      note: branch !== BASE ? "Mevcut depo: değişiklik görev dalında. Bitince open_pull_request ile PR aç; birleştirmeyi sahip yapar." : undefined });
  }

  if (name === "upload_files") {
    // Commit the files the user uploaded with the order (ZIP contents or single files).
    const { full, self } = resolveRepo(args.repo);
    const prefix = String(args.prefix || "").replace(/^\/+|\/+$/g, "");
    const files: { path: string; content: Buffer }[] = [];
    const skipped: string[] = [];
    for (const u of ctx.uploads || []) {
      const bytes = Buffer.from(u.data || "", "base64");
      if (/zip/i.test(u.mimeType) || /\.zip$/i.test(u.name)) {
        let inflated = 0;
        const entries = unzipSync(new Uint8Array(bytes), { filter: f => {
          if (f.name.endsWith("/") || f.originalSize > LIMITS.fileBytes * 50) return false;
          inflated += f.originalSize; return inflated <= LIMITS.commitBytes;
        } });
        // Drop a single top-level folder (proje/…) so the app sits at the repository root.
        const names = Object.keys(entries);
        const top = names.length && names.every(n => n.includes("/") && n.split("/")[0] === names[0].split("/")[0]) ? names[0].split("/")[0] + "/" : "";
        for (const [entry, data] of Object.entries(entries)) {
          const rel = top && entry.startsWith(top) ? entry.slice(top.length) : entry;
          if (/(^|\/)(__MACOSX|\.DS_Store|node_modules|build|\.gradle|\.idea)(\/|$)/.test(rel)) continue;
          try { files.push({ path: checkPath(prefix ? `${prefix}/${rel}` : rel, self), content: Buffer.from(data) }); }
          catch (e: any) { skipped.push(`${rel}: ${e.message}`); }
        }
      } else {
        try { files.push({ path: checkPath(prefix ? `${prefix}/${u.name}` : u.name, self), content: bytes }); }
        catch (e: any) { skipped.push(`${u.name}: ${e.message}`); }
      }
    }
    if (!files.length) throw new Error(ctx.uploads?.length ? `Yüklenecek uygun dosya yok. ${skipped.slice(0, 5).join("; ")}` : "Bu göreve dosya eklenmemiş.");
    const branch = targetBranch(self, ctx, full);
    const commit = await commitFiles(full, branch, files, String(args.message || "APEX: yüklenen dosyalar"));
    return JSON.stringify({ success: true, repo: full, branch, files: files.length, skipped: skipped.slice(0, 20), commit: commit.html_url });
  }

  if (name === "open_pull_request") {
    const { full, self } = resolveRepo(args.repo ?? "APEX");
    const head = targetBranch(self, ctx, full);
    if (head === BASE) throw new Error("Bu depoyu bu görevde APEX oluşturdu; değişiklikler doğrudan main'de, PR gerekmez.");
    const open = await gh(`repos/${full}/pulls?head=${encodeURIComponent(`${OWNER}:${head}`)}&state=open`);
    if (Array.isArray(open) && open.length) {
      ctx.onPullRequest?.({ repo: full, number: open[0].number, url: open[0].html_url, branch: head });
      return JSON.stringify({ success: true, url: open[0].html_url, existed: true });
    }
    const pr = await gh(`repos/${full}/pulls`, { method: "POST", body: JSON.stringify({
      title: String(args.title || "APEX: kendini güncelleme").slice(0, 200), head, base: BASE,
      body: `${String(args.body || "").slice(0, 6000)}\n\n---\nAPEX görevi \`${ctx.taskId || "-"}\` tarafından açıldı. Birleştirme kararı sahibindir.`,
    }) });
    ctx.onPullRequest?.({ repo: full, number: pr.number, url: pr.html_url, branch: head });
    return JSON.stringify({ success: true, url: pr.html_url, number: pr.number });
  }

  if (name === "dispatch_workflow") {
    const workflow = String(args.workflow || "");
    if (!/^[a-zA-Z0-9._-]+\.ya?ml$/.test(workflow)) throw new Error("Workflow adı .yml dosyası olmalı.");
    const { full } = resolveRepo(args.repo ?? "APEX");
    await gh(`repos/${full}/actions/workflows/${encodeURIComponent(workflow)}/dispatches`, { method: "POST", body: JSON.stringify({ ref: String(args.ref || BASE), inputs: args.inputs || {} }) });
    return JSON.stringify({ success: true, repo: full, message: "Workflow dispatch isteği gönderildi." });
  }
  throw new Error("Desteklenmeyen GitHub aracı.");
}

export type MergeResult = { repo: string; number: number; url: string; merged: boolean; reason?: string };

/**
 * Merge the PRs a task opened — only after the owner said "birleştir" in the app.
 * Refuses a PR that is not open, not on this task's branch or has conflicts; failing or still-running
 * checks block it unless the owner forces the merge. APEX never calls this on its own; it is not one of the executor's tools.
 */
export type MergeGate = (pr: { repo: string; number: number; title: string; body: string; labels: string[]; sha: string }) => Promise<{ ok: boolean; reason?: string }>;

/** Unified diff of a pull request (for Claude's review before an automatic merge). */
export async function pullRequestDiff(repo: string, number: number): Promise<string> {
  const response = await fetch(`https://api.github.com/repos/${repo}/pulls/${number}`, {
    headers: { authorization: `Bearer ${token()}`, accept: "application/vnd.github.diff", "x-github-api-version": "2022-11-28" },
  });
  if (!response.ok) throw new Error(`PR farkı okunamadı (HTTP ${response.status})`);
  return response.text();
}

export async function mergeTaskPullRequests(taskId: string, prs: TaskPullRequest[], force = false, gate?: MergeGate): Promise<MergeResult[]> {
  const out: MergeResult[] = [];
  for (const p of prs) {
    const branch = p.branch || `apex/${taskId.slice(0, 8)}`;
    const base = { repo: p.repo, number: p.number, url: p.url };
    try {
      resolveRepo(p.repo); // still only the owner's repositories
      const pr = await gh(`repos/${p.repo}/pulls/${p.number}`);
      if (pr.merged) { out.push({ ...base, merged: true, reason: "zaten birleştirilmiş" }); continue; }
      if (pr.state !== "open") { out.push({ ...base, merged: false, reason: "PR kapalı" }); continue; }
      if (pr.head?.ref !== branch) { out.push({ ...base, merged: false, reason: "bu görevin dalı değil" }); continue; }
      if (pr.mergeable === false) { out.push({ ...base, merged: false, reason: "çakışma var; elle çözülmeli" }); continue; }
      const runs = (await gh(`repos/${p.repo}/commits/${pr.head.sha}/check-runs?per_page=100`)).check_runs ?? [];
      const running = runs.filter((r: any) => r.status !== "completed").map((r: any) => r.name);
      const failed = runs.filter((r: any) => r.status === "completed" && !["success", "skipped", "neutral"].includes(r.conclusion)).map((r: any) => r.name);
      // force: the owner said "yap"/"yine de birleştir" after seeing the failing or running checks.
      if (!force && failed.length) { out.push({ ...base, merged: false, reason: `kontroller başarısız: ${[...new Set(failed)].join(", ")}` }); continue; }
      if (!force && running.length) { out.push({ ...base, merged: false, reason: `kontroller hâlâ çalışıyor: ${[...new Set(running)].join(", ")}` }); continue; }
      if (!force && gate) {
        const verdict = await gate({ repo: p.repo, number: p.number, title: String(pr.title || ""), body: String(pr.body || ""),
          labels: (pr.labels ?? []).map((l: any) => String(l?.name ?? l)), sha: pr.head.sha });
        if (!verdict.ok) { out.push({ ...base, merged: false, reason: verdict.reason || "onay alınamadı" }); continue; }
      }
      await gh(`repos/${p.repo}/pulls/${p.number}/merge`, { method: "PUT", body: JSON.stringify({
        merge_method: "merge", sha: pr.head.sha, commit_title: `Merge PR #${p.number}: ${String(pr.title || "").slice(0, 120)}`,
      }) });
      out.push({ ...base, merged: true });
    } catch (e: any) {
      out.push({ ...base, merged: false, reason: String(e?.message || e).slice(0, 200) });
    }
  }
  return out;
}

export const githubToolDefs = [
  { type: "function", function: { name: "create_repo", description: "Create a NEW private GitHub repository for an app the user ordered (each app gets its own repo). Returns its name and URL; does nothing if it already exists.", parameters: { type: "object", properties: { name: { type: "string", description: "repo name, e.g. hava-durumu-app" }, description: { type: "string" }, private: { type: "boolean" } }, required: ["name"], additionalProperties: false } } },
  { type: "function", function: { name: "list_files", description: "List file paths in a repository (repo: app repo name, or 'APEX' for APEX itself).", parameters: { type: "object", properties: { repo: { type: "string" }, path: { type: "string" } }, required: ["repo"], additionalProperties: false } } },
  { type: "function", function: { name: "read_file", description: "Read a text file. Big files come in line windows (total_lines, start_line, end_line); ask for more with start_line/end_line.", parameters: { type: "object", properties: { repo: { type: "string" }, path: { type: "string" }, start_line: { type: "integer" }, end_line: { type: "integer" } }, required: ["repo", "path"], additionalProperties: false } } },
  { type: "function", function: { name: "edit_file", description: "Change an EXISTING file by exact search/replace (one commit). Each edits[].old must appear exactly once in the file, copied character for character from read_file; edits[].new replaces it. Use this for every change to an existing file; write_files refuses to shrink a big file.", parameters: { type: "object", properties: { repo: { type: "string" }, path: { type: "string" }, message: { type: "string" }, edits: { type: "array", items: { type: "object", properties: { old: { type: "string" }, new: { type: "string" } }, required: ["old", "new"], additionalProperties: false } } }, required: ["repo", "path", "edits"], additionalProperties: false } } },
  { type: "function", function: { name: "write_files", description: "Create NEW files (or fully rewrite small ones) in ONE commit; for changes to existing files use edit_file. A repo you created with create_repo in this task: written to main. APEX itself and any EXISTING repo (e.g. VIDEO-OTOMASYON): written to the task branch, then call open_pull_request. Give complete file contents.", parameters: { type: "object", properties: { repo: { type: "string" }, message: { type: "string" }, files: { type: "array", items: { type: "object", properties: { path: { type: "string" }, content: { type: "string" } }, required: ["path", "content"], additionalProperties: false } } }, required: ["repo", "message", "files"], additionalProperties: false } } },
  { type: "function", function: { name: "upload_files", description: "Commit the files the user attached to this order (a ZIP is unpacked, its single top folder removed) into a repository, optionally under a folder prefix.", parameters: { type: "object", properties: { repo: { type: "string" }, prefix: { type: "string" }, message: { type: "string" } }, required: ["repo"], additionalProperties: false } } },
  { type: "function", function: { name: "open_pull_request", description: "Open a pull request for the task branch of APEX itself (repo 'APEX') or of an existing repository. When the task completes, APEX merges it after APEX Ship and Claude approve it.", parameters: { type: "object", properties: { repo: { type: "string" }, title: { type: "string" }, body: { type: "string" } }, required: ["title"], additionalProperties: false } } },
  { type: "function", function: { name: "dispatch_workflow", description: "Dispatch a GitHub Actions workflow in any of the owner's repositories (default APEX), e.g. opencode-task.yml with inputs {prompt, task_id} on APEX, or a workflow of another owner repo.", parameters: { type: "object", properties: { repo: { type: "string" }, workflow: { type: "string" }, ref: { type: "string" }, inputs: { type: "object" } }, required: ["workflow"], additionalProperties: false } } },
] as const;

// Owner multi-agent adapter. Reuses existing authenticated GitHub REST and commit helpers;
// models never choose repository/ref/tool addresses or see credentials.
export function createOwnerMultiRepoAdapter() {
 const identityCache=new Map<string,number>();
 type RepoRow={fullName:string;defaultBranch:string;private:boolean;canWrite:boolean};
 type SourceRef={sourceBranch:string;sourceSha:string};
 let inventoryCache:{key:string;time:number;rows:RepoRow[]}|null=null;
 const branchCache=new Map<string,{time:number;rows:string[]}>();
 async function verifyInventoryCredential(scoped:string){
   const digest=createHash("sha256").update(scoped).digest("hex");
   if((identityCache.get(digest)??0)>Date.now())return digest;
   const res=await fetch("https://api.github.com/user",{headers:{authorization:"Bearer "+scoped,accept:"application/vnd.github+json"},redirect:"error",signal:AbortSignal.timeout(10000)});
   const user=res.ok?await res.json():null;
   if(String(user?.login??"").toLowerCase()!=="fatihkoc81")throw Object.assign(Error("owner_multi_github_identity_unverified"),{code:"owner_multi_github_identity_unverified"});
   identityCache.clear();identityCache.set(digest,Date.now()+120000);return digest;
 }
 async function catalog(){
   const key=await verifyInventoryCredential(token());
   if(inventoryCache?.key===key&&Date.now()-inventoryCache.time<120000)return inventoryCache.rows;
   const rows:RepoRow[]=[];
   for(let page=1;page<=10;page++){
     const result=await gh("user/repos?affiliation=owner&sort=full_name&per_page=100&page="+page,{redirect:"error",signal:AbortSignal.timeout(12000)});
     if(!Array.isArray(result))throw Error("owner_repo_inventory_invalid");
     rows.push(...normalizeOwnerRepoRows(result));
     if(result.length<100)break;
     if(page===10)throw Error("owner_repo_inventory_limit");
   }
   const unique=[...new Map(rows.map(r=>[r.fullName.toLowerCase(),r])).values()];
   inventoryCache={key,time:Date.now(),rows:unique};branchCache.clear();return unique;
 }
 async function branches(repo:string){
   const full=refs(repo),rows=await catalog();
   if(!rows.some(r=>r.fullName.toLowerCase()===full.toLowerCase()))throw Error("owner_repo_unavailable");
   const cacheKey=inventoryCache!.key+":"+full.toLowerCase(),old=branchCache.get(cacheKey);
   if(old&&Date.now()-old.time<120000)return old.rows;
   const found:string[]=[];
   for(let page=1;page<=10;page++){
      const list=await gh("repos/"+full+"/branches?per_page=100&page="+page,{redirect:"error",signal:AbortSignal.timeout(12000)});
      if(!Array.isArray(list))throw Error("owner_branch_inventory_invalid");
      found.push(...list.map((r:any)=>r.name).filter(validSourceBranch));
      if(list.length<100)break;
      if(page===10)throw Error("owner_branch_inventory_limit");
   }
   const list=[...new Set(found)];if(branchCache.size>=100)branchCache.clear();branchCache.set(cacheKey,{time:Date.now(),rows:list});return list;
 }
 async function resolveTarget(prompt:string,requested?:string,branch?:string){
   const rows=await catalog(),result=matchOwnerRepository(prompt,rows,requested);
   if(result.kind!=="matched"||!result.row)return {kind:result.kind};
   const row=result.row;if(!row.canWrite)return {kind:"readonly"};
   const sourceBranch=branch??row.defaultBranch;
   if(!validSourceBranch(sourceBranch)||branch&&!(await branches(row.fullName)).includes(branch))return {kind:"invalid_branch"};
   const sourceSha=await head(row.fullName,sourceBranch);
   if(!/^[a-f0-9]{40}$/.test(sourceSha))return {kind:"invalid_branch"};
   return {kind:"matched",repo:row.fullName,sourceRef:{sourceBranch,sourceSha}};
 }
 async function scopedCredential(){
  const dedicated=process.env.APEX_OWNER_MULTI_GITHUB_TOKEN?.trim();if(dedicated)return dedicated;
  const captured=githubToken();if(!captured)throw Object.assign(new Error("owner_multi_github_unconfigured"),{code:"owner_multi_github_unconfigured",cost:0});
  const digest=createHash("sha256").update(captured).digest("hex");
  if((identityCache.get(digest)??0)>Date.now())return captured;
  const res=await fetch("https://api.github.com/user",{headers:{authorization:"Bearer "+captured,accept:"application/vnd.github+json"},redirect:"error",signal:AbortSignal.timeout(15000)});
  const user=res.ok?await res.json():null;if(String(user?.login??"").toLowerCase()!=="fatihkoc81")throw Object.assign(new Error("owner_multi_github_identity_unverified"),{code:"owner_multi_github_identity_unverified",cost:0});
  identityCache.clear();identityCache.set(digest,Date.now()+120000);return captured;
 }
 const refs=(repo:string)=>{const full=resolveRepo(repo).full;if(!/^FatihKoc81\/[A-Za-z0-9._-]+$/i.test(full)||full.toLowerCase()!==repo.toLowerCase())throw new Error("owner_repo_required");return full;};
 const branchOk=(branch:string)=>/^apex\/multi-[A-Za-z0-9_-]{1,70}$/.test(branch);
 const pathOk=(p:string,self:boolean)=>{const safe=checkPath(p,self);if(safe!==p||safe.startsWith(".github/workflows/")||safe.startsWith(".git/"))throw new Error("restricted_file_scope");return safe;};
 const head=async(repo:string,branch:string)=>String((await gh("repos/"+repo+"/git/ref/heads/"+encodeURIComponent(branch))).object.sha);
 const evidence=(repo:string,branch:string,sha:string)=>({repo,branch,sha});
 async function list(repo:string,source?:SourceRef){const full=refs(repo);const tree=await gh("repos/"+full+"/git/trees/"+encodeURIComponent(source?.sourceSha??BASE)+"?recursive=1");return (tree.tree??[]).filter((x:any)=>x.type==="blob").map((x:any)=>String(x.path)).filter((p:string)=>{try{return !!pathOk(p,resolveRepo(full).self);}catch{return false;}}).slice(0,300);}
 async function downloadArtifact(repo:string,artifactId:number){
  if(!Number.isSafeInteger(artifactId)||artifactId<1)throw new Error("artifact_invalid");
  const first=await fetch("https://api.github.com/repos/"+repo+"/actions/artifacts/"+artifactId+"/zip",{headers:{authorization:"Bearer "+token(),accept:"application/vnd.github+json"},redirect:"manual",signal:AbortSignal.timeout(30000)});
  let response=first;if(first.status===302||first.status===307){const raw=first.headers.get("location");if(!raw)throw new Error("artifact_download_missing");const u=new URL(raw);if(u.protocol!=="https:"||!(/\.blob\.core\.windows\.net$|\.actions\.githubusercontent\.com$|^objects\.githubusercontent\.com$/i.test(u.hostname)))throw new Error("artifact_redirect_invalid");response=await fetch(u,{redirect:"error",signal:AbortSignal.timeout(60000)});}
  if(!response.ok||Number(response.headers.get("content-length")??0)>OWNER_APK_LIMIT||!response.body)throw new Error("artifact_download_failed");const reader=response.body.getReader();let n=0;const chunks:Buffer[]=[];try{for(;;){const {value,done}=await reader.read();if(done)break;n+=value.byteLength;if(n>OWNER_APK_LIMIT)throw new Error("artifact_size_limit");chunks.push(Buffer.from(value));}}finally{await reader.cancel().catch(()=>{});}
  return extractVerifiedOwnerApk(Buffer.concat(chunks,n));
 }
 async function verifyReleaseAsset(url:string,expected:string){
  const u=new URL(url);if(u.protocol!=="https:"||u.hostname!=="github.com")return false;
  let response=await fetch(u,{redirect:"manual",signal:AbortSignal.timeout(20000)});if([301,302,303,307,308].includes(response.status)){const location=response.headers.get("location");if(!location)return false;const v=new URL(location);if(v.protocol!=="https:"||!/^(?:release-assets|objects)\.githubusercontent\.com$/i.test(v.hostname))return false;response=await fetch(v,{redirect:"error",signal:AbortSignal.timeout(60000)});}
  if(!response.ok||!response.body||Number(response.headers.get("content-length")??0)>OWNER_APK_LIMIT)return false;let n=0;const chunks:Buffer[]=[];const reader=response.body.getReader();try{for(;;){const {done,value}=await reader.read();if(done)break;n+=value.byteLength;if(n>OWNER_APK_LIMIT)return false;chunks.push(Buffer.from(value));}}finally{await reader.cancel().catch(()=>{});}
  return verifyOwnerApk(Buffer.concat(chunks,n))===expected;
 }
 const adapter = {
  list,catalog,branches,resolveTarget,
  /** Depo Nöbetçisi: the last finished run on the default branch of the twelve most recently changed repositories. Reads only. */
  async health(){
   const repos=await gh("user/repos?affiliation=owner&sort=pushed&per_page=12",{redirect:"error",signal:AbortSignal.timeout(12000)});
   if(!Array.isArray(repos))throw Error("owner_repo_inventory_invalid");
   return (await Promise.all(repos.filter((r:any)=>!r.archived&&validSourceBranch(r.default_branch)).map(async(r:any)=>{
    try{const x=(await gh("repos/"+refs(r.full_name)+"/actions/runs?status=completed&per_page=1&exclude_pull_requests=true&branch="+encodeURIComponent(r.default_branch),{redirect:"error",signal:AbortSignal.timeout(12000)})).workflow_runs?.[0];
     return x?{repo:String(r.name).slice(0,90),run:String(x.name??"").slice(0,80),ok:!["failure","timed_out","startup_failure"].includes(x.conclusion),at:String(x.updated_at??"").slice(0,30)}:null;}catch{return null;}
   }))).filter(Boolean);
  },
  async read(repo:string,branch:string,files:string[],source?:SourceRef){
   const full=refs(repo),self=resolveRepo(full).self;if(!branchOk(branch)||!Array.isArray(files)||files.length>8)throw new Error("invalid_writer_scope");
   if(source)await ensureBranch(full,branch,source.sourceSha);
   let bytes=0;
   const out=[];for(const name of files){const path=pathOk(name,self),content=await readText(full,path,branch);bytes+=Buffer.byteLength(content??"");if(bytes>40000)throw new Error("input_file_scope_too_large");out.push({path,content});}
   return out;
  },
  async resumeWrite(repo:string,branch:string,prefix:string){
   const full=refs(repo);if(!branchOk(branch)||!/^multi_[A-Za-z0-9_-]+-[A-Za-z0-9_-]+-$/.test(prefix))throw new Error("invalid_branch_scope");
   try{const sha=await head(full,branch),c=await gh("repos/"+full+"/git/commits/"+sha);return String(c.message??"").startsWith("APEX multi "+prefix)?evidence(full,branch,sha):null;}catch(e:any){if(/Not Found/i.test(String(e?.message)))return null;throw e;}
  },
  async write({repo,branch,patch,operationId}:{repo:string;branch:string;patch:{path:string;old:string;new:string}[];operationId:string}){
   const full=refs(repo),self=resolveRepo(full).self;if(!branchOk(branch)||!/^multi_[A-Za-z0-9_-]+-[A-Za-z0-9_-]+-[a-f0-9]{16}$/.test(operationId))throw new Error("invalid_operation");
   const mark="APEX multi "+operationId;const current=await ensureBranch(full,branch),c=await gh("repos/"+full+"/git/commits/"+current);
   if(c.message===mark)return evidence(full,branch,current);
   const entries=new Map<string,string>();
   for(const item of patch){const path=pathOk(item.path,self);const existing=entries.has(path)?entries.get(path)!:await readText(full,path,branch);
    if(existing===null){if(item.old!==""||!item.new)throw new Error("new_file_mismatch");entries.set(path,item.new);}
    else {if(!item.old||existing.split(item.old).length!==2)throw new Error("patch_not_unique");const next=existing.replace(item.old,()=>item.new);if(!next.trim())throw new Error("delete_file_not_authorized");entries.set(path,next);}
   }
   if(!entries.size)throw new Error("no_patch");
   if(await head(full,branch)!==current)throw new Error("branch_concurrent_change");
   const commit=await commitFiles(full,branch,[...entries].map(([path,content])=>({path,content:Buffer.from(content)})),mark);
   if(await head(full,branch)!==commit.sha)throw new Error("write_unconfirmed");
   return evidence(full,branch,commit.sha);
  },
  async review(repo:string,proofs:{repo:string;branch:string;sha:string}[],source?:SourceRef){
   const full=refs(repo);let total=0;const out=[];
   for(const p of proofs){if(p.repo.toLowerCase()!==full.toLowerCase()||!branchOk(p.branch)||!/^[a-f0-9]{40}$/.test(p.sha)||await head(full,p.branch)!==p.sha)throw new Error("writer_head_changed");
    const c=await gh("repos/"+full+"/compare/"+encodeURIComponent(source?.sourceSha??BASE)+"..."+p.sha);
    const files=(c.files??[]).map((f:any)=>({path:pathOk(String(f.filename),resolveRepo(full).self),status:String(f.status),patch:String(f.patch??"")}));
    if(!files.length||files.some((f:any)=>!f.patch||f.status==="removed"))throw new Error("review_diff_incomplete");
    total+=Buffer.byteLength(JSON.stringify(files));if(total>35000)throw new Error("review_scope_too_large");
    out.push({sha:p.sha,branch:p.branch,files});
   }
   return out;
  },
  async downloadVerifiedApk(descriptor:{repo:string;artifactId:number;runId:number;commitSha:string;name:string;sha256:string}){
   const full=refs(descriptor.repo);if(!Number.isSafeInteger(descriptor.artifactId)||!Number.isSafeInteger(descriptor.runId)||!/^[a-f0-9]{40}$/.test(descriptor.commitSha)||!/^[a-f0-9]{64}$/.test(descriptor.sha256))throw new Error("artifact_descriptor_invalid");
   const run=await gh("repos/"+full+"/actions/runs/"+descriptor.runId);if(run.head_sha!==descriptor.commitSha||run.status!=="completed"||run.conclusion!=="success")throw new Error("artifact_run_unverified");
   const row=await gh("repos/"+full+"/actions/artifacts/"+descriptor.artifactId);if(row.expired||row.workflow_run?.id!==descriptor.runId||row.workflow_run?.head_sha!==descriptor.commitSha||row.size_in_bytes>OWNER_APK_LIMIT)throw new Error("artifact_scope_mismatch");
   const file=await downloadArtifact(full,descriptor.artifactId);if(file.name!==descriptor.name||file.sha256!==descriptor.sha256)throw new Error("artifact_digest_mismatch");return file;
  },
  async integrate({repo,taskId,proofs,sourceRef}:{repo:string;taskId:string;proofs:{repo:string;branch:string;sha:string}[];sourceRef?:SourceRef}){
   const full=refs(repo);if(!/^multi_[A-Za-z0-9_-]{32}$/.test(taskId)||!proofs.length||proofs.length>8)throw new Error("integration_scope_invalid");
   const branch="apex/multi-"+taskId.slice(6,18)+"-integration";
   await ensureBranch(full,branch,sourceRef?.sourceSha);
   for(const p of proofs){
    if(p.repo.toLowerCase()!==full.toLowerCase()||!branchOk(p.branch)||!/^[a-f0-9]{40}$/.test(p.sha)||await head(full,p.branch)!==p.sha)throw new Error("writer_head_changed");
    // GitHub's merge endpoint performs an actual merge and fails on conflicts; only task integration ref, never main.
    const before=await head(full,branch),cmp=await gh("repos/"+full+"/compare/"+p.sha+"..."+before);
    if(cmp.status==="ahead"||cmp.status==="identical")continue;
    try{await gh("repos/"+full+"/merges",{method:"POST",body:JSON.stringify({base:branch,head:p.sha,commit_message:"APEX multi integration "+taskId.slice(6,18)})});}
    catch{return {sha:before,testsPassed:false,conflict:true};}
   }
   const sha=await head(full,branch);
   // Do not verify against a moved source or silently switch bases.
   if(sourceRef&&await head(full,sourceRef.sourceBranch)!==sourceRef.sourceSha)return {sha,testsPassed:false,conflict:true};
   // Draft PR triggers repository checks without running legacy APEX Ship's autonomous fix/publish path.
   const prs=await gh("repos/"+full+"/pulls?head="+encodeURIComponent("FatihKoc81:"+branch)+"&state=open");
   let pr=Array.isArray(prs)&&prs.find((x:any)=>x.head?.sha===sha);
   if(!pr)pr=await gh("repos/"+full+"/pulls",{method:"POST",body:JSON.stringify({title:"APEX multi-agent verification",head:branch,base:sourceRef?.sourceBranch??BASE,draft:true,body:"Task integration branch. Independent review and CI verification. No merge or deployment."})});
   if(pr.head?.sha!==sha)throw new Error("integration_head_changed");
   const actual=await gh("repos/"+full+"/pulls/"+pr.number);if(actual.head?.sha!==sha||actual.mergeable===false)return {sha,testsPassed:false,conflict:true};
   // Inspect current branch exact SHA/check-run proof; PR merge ref is accepted only while the PR head is exact.
   const candidates=[sha,...(typeof actual.merge_commit_sha==="string"&&/^[a-f0-9]{40}$/.test(actual.merge_commit_sha)?[actual.merge_commit_sha]:[])];
   let runs:any[]=[];for(const c of [...new Set(candidates)]){const a=await gh("repos/"+full+"/commits/"+c+"/check-runs?per_page=100");runs.push(...(a.check_runs??[]));}
   const required=runs.filter((x:any)=>/(?:test|build|gradle|android|server|lint|ci|check)/i.test(String(x.name)));
   if(!required.length||required.some((x:any)=>x.status!=="completed"))return {sha,testsPassed:false,pending:true,branch,pr:actual.html_url};
   if(required.some((x:any)=>x.conclusion!=="success"))return {sha,testsPassed:false,branch,pr:actual.html_url};
   if(await head(full,branch)!==sha)throw new Error("integration_head_changed");
   // Existing release artifacts only when release tag resolves to this exact tested commit, verified digest is present.
   const apks:any[]=[];try{const rels=await gh("repos/"+full+"/releases?per_page=10");for(const r of rels??[]){if(r.draft||!r.tag_name)continue;let tag;try{tag=await gh("repos/"+full+"/commits/"+encodeURIComponent(r.tag_name));}catch{continue;}if(tag.sha!==sha)continue;for(const a of r.assets??[]){if(/\.apk$/i.test(a.name)&&a.state==="uploaded"&&/^sha256:[a-f0-9]{64}$/i.test(a.digest??"")&&String(a.browser_download_url).startsWith("https://github.com/"+full+"/releases/download/")){if(await verifyReleaseAsset(a.browser_download_url,a.digest.slice(7)).catch(()=>false))apks.push({url:a.browser_download_url,name:a.name,sha256:a.digest.slice(7),verified:true});}}}}catch{}
   if(!apks.length){for(const commitSha of [...new Set(candidates)]){
    const runs=(await gh("repos/"+full+"/actions/runs?head_sha="+commitSha+"&per_page=100")).workflow_runs??[];
    for(const run of runs){if(run.head_sha!==commitSha||run.status!=="completed"||run.conclusion!=="success"||!/(android|apk|mobile|gradle)/i.test(String(run.name)))continue;
     const rows=(await gh("repos/"+full+"/actions/runs/"+run.id+"/artifacts?per_page=50")).artifacts??[];
     for(const a of rows){if(a.expired||a.size_in_bytes>OWNER_APK_LIMIT||!/apk|android/i.test(String(a.name)))continue;try{const item=await downloadArtifact(full,a.id);apks.push({name:item.name,sha256:item.sha256,packageName:item.packageName,versionCode:item.versionCode,versionName:item.versionName,repo:full,artifactId:a.id,runId:run.id,commitSha,verified:true});break;}catch{}}
     if(apks.length)break;
    }if(apks.length)break;
   }}
   return {sha,branch,testsPassed:true,checks:required.map((x:any)=>({name:x.name,status:x.conclusion})),pr:actual.html_url,apks};
  }
 }; 
 // Multi jobs are background owner-only work. Do not inherit mutable member OAuth links.
 return new Proxy(adapter,{get(target,key,receiver){const value=Reflect.get(target,key,receiver);if(typeof value!=="function")return value;return async (...args:any[])=>{const scoped=await scopedCredential();return ownerMultiToken.run(scoped,()=>value.apply(target,args));};}});
}
