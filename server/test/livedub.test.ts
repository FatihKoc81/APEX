// Live dubbing endpoint: Whisper (auto language) → Turkish translation. Providers and Groq are mocked.
import { test, before, after, beforeEach } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
for (const k of Object.keys(process.env)) if (/_API_KEY$|_BASE_URL$|PROVIDER_ORDER$/.test(k)) delete process.env[k];

const llm = await import("../src/llm.js");
const { createApp } = await import("../src/app.js");
const { cleanLine } = await import("../src/livedub.js");

let server: Server; let base = "";
const realFetch = globalThis.fetch;
const realCall = llm.transport.call;
before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
});
after(() => { server.close(); });
beforeEach(() => { globalThis.fetch = realFetch; llm.transport.call = realCall; llm.resetProviderHealth(); process.env.GROQ_API_KEY = "gk"; });

async function enroll(): Promise<string> {
  const r = await realFetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "tv" }) });
  return (await r.json()).token;
}
const post = (token: string, body: unknown) => realFetch(`${base}/livedub/segment`, { method: "POST", headers: { "content-type": "application/json", authorization: `Bearer ${token}` }, body: JSON.stringify(body) });
const audio = Buffer.alloc(6000, 3).toString("base64");

function mockWhisper(reply: any, seen: { form?: FormData }) {
  globalThis.fetch = (async (url: any, init: any) => {
    assert.equal(String(url), "https://api.groq.com/openai/v1/audio/transcriptions");
    seen.form = init.body;
    return new Response(JSON.stringify(reply), { status: 200 });
  }) as any;
}

test("a spoken English line comes back as a Turkish line to speak", async () => {
  const token = await enroll();
  const seen: { form?: FormData } = {};
  mockWhisper({ text: " Where were you last night? ", language: "english", duration: 2.1, segments: [{ start: 0, end: 2.1, no_speech_prob: 0.02 }] }, seen);
  let prompt = ""; let system = "";
  llm.transport.call = async (cfg, input: any) => { prompt = JSON.stringify(input.messages); system = JSON.stringify(input); return { text: "«Çeviri: Dün gece neredeydin?»", model: "m" }; };
  const r = await post(token, { audio, context: ["I waited for you."] });
  assert.equal(r.status, 200);
  const j = await r.json();
  assert.equal(j.text, "Dün gece neredeydin?");
  assert.equal(j.source, "Where were you last night?");
  assert.equal(j.language, "english");
  assert.equal(j.provider, "groq");
  assert.equal(seen.form?.get("language"), null, "language is detected, not forced to Turkish");
  assert.equal(seen.form?.get("response_format"), "verbose_json");
  assert.match(prompt, /I waited for you/);
  assert.match(system, /dublaj/);
});

test("music, Turkish speech and empty pieces are not dubbed", async () => {
  const token = await enroll();
  let calls = 0;
  llm.transport.call = async () => { calls++; return { text: "x", model: "m" }; };
  mockWhisper({ text: "la la la", language: "english", segments: [{ start: 0, end: 5, no_speech_prob: 0.9 }] }, {});
  assert.equal((await (await post(token, { audio })).json()).skipped, "silence");
  mockWhisper({ text: "Nereye gidiyorsun?", language: "turkish", segments: [{ start: 0, end: 2, no_speech_prob: 0.01 }] }, {});
  assert.equal((await (await post(token, { audio })).json()).skipped, "turkish");
  mockWhisper({ text: "Altyazı M.K.", language: "turkish", segments: [] }, {});
  assert.equal((await (await post(token, { audio })).json()).skipped, "empty");
  assert.equal(calls, 0);
});

test("needs a device token and a valid body", async () => {
  const r = await realFetch(`${base}/livedub/segment`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ audio }) });
  assert.equal(r.status, 401);
  const token = await enroll();
  assert.equal((await post(token, { audio: "short" })).status, 400);
});

test("cleanLine strips labels, quotes and think blocks", () => {
  assert.equal(cleanLine('<think>hmm</think> Türkçe: "Hadi gidelim!"'), "Hadi gidelim!");
  assert.equal(cleanLine("**Seni seviyorum.**"), "Seni seviyorum.");
});

// DublajTR OpenAI sesi (sahip 2026-11-29)
test("POST /livedub/tts: OpenAI'ye karaktere göre ses ve duygu talimatı gider, WAV döner", async () => {
  const { sesSec, talimat } = await import("../src/dubtts.js");
  assert.equal(sesSec("m", 0), "onyx"); assert.equal(sesSec("f", 1), "coral"); assert.equal(sesSec("?", 0), "onyx");
  assert.match(talimat("öfkeli", 1.3), /öfkeli/); assert.match(talimat("öfkeli", 1.3), /hızlı/);
});
test("POST /livedub/tts uçtan uca: istek gövdesi ve WAV yanıtı", async () => {
  const token = await enroll();
  process.env.OPENAI_API_KEY = "sk-test";
  let giden: any = null;
  globalThis.fetch = (async (url: any, init: any) => {
    if (String(url).includes("/audio/speech")) { giden = JSON.parse(init.body); return new Response(new Uint8Array([82, 73, 70, 70]), { status: 200 }); }
    return realFetch(url, init);
  }) as any;
  const r = await realFetch(`${base}/livedub/tts`, { method: "POST", headers: { "content-type": "application/json", authorization: `Bearer ${token}` }, body: JSON.stringify({ text: "Merhaba", gender: "f", rank: 0, emotion: "korkmuş", speed: 1.2 }) });
  globalThis.fetch = realFetch; delete process.env.OPENAI_API_KEY;
  assert.equal(r.status, 200);
  assert.equal(r.headers.get("content-type"), "audio/wav");
  assert.equal(giden.voice, "nova"); assert.equal(giden.response_format, "wav"); assert.match(giden.instructions, /korkmuş/);
});
