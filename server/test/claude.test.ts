// Claude Code jobs ordered from the app. GitHub is mocked through globalThis.fetch.
import { test, before, after, beforeEach } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
process.env.APEX_CLAUDE_RATE_PER_HOUR = "1000";
delete process.env.GITHUB_TOKEN;
delete process.env.DUB_GITHUB_TOKEN;

const { createApp } = await import("../src/app.js");
const { parseClaudeOrder, parseClaudeStatusQuery } = await import("../src/claudeCode.js");

const realFetch = globalThis.fetch;
let server: Server, base = "", token = "";
type Call = { url: string; method: string; body: any };
let calls: Call[] = [];
let github: (c: Call) => Response;

before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = String(input instanceof Request ? input.url : input);
    if (!url.startsWith("https://api.github.com/")) return realFetch(input, init);
    const c = { url, method: init.method || "GET", body: init.body ? JSON.parse(init.body) : undefined };
    calls.push(c);
    return github(c);
  }) as typeof fetch;
  const r = await realFetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "t" }) });
  token = (await r.json()).token;
});
after(() => { globalThis.fetch = realFetch; server.close(); });
beforeEach(() => { calls = []; process.env.DUB_GITHUB_TOKEN = "ghp_test"; github = () => new Response(null, { status: 204 }); });

const json = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "content-type": "application/json" } });
const api = (path: string, init: RequestInit = {}) => realFetch(`${base}${path}`, { ...init, headers: { "content-type": "application/json", authorization: `Bearer ${token}`, ...(init.headers || {}) } });
const chatMsg = (content: string) => api("/chat", { method: "POST", body: JSON.stringify({ messages: [{ role: "user", content }] }) });

test("parseClaudeOrder finds the repo and the task", () => {
  assert.deepEqual(parseClaudeOrder("Claude, ARENA deposunda giriş ekranını düzelt"), { repo: "ARENA", prompt: "ARENA deposunda giriş ekranını düzelt" });
  assert.deepEqual(parseClaudeOrder("/claude F-SPEED: menüye ses ayarı ekle"), { repo: "F-SPEED", prompt: "menüye ses ayarı ekle" });
  assert.equal(parseClaudeOrder("claude code RESET-NIGHT projesinde düşman yapay zekasını iyileştir")?.repo, "RESET-NIGHT");
  assert.equal(parseClaudeOrder("Claude kendini güncelle: sohbet akışı ekle")?.repo, "APEX");
  assert.equal(parseClaudeOrder("Claude, README'yi düzelt")?.repo, "APEX");
  assert.equal(parseClaudeOrder("Claude nedir?"), null);
  assert.equal(parseClaudeOrder("Claudette ile konuş"), null);
  assert.equal(parseClaudeOrder("bana claude hakkında bilgi ver"), null);
  assert.equal(parseClaudeStatusQuery("claude durum 0123456789ab"), "0123456789ab");
});

test("/chat dispatches claude-task.yml for a Claude order", async () => {
  const r = await chatMsg("Claude, ARENA deposunda giriş ekranını düzelt");
  assert.equal(r.status, 200);
  const b = await r.json();
  assert.equal(b.provider, "claude-code");
  assert.match(b.claudeJobId, /^[a-f0-9]{12}$/);
  assert.match(b.reply, /ARENA/);
  assert.equal(calls.length, 1);
  assert.match(calls[0].url, /repos\/FatihKoc81\/APEX\/actions\/workflows\/claude-task\.yml\/dispatches$/);
  assert.equal(calls[0].body.inputs.repo, "ARENA");
  assert.equal(calls[0].body.inputs.job_id, b.claudeJobId);
  assert.match(calls[0].body.inputs.prompt, /giriş ekranını düzelt/);
});

test("POST /claude validates, dispatches, and reports a missing token", async () => {
  assert.equal((await api("/claude", { method: "POST", body: JSON.stringify({ repo: "../x", prompt: "yap bunu" }) })).status, 400);
  const ok = await api("/claude", { method: "POST", body: JSON.stringify({ repo: "F-SPEED", prompt: "menüye ses ekle" }) });
  assert.equal(ok.status, 202);
  assert.equal((await ok.json()).repo, "F-SPEED");
  delete process.env.DUB_GITHUB_TOKEN;
  const no = await api("/claude", { method: "POST", body: JSON.stringify({ repo: "F-SPEED", prompt: "menüye ses ekle" }) });
  assert.equal(no.status, 503);
  assert.equal((await no.json()).code, "claude_not_configured");
});

test("GET /claude/:id returns the PR when the run is done", async () => {
  const id = "0123456789ab";
  github = c => {
    if (c.url.includes("/actions/workflows/claude-task.yml/runs")) return json({ workflow_runs: [{ id: 7, display_title: `Claude ${id} ARENA`, status: "completed", conclusion: "success", html_url: "https://github.com/run/7" }] });
    if (c.url.includes("/repos/FatihKoc81/ARENA/pulls")) { assert.match(decodeURIComponent(c.url), new RegExp(`FatihKoc81:claude/${id}`)); return json([{ html_url: "https://github.com/FatihKoc81/ARENA/pull/9" }]); }
    return json({}, 404);
  };
  const b = await (await api(`/claude/${id}`)).json();
  assert.equal(b.status, "done");
  assert.equal(b.repo, "ARENA");
  assert.equal(b.pullRequest, "https://github.com/FatihKoc81/ARENA/pull/9");
  const chat = await (await chatMsg(`claude durum ${id}`)).json();
  assert.match(chat.reply, /pull\/9/);
  assert.equal((await api("/claude/xyz")).status, 400);
});
