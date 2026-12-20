// Şarkı / şiir senin sesinle (owner 2026-12-15): phone audio → Modal cover job (Demucs + APEX Klon) → MP3 polled by the app.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
process.env.HERETIC_API_KEY = "hk_test";
process.env.APEX_KLON_URL = "https://klon.example";
process.env.APEX_VOICE_OWN = "false";
process.env.APEX_KLON = "true";

const { createApp } = await import("../src/app.js");
const realFetch = globalThis.fetch;
let server: Server, base = "", token = "";
const seen = { bytes: 0, auth: "", polls: 0, trained: true, style: "", cancelled: "" };

before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = String(input);
    if (url.startsWith("https://klon.example/cover/start?")) {
      seen.bytes = init.body.length; seen.auth = init.headers.authorization; seen.style = new URL(url).searchParams.get("style") || "";
      return seen.trained ? Response.json({ id: "fc-ABC123" }) : new Response("yok", { status: 409 });
    }
    if (url.startsWith("https://klon.example/cover/result")) {
      assert.equal(new URL(url).searchParams.get("id"), "fc-ABC123");
      seen.polls++;
      return seen.polls < 2 ? Response.json({ state: "running" }, { status: 202 }) : new Response(Buffer.from("ID3sarki"), { headers: { "content-type": "audio/mpeg", "x-apex-style": "kiper", "x-apex-style-auto": "1" } });
    }
    if (url.startsWith("https://klon.example/cover/cancel")) { seen.cancelled = new URL(url).searchParams.get("id") || ""; return Response.json({ ok: true }); }
    if (url.startsWith("https://klon.example/")) return Response.json({ ok: true, ready: true, version: "v", status: {} });
    return realFetch(input, init);
  }) as typeof fetch;
  const r = await realFetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "test" }) });
  token = (await r.json() as any).token;
});
after(() => { globalThis.fetch = realFetch; server.close(); });

test("song audio becomes a cover job, polled until the MP3 is ready", async () => {
  const h = { authorization: `Bearer ${token}` };
  const song = Buffer.alloc(10_000, 7);
  const s = await realFetch(`${base}/voice/cover`, { method: "POST", headers: { ...h, "content-type": "audio/mp4" }, body: song });
  assert.equal(s.status, 202);
  const { id } = await s.json() as any;
  assert.equal(id, "fc-ABC123");
  assert.equal(seen.bytes, 10_000);
  assert.equal(seen.auth, "Bearer hk_test");
  assert.equal(seen.style, "auto");
  const p1 = await realFetch(`${base}/voice/cover/${id}`, { headers: h });
  assert.equal(p1.status, 202);
  const p2 = await realFetch(`${base}/voice/cover/${id}`, { headers: h });
  assert.equal(p2.status, 200);
  assert.equal(p2.headers.get("content-type"), "audio/mpeg");
  assert.equal(Buffer.from(await p2.arrayBuffer()).toString(), "ID3sarki");
  assert.equal(p2.headers.get("x-apex-style"), "kiper");
  assert.equal(p2.headers.get("x-apex-style-auto"), "1");
  assert.equal((await realFetch(`${base}/voice/cover/kotu`, { headers: h })).status, 404);
  assert.equal((await realFetch(`${base}/voice/cover`, { method: "POST", headers: h, body: Buffer.alloc(10) })).status, 400);
  seen.trained = false;
  const n = await realFetch(`${base}/voice/cover`, { method: "POST", headers: { ...h, "content-type": "audio/mp4" }, body: song });
  assert.equal(n.status, 409);
  assert.equal((await n.json() as any).code, "clone_not_trained");
});

test("Sesim: one-time style goes to the cover job; unknown styles mean auto", async () => {
  const h = { authorization: `Bearer ${token}` };
  seen.trained = true;
  assert.equal((await realFetch(`${base}/voice/cover?style=fikret`, { method: "POST", headers: h, body: Buffer.alloc(10_000, 1) })).status, 202);
  assert.equal(seen.style, "fikret");
  assert.equal((await realFetch(`${base}/voice/cover?style=kotu`, { method: "POST", headers: h, body: Buffer.alloc(10_000, 1) })).status, 202);
  assert.equal(seen.style, "auto");
});

test("Sil / Durdur: the Modal job is cancelled too", async () => {
  const h = { authorization: `Bearer ${token}` };
  const r = await realFetch(`${base}/voice/cover/fc-ABC123/cancel`, { method: "POST", headers: h });
  assert.equal(r.status, 200); assert.equal((await r.json() as any).ok, true);
  assert.equal(seen.cancelled, "fc-ABC123");
  assert.equal((await realFetch(`${base}/voice/cover/kotu/cancel`, { method: "POST", headers: h })).status, 404);
});
