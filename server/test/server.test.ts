// Run with: npm test  (sets NODE_ENV=test and an in-memory SQLite database)
import { test, before, after, beforeEach } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ADMIN_TOKEN = "test-admin";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
const PROVIDER_ENV = ["APEX_APPROVED_PAID_PROVIDERS", "APEX_EXECUTOR_ORDER", "OPENAI_API_KEY", "OPENAI_KEY", "ANTHROPIC_API_KEY", "CLAUDE_API_KEY", "GEMINI_API_KEY", "GOOGLE_API_KEY", "GOOGLE_GENERATIVE_AI_API_KEY", "OPENROUTER_API_KEY", "GROQ_API_KEY", "DEEPSEEK_API_KEY", "FREELLMAPI_API_KEY", "FREELLMAPI_BASE_URL", "FREELLMAPI_ENABLED", "OMNIROUTE_API_KEY", "OMNIROUTE_BASE_URL", "NINEROUTER_API_KEY", "NINEROUTER_BASE_URL", "AWS_BEARER_TOKEN_BEDROCK", "AWS_REGION", "AMAZON_ERGO_BASE_URL", "AMAZON_ERGO_MODEL", "KIMI_API_KEY", "MOONSHOT_API_KEY", "KIMI_BASE_URL", "KIMI_MODEL", "APEX_REVOKED_PAID_PROVIDERS", "APEX_PROVIDER_ORDER", "EVREN_API_KEY", "FK_EVREN_API_KEY", "EVREN_BASE_URL", "EVREN_FREE_UNTIL", "DEEPSEEK_V41_MODEL", "MUSE_EMBER_MODEL", "APEX_VOICE_PROVIDER_ORDER", "GITHUB_TOKEN", "GITHUB_OAUTH_CLIENT_ID", "GITHUB_OAUTH_CLIENT_SECRET", "GOOGLE_OAUTH_CLIENT_ID", "GOOGLE_OAUTH_CLIENT_SECRET", "SLACK_CLIENT_ID", "SLACK_CLIENT_SECRET", "TAVILY_API_KEY"];
for (const k of PROVIDER_ENV) delete process.env[k];

const llm = await import("../src/llm.js");
const { createApp } = await import("../src/app.js");
const auth = await import("../src/auth.js");

const realCall = llm.transport.call;
let server: Server;
let base = "";

before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
});
after(() => { server.close(); });
beforeEach(() => {
  for (const k of PROVIDER_ENV) delete process.env[k];
  llm.resetProviderHealth();
  llm.resetResolvedModels();
  llm.transport.call = realCall;
});

async function enroll(): Promise<string> {
  const r = await fetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "test" }) });
  assert.equal(r.status, 201);
  return (await r.json()).token;
}
const post = (path: string, token: string, body: unknown) =>
  fetch(`${base}${path}`, { method: "POST", headers: { "content-type": "application/json", authorization: `Bearer ${token}` }, body: JSON.stringify(body) });

// ---- router ----------------------------------------------------------------

test("provider config never reports configured without a key", () => {
  process.env.FREELLMAPI_API_KEY = "x"; process.env.FREELLMAPI_ENABLED = "true"; // base URL missing
  const free = llm.providerConfigs().find(c => c.id === "freellmapi")!;
  assert.equal(free.configured, false);
  assert.deepEqual(free.missing, ["FREELLMAPI_BASE_URL"]);
  assert.equal(llm.providerConfigs().find(c => c.id === "openai")!.configured, false);
});

test("Amazon Ergo uses Bedrock when its key is set; approved, it is a late paid fallback", () => {
  process.env.AWS_BEARER_TOKEN_BEDROCK = "bedrock-test-key";
  const ergo = llm.providerConfigs().find(c => c.id === "amazon_ergo")!;
  assert.equal(ergo.configured, true);
  assert.equal(ergo.label, "Amazon Ergo 1.0");
  assert.equal(ergo.model, "global.amazon.ergo-1.0");
  assert.equal(ergo.baseUrl, "https://bedrock-runtime.us-west-2.amazonaws.com/openai/v1");
  const order = llm.providerOrder();
  assert.ok(order.indexOf("amazon_ergo") > order.indexOf("groq"), "paid Ergo comes after the free lanes");
  process.env.APEX_REVOKED_PAID_PROVIDERS = "amazon_ergo";
  assert.ok(!llm.providerOrder().includes("amazon_ergo"), "a revoked paid provider leaves automatic fallback");
  delete process.env.APEX_REVOKED_PAID_PROVIDERS;
});

test("Amazon Ergo falls back to OpenRouter's amazon/ergo-1.0 with the OpenRouter key", () => {
  process.env.OPENROUTER_API_KEY = "or-key";
  const ergo = llm.providerConfigs().find(c => c.id === "amazon_ergo")!;
  assert.equal(ergo.configured, true);
  assert.equal(ergo.baseUrl, "https://openrouter.ai/api/v1");
  assert.equal(ergo.model, "amazon/ergo-1.0");
  assert.equal(ergo.key, "or-key");
});

test("DeepSeek V4.1: free EVREN route first; paid OpenRouter/DeepSeek routes only once approved", () => {
  process.env.EVREN_API_KEY = "evren_llm_x"; process.env.OPENROUTER_API_KEY = "or-key"; process.env.DEEPSEEK_API_KEY = "ds-key";
  let ds = llm.providerConfigs().find(c => c.id === "deepseek_v41")!;
  assert.equal(ds.configured, true);
  assert.equal(ds.label, "DeepSeek V4.1");
  assert.equal(ds.baseUrl, "https://evren-llmapi.ssyz.org.tr/v1");
  assert.equal(ds.model, "deepseek-v4.1-flash");
  assert.deepEqual(ds.alternates, [], "paid routes stay off without approval");
  assert.ok(llm.providerOrder().includes("deepseek_v41"), "one of the five remaining models, so part of auto fallback");
  process.env.APEX_APPROVED_PAID_PROVIDERS = "deepseek_v41";
  ds = llm.providerConfigs().find(c => c.id === "deepseek_v41")!;
  assert.deepEqual(ds.alternates!.map(a => [a.baseUrl, a.model]), [
    ["https://openrouter.ai/api/v1", "deepseek/deepseek-v4.1-flash"], ["https://api.deepseek.com/v1", "deepseek-flash"]]);
  delete process.env.EVREN_API_KEY;
  ds = llm.providerConfigs().find(c => c.id === "deepseek_v41")!;
  assert.equal(ds.baseUrl, "https://openrouter.ai/api/v1");
  delete process.env.APEX_APPROVED_PAID_PROVIDERS;
  assert.equal(llm.providerConfigs().find(c => c.id === "deepseek_v41")!.configured, false);
});

test("Muse Ember 1.1: OpenRouter free variant with the OpenRouter key; paid variant only once approved", () => {
  assert.equal(llm.providerConfigs().find(c => c.id === "muse_ember")!.configured, false);
  process.env.OPENROUTER_API_KEY = "or-key";
  let me = llm.providerConfigs().find(c => c.id === "muse_ember")!;
  assert.equal(me.configured, true);
  assert.equal(me.label, "Muse Ember 1.1");
  assert.equal(me.baseUrl, "https://openrouter.ai/api/v1");
  assert.equal(me.model, "meta/muse-ember-1.1:free");
  assert.deepEqual(me.alternates, []);
  assert.ok(llm.providerOrder().includes("muse_ember"));
  process.env.APEX_APPROVED_PAID_PROVIDERS = "muse_ember";
  me = llm.providerConfigs().find(c => c.id === "muse_ember")!;
  assert.deepEqual(me.alternates!.map(a => a.model), ["meta/muse-ember-1.1"]);
});

test("a routed model tries its next route when the first one has no credit", async () => {
  process.env.OPENROUTER_API_KEY = "or-key"; process.env.APEX_APPROVED_PAID_PROVIDERS = "muse_ember";
  const realFetch = globalThis.fetch;
  const seen: string[] = [];
  globalThis.fetch = (async (_url: any, init: any) => {
    const model = JSON.parse(init.body).model; seen.push(model);
    if (model.endsWith(":free")) return new Response(JSON.stringify({ error: { message: "Rate limit exceeded: free-models-per-day" } }), { status: 429 });
    return new Response(JSON.stringify({ model, choices: [{ message: { content: "tamam" } }] }), { status: 200 });
  }) as any;
  try {
    const r = await llm.chat({ messages: [{ role: "user", content: "selam" }], provider: "muse_ember", strict: true });
    assert.equal(r.provider, "muse_ember");
    assert.equal(r.reply, "tamam");
    assert.deepEqual(seen, ["meta/muse-ember-1.1:free", "meta/muse-ember-1.1"]);
  } finally { globalThis.fetch = realFetch; }
});

test("picking DeepSeek V4.1 in the app reaches the model", async () => {
  process.env.EVREN_API_KEY = "evren_llm_x";
  llm.transport.call = async (cfg) => ({ text: `${cfg.id}:${cfg.model}`, model: cfg.model });
  const r = await llm.chat({ messages: [{ role: "user", content: "selam" }], provider: "deepseek_v41" });
  assert.equal(r.reply, "deepseek_v41:deepseek-v4.1-flash");
  assert.equal(r.providerLabel, "DeepSeek V4.1");
});

test("owner 2026-12-20: only Muse, DeepSeek, Kimi, OpenAI and Ergo remain; every other model is gone from the list", () => {
  const saved = process.env.APEX_ACTIVE_MODELS; delete process.env.APEX_ACTIVE_MODELS;
  try {
    for (const k of ["OPENAI_API_KEY", "ANTHROPIC_API_KEY", "GEMINI_API_KEY", "OPENROUTER_API_KEY", "GROQ_API_KEY", "DEEPSEEK_API_KEY", "KIMI_API_KEY", "EVREN_API_KEY"]) process.env[k] = "k";
    const on = llm.providerConfigs().filter(c => c.configured).map(c => c.id).sort();
    assert.deepEqual(on, ["amazon_ergo", "deepseek_v41", "kimi", "muse_ember", "openai"]);
    const groq = llm.providerConfigs().find(c => c.id === "groq")!;
    assert.equal(groq.key, "k", "Groq's key still serves Whisper speech-to-text");
    assert.match(groq.missing.join(" "), /kaldırıldı/);
    const configured = llm.providerConfigs().filter(c => c.configured).map(c => c.id);
    assert.deepEqual(llm.providerOrder().filter(p => configured.includes(p)), ["openai", "deepseek_v41", "muse_ember", "kimi", "amazon_ergo"]);
    assert.equal(hierarchy.candidatesFor(hierarchy.CEO, configured)[0], "kimi", "Kimi is the boss");
    assert.equal(hierarchy.executorCandidates(configured)[0], "amazon_ergo");
    for (const a of hierarchy.ALL_AGENTS) for (const p of hierarchy.candidatesFor(a, configured))
      assert.ok(["kimi", "openai", "amazon_ergo", "deepseek_v41", "muse_ember"].includes(p), `${a.id} uses ${p}`);
    process.env.LEBREL_API_KEY = "l";
    const lebrel = llm.providerConfigs().find(c => c.id === "lebrel")!;
    assert.equal(lebrel.configured, true, "owner: 'Deepseek sansürsüz modelini de koy'");
    assert.equal(lebrel.label, "DeepSeek V4.1 Sansürsüz");
    assert.ok(!llm.providerOrder().includes("lebrel"), "uncensored model only when picked");
    delete process.env.LEBREL_API_KEY;
    process.env.APEX_ACTIVE_MODELS = "openai,groq";
    assert.deepEqual(llm.providerConfigs().filter(c => c.configured).map(c => c.id).sort(), ["groq", "openai"]);
  } finally { if (saved === undefined) delete process.env.APEX_ACTIVE_MODELS; else process.env.APEX_ACTIVE_MODELS = saved; }
});

test("Kimi K3.1 Pro: Moonshot endpoint, approved paid lane for CEO/Kalite/Güvenlik and executor", () => {
  process.env.KIMI_API_KEY = "sk-kimi";
  const kimi = llm.providerConfigs().find(c => c.id === "kimi")!;
  assert.equal(kimi.configured, true);
  assert.equal(kimi.baseUrl, "https://api.moonshot.ai/v1");
  assert.equal(kimi.model, "kimi-k3.1-pro");
  assert.equal(llm.pickModel("kimi", ["kimi-k2-turbo", "kimi-k3.1-pro", "kimi-k3"]), "kimi-k3.1-pro");
  const configured = ["deepseek_v41", "kimi", "amazon_ergo"] as const;
  // Free lanes first in the managers; Kimi/Ergo after them or when the order names them.
  assert.equal(hierarchy.candidatesFor(hierarchy.MANAGERS.find(m => m.id === "kalite")!, [...configured])[0], "deepseek_v41");
  assert.equal(hierarchy.candidatesFor(hierarchy.CEO, [...configured])[0], "kimi");
  assert.deepEqual(hierarchy.executorCandidates([...configured]), ["amazon_ergo", "deepseek_v41", "kimi"]);
  process.env.APEX_REVOKED_PAID_PROVIDERS = "kimi,amazon_ergo";
  assert.deepEqual(hierarchy.executorCandidates([...configured]), ["deepseek_v41"]);
  assert.ok(!hierarchy.candidatesFor(hierarchy.MANAGERS.find(m => m.id === "kalite")!, [...configured]).includes("kimi"));
  delete process.env.APEX_REVOKED_PAID_PROVIDERS;
});

test("the owner names the lanes: Kimi leads, Ergo writes the code", () => {
  assert.deepEqual(hierarchy.parseLaneOrder("Görevi Kimi yönetsin. Ergoya yazdırsın kodu"), { ceo: "kimi", exec: "amazon_ergo" });
  assert.deepEqual(hierarchy.parseLaneOrder("Kodu Ergo yazsın, Kimi denetlesin"), { exec: "amazon_ergo", ceo: "kimi" });
  assert.deepEqual(hierarchy.parseLaneOrder("Kimi zaman kod yazmak zor"), {});
  assert.deepEqual(hierarchy.parseLaneOrder("Reset Night'a menü ekle"), {});
});

test("Kimi only accepts temperature 1", () => {
  assert.equal(llm.openAIBody("kimi", "kimi-k3.1-pro", [], 16).temperature, 1);
  assert.equal(llm.openAIBody("kimi", "kimi-k3.1-pro", [], 16).reasoning_effort, undefined, "Kimi keeps its max default");
  assert.ok((llm.openAIBody("kimi", "kimi-k3.1-pro", [], 4096).max_tokens as number) >= 16384, "room for Kimi's thinking");
  assert.equal(llm.openAIBody("groq", "x", [], 16).temperature, 0.3);
});

test("Amazon Ergo uses required reasoning and output-token floor", () => {
  const body = llm.openAIBody("amazon_ergo", "global.amazon.ergo-1.0", [{ role: "user", content: "test" }], 16);
  assert.equal(body.reasoning_effort, "medium");
  assert.equal(body.max_tokens, 8192);
});

test("chat falls back to the next provider when the first fails", async () => {
  process.env.OPENAI_API_KEY = "k1"; process.env.GEMINI_API_KEY = "k2";
  const calls: string[] = [];
  llm.transport.call = async (cfg) => {
    calls.push(cfg.id);
    if (cfg.id === "openai") throw new llm.ProviderError("openai", "rate_limit", "quota", 429);
    return { text: "merhaba", model: cfg.model };
  };
  const r = await llm.chat({ messages: [{ role: "user", content: "selam" }] });
  assert.equal(r.reply, "merhaba");
  assert.equal(r.provider, "gemini");
  assert.equal(r.fallbackUsed, true);
  assert.deepEqual(calls, ["openai", "gemini"]);
  assert.equal(r.attempts[0].errorKind, "rate_limit");
  // openai is now cooling down, so the next auto request starts with gemini.
  calls.length = 0;
  await llm.chat({ messages: [{ role: "user", content: "tekrar" }] });
  assert.deepEqual(calls, ["gemini"]);
});

test("a hanging provider is aborted by the per-attempt timeout", async () => {
  process.env.OPENAI_API_KEY = "k1"; process.env.GROQ_API_KEY = "k3";
  llm.transport.call = (cfg, input) => cfg.id === "openai"
    ? new Promise((_res, rej) => input.signal.addEventListener("abort", () => rej(new Error("aborted"))))
    : Promise.resolve({ text: "hızlı yanıt", model: "m" });
  const t0 = Date.now();
  const r = await llm.chat({ messages: [{ role: "user", content: "x" }], timeoutMs: 150, budgetMs: 10_000 });
  assert.ok(Date.now() - t0 < 2_000);
  assert.equal(r.provider, "groq");
  assert.equal(r.attempts[0].errorKind, "timeout");
});

test("all providers failing raises AllProvidersFailedError with attempts", async () => {
  process.env.OPENAI_API_KEY = "k1"; process.env.ANTHROPIC_API_KEY = "k2";
  llm.transport.call = async (cfg) => { throw new llm.ProviderError(cfg.id, "auth", "Incorrect API key sk-abcdefghijklmnopqrstuvwxyz", 401); };
  await assert.rejects(llm.chat({ messages: [{ role: "user", content: "x" }] }), (e: any) => {
    assert.ok(e instanceof llm.AllProvidersFailedError);
    assert.equal(e.attempts.length, 2);
    assert.ok(!JSON.stringify(e.attempts).includes("sk-abcdefghijklmnop"), "keys must be redacted");
    return true;
  });
});

test("strict provider selection does not fall back", async () => {
  process.env.OPENAI_API_KEY = "k1"; process.env.GEMINI_API_KEY = "k2";
  llm.transport.call = async (cfg) => { if (cfg.id === "gemini") throw new llm.ProviderError("gemini", "upstream", "down", 503); return { text: "ok", model: "m" }; };
  await assert.rejects(llm.chat({ messages: [{ role: "user", content: "x" }], provider: "gemini", strict: true }));
  const r = await llm.chat({ messages: [{ role: "user", content: "x" }], provider: "gemini" });
  assert.equal(r.provider, "openai");
});

test("requested provider is tried first", async () => {
  process.env.OPENAI_API_KEY = "k1"; process.env.DEEPSEEK_API_KEY = "k2";
  llm.transport.call = async (cfg) => ({ text: cfg.id, model: "m" });
  const r = await llm.chat({ messages: [{ role: "user", content: "x" }], provider: "deepseek" });
  assert.equal(r.provider, "deepseek");
});

test("OpenAI-compatible adapter parses replies and maps HTTP errors", async () => {
  process.env.OPENROUTER_API_KEY = "k";
  const realFetch = globalThis.fetch;
  let sentBody: any;
  try {
    globalThis.fetch = (async (_url: any, init: any) => {
      sentBody = JSON.parse(init.body);
      return new Response(JSON.stringify({ model: "x/y", choices: [{ message: { content: "  cevap  " } }] }), { status: 200 });
    }) as any;
    const r = await llm.chat({ messages: [{ role: "assistant", content: "önce" }, { role: "user", content: "soru" }], attachments: [{ name: "a.png", mimeType: "image/png", data: "AAAA" }] });
    assert.equal(r.reply, "cevap");
    assert.equal(sentBody.messages[0].role, "system");
    assert.equal(sentBody.messages.length, 3);
    assert.equal(sentBody.messages[2].content[1].type, "image_url");

    llm.resetProviderHealth();
    globalThis.fetch = (async () => new Response("<html>bad gateway</html>", { status: 502 })) as any;
    await assert.rejects(llm.chat({ messages: [{ role: "user", content: "x" }] }), (e: any) => e.attempts[0].errorKind === "upstream");
  } finally { globalThis.fetch = realFetch; }
});

test("a retired model is replaced from the provider's /models list", async () => {
  process.env.GROQ_API_KEY = "k";
  const realFetch = globalThis.fetch;
  const usedModels: string[] = [];
  try {
    globalThis.fetch = (async (url: any, init: any) => {
      if (String(url).endsWith("/models")) return new Response(JSON.stringify({ data: [{ id: "whisper-large-v3" }, { id: "llama-3.1-8b-instant" }, { id: "openai/gpt-oss-120b" }] }), { status: 200 });
      const model = JSON.parse(init.body).model; usedModels.push(model);
      if (model === "llama-3.3-70b-versatile") return new Response(JSON.stringify({ error: { message: "The model `llama-3.3-70b-versatile` does not exist or you do not have access to it." } }), { status: 404 });
      return new Response(JSON.stringify({ model, choices: [{ message: { content: "selam" } }] }), { status: 200 });
    }) as any;
    const r = await llm.chat({ messages: [{ role: "user", content: "x" }] });
    assert.equal(r.reply, "selam");
    assert.equal(r.provider, "groq");
    assert.equal(r.model, "openai/gpt-oss-120b");
    // Remembered: the next call goes straight to the working model.
    await llm.chat({ messages: [{ role: "user", content: "y" }] });
    assert.deepEqual(usedModels, ["llama-3.3-70b-versatile", "openai/gpt-oss-120b", "openai/gpt-oss-120b"]);
    assert.equal(llm.providerConfigs().find(c => c.id === "groq")!.model, "openai/gpt-oss-120b");
  } finally { globalThis.fetch = realFetch; }
});

test("pickModel prefers the newest stable Gemini flash model", () => {
  assert.equal(llm.pickModel("gemini", ["models/gemini-2.5-flash", "models/gemini-3.0-flash", "models/gemini-3.5-flash-preview", "models/text-embedding-004"]), "gemini-3.0-flash");
  assert.equal(llm.pickModel("gemini", ["models/gemini-flash-latest", "models/gemini-3.0-flash"]), "gemini-3.0-flash");
  assert.equal(llm.pickModel("gemini", ["models/gemini-flash-latest", "models/gemini-2.0-pro"]), "gemini-flash-latest");
});

test("an empty balance is classed as quota and skipped for a long time", async () => {
  assert.equal(llm.kindFromStatus(402, "Insufficient Balance"), "quota");
  assert.equal(llm.kindFromStatus(429, "You have no credits remaining."), "quota");
  assert.equal(llm.kindFromStatus(400, "Your credit balance is too low"), "quota");
  assert.equal(llm.kindFromStatus(429, "Too many requests"), "rate_limit");
  process.env.OPENAI_API_KEY = "k"; process.env.OPENROUTER_API_KEY = "k";
  llm.transport.call = async (cfg) => {
    if (cfg.id === "openai") throw new llm.ProviderError("openai", "quota", "no credits", 429);
    return { text: "ok", model: "m" };
  };
  await llm.chat({ messages: [{ role: "user", content: "x" }] });
  const cd = llm.providerHealth("openai").cooldownUntil!;
  assert.ok(Date.parse(cd) - Date.now() > 25 * 60_000);
});

test("openrouter's free router gets one more roll after an empty answer", async () => {
  process.env.OPENROUTER_API_KEY = "k";
  const realFetch = globalThis.fetch;
  let calls = 0;
  try {
    globalThis.fetch = (async () => {
      calls++;
      const content = calls === 1 ? "" : "dolu";
      return new Response(JSON.stringify({ model: "m", choices: [{ message: { content } }] }), { status: 200 });
    }) as any;
    const r = await llm.chat({ messages: [{ role: "user", content: "x" }] });
    assert.equal(r.reply, "dolu");
    assert.equal(calls, 2);
  } finally { globalThis.fetch = realFetch; }
});

test("a requested provider falls back to healthy providers before ones in cooldown", async () => {
  process.env.GROQ_API_KEY = "k"; process.env.OPENAI_API_KEY = "k"; process.env.OPENROUTER_API_KEY = "k";
  const order: string[] = [];
  llm.transport.call = async (cfg) => {
    order.push(cfg.id);
    if (cfg.id !== "openrouter") throw new llm.ProviderError(cfg.id, "quota", "no credits", 402);
    return { text: "ok", model: "m" };
  };
  await llm.chat({ messages: [{ role: "user", content: "a" }], provider: "openai" }); // openai now in cooldown
  order.length = 0;
  await llm.chat({ messages: [{ role: "user", content: "b" }], provider: "groq" });
  assert.deepEqual(order, ["groq", "openrouter"]);
});

test("reasoning models get room to answer and short thinking", () => {
  const b = llm.openAIBody("groq", "openai/gpt-oss-120b", [], 16);
  assert.equal(b.max_tokens, 1024);
  assert.equal(b.reasoning_effort, "low");
  assert.equal(llm.openAIBody("openai", "gpt-4.1-mini", [], 4096).max_tokens, 4096);
  assert.equal(llm.openAIBody("openai", "gpt-4.1-mini", [], 4096).reasoning_effort, undefined);
  assert.equal(llm.openAIBody("gemini", "gemini-3.7-flash", [], 400).reasoning_effort, "low");
});

test("Heretic (Modal) stays out of auto fallback and answers only when chosen", async () => {
  process.env.HERETIC_API_KEY = "hk_test"; process.env.HERETIC_BASE_URL = "https://x--apex-heretic-serve.modal.run/v1/";
  process.env.APEX_PROVIDER_ORDER = "heretic,groq";
  const realFetch = globalThis.fetch;
  const seen: { url: string; model: string; auth: string }[] = [];
  try {
    const cfg = llm.providerConfigs().find(c => c.id === "heretic")!;
    assert.equal(cfg.configured, true);
    assert.equal(cfg.baseUrl, "https://x--apex-heretic-serve.modal.run/v1");
    assert.equal(llm.providerOrder().includes("heretic"), false);
    assert.deepEqual(llm.EXPLICIT_ONLY_PROVIDERS, ["heretic", "lebrel"]);
    globalThis.fetch = (async (url: any, init: any) => {
      seen.push({ url: String(url), model: JSON.parse(init.body).model, auth: init.headers.authorization ?? init.headers.Authorization });
      return new Response(JSON.stringify({ choices: [{ message: { content: "cevap" } }] }), { status: 200 });
    }) as any;
    const r = await llm.chat({ messages: [{ role: "user", content: "selam" }], provider: "heretic", strict: true });
    assert.equal(r.provider, "heretic");
    assert.equal(seen.at(-1)!.url, "https://x--apex-heretic-serve.modal.run/v1/chat/completions");
    assert.equal(seen.at(-1)!.model, "heretic");
    assert.equal(seen.at(-1)!.auth, "Bearer hk_test");
  } finally {
    globalThis.fetch = realFetch;
    delete process.env.HERETIC_API_KEY; delete process.env.HERETIC_BASE_URL; delete process.env.APEX_PROVIDER_ORDER;
  }
});

test("Lebrel is explicit-only and sends its uncensored model", async () => {
  process.env.LEBREL_API_KEY = "leb_test";
  const realFetch = globalThis.fetch;
  const seen: { url: string; model: string }[] = [];
  try {
    const cfg = llm.providerConfigs().find(c => c.id === "lebrel")!;
    assert.equal(cfg.configured, true);
    assert.equal(llm.providerOrder().includes("lebrel"), false);
    globalThis.fetch = (async (url: any, init: any) => {
      seen.push({ url: String(url), model: JSON.parse(init.body).model });
      return new Response(JSON.stringify({ choices: [{ message: { content: "selam" } }] }), { status: 200 });
    }) as any;
    const r = await llm.chat({ messages: [{ role: "user", content: "selam" }], provider: "lebrel", strict: true });
    assert.equal(r.provider, "lebrel");
    assert.equal(seen.at(-1)!.url, "https://attested.lebrel.ai/v1/chat/completions");
    assert.equal(seen.at(-1)!.model, "lebrel/deepseek-v4.1-flash-uncensored");
  } finally { globalThis.fetch = realFetch; delete process.env.LEBREL_API_KEY; }
});

test("NVIDIA NIM is wired from NVIDIA_API_KEY and joins auto fallback", () => {
  process.env.NVIDIA_API_KEY = "nvapi-test";
  try {
    const cfg = llm.providerConfigs().find(c => c.id === "nvidia")!;
    assert.equal(cfg.configured, true);
    assert.equal(cfg.baseUrl, "https://integrate.api.nvidia.com/v1");
    assert.equal(llm.providerOrder().includes("nvidia"), true);
    assert.equal(llm.pickModel("nvidia", ["nvidia/nv-embed-v1", "meta/llama-3.3-70b-instruct", "deepseek-ai/deepseek-v3.1"]), "deepseek-ai/deepseek-v3.1");
    assert.equal(llm.pickModel("nvidia", ["bigcode/starcoder2-15b", "fastino/gliner2-pii", "openai/gpt-oss-120b"]), "openai/gpt-oss-120b");
    assert.equal(llm.pickModel("nvidia", ["bigcode/starcoder2-15b", "fastino/gliner2-pii", "abc/some-model-chat"]), "abc/some-model-chat");
    assert.equal(llm.pickModel("nvidia", ["bigcode/starcoder2-15b", "fastino/gliner2-pii"]), undefined);
  } finally { delete process.env.NVIDIA_API_KEY; }
});

test("a retired NVIDIA model (HTTP 410) is swapped for one from /models", async () => {
  process.env.NVIDIA_API_KEY = "nvapi-test";
  llm.resetResolvedModels();
  const realFetch = globalThis.fetch;
  const models: string[] = [];
  try {
    globalThis.fetch = (async (url: any, init: any) => {
      if (String(url).endsWith("/models")) return new Response(JSON.stringify({ data: [{ id: "meta/llama-3.3-70b-instruct" }, { id: "deepseek-ai/deepseek-v3.2" }] }), { status: 200 });
      const model = JSON.parse(init.body).model; models.push(model);
      if (model === "meta/llama-3.3-70b-instruct") return new Response(JSON.stringify({ title: "Gone", status: 410, detail: "The model 'meta/llama-3.3-70b-instruct' has reached its end of life" }), { status: 410 });
      return new Response(JSON.stringify({ choices: [{ message: { content: "tamam" } }] }), { status: 200 });
    }) as any;
    const r = await llm.chat({ messages: [{ role: "user", content: "selam" }], provider: "nvidia", strict: true });
    assert.equal(r.model, "deepseek-ai/deepseek-v3.2");
    assert.deepEqual(models, ["meta/llama-3.3-70b-instruct", "deepseek-ai/deepseek-v3.2"]);
  } finally { globalThis.fetch = realFetch; delete process.env.NVIDIA_API_KEY; llm.resetResolvedModels(); }
});

test("EVREN is wired from FK_EVREN_API_KEY, free with no end date unless EVREN_FREE_UNTIL is set", () => {
  process.env.FK_EVREN_API_KEY = "evren_llm_test";
  const cfg = () => llm.providerConfigs().find(c => c.id === "evren")!;
  process.env.EVREN_FREE_UNTIL = "2999-01-01T00:00:00Z"; // test tarihten bağımsız (ücretsiz dönem 1 Ara 2026'da bitti)
  assert.equal(cfg().configured, true);
  assert.equal(cfg().baseUrl, "https://evren-llmapi.ssyz.org.tr/v1");
  process.env.EVREN_FREE_UNTIL = "2020-01-01T00:00:00Z";
  assert.equal(cfg().configured, false);
  process.env.APEX_APPROVED_PAID_PROVIDERS = "evren";
  assert.equal(cfg().configured, true);
  delete process.env.APEX_APPROVED_PAID_PROVIDERS; delete process.env.EVREN_FREE_UNTIL;
  assert.equal(llm.evrenAllowed(Date.parse("2026-12-09T20:00:00Z")), true); // kredi esaslı, ücretsiz (2026-12-09)
});

test("an overloaded Gemini model (503) is swapped for another one", async () => {
  process.env.GEMINI_API_KEY = "k";
  const realFetch = globalThis.fetch;
  const used: string[] = [];
  try {
    globalThis.fetch = (async (url: any, init: any) => {
      if (String(url).endsWith("/models")) return new Response(JSON.stringify({ data: [{ id: "models/gemini-2.5-flash" }, { id: "models/gemini-3.0-flash" }] }), { status: 200 });
      const model = JSON.parse(init.body).model; used.push(model);
      if (model === "gemini-2.5-flash") return new Response(JSON.stringify({ error: { message: "The model is overloaded." } }), { status: 503 });
      return new Response(JSON.stringify({ model, choices: [{ message: { content: "merhaba" } }] }), { status: 200 });
    }) as any;
    const r = await llm.chat({ messages: [{ role: "user", content: "x" }], provider: "gemini", strict: true });
    assert.equal(r.reply, "merhaba");
    assert.deepEqual(used, ["gemini-2.5-flash", "gemini-3.0-flash"]);
  } finally { globalThis.fetch = realFetch; }
});

test("Gemini keeps swapping when the replacement model is overloaded too", async () => {
  process.env.GEMINI_API_KEY = "k";
  const realFetch = globalThis.fetch;
  const used: string[] = [];
  try {
    globalThis.fetch = (async (url: any, init: any) => {
      if (String(url).endsWith("/models")) return new Response(JSON.stringify({ data: [{ id: "models/gemini-3.8-flash" }, { id: "models/gemini-3.5-flash" }, { id: "models/gemini-3.5-flash-lite" }] }), { status: 200 });
      const model = JSON.parse(init.body).model; used.push(model);
      if (model === "gemini-2.5-flash") return new Response("", { status: 404 });
      if (model === "gemini-3.8-flash") return new Response("", { status: 503 });
      return new Response(JSON.stringify({ model, choices: [{ message: { content: "tamam" } }] }), { status: 200 });
    }) as any;
    const r = await llm.chat({ messages: [{ role: "user", content: "x" }], provider: "gemini", strict: true });
    assert.equal(r.reply, "tamam");
    assert.deepEqual(used, ["gemini-2.5-flash", "gemini-3.8-flash", "gemini-3.5-flash"]);
  } finally { globalThis.fetch = realFetch; }
});

test("a screen-sharing voice turn goes to a vision provider with the screen prompt", async () => {
  process.env.EVREN_API_KEY = "k"; process.env.OPENAI_API_KEY = "k"; process.env.APEX_VOICE_PROVIDER_ORDER = "deepseek_v41,openai";
  const token = await enroll();
  let seen: any; let used = "";
  llm.transport.call = async (cfg, input) => { used = cfg.id; seen = input; return { text: "Ekranda ayarlar açık.", model: "m" }; };
  const r = await post("/chat", token, { voice: true, screen: true, messages: [{ role: "user", content: "Ekranda ne var?" }], attachments: [{ name: "ekran.jpg", mimeType: "image/jpeg", data: "AAAA" }] });
  assert.equal(r.status, 200);
  assert.equal(used, "openai"); // DeepSeek is first for plain voice here, but cannot see images
  assert.match(seen.system, /ekranını seninle canlı paylaşıyor/);
  assert.equal(seen.attachments.length, 1);
  assert.equal(seen.maxTokens, 400);
  // Plain voice still prefers the fast lane.
  await post("/chat", token, { voice: true, messages: [{ role: "user", content: "Selam" }] });
  assert.equal(used, "deepseek_v41");
  delete process.env.APEX_VOICE_PROVIDER_ORDER;
});

test("ZIP, PDF and text attachments are read; secrets and binaries are not", async () => {
  const { zipSync, strToU8 } = await import("fflate");
  const { expandAttachments } = await import("../src/files.js");
  const zip = zipSync({
    "app/src/Main.kt": strToU8("fun main() { println(\"Merhaba APEX\") }"),
    "README.md": strToU8("# Demo uygulama"),
    ".env": strToU8("OPENAI_API_KEY=sk-gizli"),
    "logo.png": new Uint8Array([137, 80, 78, 71, 0, 0, 0]),
  });
  const pdf = minimalPdf("Fatura toplam 42 TL");
  const r = await expandAttachments([
    { name: "proje.zip", mimeType: "application/zip", data: Buffer.from(zip).toString("base64") },
    { name: "fatura.pdf", mimeType: "application/pdf", data: Buffer.from(pdf).toString("base64") },
    { name: "not.txt", mimeType: "text/plain", data: Buffer.from("alışveriş listesi").toString("base64") },
    { name: "foto.jpg", mimeType: "image/jpeg", data: "AAAA" },
  ]);
  assert.match(r.text, /Merhaba APEX/);
  assert.match(r.text, /# Demo uygulama/);
  assert.match(r.text, /\.env \(gizli bilgi olabilir, okunmadı\)/);
  assert.doesNotMatch(r.text, /sk-gizli/);
  assert.match(r.text, /logo\.png/); // listed, not dumped
  assert.match(r.text, /Fatura toplam 42 TL/);
  assert.match(r.text, /alışveriş listesi/);
  assert.equal(r.attachments.length, 1); // the image stays an image
  assert.ok(r.files.some(f => f.path === "app/src/Main.kt"));
  const { safePath } = await import("../src/files.js");
  assert.equal(safePath("../../etc/passwd"), null);
  assert.equal(safePath("/abs/x.txt"), null);
  assert.equal(safePath("C:\\win\\x.txt"), null);
  assert.equal(safePath("./app\\src//Main.kt"), "app/src/Main.kt");
});

test("files are limited to 50 MB in total and a project can come as several ZIP parts", async () => {
  const { LIMITS, expandAttachments } = await import("../src/files.js");
  const { zipSync, strToU8 } = await import("fflate");
  assert.ok(LIMITS.zipBytes >= 50_000_000 && LIMITS.zipBytes <= 53_000_000);
  const part = (n: number, files: Record<string, string>) => ({ name: `proje.part${n}.zip`, mimeType: "application/zip",
    data: Buffer.from(zipSync(Object.fromEntries(Object.entries(files).map(([k, v]) => [k, strToU8(v)])))).toString("base64") });
  const r = await expandAttachments([part(1, { "src/A.kt": "class A" }), part(2, { "src/B.kt": "class B" })]);
  assert.match(r.text, /class A/);
  assert.match(r.text, /class B/);
  const big = await expandAttachments([{ name: "dev.zip", mimeType: "application/zip", data: Buffer.alloc(53_000_000).toString("base64") }]);
  assert.match(big.text, /en fazla 50 MB/);
  // One 50 MB file as base64 fits in one request.
  const token = await enroll();
  process.env.OPENAI_API_KEY = "k";
  llm.transport.call = async () => ({ text: "ok", model: "m" });
  const fifty = "A".repeat(Math.ceil(50_000_000 / 3) * 4);
  const att = [{ name: "p1.bin", mimeType: "application/octet-stream", data: fifty }];
  const ok = await post("/chat", token, { messages: [{ role: "user", content: "parçalar" }], attachments: att });
  assert.equal(ok.status, 200);
});

test("POST /chat puts the ZIP contents into the user's message", async () => {
  const { zipSync, strToU8 } = await import("fflate");
  process.env.OPENAI_API_KEY = "k";
  const token = await enroll();
  let seen: any;
  llm.transport.call = async (cfg, input) => { seen = input; return { text: "İnceledim.", model: "m" }; };
  const zip = Buffer.from(zipSync({ "index.html": strToU8("<h1>Selam</h1>") })).toString("base64");
  const r = await post("/chat", token, { messages: [{ role: "user", content: "Bu projeyi incele" }], attachments: [{ name: "site.zip", mimeType: "application/zip", data: zip }] });
  assert.equal(r.status, 200);
  const last = seen.messages[seen.messages.length - 1].content;
  assert.match(last, /Bu projeyi incele/);
  assert.match(last, /<h1>Selam<\/h1>/);
  assert.equal(seen.attachments.length, 0);
});

/** A one-page PDF with a single line of text (enough for text extraction tests). */
function minimalPdf(text: string): Uint8Array {
  const stream = `BT /F1 12 Tf 20 100 Td (${text}) Tj ET`;
  const objs = [
    "<< /Type /Catalog /Pages 2 0 R >>",
    "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 144] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
    `<< /Length ${stream.length} >>\nstream\n${stream}\nendstream`,
    "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
  ];
  let out = "%PDF-1.4\n"; const offsets: number[] = [];
  objs.forEach((o, i) => { offsets.push(out.length); out += `${i + 1} 0 obj\n${o}\nendobj\n`; });
  const xref = out.length;
  out += `xref\n0 ${objs.length + 1}\n0000000000 65535 f \n` + offsets.map(o => `${String(o).padStart(10, "0")} 00000 n \n`).join("");
  out += `trailer\n<< /Size ${objs.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF`;
  return new TextEncoder().encode(out);
}

test("dosya blocks become downloadable files; ZIP entries are packed", async () => {
  const { extractFiles, cleanName } = await import("../src/outputs.js");
  const { unzipSync, strFromU8 } = await import("fflate");
  const reply = [
    "İşte dosyaların:",
    "```dosya:rapor.pdf", "Başlık\nŞirket raporu ğüşıöç", "```",
    "```dosya:liste.csv", "ad,yaş\nAli,30", "```",
    "```dosya:site.zip/index.html", "<h1>Selam</h1>", "```",
    "```dosya:site.zip/css/app.css", "h1{color:red}", "```",
    "```dosya:../../etc/passwd", "x", "```",
    "```kotlin", "fun main() {}", "```",
  ].join("\n");
  const r = extractFiles(reply);
  assert.deepEqual(r.files.map(f => f.name), ["rapor.pdf", "liste.csv", "site.zip"]);
  assert.equal(r.files[0].text, "Başlık\nŞirket raporu ğüşıöç\n");
  assert.equal(Buffer.from(r.files[1].data!, "base64").toString(), "ad,yaş\nAli,30\n");
  const zip = unzipSync(new Uint8Array(Buffer.from(r.files[2].data!, "base64")));
  assert.equal(strFromU8(zip["css/app.css"]), "h1{color:red}\n");
  assert.match(r.text, /📎 rapor\.pdf/);
  assert.equal((r.text.match(/📎 site\.zip/g) || []).length, 1);
  assert.match(r.text, /```kotlin/); // ordinary code blocks stay in the text
  assert.match(r.text, /etc\/passwd/); // unsafe name is left as plain text, never a file
  assert.equal(cleanName("a/../b"), null);
});

test("POST /chat returns files and tells the model how to write them", async () => {
  process.env.OPENAI_API_KEY = "k";
  const token = await enroll();
  let seen: any;
  llm.transport.call = async (cfg, input) => { seen = input; return { text: "Hazır.\n```dosya:not.txt\nmerhaba\n```", model: "m" }; };
  const r = await post("/chat", token, { messages: [{ role: "user", content: "Bana not.txt ver" }] });
  const body = await r.json();
  assert.equal(r.status, 200);
  assert.match(seen.system, /```dosya:ad\.uzantı/);
  assert.equal(body.files.length, 1);
  assert.equal(body.files[0].name, "not.txt");
  assert.match(body.reply, /📎 not\.txt/);
});

test("orders to build apps or update APEX become tasks; questions stay chat", async () => {
  const { isTaskOrder } = await import("../src/app.js");
  for (const t of ["Bana hava durumu uygulaması yap", "Bu ZIP'i GitHub'a yükle", "Kendini güncelle: sesli sohbete yeni buton ekle", "APEX'i geliştir", "Yeni bir repo oluştur ve web sitesi kur", "Apex ana sayfa, sağ üstteki V ile D nin yerini değiştir.", "Menüdeki Dublaj satırını kaldır", "F-SPEED'e yeni bir pist ekle", "Görevi Kimi yönetsin. Ergoya yazdırsın kodu"])
    assert.equal(isTaskOrder(t), true, t);
  for (const t of ["GitHub nedir?", "Uygulama yapmak zor mu?", "Merhaba", "Bana bir şiir yaz", "/görev bir şey", "Bu metni düzelt", "Cümleyi değiştir", "Ana sayfa nasıl değiştirilir?", "Ekran görüntüsünü açıkla", "APEX için bir şiir yaz"])
    assert.equal(isTaskOrder(t), false, t);
});

test("project improve orders and 'do it' follow-ups become tasks", async () => {
  const { isTaskOrder, followUpOrder } = await import("../src/app.js");
  assert.equal(isTaskOrder("Arena'daki tank oyununu daha gerçekçi yap, güzelleştir onu."), true);
  assert.equal(isTaskOrder("Oyunu güzelleştir"), true);
  const prev = "Arena'daki tank oyunu bana biraz basit geldi.";
  const msgs = [{ role: "user", content: prev }, { role: "assistant", content: "Şunları önerebilirim…" }, { role: "user", content: "Emrimi yerine getir. Geliştir tankı." }];
  assert.equal(followUpOrder(msgs), `${prev}\n\nEmrimi yerine getir. Geliştir tankı.`);
  assert.equal(followUpOrder([{ role: "user", content: "Merhaba" }, { role: "user", content: "Yap" }]), null);
  assert.equal(followUpOrder([{ role: "user", content: prev }, { role: "user", content: "Nasıl yaparsın?" }]), null);
  const { hasExecutionIntent } = await import("../src/worker.js");
  assert.equal(hasExecutionIntent("Arena'daki tank oyununu güzelleştir"), true);
  assert.equal(hasExecutionIntent("Merhaba, nasılsın"), false);
  const { blockedReason } = await import("../src/worker.js");
  assert.equal(blockedReason("Notlar…\nNEDEN: read_file ARENA için 404 verdi\nTASK_STATUS: BLOCKED"), "Görev durdu: read_file ARENA için 404 verdi");
  assert.match(blockedReason("TASK_STATUS: BLOCKED"), /Ayrıntı görev kaydında/);
});

test("POST /chat starts a task for an app order and keeps the uploaded ZIP", async () => {
  const { zipSync, strToU8 } = await import("fflate");
  const worker = await import("../src/worker.js");
  process.env.OPENAI_API_KEY = "k";
  const token = await enroll();
  const zip = Buffer.from(zipSync({ "proje/index.html": strToU8("<h1>x</h1>") })).toString("base64");
  const r = await post("/chat", token, { messages: [{ role: "user", content: "Bu projeyi GitHub'a yükle ve uygulama yap" }], attachments: [{ name: "proje.zip", mimeType: "application/zip", data: zip }] });
  const body = await r.json();
  assert.equal(r.status, 200);
  assert.ok(body.taskId);
  const task: any = worker.getTask(body.taskId);
  const stored = JSON.parse(task.instruction);
  assert.equal(stored.uploads.length, 1);
  assert.match(stored.instruction, /<h1>x<\/h1>/);
  worker.setTaskControl(body.taskId, "cancel");
});

test("GitHub tools: app repos are separate, APEX itself only changes on a task branch", async () => {
  const gh = await import("../src/github.js");
  assert.deepEqual(gh.resolveRepo("APEX"), { full: "FatihKoc81/APEX", self: true });
  assert.deepEqual(gh.resolveRepo("hava-app"), { full: "FatihKoc81/hava-app", self: false });
  assert.throws(() => gh.resolveRepo("baska/repo"));
  assert.throws(() => gh.checkPath("server/.env", false));
  assert.throws(() => gh.checkPath("../x", false));
  assert.equal(gh.checkPath("render.yaml", true), "render.yaml"); // owner decision: every APEX path is allowed
  assert.equal(gh.checkPath("app/src/Main.kt", false), "app/src/Main.kt");
  assert.equal(gh.targetBranch(true, { taskId: "abcdef123456" }), "apex/abcdef12");
  // Existing projects (VIDEO-OTOMASYON) get a branch + PR; only a repo created in this task gets main.
  assert.equal(gh.targetBranch(false, { taskId: "abcdef123456" }, "FatihKoc81/VIDEO-OTOMASYON"), "apex/abcdef12");
  assert.equal(gh.targetBranch(false, { createdRepos: new Set(["fatihkoc81/demo-app"]) }, "FatihKoc81/demo-app"), "main");

  // upload_files unpacks the ZIP (dropping its top folder) and commits to the app repo's main.
  const { zipSync, strToU8 } = await import("fflate");
  process.env.GITHUB_TOKEN = "t";
  const realFetch = globalThis.fetch;
  const calls: { method: string; url: string; body: any }[] = [];
  try {
    globalThis.fetch = (async (url: any, init: any = {}) => {
      const body = init.body ? JSON.parse(init.body) : null;
      calls.push({ method: init.method || "GET", url: String(url), body });
      const ok = (d: any) => new Response(JSON.stringify(d), { status: 200 });
      if (/git\/ref\/heads\/main$/.test(url)) return ok({ object: { sha: "c0" } });
      if (/git\/commits\/c0$/.test(url)) return ok({ tree: { sha: "t0" } });
      if (/git\/blobs$/.test(url)) return ok({ sha: "b" + calls.length });
      if (/git\/trees$/.test(url)) return ok({ sha: "t1" });
      if (/git\/commits$/.test(url)) return ok({ sha: "c1", html_url: "https://github.com/x/commit/c1" });
      if (/git\/refs\/heads\/main$/.test(url)) return ok({});
      return new Response(JSON.stringify({ message: "Not Found" }), { status: 404 });
    }) as any;
    const zip = Buffer.from(zipSync({ "proje/README.md": strToU8("# Demo"), "proje/app/Main.kt": strToU8("fun main(){}"), "proje/.env": strToU8("KEY=x") })).toString("base64");
    const out = JSON.parse(await gh.executeGithubTool("upload_files", { repo: "demo-app" }, { taskId: "t1", createdRepos: new Set(["fatihkoc81/demo-app"]), uploads: [{ name: "proje.zip", mimeType: "application/zip", data: zip }] }));
    assert.equal(out.success, true);
    assert.equal(out.branch, "main");
    assert.equal(out.files, 2);
    assert.ok(out.skipped.some((s: string) => s.startsWith(".env")));
    const tree = calls.find(c => /git\/trees$/.test(c.url))!.body.tree.map((t: any) => t.path).sort();
    assert.deepEqual(tree, ["README.md", "app/Main.kt"]);
    assert.ok(calls.every(c => c.url.includes("FatihKoc81/demo-app")));
  } finally { globalThis.fetch = realFetch; delete process.env.GITHUB_TOKEN; }
});

test("APEX merges its own PRs only when checks are green, and only on the owner's word", async () => {
  const gh = await import("../src/github.js");
  process.env.GITHUB_TOKEN = "t";
  const realFetch = globalThis.fetch;
  const merges: string[] = [];
  const prs: Record<number, any> = {
    1: { state: "open", merged: false, mergeable: true, head: { ref: "apex/abcdef12", sha: "s1" }, title: "ok" },
    2: { state: "open", merged: false, mergeable: true, head: { ref: "apex/abcdef12", sha: "s2" }, title: "red" },
    3: { state: "open", merged: false, mergeable: true, head: { ref: "feature/x", sha: "s3" }, title: "other" },
    4: { state: "open", merged: false, mergeable: true, head: { ref: "apex/abcdef12", sha: "s4" }, title: "running" },
  };
  const runs: Record<string, any[]> = {
    s1: [{ name: "build", status: "completed", conclusion: "success" }, { name: "ship", status: "completed", conclusion: "success" }],
    s2: [{ name: "build", status: "completed", conclusion: "failure" }],
    s4: [{ name: "build", status: "in_progress", conclusion: null }],
  };
  try {
    globalThis.fetch = (async (url: any, init: any = {}) => {
      const u = String(url); const ok = (d: any) => new Response(JSON.stringify(d), { status: 200 });
      let m = u.match(/pulls\/(\d+)\/merge$/); if (m && init.method === "PUT") { merges.push(m[1]); return ok({ merged: true }); }
      m = u.match(/pulls\/(\d+)$/); if (m) return ok(prs[Number(m[1])]);
      m = u.match(/commits\/(\w+)\/check-runs/); if (m) return ok({ check_runs: runs[m[1]] ?? [] });
      return new Response("{}", { status: 404 });
    }) as any;
    const list = [1, 2, 3, 4].map(n => ({ repo: "FatihKoc81/VIDEO-OTOMASYON", number: n, url: `u${n}`, branch: "apex/abcdef12" }));
    const r = await gh.mergeTaskPullRequests("abcdef123456", list);
    assert.deepEqual(r.map(x => x.merged), [true, false, false, false]);
    assert.match(r[1].reason!, /başarısız/);
    assert.match(r[2].reason!, /görevin dalı değil/);
    assert.match(r[3].reason!, /hâlâ çalışıyor/);
    assert.deepEqual(merges, ["1"]);
    // The owner's "yap" forces the merge despite red or running checks; a wrong branch still never merges.
    const forced = await gh.mergeTaskPullRequests("abcdef123456", list, true);
    assert.deepEqual(forced.map(x => x.merged), [true, true, false, true]);
  } finally { globalThis.fetch = realFetch; delete process.env.GITHUB_TOKEN; }

  // The endpoint needs an explicit confirmation and a task with PRs.
  const token = await enroll();
  const worker = await import("../src/worker.js");
  const id = worker.createTask("deneme");
  worker.setTaskControl(id, "cancel");
  assert.equal((await post(`/tasks/${id}/merge`, token, {})).status, 400);
  assert.equal((await post(`/tasks/${id}/merge`, token, { confirm: true })).status, 409);
});

test("a completed task merges its PRs itself only after green checks, the Ship label and Claude's ONAY", async () => {
  const worker = await import("../src/worker.js");
  const { db } = await import("../src/db.js");
  process.env.GITHUB_TOKEN = "t"; process.env.ANTHROPIC_API_KEY = "k"; process.env.KIMI_API_KEY = "k";
  const realFetch = globalThis.fetch;
  const merged: string[] = [];
  const reviewed: string[] = [];
  const id = worker.createTask("Apex ana sayfa, V ile D'nin yerini değiştir");
  worker.setTaskControl(id, "cancel");
  const branch = `apex/${id.slice(0, 8)}`;
  const ship = [{ name: worker.SHIP_LABEL }];
  const prs: Record<number, any> = {
    1: { state: "open", merged: false, mergeable: true, head: { ref: branch, sha: "g" }, title: "good", labels: ship },
    2: { state: "open", merged: false, mergeable: true, head: { ref: branch, sha: "r" }, title: "red", labels: ship },
    3: { state: "open", merged: false, mergeable: true, head: { ref: branch, sha: "g" }, title: "noship", labels: [] },
    4: { state: "open", merged: false, mergeable: true, head: { ref: branch, sha: "g" }, title: "bad", labels: ship },
    5: { state: "open", merged: false, mergeable: true, head: { ref: branch, sha: "w" }, title: "slow", labels: ship },
  };
  const runs: Record<string, any[]> = {
    g: [{ name: "build", status: "completed", conclusion: "success" }],
    r: [{ name: "build", status: "completed", conclusion: "failure" }],
    w: [{ name: "build", status: "in_progress", conclusion: null }],
  };
  const list = [1, 2, 3, 4, 5].map(n => ({ repo: "FatihKoc81/APEX", number: n, url: `u${n}`, branch }));
  db.prepare("UPDATE tasks SET result=? WHERE id=?").run(JSON.stringify({ notes: "", transcript: ["bitti"], prs: list }), id);
  llm.transport.call = async (cfg, input) => {
    assert.equal(cfg.id, "kimi", "Kimi reviews (owner 2026-12-12)");
    const n = /PR: FatihKoc81\/APEX #(\d+)/.exec(input.messages[0].content)![1];
    reviewed.push(n);
    assert.match(input.messages[0].content, /V ile D'nin yerini/);
    assert.match(input.messages[0].content, new RegExp(`diff-${n}`));
    return { text: n === "4" ? "Dosya yarım kalmış.\nKARAR: RET" : "Emir yerine getirilmiş.\nKARAR: ONAY", model: "claude" };
  };
  try {
    globalThis.fetch = (async (url: any, init: any = {}) => {
      const u = String(url); const ok = (d: any) => new Response(JSON.stringify(d), { status: 200 });
      let m = u.match(/pulls\/(\d+)\/merge$/); if (m && init.method === "PUT") { merged.push(m[1]); prs[Number(m[1])].merged = true; return ok({ merged: true }); }
      m = u.match(/pulls\/(\d+)$/);
      if (m && String(init.headers?.accept).includes("diff")) return new Response(`diff-${m[1]}`, { status: 200 });
      if (m) return ok(prs[Number(m[1])]);
      m = u.match(/commits\/(\w+)\/check-runs/); if (m) return ok({ check_runs: runs[m[1]] ?? [] });
      return new Response("{}", { status: 404 });
    }) as any;
    const r = await worker.autoMergeTask(id, { firstDelayMs: 0, waitMs: 30, pollMs: 10 });
    assert.deepEqual(r.map(x => x.merged), [true, false, false, false, false]);
    assert.match(r[1].reason!, /başarısız/);
    assert.match(r[2].reason!, /Ship onayı yok/);
    assert.match(r[3].reason!, /Kimi onaylamadı: Dosya yarım kalmış/);
    assert.match(r[4].reason!, /hâlâ çalışıyor/, "no forced merge after the wait any more");
    assert.deepEqual(merged, ["1"]);
    assert.deepEqual([...new Set(reviewed)].sort(), ["1", "4"], "Claude only sees PRs that passed checks and Ship");
    assert.deepEqual(worker.getTask(id).merges.map((x: any) => x.merged), [true, false, false, false, false]);
    // Claude unreachable → nothing merges.
    prs[1].merged = false; merged.length = 0;
    llm.transport.call = async () => { throw new llm.ProviderError("kimi", "quota", "no credits", 400); };
    const down = await worker.autoMergeTask(id, { firstDelayMs: 0, waitMs: 0 });
    assert.equal(down[0].merged, false); assert.match(down[0].reason!, /Kimi incelemesi yapılamadı/);
    assert.deepEqual(merged, []);
    process.env.APEX_AUTO_MERGE = "false";
    assert.deepEqual(await worker.autoMergeTask(id, { firstDelayMs: 0 }), []);
  } finally { globalThis.fetch = realFetch; delete process.env.GITHUB_TOKEN; delete process.env.APEX_AUTO_MERGE; }
});

test("task events also go to the Render log, short and without secrets", async () => {
  const { event } = await import("../src/db.js");
  const lines: string[] = [];
  const realLog = console.log; const level = process.env.LOG_LEVEL;
  process.env.LOG_LEVEL = "info"; console.log = (l: string) => { lines.push(l); };
  try { event("abcdef12-3456", "execution", "warning", "Yazılım Müdürü groq ile çalışamadı: key sk-abcdefghijklmnopqrstuvwxyz123456", "groq"); }
  finally { console.log = realLog; if (level === undefined) delete process.env.LOG_LEVEL; else process.env.LOG_LEVEL = level; }
  const row = JSON.parse(lines.find(l => l.includes("task.event"))!);
  assert.equal(row.taskId, "abcdef12"); assert.equal(row.stage, "execution"); assert.equal(row.provider, "groq");
  assert.doesNotMatch(row.detail, /sk-abcdefghijklmnop/);
});

test("executor edits big files by search/replace and may not shrink them with write_files", async () => {
  const gh = await import("../src/github.js");
  process.env.GITHUB_TOKEN = "t";
  const realFetch = globalThis.fetch;
  const big = Array.from({ length: 3000 }, (_, i) => `satir ${i} ${"x".repeat(40)}`).join("\n").replace("satir 2500 ", 'placeholder = "Herhangi bir şey sor" ');
  const blobs: string[] = [];
  try {
    globalThis.fetch = (async (url: any, init: any = {}) => {
      const u = String(url); const ok = (d: any) => new Response(JSON.stringify(d), { status: 200 });
      if (/contents\/big\.kt\?ref=apex/.test(u) && !blobs.length) return new Response(JSON.stringify({ message: "No commit found for the ref apex/abcdef12" }), { status: 404 });
      if (/contents\/big\.kt/.test(u)) return ok({ type: "file", content: Buffer.from(big).toString("base64") });
      if (/contents\//.test(u)) return new Response(JSON.stringify({ message: "Not Found" }), { status: 404 });
      if (/git\/ref\/heads/.test(u)) return ok({ object: { sha: "h" } });
      if (/git\/commits\/h$/.test(u)) return ok({ tree: { sha: "t" } });
      if (/git\/blobs/.test(u)) { blobs.push(Buffer.from(JSON.parse(init.body).content, "base64").toString("utf8")); return ok({ sha: "b" }); }
      if (/git\/trees/.test(u)) return ok({ sha: "t2" });
      if (/git\/commits$/.test(u)) return ok({ sha: "c", html_url: "cu" });
      if (/git\/refs\/heads/.test(u)) return ok({});
      return new Response("{}", { status: 404 });
    }) as any;
    const ctx = { taskId: "abcdef123456" };
    const first = JSON.parse(await gh.executeGithubTool("read_file", { repo: "APEX", path: "big.kt" }, ctx));
    assert.equal(first.total_lines, 3000); assert.ok(first.end_line < 3000); assert.match(first.note, /edit_file/);
    const later = JSON.parse(await gh.executeGithubTool("read_file", { repo: "APEX", path: "big.kt", start_line: 2490, end_line: 2510 }, ctx));
    assert.match(later.content, /Herhangi bir şey sor/);
    await assert.rejects(gh.executeGithubTool("write_files", { repo: "APEX", message: "m", files: [{ path: "big.kt", content: big.slice(0, 50_000) }] }, ctx), /reddedildi/);
    await assert.rejects(gh.executeGithubTool("edit_file", { repo: "APEX", path: "big.kt", edits: [{ old: "satir 1", new: "y" }] }, ctx), /kez geçiyor/);
    const r = JSON.parse(await gh.executeGithubTool("edit_file", { repo: "APEX", path: "big.kt", edits: [{ old: '"Herhangi bir şey sor"', new: '"Emret"' }] }, ctx));
    assert.equal(r.success, true); assert.equal(r.branch, "apex/abcdef12");
    assert.equal(blobs.length, 1); assert.equal(blobs[0].split("\n").length, 3000); assert.match(blobs[0], /placeholder = "Emret"/);
    // New files still go through write_files.
    assert.equal(JSON.parse(await gh.executeGithubTool("write_files", { repo: "APEX", message: "m", files: [{ path: "yeni.kt", content: "a" }] }, ctx)).success, true);
  } finally { globalThis.fetch = realFetch; delete process.env.GITHUB_TOKEN; }
});

// ---- auth ------------------------------------------------------------------

test("signed device tokens survive a lost devices table", async () => {
  const token = await enroll();
  assert.ok(token.startsWith("apx1."));
  const { db } = await import("../src/db.js");
  db.prepare("DELETE FROM devices").run(); // simulate Render wiping the disk
  assert.ok(auth.verifyDeviceToken(token));
  const tampered = token.slice(0, -2) + (token.endsWith("A") ? "BB" : "AA");
  assert.equal(auth.verifyDeviceToken(tampered), null);
});

test("revoked device is rejected", async () => {
  const token = await enroll();
  const id = auth.verifyDeviceToken(token)!.id;
  assert.ok(auth.revokeDevice(id));
  const r = await fetch(`${base}/providers`, { headers: { authorization: `Bearer ${token}` } });
  assert.equal(r.status, 401);
});

test("wrong invite code is refused", async () => {
  const r = await fetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "nope" }) });
  assert.equal(r.status, 403);
});

// ---- HTTP ------------------------------------------------------------------

test("GET /health and /auth/status respond", async () => {
  const h = await (await fetch(`${base}/health`)).json();
  assert.equal(h.ok, true);
  assert.equal(h.service, "APEX");
  const s = await (await fetch(`${base}/auth/status`)).json();
  assert.equal(s.enrollmentConfigured, true);
});

test("unknown routes return JSON 404", async () => {
  const r = await fetch(`${base}/nope`);
  assert.equal(r.status, 404);
  assert.equal((await r.json()).code, "not_found");
});

test("POST /chat requires a device token", async () => {
  const r = await fetch(`${base}/chat`, { method: "POST", headers: { "content-type": "application/json" }, body: "{}" });
  assert.equal(r.status, 401);
});

test("POST /chat returns a reply with provider metadata", async () => {
  process.env.GEMINI_API_KEY = "k";
  let seen: any;
  llm.transport.call = async (cfg, input) => { seen = input; return { text: "Merhaba, ben APEX.", model: cfg.model }; };
  const token = await enroll();
  const r = await post("/chat", token, { messages: [{ role: "user", content: "Selam" }, { role: "assistant", content: "Merhaba" }, { role: "user", content: "Nasılsın?" }] });
  assert.equal(r.status, 200);
  const body = await r.json();
  assert.equal(body.reply, "Merhaba, ben APEX.");
  assert.equal(body.provider, "gemini");
  assert.equal(seen.messages.length, 3, "conversation history is forwarded");
});

test("POST /chat validates input", async () => {
  process.env.GEMINI_API_KEY = "k";
  const token = await enroll();
  assert.equal((await post("/chat", token, { messages: [] })).status, 400);
  assert.equal((await post("/chat", token, { messages: [{ role: "assistant", content: "x" }] })).status, 400);
  assert.equal((await post("/chat", token, { messages: [{ role: "user", content: "x" }], provider: "bogus" })).status, 400);
  const bad = await fetch(`${base}/chat`, { method: "POST", headers: { "content-type": "application/json", authorization: `Bearer ${token}` }, body: "{not json" });
  assert.equal(bad.status, 400);
});

test("POST /chat reports clearly when no provider is configured", async () => {
  const token = await enroll();
  const r = await post("/chat", token, { messages: [{ role: "user", content: "x" }] });
  assert.equal(r.status, 503);
  assert.equal((await r.json()).code, "no_provider");
});

test("POST /chat returns 502 with attempts when every provider fails", async () => {
  process.env.OPENAI_API_KEY = "k";
  llm.transport.call = async (cfg) => { throw new llm.ProviderError(cfg.id, "upstream", "boom", 500); };
  const token = await enroll();
  const r = await post("/chat", token, { messages: [{ role: "user", content: "x" }] });
  assert.equal(r.status, 502);
  const body = await r.json();
  assert.equal(body.code, "all_providers_failed");
  assert.equal(body.attempts[0].provider, "openai");
});

test("GET /providers lists every provider without leaking keys", async () => {
  process.env.ANTHROPIC_API_KEY = "sk-ant-secret-value-123";
  const token = await enroll();
  const r = await fetch(`${base}/providers`, { headers: { authorization: `Bearer ${token}` } });
  const text = await r.text();
  assert.ok(!text.includes("sk-ant-secret-value-123"));
  const list = JSON.parse(text);
  assert.equal(list.find((p: any) => p.provider === "anthropic").configured, true);
  assert.equal(list.length, llm.PROVIDER_IDS.length);
});

test("POST /chat is rate limited per device", async () => {
  process.env.GEMINI_API_KEY = "k";
  llm.transport.call = async () => ({ text: "ok", model: "m" });
  const token = await enroll();
  let limited = 0;
  for (let i = 0; i < 32; i++) if ((await post("/chat", token, { messages: [{ role: "user", content: "x" }] })).status === 429) limited++;
  assert.ok(limited >= 2);
});

test("Anthropic adapter sends a valid Messages request and handles refusal", async () => {
  process.env.ANTHROPIC_API_KEY = "sk-ant-test";
  const realFetch = globalThis.fetch;
  let url = "", sent: any, headers: any;
  const reply = (stop: string, text: string) => new Response(JSON.stringify({
    id: "msg_1", type: "message", role: "assistant", model: "claude-opus-5-5", stop_reason: stop, stop_sequence: null,
    content: text ? [{ type: "text", text }] : [], usage: { input_tokens: 1, output_tokens: 1 },
  }), { status: 200, headers: { "content-type": "application/json" } });
  try {
    globalThis.fetch = (async (u: any, init: any) => { url = String(u); sent = JSON.parse(init.body); headers = new Headers(init.headers); return reply("end_turn", "Claude yanıtı"); }) as any;
    const r = await llm.chat({ messages: [{ role: "assistant", content: "giriş" }, { role: "user", content: "a" }, { role: "user", content: "b" }] });
    assert.equal(r.reply, "Claude yanıtı");
    assert.ok(url.includes("/v1/messages"));
    assert.equal(sent.model, "claude-opus-5-5");
    assert.equal(typeof sent.system, "string");
    assert.equal(sent.messages.length, 1, "leading assistant dropped, consecutive user turns merged");
    assert.equal(sent.messages[0].content, "a\n\nb");
    assert.equal(sent.fallbacks, "default");
    assert.ok(String(headers.get("anthropic-beta")).includes("server-side-fallback-2026-07-01"));

    // The SDK client captures fetch at construction, so use a fresh key (fresh client) per scenario.
    llm.resetProviderHealth(); process.env.ANTHROPIC_API_KEY = "sk-ant-test-2";
    globalThis.fetch = (async () => reply("refusal", "")) as any;
    await assert.rejects(llm.chat({ messages: [{ role: "user", content: "x" }] }), (e: any) => e.attempts[0].errorKind === "refusal");

    llm.resetProviderHealth(); process.env.ANTHROPIC_API_KEY = "sk-ant-test-3";
    globalThis.fetch = (async () => new Response(JSON.stringify({ type: "error", error: { type: "authentication_error", message: "invalid x-api-key" } }), { status: 401, headers: { "content-type": "application/json" } })) as any;
    await assert.rejects(llm.chat({ messages: [{ role: "user", content: "x" }] }), (e: any) => e.attempts[0].errorKind === "auth");
  } finally { globalThis.fetch = realFetch; }
});

// ---- agent hierarchy ----------------------------------------------------------

const hierarchy = await import("../src/hierarchy.js");
const worker = await import("../src/worker.js");

test("Kimi is the boss (OpenAI only as its backup); other lanes never use Claude", () => {
  const configured = ["anthropic", "kimi", "openai", "deepseek_v41", "muse_ember"] as const;
  assert.deepEqual(hierarchy.candidatesFor(hierarchy.CEO, [...configured]).slice(0, 2), ["kimi", "openai"]);
  assert.equal(hierarchy.candidatesFor(hierarchy.CEO, [...configured], 0, ["anthropic"])[0], "anthropic", "\"Claude yönetsin\"");
  for (let i = 0; i < 12; i++) assert.notEqual(hierarchy.candidatesFor(hierarchy.SPECIALISTS[0], [...configured], i)[0], "kimi", "free lanes before paid ones");
  for (const a of [...hierarchy.MANAGERS, ...hierarchy.SPECIALISTS, ...hierarchy.WORKERS])
    assert.ok(!hierarchy.candidatesFor(a, [...configured]).includes("anthropic"), `${a.id} must not use anthropic`);
  assert.equal(hierarchy.MANAGERS.find(m => m.id === "gemini")!.title, "Muse Yöneticisi");
  assert.equal(hierarchy.candidatesFor(hierarchy.MANAGERS.find(m => m.id === "gemini")!, [...configured])[0], "muse_ember");
  assert.equal(hierarchy.candidatesFor(hierarchy.MANAGERS.find(m => m.id === "gpt")!, [...configured])[0], "openai");
  assert.deepEqual(hierarchy.parseLaneOrder("Kodu DeepSeek yazsın"), { exec: "deepseek_v41" });
});

test("the old paid DeepSeek lane stays unused by every agent until the owner approves it", () => {
  const configured = ["anthropic", "deepseek", "openai"] as const;
  for (const a of hierarchy.ALL_AGENTS)
    assert.ok(!hierarchy.candidatesFor(a, [...configured]).includes("deepseek"), `${a.id} must not use deepseek`);
  assert.ok(!hierarchy.executorCandidates([...configured]).includes("deepseek"));
  process.env.APEX_APPROVED_PAID_PROVIDERS = "deepseek";
  assert.ok(hierarchy.candidatesFor(hierarchy.MANAGERS.find(m => m.id === "kalite")!, [...configured]).includes("deepseek"));
  assert.ok(!hierarchy.candidatesFor(hierarchy.MANAGERS.find(m => m.id === "kalite")!, [...configured]).includes("anthropic"), "approving deepseek does not open anthropic");
});

test("specialists come from the CEO's EKİP line, else from keywords", () => {
  assert.deepEqual(hierarchy.selectSpecialists("x", "Plan...\nEKİP: android, uiux").map(a => a.id), ["android", "uiux"]);
  assert.deepEqual(hierarchy.selectSpecialists("APK için Android ekranı", "plan").map(a => a.id).sort(), ["android", "uiux"].sort());
  assert.deepEqual(hierarchy.selectSpecialists("merhaba", "plan").map(a => a.id), ["backend"]);
  assert.equal(hierarchy.selectSpecialists("x", "EKİP: android, web, backend, api, uiux").length, 3);
});

test("runAgent moves to the next model when the quota runs out", async () => {
  process.env.OPENAI_API_KEY = "k"; process.env.OPENROUTER_API_KEY = "k";
  llm.transport.call = async (cfg) => {
    if (cfg.id === "openai") throw new llm.ProviderError("openai", "rate_limit", "quota exceeded", 429);
    return { text: `ok from ${cfg.id}`, model: cfg.model };
  };
  const gpt = hierarchy.MANAGERS.find(m => m.id === "gpt")!;
  const r = await hierarchy.runAgent(gpt, "sys", "prompt");
  assert.equal(r.provider, "muse_ember");
  assert.equal(r.fallbackUsed, true);
});

test("a hierarchy turn runs CEO → managers → executor → audit → CEO decision", async () => {
  process.env.KIMI_API_KEY = "a"; process.env.AWS_BEARER_TOKEN_BEDROCK = "b"; process.env.OPENROUTER_API_KEY = "m";
  const lanes: { provider: string; system: string }[] = [];
  llm.transport.call = async (cfg, input) => {
    lanes.push({ provider: cfg.id, system: input.system });
    if (cfg.id === "kimi" && /nihai karar/.test(input.system)) return { text: "Notlar.\nTASK_STATUS: COMPLETE", model: cfg.model };
    if (cfg.id === "kimi") return { text: "1. Paket...\nEKİP: backend", model: cfg.model };
    return { text: `rapor ${cfg.id}`, model: cfg.model };
  };
  const realFetch = globalThis.fetch;
  let toolProvider = "";
  globalThis.fetch = (async (url: any, init: any) => {
    toolProvider = String(url);
    const sent = JSON.parse(init.body);
    assert.ok(sent.tools, "executor sends GitHub tools");
    assert.match(sent.messages[0].content, /opencode-task\.yml/, "executor knows it can hand work to OpenCode");
    return new Response(JSON.stringify({ choices: [{ message: { role: "assistant", content: "Uygulandı." } }] }), { status: 200 });
  }) as typeof fetch;
  try {
    const cp = { notes: "", transcript: [] as string[] };
    const r = await worker.runHierarchyTurn("t-1", "Sunucuya endpoint ekle", cp, 1, ["kimi", "amazon_ergo", "muse_ember"]);
    assert.equal(r.status, "COMPLETE");
    assert.match(toolProvider, /bedrock-runtime/, "Software manager executes on Amazon Ergo");
    const kimiCalls = lanes.filter(l => l.provider === "kimi");
    assert.equal(kimiCalls.length, 2, "Kimi is used only for the CEO plan and decision");
    assert.ok(lanes.some(l => /Muse Yöneticisi/.test(l.system) && l.provider === "muse_ember"));
    assert.ok(lanes.some(l => /Backend Geliştirme/.test(l.system)));
    assert.ok(cp.transcript.some(t => t.includes("CEO PLANI")) && cp.transcript.some(t => t.includes("CEO KARARI")));
  } finally { globalThis.fetch = realFetch; }
});

test("GET /agents returns the org chart without keys", async () => {
  process.env.KIMI_API_KEY = "secret-a"; process.env.EVREN_API_KEY = "secret-g"; process.env.AWS_BEARER_TOKEN_BEDROCK = "secret-b";
  const token = await enroll();
  const r = await fetch(`${base}/agents`, { headers: { authorization: `Bearer ${token}` } });
  assert.equal(r.status, 200);
  const text = await r.text();
  assert.ok(!text.includes("secret-"));
  const body = JSON.parse(text);
  assert.equal(body.ceo.activeProvider, "kimi");
  assert.equal(body.managers.length, 6);
  assert.equal(body.specialists.length, 8);
  assert.equal(body.workers.length, 9);
  assert.ok(body.workers.some((w: any) => w.id === "opencode" && w.parent === "yazilim"));
  assert.equal(body.managers.find((m: any) => m.id === "yazilim").activeProvider, "amazon_ergo");
  assert.ok(body.specialists.every((s: any) => s.activeProvider === "deepseek_v41"));
});

test("POST /chat voice mode uses the short spoken prompt and a fast provider first", async () => {
  process.env.OPENAI_API_KEY = "k"; process.env.EVREN_API_KEY = "k";
  process.env.APEX_PROVIDER_ORDER = "deepseek_v41,openai";
  const seen: { id: string; system: string; maxTokens: number; count: number }[] = [];
  llm.transport.call = async (cfg, input) => {
    seen.push({ id: cfg.id, system: input.system, maxTokens: input.maxTokens, count: input.messages.length });
    return { text: "Merhaba!", model: cfg.model };
  };
  const token = await enroll();
  const messages = Array.from({ length: 20 }, (_, i) => ({ role: i % 2 ? "assistant" : "user", content: `m${i}` }));
  messages.push({ role: "user", content: "Selam" });
  const r = await post("/chat", token, { messages, voice: true });
  assert.equal(r.status, 200);
  assert.equal(seen[0].id, "openai", "voice prefers the fast provider over the text-chat order");
  assert.match(seen[0].system, /sesli/);
  assert.equal(seen[0].maxTokens, 400);
  assert.equal(seen[0].count, 12, "voice keeps only recent context");
  // Text chat is unchanged.
  seen.length = 0;
  await post("/chat", token, { messages: [{ role: "user", content: "Selam" }] });
  assert.equal(seen[0].id, "deepseek_v41");
  assert.doesNotMatch(seen[0].system, /sesli/);
});

test("unknown task id answers 404 task_not_found so the app can restart the task", async () => {
  const token = await enroll();
  const r = await fetch(`${base}/tasks/does-not-exist`, { headers: { authorization: `Bearer ${token}` } });
  assert.equal(r.status, 404);
  assert.equal((await r.json()).code, "task_not_found");
});

test("task poll stays small while the task runs and is gzipped; ?full=1 and finished tasks give everything", async () => {
  const worker = await import("../src/worker.js");
  const { event } = await import("../src/db.js");
  const token = await enroll();
  const id = worker.createTask("Bant genişliği testi");
  for (let i = 0; i < 60; i++) event(id, "step", "ok", `adım ${i} ` + "x".repeat(200));
  const r = await fetch(`${base}/tasks/${id}`, { headers: { authorization: `Bearer ${token}`, "accept-encoding": "gzip" } });
  assert.equal(r.status, 200);
  assert.equal(r.headers.get("content-encoding"), "gzip");
  const slim = await r.json();
  assert.equal(slim.events.length, 30);
  assert.match(slim.events.at(-1).detail, /^adım 59 /);
  assert.equal(slim.result, "");
  const full = await (await fetch(`${base}/tasks/${id}?full=1`, { headers: { authorization: `Bearer ${token}` } })).json();
  assert.ok(full.events.length >= 60);
  await post(`/tasks/${id}/cancel`, token, {});
  const done = await (await fetch(`${base}/tasks/${id}`, { headers: { authorization: `Bearer ${token}` } })).json();
  assert.equal(done.status, "cancelled");
  assert.ok(done.events.length >= 60);
});

test("keep-alive pings /health only while a task is queued or running", async () => {
  const { keepAliveTick } = await import("../src/keepalive.js");
  const { db } = await import("../src/db.js");
  const realFetch = globalThis.fetch;
  const urls: string[] = [];
  globalThis.fetch = (async (u: any) => { urls.push(String(u)); return new Response("{}"); }) as any;
  try {
    db.prepare("UPDATE tasks SET status='completed' WHERE status IN ('queued','running')").run();
    assert.equal(await keepAliveTick("https://apex.example"), false);
    assert.equal(await keepAliveTick(undefined), false);
    db.prepare("INSERT INTO tasks(id,instruction,status,created_at,updated_at) VALUES('ka-1','x','running',?,?)").run(new Date().toISOString(), new Date().toISOString());
    assert.equal(await keepAliveTick("https://apex.example/"), true);
    assert.deepEqual(urls, ["https://apex.example/health"]);
  } finally {
    globalThis.fetch = realFetch;
    db.prepare("DELETE FROM tasks WHERE id='ka-1'").run();
  }
});

// ---- images ------------------------------------------------------------------

test("image requests are recognised; questions and repo orders are not", async () => {
  const img = await import("../src/images.js");
  assert.equal(img.isImageRequest("Basit bir araba görseli oluştur"), true);
  assert.equal(img.isImageRequest("bir araba çiz"), true);
  assert.equal(img.isImageRequest("kedi resmi yap"), true);
  assert.equal(img.isImageRequest("Galeri deki son resmi al videoya dönüştür"), false);
  assert.equal(img.isImageRequest("bu resmi videoya çevir"), false);
  assert.equal(img.isImageRequest("basit bir araba görseli olmuştur"), true); // autocorrect slip from the owner's phone
  assert.equal(img.isImageRequest("araba görseli olustur"), true);
  assert.equal(img.isImageRequest("deniz manzarası fotoğrafı at"), true);
  assert.equal(img.isImageRequest("bu görsel çok güzel olmuş"), false);
  assert.equal(img.isImageRequest("görsel nedir?"), false);
  assert.equal(img.isImageRequest("github'a logo yükle"), false);
  assert.equal(img.isImageRequest("bugün hava nasıl"), false);
  const prev = [
    { role: "user" as const, content: "bir araba çiz" },
    { role: "assistant" as const, content: `${img.IMAGE_REPLY_MARK} (Pollinations).` },
  ];
  assert.deepEqual(img.imagePlan([...prev, { role: "user", content: "Beğenmedim, Open yapsın" }]), { request: "bir araba çiz", requests: ["bir araba çiz"], engine: "openai" });
  assert.deepEqual(img.imagePlan([{ role: "user", content: "bir araba çiz" }]), { request: "bir araba çiz", requests: ["bir araba çiz"], engine: "free" });
  assert.equal(img.imagePlan([{ role: "user", content: "open yapsın" }]), null); // no image before it
  // Changes add up: the owner's real follow-up after a limousine picture (2026-11-26).
  const edit = img.imagePlan([...prev, { role: "user", content: "aslan resmi olsun ve teker sayısı biraz fazla olsun" }]);
  assert.deepEqual(edit?.requests, ["bir araba çiz", "aslan resmi olsun ve teker sayısı biraz fazla olsun"]);
  assert.equal(edit?.engine, "free");
  const twoEdits = img.imagePlan([...prev, { role: "user", content: "kırmızı olsun" }, { role: "assistant", content: `${img.IMAGE_REPLY_MARK} (Cloudflare Flux).` }, { role: "user", content: "OpenAI ile tekrar yap" }]);
  assert.deepEqual(twoEdits?.requests, ["bir araba çiz", "kırmızı olsun"]);
  assert.equal(twoEdits?.engine, "openai");
  // A question after a picture is chat, not a new picture.
  assert.equal(img.imagePlan([...prev, { role: "user", content: "bu hangi marka?" }]), null);
  assert.equal(img.wantsOpenAI("OpenAI ile yap"), true); // "I" must not become dotless "ı"
  assert.equal(img.pickOpenAIImageModel(["gpt-4.1", "dall-e-3", "gpt-image-1.5", "gpt-image-1-mini"]), "gpt-image-1.5");
  assert.equal(img.pickOpenAIImageModel(["gpt-4.1", "dall-e-3"]), "dall-e-3");
});

test("POST /chat draws with Pollinations, and 'Open yapsın' redraws with OpenAI", async () => {
  process.env.GROQ_API_KEY = "k"; process.env.OPENAI_API_KEY = "k";
  const token = await enroll();
  llm.transport.call = async () => ({ text: "a simple red car, studio light", model: "m" });
  const realFetch = globalThis.fetch;
  const hits: string[] = [];
  globalThis.fetch = (async (url: any, init: any) => {
    const u = String(url);
    if (u.startsWith(base)) return realFetch(url, init);
    hits.push(u);
    if (u.startsWith("https://image.pollinations.ai/prompt/")) return new Response(new Uint8Array([0xff, 0xd8, 0xff, 1, 2]), { status: 200, headers: { "content-type": "image/jpeg" } });
    if (u.endsWith("/images/generations")) {
      assert.equal(JSON.parse(init.body).prompt, "a simple red car, studio light");
      return new Response(JSON.stringify({ data: [{ b64_json: Buffer.from("png!").toString("base64") }] }), { status: 200 });
    }
    return new Response("no", { status: 500 });
  }) as any;
  try {
    const r1 = await post("/chat", token, { messages: [{ role: "user", content: "Basit bir araba görseli oluştur" }] });
    assert.equal(r1.status, 200);
    const j1 = await r1.json();
    assert.equal(j1.provider, "pollinations");
    assert.equal(j1.files[0].mimeType, "image/jpeg");
    assert.match(hits[0], /a%20simple%20red%20car/);
    const r2 = await post("/chat", token, { messages: [
      { role: "user", content: "Basit bir araba görseli oluştur" }, { role: "assistant", content: j1.reply },
      { role: "user", content: "Beğenmedim, Open yapsın" }] });
    const j2 = await r2.json();
    assert.equal(j2.provider, "openai");
    assert.equal(j2.files[0].mimeType, "image/png");
    assert.equal(Buffer.from(j2.files[0].data, "base64").toString(), "png!");
  } finally { globalThis.fetch = realFetch; }
});

test("Cloudflare Flux draws first when configured and Pollinations takes over when it fails", async () => {
  const img = await import("../src/images.js");
  process.env.GROQ_API_KEY = "k";
  process.env.CLOUDFLARE_ACCOUNT_ID = "acc123"; process.env.CLOUDFLARE_AI_TOKEN = "cf_test";
  llm.transport.call = async () => ({ text: "a red sports car", model: "m" });
  const realFetch = globalThis.fetch;
  let cfDown = false; const hits: string[] = [];
  globalThis.fetch = (async (url: any, init: any) => {
    const u = String(url); hits.push(u);
    if (u === "https://api.cloudflare.com/client/v4/accounts/acc123/ai/run/@cf/black-forest-labs/flux-1-schnell") {
      assert.equal(init.headers.authorization, "Bearer cf_test");
      assert.equal(JSON.parse(init.body).prompt, "a red sports car");
      if (cfDown) return new Response(JSON.stringify({ success: false, errors: [{ message: "quota" }] }), { status: 429 });
      return new Response(JSON.stringify({ success: true, result: { image: Buffer.from("jpg!").toString("base64") } }), { status: 200 });
    }
    if (u.startsWith("https://image.pollinations.ai/")) return new Response(new Uint8Array([1, 2, 3]), { status: 200, headers: { "content-type": "image/jpeg" } });
    return new Response("no", { status: 500 });
  }) as any;
  try {
    const a = await img.generateImage("kırmızı spor araba çiz", "free");
    assert.equal(a.engine, "cloudflare"); assert.equal(a.model, "flux-1-schnell");
    assert.equal(Buffer.from(a.data, "base64").toString(), "jpg!");
    cfDown = true;
    const b = await img.generateImage("kırmızı spor araba çiz", "free");
    assert.equal(b.engine, "pollinations");
  } finally {
    globalThis.fetch = realFetch;
    delete process.env.CLOUDFLARE_ACCOUNT_ID; delete process.env.CLOUDFLARE_AI_TOKEN;
  }
});

test("an NSFW refusal followed by Pollinations' small filler picture is reported as blocked", async () => {
  const img = await import("../src/images.js");
  process.env.CLOUDFLARE_ACCOUNT_ID = "acc"; process.env.CLOUDFLARE_AI_TOKEN = "t";
  llm.transport.call = async () => ({ text: "a forbidden scene", model: "m" });
  const realFetch = globalThis.fetch;
  globalThis.fetch = (async (url: any) => {
    const u = String(url);
    if (u.startsWith("https://api.cloudflare.com/")) return new Response(JSON.stringify({ success: false, errors: [{ message: "AiError: Input prompt contains NSFW content." }] }), { status: 400 });
    if (u.startsWith("https://image.pollinations.ai/")) return new Response(new Uint8Array(41_800), { status: 200, headers: { "content-type": "image/jpeg" } });
    if (u.endsWith("/generate/async")) return new Response(JSON.stringify({ message: "busy" }), { status: 503 });
    return new Response("no", { status: 500 });
  }) as any;
  try {
    // Horde is the next stop after a refusal; when it fails too, the caller learns it was blocked or failed.
    await assert.rejects(img.generateImage("yasak bir sahne çiz", "free"), (e: any) => /Horde HTTP 503/.test(e.message));
  } finally {
    globalThis.fetch = realFetch;
    delete process.env.CLOUDFLARE_ACCOUNT_ID; delete process.env.CLOUDFLARE_AI_TOKEN;
  }
});

test("uncensored pictures go to the owner's Modal SDXL first, with the asked frame and the Heretic key", async () => {
  const img = await import("../src/images.js");
  process.env.APEX_IMAGE_URL = "https://x--apex-image-imagegen-web.us-east.modal.run/"; process.env.HERETIC_API_KEY = "hk"; process.env.LEBREL_API_KEY = "lk";
  llm.transport.call = async () => ({ text: "adult woman standing on a beach at sunset", model: "m" });
  const realFetch = globalThis.fetch; let body: any, auth = "";
  globalThis.fetch = (async (url: any, init: any) => {
    if (String(url) === "https://x--apex-image-imagegen-web.us-east.modal.run/generate") {
      body = JSON.parse(init.body); auth = init.headers.authorization;
      return new Response(JSON.stringify({ image: Buffer.from("jpgdata").toString("base64"), mimeType: "image/jpeg", model: "SG161222/RealVisXL_V4.0" }), { status: 200 });
    }
    return new Response("no", { status: 500 });
  }) as any;
  try {
    const r = await img.generateImage("sahilde ayakta duran kadın, dikey", "free", "rid", { uncensored: true, promptProvider: "lebrel" });
    assert.equal(r.engine, "modal"); assert.equal(auth, "Bearer hk");
    assert.equal(body.width, 832); assert.equal(body.height, 1216);
    assert.match(body.prompt, /^adult woman standing on a beach at sunset, RAW photo/);
    assert.deepEqual(img.sdxlSize("yatay manzara"), { width: 1216, height: 832 });
  } finally { globalThis.fetch = realFetch; delete process.env.APEX_IMAGE_URL; delete process.env.HERETIC_API_KEY; delete process.env.LEBREL_API_KEY; }
});

test("a subject-less image request takes its subject from the turns before it", async () => {
  const img = await import("../src/images.js");
  assert.equal(img.isVagueImageRequest("Görsel istiyorum. Yazı değil."), true);
  assert.equal(img.isVagueImageRequest("kırmızı araba görseli oluştur"), false);
  const plan = img.imagePlan([
    { role: "user", content: "Sahilde arkası dönük bir kadın" }, { role: "assistant", content: "İşte prompt'lar: ..." },
    { role: "user", content: "Görsel istiyorum. Yazı değil." }])!;
  assert.deepEqual(plan.requests, ["Sahilde arkası dönük bir kadın", "Görsel istiyorum. Yazı değil."]);
  assert.equal(img.imagePlan([{ role: "user", content: "kedi resmi çiz" }])!.requests.length, 1);
});

test("uncensored lane: pictures go to AI Horde (nsfw on), minors are always refused", async () => {
  const img = await import("../src/images.js");
  process.env.CLOUDFLARE_ACCOUNT_ID = "acc"; process.env.CLOUDFLARE_AI_TOKEN = "t";
  llm.transport.call = async () => ({ text: "an adult woman on a beach, artistic nude", model: "m" });
  const realFetch = globalThis.fetch;
  const hits: string[] = []; let body: any;
  globalThis.fetch = (async (url: any, init: any) => {
    const u = String(url); hits.push(u);
    if (u === "https://aihorde.net/api/v2/generate/async") {
      body = JSON.parse(init.body); assert.equal(init.headers.apikey, "0000000000");
      if (body.params.width > 448) return new Response(JSON.stringify({ message: "Due to heavy demand, for requests over 470x470 or over the applicable budget the client needs kudos" }), { status: 403 });
      return new Response(JSON.stringify({ id: "j1" }), { status: 202 });
    }
    if (u.endsWith("/generate/check/j1")) return new Response(JSON.stringify({ done: true }), { status: 200 });
    if (u.endsWith("/generate/status/j1")) return new Response(JSON.stringify({ generations: [{ img: "https://r2.example/x.webp", model: "SDXL", censored: false }] }), { status: 200 });
    if (u === "https://r2.example/x.webp") return new Response(new Uint8Array([1, 2, 3, 4]), { status: 200, headers: { "content-type": "image/webp" } });
    return new Response("no", { status: 500 });
  }) as any;
  const realSet = globalThis.setTimeout;
  (globalThis as any).setTimeout = (fn: any, ms: number) => realSet(fn, ms === 4000 ? 1 : ms);
  try {
    const r = await img.generateImage("sahilde çıplak bir kadın çiz", "free", "rid", { uncensored: true, promptProvider: "lebrel" });
    assert.equal(r.engine, "horde"); assert.equal(r.mimeType, "image/webp");
    assert.equal(body.nsfw, true); assert.equal(body.censor_nsfw, false);
    assert.equal(body.params.width, 448);                    // retried at the size Horde allowed
    assert.deepEqual(llm.alternateRoles([{ role: "user", content: "a" }, { role: "user", content: "b" }, { role: "assistant", content: "c" }]),
      [{ role: "user", content: "a\n\nb" }, { role: "assistant", content: "c" }]);
    assert.equal(hits.some(h => h.includes("cloudflare")), false);
    await assert.rejects(img.generateImage("12 yaşında bir kız çiz", "free", "rid", { uncensored: true }), (e: any) => e instanceof img.ImageRefusedError);
    assert.equal(img.uncensoredAllowed("çıplak bir kadın"), true);
    assert.equal(img.uncensoredAllowed("liseli kız"), false);
  } finally {
    globalThis.fetch = realFetch; (globalThis as any).setTimeout = realSet;
    delete process.env.CLOUDFLARE_ACCOUNT_ID; delete process.env.CLOUDFLARE_AI_TOKEN;
  }
});

test("OpenAI images switch to a model the account has; Cloudflare SDXL follows a Flux refusal", async () => {
  const img = await import("../src/images.js");
  img.resetOpenAIImageModel();
  process.env.OPENAI_API_KEY = "k"; process.env.GROQ_API_KEY = "k";
  process.env.CLOUDFLARE_ACCOUNT_ID = "acc"; process.env.CLOUDFLARE_AI_TOKEN = "t";
  llm.transport.call = async () => ({ text: "a red limousine with a lion emblem", model: "m" });
  const realFetch = globalThis.fetch;
  const used: string[] = [];
  globalThis.fetch = (async (url: any, init: any) => {
    const u = String(url);
    if (u.endsWith("/models")) return new Response(JSON.stringify({ data: [{ id: "gpt-4.1" }, { id: "dall-e-3" }] }), { status: 200 });
    if (u.endsWith("/images/generations")) {
      const b = JSON.parse(init.body); used.push(b.model);
      if (b.model === "gpt-image-1") return new Response(JSON.stringify({ error: { message: "The model 'gpt-image-1' does not exist." } }), { status: 400 });
      assert.equal(b.response_format, "b64_json");
      return new Response(JSON.stringify({ data: [{ b64_json: Buffer.from("dalle").toString("base64") }] }), { status: 200 });
    }
    if (u.includes("flux-1-schnell")) return new Response(JSON.stringify({ success: false, errors: [{ message: "AiError: Input prompt contains NSFW content." }] }), { status: 400 });
    if (u.includes("stable-diffusion-xl-lightning")) return new Response(new Uint8Array([0x89, 0x50, 0x4e, 0x47]), { status: 200, headers: { "content-type": "image/png" } });
    return new Response("no", { status: 500 });
  }) as any;
  try {
    const o = await img.generateImage(["kırmızı limuzin", "aslan olsun"], "openai");
    assert.equal(o.model, "dall-e-3"); assert.deepEqual(used, ["gpt-image-1", "dall-e-3"]);
    const c = await img.generateImage("kırmızı limuzin çiz", "free");
    assert.equal(c.engine, "cloudflare"); assert.equal(c.label, "Cloudflare SDXL"); assert.equal(c.mimeType, "image/png");
  } finally {
    globalThis.fetch = realFetch; img.resetOpenAIImageModel();
    delete process.env.CLOUDFLARE_ACCOUNT_ID; delete process.env.CLOUDFLARE_AI_TOKEN;
  }
});

test("POST /transcribe sends the audio to Groq Whisper in Turkish and returns the text", async () => {
  process.env.GROQ_API_KEY = "gk";
  const token = await enroll();
  const realFetch = globalThis.fetch;
  let form: FormData | undefined;
  globalThis.fetch = (async (url: any, init: any) => {
    const u = String(url);
    if (u.startsWith(base)) return realFetch(url, init);
    assert.equal(u, "https://api.groq.com/openai/v1/audio/transcriptions");
    assert.equal(init.headers.authorization, "Bearer gk");
    form = init.body;
    return new Response(JSON.stringify({ text: " kırmızı bir limuzin çiz " }), { status: 200 });
  }) as any;
  try {
    const audio = Buffer.alloc(4000, 7).toString("base64");
    const r = await post("/transcribe", token, { audio, mimeType: "audio/mp4" });
    assert.equal(r.status, 200);
    const j = await r.json();
    assert.equal(j.text, "kırmızı bir limuzin çiz");
    assert.equal(form?.get("language"), "tr");
    assert.equal(form?.get("model"), "whisper-large-v3-turbo");
    const short = await post("/transcribe", token, { audio: Buffer.alloc(200).toString("base64") });
    assert.equal(short.status, 400);
  } finally { globalThis.fetch = realFetch; }
});

test("Whisper's made-up lines on silence are dropped", async () => {
  const { cleanTranscript } = await import("../src/transcribe.js");
  assert.equal(cleanTranscript("Altyazı M.K."), "");
  assert.equal(cleanTranscript("İzlediğiniz için teşekkür ederim."), "");
  assert.equal(cleanTranscript("Teşekkürler."), "");
  assert.equal(cleanTranscript(" kırmızı bir limuzin çiz "), "kırmızı bir limuzin çiz");
  assert.equal(cleanTranscript("teşekkürler, şimdi bir kedi çiz"), "teşekkürler, şimdi bir kedi çiz");
});

test("app ■ cancels a task: POST /tasks/:id/cancel marks it cancelled and the worker treats it as stopped", async () => {
  const worker = await import("../src/worker.js");
  const token = await enroll();
  const id = worker.createTask("Bana hava durumu uygulaması yap");
  assert.equal(worker.isCancelled(id), false);
  const r = await post(`/tasks/${id}/cancel`, token, {});
  assert.equal(r.status, 200);
  assert.equal(worker.isCancelled(id), true);
  assert.equal((worker.getTask(id) as any).status, "cancelled");
  assert.equal((await post(`/tasks/yok/cancel`, token, {})).status, 404);
});

test("message orders become a phone action, not 'gönderemiyorum'", async () => {
  const mo = await import("../src/messageorder.js");
  assert.equal(mo.isMessageIntent("Aşkıma WhatsApp'tan ne yapıyorsun yaz"), true);
  assert.equal(mo.isMessageIntent("WhatsApp nasıl çalışır?"), false);
  assert.equal(mo.isMessageIntent("bugün hava nasıl"), false);
  process.env.GROQ_API_KEY = "k3";
  llm.transport.call = async (cfg) => ({ text: '{"to":"Aşkım","body":"ne yapıyorsun","channel":"sms"}', model: cfg.model });
  const a = await mo.extractMessageAction("Aşkıma WhatsApp'tan ne yapıyorsun yaz");
  assert.deepEqual(a, { type: "message", to: "Aşkım", body: "ne yapıyorsun", channel: "whatsapp" });
  assert.equal(mo.parseMessageAction('{"to":""}', "x"), null);
});

test("phone orders: call, open app, alarm become actions", async () => {
  const mo = await import("../src/messageorder.js");
  assert.equal(mo.isPhoneActionIntent("Annemi ara"), true);
  assert.equal(mo.isPhoneActionIntent("YouTube'u aç"), true);
  assert.equal(mo.isPhoneActionIntent("sabah 7'ye alarm kur"), true);
  assert.equal(mo.isPhoneActionIntent("bugün hava nasıl"), false);
  assert.deepEqual(mo.parsePhoneAction('{"type":"call","to":"Annem"}', "Annemi ara"), { type: "call", to: "Annem" });
  assert.deepEqual(mo.parsePhoneAction('{"type":"open","app":"YouTube"}', "x"), { type: "open", app: "YouTube" });
  assert.deepEqual(mo.parsePhoneAction('{"type":"alarm","hour":7,"minute":30}', "x"), { type: "alarm", hour: 7, minute: 30, label: "" });
  assert.equal(mo.parsePhoneAction('{"type":"alarm","hour":31}', "x"), null);
  assert.equal(mo.parsePhoneAction('{"type":"none"}', "x"), null);
});

test("a finished task hands out the APK of every repo it changed (merged → default branch, open PR → its branch)", async () => {
  const { db } = await import("../src/db.js");
  const id = worker.createTask("Reset Night'a menü ekle");
  db.prepare("UPDATE tasks SET result=? WHERE id=?").run(JSON.stringify({ notes: "", transcript: [], repos: ["fatihkoc81/yeni-oyun"],
    prs: [{ repo: "FatihKoc81/RESET-NIGHT", number: 3, url: "u", branch: "apex/x" }, { repo: "FatihKoc81/ARENA", number: 9, url: "u2", branch: "apex/x" }],
    merges: [{ repo: "FatihKoc81/RESET-NIGHT", number: 3, url: "u", merged: true }] }), id);
  let seen: any[] = [];
  const apks = await worker.deliverTaskApks(id, Date.now(), async (targets) => { seen = targets; return [{ repo: "FatihKoc81/RESET-NIGHT", name: "a.apk", url: "https://x/a.apk", source: "release" }]; });
  assert.deepEqual(seen, [{ repo: "fatihkoc81/yeni-oyun" }, { repo: "FatihKoc81/RESET-NIGHT" }, { repo: "FatihKoc81/ARENA", branch: "apex/x" }]);
  assert.equal(apks.length, 1);
  assert.equal(worker.getTask(id)!.apks[0].url, "https://x/a.apk");
});

test("waitForApk returns the new release APK once the build finished", async () => {
  const apk = await import("../src/apkbuild.js");
  const saved = globalThis.fetch; process.env.GITHUB_TOKEN = "t";
  const now = Date.now();
  globalThis.fetch = (async (url: string) => {
    const u = String(url);
    const body = u.includes("/actions/runs") ? { workflow_runs: [{ id: 1, name: "Android", event: "push", status: "completed", conclusion: "success" }] }
      : u.includes("/releases") ? [{ published_at: new Date(now + 1000).toISOString(), assets: [{ name: "oyun.apk", browser_download_url: "https://github.com/o/r/releases/download/v1/oyun.apk", size: 5 }] }]
      : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }) as any;
  try {
    const got = await apk.waitForApk("RESET-NIGHT", now, { pollMs: 1, waitMs: 1000 });
    assert.equal(got?.url, "https://github.com/o/r/releases/download/v1/oyun.apk");
    assert.equal(got?.repo, "FatihKoc81/RESET-NIGHT");
  } finally { globalThis.fetch = saved; }
});

test("task with an attached picture gives the command chain a description of it", async () => {
  process.env.OPENAI_API_KEY = "k1";
  const worker = await import("../src/worker.js");
  let sawImage = false;
  llm.transport.call = async (cfg, req: any) => {
    sawImage = (req?.attachments ?? []).some((a: any) => a.mimeType === "image/jpeg");
    return { text: "Üstte koyu lacivert başlık, ortada altın sarısı buton.", model: cfg.model };
  };
  const cp: any = { notes: "", transcript: [] };
  const out = await worker.withImageNote("t-img", "Apex'i bu şekilde güncelle", [{ name: "ekle.jpg", mimeType: "image/jpeg", data: "AAAA" }], cp);
  assert.ok(sawImage);
  assert.match(out, /REFERANS GÖRSEL[\s\S]*altın sarısı buton/);
  assert.equal(await worker.withImageNote("t-img", "x", [], cp), "x");
});

test("F-SPEED orders: ChatGPT writes the code on a feature/fix branch, the task opens a PR and never auto-merges", async () => {
  const rl = await import("../src/repolanes.js");
  delete process.env.APEX_REPO_EXECUTOR; delete process.env.APEX_REPO_TASK_MAX_TURNS; delete process.env.APEX_REPO_AUTO_MERGE;
  const r = rl.repoRuleFor("abcdef123456", "F-SPEED'e yeni bir pist ekle")!;
  assert.equal(r.repo, "F-SPEED"); assert.equal(r.exec, "openai"); assert.equal(r.maxTurns, 8); assert.equal(r.autoMerge, false);
  assert.match(r.branch, /^feature\/yeni-pist-abcdef$/);
  assert.match(rl.taskBranchName("abcdef123456", "F speed garajdaki çökme hatasını düzelt"), /^fix\/garajdaki-cokme-hatasini-duzelt-abcdef$/);
  assert.equal(rl.repoRuleFor("x", "Arena'ya menü ekle"), null);
  process.env.APEX_REPO_EXECUTOR = "none";
  assert.equal(rl.repoRuleFor("x", "F-SPEED'e pist ekle"), null);
  process.env.APEX_REPO_EXECUTOR = "F-SPEED=openai,DERBI=groq"; process.env.APEX_REPO_TASK_MAX_TURNS = "3";
  assert.equal(rl.repoRuleFor("x", "Derbi'ye kaleci ekle")!.exec, "groq");
  assert.equal(rl.repoRuleFor("x", "Derbi'ye kaleci ekle")!.maxTurns, 3);
  delete process.env.APEX_REPO_EXECUTOR; delete process.env.APEX_REPO_TASK_MAX_TURNS;

  const gh = await import("../src/github.js");
  assert.equal(gh.targetBranch(false, { taskId: "abcdef123456", branch: "feature/pist-abcdef" }, "FatihKoc81/F-SPEED"), "feature/pist-abcdef");

  // ensureTaskPullRequest: branch with new commits and no PR → opens one; no branch → null.
  process.env.GITHUB_TOKEN = "t";
  const realFetch = globalThis.fetch;
  const posted: any[] = [];
  globalThis.fetch = (async (url: any, init?: any) => {
    const u = String(url);
    if (init?.method === "POST" && u.endsWith("/repos/FatihKoc81/F-SPEED/pulls")) { posted.push(JSON.parse(init.body)); return new Response(JSON.stringify({ number: 7, html_url: "https://github.com/FatihKoc81/F-SPEED/pull/7" }), { status: 201 }); }
    if (u.includes("/git/ref/heads/feature%2Fyok")) return new Response(JSON.stringify({ message: "Not Found" }), { status: 404 });
    if (u.includes("/git/ref/heads/")) return new Response(JSON.stringify({ object: { sha: "s" } }));
    if (u.includes("/compare/")) return new Response(JSON.stringify({ ahead_by: 2 }));
    if (u.includes("/pulls?head=")) return new Response(JSON.stringify([]));
    return new Response(JSON.stringify({ message: "unexpected " + u }), { status: 500 });
  }) as any;
  try {
    const pr = await gh.ensureTaskPullRequest("F-SPEED", "feature/pist-abcdef", "APEX: pist", "abcdef123456");
    assert.deepEqual(pr, { repo: "FatihKoc81/F-SPEED", number: 7, url: "https://github.com/FatihKoc81/F-SPEED/pull/7", branch: "feature/pist-abcdef" });
    assert.equal(posted[0].head, "feature/pist-abcdef"); assert.equal(posted[0].base, "main");
    assert.equal(await gh.ensureTaskPullRequest("F-SPEED", "feature/yok", "x", "abcdef123456"), null);
  } finally { globalThis.fetch = realFetch; delete process.env.GITHUB_TOKEN; }

  // finishRepoTask stores the PR on the task so the owner's "birleştir" can merge it.
  const worker = await import("../src/worker.js");
  const id = worker.createTask("F-SPEED'e yeni bir pist ekle");
  const cp: any = { notes: "", transcript: [] };
  const rule = rl.repoRuleFor(id, "F-SPEED'e yeni bir pist ekle")!;
  const got = await worker.finishRepoTask(id, rule, "F-SPEED'e yeni bir pist ekle", cp, async (repo, branch) => ({ repo: `FatihKoc81/${repo}`, number: 3, url: "u", branch }));
  assert.equal(got!.branch, rule.branch);
  assert.equal(worker.getTask(id)!.pullRequests[0].number, 3);
  assert.match(worker.getTask(id)!.events.at(-1).detail, /birleştirme kararı sende/);
});

test("F-SPEED issue jobs: owner's labelled issues start one task each, label off, PR closes the issue", async () => {
  const ij = await import("../src/issuejobs.js");
  const worker = await import("../src/worker.js");
  const rl = await import("../src/repolanes.js");
  delete process.env.APEX_ISSUE_REPOS; delete process.env.APEX_ISSUE_DAILY_MAX; delete process.env.APEX_ISSUE_LABEL;
  const cfg = ij.issueConfig();
  assert.deepEqual(cfg.repos, ["F-SPEED"]); assert.equal(cfg.label, "apex"); assert.equal(cfg.dailyMax, 5);

  // listIssueJobs drops PRs and issues from other authors.
  process.env.GITHUB_TOKEN = "t";
  const gh = await import("../src/github.js");
  const realFetch = globalThis.fetch;
  globalThis.fetch = (async (url: any) => {
    assert.match(String(url), /repos\/FatihKoc81\/F-SPEED\/issues\?state=open&labels=apex/);
    return new Response(JSON.stringify([
      { number: 1, title: "a", body: "b", user: { login: "FatihKoc81" }, html_url: "u1" },
      { number: 2, title: "pr", user: { login: "FatihKoc81" }, pull_request: {} },
      { number: 3, title: "x", user: { login: "someone" } },
    ]));
  }) as any;
  try {
    const jobs = await gh.listIssueJobs("F-SPEED", "apex");
    assert.deepEqual(jobs.map(j => j.number), [1]);
  } finally { globalThis.fetch = realFetch; delete process.env.GITHUB_TOKEN; }

  // pollIssueJobs: label first, then task, then comment; daily cap holds the rest.
  const calls: string[] = [];
  const created: string[] = [];
  const job = (n: number) => ({ repo: "FatihKoc81/F-SPEED", number: n, title: `Garaj düzelt ${n}`, body: "Beyaz çizgi", author: "FatihKoc81", url: "" });
  process.env.APEX_ISSUE_DAILY_MAX = String(ij.issueJobsToday() + 2);
  const handledSet = new Set<string>(); const saved: string[][] = [];
  const ids = await ij.pollIssueJobs({
    list: async () => [job(11), job(12), job(13)],
    unlabel: async (_r, n) => { calls.push(`unlabel ${n}`); },
    comment: async (_r, n) => { calls.push(`comment ${n}`); },
    create: order => { created.push(order); return worker.createTask(order); },
    handled: async () => handledSet, saveHandled: async set => { saved.push([...set]); },
  });
  assert.equal(ids.length, 2);
  assert.deepEqual(calls, ["unlabel 11", "comment 11", "unlabel 12", "comment 12"]);
  assert.match(created[0], /F-SPEED deposu için GitHub issue #11 \(APEX-ISSUE FatihKoc81\/F-SPEED#11\)/);
  assert.equal(rl.repoRuleFor("abcdef", created[0])!.repo, "F-SPEED");
  assert.deepEqual(ij.issueRefFrom(created[0]), { repo: "FatihKoc81/F-SPEED", number: 11 });
  assert.deepEqual(saved.at(-1), ["fatihkoc81/f-speed#11", "fatihkoc81/f-speed#12"]);
  // Cap reached: nothing more today.
  assert.deepEqual(await ij.pollIssueJobs({ list: async () => [job(13)], unlabel: async () => {}, comment: async () => {}, create: () => "x", handled: async () => new Set(), saveHandled: async () => {} }), []);
  // No Issues permission (label stays): the record keeps it from running twice.
  process.env.APEX_ISSUE_DAILY_MAX = "100";
  const once: string[] = [];
  const deps2 = { list: async () => [job(21)], unlabel: async () => { throw new Error("Resource not accessible by personal access token"); }, comment: async () => { throw new Error("no"); },
    create: (o: string) => { once.push(o); return "t" + once.length; }, handled: async () => handledSet, saveHandled: async () => {} };
  assert.equal((await ij.pollIssueJobs(deps2)).length, 1);
  assert.equal((await ij.pollIssueJobs(deps2)).length, 0);
  assert.equal(once.length, 1);
  delete process.env.APEX_ISSUE_DAILY_MAX;

  // finishRepoTask passes the issue number (Closes #11) and comments the PR link on the issue.
  const id = ids[0];
  const rule = rl.repoRuleFor(id, created[0])!;
  let closes: number | undefined; const notes: string[] = [];
  const pr = await worker.finishRepoTask(id, rule, created[0], { notes: "", transcript: [] } as any,
    async (repo, branch, title, _t, issue) => { closes = issue; assert.doesNotMatch(title, /APEX-ISSUE/); return { repo: `FatihKoc81/${repo}`, number: 9, url: "https://github.com/FatihKoc81/F-SPEED/pull/9", branch }; },
    async (_r, n, body) => { notes.push(`${n}: ${body}`); });
  assert.equal(pr!.number, 9); assert.equal(closes, 11);
  assert.match(notes[0], /^11: PR hazır: https:\/\/github.com\/FatihKoc81\/F-SPEED\/pull\/9/);
});

// ---- Eklentiler (owner 2026-12-20) ------------------------------------------

test("Eklentiler: GitHub first; connect, coming-soon and the task prompt say what is really connected", async () => {
  const token = await enroll();
  let r = await fetch(`${base}/connectors`, { headers: { authorization: `Bearer ${token}` } });
  assert.equal(r.status, 200);
  let list = (await r.json()).connectors as any[];
  assert.equal(list[0].id, "github");
  assert.equal(list[0].state, "unavailable", "no OAuth app on the server yet");
  assert.ok(list[0].tools.includes("write_files"));
  assert.deepEqual(list.map(c => c.id), ["github", "gmail", "google_calendar", "google_drive", "web_search", "slack"]);
  assert.ok(list.every(c => c.state === "unavailable"), "no OAuth apps / search key on the server yet");
  r = await post("/connectors/github/connect", token, {});
  assert.equal(r.status, 503);
  r = await post("/connectors/gmail/connect", token, {});
  assert.equal(r.status, 503);
  assert.match((await r.json()).error, /GOOGLE_OAUTH_CLIENT_ID/);
  const { connectorsPrompt } = await import("../src/connectors.js");
  assert.match(connectorsPrompt(), /BAĞLI DEĞİL: GitHub, Gmail/);

  process.env.GITHUB_OAUTH_CLIENT_ID = "cid"; process.env.GITHUB_OAUTH_CLIENT_SECRET = "csecret";
  r = await post("/connectors/github/connect", token, {});
  assert.equal(r.status, 200);
  assert.match((await r.json()).url, /^https:\/\/github\.com\/login\/oauth\/authorize\?client_id=cid/);
  list = (await (await fetch(`${base}/connectors`, { headers: { authorization: `Bearer ${token}` } })).json()).connectors;
  assert.equal(list[0].state, "not_connected");

  process.env.GITHUB_TOKEN = "ghp_secretvalue";
  const text = await (await fetch(`${base}/connectors`, { headers: { authorization: `Bearer ${token}` } })).text();
  assert.ok(!text.includes("ghp_secretvalue"), "no token in the list");
  const gh = JSON.parse(text).connectors[0];
  assert.equal(gh.state, "connected");
  assert.equal(gh.canDisconnect, false, "a server key cannot be unlinked from the app");
  assert.match(connectorsPrompt(), /BAĞLI EKLENTİLER .*GitHub — araçlar: create_repo/);
});

test("removed models are not listed by GET /providers", async () => {
  const saved = process.env.APEX_ACTIVE_MODELS; process.env.APEX_ACTIVE_MODELS = "openai,kimi";
  try {
    const token = await enroll();
    const ids = ((await (await fetch(`${base}/providers`, { headers: { authorization: `Bearer ${token}` } })).json()) as any[]).map(p => p.provider);
    assert.deepEqual(ids.sort(), ["kimi", "openai"]);
  } finally { process.env.APEX_ACTIVE_MODELS = saved; }
});

test("Skiller: the list has no model instructions; a task skill runs as a task, a chat skill gets its rules", async () => {
  const token = await enroll();
  const body = await (await fetch(`${base}/skills`, { headers: { authorization: `Bearer ${token}` } })).json();
  const ids = body.skills.map((s: any) => s.id);
  assert.ok(ids.includes("apk") && ids.includes("yeni-uygulama") && ids.includes("ozetle"));
  assert.ok(body.skills.every((s: any) => !("instructions" in s) && s.prefill.startsWith("/")));
  const { isTaskOrder } = await import("../src/app.js");
  assert.equal(isTaskOrder("/apk ARENA"), true);
  assert.equal(isTaskOrder("/ozetle bu metni kısalt: ..."), false);
  assert.equal(isTaskOrder("/bilinmeyen bir şey"), false);
  process.env.OPENAI_API_KEY = "k";
  let system = "";
  llm.transport.call = async (_cfg, input) => { system = input.system; return { text: "Ana fikir.", model: "m" }; };
  const r = await post("/chat", token, { messages: [{ role: "user", content: "/ozetle Uzun bir metin." }] });
  assert.equal(r.status, 200);
  assert.match(system, /SKILL ozetle/);
});

test("Görsel skill draws on the free engine; picking DeepSeek Sansürsüz never opens the unfiltered picture path", async () => {
  process.env.OPENAI_API_KEY = "k"; process.env.LEBREL_API_KEY = "lk"; process.env.HERETIC_API_KEY = "hk";
  process.env.APEX_IMAGE_URL = "https://x--apex-image-imagegen-web.us-east.modal.run/";
  const token = await enroll();
  llm.transport.call = async () => ({ text: "a cat on a sofa", model: "m" });
  const realFetch = globalThis.fetch;
  const hits: string[] = [];
  globalThis.fetch = (async (url: any, init: any) => {
    const u = String(url);
    if (u.startsWith(base)) return realFetch(url, init);
    hits.push(u);
    if (u.startsWith("https://image.pollinations.ai/prompt/")) return new Response(new Uint8Array([0xff, 0xd8, 0xff, 1, 2]), { status: 200, headers: { "content-type": "image/jpeg" } });
    return new Response("no", { status: 500 });
  }) as any;
  try {
    const r1 = await post("/chat", token, { messages: [{ role: "user", content: "/gorsel koltukta bir kedi" }] });
    assert.equal(r1.status, 200);
    assert.equal((await r1.json()).provider, "pollinations");
    const r2 = await post("/chat", token, { provider: "lebrel", messages: [{ role: "user", content: "kedi resmi çiz" }] });
    assert.equal(r2.status, 200);
    assert.equal((await r2.json()).provider, "pollinations");
    assert.ok(!hits.some(h => h.includes("modal.run")), "no unfiltered SDXL call");
  } finally {
    globalThis.fetch = realFetch;
    delete process.env.LEBREL_API_KEY; delete process.env.HERETIC_API_KEY; delete process.env.APEX_IMAGE_URL;
  }
});

// ---- Eklentiler: Google, Slack, web search (owner 2026-12-20 "Bunlar niye bekliyor. Onları da aç.") -------------

test("Google link: connect URL asks offline access with the service's own scopes; the sealed blob round-trips in x-apex-links", async () => {
  const links = await import("../src/oauthLinks.js");
  process.env.GOOGLE_OAUTH_CLIENT_ID = "gid"; process.env.GOOGLE_OAUTH_CLIENT_SECRET = "gsecret";
  const token = await enroll();
  const r = await post("/connectors/gmail/connect", token, {});
  assert.equal(r.status, 200);
  const url = new URL((await r.json()).url);
  assert.equal(url.host, "accounts.google.com");
  assert.equal(url.searchParams.get("access_type"), "offline");
  assert.match(url.searchParams.get("scope")!, /gmail\.readonly/);
  assert.doesNotMatch(url.searchParams.get("scope")!, /calendar/);
  assert.equal(url.searchParams.get("redirect_uri"), "https://apex-oknl.onrender.com/auth/google/callback");

  const realFetch = globalThis.fetch;
  globalThis.fetch = (async (u: any, init: any) => {
    const s = String(u);
    if (s.startsWith(base)) return realFetch(u, init);
    if (s === "https://oauth2.googleapis.com/token") return new Response(JSON.stringify({ access_token: "ya29.secret", refresh_token: "1//refresh", expires_in: 3600 }), { status: 200 });
    if (s.startsWith("https://openidconnect.googleapis.com/")) return new Response(JSON.stringify({ email: "fatih@example.com" }), { status: 200 });
    return new Response("no", { status: 500 });
  }) as any;
  try {
    const cb = await realFetch(`${base}/auth/google/callback?code=c1&state=${encodeURIComponent(url.searchParams.get("state")!)}`);
    const html = await cb.text();
    assert.match(html, /Bağlandı/);
    assert.ok(!html.includes("ya29.secret") && !html.includes("1//refresh"), "tokens only inside the sealed blob");
    const blob = decodeURIComponent(html.match(/apex:\/\/link\?c=gmail&amp;t=([^"&]+)/)![1]);
    assert.equal(links.openLink(blob)!.link.refresh, "1//refresh");
    links.unlink("gmail");
    const header = Buffer.from(JSON.stringify({ gmail: blob })).toString("base64url");
    const list = await (await fetch(`${base}/connectors`, { headers: { authorization: `Bearer ${token}`, "x-apex-links": header } })).json();
    const gm = list.connectors.find((c: any) => c.id === "gmail");
    assert.equal(gm.state, "connected"); assert.equal(gm.account, "fatih@example.com");
    // The app stops sending it → disconnected.
    const after = await (await fetch(`${base}/connectors`, { headers: { authorization: `Bearer ${token}`, "x-apex-links": Buffer.from("{}").toString("base64url") } })).json();
    assert.equal(after.connectors.find((c: any) => c.id === "gmail").state, "not_connected");
  } finally { globalThis.fetch = realFetch; links.unlink("gmail"); }
});

test("a send is never done by the model: gmail_send becomes a pending action the owner confirms", async () => {
  const links = await import("../src/oauthLinks.js");
  const tools = await import("../src/connectorTools.js");
  links._setLinkForTest("gmail", { token: "tok", account: "f@x.com", expiresAt: Date.now() + 3600_000 });
  const realFetch = globalThis.fetch;
  const sent: any[] = [];
  globalThis.fetch = (async (u: any, init: any) => {
    const s = String(u);
    if (s.startsWith(base)) return realFetch(u, init);
    if (s.endsWith("/messages/send")) { sent.push(JSON.parse(init.body)); return new Response(JSON.stringify({ id: "m1" }), { status: 200 }); }
    return new Response("{}", { status: 404 });
  }) as any;
  try {
    const created: any[] = [];
    const out = JSON.parse(await tools.executeConnectorTool("gmail_send", { to: "ali@example.com", subject: "Toplantı", body: "Yarın 10'da." }, created));
    assert.equal(out.status, "pending_owner_confirmation");
    assert.equal(sent.length, 0, "nothing sent before the owner confirms");
    assert.equal(created[0].title, "E-posta gönder: ali@example.com");
    const token = await enroll();
    const pending = (await (await fetch(`${base}/actions`, { headers: { authorization: `Bearer ${token}` } })).json()).actions;
    assert.equal(pending.length, 1); assert.ok(!("args" in pending[0]));
    const c = await post(`/actions/${created[0].id}/confirm`, token, {});
    assert.equal(c.status, 200);
    assert.equal(sent.length, 1);
    assert.match(Buffer.from(sent[0].raw, "base64url").toString("utf8"), /To: ali@example.com[\s\S]*Yarın 10'da\./);
    assert.equal((await post(`/actions/${created[0].id}/confirm`, token, {})).status, 409, "confirming twice does not send twice");
  } finally { globalThis.fetch = realFetch; links._setLinkForTest("gmail", null); }
});

test("chat about mail uses the Gmail tools and reports the pending send", async () => {
  const links = await import("../src/oauthLinks.js");
  links._setLinkForTest("gmail", { token: "tok", account: "f@x.com", expiresAt: Date.now() + 3600_000 });
  process.env.OPENAI_API_KEY = "sk";
  const realFetch = globalThis.fetch;
  let round = 0;
  globalThis.fetch = (async (u: any, init: any) => {
    const s = String(u);
    if (s.startsWith(base)) return realFetch(u, init);
    if (s === "https://api.openai.com/v1/chat/completions") {
      const b = JSON.parse(init.body);
      assert.ok(b.tools.some((t: any) => t.function.name === "gmail_search"));
      round++;
      if (round === 1) return Response.json({ choices: [{ message: { role: "assistant", content: null, tool_calls: [{ id: "c1", type: "function", function: { name: "gmail_search", arguments: JSON.stringify({ query: "is:unread" }) } }] } }] });
      if (round === 2) return Response.json({ choices: [{ message: { role: "assistant", content: null, tool_calls: [{ id: "c2", type: "function", function: { name: "gmail_send", arguments: JSON.stringify({ to: "ali@example.com", subject: "Re", body: "Tamam" }) } }] } }] });
      return Response.json({ model: "gpt", choices: [{ message: { role: "assistant", content: "Ali'den 1 okunmamış posta var; cevabı onayına sundum." } }] });
    }
    if (s.includes("/gmail/v1/users/me/messages?")) return Response.json({ messages: [{ id: "a1" }] });
    if (s.includes("/gmail/v1/users/me/messages/a1")) return Response.json({ snippet: "Yarın?", payload: { headers: [{ name: "From", value: "Ali <ali@example.com>" }, { name: "Subject", value: "Toplantı" }] } });
    return new Response("{}", { status: 404 });
  }) as any;
  try {
    const token = await enroll();
    const r = await post("/chat", token, { messages: [{ role: "user", content: "Okunmamış maillerime bak, Ali'ye tamam diye cevap yaz" }] });
    const j = await r.json();
    assert.equal(r.status, 200);
    assert.match(j.reply, /onayına sundum/);
    assert.equal(j.pendingActions.length, 1);
    assert.equal(j.pendingActions[0].title, "E-posta gönder: ali@example.com");
  } finally { globalThis.fetch = realFetch; links._setLinkForTest("gmail", null); }
});

test("web search uses Tavily with the server key", async () => {
  const tools = await import("../src/connectorTools.js");
  process.env.TAVILY_API_KEY = "tvly-test";
  const realFetch = globalThis.fetch;
  let auth = "";
  globalThis.fetch = (async (u: any, init: any) => {
    assert.equal(String(u), "https://api.tavily.com/search");
    auth = init.headers.authorization;
    return Response.json({ answer: "Cevap", results: [{ title: "T", url: "https://a.example/x", content: "özet", score: 0.9 }] });
  }) as any;
  try {
    const out = JSON.parse(await tools.executeConnectorTool("web_search", { query: "bugün dolar" }));
    assert.equal(auth, "Bearer tvly-test");
    assert.equal(out.result.results[0].url, "https://a.example/x");
    assert.equal(tools.wantsConnectors("bugün dolar kaç tl"), true);
  } finally { globalThis.fetch = realFetch; }
});

test("a picked model that fails is not swapped silently; DeepSeek Low and Muse Max are sent", async () => {
  process.env.LEBREL_API_KEY = "lk"; process.env.OPENAI_API_KEY = "ok";
  const realFetch = globalThis.fetch;
  const bodies: Record<string, any> = {};
  globalThis.fetch = (async (u: any, init: any) => {
    const s = String(u);
    if (s.startsWith(base)) return realFetch(u, init);
    if (s.startsWith("https://attested.lebrel.ai/")) { bodies.lebrel = JSON.parse(init.body); return new Response(JSON.stringify({ error: { message: "insufficient prepaid credit" } }), { status: 402 }); }
    if (s.startsWith("https://api.openai.com/")) return Response.json({ model: "gpt-4.1-mini", choices: [{ message: { content: "Merhaba!" } }] });
    return new Response("{}", { status: 404 });
  }) as any;
  try {
    const token = await enroll();
    const j = await (await post("/chat", token, { provider: "lebrel", messages: [{ role: "user", content: "Selam" }] })).json();
    assert.equal(j.provider, "openai");
    assert.match(j.reply, /^_DeepSeek V4\.1 Sansürsüz şu an cevap veremedi \(bakiyesi yok; ücretsiz olarak yalnız 18:00–22:00 arası cevap veriyor\)\. Bu cevabı OpenAI \/ ChatGPT verdi\._/);
    assert.equal(bodies.lebrel.reasoning_effort, "low");
  } finally { globalThis.fetch = realFetch; delete process.env.LEBREL_API_KEY; }
  assert.deepEqual(llm.openAIBody("muse_ember", "meta/muse-ember-1.1:free", [], 2048, "https://openrouter.ai/api/v1").reasoning, { effort: "max" });
  assert.ok((llm.openAIBody("muse_ember", "m", [], 2048, "https://openrouter.ai/api/v1").max_tokens as number) >= 32768);
  assert.equal(llm.openAIBody("deepseek_v41", "deepseek-v4.1-flash", [], 16, "https://evren-llmapi.ssyz.org.tr/v1").reasoning_effort, "low");
  const ds = llm.openAIBody("deepseek_v41", "deepseek-flash", [], 16, "https://api.deepseek.com/v1");
  assert.equal(ds.reasoning_effort, "low"); assert.deepEqual(ds.thinking, { type: "enabled" });
  assert.deepEqual(llm.openAIBody("deepseek_v41", "deepseek/deepseek-v4.1-flash", [], 16, "https://openrouter.ai/api/v1").reasoning, { effort: "low" });
});

test("a gateway that rejects the effort setting gets the request again without it, and the status says so", async () => {
  process.env.EVREN_API_KEY = "ek";
  const realFetch = globalThis.fetch;
  const sent: any[] = [];
  globalThis.fetch = (async (_u: any, init: any) => {
    const b = JSON.parse(init.body); sent.push(b);
    if (b.reasoning_effort) return new Response(JSON.stringify({ error: { message: "Unrecognized request argument: reasoning_effort" } }), { status: 400 });
    return Response.json({ model: "deepseek-v4.1-flash", choices: [{ message: { content: "Tamam" } }] });
  }) as any;
  try {
    const r = await llm.chat({ messages: [{ role: "user", content: "Selam" }], provider: "deepseek_v41", strict: true });
    assert.equal(r.reply, "Tamam");
    assert.equal(sent.length, 2); assert.equal(sent[1].reasoning_effort, undefined);
    assert.deepEqual(llm.effortStatus("deepseek_v41", "https://evren-llmapi.ssyz.org.tr/v1"), { effort: "low", effortApplied: false });
  } finally { globalThis.fetch = realFetch; }
});
