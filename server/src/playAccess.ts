// Opt-in Play-only auth boundary. Mount before all legacy middleware/routes.
import { createCipheriv, createDecipheriv, createHash, randomBytes } from "node:crypto";
import { isAbsolute, resolve } from "node:path";
import express, { type Request, type Response, type NextFunction } from "express";
import { OAuth2Client } from "google-auth-library";
import { rateLimit } from "./rateLimit.js";
import { firestorePlayStoreFromEnv, sqlitePlayStore, type PlayStore, type Principal } from "./playStore.js";

const ISSUER = "https://accounts.google.com";
const OWNER_EMAIL = "fatihkoc7@gmail.com";
const SESSION_SECONDS = 12 * 60 * 60;
const NONCE_SECONDS = 300;
const ownKeys = {
  deepseek: { label: "DeepSeek", defaultModel: "deepseek-chat", origin: "https://api.deepseek.com/v1/chat/completions" },
  kimi: { label: "Kimi", defaultModel: "kimi-k3.1-pro", origin: "https://api.moonshot.ai/v1/chat/completions" },
} as const;
type Provider = keyof typeof ownKeys;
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
  return { account: { role: p.owner ? "owner" : "member", ...(p.displayName ? { displayName: p.displayName } : {}) }, capabilities: { legacyOwner: p.owner, byokText: true } };
}
function isProvider(value: string): value is Provider { return Object.hasOwn(ownKeys, value); }

// Nothing unlocked by an unverified email. Include owner subject in current configuration
// check as well as the original verified evidence carried by the session.
export function createPlayAccess(config: { dbPath?: string; store?: PlayStore; key: Buffer; googleClientId: string; ownerSub: string; ownerBootstrap?: boolean }, use: Dependencies = deps) {
  if ((!config.store && (!config.dbPath || !isAbsolute(config.dbPath))) || config.key.length !== 32 ||
      !/^[0-9]+-[A-Za-z0-9_-]+\.apps\.googleusercontent\.com$/.test(config.googleClientId) ||
      (config.ownerBootstrap ? config.ownerSub !== "" : !/^[A-Za-z0-9_-]{6,255}$/.test(config.ownerSub))) throw Error("APEX Play identity configuration incomplete");
  const store = config.store ?? sqlitePlayStore(config.dbPath!);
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
  const route = (handler: (req: Request, res: Response, next: NextFunction) => Promise<unknown>) =>
    (req: Request, res: Response, next: NextFunction) => { void handler(req,res,next).catch(next); };
  function sessionHash(req: Request) {
    const t = bearer.exec(req.get("Authorization") || "")?.[1];
    return t ? digest(t) : null;
  }
  async function find(req: Request) {
    const hash = sessionHash(req);
    const user = hash ? await store.find(hash, now()) : null;
    return hash && user ? {...user, hash, owner:user.owner && user.sub===config.ownerSub} : null;
  }
  async function verifiedGoogle(value: unknown) {
    if (typeof value !== "string" || value.length < 12 || value.length > 8192) return null;
    try {
      const c = await use.verify(value, config.googleClientId);
      if (!c || (c.iss !== ISSUER && c.iss !== "accounts.google.com") || c.email_verified !== true || !c.email ||
          typeof c.sub !== "string" || !/^[A-Za-z0-9_-]{6,255}$/.test(c.sub) ||
          typeof c.nonce !== "string" || !/^[A-Za-z0-9_-]{43}$/.test(c.nonce)) return null;
      const displayName = typeof c.name === "string" ? c.name.replace(/[\x00-\x1F\x7F]/g, "").trim().slice(0, 100) || undefined : undefined;
      return { sub:c.sub, owner:!config.ownerBootstrap && c.sub===config.ownerSub && c.email===OWNER_EMAIL, ownerEmail:c.email===OWNER_EMAIL, nonce:c.nonce, displayName };
    } catch { return null; }
  }
  r.post("/play/auth/challenge", rateLimit({ name: "play-challenge", windowMs: 60000, max: 12 }), json, route(async (req, res) => {
    const purpose = req.body?.purpose ?? "signin";
    if(purpose !== "signin" && purpose !== "delete") return err(res, 400, "invalid_challenge_purpose");
    const nonce = randomValue(), time = now();
    await store.issue(digest(nonce), time + NONCE_SECONDS, purpose, time);
    return res.json({ nonce, expiresIn: NONCE_SECONDS });
  }));
  r.post("/play/auth/google", rateLimit({ name: "play-google-login", windowMs: 60000, max: 9 }), json, route(async (req, res) => {
    const token = req.body?.idToken;
    if(typeof token !== "string" || token.length < 12 || token.length > 8192)return err(res,400,"invalid_id_token");
    const c=await verifiedGoogle(token);
    if(!c)return err(res,401,"google_identity_invalid");
    const time=now(), opaque="apxplay1."+randomValue();
    const row={sub:c.sub,owner:c.owner,displayName:c.displayName,expires:time+SESSION_SECONDS};
    if(!await store.signIn(digest(c.nonce),time,digest(opaque),row))return err(res,401,"google_challenge_invalid");
    return res.json({token:opaque,expiresIn:SESSION_SECONDS,...presentation(row),
      ...(config.ownerBootstrap && c.ownerEmail ? { ownerEnrollmentSubject: c.sub } : {})});
  }));
  r.get("/play/auth/me", route(async (req, res) => {
    const a=await find(req);
    return a ? res.json(presentation(a)) : err(res, 401, "play_auth_required");
  }));
  r.post("/play/auth/logout", route(async (req, res) => {
    const a=await find(req);
    if(!a)return err(res,401,"play_auth_required");
    await store.logout(a.hash);
    return res.json({ok:true});
  }));
  r.post("/play/auth/delete-account", rateLimit({name:"play-delete-account",windowMs:60000,max:5}), json, route(async (req,res)=>{
    if(req.body?.confirm!==true)return err(res,400,"confirmation_required");
    const c=await verifiedGoogle(req.body?.idToken);
    if(!c)return err(res,401,"google_identity_invalid");
    if(req.get("Authorization")){
      const a=await find(req);
      if(!a)return err(res,401,"play_auth_required");
      if(c.sub!==a.sub)return err(res,403,"account_subject_mismatch");
    }
    if(!await store.deleteAccount(digest(c.nonce),c.sub,now()))return err(res,401,"google_challenge_invalid");
    return res.json({ok:true});
  }));
  r.get("/play/providers", route(async (req, res) => {
    const a=await find(req);
    if(!a)return err(res,401,"play_auth_required");
    const stored=await store.providers(a.sub);
    res.json({ providers: Object.entries(ownKeys).map(([id, item]) => ({ id, label: item.label, defaultModel: item.defaultModel, configured: stored.includes(id as Provider) })) });
  }));
  r.put("/play/providers/:id", json, route(async (req, res) => {
    const a=await find(req);
    if(!a)return err(res,401,"play_auth_required");
    const id=String(req.params.id),value=req.body?.apiKey;
    if(!isProvider(id)||typeof value!=="string"||!/^[!-~]{8,512}$/.test(value))return err(res,400,"invalid_provider_key");
    if(!await store.setProvider(a.hash,a.sub,id,seal(value,a.sub,id),now()))return err(res,401,"play_auth_required");
    return res.json({ok:true});
  }));
  r.delete("/play/providers/:id", route(async (req, res) => {
    const a=await find(req);
    if(!a)return err(res,401,"play_auth_required");
    const id=String(req.params.id);
    if(!isProvider(id))return err(res,400,"invalid_provider");
    if(!await store.setProvider(a.hash,a.sub,id,null,now()))return err(res,401,"play_auth_required");
    return res.json({ok:true});
  }));
  const chatCaller=new WeakMap<Request,Principal>();
  r.post("/play/chat", rateLimit({name:"play-chat-ip",windowMs:60000,max:90}),
    route(async (req,res,next)=>{
      const a=await find(req);
      if(!a)return err(res,401,"play_auth_required");
      chatCaller.set(req,a);next();
    }),
    rateLimit({name:"play-byok-chat",windowMs:60000,max:25,key:req=>chatCaller.get(req)?.sub??req.ip??"unknown"}),
    json, route(async (req,res)=>{
    const a=chatCaller.get(req);
    if(!a)return err(res,401,"play_auth_required");
    const id = req.body?.provider;
    const list = req.body?.messages;
    if (typeof id !== "string" || !isProvider(id) || !Array.isArray(list) || list.length === 0 || list.length > 20 ||
        list.some(x => x == null || !["user", "assistant"].includes(x.role) || typeof x.content !== "string" || !x.content.trim() || x.content.length > 8000))
      return err(res, 400, "invalid_chat");
    if (new TextEncoder().encode(JSON.stringify(list)).length > 64_000) return err(res, 413, "chat_too_large");
    const sealed=await store.provider(a.sub,id);
    if(!sealed)return err(res,409,"add_provider_key");
    try {
      const item = ownKeys[id];
      const messages = list.map(x => ({ role: x.role, content: x.content }));
      const result = await use.modelFetch(item.origin, { method: "POST", redirect: "error", signal: AbortSignal.timeout(50000),
        headers: { Authorization: "Bearer " + open(sealed, a.sub, id), "Content-Type": "application/json" },
        body: JSON.stringify({ model: item.defaultModel, messages, max_tokens: 2048, stream: false }) });
      if (!result.ok) return err(res, 502, "byok_provider_rejected");
      const read = await result.json() as { choices?: { message?: { content?: unknown } }[] };
      const out = read.choices?.[0]?.message?.content;
      if (typeof out !== "string" || !out.trim()) return err(res, 502, "byok_provider_invalid_response");
      return res.json({ text: out, provider: id });
    } catch { return err(res, 502, "byok_provider_unavailable"); }
  }));
  // Allow a narrow authenticated bridge for the existing private owner client. The
  // public Play router never accepts legacy device bearer tokens, basic auth, or API keys.
  r.use(route(async (req, res, next) => {
    const a = await find(req);
    if (!a) return err(res, 401, "play_auth_required");
    if (!a.owner) return err(res, 403, "owner_only");
    if (/^\/(?:play|admin|apk)(?:\/|$)|^\/auth\/(?:status|enroll)(?:\/|$)|\/callback(?:\/|$)|^\/dub\/(?:source|voice|face)(?:\/|$)/i.test(req.path))
      return err(res, 404, "unavailable_in_play");
    trusted.set(req, { id: "play-owner:" + digest(ISSUER + ":" + a.sub), name: "APEX Play owner" });
    next();
  }));
  r.use((e: {type?: string}, _req: Request, res: Response, _next: NextFunction) => {
    if(e?.type==="entity.parse.failed")return err(res,400,"invalid_play_request");
    if(e?.type==="entity.too.large")return err(res,413,"invalid_play_request");
    return err(res,503,"play_account_store_unavailable");
  });
  return { router: r, close: () => store.close() };
}

export function playRouterFromEnv() {
  const dbPath = process.env.APEX_PLAY_DB_PATH?.trim() || "";
  if (dbPath && process.env.DATABASE_PATH && resolve(dbPath) === resolve(process.env.DATABASE_PATH)) {
    throw Error("Play account storage must not be the legacy database");
  }
  const key = Buffer.from(process.env.APEX_PLAY_BYOK_KEY_B64?.trim() || "", "base64");
  const storage = process.env.APEX_PLAY_STORAGE?.trim();
  if(storage && storage !== "firestore" && storage !== "sqlite") throw Error("Unknown APEX Play storage");
  if(process.env.NODE_ENV==="production" && storage!=="firestore") throw Error("Production APEX Play requires durable Firestore storage");
  const store=storage==="firestore"?firestorePlayStoreFromEnv():undefined;
  return createPlayAccess({ dbPath, store, key, googleClientId: process.env.APEX_PLAY_GOOGLE_CLIENT_ID?.trim() || "",
    ownerBootstrap: process.env.APEX_PLAY_OWNER_BOOTSTRAP === "true", ownerSub: process.env.APEX_PLAY_OWNER_SUB?.trim() || "" }).router;
}
