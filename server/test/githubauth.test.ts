// "GitHub'a Bağlan": OAuth link, sealed token round-trip, header restore. GitHub is mocked.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";
delete process.env.GITHUB_TOKEN;

const { createApp } = await import("../src/app.js");
const gha = await import("../src/githubAuth.js");

let server: Server; let base = "";
const realFetch = globalThis.fetch;
before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
});
after(() => { server.close(); globalThis.fetch = realFetch; });

async function enroll(): Promise<string> {
  const r = await realFetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "t" }) });
  return (await r.json()).token;
}

test("sealed token opens only with the server secret and never shows the token", () => {
  const blob = gha.sealToken("gho_secret123", "FatihKoc81")!;
  assert.ok(blob.startsWith("ghl1."));
  assert.ok(!blob.includes("gho_secret123"));
  assert.deepEqual(gha.openSealed(blob), { token: "gho_secret123", login: "FatihKoc81" });
  assert.equal(gha.openSealed(blob.slice(0, -3) + "AAA"), null);
  assert.equal(gha.openSealed("junk"), null);
});

test("link needs OAuth env; callback returns a sealed blob and stashes nothing server-side", async () => {
  const token = await enroll();
  const auth = { authorization: `Bearer ${token}` };
  let r = await realFetch(`${base}/auth/github/link`, { method: "POST", headers: auth });
  assert.equal(r.status, 503);

  process.env.GITHUB_OAUTH_CLIENT_ID = "cid"; process.env.GITHUB_OAUTH_CLIENT_SECRET = "csecret";
  try {
    r = await realFetch(`${base}/auth/github/link`, { method: "POST", headers: auth });
    const { url } = await r.json();
    const u = new URL(url);
    assert.equal(u.host, "github.com");
    assert.equal(u.searchParams.get("client_id"), "cid");
    assert.equal(u.searchParams.get("scope"), "repo workflow");
    const state = u.searchParams.get("state")!;

    globalThis.fetch = (async (input: any, init: any = {}) => {
      const s = String(input);
      if (s === "https://github.com/login/oauth/access_token") {
        assert.equal(JSON.parse(init.body).client_secret, "csecret");
        return new Response(JSON.stringify({ access_token: "gho_live" }), { headers: { "content-type": "application/json" } });
      }
      if (s === "https://api.github.com/user") return new Response(JSON.stringify({ login: "FatihKoc81" }));
      return realFetch(input, init);
    }) as typeof fetch;

    r = await realFetch(`${base}/auth/github/callback?code=abc&state=bad.sig`);
    assert.match(await r.text(), /süresi doldu/);

    r = await realFetch(`${base}/auth/github/callback?code=abc&state=${encodeURIComponent(state)}`);
    const html = await r.text();
    assert.match(html, /GitHub bağlandı/);
    assert.ok(!html.includes("gho_live"));
    const blob = decodeURIComponent(html.match(/apex:\/\/github\?t=([^"&<]+)/)![1]);
    assert.deepEqual(gha.openSealed(blob), { token: "gho_live", login: "FatihKoc81" });
    // The callback must not stash the token in server-wide state (no env token here).
    assert.equal(gha.githubToken(), undefined);
    assert.equal(gha.githubLinkStatus().connected, false);

    // The app's header restores the link for that request only.
    r = await realFetch(`${base}/auth/github/status`, { headers: { ...auth, "x-apex-github": blob } });
    const st = await r.json();
    assert.equal(st.connected, true); assert.equal(st.source, "app"); assert.equal(st.login, "FatihKoc81");
    assert.equal(st.oauthConfigured, true);

    // The next request without the header sees no link — nothing leaked into a global.
    r = await realFetch(`${base}/auth/github/status`, { headers: auth });
    assert.deepEqual(await r.json(), { connected: false, source: null, login: null, oauthConfigured: true });

    // Unlink drops the link for that request (the app discards its blob); stateless after.
    r = await realFetch(`${base}/auth/github/unlink`, { method: "POST", headers: { ...auth, "x-apex-github": blob } });
    assert.equal(r.status, 200);
    assert.equal((await r.json()).connected, false);
    r = await realFetch(`${base}/auth/github/status`, { headers: auth });
    assert.equal((await r.json()).connected, false);

    // Without a valid device token the header is ignored and the routes refuse.
    r = await realFetch(`${base}/auth/github/status`, { headers: { "x-apex-github": blob } });
    assert.equal(r.status, 401);
    r = await realFetch(`${base}/auth/github/link`, { method: "POST", headers: { "x-apex-github": blob } });
    assert.equal(r.status, 401);
    r = await realFetch(`${base}/auth/github/unlink`, { method: "POST", headers: { "x-apex-github": blob } });
    assert.equal(r.status, 401);
    assert.equal(gha.githubToken(), undefined);
  } finally {
    globalThis.fetch = realFetch;
    delete process.env.GITHUB_OAUTH_CLIENT_ID; delete process.env.GITHUB_OAUTH_CLIENT_SECRET;
  }
});

test("linked token is request-scoped: concurrent contexts keep their own, background gets none", async () => {
  const linkA = gha.openSealed(gha.sealToken("tok_A", "alice")!)!;
  const linkB = gha.openSealed(gha.sealToken("tok_B", "bob")!)!;
  const delay = (ms: number) => new Promise(r => setTimeout(r, ms));

  const [a, b] = await Promise.all([
    gha.runWithGithubLink(linkA, async () => { await delay(25); return gha.githubToken(); }),
    gha.runWithGithubLink(linkB, async () => { await delay(5); return gha.githubToken(); }),
  ]);
  assert.equal(a, "tok_A");
  assert.equal(b, "tok_B");
  assert.equal(gha.githubToken(), undefined); // outside any request: no env token in this file

  // Unlink clears only the current context.
  await gha.runWithGithubLink(linkA, async () => {
    gha.unlinkGithub();
    assert.equal(gha.githubToken(), undefined);
    assert.equal(gha.githubLinkStatus().connected, false);
  });
  await gha.runWithGithubLink(linkB, async () => assert.equal(gha.githubToken(), "tok_B"));

  // Env token is the fallback everywhere, and a request link still wins over it.
  process.env.GITHUB_TOKEN = "env_tok";
  try {
    assert.equal(gha.githubToken(), "env_tok");
    assert.equal(gha.githubLinkStatus().source, "env");
    await gha.runWithGithubLink(linkA, async () => {
      await delay(1);
      assert.equal(gha.githubToken(), "tok_A");
      assert.equal(gha.githubLinkStatus().login, "alice");
    });
    await gha.runWithGithubLink(undefined, async () => assert.equal(gha.githubToken(), "env_tok"));
  } finally {
    delete process.env.GITHUB_TOKEN;
  }
});
