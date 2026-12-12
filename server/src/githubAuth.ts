import { createCipheriv, createDecipheriv, createHash, createHmac, randomBytes, timingSafeEqual } from "node:crypto";
import { AsyncLocalStorage } from "node:async_hooks";
import { signingSecret } from "./auth.js";

// "GitHub'a Bağlan" (owner request 2026-12-12): the app opens GitHub's OAuth page, GitHub sends the
// owner back to /auth/github/callback, the server exchanges the code and hands the token back to the
// app sealed (AES-256-GCM with a key derived from the device-token secret). The app keeps the sealed
// blob and sends it as `x-apex-github` on every request, so the link survives Render restarts without
// a database. The token never goes into a model prompt, a log or the repository.
// Render env: GITHUB_OAUTH_CLIENT_ID, GITHUB_OAUTH_CLIENT_SECRET (OAuth App callback = <API>/auth/github/callback).

const SEAL_PREFIX = "ghl1";
const SCOPE = "repo workflow";
const STATE_TTL_MS = 10 * 60_000;

export interface GithubLink { token: string; login: string }

/**
 * The app-linked token lives only in the current request's async context, never in a
 * module global: overlapping requests (or background workers, which have no store)
 * can never pick up another device's token — they fall back to the env token.
 */
const linkStore = new AsyncLocalStorage<{ link?: GithubLink }>();

/** Runs `fn` (and everything it awaits/spawns) with `link` as that request's GitHub link. */
export function runWithGithubLink<T>(link: GithubLink | undefined, fn: () => T): T {
  return linkStore.run({ link }, fn);
}

export function currentGithubLink(): GithubLink | undefined {
  return linkStore.getStore()?.link;
}

/** Token for every GitHub call: this request's app-linked one first, then Render's GITHUB_TOKEN. */
export function githubToken(): string | undefined {
  return currentGithubLink()?.token || process.env.GITHUB_TOKEN?.trim() || undefined;
}

export function githubLinkStatus() {
  const link = currentGithubLink();
  if (link) return { connected: true, source: "app" as const, login: link.login };
  if (process.env.GITHUB_TOKEN?.trim()) return { connected: true, source: "env" as const, login: null };
  return { connected: false, source: null, login: null };
}

export const githubOAuthConfigured = () =>
  Boolean(process.env.GITHUB_OAUTH_CLIENT_ID?.trim() && process.env.GITHUB_OAUTH_CLIENT_SECRET?.trim());

function key(): Buffer | null {
  const s = signingSecret();
  return s ? createHash("sha256").update("apex-github-link:" + s).digest() : null;
}

export function sealToken(token: string, login: string): string | null {
  const k = key();
  if (!k) return null;
  const iv = randomBytes(12);
  const c = createCipheriv("aes-256-gcm", k, iv);
  const body = Buffer.concat([c.update(JSON.stringify({ t: token, l: login }), "utf8"), c.final()]);
  return `${SEAL_PREFIX}.${Buffer.concat([iv, c.getAuthTag(), body]).toString("base64url")}`;
}

export function openSealed(blob: string): { token: string; login: string } | null {
  const k = key();
  const [prefix, data] = String(blob || "").trim().split(".");
  if (!k || prefix !== SEAL_PREFIX || !data) return null;
  try {
    const raw = Buffer.from(data, "base64url");
    if (raw.length < 29) return null;
    const d = createDecipheriv("aes-256-gcm", k, raw.subarray(0, 12));
    d.setAuthTag(raw.subarray(12, 28));
    const p = JSON.parse(Buffer.concat([d.update(raw.subarray(28)), d.final()]).toString("utf8"));
    return typeof p.t === "string" && p.t ? { token: p.t, login: String(p.l || "") } : null;
  } catch { return null; }
}

/** Opens a sealed `x-apex-github` blob; the caller decides the scope (see runWithGithubLink). */
export function openLinkHeader(blob: string): GithubLink | undefined {
  return openSealed(blob) ?? undefined;
}

/** Drops the link for the current request only; other requests keep their own context. */
export function unlinkGithub() {
  const store = linkStore.getStore();
  if (store) store.link = undefined;
}

function signState(payload: string) {
  return createHmac("sha256", key() ?? Buffer.alloc(32)).update("state:" + payload).digest("base64url");
}

export function githubAuthorizeUrl(): string {
  const payload = Buffer.from(JSON.stringify({ e: Date.now() + STATE_TTL_MS, n: randomBytes(8).toString("base64url") })).toString("base64url");
  const q = new URLSearchParams({ client_id: process.env.GITHUB_OAUTH_CLIENT_ID!.trim(), scope: SCOPE, state: `${payload}.${signState(payload)}`, allow_signup: "false" });
  return `https://github.com/login/oauth/authorize?${q}`;
}

function stateValid(state: string): boolean {
  const [payload, sig] = String(state || "").split(".");
  if (!payload || !sig || !key()) return false;
  const a = Buffer.from(sig), b = Buffer.from(signState(payload));
  if (a.length !== b.length || !timingSafeEqual(a, b)) return false;
  try { return Number(JSON.parse(Buffer.from(payload, "base64url").toString("utf8")).e) > Date.now(); } catch { return false; }
}

export class GithubLinkError extends Error {}

/** Exchanges the OAuth code and returns the sealed blob for the app (nothing is kept server-side). */
export async function finishGithubOAuth(code: string, state: string): Promise<{ blob: string; login: string }> {
  if (!githubOAuthConfigured()) throw new GithubLinkError("Sunucuda GitHub bağlantısı ayarlı değil.");
  if (!stateValid(state)) throw new GithubLinkError("Bağlantı isteğinin süresi doldu. APEX'ten tekrar dene.");
  if (!code) throw new GithubLinkError("GitHub onay kodu gelmedi.");
  const r = await fetch("https://github.com/login/oauth/access_token", {
    method: "POST",
    headers: { accept: "application/json", "content-type": "application/json" },
    body: JSON.stringify({ client_id: process.env.GITHUB_OAUTH_CLIENT_ID!.trim(), client_secret: process.env.GITHUB_OAUTH_CLIENT_SECRET!.trim(), code }),
  });
  const j: any = await r.json().catch(() => ({}));
  const token = typeof j.access_token === "string" ? j.access_token : "";
  if (!token) throw new GithubLinkError("GitHub erişim izni vermedi" + (j.error ? ` (${String(j.error).slice(0, 40)})` : "") + ".");
  const u = await fetch("https://api.github.com/user", { headers: { authorization: `Bearer ${token}`, accept: "application/vnd.github+json", "user-agent": "apex-server" } });
  const login = u.ok ? String(((await u.json()) as any).login || "") : "";
  const blob = sealToken(token, login);
  if (!blob) throw new GithubLinkError("Sunucuda APEX_TOKEN_SECRET / APEX_ENROLLMENT_CODE yok.");
  return { blob, login };
}
