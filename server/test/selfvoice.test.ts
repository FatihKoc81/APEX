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
  assert.match(inputs.voice_url, /^https:\/\/apex\.example\/dub\/voice\/[a-f0-9]{32}$/);
  const link = inputs.voice_url.replace("https://apex.example", base);
  const meta = (await (await realFetch(`${base}/voice/self`, { headers: auth })).json()).saved;
  assert.equal(meta.voiceId, "me"); assert.equal(meta.bytes, audio.length);
  const got = await realFetch(link);
  assert.equal(got.status, 200); assert.deepEqual(Buffer.from(await got.arrayBuffer()), audio);
  await realFetch(link); await realFetch(link);
  assert.equal((await realFetch(link)).status, 404);   // three uses, then gone
  assert.equal((await realFetch(`${base}/dub/voice/${"0".repeat(32)}`)).status, 404);
});

test("the owner's encrypted recording replaces the ElevenLabs sample", async () => {
  const { createCipheriv, randomBytes } = await import("node:crypto");
  const { writeFileSync, mkdtempSync } = await import("node:fs");
  const { join } = await import("node:path"); const { tmpdir } = await import("node:os");
  const key = randomBytes(32), nonce = randomBytes(12), mp3 = Buffer.alloc(5000, 3);
  const c = createCipheriv("aes-256-gcm", key, nonce);
  const enc = Buffer.concat([nonce, c.update(mp3), c.final(), c.getAuthTag()]);
  const file = join(mkdtempSync(join(tmpdir(), "sv-")), "ses_klonu.enc"); writeFileSync(file, enc);
  process.env.SES_KLONU_FILE = file; process.env.SES_KLONU_KEY = key.toString("hex");
  const { ensureSelfVoice, ownerRecording } = await import("../src/selfvoice.js");
  assert.deepEqual(ownerRecording(), mp3);
  const meta = await ensureSelfVoice();
  assert.equal(meta?.bytes, 5000); assert.match(String(meta?.source), /^owner-file:/);
  assert.deepEqual(mem.get("voice/self.bin"), mp3);
  process.env.SES_KLONU_KEY = "00".repeat(32);
  assert.equal(ownerRecording(), null);
  delete process.env.SES_KLONU_KEY; delete process.env.SES_KLONU_FILE;
});

test("the recording goes to Kaggle once, again only after a failed run", async () => {
  const { saveSelfVoiceToKaggle } = await import("../src/selfvoice.js");
  let last = "failure"; const sent: string[] = [];
  const prev = globalThis.fetch;
  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = String(input);
    if (url.includes("ses-klonu-kaggle.yml/runs")) return Response.json({ workflow_runs: [{ status: "completed", conclusion: last }] });
    if (url.includes("ses-klonu-kaggle.yml/dispatches")) { sent.push(JSON.parse(init.body).inputs.voice_url); return new Response(null, { status: 204 }); }
    return prev(input, init);
  }) as typeof fetch;
  try {
    assert.equal(await saveSelfVoiceToKaggle(), true);
    assert.equal(await saveSelfVoiceToKaggle(), true);    // last run failed → again
    last = "success";
    assert.equal(await saveSelfVoiceToKaggle(), false);
    assert.equal(sent.length, 2); assert.match(sent[0], /\/dub\/voice\/[a-f0-9]{32}$/);
  } finally { globalThis.fetch = prev; }
});

test("own-face dub hands the owner's encrypted photo to the workflow through a short-lived link", async () => {
  const { writeFileSync, mkdtempSync } = await import("node:fs");
  const { join } = await import("node:path"); const { tmpdir } = await import("node:os");
  const { createCipheriv, randomBytes } = await import("node:crypto");
  const key = randomBytes(32), nonce = randomBytes(12), photo = Buffer.alloc(4096, 7);
  const c = createCipheriv("aes-256-gcm", key, nonce);
  const enc = Buffer.concat([nonce, c.update(photo), c.final(), c.getAuthTag()]);
  const file = join(mkdtempSync(join(tmpdir(), "yuz-")), "yuz.enc"); writeFileSync(file, enc);
  process.env.YUZ_FILE = file; process.env.SES_KLONU_KEY = key.toString("hex");
  try {
    const auth = { authorization: `Bearer ${token}`, "content-type": "application/json" };
    const r = await realFetch(`${base}/dub`, { method: "POST", headers: auth, body: JSON.stringify({ sourceUrl: "https://example.com/v.mp4", consent: true, selfFace: true }) });
    assert.equal(r.status, 202);
    const url = dispatched.at(-1).inputs.face_url;
    assert.match(url, /^https:\/\/apex\.example\/dub\/face\/[a-f0-9]{32}$/);
    const link = url.replace("https://apex.example", base);
    const got = await realFetch(link);
    assert.equal(got.status, 200); assert.deepEqual(Buffer.from(await got.arrayBuffer()), photo);
    assert.equal((await realFetch(link.replace("/face/", "/voice/"))).status, 404);   // a face link is not a voice link
  } finally { delete process.env.YUZ_FILE; delete process.env.SES_KLONU_KEY; }
});

test("ElevenLabs results are stored as voice references and served to the runner", async () => {
  const { issueVoiceLink } = await import("../src/selfvoice.js");
  const link = issueVoiceLink(base, 3600_000, 3);
  const id = link.split("/").pop()!;
  const piece = Buffer.alloc(8192, 3);
  const post = (b: Buffer) => realFetch(`${base}/dub/voice/${id}/ref`, { method: "POST", headers: { "content-type": "audio/mpeg" }, body: b });
  assert.equal((await post(Buffer.alloc(10))).status, 400);
  assert.equal((await post(piece)).status, 201);
  assert.equal((await post(piece)).status, 404);   // at most 2 uploads per link (the 400 counted too)
  assert.equal((await realFetch(`${base}/dub/voice/${"0".repeat(32)}/ref`, { method: "POST", body: piece })).status, 404);
  const list = await (await realFetch(`${base}/dub/voice/${id}/refs`)).json();
  assert.equal(list.refs.length, 1);
  const got = await realFetch(`${base}/dub/voice/${id}/ref/${list.refs[0].slot}`);
  assert.equal(got.status, 200);
  assert.equal(Buffer.from(await got.arrayBuffer()).length, piece.length);
  // reading refs does not use up the link's downloads
  for (let i = 0; i < 3; i++) assert.equal((await realFetch(`${base}/dub/voice/${id}`)).status, 200);
  const me = await (await realFetch(`${base}/voice/self`, { headers: { authorization: `Bearer ${token}` } })).json();
  assert.equal(me.refs, 1);
});

test("voice reference ring keeps REFS_MAX slots", async () => {
  const { addVoiceRef, listVoiceRefs, REFS_MAX } = await import("../src/selfvoice.js");
  for (let i = 0; i < REFS_MAX + 3; i++) await addVoiceRef(Buffer.alloc(5000, i));
  assert.equal((await listVoiceRefs()).length, REFS_MAX);
});
