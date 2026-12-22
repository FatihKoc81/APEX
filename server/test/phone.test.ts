// Regression: the retired bridge stays unavailable, even with the historical enable flag.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
process.env.PHONE_BRIDGE_ENABLED = "true";
process.env.DEEPSEEK_API_KEY = "synthetic-test-key";
process.env.APEX_ACTIVE_MODELS = "all";

const { createApp } = await import("../src/app.js");

const originalFetch = globalThis.fetch;
let server: Server, base: string, token: string;
const networkCalls: string[] = [];
const json = (body: unknown) => new Response(JSON.stringify(body), { headers: { "content-type": "application/json" } });

before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  globalThis.fetch = (async (input: URL | string | Request) => {
    const url = String(input instanceof Request ? input.url : input);
    networkCalls.push(url);
    if (url === "https://api.deepseek.com/v1/chat/completions")
      return json({ choices: [{ message: { content: "Test yanıtı." } }] });
    throw new Error("Unexpected external call in test");
  }) as typeof fetch;
  const response = await originalFetch(`${base}/auth/enroll`, {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "regression" }),
  });
  token = (await response.json()).token;
  assert.ok(token);
});
after(() => { globalThis.fetch = originalFetch; server?.close(); });
const api = (path: string, init: RequestInit = {}) => originalFetch(`${base}${path}`, {
  ...init, headers: { "content-type": "application/json", authorization: `Bearer ${token}` },
});

test("legacy bridge HTTP entry points are always gone and never contact GitHub", async () => {
  for (const [path, method] of [["/phone","POST"], ["/phone/latest","GET"], ["/phone/old-id","GET"]]) {
    const response = await api(path, { method, ...(method === "POST" ? { body: JSON.stringify({ action: "device_status" }) } : {}) });
    assert.equal(response.status, 404);
    assert.equal((await response.json()).code, "not_found");
  }
  assert.deepEqual(networkCalls, []);
});

test("ordinary chat and former bridge text use normal chat, not the retired bridge", async () => {
  for (const content of ["Merhaba", "telefon durumu"]) {
    const response = await api("/chat", { method: "POST",
      body: JSON.stringify({ provider: "deepseek", messages: [{ role: "user", content }] }),
    });
    assert.equal(response.status, 200);
    const body = await response.json();
    assert.equal(body.provider, "deepseek");
    assert.equal(body.reply, "Test yanıtı.");
  }
  assert.deepEqual(networkCalls, Array(2).fill("https://api.deepseek.com/v1/chat/completions"));
});
