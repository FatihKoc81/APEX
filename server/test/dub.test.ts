// Dubbing routes. GitHub is mocked through globalThis.fetch; nothing leaves the machine.
import { test, before, after, beforeEach } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";
import { crc32, deflateRawSync } from "node:zlib";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
process.env.APEX_DUB_RATE_PER_HOUR = "1000";
process.env.DUB_UPLOAD_DIR = (await import("node:fs")).mkdtempSync((await import("node:path")).join((await import("node:os")).tmpdir(), "apex-up-"));
process.env.DUB_UPLOAD_MAX_MB = "1";
process.env.DUB_UPLOAD_PART_MB = "0.5";
delete process.env.RENDER_EXTERNAL_URL;
delete process.env.GITHUB_TOKEN;
delete process.env.DUB_GITHUB_TOKEN;

const { createApp } = await import("../src/app.js");
const { extractFromZip } = await import("../src/dubbing.js");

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
const good = { sourceUrl: "https://example.com/v.mp4", sourceLang: "en", consent: true };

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

test("extractFromZip reads stored and deflated entries", () => {
  const data = Buffer.from("sahte mp4 içeriği ".repeat(50));
  assert.deepEqual(extractFromZip(zipOf("video_dublaj.mp4", data, false), "video_dublaj.mp4"), data);
  assert.deepEqual(extractFromZip(zipOf("output/video_dublaj.mp4", data, true), "video_dublaj.mp4"), data);
  assert.equal(extractFromZip(zipOf("x.txt", data, false), "video_dublaj.mp4"), undefined);
  assert.throws(() => extractFromZip(Buffer.alloc(40), "a"));
});

test("POST /dub requires a device, consent and an https URL", async () => {
  assert.equal((await realFetch(`${base}/dub`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(good) })).status, 401);
  let r = await api("/dub", { method: "POST", body: JSON.stringify({ ...good, consent: false }) });
  assert.equal(r.status, 400); assert.equal((await r.json()).code, "consent_required");
  for (const sourceUrl of ["http://example.com/v.mp4", "file:///etc/passwd", "kedi"]) {
    r = await api("/dub", { method: "POST", body: JSON.stringify({ ...good, sourceUrl }) });
    assert.equal(r.status, 400); assert.equal((await r.json()).code, "invalid_request");
  }
  r = await api("/dub", { method: "POST", body: JSON.stringify({ ...good, sourceLang: "en;rm" }) });
  assert.equal(r.status, 400);
  assert.equal(calls.length, 0);
});

test("POST /dub dispatches the workflow with a job id", async () => {
  github = () => new Response(null, { status: 204 });
  const r = await api("/dub", { method: "POST", body: JSON.stringify(good) });
  assert.equal(r.status, 202);
  const { id } = await r.json();
  assert.match(id, /^[a-f0-9]{12}$/);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, "https://api.github.com/repos/FatihKoc81/APEX/actions/workflows/dub-kaggle.yml/dispatches");
  assert.equal(calls[0].auth, "Bearer ghp_test");
  assert.deepEqual(calls[0].body, { ref: "main", inputs: { job_id: id, source_url: good.sourceUrl, source_lang: "en", consent: "true" } });
});

test("POST /dub passes the owner's voice sample and face photo", async () => {
  github = () => new Response(null, { status: 204 });
  const voiceUrl = "https://apex.example/dub/source/" + "a".repeat(32) + ".mp4";
  const faceUrl = "https://apex.example/dub/source/" + "b".repeat(32) + ".mp4";
  const r = await api("/dub", { method: "POST", body: JSON.stringify({ ...good, voiceUrl, faceUrl }) });
  assert.equal(r.status, 202);
  const last = calls[calls.length - 1].body;
  assert.equal(last.inputs.voice_url, voiceUrl);
  assert.equal(last.inputs.face_url, faceUrl);
  await api("/dub", { method: "POST", body: JSON.stringify({ ...good, selfVoice: true }) });
  assert.equal(calls[calls.length - 1].body.inputs.self_voice, "eleven");
  assert.equal(calls[calls.length - 1].body.inputs.voice_url, undefined);
  const bad = await api("/dub", { method: "POST", body: JSON.stringify({ ...good, faceUrl: "http://x.example/a.jpg" }) });
  assert.equal(bad.status, 400);
});

test("POST /dub explains missing configuration and denied tokens", async () => {
  delete process.env.DUB_GITHUB_TOKEN;
  let r = await api("/dub", { method: "POST", body: JSON.stringify(good) });
  assert.equal(r.status, 503); assert.equal((await r.json()).code, "dub_not_configured");
  process.env.DUB_GITHUB_TOKEN = "ghp_test";
  github = () => json({ message: "Resource not accessible" }, 403);
  r = await api("/dub", { method: "POST", body: JSON.stringify(good) });
  assert.equal(r.status, 502);
  const body = await r.json();
  assert.equal(body.code, "dub_github_denied");
  assert.ok(!JSON.stringify(body).includes("ghp_test"));
});

const ID = "0123456789ab";
function runs(run: any) {
  return (c: Call) => {
    if (c.url.includes("/actions/workflows/dub-kaggle.yml/runs")) return json({ workflow_runs: [{ id: 1, display_title: "Dublaj ffffffffffff", status: "completed", conclusion: "success" }, ...(run ? [{ id: 7, display_title: `Dublaj ${ID}`, html_url: "https://github.com/run/7", ...run }] : [])] });
    if (c.url.endsWith("/actions/runs/7/jobs")) return json({ jobs: [{ steps: [{ name: "Kaggle aracını kur", status: "completed" }, { name: "Kaggle GPU'da dublaj (uzun sürer)", status: "in_progress" }] }] });
    if (c.url.includes("/actions/runs/7/artifacts")) return json({ artifacts: [{ id: 99, name: `dublaj-${ID}`, expired: false, size_in_bytes: 500 }] });
    if (c.url.endsWith("/actions/artifacts/99/zip")) return new Response(zipOf("video_dublaj.mp4", Buffer.from("MP4DATA"), true));
    return json({}, 404);
  };
}

test("GET /dub/:id maps workflow runs to job states", async () => {
  const cases: [any, string][] = [
    [null, "pending"], [{ status: "queued" }, "queued"], [{ status: "in_progress" }, "running"],
    [{ status: "completed", conclusion: "failure" }, "failed"], [{ status: "completed", conclusion: "success" }, "done"],
  ];
  for (const [run, expected] of cases) {
    github = runs(run);
    const r = await api(`/dub/${ID}`);
    assert.equal(r.status, 200);
    const body = await r.json();
    assert.equal(body.status, expected, JSON.stringify(run));
    if (expected === "running") assert.equal(body.step, "Kaggle GPU'da dublaj (uzun sürer)");
    if (expected === "done") assert.equal(body.videoReady, true);
    if (expected === "failed") assert.equal(body.conclusion, "failure");
  }
  assert.equal((await api("/dub/../../etc")).status, 404);
  assert.equal((await api("/dub/NOTANID")).status, 400);
});

test("GET /dub/:id shows the running step of a later job (kaynak → sira → dub)", async () => {
  const base = runs({ status: "in_progress" });
  github = c => c.url.endsWith("/actions/runs/7/jobs")
    ? json({ jobs: [{ steps: [{ name: "Telefondan yüklenen videoyu hemen sakla", status: "completed" }] }, { steps: [{ name: "Sırayı bekle (önceki dublaj bitince başlar)", status: "in_progress" }] }] })
    : base(c);
  const body = await (await api(`/dub/${ID}`)).json();
  assert.equal(body.step, "Sırayı bekle (önceki dublaj bitince başlar)");
});

test("POST /dub/:id/cancel stops a deleted job that is still running, leaves finished ones alone", async () => {
  const base = runs({ status: "in_progress" });
  github = c => c.url.endsWith("/actions/runs/7/cancel") && c.method === "POST" ? json({}, 202) : base(c);
  let r = await api(`/dub/${ID}/cancel`, { method: "POST" });
  assert.equal(r.status, 200);
  assert.deepEqual(await r.json(), { id: ID, cancelled: true, status: "in_progress" });
  assert.ok(calls.some(c => c.url.endsWith("/actions/runs/7/cancel")));
  calls = [];
  github = runs({ status: "completed", conclusion: "success" });
  r = await api(`/dub/${ID}/cancel`, { method: "POST" });
  assert.equal((await r.json()).cancelled, false);
  assert.ok(!calls.some(c => c.url.includes("/cancel")));
  assert.equal((await api("/dub/NOTANID/cancel", { method: "POST" })).status, 400);
});

test("GET /dub/:id names the failed step in Turkish", async () => {
  const base = runs({ status: "completed", conclusion: "failure" });
  github = (c: Call) => c.url.endsWith("/actions/runs/7/jobs")
    ? json({ jobs: [{ steps: [{ name: "Kaggle aracını kur", conclusion: "success" }, { name: "Kaynak videoyu indir", conclusion: "failure" }, { name: "Kaggle GPU'ya gönder", conclusion: "skipped" }] }] })
    : base(c);
  const body = await (await api(`/dub/${ID}`)).json();
  assert.equal(body.status, "failed");
  assert.match(body.reason, /YouTube/);
  const { failureReason } = await import("../src/dubbing.js");
  assert.match(failureReason("Kaggle GPU'da dublaj (uzun sürer)")!, /Kaggle/);
  assert.equal(failureReason(undefined), undefined);
});

test("GET /dub/:id/video streams the mp4 out of the artifact", async () => {
  github = runs({ status: "completed", conclusion: "success" });
  const r = await api(`/dub/${ID}/video`);
  assert.equal(r.status, 200);
  assert.equal(r.headers.get("content-type"), "video/mp4");
  assert.equal(Buffer.from(await r.arrayBuffer()).toString(), "MP4DATA");
  github = runs({ status: "in_progress" });
  const busy = await api(`/dub/${ID}/video`);
  assert.equal(busy.status, 409);
  assert.equal((await busy.json()).code, "dub_not_ready");
});

test("GET /dub/:id/video streams a 400 MB artifact from disk instead of refusing it", async () => {
  const big = Buffer.alloc(3 * 1024 * 1024, 7);
  const base = runs({ status: "completed", conclusion: "success" });
  github = (c: Call) => c.url.includes("/actions/runs/7/artifacts")
    ? json({ artifacts: [{ id: 99, name: `dublaj-${ID}`, expired: false, size_in_bytes: 400 * 1024 * 1024 }] })
    : c.url.endsWith("/actions/artifacts/99/zip") ? new Response(zipOf("video_dublaj.mp4", big, false)) : base(c);
  const auto = await api(`/dub/${ID}/video`);
  assert.equal(auto.status, 410);
  assert.equal((await auto.json()).code, "dub_skipped");
  const r = await api(`/dub/${ID}/video?full=1`);
  assert.equal(r.status, 200);
  assert.equal(r.headers.get("content-length"), String(big.length));
  assert.deepEqual(Buffer.from(await r.arrayBuffer()), big);
});

test("POST /dub/upload stores the phone's video and serves it back for the workflow", async () => {
  const video = Buffer.alloc(50_000, 7);
  assert.equal((await realFetch(`${base}/dub/upload`, { method: "POST", headers: { "content-type": "video/mp4" }, body: video })).status, 401);
  let r = await realFetch(`${base}/dub/upload`, { method: "POST", headers: { authorization: `Bearer ${token}`, "content-type": "text/plain" }, body: "x" });
  assert.equal(r.status, 415);
  r = await realFetch(`${base}/dub/upload`, { method: "POST", headers: { authorization: `Bearer ${token}`, "content-type": "video/mp4" }, body: video });
  assert.equal(r.status, 201);
  const { sourceUrl, bytes } = await r.json();
  assert.equal(bytes, video.length);
  assert.match(sourceUrl, /^http:\/\/127\.0\.0\.1:\d+\/dub\/source\/[a-f0-9]{32}\.mp4$/);
  const got = await realFetch(sourceUrl);   // no device token: the random name is the key
  assert.equal(got.status, 200);
  assert.equal(got.headers.get("content-type"), "video/mp4");
  assert.deepEqual(Buffer.from(await got.arrayBuffer()), video);
  assert.equal((await realFetch(`${base}/dub/source/${"0".repeat(32)}.mp4`)).status, 404);
  assert.equal((await realFetch(`${base}/dub/source/..%2F..%2Fetc%2Fpasswd`)).status, 404);
});

test("POST /dub/upload refuses empty and too large videos", async () => {
  let r = await realFetch(`${base}/dub/upload`, { method: "POST", headers: { authorization: `Bearer ${token}`, "content-type": "video/mp4" }, body: Buffer.alloc(10) });
  assert.equal(r.status, 400); assert.equal((await r.json()).code, "upload_empty");
  r = await realFetch(`${base}/dub/upload`, { method: "POST", headers: { authorization: `Bearer ${token}`, "content-type": "video/mp4" }, body: Buffer.alloc(600 * 1024, 1) });
  assert.equal(r.status, 413); assert.equal((await r.json()).code, "part_too_large");
  const { readdirSync } = await import("node:fs");
  assert.equal(readdirSync(process.env.DUB_UPLOAD_DIR!).length, 1); // only the earlier good upload stays
});

test("POST /dub/upload joins a big video sent in parts and resumes a repeated part", async () => {
  const part = (n: number) => Buffer.alloc(400 * 1024, n);
  const send = (body: Buffer, name?: string, offset?: number) => realFetch(`${base}/dub/upload`, {
    method: "POST", body,
    headers: { authorization: `Bearer ${token}`, "content-type": "video/mp4", ...(name ? { "x-apex-upload": name, "x-apex-offset": String(offset) } : {}) },
  });
  let r = await send(part(1));
  assert.equal(r.status, 201);
  const first = await r.json();
  r = await send(part(2), first.name, 400 * 1024);
  assert.equal(r.status, 200);
  assert.equal((await r.json()).bytes, 800 * 1024);
  r = await send(part(2), first.name, 400 * 1024);           // the same part again (lost answer)
  assert.equal(r.status, 409);
  assert.equal((await r.json()).stored, 800 * 1024);
  r = await send(part(3), first.name, 800 * 1024);           // would pass the 1 MB total
  assert.equal(r.status, 413); assert.equal((await r.json()).code, "upload_too_large");
  assert.equal((await send(part(3), "f".repeat(32) + ".mp4", 0)).status, 404);
  const got = Buffer.from(await (await realFetch(first.sourceUrl)).arrayBuffer());
  assert.deepEqual(got, Buffer.concat([part(1), part(2)]));
});

test("Netflix/HBO links are refused at once with a pointer to Canlı Dublaj", async () => {
  const { startDub, DubError } = await import("../src/dubbing.js");
  await assert.rejects(startDub({ sourceUrl: "https://www.netflix.com/title/70131314" } as any),
    (e: any) => e instanceof DubError && e.status === 422 && /Canlı Dublaj/.test(e.message));
  await assert.rejects(startDub({ sourceUrl: "https://play.max.com/movie/x" } as any), (e: any) => e.code === "drm_source");
});

test("POST /dub/:id/saved deletes the artifact only after a finished run", async () => {
  github = runs({ status: "in_progress" });
  assert.equal((await api(`/dub/${ID}/saved`, { method: "POST" })).status, 409);
  assert.equal(calls.some(c => c.method === "DELETE"), false);
  const base = runs({ status: "completed", conclusion: "success" });
  github = (c: Call) => c.method === "DELETE" && c.url.endsWith("/actions/artifacts/99") ? new Response(null, { status: 204 }) : base(c);
  const r = await api(`/dub/${ID}/saved`, { method: "POST" });
  assert.equal(r.status, 200);
  assert.deepEqual(await r.json(), { id: ID, deleted: true });
  assert.equal(calls.filter(c => c.method === "DELETE").length, 1);
  assert.equal((await api("/dub/NOTANID/saved", { method: "POST" })).status, 400);
});
