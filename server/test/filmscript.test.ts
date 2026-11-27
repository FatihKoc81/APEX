// Prepared film dubbing: subtitles → Turkish script with speakers. Providers and HTTP are mocked.
import { test, before, after, beforeEach } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
for (const k of Object.keys(process.env)) if (/_API_KEY$|_BASE_URL$|PROVIDER_ORDER$|^OPENSUBTITLES_/.test(k)) delete process.env[k];

const llm = await import("../src/llm.js");
const { createApp } = await import("../src/app.js");
const fs = await import("../src/filmscript.js");
const { hasActiveTasks } = await import("../src/keepalive.js");

let server: Server; let base = "";
const realFetch = globalThis.fetch;
const realCall = llm.transport.call;
before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
});
after(() => { server.close(); });
beforeEach(() => { globalThis.fetch = realFetch; llm.transport.call = realCall; llm.resetProviderHealth(); fs._resetJobs(); process.env.GROQ_API_KEY = "gk"; delete process.env.OPENSUBTITLES_API_KEY; });

async function enroll(): Promise<string> {
  const r = await realFetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "tv" }) });
  return (await r.json()).token;
}
const api = (token: string, path: string, body?: unknown) => realFetch(`${base}${path}`, {
  method: body ? "POST" : "GET", headers: { "content-type": "application/json", authorization: `Bearer ${token}` }, body: body ? JSON.stringify(body) : undefined,
});
async function waitDone(token: string, id: string) {
  for (let i = 0; i < 100; i++) {
    const j = await (await api(token, `/livedub/prepare/${id}`)).json();
    if (j.state !== "running") return j;
    await new Promise(r => setTimeout(r, 20));
  }
  throw new Error("timeout");
}

const SRT = `1
00:00:01,000 --> 00:00:03,500
<i>Where were you?</i>

2
00:00:04,000 --> 00:00:06,000
- I was at work.
- Liar!

3
00:00:07,000 --> 00:00:08,000
[door slams]

4
00:00:09,000 --> 00:00:11,000
JOHN: Let's go.

5
00:00:12,000 --> 00:00:13,000
Fine.

6
00:00:14,000 --> 00:00:15,000
Okay.
`;

test("SRT is parsed: tags, sound notes and labels removed, two-speaker cues split", () => {
  const cues = fs.parseSubtitles(SRT);
  assert.deepEqual(cues.map(c => c.t), ["Where were you?", "I was at work.", "Liar!", "Let's go.", "Fine.", "Okay."]);
  assert.equal(cues[0].s, 1000); assert.equal(cues[0].e, 3500);
  assert.equal(cues[1].s, 4000); assert.equal(cues[2].e, 6000);
  assert.ok(cues[1].e > 4000 && cues[1].e < 6000);
  const vtt = fs.parseSubtitles("WEBVTT\n\n00:01.000 --> 00:02.000\nnope\n\n00:00:05.250 --> 00:00:06.000\nHello");
  assert.deepEqual(vtt.map(c => [c.s, c.t]), [[5250, "Hello"]]);
});

test("an uploaded English .srt becomes a Turkish script with speakers and genders", async () => {
  const token = await enroll();
  let prompt = "";
  llm.transport.call = async (_cfg, input: any) => {
    prompt = JSON.stringify(input.messages);
    return { text: '```json\n[{"i":1,"sp":"Mary","g":"f","t":"Neredeydin?"},{"i":2,"sp":"John","g":"m","t":"İşteydim."},{"i":3,"sp":"Mary","g":"f","t":"Yalancı!"},{"i":4,"sp":"John","g":"m","t":"Hadi gidelim."},{"i":5,"sp":"Mary","g":"f","t":"Peki."},{"i":6,"sp":"John","g":"x","t":"Tamam."}]\n```', model: "m" };
  };
  const r = await api(token, "/livedub/prepare", { subtitle: SRT, subtitleName: "The_Movie.2020.srt" });
  assert.equal(r.status, 202);
  const { id } = await r.json();
  const j = await waitDone(token, id);
  assert.equal(j.state, "done", j.error);
  assert.equal(j.title, "The Movie 2020");
  assert.equal(j.script.lines.length, 6);
  assert.deepEqual(j.script.lines[1], { s: 4000, e: j.script.lines[1].e, t: "İşteydim.", sp: "John", g: "m" });
  assert.equal(j.script.lines[5].g, "?");
  assert.deepEqual(j.script.speakers.map((s: any) => s.name), ["Mary", "John"]);
  assert.match(prompt, /Liar!/);
  assert.equal(j.device, undefined);
});

test("a Netflix link is resolved to its title and OpenSubtitles' Turkish file is preferred", async () => {
  process.env.OPENSUBTITLES_API_KEY = "osk";
  const token = await enroll();
  const seen: string[] = [];
  globalThis.fetch = (async (url: any, init: any) => {
    const u = String(url);
    if (u.startsWith(base)) return realFetch(url, init);
    seen.push(u);
    if (u.startsWith("https://www.netflix.com/")) return new Response('<html><meta property="og:title" content="Inception | Netflix"><script>{"releaseYear":"2010"}</script></html>');
    if (u.includes("/subtitles?")) {
      assert.equal(init.headers["Api-Key"], "osk");
      return Response.json({ data: [
        { attributes: { language: "en", download_count: 900, files: [{ file_id: 1 }] } },
        { attributes: { language: "tr", download_count: 50, files: [{ file_id: 2 }] } },
      ] });
    }
    if (u.endsWith("/download")) { assert.equal(JSON.parse(init.body).file_id, 2); return Response.json({ link: "https://dl.example/sub.srt" }); }
    if (u === "https://dl.example/sub.srt") return new Response(SRT.replace("Where were you?", "Neredeydin?"));
    throw new Error("unexpected " + u);
  }) as any;
  let system = "";
  llm.transport.call = async (_cfg, input: any) => { system = String(input.system ?? ""); return { text: '[{"i":1,"sp":"Cobb","g":"m","t":"Neredeydin?"}]', model: "m" }; };
  const { id } = await (await api(token, "/livedub/prepare", { link: "https://www.netflix.com/tr/title/70131314" })).json();
  const j = await waitDone(token, id);
  // Only one line came back from the model: the batch keeps Turkish cues as they were, so the job still finishes.
  assert.equal(j.state, "done", j.error);
  assert.equal(j.title, "Inception");
  assert.equal(j.script.year, 2010);
  assert.equal(j.script.sourceLanguage, "tr");
  assert.equal(j.script.lines[0].sp, "Cobb");
  assert.ok(seen.some(u => u.includes("query=Inception") && u.includes("year=2010")));
  assert.match(system, /dublaj/);
});

test("without a subtitle source or file the job fails with a Turkish hint", async () => {
  const token = await enroll();
  const { id } = await (await api(token, "/livedub/prepare", { title: "Inception" })).json();
  const j = await waitDone(token, id);
  assert.equal(j.state, "failed");
  assert.match(j.error, /\.srt/);
  assert.equal((await api(token, "/livedub/prepare/nope")).status, 404);
  assert.equal((await api(token, "/livedub/prepare", {})).status, 400);
});

test("a running preparation keeps the server awake; truncated model JSON is salvaged", () => {
  assert.deepEqual(fs.parseJsonArray('[{"i":1,"t":"a"},{"i":2,"t":"b"},{"i":3,"t":'), [{ i: 1, t: "a" }, { i: 2, t: "b" }]);
  assert.equal(fs.guessLanguage("Bu bir deneme ve evet değil"), "tr");
  assert.equal(fs.guessLanguage("This is just a test of the subtitles"), "en");
  fs.startPrepare({ title: "x" }, "dev-1");
  assert.equal(hasActiveTasks(), true);
});

test("batches run in parallel after the first, keep their order and share the first batch's cast", async () => {
  const cues = Array.from({ length: 10 }, (_, i) => ({ s: i * 1000, e: i * 1000 + 800, t: `line ${i}` }));
  let active = 0, peak = 0; const prompts: string[] = [];
  llm.transport.call = async (_cfg, input: any) => {
    active++; peak = Math.max(peak, active);
    const text = String(input.messages.at(-1).content); prompts.push(text);
    await new Promise(r => setTimeout(r, 30));
    active--;
    const nums = [...text.matchAll(/^(\d+)\. line (\d+)$/gm)];
    return { text: JSON.stringify(nums.map(m => ({ i: +m[1], sp: "Cobb", g: "m", t: `satır ${m[2]}` }))), model: "m" };
  };
  process.env.GROQ_API_KEY = "gk";
  const out = await fs.buildScript({ title: "Inception" }, cues, "en", { batch: 2, concurrency: 3 });
  assert.deepEqual(out.lines.map(l => l.t), cues.map((_, i) => `satır ${i}`));
  assert.equal(peak, 3);
  assert.match(prompts.at(-1)!, /karakterler \(aynı adları kullan\): Cobb/);
});
