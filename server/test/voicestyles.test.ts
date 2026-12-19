// Anlatım tarzları (owner 2026-12-19): his own ElevenLabs voice in "Fikret" / "Kiper" style, remixed voice when it exists.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
process.env.ELEVENLABS_API_KEY = "xi_test";
process.env.ELEVENLABS_BASE_URL = "https://eleven.example";

const { createApp } = await import("../src/app.js");
const { poemBreaks, resetVoiceStyleCache } = await import("../src/voicestyles.js");
const realFetch = globalThis.fetch;
let server: Server, base = "", token = "";
const tts: { voice: string; body: any }[] = [];
let withRemix = true;

before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = String(input);
    if (url === "https://eleven.example/v1/voices") return Response.json({ voices: [
      { voice_id: "own1", name: "Fatih", category: "cloned" },
      ...(withRemix ? [{ voice_id: "kip1", name: "Fatih · Kiper tarzı", category: "generated" }] : []),
      { voice_id: "lib", name: "Jessica", category: "premade" }] });
    const m = url.match(/^https:\/\/eleven\.example\/v1\/text-to-speech\/(\w+)/);
    if (m) { tts.push({ voice: m[1], body: JSON.parse(init.body) }); return new Response(Buffer.from("ID3audio")); }
    return realFetch(input, init);
  }) as any;
  const r = await realFetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "t" }) });
  token = (await r.json()).token;
});
after(() => { globalThis.fetch = realFetch; server.close(); });

const post = (path: string, body: any) => realFetch(base + path, { method: "POST", headers: { authorization: `Bearer ${token}`, "content-type": "application/json" }, body: JSON.stringify(body) });

test("styles list shows which remix exists", async () => {
  const r = await realFetch(base + "/voice/styles", { headers: { authorization: `Bearer ${token}` } });
  const { styles } = await r.json();
  assert.deepEqual(styles.map((s: any) => [s.key, s.remix, s.available]), [["fikret", false, true], ["kiper", false, true]]);
});

test("poem read in Kiper style uses his own clone with pauses (remix ignored)", async () => {
  tts.length = 0;
  const r = await post("/voice/read", { text: "Birinci satır\nİkinci satır\n\nYeni kıta", style: "siir", voiceStyle: "kiper" });
  assert.equal(r.status, 200);
  assert.equal(r.headers.get("x-apex-voice"), "style:kiper");
  assert.equal(tts[0].voice, "own1");
  assert.equal(tts[0].body.voice_settings.similarity_boost, 1);
  assert.equal(tts[0].body.voice_settings.speed, 0.85);
  assert.match(tts[0].body.text, /Birinci satır <break time="0\.8s" \/> İkinci satır <break time="1\.6s" \/> Yeni kıta/);
});

test("Fikret style without a remix falls back to his own clone", async () => {
  withRemix = false; resetVoiceStyleCache(); tts.length = 0;
  const r = await post("/voice/tts", { text: "Merhaba", voiceStyle: "fikret" });
  assert.equal(r.status, 200);
  assert.equal(tts[0].voice, "own1");
  assert.equal(tts[0].body.text, "Merhaba");
  assert.equal(tts[0].body.voice_settings.style, 0.3);
  withRemix = true; resetVoiceStyleCache();
});

test("poemBreaks keeps lines and stanzas", () => {
  assert.equal(poemBreaks("a\nb\n\n\nc"), 'a <break time="0.8s" /> b <break time="1.6s" /> c');
});
