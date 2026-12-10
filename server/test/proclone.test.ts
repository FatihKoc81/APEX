// APEX Klon (owner 2026-12-10): professional clone trained on all real recordings; the dub runner converts speech through it.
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

const { createApp } = await import("../src/app.js");
const { _setBlobStore } = await import("../src/blobstore.js");
const { issueVoiceLink } = await import("../src/selfvoice.js");
const { addSample } = await import("../src/voicelib.js");
const { syncProClone, trainingSet, setVersion } = await import("../src/proclone.js");

const mem = new Map<string, Buffer>();
_setBlobStore({ kind: "disk", get: async k => mem.get(k) ?? null, put: async (k, b) => { mem.set(k, b); } });
const realFetch = globalThis.fetch;
let server: Server, base = "", token = "";
const klon = { uploads: [] as number[], trains: [] as any[], ready: false, version: "", state: "", pitch: "", auth: "" };

before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = String(input);
    if (url === "https://klon.example/health") return Response.json({ ok: true, ready: klon.ready, version: klon.version, status: { state: klon.state, version: klon.version, updated: Date.now() / 1000 } });
    if (url === "https://klon.example/upload") { klon.uploads.push(init.body.length); klon.auth = init.headers.authorization; return Response.json({ id: "s" + klon.uploads.length }); }
    if (url === "https://klon.example/train") { const b = JSON.parse(init.body); klon.trains.push(b); klon.state = "training"; klon.version = b.version; return Response.json({ ok: true }); }
    if (url.startsWith("https://klon.example/convert")) {
      klon.pitch = new URL(url).searchParams.get("pitch") || "";
      if (!klon.ready) return new Response("yok", { status: 409 });
      return new Response(Buffer.from("RIFFklon"), { headers: { "content-type": "audio/wav" } });
    }
    return realFetch(input, init);
  }) as typeof fetch;
  const r = await realFetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "t" }) });
  token = (await r.json()).token;
});
after(() => { globalThis.fetch = realFetch; server.close(); _setBlobStore(undefined); });

test("trains once on real recordings only, not while training or when up to date", async () => {
  assert.equal(await syncProClone(), "no_samples");
  await addSample(Buffer.alloc(5000, 1), { name: "Ses kaydı 1", source: "owner-file" });
  await addSample(Buffer.alloc(6000, 2), { name: "Uygulama", source: "app" });
  await addSample(Buffer.alloc(7000, 3), { name: "Coşkulu", source: "eleven-tts" });
  const set = await trainingSet();
  assert.equal(set.length, 2);
  assert.equal(await syncProClone(), "started");
  assert.deepEqual(klon.uploads.sort(), [5000, 6000]);
  assert.equal(klon.auth, "Bearer hk_test");
  assert.equal(klon.trains[0].version, setVersion(set.map(s => s.id)));
  assert.equal(klon.trains[0].epochs, 250);
  assert.equal(await syncProClone(), "training");
  klon.state = "ready"; klon.ready = true;
  assert.equal(await syncProClone(), "ready");
  assert.equal(klon.trains.length, 1);
  await addSample(Buffer.alloc(8000, 4), { name: "Yeni", source: "app" });
  assert.equal(await syncProClone(), "started");   // new recording → retrain
  assert.equal(klon.trains.length, 2);
});

test("status for the app, conversion for the runner", async () => {
  const st = await (await realFetch(`${base}/voice/clone`, { headers: { authorization: `Bearer ${token}` } })).json();
  assert.equal(st.configured, true);
  const id = issueVoiceLink(base).split("/").pop()!;
  klon.ready = false;
  let r = await realFetch(`${base}/dub/voice/${id}/convert?pitch=-3`, { method: "POST", headers: { "content-type": "application/octet-stream" }, body: Buffer.alloc(2048, 5) });
  assert.equal(r.status, 409);
  klon.ready = true;
  assert.deepEqual(await (await realFetch(`${base}/dub/voice/${id}/clone`)).json(), { ready: true, version: klon.version });
  r = await realFetch(`${base}/dub/voice/${id}/convert?pitch=-3`, { method: "POST", headers: { "content-type": "application/octet-stream" }, body: Buffer.alloc(2048, 5) });
  assert.equal(r.status, 200);
  assert.equal(Buffer.from(await r.arrayBuffer()).toString(), "RIFFklon");
  assert.equal(klon.pitch, "-3");
  assert.equal((await realFetch(`${base}/dub/voice/${"0".repeat(32)}/convert`, { method: "POST", body: Buffer.alloc(2048) })).status, 404);
});
