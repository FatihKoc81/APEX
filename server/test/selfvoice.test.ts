// The owner's ElevenLabs voice recording: copied into APEX's store, served to the dub workflow, attached to own-voice jobs.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
process.env.APEX_DUB_RATE_PER_HOUR = "1000";
process.env.ELEVENLABS_API_KEY = "el_test";
process.env.DUB_GITHUB_TOKEN = "ghp_test";
process.env.RENDER_EXTERNAL_URL = "https://apex.example";

const { createApp } = await import("../src/app.js");
const { _setBlobStore } = await import("../src/blobstore.js");
const { pickOwnVoice, selfVoiceKey } = await import("../src/selfvoice.js");

const mem = new Map<string, Buffer>();
_setBlobStore({ kind: "disk", get: async k => mem.get(k) ?? null, put: async (k, b) => { mem.set(k, b); } });
const realFetch = globalThis.fetch;
let server: Server, base = "", token = "";
const dispatched: any[] = [];
const audio = Buffer.alloc(4096, 7);

before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = String(input);
    if (url.startsWith("https://api.elevenlabs.io/v1/voices/me/samples/s1/audio")) return new Response(audio);
    if (url === "https://api.elevenlabs.io/v1/voices") return Response.json({ voices: [{ voice_id: "lib", category: "premade" }, { voice_id: "me", name: "Fatih", category: "cloned", samples: [{ sample_id: "s1", mime_type: "audio/mpeg" }] }] });
    if (url.startsWith("https://api.github.com/")) { dispatched.push(JSON.parse(init.body)); return new Response(null, { status: 204 }); }
    return realFetch(input, init);
  }) as typeof fetch;
  const r = await realFetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "t" }) });
  token = (await r.json()).token;
});
after(() => { globalThis.fetch = realFetch; server.close(); _setBlobStore(undefined); });

test("pickOwnVoice prefers the owner's cloned voice", () => {
  assert.equal(pickOwnVoice([{ voice_id: "a", category: "professional" }, { voice_id: "b", category: "cloned" }]).voice_id, "b");
  assert.equal(pickOwnVoice([{ voice_id: "j", category: "professional", is_owner: false }]), undefined);
  assert.equal(pickOwnVoice([{ voice_id: "p", category: "professional", is_owner: true }]).voice_id, "p");
  assert.equal(pickOwnVoice([{ voice_id: "a", category: "premade" }]), undefined);
});

test("own-voice dub saves the ElevenLabs recording and hands it to the workflow", async () => {
  const auth = { authorization: `Bearer ${token}`, "content-type": "application/json" };
  assert.equal((await (await realFetch(`${base}/voice/self`, { headers: auth })).json()).saved, null);
  const r = await realFetch(`${base}/dub`, { method: "POST", headers: auth, body: JSON.stringify({ sourceUrl: "https://example.com/v.mp4", consent: true, selfVoice: true }) });
  assert.equal(r.status, 202);
  const inputs = dispatched.at(-1).inputs;
  assert.equal(inputs.self_voice, "eleven");
  assert.equal(inputs.voice_url, `https://apex.example/dub/voice/${selfVoiceKey()}`);
  const meta = (await (await realFetch(`${base}/voice/self`, { headers: auth })).json()).saved;
  assert.equal(meta.voiceId, "me"); assert.equal(meta.bytes, audio.length);
  const got = await realFetch(`${base}/dub/voice/${selfVoiceKey()}`);
  assert.equal(got.status, 200); assert.deepEqual(Buffer.from(await got.arrayBuffer()), audio);
  assert.equal((await realFetch(`${base}/dub/voice/${"0".repeat(32)}`)).status, 404);
});
