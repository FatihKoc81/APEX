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
function memStore() {
  const m = new Map<string, Buffer>();
  return { kind: "disk" as const, m, get: async (k: string) => m.get(k) ?? null, put: async (k: string, b: Buffer) => { m.set(k, b); } };
}
test("POST /livedub/tts uçtan uca: istek gövdesi, Opus yanıtı, ikinci istek depodan (ücretsiz)", async () => {
  const { _setBlobStore } = await import("../src/blobstore.js");
  const mem = memStore(); _setBlobStore(mem);
  const token = await enroll();
  process.env.OPENAI_API_KEY = "sk-test";
  let giden: any = null;
  globalThis.fetch = (async (url: any, init: any) => {
    if (String(url).includes("/audio/speech")) { giden = JSON.parse(init.body); return new Response(new Uint8Array([82, 73, 70, 70]), { status: 200 }); }
    return realFetch(url, init);
  }) as any;
  const istek = () => realFetch(`${base}/livedub/tts`, { method: "POST", headers: { "content-type": "application/json", authorization: `Bearer ${token}` }, body: JSON.stringify({ text: "Merhaba", gender: "f", rank: 0, emotion: "korkmuş", speed: 1.21 }) });
  const r = await istek();
  assert.equal(r.status, 200);
  assert.equal(r.headers.get("content-type"), "audio/ogg");
  assert.equal(r.headers.get("x-dublaj-cache"), "miss");
  assert.equal(giden.voice, "nova"); assert.equal(giden.response_format, "opus"); assert.equal(giden.speed, 1.2); assert.match(giden.instructions, /korkmuş/);
  assert.equal(mem.m.size, 1);
  giden = null; delete process.env.OPENAI_API_KEY; // anahtar olmasa da depodaki ses verilir
  const r2 = await istek();
  globalThis.fetch = realFetch; _setBlobStore(undefined);
  assert.equal(r2.status, 200); assert.equal(r2.headers.get("x-dublaj-cache"), "hit"); assert.equal(giden, null);
  assert.deepEqual(new Uint8Array(await r2.arrayBuffer()), new Uint8Array([82, 73, 70, 70]));
});

test("aylık ses bütçesi: dolunca OpenAI'a gidilmez, depodaki satır yine verilir", async () => {
  const { _setBlobStore } = await import("../src/blobstore.js");
  const tts = await import("../src/dubtts.js");
  const mem = memStore(); _setBlobStore(mem); tts._resetHarcama();
  process.env.OPENAI_API_KEY = "sk-test"; process.env.DUBLAJ_TTS_MONTHLY_USD = "1"; process.env.DUBLAJ_TTS_CHARS_PER_USD = "20";
  let cagri = 0;
  globalThis.fetch = (async (url: any, init: any) => { if (String(url).includes("/audio/speech")) { cagri++; return new Response(new Uint8Array([1, 2]), { status: 200 }); } return realFetch(url, init); }) as any;
  try {
    await tts.dubTts({ text: "Onbeş karakter.", gender: "m", rank: 0 });          // 15 karakter: sığar
    await assert.rejects(tts.dubTts({ text: "Yeni bir satır", gender: "m", rank: 0 }), (e: any) => e.code === "tts_budget");
    const tekrar = await tts.dubTts({ text: "Onbeş karakter.", gender: "m", rank: 0 }); // depoda: bütçe gerekmez
    assert.equal(tekrar.cached, true); assert.equal(cagri, 1);
    assert.equal((await tts.ttsHarcama()).chars, 15);
    await tts.harcamaYaz(); tts._resetHarcama();
    assert.equal((await tts.ttsHarcama()).chars, 15); // kalıcı
  } finally {
    globalThis.fetch = realFetch; _setBlobStore(undefined); tts._resetHarcama();
    delete process.env.OPENAI_API_KEY; delete process.env.DUBLAJ_TTS_MONTHLY_USD; delete process.env.DUBLAJ_TTS_CHARS_PER_USD;
  }
});

test("ElevenLabs: anahtar varsa önce o, kota dolunca OpenAI'a geçer; ses depoya yazılır", async () => {
  const { _setBlobStore } = await import("../src/blobstore.js");
  const tts = await import("../src/dubtts.js");
  const mem = memStore(); _setBlobStore(mem); tts._resetHarcama(); tts._resetEleven();
  process.env.OPENAI_API_KEY = "sk-test"; process.env.ELEVENLABS_API_KEY = "el-test";
  let eleven = 0, openai = 0, kotaDoldu = false;
  globalThis.fetch = (async (url: any, init: any) => {
    const u = String(url);
    if (u.includes("api.elevenlabs.io/v1/text-to-speech/")) {
      eleven++;
      assert.equal(init.headers["xi-api-key"], "el-test");
      assert.equal(JSON.parse(init.body).model_id, "eleven_multilingual_v2");
      return kotaDoldu ? new Response('{"detail":{"status":"quota_exceeded"}}', { status: 401 }) : new Response(new Uint8Array([9, 9]), { status: 200 });
    }
    if (u.includes("/audio/speech")) { openai++; return new Response(new Uint8Array([1, 2]), { status: 200 }); }
    return realFetch(url, init);
  }) as any;
  try {
    const a = await tts.dubTts({ text: "Merhaba dünya", gender: "f", rank: 1 });
    assert.equal(a.engine, "elevenlabs"); assert.equal(a.contentType, "audio/mpeg"); assert.equal(eleven, 1); assert.equal(openai, 0);
    const a2 = await tts.dubTts({ text: "Merhaba dünya", gender: "f", rank: 1 });   // depodan
    assert.equal(a2.cached, true); assert.equal(eleven, 1);
    kotaDoldu = true;
    const b = await tts.dubTts({ text: "Başka bir satır", gender: "m", rank: 0 });  // kota doldu: OpenAI
    assert.equal(b.contentType, "audio/ogg"); assert.equal(openai, 1);
    await tts.dubTts({ text: "Üçüncü satır", gender: "m", rank: 0 });               // bu ay ElevenLabs bir daha denenmez
    assert.equal(eleven, 2); assert.equal(openai, 2);
  } finally {
    globalThis.fetch = realFetch; _setBlobStore(undefined); tts._resetHarcama(); tts._resetEleven();
    delete process.env.OPENAI_API_KEY; delete process.env.ELEVENLABS_API_KEY;
  }
});

test("depo sınırı: dolunca yeni dosya yazılmaz, okuma sürer, kullanım kalıcı", async () => {
  const { LimitedStore, StoreFullError } = await import("../src/blobstore.js");
  const mem = memStore();
  const st = new LimitedStore(mem, 10);
  await st.put("tts/a.ogg", Buffer.alloc(6), "audio/ogg");
  await assert.rejects(st.put("tts/b.ogg", Buffer.alloc(6), "audio/ogg"), StoreFullError);
  await st.put("lib/index.json", Buffer.alloc(50), "application/json"); // liste her zaman güncellenir
  assert.equal((await st.get("tts/a.ogg"))!.length, 6);
  assert.equal(await st.full(), false);
  await st.flush();
  const st2 = new LimitedStore(mem, 10);
  assert.equal(await st2.usedBytes(), 6);
});

test("film kütüphanesi: kaydet, listele, aynı film ikinci kez hazırlanmaz", async () => {
  const { _setBlobStore } = await import("../src/blobstore.js");
  const lib = await import("../src/filmlib.js");
  const mem = memStore(); _setBlobStore(mem); lib._resetLibraryCache();
  assert.equal(lib.filmSlug("Başlangıç (Inception)", 2010), "baslangic-inception-2010");
  const lines = Array.from({ length: 80 }, (_, i) => ({ s: i * 1000, e: i * 1000 + 800, t: "Satır " + i, sp: "Cobb", g: "m" as const }));
  const script = { title: "Inception", year: 2010, sourceLanguage: "en", lines, speakers: [{ name: "Cobb", g: "m", lines: 80 }] };
  assert.equal(await lib.saveToLibrary({ ...script, lines: lines.slice(0, 10) }), null); // çok kısa: kaydedilmez
  assert.equal(await lib.saveToLibrary(script), "inception-2010");
  assert.equal(await lib.saveToLibrary({ ...script, sourceLanguage: "tr" }), "inception-2010"); // ilki korunur
  assert.equal((await lib.getLibraryScript("inception-2010"))!.sourceLanguage, "en");
  assert.equal((await lib.findInLibrary("inception"))!.id, "inception-2010");
  assert.equal(await lib.findInLibrary("Inception", 1999), null);
  const token = await enroll();
  const r = await realFetch(`${base}/livedub/library`, { headers: { authorization: `Bearer ${token}` } });
  const j = await r.json() as any;
  assert.equal(j.films.length, 1); assert.equal(j.films[0].title, "Inception"); assert.equal(j.films[0].lines, 80);
  const r2 = await realFetch(`${base}/livedub/library/inception-2010`, { headers: { authorization: `Bearer ${token}` } });
  assert.equal(((await r2.json()) as any).script.lines.length, 80);
  assert.equal((await realFetch(`${base}/livedub/library/yok`, { headers: { authorization: `Bearer ${token}` } })).status, 404);
  // Hazırla: ad kütüphanede varsa altyazı aranmaz, iş hemen biter
  const p = await realFetch(`${base}/livedub/prepare`, { method: "POST", headers: { "content-type": "application/json", authorization: `Bearer ${token}` }, body: JSON.stringify({ title: "Inception" }) });
  const { id } = await p.json() as any;
  let st: any;
  for (let i = 0; i < 20; i++) { st = await (await realFetch(`${base}/livedub/prepare/${id}`, { headers: { authorization: `Bearer ${token}` } })).json(); if (st.state !== "running") break; await new Promise(r => setTimeout(r, 20)); }
  _setBlobStore(undefined); lib._resetLibraryCache();
  assert.equal(st.state, "done"); assert.equal(st.fromLibrary, true); assert.equal(st.libraryId, "inception-2010"); assert.equal(st.script.lines.length, 80);
});
