#!/usr/bin/env bash
# Runs the Worker in the real Workers runtime on this machine: bundle size, the bridge key and closed doors without a session.
set -euo pipefail
W=$1; cd cloudflare/owner-test
"$W" deploy --dry-run --outdir /tmp/bundle | tail -5
node - <<'J' > /tmp/smoke.toml
const {readFileSync}=require('fs');let t=readFileSync('wrangler.toml','utf8').replace(/\n\[ai\][\s\S]*?(?=\n\[|$)/,'').replace('APEX_CF_TEST_ENABLED = "false"','APEX_CF_TEST_ENABLED = "true"').replace(/compatibility_date = "[^"]+"/,'compatibility_date = "2026-12-17"');
t=t.replace('[vars]',`[vars]\nAPEX_CF_TEST_BRIDGE_ENABLED="true"\nAPEX_CF_TEST_GOOGLE_CLIENT_ID="12345-cf-isolated-fixture.apps.googleusercontent.com"\nAPEX_CF_TEST_DENIED_GOOGLE_CLIENT_IDS="265748255738-9mj15l6bcdtn1ua4ashbci1e7o1cinrp.apps.googleusercontent.com"\nAPEX_CF_TEST_VERIFIED_SUB="fixture-owner"\nAPEX_CF_TEST_VERIFIED_EMAIL="fixture@example.invalid"\nAPEX_CF_TEST_KEY_B64="${Buffer.alloc(32,5).toString('base64')}"`);
t=t.replace(/APEX_CF_TEST_BRIDGE_ENABLED = "[^"]*"\n/,'');process.stdout.write(t.replace('main = "worker.mjs"','main = "'+process.cwd()+'/worker.mjs"'));
J
("$W" dev --local --port 8799 --config /tmp/smoke.toml > /tmp/dev.log 2>&1 &)
for i in $(seq 40); do curl -sf localhost:8799/health >/dev/null && break; sleep 1; done
check(){ local want=$1; shift; local got; got=$(curl -s -o /tmp/out -w '%{http_code}' "$@"); echo "$got $* $(head -c 160 /tmp/out)"; [ "$got" = "$want" ] || { tail -40 /tmp/dev.log; exit 1; }; }
U=localhost:8799/owner-test
check 200 localhost:8799/health
check 200 $U/bridge/key; grep -q '"crv":"Ed25519"' /tmp/out
for p in connections balances antigravity/status antigravity/jobs models repositories tasks; do check 401 $U/$p; done
check 401 -X POST -d '{"account":"kimi","action":"connect"}' $U/connections
check 401 -X POST -d '{}' $U/screen
check 401 -X POST -d '{"text":"selam"}' $U/ingress
check 400 "$U/connections/openrouter/callback?state=x&code=y"
grep -q '"error":"connection_callback_invalid"' /tmp/out
# An unknown permission answer connects nothing and leads back to the app.
check 400 "$U/connections/openrouter/callback?state=$(printf '%043d' 0)&code=mock-code"
grep -q 'Bağlantı tamamlanmadı' /tmp/out
check 200 -X POST -d '{}' $U/challenge
echo OK
