// Video routes (formerly NEXORA). GitHub is mocked through globalThis.fetch; nothing leaves the machine.
import { test, before, after, beforeEach } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";
import { crc32, deflateRawSync } from "node:zlib";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
process.env.APEX_VIDEO_RATE_PER_HOUR = "1000";
delete process.env.GITHUB_TOKEN;
delete process.env.DUB_GITHUB_TOKEN;

const { createApp } = await import("../src/app.js");

const realFetch = globalThis.fetch;
let server: Server, base = "", token = "";
type Call = { url: string; method: string; auth: string | null; body: any };
let calls: Call[] = [];
let github: (c: Call) => Response;

before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = String(input instanceof Request ? input.url : input);
    if (!url.startsWith("https://api.github.com/")) return realFetch(input, init);
    const c = { url, method: init.method || "GET", auth: new Headers(init.headers).get("authorization"), body: init.body ? JSON.parse(init.body) : undefined };
    calls.push(c);
    return github(c);
  }) as typeof fetch;
  const r = await realFetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "t" }) });
  token = (await r.json()).token;
});
after(() => { globalThis.fetch = realFetch; server.close(); });
beforeEach(() => { calls = []; process.env.DUB_GITHUB_TOKEN = "ghp_test"; github = () => new Response("{}", { status: 404 }); });

const json = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "content-type": "application/json" } });
const api = (path: string, init: RequestInit = {}) => realFetch(`${base}${path}`, { ...init, headers: { "content-type": "application/json", authorization: `Bearer ${token}`, ...(init.headers || {}) } });
const good = { prompt: "Kapadokya balonları", aspect: "16:9", durationSeconds: 90, voice: "kadın" };

function zipOf(name: string, data: Buffer, deflate: boolean): Buffer {
  const comp = deflate ? deflateRawSync(data) : data, n = Buffer.from(name), crc = crc32(data);
  const local = Buffer.alloc(30); local.writeUInt32LE(0x04034b50, 0); local.writeUInt16LE(deflate ? 8 : 0, 8);
  local.writeUInt32LE(crc, 14); local.writeUInt32LE(comp.length, 18); local.writeUInt32LE(data.length, 22); local.writeUInt16LE(n.length, 26);
  const cen = Buffer.alloc(46); cen.writeUInt32LE(0x02014b50, 0); cen.writeUInt16LE(deflate ? 8 : 0, 10);
  cen.writeUInt32LE(crc, 16); cen.writeUInt32LE(comp.length, 20); cen.writeUInt32LE(data.length, 24); cen.writeUInt16LE(n.length, 28); cen.writeUInt32LE(0, 42);
  const cdStart = 30 + n.length + comp.length, cdLen = 46 + n.length;
  const end = Buffer.alloc(22); end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(1, 8); end.writeUInt16LE(1, 10); end.writeUInt32LE(cdLen, 12); end.writeUInt32LE(cdStart, 16);
  return Buffer.concat([local, n, comp, cen, n, end]);
}


test("POST /video requires a device and validates the options", async () => {
  assert.equal((await realFetch(`${base}/video`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(good) })).status, 401);
  for (const bad of [{ aspect: "4:3" }, { durationSeconds: 5 }, { durationSeconds: 999 }, { voice: "robot" }, { prompt: "x".repeat(1501) }]) {
    const r = await api("/video", { method: "POST", body: JSON.stringify({ ...good, ...bad }) });
    assert.equal(r.status, 400); assert.equal((await r.json()).code, "invalid_request");
  }
  assert.equal(calls.length, 0);
});

test("POST /video dispatches generate-video.yml with a job id", async () => {
  github = () => new Response(null, { status: 204 });
  let r = await api("/video", { method: "POST", body: JSON.stringify(good) });
  assert.equal(r.status, 202);
  const { id } = await r.json();
  assert.match(id, /^[a-f0-9]{12}$/);
  assert.equal(calls[0].url, "https://api.github.com/repos/FatihKoc81/APEX/actions/workflows/generate-video.yml/dispatches");
  assert.equal(calls[0].auth, "Bearer ghp_test");
  assert.deepEqual(calls[0].body, { ref: "main", inputs: { job_id: id, prompt: good.prompt, aspect: "16:9", duration: "90", voice: "kadın" } });
  r = await api("/video", { method: "POST", body: "{}" });
  assert.equal(r.status, 202);
  assert.deepEqual(calls[1].body.inputs, { job_id: (await r.json()).id, prompt: "", aspect: "9:16", duration: "60", voice: "erkek" });
});

test("POST /video sends the owner's voice sample for voice benim", async () => {
  github = () => new Response(null, { status: 204 });
  const sample = `https://apex-oknl.onrender.com/dub/source/${"c".repeat(32)}.mp4`;
  let r = await api("/video", { method: "POST", body: JSON.stringify({ ...good, voice: "benim" }) });
  assert.equal(r.status, 400); assert.equal((await r.json()).code, "voice_sample_required");
  r = await api("/video", { method: "POST", body: JSON.stringify({ ...good, voice: "benim", voiceSampleUrl: "https://evil.example/x.mp3" }) });
  assert.equal(r.status, 400);
  assert.equal(calls.length, 0);
  r = await api("/video", { method: "POST", body: JSON.stringify({ ...good, voice: "benim", voiceSampleUrl: sample }) });
  assert.equal(r.status, 202);
  assert.equal(calls[0].body.inputs.voice, "benim");
  assert.equal(calls[0].body.inputs.voice_sample, sample);
  r = await api("/video", { method: "POST", body: JSON.stringify({ ...good, voiceSampleUrl: sample }) });
  assert.equal(calls[1].body.inputs.voice_sample, undefined);
});

test("POST /video explains a missing workflow and token", async () => {
  github = () => json({ message: "Not Found" }, 404);
  let r = await api("/video", { method: "POST", body: JSON.stringify(good) });
  assert.equal(r.status, 502);
  assert.match((await r.json()).error, /generate-video\.yml/);
  delete process.env.DUB_GITHUB_TOKEN;
  r = await api("/video", { method: "POST", body: JSON.stringify(good) });
  assert.equal(r.status, 503);
});

const ID = "0123456789ab";
function runs(run: any) {
  return (c: Call) => {
    if (c.url.includes("/actions/workflows/generate-video.yml/runs")) return json({ workflow_runs: [{ id: 1, display_title: "Video ffffffffffff", status: "completed", conclusion: "success" }, ...(run ? [{ id: 7, display_title: `Video ${ID}`, html_url: "https://github.com/run/7", ...run }] : [])] });
    if (c.url.endsWith("/actions/runs/7/jobs")) return json({ jobs: [{ steps: [{ name: "Generate video", status: "in_progress" }] }] });
    if (c.url.includes("/actions/runs/7/artifacts")) return json({ artifacts: [{ id: 99, name: `video-${ID}`, expired: false, size_in_bytes: 500 }] });
    if (c.url.endsWith("/actions/artifacts/99/zip")) return new Response(zipOf("video.mp4", Buffer.from("MP4DATA"), true));
    return json({}, 404);
  };
}

test("GET /video/:id maps workflow runs to job states", async () => {
  const cases: [any, string][] = [
    [null, "pending"], [{ status: "queued" }, "queued"], [{ status: "in_progress" }, "running"],
    [{ status: "completed", conclusion: "failure" }, "failed"], [{ status: "completed", conclusion: "success" }, "done"],
  ];
  for (const [run, expected] of cases) {
    github = runs(run);
    const r = await api(`/video/${ID}`);
    assert.equal(r.status, 200);
    const body = await r.json();
    assert.equal(body.status, expected);
    if (expected === "running") assert.equal(body.step, "Generate video");
    if (expected === "done") assert.equal(body.videoReady, true);
  }
  assert.equal((await api("/video/../etc")).status, 404);
  assert.equal((await api("/video/ZZZ")).status, 400);
});

test("GET /video/:id/file streams the MP4 out of the artifact", async () => {
  github = runs({ status: "completed", conclusion: "success" });
  let r = await api(`/video/${ID}/file`);
  assert.equal(r.status, 200);
  assert.equal(r.headers.get("content-type"), "video/mp4");
  assert.equal(Buffer.from(await r.arrayBuffer()).toString(), "MP4DATA");
  github = runs({ status: "in_progress" });
  r = await api(`/video/${ID}/file`);
  assert.equal(r.status, 409); assert.equal((await r.json()).code, "video_not_ready");
});

test("POST /video sends publish only when the owner asks for it", async () => {
  github = () => new Response(null, { status: 204 });
  const r = await api("/video", { method: "POST", body: JSON.stringify({ ...good, publish: true }) });
  assert.equal(r.status, 202);
  assert.equal(calls[0].body.inputs.publish, "true");
  assert.equal((await api("/video", { method: "POST", body: JSON.stringify({ ...good, publish: "evet" }) })).status, 400);
});

test("POST /video sends style only when given and checks it", async () => {
  github = () => new Response(null, { status: 204 });
  const r = await api("/video", { method: "POST", body: JSON.stringify({ ...good, style: "explainer" }) });
  assert.equal(r.status, 202);
  assert.equal(calls[0].body.inputs.style, "explainer");
  await api("/video", { method: "POST", body: JSON.stringify(good) });
  assert.equal("style" in calls[1].body.inputs, false);
  assert.equal((await api("/video", { method: "POST", body: JSON.stringify({ ...good, style: "pixar" }) })).status, 400);
  assert.equal((await api("/video", { method: "POST", body: JSON.stringify({ ...good, style: "kinetic" }) })).status, 202);
});

test("a run where only the upload step failed still hands out the video", async () => {
  github = (c: Call) => {
    if (c.url.endsWith("/actions/runs/7/jobs")) return json({ jobs: [{ steps: [{ name: "Generate video", conclusion: "success" }, { name: "Yayınla (TikTok, Reels, Shorts)", conclusion: "failure" }] }] });
    return runs({ status: "completed", conclusion: "failure" })(c);
  };
  let r = await api(`/video/${ID}`);
  const body = await r.json();
  assert.equal(body.status, "done"); assert.equal(body.publishFailed, true); assert.equal(body.videoReady, true);
  r = await api(`/video/${ID}/file`);
  assert.equal(r.status, 200);
  assert.equal(Buffer.from(await r.arrayBuffer()).toString(), "MP4DATA");
});

test("autopilot is on by default, switches via the AUTOPILOT_ON variable and the workflow", async () => {
  let state = "active"; let variable: string | undefined;
  const seen: string[] = [];
  github = (c: Call) => {
    seen.push(`${c.method || "GET"} ${c.url.replace(/^.*\/repos\/[^/]+\/[^/]+\//, "")}`);
    if (c.url.endsWith("/actions/workflows/autopilot.yml")) return json({ state });
    if (c.url.includes("/actions/workflows/autopilot.yml/runs")) return json({ workflow_runs: [
      { display_title: "Otomatik video (kapalı)", status: "completed", conclusion: "success", created_at: "2026-11-26T13:17:00Z", html_url: "https://github.com/r/0" },
      { display_title: "Otomatik video", status: "completed", conclusion: "success", run_started_at: "2026-11-26T12:17:00Z", html_url: "https://github.com/r/1" },
      { display_title: "Otomatik video", status: "completed", conclusion: "failure", created_at: "2026-11-26T11:17:00Z", html_url: "https://github.com/r/2" },
    ] });
    if (c.url.endsWith("/actions/variables/AUTOPILOT_ON")) {
      if (c.method === "PATCH") { if (variable === undefined) return json({}, 404); variable = c.body.value; return new Response(null, { status: 204 }); }
      return variable === undefined ? json({ message: "Not Found" }, 404) : json({ name: "AUTOPILOT_ON", value: variable });
    }
    if (c.method === "POST" && c.url.endsWith("/actions/variables")) { variable = c.body.value; return new Response(null, { status: 201 }); }
    if (c.method === "PUT" && c.url.endsWith("/autopilot.yml/enable")) { state = "active"; return new Response(null, { status: 204 }); }
    if (c.method === "PUT" && c.url.endsWith("/autopilot.yml/disable")) { state = "disabled_manually"; return new Response(null, { status: 204 }); }
    return json({}, 404);
  };
  assert.equal((await realFetch(`${base}/video/autopilot`)).status, 401);
  // A freshly merged workflow is active and, without the variable, the autopilot is on.
  let body = await (await api("/video/autopilot")).json();
  assert.equal(body.available, true); assert.equal(body.enabled, true);
  assert.deepEqual(body.runs.map((x: any) => x.status), ["done", "failed"]);
  assert.equal(body.runs[1].conclusion, "failure");
  let r = await api("/video/autopilot", { method: "POST", body: JSON.stringify({ enabled: false }) });
  assert.equal(r.status, 200); assert.equal((await r.json()).enabled, false);
  assert.equal(variable, "false"); assert.equal(state, "disabled_manually"); assert.ok(seen.includes("POST actions/variables"));
  r = await api("/video/autopilot", { method: "POST", body: JSON.stringify({ enabled: true }) });
  assert.equal((await r.json()).enabled, true);
  assert.equal(variable, "true"); assert.equal(state, "active");
  assert.equal((await api("/video/autopilot", { method: "POST", body: "{}" })).status, 400);
  github = () => json({ message: "Not Found" }, 404);
  assert.deepEqual(await (await api("/video/autopilot")).json(), { available: false, enabled: false, runs: [] });
  r = await api("/video/autopilot", { method: "POST", body: JSON.stringify({ enabled: true }) });
  assert.equal(r.status, 409); assert.equal((await r.json()).code, "autopilot_missing");
});
