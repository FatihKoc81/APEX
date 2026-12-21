import { ownerFromPlay, playMode } from "./playAccess.js";
import { createHash, createHmac, randomBytes, randomUUID, timingSafeEqual } from "node:crypto";
import type { Request, Response, NextFunction } from "express";
import { db } from "./db.js";

const hash = (value: string) => createHash("sha256").update(value).digest("hex");
function safeEqual(a: string, b: string) {
  const aa = Buffer.from(a), bb = Buffer.from(b);
  return aa.length === bb.length && timingSafeEqual(aa, bb);
}

// Device tokens are HMAC-signed so they survive restarts and redeploys on hosts
// with an ephemeral disk (Render free tier wipes SQLite). The signing secret is
// APEX_TOKEN_SECRET, or derived from APEX_ENROLLMENT_CODE when that is not set.
// Rotating the secret (or the enrollment code without a token secret) revokes
// every device at once. Individual revocations are stored in SQLite.
const TOKEN_PREFIX = "apx1";
export function signingSecret(): string | null {
  const explicit = process.env.APEX_TOKEN_SECRET?.trim();
  if (explicit) return explicit;
  const code = process.env.APEX_ENROLLMENT_CODE?.trim();
  return code ? hash("apex-device-token:" + code) : null;
}
function sign(payload: string, secret: string) {
  return createHmac("sha256", secret).update(payload).digest("base64url");
}
export function issueDeviceToken(id: string, name: string): string | null {
  const secret = signingSecret();
  if (!secret) return null;
  const payload = Buffer.from(JSON.stringify({ d: id, n: name, iat: Math.floor(Date.now() / 1000), r: randomBytes(6).toString("base64url") })).toString("base64url");
  return `${TOKEN_PREFIX}.${payload}.${sign(payload, secret)}`;
}
export function verifyDeviceToken(token: string): { id: string; name: string } | null {
  const parts = token.split(".");
  if (parts.length !== 3 || parts[0] !== TOKEN_PREFIX) return null;
  const secret = signingSecret();
  if (!secret || !safeEqual(sign(parts[1], secret), parts[2])) return null;
  try {
    const p = JSON.parse(Buffer.from(parts[1], "base64url").toString("utf8"));
    if (typeof p.d !== "string") return null;
    const revoked = db.prepare("SELECT 1 FROM devices WHERE id=? AND revoked_at IS NOT NULL").get(p.d);
    return revoked ? null : { id: p.d, name: String(p.n || "Android cihaz") };
  } catch { return null; }
}

export function enrollDevice(inviteCode: string, name: string) {
  const expected = process.env.APEX_ENROLLMENT_CODE?.trim();
  if (!expected || !safeEqual(hash(inviteCode.trim()), hash(expected))) return null;
  const id = randomUUID(), now = new Date().toISOString(), deviceName = name.slice(0, 80) || "Android cihaz";
  const token = issueDeviceToken(id, deviceName) ?? randomBytes(32).toString("base64url");
  db.prepare("INSERT INTO devices(id,name,token_hash,created_at) VALUES(?,?,?,?)").run(id, deviceName, hash(token), now);
  return { id, token };
}

export function deviceFromRequest(req: Request): { id: string; name: string } | null {
  if (playMode()) return ownerFromPlay(req); // reject all legacy device credentials in the Play backend
  const token = String(req.header("authorization") || "").replace(/^Bearer\s+/i, "").trim();
  if (!token) return null;
  const signed = verifyDeviceToken(token);
  if (signed) return signed;
  // Legacy random tokens issued before signed tokens existed.
  return (db.prepare("SELECT id,name FROM devices WHERE token_hash=? AND revoked_at IS NULL").get(hash(token)) as any) ?? null;
}

export function requireDevice(req: Request, res: Response, next: NextFunction) {
  const hasToken = Boolean(String(req.header("authorization") || "").replace(/^Bearer\s+/i, "").trim());
  if (!hasToken) return res.status(401).json({ error: "Cihaz yetkilendirmesi gerekli", code: "auth_required" });
  const device = deviceFromRequest(req);
  if (!device) return res.status(401).json({ error: "Cihaz yetkisi geçersiz veya iptal edilmiş. Cihazı yeniden yetkilendirin.", code: "auth_invalid" });
  (req as any).device = device;
  next();
}

export function revokeDevice(id: string) {
  const now = new Date().toISOString();
  const changed = db.prepare("UPDATE devices SET revoked_at=? WHERE id=? AND revoked_at IS NULL").run(now, id).changes > 0;
  if (changed) return true;
  // Signed tokens may belong to a device row lost on an ephemeral disk; record the revocation anyway.
  const exists = db.prepare("SELECT 1 FROM devices WHERE id=?").get(id);
  if (exists) return false;
  db.prepare("INSERT INTO devices(id,name,token_hash,created_at,revoked_at) VALUES(?,?,?,?,?)").run(id, "iptal edilmiş cihaz", hash("revoked:" + id), now, now);
  return true;
}
export function listDevices() {
  return db.prepare("SELECT id,name,created_at,revoked_at FROM devices ORDER BY created_at DESC").all();
}
export function requireAdmin(req: Request, res: Response, next: NextFunction) {
  if (playMode()) return res.status(403).json({ error: "Yönetici uç noktası Play dağıtımında kapalı" });
  const expected = process.env.APEX_ADMIN_TOKEN?.trim(), supplied = String(req.header("x-apex-admin") || "").trim();
  if (!expected || !supplied || !safeEqual(hash(supplied), hash(expected))) return res.status(403).json({ error: "Yönetici yetkisi gerekli" });
  next();
}
