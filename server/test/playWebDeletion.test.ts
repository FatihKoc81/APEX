import { strict as assert } from "node:assert";
import { test } from "node:test";
import { runInNewContext } from "node:vm";
import { playDataDeletionPage, playDeletionScript } from "../src/dataDeletionPage.js";

test("Play deletion web page exposes no token and validates the public client id", () => {
  assert.match(playDataDeletionPage("123-abc.apps.googleusercontent.com"), /data-client-id="123-abc.apps.googleusercontent.com"/);
  assert.match(playDataDeletionPage('"><script>'), /data-client-id=""/);
  assert.match(playDataDeletionPage(""), /APEX hesabımı kalıcı olarak sil/);
});
test("browser logic requires explicit deletion after Google and success only on confirmation", async () => {
  function el() {
    return { handler: async () => {}, dataset: { clientId: "test.apps.googleusercontent.com" }, textContent: "",
      hidden: false, disabled: false, focus() {}, replaceChildren() {},
      addEventListener(_name: string, fn: () => Promise<void>) { this.handler = fn; } };
  }
  const page=el(), begin=el(), google=el(), confirm=el(), status=el();
  const elements = new Map([["delete-page",page],["delete-begin",begin],["delete-google",google],["delete-confirm",confirm],["delete-status",status]]);
  const calls: [string, Record<string, unknown>][] = [];
  const nonce = "a".repeat(43);
  let fail = true;
  let handler!: (value: {credential:string}) => void;
  runInNewContext(playDeletionScript, {
    document: {getElementById: (id: string) => elements.get(id)},
    window: {google: {accounts: {id: {
      initialize(config: {nonce: string; auto_select: boolean; callback: typeof handler}) {
        assert.equal(config.nonce, nonce); assert.equal(config.auto_select, false); handler=config.callback;
      }, renderButton() {}
    }}}},
    fetch: async (url: string, options: {credentials: string; body: string; redirect: string}) => {
      assert.equal(options.credentials,"omit"); assert.equal(options.redirect,"error");
      const data = JSON.parse(options.body);
      calls.push([url,data]);
      if(url==="/play/auth/challenge") return {ok:true,json:()=>({nonce,expiresIn:300})};
      return {ok:!fail,json:()=>({ok:!fail})};
    },
  });
  await begin.handler();
  handler({credential:"fake-proof"});
  assert.deepEqual(calls, [["/play/auth/challenge",{purpose:"delete"}]]);
  assert.equal(confirm.hidden,false);
  await confirm.handler();
  assert.deepEqual(calls[1], ["/play/auth/delete-account",{confirm:true,idToken:"fake-proof"}]);
  assert.match(status.textContent,/doğrulanamadı/);
  fail=false;
  await begin.handler();
  handler({credential:"other-proof"});
  await confirm.handler();
  assert.match(status.textContent,/silindi/);
  assert.equal(confirm.hidden,true);
});
