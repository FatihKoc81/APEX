import { createCipheriv, createDecipheriv, createHash, createHmac, randomBytes, timingSafeEqual } from "node:crypto";
import { signingSecret } from "./auth.js";

// Sign-in links for Eklentiler beyond GitHub (owner 2026-12-20: "Bunlar niye bekliyor. Onları da aç."): Gmail, Google Takvim,
// Google Drive (Google OAuth, one client, each with its own scopes and its own link) and Slack (user token).
// Same pattern as githubAuth.ts: the server exchanges the code and hands the app a sealed blob (AES-256-GCM, key derived from
// the device-token secret); the app keeps it and sends all its blobs in `x-apex-links` on every request, so links survive
// Render restarts without a database. Tokens never reach a model prompt, a log or the repository.
//
// Render env (the owner creates these once):
//   GOOGLE_OAUTH_CLIENT_ID, GOOGLE_OAUTH_CLIENT_SECRET   redirect URI: <API>/auth/google/callback
//   SLACK_CLIENT_ID, SLACK_CLIENT_SECRET                  redirect URL: <API>/auth/slack/callback
//   APEX_PUBLIC_URL (optional, default https://apex-oknl.onrender.com)

export type LinkId = "gmail" | "google_calendar" | "google_drive" | "slack";
export const LINK_IDS: LinkId[] = ["gmail", "google_calendar", "google_drive", "slack"];
export type Link = { token: string; refresh?: string; account: string; expiresAt?: number };

const GOOGLE_SCOPES: Record<Exclude<LinkId, "slack">, string[]> = {
  gmail: ["https://www.googleapis.com/auth/gmail.readonly", "https://www.googleapis.com/auth/gmail.compose"],
  google_calendar: ["https://www.googleapis.com/auth/calendar.events"],
  google_drive: ["https://www.googleapis.com/auth/drive.readonly", "https://www.googleapis.com/auth/drive.file"],
};
const SLACK_USER_SCOPES = ["search:read", "channels:read", "channels:history", "groups:read", "groups:history", "chat:write", "users:read"];
const SEAL = "apl1";
const STATE_TTL_MS = 10 * 60_000;

const links = new Map<LinkId, Link>();

export const publicUrl = () => (process.env.APEX_PUBLIC_URL?.trim() || "https://apex-oknl.onrender.com").replace(/\/+$/, "");
const env = (n: string) => process.env[n]?.trim() || "";
export const googleConfigured = () => Boolean(env("GOOGLE_OAUTH_CLIENT_ID") && env("GOOGLE_OAUTH_CLIENT_SECRET"));
export const slackConfigured = () => Boolean(env("SLACK_CLIENT_ID") && env("SLACK_CLIENT_SECRET"));
export const linkConfigured = (id: LinkId) => (id === "slack" ? slackConfigured() : googleConfigured());

export class LinkError extends Error {}

function key(): Buffer | null {
  const s = signingSecret();
  return s ? createHash("sha256").update("apex-links:" + s).digest() : null;
}

export function sealLink(id: LinkId, l: Link): string | null {
  const k = key();
  if (!k) return null;
  const iv = randomBytes(12);
  const c = createCipheriv("aes-256-gcm", k, iv);
  const body = Buffer.concat([c.update(JSON.stringify({ i: id, t: l.token, r: l.refresh ?? "", a: l.account, e: l.expiresAt ?? 0 }), "utf8"), c.final()]);
  return `${SEAL}.${Buffer.concat([iv, c.getAuthTag(), body]).toString("base64url")}`;
}

export function openLink(blob: string): { id: LinkId; link: Link } | null {
  const k = key();
  const [prefix, data] = String(blob || "").trim().split(".");
  if (!k || prefix !== SEAL || !data) return null;
  try {
    const raw = Buffer.from(data, "base64url");
    if (raw.length < 29) return null;
    const d = createDecipheriv("aes-256-gcm", k, raw.subarray(0, 12));
    d.setAuthTag(raw.subarray(12, 28));
    const p = JSON.parse(Buffer.concat([d.update(raw.subarray(28)), d.final()]).toString("utf8"));
    if (!LINK_IDS.includes(p.i) || typeof p.t !== "string") return null;
    return { id: p.i, link: { token: p.t, refresh: p.r || undefined, account: String(p.a || ""), expiresAt: Number(p.e) || undefined } };
  } catch { return null; }
}

/** `x-apex-links`: base64url JSON {id: sealed}. Links the app no longer sends are dropped (the owner disconnected). */
export function applyLinksHeader(header: string) {
  let map: Record<string, string> = {};
  try { map = JSON.parse(Buffer.from(header, "base64url").toString("utf8")); } catch { return; }
  for (const id of LINK_IDS) {
    const opened = typeof map[id] === "string" ? openLink(map[id]) : null;
    if (opened && opened.id === id) {
      const cur = links.get(id);
      // Same Google link: keep the access token this server already refreshed. New link or Slack token: take it.
      if (!cur || cur.refresh !== opened.link.refresh || (!opened.link.refresh && cur.token !== opened.link.token)) links.set(id, opened.link);
    } else links.delete(id);
  }
}

export function linkStatus(id: LinkId): { connected: boolean; account: string | null } {
  const l = links.get(id);
  return { connected: !!l, account: l?.account || null };
}
export function unlink(id: LinkId) { links.delete(id); }
export function _setLinkForTest(id: LinkId, l: Link | null) { if (l) links.set(id, l); else links.delete(id); }

function signState(payload: string) {
  return createHmac("sha256", key() ?? Buffer.alloc(32)).update("link-state:" + payload).digest("base64url");
}
function makeState(id: LinkId) {
  const payload = Buffer.from(JSON.stringify({ i: id, e: Date.now() + STATE_TTL_MS, n: randomBytes(8).toString("base64url") })).toString("base64url");
  return `${payload}.${signState(payload)}`;
}
function readState(state: string): LinkId | null {
  const [payload, sig] = String(state || "").split(".");
  if (!payload || !sig || !key()) return null;
  const a = Buffer.from(sig), b = Buffer.from(signState(payload));
  if (a.length !== b.length || !timingSafeEqual(a, b)) return null;
  try {
    const p = JSON.parse(Buffer.from(payload, "base64url").toString("utf8"));
    return Number(p.e) > Date.now() && LINK_IDS.includes(p.i) ? p.i : null;
  } catch { return null; }
}

export function authorizeUrl(id: LinkId): string {
  if (id === "slack") {
    const q = new URLSearchParams({ client_id: env("SLACK_CLIENT_ID"), user_scope: SLACK_USER_SCOPES.join(","), redirect_uri: `${publicUrl()}/auth/slack/callback`, state: makeState(id) });
    return `https://slack.com/oauth/v2/authorize?${q}`;
  }
  const q = new URLSearchParams({
    client_id: env("GOOGLE_OAUTH_CLIENT_ID"), redirect_uri: `${publicUrl()}/auth/google/callback`, response_type: "code",
    scope: ["openid", "email", ...GOOGLE_SCOPES[id]].join(" "), access_type: "offline", prompt: "consent", include_granted_scopes: "false",
    state: makeState(id),
  });
  return `https://accounts.google.com/o/oauth2/v2/auth?${q}`;
}

/** Google or Slack callback: exchanges the code, links it here, returns the sealed blob for the app. */
export async function finishLink(kind: "google" | "slack", code: string, state: string): Promise<{ id: LinkId; blob: string; account: string }> {
  const id = readState(state);
  if (!id || (kind === "slack") !== (id === "slack")) throw new LinkError("Bağlantı isteğinin süresi doldu. APEX'ten tekrar dene.");
  if (!linkConfigured(id)) throw new LinkError("Sunucuda bu servisin giriş ayarı yok.");
  if (!code) throw new LinkError("Onay kodu gelmedi.");
  let link: Link;
  if (kind === "slack") {
    const r = await fetch("https://slack.com/api/oauth.v2.access", {
      method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ client_id: env("SLACK_CLIENT_ID"), client_secret: env("SLACK_CLIENT_SECRET"), code, redirect_uri: `${publicUrl()}/auth/slack/callback` }),
    });
    const j: any = await r.json().catch(() => ({}));
    const token = j?.authed_user?.access_token;
    if (!j.ok || typeof token !== "string") throw new LinkError("Slack izin vermedi" + (j.error ? ` (${String(j.error).slice(0, 40)})` : "") + ".");
    link = { token, account: [j.team?.name, j.authed_user?.id].filter(Boolean).join(" • ") };
  } else {
    const r = await fetch("https://oauth2.googleapis.com/token", {
      method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ code, client_id: env("GOOGLE_OAUTH_CLIENT_ID"), client_secret: env("GOOGLE_OAUTH_CLIENT_SECRET"), redirect_uri: `${publicUrl()}/auth/google/callback`, grant_type: "authorization_code" }),
    });
    const j: any = await r.json().catch(() => ({}));
    if (typeof j.access_token !== "string") throw new LinkError("Google izin vermedi" + (j.error ? ` (${String(j.error).slice(0, 40)})` : "") + ".");
    const u = await fetch("https://openidconnect.googleapis.com/v1/userinfo", { headers: { authorization: `Bearer ${j.access_token}` } });
    const email = u.ok ? String(((await u.json()) as any).email || "") : "";
    link = { token: j.access_token, refresh: typeof j.refresh_token === "string" ? j.refresh_token : undefined, account: email, expiresAt: Date.now() + (Number(j.expires_in) || 3600) * 1000 };
  }
  const blob = sealLink(id, link);
  if (!blob) throw new LinkError("Sunucuda APEX_TOKEN_SECRET / APEX_ENROLLMENT_CODE yok.");
  links.set(id, link);
  return { id, blob, account: link.account };
}

/** A usable access token, refreshed for Google when it is about to run out. */
export async function accessToken(id: LinkId): Promise<string> {
  const l = links.get(id);
  if (!l) throw new LinkError(`${id} bağlı değil: APEX menüsü → Eklentiler'den bağla.`);
  if (id === "slack" || !l.expiresAt || l.expiresAt - Date.now() > 60_000) return l.token;
  if (!l.refresh) throw new LinkError("Google bağlantısının süresi doldu: Eklentiler'den yeniden bağla.");
  const r = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ client_id: env("GOOGLE_OAUTH_CLIENT_ID"), client_secret: env("GOOGLE_OAUTH_CLIENT_SECRET"), refresh_token: l.refresh, grant_type: "refresh_token" }),
  });
  const j: any = await r.json().catch(() => ({}));
  if (typeof j.access_token !== "string") throw new LinkError("Google bağlantısı yenilenemedi: Eklentiler'den yeniden bağla.");
  l.token = j.access_token; l.expiresAt = Date.now() + (Number(j.expires_in) || 3600) * 1000;
  return l.token;
}
