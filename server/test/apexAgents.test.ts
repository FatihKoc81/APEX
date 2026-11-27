// The `apex` CLI that Claude Code (claude-task.yml) uses to hand work to APEX's free managers.
// Providers are mocked through globalThis.fetch; nothing leaves the machine.
import { test, beforeEach, after } from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

// @ts-ignore — plain ES module without types
const agents: any = await import("../../.github/claude/apex-agents.mjs");

const realFetch = globalThis.fetch;
let calls: { url: string; body: any; auth: string | null }[] = [];
let reply: (url: string) => Response;
const json = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "content-type": "application/json" } });
const KEYS = ["GROQ_API_KEY", "GEMINI_API_KEY", "OPENROUTER_API_KEY", "EVREN_API_KEY", "OPENAI_API_KEY"];

beforeEach(() => {
  calls = [];
  for (const k of KEYS) process.env[k] = `test-${k}`;
  process.env.APEX_LEDGER = join(mkdtempSync(join(tmpdir(), "apex-")), "ledger.jsonl");
  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = String(input);
    calls.push({ url, body: JSON.parse(init.body), auth: new Headers(init.headers).get("authorization") });
    return reply(url);
  }) as typeof fetch;
});
after(() => { globalThis.fetch = realFetch; });

test("roles come from hierarchy.ts", () => {
  const roles = agents.loadRoles();
  assert.ok(roles.find((r: any) => r.id === "yazilim" && r.providers.includes("groq")));
  assert.ok(roles.find((r: any) => r.id === "kalite"));
  assert.deepEqual(agents.laneOrder(roles.find((r: any) => r.id === "sistem")).slice(0, 2), ["openrouter", "groq"]);
});

test("ask falls through free lanes and never touches OpenAI", async () => {
  reply = url => url.includes("groq") ? json({ error: "rate" }, 429) : url.includes("generativelanguage") ? json({ choices: [{ message: { content: "" } }] })
    : json({ model: "free-x", choices: [{ message: { content: "tamam" } }], usage: { total_tokens: 12 } });
  const out = await agents.ask({ roleId: "yazilim", prompt: "bir fonksiyon yaz" });
  assert.equal(out.ok, true);
  assert.equal(out.provider, "openrouter");
  assert.equal(out.text, "tamam");
  assert.deepEqual(calls.map(c => new URL(c.url).host), ["api.groq.com", "generativelanguage.googleapis.com", "openrouter.ai"]);
  assert.match(calls[0].body.messages[0].content, /Yazılım Müdürü/);
  assert.equal(calls[0].auth, "Bearer test-GROQ_API_KEY");
  const rows = readFileSync(process.env.APEX_LEDGER!, "utf8").trim().split("\n").map(l => JSON.parse(l));
  assert.equal(rows.length, 3);
  assert.ok(!JSON.stringify(rows).includes("test-"), "ledger never holds keys");
  assert.match(agents.summarizeLedger(), /openrouter ×1.*başarısız deneme 2.*ücretli \(OpenAI\) çağrı 0/);
});

test("lane openai is the only paid path and is counted", async () => {
  reply = () => json({ model: "gpt-4.1-mini", choices: [{ message: { content: "çözüm" } }], usage: { total_tokens: 99 } });
  const out = await agents.ask({ roleId: "gpt", lane: "openai", prompt: "zor iş" });
  assert.equal(out.provider, "openai");
  assert.deepEqual(calls.map(c => new URL(c.url).host), ["api.openai.com"]);
  assert.match(agents.summarizeLedger(), /ücretli \(OpenAI\) çağrı 1 \(99 token\)/);
});

test("lanes without a key are skipped; all failing reports why", async () => {
  for (const k of KEYS) delete process.env[k];
  process.env.GEMINI_API_KEY = "g";
  reply = () => json({}, 503);
  const out = await agents.ask({ roleId: "yazilim", prompt: "x" });
  assert.equal(out.ok, false);
  assert.equal(calls.length, 1);
  assert.ok(out.tried.some((t: string) => /groq: anahtar yok/.test(t)) && out.tried.some((t: string) => /gemini: HTTP 503/.test(t)));
});

test("code refuses paid models", () => {
  assert.equal(agents.code("x", { model: "openai/gpt-5" }).ok, false);
});
