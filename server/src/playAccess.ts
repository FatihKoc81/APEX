// Opt-in Play-only auth boundary. Mount before all legacy middleware/routes.
import { createCipheriv, createDecipheriv, createHash, randomBytes } from "node:crypto";
import { isAbsolute, resolve } from "node:path";
import Database from "better-sqlite3";
import express, { type Request, type Response } from "express";
import { OAuth2Client } from "google-auth-library";
import { rateLimit } from "./rateLimit.js";

const ISSUER = "https://accounts.google.com";
const OWNER_EMAIL = "fatihkoc7@gmail.com";
const SESSION_SECONDS = 12 * 60 * 60;
const NONCE_SECONDS = 300;
const ownKeys = {
  deepseek: { label: "DeepSeek", defaultModel: "deepseek-chat", origin: "https://api.deepseek.com/v1/chat/completions" },
  kimi: { label: "Kimi", defaultModel: "kimi-k3.1-pro", origin: "https://api.moonshot.ai/v1/chat/completions" },
} as const;
type Provider = keyof typeof ownKeys;
type Principal = { sub: string; owner: boolean; displayName?: string };
type Claims = { iss?: string; sub?: string; email?: string; email_verified?: boolean; nonce?: unknown; name?: unknown };
type ModelCall = typeof fetch;
type Dependencies = { verify: (token: string, clientId: string) => Promise<Claims>; modelFetch: ModelCall };
const google = new OAuth2Client();
const deps: Dependencies = {
  async verify(token, clientId) {
    const verified = await google.verifyIdToken({ idToken: token, audience: clientId });
    const payload = verified.getPayload();
    if (!payload) throw Error("Google identity missing");
    return payload;
  },
  modelFetch: (...args) => fetch(...args),
};
const trusted = new WeakMap<Request, { id: string; name: string }>();
export function playMode() {
  const mode = process.env.APEX_AUTH_MODE;
  if (mode && mode !== "legacy" && mode !== "google-play") throw Error("Unknown APEX_AUTH_MODE");
  return mode === "google-play";
}
export const ownerFromPlay = (req: Request) => trusted.get(req) ?? null;
const digest = (str: string) => createHash("sha256").update(str).digest("hex");
const randomValue = () => randomBytes(32).toString("base64url");
const bearer = /^Bearer (apxplay1\.[A-Za-z0-9_-]{43})$/i;
function err(res: Response, status: number, code: string) { return res.status(status).json({ error: code, code }); }
function presentation(p: Principal) {
  return { account: { role: p.owner ? "owner" : "member", ...(p.displayName ? { displayName: p.displayName } : {}) }, capabilities: { legacyOwner: p.owner, byokText: !p.owner } };
}
function isProvider(value: string): value is Provider { return Object.hasOwn(ownKeys, value); }

// Nothing unlocked by an unverified email. Include owner subject in current configuration
// check as well as the original verified evidence carried by the session.
export function createPlayAccess(config: { dbPath: string; key: Buffer; googleClientId: string; ownerSub: string }, use: Dependencies = deps) {
  if (!isAbsolute(config.dbPath) || config.key.length !== 32 ||
      !/^[0-9]+-[A-Za-z0-9_-]+\.apps\.googleusercontent\.com$/.test(config.googleClientId) ||
      !/^[A-Za-z0-9_-]{6,255}$/.test(config.ownerSub)) throw Error("APEX Play identity configuration incomplete");
  const database = new Database(config.dbPath);
  database.pragma("journal_mode = WAL");
  database.exec(`
    CREATE TABLE IF NOT EXISTS play_challenges (hash TEXT PRIMARY KEY, expires INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS play_sessions (hash TEXT PRIMARY KEY, sub TEXT NOT NULL, owner_claim INTEGER NOT NULL, expires INTEGER NOT NULL, display_name TEXT);
    CREATE TABLE IF NOT EXISTS play_provider_keys (sub TEXT NOT NULL, provider TEXT NOT NULL, sealed TEXT NOT NULL, PRIMARY KEY(sub,provider));
  `);
  const columns = database.pragma("table_info(play_sessions)") as { name: string }[];
  if (!columns.some(c => c.name === "display_name")) database.exec("ALTER TABLE play_sessions ADD COLUMN display_name TEXT");
  const key = config.key;
  function aad(sub: string, provider: Provider) { return Buffer.from(JSON.stringify(["apex-play-byok-v1", ISSUER, sub, provider])); }
  function seal(value: string, sub: string, provider: Provider) {
    const iv = randomBytes(12);
    const cipher = createCipheriv("aes-256-gcm", key, iv);
    cipher.setAAD(aad(sub, provider));
    const body = Buffer.concat([cipher.update(value, "utf8"), cipher.final()]);
    return Buffer.concat([iv, cipher.getAuthTag(), body]).toString("base64url");
  }
  function open(value: string, sub: string, provider: Provider) {
    const b = Buffer.from(value, "base64url");
    const decipher = createDecipheriv("aes-256-gcm", key, b.subarray(0, 12));
    decipher.setAAD(aad(sub, provider));
    decipher.setAuthTag(b.subarray(12, 28));
    return Buffer.concat([decipher.update(b.subarray(28)), decipher.final()]).toString("utf8");
  }
  const r = express.Router({ caseSensitive: true, strict: true });
  r.use((_req, res, next) => { res.set("Cache-Control", "no-store"); next(); });
  r.get("/health", (_req, res) => res.json({ ok: true, service: "APEX Play" }));
  const json = express.json({ limit: "96kb" });
  const now = () => Math.floor(Date.now() / 1000);
  r.post("/play/auth/challenge", rateLimit({ name: "play-challenge", windowMs: 60000, max: 12 }), (_req, res) => {
    const nonce = randomValue(), time = now();
    database.prepare("DELETE FROM play_challenges WHERE expires <= ?").run(time);
    database.prepare("INSERT INTO play_challenges(hash,expires) VALUES(?,?)").run(digest(nonce), time + NONCE_SECONDS);
    res.json({ nonce, expiresIn: NONCE_SECONDS });
  });
  r.post("/play/auth/google", rateLimit({ name: "play-google-login", windowMs: 60000, max: 9 }), json, async (req, res) => {
    const token = req.body?.idToken;
    if (typeof token !== "string" || token.length < 12 || token.length > 8192) return err(res, 400, "invalid_id_token");
    try {
      const c = await use.verify(token, config.googleClientId);
      if ((c.iss !== ISSUER && c.iss !== "accounts.google.com") || c.email_verified !== true || !c.email ||
          typeof c.sub !== "string" || !/^[A-Za-z0-9_-]{6,255}$/.test(c.sub) ||
          typeof c.nonce !== "string" || !/^[A-Za-z0-9_-]{43}$/.test(c.nonce)) return err(res, 401, "google_identity_invalid");
      const time = now();
      const owner = c.sub === config.ownerSub && c.email === OWNER_EMAIL;
      const displayName = typeof c.name === "string" ? c.name.replace(/[\x00-\x1F\x7F]/g, "").trim().slice(0, 100) || undefined : undefined;
      const opaque = "apxplay1." + randomValue();
      const created = database.transaction(() => {
        if (database.prepare("DELETE FROM play_challenges WHERE hash=? AND expires>?").run(digest(c.nonce as string), time).changes !== 1) return false;
        database.prepare("DELETE FROM play_sessions WHERE expires<=?").run(time);
        database.prepare("INSERT INTO play_sessions(hash,sub,owner_claim,expires,display_name) VALUES(?,?,?,?,?)")
          .run(digest(opaque), c.sub, owner ? 1 : 0, time + SESSION_SECONDS, displayName ?? null);
        return true;
      })();
      if (!created) return err(res, 401, "google_challenge_invalid");
      return res.json({ token: opaque, expiresIn: SESSION_SECONDS, ...presentation({ sub: c.sub, owner, displayName }) });
    } catch {
      return err(res, 401, "google_identity_invalid");
    }
  });
  function find(req: Request): (Principal & { hash: string }) | null {
    const t = bearer.exec(req.get("Authorization") || "")?.[1];
    if (!t) return null;
    const hash = digest(t);
    const row = database.prepare("SELECT sub,owner_claim,display_name FROM play_sessions WHERE hash=? AND expires>?").get(hash, now()) as { sub: string; owner_claim: number; display_name: string | null } | undefined;
    return row ? { hash, sub: row.sub, owner: row.owner_claim === 1 && row.sub === config.ownerSub, displayName: row.display_name ?? undefined } : null;
  }
  r.get("/play/auth/me", (req, res) => {
    const a = find(req);
    return a ? res.json(presentation(a)) : err(res, 401, "play_auth_required");
  });
  r.post("/play/auth/logout", (req, res) => {
    const a = find(req);
    if (!a) return err(res, 401, "play_auth_required");
    database.prepare("DELETE FROM play_sessions WHERE hash=?").run(a.hash);
    return res.json({ ok: true });
  });
  const member = (req: Request, res: Response): Principal | null => {
    const a = find(req);
    if (!a) { err(res, 401, "play_auth_required"); return null; }
    if (a.owner) { err(res, 403, "use_owner_api"); return null; }
    return a;
  };
  r.get("/play/providers", (req, res) => {
    const a = member(req, res);
    if (!a) return;
    const stored = database.prepare("SELECT provider FROM play_provider_keys WHERE sub=?").all(a.sub).map(row => (row as {provider:string}).provider);
    res.json({ providers: Object.entries(ownKeys).map(([id, item]) => ({ id, label: item.label, defaultModel: item.defaultModel, configured: stored.includes(id) })) });
  });
  r.put("/play/providers/:id", json, (req, res) => {
    const a = member(req, res);
    if (!a) return;
    const id = String(req.params.id), value = req.body?.apiKey;
    if (!isProvider(id) || typeof value !== "string" || !/^[!-~]{8,512}$/.test(value)) return err(res, 400, "invalid_provider_key");
    database.prepare("INSERT INTO play_provider_keys(sub,provider,sealed) VALUES(?,?,?) ON CONFLICT(sub,provider) DO UPDATE SET sealed=excluded.sealed")
      .run(a.sub, id, seal(value, a.sub, id));
    return res.json({ ok: true });
  });
  r.delete("/play/providers/:id", (req, res) => {
    const a = member(req, res);
    if (!a) return;
    const id = String(req.params.id);
    if (!isProvider(id)) return err(res, 400, "invalid_provider");
    database.prepare("DELETE FROM play_provider_keys WHERE sub=? AND provider=?").run(a.sub, id);
    return res.json({ ok: true });
  });
  r.post("/play/chat", rateLimit({ name: "play-byok-chat", windowMs: 60000, max: 25, key: req => find(req)?.sub ?? req.ip ?? "unknown" }), json, async (req, res) => {
    const a = member(req, res);
    if (!a) return;
    const id = req.body?.provider;
    const list = req.body?.messages;
    if (typeof id !== "string" || !isProvider(id) || !Array.isArray(list) || list.length === 0 || list.length > 20 ||
        list.some(x => x == null || !["user", "assistant"].includes(x.role) || typeof x.content !== "string" || !x.content.trim() || x.content.length > 8000))
      return err(res, 400, "invalid_chat");
    if (new TextEncoder().encode(JSON.stringify(list)).length > 64_000) return err(res, 413, "chat_too_large");
    const row = database.prepare("SELECT sealed FROM play_provider_keys WHERE sub=? AND provider=?").get(a.sub, id) as { sealed: string } | undefined;
    if (!row) return err(res, 409, "add_provider_key");
    try {
      const item = ownKeys[id];
      const messages = list.map(x => ({ role: x.role, content: x.content }));
      const result = await use.modelFetch(item.origin, { method: "POST", redirect: "error", signal: AbortSignal.timeout(50000),
        headers: { Authorization: "Bearer " + open(row.sealed, a.sub, id), "Content-Type": "application/json" },
        body: JSON.stringify({ model: item.defaultModel, messages, max_tokens: 2048, stream: false }) });
      if (!result.ok) return err(res, 502, "byok_provider_rejected");
      const read = await result.json() as { choices?: { message?: { content?: unknown } }[] };
      const out = read.choices?.[0]?.message?.content;
      if (typeof out !== "string" || !out.trim()) return err(res, 502, "byok_provider_invalid_response");
      return res.json({ text: out, provider: id });
    } catch { return err(res, 502, "byok_provider_unavailable"); }
  });
  // Allow a narrow authenticated bridge for the existing private owner client. The
  // public Play router never accepts legacy device bearer tokens, basic auth, or API keys.
  r.use((req, res, next) => {
    const a = find(req);
    if (!a) return err(res, 401, "play_auth_required");
    if (!a.owner) return err(res, 403, "owner_only");
    if (/^\/(?:play|admin|apk)(?:\/|$)|^\/auth\/(?:status|enroll)(?:\/|$)|\/callback(?:\/|$)|^\/dub\/(?:source|voice|face)(?:\/|$)/i.test(req.path))
      return err(res, 404, "unavailable_in_play");
    trusted.set(req, { id: "play-owner:" + digest(ISSUER + ":" + a.sub), name: "APEX Play owner" });
    next();
  });
  r.use((_e: unknown, _req: Request, res: Response, _next: express.NextFunction) => { err(res, 400, "invalid_play_request"); });
  return { router: r, close: () => database.close() };
}

export function playRouterFromEnv() {
  const dbPath = process.env.APEX_PLAY_DB_PATH?.trim() || "";
  if (dbPath && process.env.DATABASE_PATH && resolve(dbPath) === resolve(process.env.DATABASE_PATH)) {
    throw Error("Play account storage must not be the legacy database");
  }
  const key = Buffer.from(process.env.APEX_PLAY_BYOK_KEY_B64?.trim() || "", "base64");
  return createPlayAccess({ dbPath, key, googleClientId: process.env.APEX_PLAY_GOOGLE_CLIENT_ID?.trim() || "",
    ownerSub: process.env.APEX_PLAY_OWNER_SUB?.trim() || "" }).router;
}
