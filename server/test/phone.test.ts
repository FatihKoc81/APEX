// Phone management through the Termux bridge. GitHub is mocked through globalThis.fetch; nothing leaves the machine.
import { test, before, after, beforeEach } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
process.env.PHONE_WAIT_MS = "3000";
delete process.env.PHONE_BRIDGE_TOKEN;

const { createApp } = await import("../src/app.js");
const { phoneOrder, formatPhoneReply, runPhoneTask, executePhoneTool } = await import("../src/phone.js");

const realFetch = globalThis.fetch;
let server: Server, base = "", token = "";
type Call = { url: string; method: string; body: any };
let calls: Call[] = [];
let github: (c: Call) => Response;
const json = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "content-type": "application/json" } });
const b64 = (o: unknown) => Buffer.from(JSON.stringify(o)).toString("base64");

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
beforeEach(() => { calls = []; process.env.GITHUB_TOKEN = "ghp_test"; process.env.PHONE_BRIDGE_ENABLED = "true"; github = () => json({}, 404); });
const api = (path: string, init: RequestInit = {}) => realFetch(`${base}${path}`, { ...init, headers: { "content-type": "application/json", authorization: `Bearer ${token}`, ...(init.headers || {}) } });

/** Bridge simulation: the queued task gets an answer on the next read of results/<id>.json. */
function bridge(answer: (task: any) => any, ok = true) {
  let task: any = null;
  github = c => {
    if (c.url.includes("/contents/queue/task.json") && c.method === "PUT") { task = JSON.parse(Buffer.from(c.body.content, "base64").toString()); return json({ content: {} }, 201); }
    if (c.url.includes("/contents/queue/task.json")) return json({}, 404);
    const m = c.url.match(/\/contents\/results\/(apex-[^.]+)\.json/);
    if (m && task && task.id === m[1]) return json({ content: b64({ id: task.id, ok, result: answer(task) }) });
    return json({}, 404);
  };
}

test("phoneOrder maps Turkish orders to allow-listed actions", () => {
  assert.deepEqual(phoneOrder("Telefonun pil durumu nasıl?"), { action: "device_status" });
  assert.deepEqual(phoneOrder("telefon servislerini yeniden başlat"), { action: "restart_services" });
  assert.deepEqual(phoneOrder("Telefonda FreeLLMAPI çalışıyor mu"), { action: "services_status" });
  assert.deepEqual(phoneOrder("telefonda F-TRADE testlerini çalıştır"), { action: "run_tests", workspace: "F-TRADE" });
  assert.deepEqual(phoneOrder("telefon köprüsünü güncelle"), { action: "update_bridge" });
  assert.equal(phoneOrder("Samsung telefonun yönetim emrini ver"), "help");
  assert.equal(phoneOrder("telefon jokeri oyununu düzelt"), null);
  assert.equal(phoneOrder("bir araba çiz"), null);
});

test("/chat runs a phone order through the bridge and formats the answer", async () => {
  bridge(t => (assert.equal(t.action, "device_status"), { model: "SM-A528B", android: "14", battery: { percentage: 81, status: "CHARGING", temperature: 31.2 }, uptime_hours: 5.5, memory_mb: { MemTotal: 5600, MemAvailable: 2100 }, storage_gb: { total: 115, free: 40 } }));
  const r = await api("/chat", { method: "POST", body: JSON.stringify({ messages: [{ role: "user", content: "telefon durumu" }] }) });
  assert.equal(r.status, 200);
  const d = await r.json();
  assert.equal(d.provider, "telefon");
  assert.match(d.reply, /SM-A528B/); assert.match(d.reply, /%81/); assert.match(d.reply, /şarj oluyor/);
  const put = calls.find(c => c.method === "PUT")!;
  assert.match(put.url, /repos\/FatihKoc81\/-TERMUX-COMMAND-BRIDGE\/contents\/queue\/task\.json$/);
  const task = JSON.parse(Buffer.from(put.body.content, "base64").toString());
  assert.deepEqual(Object.keys(task).sort(), ["action", "id"]);   // no shell strings, only the action
});

test("busy queue and silent phone give Turkish answers", async () => {
  github = c => c.url.includes("/contents/queue/task.json") ? json({ content: b64({ id: "x" }) }) : json({}, 404);
  const r = await api("/phone", { method: "POST", body: JSON.stringify({ action: "device_status" }) });
  assert.equal(r.status, 409); assert.equal((await r.json()).code, "phone_busy");
  github = c => c.method === "PUT" ? json({ content: {} }, 201) : json({}, 404);
  const { result } = await runPhoneTask({ action: "services_status" }, 30, 10);
  assert.equal(result, null);
  assert.match(formatPhoneReply({ action: "services_status" }, null), /kur\.sh/);
  assert.match(formatPhoneReply({ action: "restart_services" }, { id: "x", ok: false, result: { error: "Unsupported action" } }), /eski sürüm/);
});

test("POST /phone validates and GET /phone/:id reads the result", async () => {
  for (const bad of [{ action: "rm_rf" }, { action: "list_files", workspace: "Belgeler" }, { action: "device_status", cmd: "ls" }]) {
    const r = await api("/phone", { method: "POST", body: JSON.stringify(bad) });
    assert.equal(r.status, 400);
  }
  bridge(() => ({ freellmapi: { ok: true }, tunnel_running: true }));
  const r = await api("/phone", { method: "POST", body: JSON.stringify({ action: "services_status" }) });
  assert.equal(r.status, 202);
  const { id } = await r.json();
  const s = await (await api(`/phone/${id}`)).json();
  assert.equal(s.status, "done"); assert.equal(s.result.tunnel_running, true);
  assert.equal((await api("/phone/../../etc")).status, 404);
  assert.equal((await api("/phone/bad-id")).status, 400);
});

test("phone_command executor tool returns the phone's JSON", async () => {
  bridge(t => ({ returncode: 0, stdout: `ok ${t.workspace}` }));
  const out = JSON.parse(await executePhoneTool({ action: "git_status", workspace: "F-TRADE" }));
  assert.equal(out.ok, true); assert.equal(out.result.stdout, "ok F-TRADE");
});

test("owner's typed Termux command runs verbatim; the AI executor cannot send shell", async () => {
  assert.deepEqual(phoneOrder("telefonda çalıştır: ls -la ~/storage"), { action: "shell", command: "ls -la ~/storage", timeout: 600 });
  assert.deepEqual(phoneOrder("$ pkg upgrade -y"), { action: "shell", command: "pkg upgrade -y", timeout: 600 });
  assert.equal(phoneOrder("telefon son sonuç"), "latest");
  let sent: any = null;
  bridge(t => { sent = t; return { returncode: 0, stdout: "merhaba\n", stderr: "" }; });
  const r = await api("/chat", { method: "POST", body: JSON.stringify({ messages: [{ role: "user", content: "termux: echo merhaba" }] }) });
  const d = await r.json();
  assert.equal(sent.command, "echo merhaba"); assert.equal(sent.timeout, "600");
  assert.match(d.reply, /çıkış kodu 0/); assert.match(d.reply, /merhaba/);
  await assert.rejects(executePhoneTool({ action: "shell", command: "rm -rf ~" }), /sahibin/);
  assert.equal((await api("/phone", { method: "POST", body: JSON.stringify({ action: "shell" }) })).status, 400);
});

test("bridge is off by default after Termux was removed", async () => {
  delete process.env.PHONE_BRIDGE_ENABLED;
  const r = await api("/chat", { method: "POST", body: JSON.stringify({ messages: [{ role: "user", content: "telefon durumu" }] }) });
  assert.match((await r.json()).reply, /Termux kaldırıldı/);
  assert.equal(calls.length, 0);
});
