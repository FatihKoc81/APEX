// Owner's voice library: app recordings, ElevenLabs samples, one order for the runner and the GPU.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
process.env.ELEVENLABS_API_KEY = "xi_test";
process.env.ELEVENLABS_BASE_URL = "https://eleven.example";
delete process.env.HERETIC_API_KEY;

const { createApp } = await import("../src/app.js");
const { _setBlobStore } = await import("../src/blobstore.js");
const { addVoiceRef, issueVoiceLink, SELF_VOICE_BLOB } = await import("../src/selfvoice.js");
const { importAllVoices, materialList } = await import("../src/voicelib.js");

const mem = new Map<string, Buffer>();
_setBlobStore({ kind: "disk", get: async k => mem.get(k) ?? null, put: async (k, b) => { mem.set(k, b); } });
const realFetch = globalThis.fetch;
let server: Server, base = "", token = "";
const edits: string[] = [];

before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = String(input);
    if (url === "https://eleven.example/v1/voices") return Response.json({ voices: [
      { voice_id: "own1", name: "Fatih", category: "cloned", samples: [{ sample_id: "s1" }, { sample_id: "s2" }] },
      { voice_id: "lib", name: "Jessica", category: "premade", samples: [{ sample_id: "x" }] }] });
    if (url === "https://eleven.example/v1/voices/own1") return Response.json({ samples: [{ sample_id: "s1" }, { sample_id: "s2" }, { sample_id: "gone" }] });
    const m = url.match(/voices\/(\w+)\/samples\/(\w+)\/audio$/);
    if (m) return m[2] === "gone" ? new Response("no", { status: 404 }) : new Response(Buffer.alloc(8000, m[2].charCodeAt(1)));
    if (url === "https://eleven.example/v1/voices/own1/edit") { edits.push(url); return Response.json({ status: "ok" }); }
    return realFetch(input, init);
  }) as typeof fetch;
  const r = await realFetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "t" }) });
  token = (await r.json()).token;
});
after(() => { globalThis.fetch = realFetch; server.close(); _setBlobStore(undefined); });

const auth = () => ({ authorization: `Bearer ${token}` });

test("imports every ElevenLabs sample of the owner's own voice once", async () => {
  mem.set(SELF_VOICE_BLOB, Buffer.alloc(5000, 9));
  const r = await importAllVoices();
  assert.equal(r.eleven, 2);
  assert.equal(r.added, 3);   // saved recording + s1 + s2 (not the library voice)
  assert.equal((await importAllVoices()).added, 0);
});

test("app uploads, lists and deletes recordings; ElevenLabs gets them too", async () => {
  let r = await realFetch(`${base}/voice/samples`, { method: "POST", headers: { ...auth(), "content-type": "audio/mp4", "x-apex-name": encodeURIComponent("Kayıt 1") }, body: Buffer.alloc(9000, 3) });
  assert.equal(r.status, 201);
  const { sample } = await r.json();
  assert.equal(sample.name, "Kayıt 1");
  assert.equal((await realFetch(`${base}/voice/samples`, { method: "POST", headers: { ...auth(), "content-type": "audio/mp4" }, body: Buffer.alloc(9000, 3) })).status, 200);
  assert.equal((await realFetch(`${base}/voice/samples`, { method: "POST", headers: { ...auth(), "content-type": "audio/mp4" }, body: Buffer.alloc(100) })).status, 400);
  await new Promise(res => setTimeout(res, 50));
  assert.equal(edits.length, 1);
  const list = await (await realFetch(`${base}/voice/samples`, { headers: auth() })).json();
  assert.equal(list.samples.length, 4);
  assert.equal(list.samples[0].id, sample.id);
  assert.equal(list.samples[0].eleven, true);
  assert.equal((await realFetch(`${base}/voice/samples/${sample.id}`, { method: "DELETE", headers: auth() })).status, 200);
  assert.equal((await realFetch(`${base}/voice/samples/${sample.id}`, { method: "DELETE", headers: auth() })).status, 404);
});

test("runner sees recording first, then library, then ElevenLabs pieces", async () => {
  await addVoiceRef(Buffer.alloc(6000, 7));
  const kinds = (await materialList()).map(m => m.kind);
  assert.deepEqual(kinds, ["rec", "lib", "lib", "ref"]);   // the saved recording is not repeated from the library
  const id = issueVoiceLink(base).split("/").pop()!;
  const items = (await (await realFetch(`${base}/dub/voice/${id}/samples`)).json()).items;
  assert.equal(items.length, 4);
  const a = await realFetch(`${base}/dub/voice/${id}/sample/3`);
  assert.equal(Buffer.from(await a.arrayBuffer()).length, 6000);
  assert.equal((await realFetch(`${base}/dub/voice/${id}/sample/9`)).status, 404);
  assert.equal((await realFetch(`${base}/dub/voice/${"0".repeat(32)}/samples`)).status, 404);
});
