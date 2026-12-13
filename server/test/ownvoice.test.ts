// APEX Ses (owner's voice clone on Modal GPU): sync once per version, replies in the owner's voice, OpenAI when the GPU is cold.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
process.env.HERETIC_API_KEY = "hk_test";
process.env.APEX_VOICE_URL = "https://ses.example";
process.env.OPENAI_API_KEY = "sk_test";
process.env.APEX_VOICE_OWN_TIMEOUT_MS = "300";

const { createApp } = await import("../src/app.js");
const { _setBlobStore } = await import("../src/blobstore.js");
const { addVoiceRef, issueVoiceLink, SELF_VOICE_BLOB } = await import("../src/selfvoice.js");
const { syncOwnVoice, speakOwn } = await import("../src/ownvoice.js");

const mem = new Map<string, Buffer>();
_setBlobStore({ kind: "disk", get: async k => mem.get(k) ?? null, put: async (k, b) => { mem.set(k, b); } });
const realFetch = globalThis.fetch;
let server: Server, base = "", token = "";
const modal = { version: "", posts: 0, slow: false, lost: false, auth: [] as string[] };

before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = String(input);
    if (url === "https://ses.example/health") return Response.json({ ok: true, voice: !modal.lost && !!modal.version, version: modal.lost ? "" : modal.version });
    if (url === "https://ses.example/voice") {
      modal.posts++; modal.auth.push(init.headers.authorization);
      const b = JSON.parse(init.body);
      const { createHash } = await import("node:crypto");
      const h = createHash("sha256").update(Buffer.from(b.recording, "base64"));
      for (const r of b.refs) h.update(createHash("sha256").update(Buffer.from(r, "base64")).digest());
      modal.version = h.digest("hex").slice(0, 16); modal.lost = false;
      return Response.json({ ok: true, version: modal.version });
    }
    if (url === "https://ses.example/speak") {
      if (modal.slow) return new Promise((_r, rej) => init.signal.addEventListener("abort", () => rej(new Error("abort"))));
      if (modal.lost) return new Response("yok", { status: 409 });
      const fmt = JSON.parse(init.body).format;
      (modal as any).lastStyle = JSON.parse(init.body).style;
      return new Response(Buffer.from(fmt === "wav" ? "RIFFwav" : "ID3own"), { headers: { "content-type": "audio/mpeg" } });
    }
    if (url.endsWith("/audio/speech")) return new Response(Buffer.from("ID3openai"));
    return realFetch(input, init);
  }) as typeof fetch;
  const r = await realFetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "t" }) });
  token = (await r.json()).token;
});
after(() => { globalThis.fetch = realFetch; server.close(); _setBlobStore(undefined); });

test("recording + pieces go to the GPU once per version", async () => {
  assert.equal(await syncOwnVoice(), false);   // nothing recorded yet
  mem.set(SELF_VOICE_BLOB, Buffer.alloc(5000, 1));
  assert.equal(await syncOwnVoice(), true);
  assert.equal(await syncOwnVoice(), true);
  assert.equal(modal.posts, 1);
  assert.equal(modal.auth[0], "Bearer hk_test");
  await addVoiceRef(Buffer.alloc(6000, 2));
  assert.equal(await syncOwnVoice(), true);
  assert.equal(modal.posts, 2);
});

test("spoken replies use the owner's voice, OpenAI when the GPU is cold", async () => {
  const call = () => realFetch(`${base}/voice/tts`, { method: "POST", headers: { authorization: `Bearer ${token}`, "content-type": "application/json" }, body: JSON.stringify({ text: "Merhaba" }) });
  let r = await call();
  assert.equal(r.headers.get("x-apex-voice"), "own");
  assert.equal(Buffer.from(await r.arrayBuffer()).toString(), "ID3own");
  modal.slow = true;
  r = await call();
  assert.equal(Buffer.from(await r.arrayBuffer()).toString(), "ID3openai");
  modal.slow = false;
});

test("a container that lost the voice gets it again", async () => {
  modal.lost = true;
  const before = modal.posts;
  assert.equal((await speakOwn("Selam")).toString(), "ID3own");
  assert.equal(modal.posts, before + 1);
});

test("runner gets dub lines in the owner's voice through its link", async () => {
  const id = issueVoiceLink(base).split("/").pop()!;
  assert.deepEqual(await (await realFetch(`${base}/dub/voice/${id}/speak`)).json(), { ready: true });
  const r = await realFetch(`${base}/dub/voice/${id}/speak`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ text: "Bir satır." }) });
  assert.equal(r.status, 200);
  assert.equal(Buffer.from(await r.arrayBuffer()).toString(), "RIFFwav");
  assert.equal((await realFetch(`${base}/dub/voice/${"0".repeat(32)}/speak`, { method: "POST", headers: { "content-type": "application/json" }, body: "{\"text\":\"x\"}" })).status, 404);
});

test("Ş: poems are read only in the owner's voice, never OpenAI", async () => {
  modal.slow = false; modal.lost = false;
  const post = (text: string) => realFetch(`${base}/voice/read`, { method: "POST", headers: { authorization: `Bearer ${token}`, "content-type": "application/json" }, body: JSON.stringify({ text }) });
  const ok = await post("Gönlüm hoş gördü.");
  assert.equal(ok.status, 200);
  assert.equal(ok.headers.get("x-apex-voice"), "own");
  assert.equal(Buffer.from(await ok.arrayBuffer()).toString(), "ID3own");
  assert.equal((modal as any).lastStyle, "siir");   // poems: line by line, slower, more emotion
  assert.equal((await post("")).status, 400);
  process.env.APEX_VOICE_READ_TIMEOUT_MS = "200";
  modal.slow = true;
  const cold = await post("Bir dize.");
  modal.slow = false;
  assert.equal(cold.status, 504);
  assert.equal((await cold.json()).code, "own_voice_timeout");
});
