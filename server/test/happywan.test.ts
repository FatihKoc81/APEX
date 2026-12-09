// HappyWan on fal.ai: fetch is mocked, nothing leaves the machine.
import { test } from "node:test";
import assert from "node:assert/strict";
import { startVideo, videoStatus, videoFile, VIDEO_ID_RE } from "../src/video.js";

const RID = "0123abcd-4567-89ab-cdef-0123456789ab";
const json = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { "content-type": "application/json" } });

test("HappyWan style goes to fal, polls status and streams the MP4", async () => {
  const real = globalThis.fetch; const calls: { url: string; init: any }[] = [];
  process.env.FAL_KEY = "fal-test";
  globalThis.fetch = (async (u: any, init: any = {}) => {
    const url = String(u); calls.push({ url, init });
    if (url.endsWith("/alibaba/happy-wan/text-to-video")) return json({ request_id: RID });
    if (url.endsWith(`/requests/${RID}/status`)) return json({ status: "COMPLETED" });
    if (url.endsWith(`/requests/${RID}`)) return json({ video: { url: "https://cdn.example/v.mp4" } });
    if (url === "https://cdn.example/v.mp4") return new Response("MP4", { headers: { "content-length": "3" } });
    return new Response("no", { status: 404 });
  }) as typeof fetch;
  try {
    const { id } = await startVideo({ prompt: "sokakta top oynayan çocuk", aspect: "16:9", durationSeconds: 60, voice: "erkek", style: "happywan" });
    assert.equal(id, `hw-${RID}`);
    assert.ok(VIDEO_ID_RE.test(id));
    const sent = JSON.parse(calls[0].init.body);
    assert.equal(sent.duration, 45); assert.equal(sent.aspect_ratio, "16:9");
    assert.equal(new Headers(calls[0].init.headers).get("authorization"), "Key fal-test");
    assert.equal((await videoStatus(id)).status, "done");
    const f = await videoFile(id); assert.equal(f.size, 3);
    let body = ""; for await (const c of f.stream) body += c; assert.equal(body, "MP4");
  } finally { globalThis.fetch = real; delete process.env.FAL_KEY; }
});

test("HappyWan without FAL_KEY answers 503", async () => {
  delete process.env.FAL_KEY;
  await assert.rejects(startVideo({ prompt: "x", aspect: "9:16", durationSeconds: 30, voice: "erkek", style: "happywan" }), (e: any) => e.code === "happywan_unconfigured");
});

test("fal 403 with an exhausted balance is reported as no credit", async () => {
  const real = globalThis.fetch; process.env.FAL_KEY = "fal-test";
  globalThis.fetch = (async () => new Response(JSON.stringify({ detail: "User is locked. Reason: Exhausted balance." }), { status: 403 })) as typeof fetch;
  try {
    await assert.rejects(startVideo({ prompt: "x", aspect: "9:16", durationSeconds: 30, voice: "erkek", style: "happywan" }), (e: any) => e.code === "happywan_no_credit");
  } finally { globalThis.fetch = real; delete process.env.FAL_KEY; }
});
