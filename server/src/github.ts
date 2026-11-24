// GitHub tools for the APEX executor (owner decision, 2026-11-24):
//  - Every app the owner orders lives in its own new repository under the owner's account
//    (create_repo, then write_files / upload_files to its main branch).
//  - "Kendini güncelle" works on APEX itself (repo "APEX"), but never on main: writes go to a
//    task branch `apex/<task>` and open_pull_request opens a PR. APEX Ship reviews it and the
//    owner merges it (merging stays the owner's approval).
import dotenv from "dotenv";
import { unzipSync } from "fflate";
dotenv.config();

const SELF = (process.env.GITHUB_REPOSITORY || "FatihKoc81/APEX").trim();
const OWNER = SELF.split("/")[0];
const SELF_NAME = SELF.split("/")[1];
const BASE = process.env.GITHUB_BRANCH || "main";
// Paths of APEX itself the agent may change (secrets, keystores and other repos' code stay out).
const SELF_ROOTS = ["android/", "server/src/", "server/test/", "server/package.json", "server/tsconfig.json", ".github/workflows/", ".github/ship/", "README.md", "docs/", "CLAUDE.md"];
const SECRET_FILE = /(^|\/)(\.env(\.[^/]*)?|[^/]*\.(keystore|jks|pem|key|p12)|id_rsa[^/]*|credentials[^/]*\.json|local\.properties)$/i;
const LIMITS = { fileBytes: 900_000, commitFiles: 300, commitBytes: 40_000_000 };

export type Upload = { name: string; mimeType: string; data: string };
export type ToolContext = { taskId?: string; uploads?: Upload[] };

function token() {
  const t = process.env.GITHUB_TOKEN;
  if (!t) throw new Error("GitHub erişimi için Render ortamına GITHUB_TOKEN eklenmeli.");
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
  if (self && !SELF_ROOTS.some(r => p.startsWith(r))) throw new Error(`APEX deposunda bu yol izin listesinde değil: ${p}`);
  return p;
}
/** The branch writes go to: a task branch for APEX itself, main for app repositories. */
export function targetBranch(self: boolean, ctx: ToolContext) {
  return self ? `apex/${(ctx.taskId || "gorev").slice(0, 8)}` : BASE;
}
const enc = (p: string) => p.split("/").map(encodeURIComponent).join("/");

async function ensureBranch(repo: string, branch: string) {
  try { return (await gh(`repos/${repo}/git/ref/heads/${encodeURIComponent(branch)}`)).object.sha as string; }
  catch (e: any) { if (!/Not Found/i.test(e.message)) throw e; }
  const base = await gh(`repos/${repo}/git/ref/heads/${encodeURIComponent(BASE)}`);
  await gh(`repos/${repo}/git/refs`, { method: "POST", body: JSON.stringify({ ref: `refs/heads/${branch}`, sha: base.object.sha }) });
  return base.object.sha as string;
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

export async function executeGithubTool(name: string, args: any, ctx: ToolContext = {}): Promise<string> {
  if (name === "create_repo") {
    const { full, self } = resolveRepo(args.name);
    if (self) throw new Error("APEX deposu zaten var; yeni uygulama için başka bir ad seçin.");
    try {
      const existing = await gh(`repos/${full}`);
      return JSON.stringify({ success: true, repo: full, url: existing.html_url, existed: true });
    } catch (e: any) { if (!/Not Found/i.test(e.message)) throw e; }
    const repo = await gh("user/repos", { method: "POST", body: JSON.stringify({
      name: full.split("/")[1], description: String(args.description || "APEX tarafından oluşturuldu").slice(0, 300),
      private: args.private !== false, auto_init: true,
    }) });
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
    const ref = self ? targetBranch(true, ctx) : BASE;
    let data: any;
    try { data = await gh(`repos/${full}/contents/${enc(path)}?ref=${encodeURIComponent(ref)}`); }
    catch (e: any) { if (self && /Not Found/i.test(e.message)) data = await gh(`repos/${full}/contents/${enc(path)}?ref=${encodeURIComponent(BASE)}`); else throw e; }
    if (data.type !== "file") throw new Error("İstenen yol bir dosya değil.");
    return JSON.stringify({ repo: full, path, content: Buffer.from(data.content || "", "base64").toString("utf8").slice(0, 50_000) });
  }

  if (name === "write_file" || name === "write_files") {
    const { full, self } = resolveRepo(args.repo);
    const list = name === "write_file" ? [{ path: args.path, content: args.content }] : Array.isArray(args.files) ? args.files : [];
    const files = list.map((f: any) => {
      const content = Buffer.from(String(f?.content ?? ""), "utf8");
      if (content.length > LIMITS.fileBytes) throw new Error(`Dosya 900 KB sınırını aşıyor: ${f?.path}`);
      return { path: checkPath(f?.path, self), content };
    });
    const branch = targetBranch(self, ctx);
    const commit = await commitFiles(full, branch, files, String(args.message || "APEX: güncelleme"));
    return JSON.stringify({ success: true, repo: full, branch, files: files.length, commit: commit.html_url,
      note: self ? "APEX'in kendi deposu: değişiklik görev dalında. open_pull_request ile PR aç; birleştirmeyi sahip yapar." : undefined });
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
    const branch = targetBranch(self, ctx);
    const commit = await commitFiles(full, branch, files, String(args.message || "APEX: yüklenen dosyalar"));
    return JSON.stringify({ success: true, repo: full, branch, files: files.length, skipped: skipped.slice(0, 20), commit: commit.html_url });
  }

  if (name === "open_pull_request") {
    const { full, self } = resolveRepo(args.repo ?? "APEX");
    const head = targetBranch(self, ctx);
    if (!self) throw new Error("Uygulama depolarında doğrudan main'e yazılıyor; PR yalnızca APEX'in kendi güncellemesi için.");
    const open = await gh(`repos/${full}/pulls?head=${encodeURIComponent(`${OWNER}:${head}`)}&state=open`);
    if (Array.isArray(open) && open.length) return JSON.stringify({ success: true, url: open[0].html_url, existed: true });
    const pr = await gh(`repos/${full}/pulls`, { method: "POST", body: JSON.stringify({
      title: String(args.title || "APEX: kendini güncelleme").slice(0, 200), head, base: BASE,
      body: `${String(args.body || "").slice(0, 6000)}\n\n---\nAPEX görevi \`${ctx.taskId || "-"}\` tarafından açıldı. Birleştirme kararı sahibindir.`,
    }) });
    return JSON.stringify({ success: true, url: pr.html_url, number: pr.number });
  }

  if (name === "dispatch_workflow") {
    const workflow = String(args.workflow || "");
    if (!/^[a-zA-Z0-9._-]+\.yml$/.test(workflow)) throw new Error("Workflow adı .yml dosyası olmalı.");
    await gh(`repos/${SELF}/actions/workflows/${encodeURIComponent(workflow)}/dispatches`, { method: "POST", body: JSON.stringify({ ref: BASE, inputs: args.inputs || {} }) });
    return JSON.stringify({ success: true, message: "Workflow dispatch isteği gönderildi (APEX deposu)." });
  }
  throw new Error("Desteklenmeyen GitHub aracı.");
}

export const githubToolDefs = [
  { type: "function", function: { name: "create_repo", description: "Create a NEW private GitHub repository for an app the user ordered (each app gets its own repo). Returns its name and URL; does nothing if it already exists.", parameters: { type: "object", properties: { name: { type: "string", description: "repo name, e.g. hava-durumu-app" }, description: { type: "string" }, private: { type: "boolean" } }, required: ["name"], additionalProperties: false } } },
  { type: "function", function: { name: "list_files", description: "List file paths in a repository (repo: app repo name, or 'APEX' for APEX itself).", parameters: { type: "object", properties: { repo: { type: "string" }, path: { type: "string" } }, required: ["repo"], additionalProperties: false } } },
  { type: "function", function: { name: "read_file", description: "Read a text file from a repository.", parameters: { type: "object", properties: { repo: { type: "string" }, path: { type: "string" } }, required: ["repo", "path"], additionalProperties: false } } },
  { type: "function", function: { name: "write_files", description: "Create or update several files in ONE commit. App repos: written to main. APEX itself: written to the task branch, then call open_pull_request. Give complete file contents.", parameters: { type: "object", properties: { repo: { type: "string" }, message: { type: "string" }, files: { type: "array", items: { type: "object", properties: { path: { type: "string" }, content: { type: "string" } }, required: ["path", "content"], additionalProperties: false } } }, required: ["repo", "message", "files"], additionalProperties: false } } },
  { type: "function", function: { name: "upload_files", description: "Commit the files the user attached to this order (a ZIP is unpacked, its single top folder removed) into a repository, optionally under a folder prefix.", parameters: { type: "object", properties: { repo: { type: "string" }, prefix: { type: "string" }, message: { type: "string" } }, required: ["repo"], additionalProperties: false } } },
  { type: "function", function: { name: "open_pull_request", description: "Open a pull request for changes APEX made to ITS OWN repository (self-update). The owner reviews and merges.", parameters: { type: "object", properties: { title: { type: "string" }, body: { type: "string" } }, required: ["title"], additionalProperties: false } } },
  { type: "function", function: { name: "dispatch_workflow", description: "Dispatch a GitHub Actions workflow of the APEX repository, e.g. opencode-task.yml with inputs {prompt, task_id} for multi-file work on APEX itself.", parameters: { type: "object", properties: { workflow: { type: "string" }, inputs: { type: "object" } }, required: ["workflow"], additionalProperties: false } } },
] as const;
