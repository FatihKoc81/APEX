// Owner 2026-12-12: "Kodu yazıp GitHub'da uygulamayı güncelleyecek. Ve bana güncel APK'yı verecek. Tıklayıp indireceğim."
// After a task changed a repo, wait for that repo's build on its default branch and hand the app a link to the new APK:
// a release asset (public repo → GitHub's own download link) or, without a release, the APK inside the run's
// artifact, served by APEX under a random, short-lived link (artifacts need a token to download).
import { randomBytes } from "node:crypto";
import { DubError, streamArtifactFile, type VideoStream } from "./dubbing.js";
import { log, sanitizeError } from "./logger.js";
import { githubToken } from "./githubAuth.js";

export type ApkLink = { repo: string; name: string; url: string; source: "release" | "artifact"; size?: number };

const OWNER = () => process.env.GITHUB_OWNER?.trim() || "FatihKoc81";
const sleep = (ms: number) => new Promise(r => setTimeout(r, ms));
// Proxy links: key → artifact. In memory (a restart only loses the link; the APK stays in GitHub).
const links = new Map<string, { repo: string; artifactId: number; expires: number }>();

async function api(path: string, init: RequestInit = {}): Promise<Response> {
  const t = githubToken();
  if (!t) throw new Error("GitHub bağlı değil");
  return fetch(path.startsWith("https://") ? path : `https://api.github.com/${path}`, {
    ...init,
    headers: { authorization: `Bearer ${t}`, accept: "application/vnd.github+json", "x-github-api-version": "2022-11-28", "user-agent": "apex-server", ...(init.headers || {}) },
  });
}
async function json(path: string): Promise<any> {
  const r = await api(path);
  if (!r.ok) throw new Error(`GitHub API HTTP ${r.status} (${path.split("?")[0]})`);
  return r.json();
}
const fullName = (repo: string) => repo.includes("/") ? repo : `${OWNER()}/${repo}`;

/** Newest release published after `since` with an .apk asset. */
export async function releaseApk(repo: string, since: number): Promise<ApkLink | null> {
  const rels: any[] = await json(`repos/${repo}/releases?per_page=10`);
  for (const r of rels) {
    if (r.draft || Date.parse(r.published_at || r.created_at) < since) continue;
    const asset = (r.assets ?? []).find((a: any) => /\.apk$/i.test(a.name));
    if (asset) return { repo, name: asset.name, url: asset.browser_download_url, source: "release", size: asset.size };
  }
  return null;
}

/** Workflows of the repo that can build an APK and can be started by hand. */
async function apkWorkflows(repo: string): Promise<{ path: string; branchRef: string }[]> {
  const meta = await json(`repos/${repo}`);
  const ref = meta.default_branch || "main";
  const list = (await json(`repos/${repo}/actions/workflows?per_page=100`)).workflows ?? [];
  const out: { path: string; branchRef: string }[] = [];
  for (const w of list) {
    if (w.state !== "active" || !/\.ya?ml$/.test(w.path)) continue;
    const r = await api(`repos/${repo}/contents/${w.path}?ref=${encodeURIComponent(ref)}`);
    if (!r.ok) continue;
    const text = Buffer.from((await r.json()).content || "", "base64").toString("utf8");
    if (/workflow_dispatch/.test(text) && /(assemble|\.apk|gradle|apk)/i.test(text)) out.push({ path: w.path, branchRef: ref });
  }
  return out;
}

/**
 * Wait for the repo's builds since `since` (ms) and return the APK. When nothing started within `startWaitMs`
 * (no push trigger), dispatch the repo's APK workflow once.
 */
export async function waitForApk(repoRaw: string, since: number, opts: { waitMs?: number; pollMs?: number; startWaitMs?: number; base?: string; branch?: string } = {}): Promise<ApkLink | null> {
  const repo = fullName(repoRaw);
  const waitMs = opts.waitMs ?? Number(process.env.APEX_APK_WAIT_MIN || 40) * 60_000;
  const poll = opts.pollMs ?? 20_000, startWait = opts.startWaitMs ?? 90_000;
  const deadline = Date.now() + waitMs;
  const sinceIso = new Date(since - 5_000).toISOString().replace(/\.\d+Z$/, "Z");
  let dispatched = false;
  while (Date.now() < deadline) {
    // Default branch: push/dispatch runs after the merge. Task branch (PR not merged): every run on that branch.
    const q = opts.branch ? `&branch=${encodeURIComponent(opts.branch)}` : "";
    const runs: any[] = ((await json(`repos/${repo}/actions/runs?per_page=30&created=%3E%3D${sinceIso}${q}`)).workflow_runs ?? [])
      .filter((r: any) => opts.branch || r.event !== "pull_request");
    if (!runs.length && !dispatched && Date.now() - since > startWait) {
      dispatched = true;
      for (const w of await apkWorkflows(repo)) {
        await api(`repos/${repo}/actions/workflows/${encodeURIComponent(w.path.split("/").pop()!)}/dispatches`, { method: "POST", body: JSON.stringify({ ref: opts.branch ?? w.branchRef }) });
      }
    }
    if (runs.length && runs.every(r => r.status === "completed")) {
      // Releases are usually created by the run itself; give the API a moment to list the asset.
      for (let i = 0; !opts.branch && i < 3; i++) { const rel = await releaseApk(repo, since); if (rel) return rel; await sleep(Math.min(poll, 5_000)); }
      for (const run of runs.filter(r => r.conclusion === "success")) {
        const arts: any[] = (await json(`repos/${repo}/actions/runs/${run.id}/artifacts?per_page=50`)).artifacts ?? [];
        const art = arts.find(a => !a.expired && /apk|android|app|release|debug/i.test(a.name)) ?? arts.find(a => !a.expired);
        if (!art) continue;
        const key = randomBytes(16).toString("hex");
        links.set(key, { repo, artifactId: art.id, expires: Date.now() + 3 * 24 * 3600_000 });
        const base = (opts.base ?? process.env.RENDER_EXTERNAL_URL ?? "https://apex-oknl.onrender.com").replace(/\/$/, "");
        return { repo, name: `${repo.split("/")[1]}.apk`, url: `${base}/apk/${key}.apk`, source: "artifact", size: art.size_in_bytes };
      }
      if (runs.some(r => r.conclusion !== "success")) throw new Error(`derleme başarısız: ${runs.filter(r => r.conclusion !== "success").map(r => r.name).join(", ")}`);
      return null;
    }
    await sleep(poll);
  }
  throw new Error("derleme süre sınırında bitmedi");
}

/** APK out of a proxied artifact (link from waitForApk). */
export async function apkStream(key: string): Promise<VideoStream | null> {
  const l = links.get(key);
  if (!l || l.expires < Date.now()) return null;
  const res = await api(`repos/${l.repo}/actions/artifacts/${l.artifactId}/zip`);
  if (!res.ok) throw new DubError(502, "apk_download_failed", `APK indirilemedi (HTTP ${res.status}).`);
  return streamArtifactFile(l.artifactId, n => /\.apk$/i.test(n), new DubError(404, "apk_missing", "Derleme çıktısında APK yok."), res);
}

/** Every repo the task changed: APK links, one per repo, errors as text. */
export type ApkTarget = { repo: string; branch?: string };
export async function deliverApks(targets: ApkTarget[], since: number, onEvent: (ok: boolean, text: string) => void): Promise<ApkLink[]> {
  const out: ApkLink[] = [];
  const seen = new Map<string, ApkTarget>();
  for (const t of targets) { const k = fullName(t.repo).toLowerCase(); if (!seen.has(k) || !t.branch) seen.set(k, { repo: fullName(t.repo), branch: t.branch }); }
  await Promise.all([...seen.values()].map(async ({ repo, branch }) => {
    try {
      const apk = await waitForApk(repo, since, { branch });
      if (apk) { out.push(apk); onEvent(true, `Güncel APK hazır: ${repo} → ${apk.url}`); }
      else onEvent(false, `${repo}: derleme bitti ama APK bulunamadı`);
    } catch (e: any) {
      log.warn("task.apk", { repo, error: sanitizeError(e?.message) });
      onEvent(false, `${repo} APK alınamadı: ${sanitizeError(e?.message ?? String(e))}`);
    }
  }));
  return out;
}
