// node --test cloudflare/yedek/worker.test.mjs — no network; fetch is mocked.
import test from "node:test";
import assert from "node:assert/strict";
import { createHmac, generateKeyPairSync } from "node:crypto";
import { execFileSync } from "node:child_process";
import { writeFileSync, mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import worker, { resetCache, poemBreaks } from "./worker.js";

const here = dirname(fileURLToPath(import.meta.url));
const SECRET = "test-secret-123";
// A token exactly as server/src/auth.ts makes it.
function renderToken(id) {
  const payload = Buffer.from(JSON.stringify({ d: id, n: "Telefon", iat: 1, r: "abc" })).toString("base64url");
  return `apx1.${payload}.${createHmac("sha256", SECRET).update(payload).digest("base64url")}`;
}
const call = (env, path, init = {}) => { resetCache(); return worker.fetch(new Request("https://x.dev" + path, init), env); };
const realFetch = globalThis.fetch;

test("health works without keys", async () => {
  const r = await call({}, "/health");
  const j = await r.json();
  assert.equal(r.status, 200); assert.equal(j.server, "cloudflare"); assert.equal(j.tokensAccepted, false);
});

test("Render's device token is accepted, a forged one is not", async () => {
  const env = { APEX_TOKEN_SECRET: SECRET };
  assert.equal((await call(env, "/auth/me", { headers: { authorization: "Bearer " + renderToken("dev1") } })).status, 200);
  assert.equal((await call(env, "/auth/me", { headers: { authorization: "Bearer " + renderToken("dev1").slice(0, -2) + "xx" } })).status, 401);
  assert.equal((await call(env, "/auth/me")).status, 401);
});

test("enroll issues a token Render would accept", async () => {
  const env = { APEX_TOKEN_SECRET: SECRET, APEX_ENROLLMENT_CODE: "davet" };
  assert.equal((await call(env, "/auth/enroll", { method: "POST", body: JSON.stringify({ inviteCode: "yanlis" }) })).status, 403);
  const r = await call(env, "/auth/enroll", { method: "POST", body: JSON.stringify({ inviteCode: "davet", deviceName: "Tel" }) });
  assert.equal(r.status, 201);
  const { token } = await r.json(); const [, p, s] = token.split(".");
  assert.equal(createHmac("sha256", SECRET).update(p).digest("base64url"), s);
});

test("chat falls back to the next provider and keeps the reply shape", async () => {
  const env = { APEX_TOKEN_SECRET: SECRET, OPENAI_API_KEY: "o", OPENROUTER_API_KEY: "r", GEMINI_API_KEY: "g", GROQ_API_KEY: "q" };
  const seen = [];
  globalThis.fetch = async (url, init) => { seen.push(JSON.parse(init.body).model); return String(url).includes("api.openai.com")
    ? new Response("quota", { status: 429 })
    : new Response(JSON.stringify({ model: "muse", choices: [{ message: { content: "Merhaba!" } }] }), { status: 200 }); };
  try {
    const r = await call(env, "/chat", { method: "POST", headers: { authorization: "Bearer " + renderToken("d") },
      body: JSON.stringify({ messages: [{ role: "user", content: "selam" }] }) });
    const j = await r.json();
    assert.equal(r.status, 200); assert.equal(j.reply, "Merhaba!"); assert.equal(j.provider, "muse_ember"); assert.equal(j.fallbackUsed, true);
    assert.deepEqual(seen, ["gpt-4.1-mini", "meta/muse-ember-1.1:free"], "only the owner's five models; Gemini/Groq are gone");
  } finally { globalThis.fetch = realFetch; }
});

test("the model list has only the owner's five models (2026-12-20)", async () => {
  const env = { APEX_TOKEN_SECRET: SECRET, OPENAI_API_KEY: "o", OPENROUTER_API_KEY: "r", KIMI_API_KEY: "k", EVREN_API_KEY: "e", GEMINI_API_KEY: "g" };
  const list = await (await call(env, "/providers", { headers: { authorization: "Bearer " + renderToken("d") } })).json();
  assert.deepEqual(list.map(p => p.provider), ["openai", "deepseek_v41", "muse_ember", "kimi", "amazon_ergo"]);
  assert.ok(list.every(p => p.configured));
});

test("routes that need Render answer fallback_unavailable", async () => {
  const r = await call({ APEX_TOKEN_SECRET: SECRET }, "/tasks", { method: "POST", headers: { authorization: "Bearer " + renderToken("d") } });
  assert.equal(r.status, 503); assert.equal((await r.json()).code, "fallback_unavailable");
});

test("styled TTS uses the owner's clone with the style settings", async () => {
  const env = { APEX_TOKEN_SECRET: SECRET, ELEVENLABS_API_KEY: "e" };
  let sent;
  globalThis.fetch = async (url, init) => {
    if (String(url).endsWith("/voices")) return new Response(JSON.stringify({ voices: [{ voice_id: "lib", category: "premade" }, { voice_id: "own", category: "cloned" }] }));
    sent = { url: String(url), body: JSON.parse(init.body) };
    return new Response(new Uint8Array([1, 2, 3]));
  };
  try {
    const r = await call(env, "/voice/tts", { method: "POST", headers: { authorization: "Bearer " + renderToken("d") },
      body: JSON.stringify({ text: "Merhaba", voiceStyle: "kiper" }) });
    assert.equal(r.status, 200); assert.equal(r.headers.get("x-apex-voice"), "style:kiper");
    assert.match(sent.url, /text-to-speech\/own/); assert.equal(sent.body.voice_settings.similarity_boost, 1.0);
  } finally { globalThis.fetch = realFetch; }
  assert.equal(poemBreaks("a\nb\n\nc"), 'a <break time="0.8s" /> b <break time="1.6s" /> c');
});

test("sealed keys from seal.sh open in the Worker", async () => {
  const dir = mkdtempSync(join(tmpdir(), "yedek-"));
  const { publicKey, privateKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
  writeFileSync(join(dir, "pub.pem"), publicKey.export({ type: "spki", format: "pem" }));
  const sealed = execFileSync("bash", [join(here, "seal.sh"), join(dir, "pub.pem")],
    { env: { ...process.env, KIMI_API_KEY: "kimi-key", ELEVENLABS_API_KEY: "el-key" } }).toString().trim();
  const env = { SEALED: sealed, SEALED_KEY: privateKey.export({ type: "pkcs8", format: "pem" }), APEX_TOKEN_SECRET: SECRET };
  const j = await (await call(env, "/health")).json();
  assert.deepEqual(j.providers, ["kimi"]); assert.equal(j.tokensAccepted, true);
});

test("Sesimle çevir goes to APEX Klon with the yedek key, style kept", async () => {
  const env = { APEX_TOKEN_SECRET: SECRET, KLON_YEDEK_KEY: "ky" };
  const h = { authorization: "Bearer " + renderToken("dev1") };
  assert.equal((await call({ APEX_TOKEN_SECRET: SECRET }, "/voice/cover", { method: "POST", headers: h, body: new Uint8Array(5000) })).status, 503);
  const seen = {};
  globalThis.fetch = async (u, init = {}) => {
    u = String(u);
    if (u.includes("/cover/start")) { seen.url = u; seen.auth = init.headers.authorization; seen.len = init.body.byteLength; return Response.json({ id: "fc-X1" }); }
    if (u.includes("/cover/result")) return new Response("ID3", { headers: { "content-type": "audio/mpeg", "x-apex-style": "kiper", "x-apex-style-auto": "1" } });
    throw new Error("unexpected " + u);
  };
  try {
    const s = await call(env, "/voice/cover?style=fikret", { method: "POST", headers: h, body: new Uint8Array(5000) });
    assert.equal(s.status, 202); assert.equal((await s.json()).id, "fc-X1");
    assert.match(seen.url, /\/cover\/start\?style=fikret$/); assert.equal(seen.auth, "Bearer ky"); assert.equal(seen.len, 5000);
    await call(env, "/voice/cover?style=x", { method: "POST", headers: h, body: new Uint8Array(5000) });
    assert.match(seen.url, /style=auto$/);
    assert.equal((await call(env, "/voice/cover", { method: "POST", headers: h, body: new Uint8Array(10) })).status, 400);
    const r = await call(env, "/voice/cover/fc-X1", { headers: h });
    assert.equal(r.status, 200); assert.equal(r.headers.get("x-apex-style"), "kiper"); assert.equal(await r.text(), "ID3");
    assert.equal((await call(env, "/voice/cover/kotu", { headers: h })).status, 404);
  } finally { globalThis.fetch = realFetch; }
});

test("poems/parse splits TXT and DOCX; PDF is left to Render", async () => {
  const env = { APEX_TOKEN_SECRET: SECRET };
  const h = { authorization: "Bearer " + renderToken("dev1") };
  const txt = "# Aşk\n\nSEVDA\n\nbir dize\niki dize\n\n— Ahmet\n\n***\n\nGECE\n\nüç dize\ndört dize\n";
  const r = await call(env, "/poems/parse", { method: "POST", headers: { ...h, "content-type": "text/plain", "x-apex-name": "kitap.txt" }, body: txt });
  assert.equal(r.status, 200);
  const { poems } = await r.json();
  assert.equal(poems.length, 2); assert.equal(poems[0].title, "SEVDA"); assert.equal(poems[0].poet, "Ahmet"); assert.equal(poems[0].category, "Aşk");
  const dir = mkdtempSync(join(tmpdir(), "docx-"));
  writeFileSync(join(dir, "document.xml"), "<w:document><w:body><w:p><w:r><w:t>BAŞLIK</w:t></w:r></w:p><w:p/><w:p><w:r><w:t>ilk dize</w:t></w:r></w:p><w:p><w:r><w:t>ikinci dize</w:t></w:r></w:p></w:body></w:document>");
  execFileSync("python3", ["-c", `import zipfile;z=zipfile.ZipFile('${dir}/a.docx','w',zipfile.ZIP_DEFLATED);z.write('${dir}/document.xml','word/document.xml');z.close()`]);
  const docx = (await import("node:fs")).readFileSync(join(dir, "a.docx"));
  const d = await call(env, "/poems/parse", { method: "POST", headers: { ...h, "x-apex-name": "a.docx" }, body: docx });
  assert.equal(d.status, 200);
  const dp = (await d.json()).poems;
  assert.equal(dp[0].title, "BAŞLIK"); assert.match(dp[0].text, /ikinci dize/);
  assert.equal((await call(env, "/poems/parse", { method: "POST", headers: { ...h, "x-apex-name": "a.pdf" }, body: "x" })).status, 503);
});

test("poem reading uses his own voice; a cover job can be cancelled", async () => {
  const env = { APEX_TOKEN_SECRET: SECRET, KLON_YEDEK_KEY: "ky" };
  const h = { authorization: "Bearer " + renderToken("dev1") };
  const seen = {};
  globalThis.fetch = async (u, init = {}) => {
    u = String(u);
    if (u.endsWith("/speak")) { seen.speak = JSON.parse(init.body); seen.auth = init.headers.authorization; return new Response("ID3own"); }
    if (u.includes("/cover/cancel")) { seen.cancel = u; return Response.json({ ok: true }); }
    throw new Error("unexpected " + u);
  };
  try {
    const r = await call(env, "/voice/read", { method: "POST", headers: h, body: JSON.stringify({ text: "bir\niki" }) });
    assert.equal(r.status, 200); assert.equal(r.headers.get("x-apex-voice"), "own"); assert.equal(seen.speak.style, "siir"); assert.equal(seen.auth, "Bearer ky");
    const c = await call(env, "/voice/cover/fc-X1/cancel", { method: "POST", headers: h });
    assert.equal((await c.json()).ok, true); assert.match(seen.cancel, /id=fc-X1$/);
  } finally { globalThis.fetch = realFetch; }
});
