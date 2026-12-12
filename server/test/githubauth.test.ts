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

test("link needs OAuth env; callback links the token and redirects to the app", async () => {
  gha.unlinkGithub();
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
    assert.equal(gha.githubToken(), "gho_live");

    // After a restart the app's header restores the link.
    gha.unlinkGithub();
    assert.equal(gha.githubToken(), undefined);
    r = await realFetch(`${base}/auth/github/status`, { headers: { ...auth, "x-apex-github": blob } });
    const st = await r.json();
    assert.equal(st.connected, true); assert.equal(st.source, "app"); assert.equal(st.login, "FatihKoc81");
    assert.equal(gha.githubToken(), "gho_live");

    // Without a valid device token the header is ignored.
    gha.unlinkGithub();
    await realFetch(`${base}/auth/github/status`, { headers: { "x-apex-github": blob } });
    assert.equal(gha.githubToken(), undefined);
  } finally {
    globalThis.fetch = realFetch; gha.unlinkGithub();
    delete process.env.GITHUB_OAUTH_CLIENT_ID; delete process.env.GITHUB_OAUTH_CLIENT_SECRET;
  }
});
