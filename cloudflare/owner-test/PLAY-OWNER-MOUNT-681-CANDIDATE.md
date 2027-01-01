# Exact previously active Worker681 mounted Play-owner candidate (OFFLINE ONLY)

Last verified active private Worker source: candidate/apex-test-681-web-worker,
874b861a38717ae41e5451b0a5efb40f38bc970b; CI 52415567260, artifact 18098619155,
worker.js SHA-256 a355ab83b91a3a3c5eb97aac1243585a250cb9e054fc3cb940bda2fe028971d8,
size 654232 bytes. Historical verified official Cloudflare version
4ee010a6-a74c-46d1-bb2f-db4c9c27a599 deployment 307e47e6-1cd0-41d8-b9b3-93ebc7bdf148
was active at verification; access unavailable since 29 Dec, no claim of fresh live state.

This candidate mounts a NEW fixed POST-only /play-owner-candidate/v1/ namespace in
the actual Worker entry and its same SQLite Durable Object (no deployment performed).
It is disabled by default, requires existing paired Test enrollment, and requires
explicit approved independent configuration:
- APEX_CF_PLAY_OWNER_BINDING_ENABLED=true
- APEX_CF_PLAY_OWNER_BINDING_HOST exact approved HTTPS host (no arbitrary redirect)
- APEX_CF_PLAY_OWNER_BINDING_GOOGLE_CLIENT_ID exact verified Play Google OAuth audience
- APEX_CF_PLAY_OWNER_BINDING_VERIFIED_SUB exact verified owner Google subject from
  established Play API admission, never email or client claimed identity.

No existing Worker binding, secret, budget, allowlist, owner enrollment, role,
OAuth configuration or wrangler.toml changed; no new APK signing key. Distinct
Play binding device proof key belongs only to the user app (not APK signing).
Private Test token only on approval/revocation routes, never distributed to Play.
The current Play app must separately recheck exact Play API owner admission at
its own origin; Worker verifies fresh signed Google JWT issuer/audience/nonce/sub,
independently allowed owner sub, new device proof, and explicit Test owner consent.
The approving Test device family remains live throughout; its logout/revocation
invalidates the derived Play grant. No old owner route is exposed to Play.

Storage: existing DO ID/class and SQLite migration unchanged; storage.mjs adds
only one exact candidate KV path (apexPlayOwnerCandidate/v1/state-v1). New bounded
aggregate prunes expired records and caps pending pair challenges, bindings, IP
buckets and global admission. Candidate wrapper reads old state within the same
transaction solely for authenticated registered Test device resolution, cannot
write old paths. No changes to existing old workspace ciphertext or tasks.
Existing owner store helper is server-internal only (no HTTP key return).

Actual scoped read handlers use already-initialized private team roles/local
provider configured readiness and vault cached status; they never call existing
team.view (which seeds orders), connections (which may wake the bridge), probes,
provider/model requests, scheduler or task execution. If the private workspace is
not initialized, no team/connection data is returned until normal Test service
initialization; the owner may open existing Test app first. Profile remains
minimal. No generic arbitrary owner RPC, provider keys, credit or task prompts.

Offline tests: cryptographic unit tests, old team regressions, bounded DB tests,
real workerd SQLite isolated runtime with synthetic keys and mocked Google JWKS.
New runtime verifies exact mounted route, existing Test device login, wrong
Google subject denied even with valid signature, explicit approval, actual read
snapshots, persistence after restart, old workspace unchanged, explicit revoke,
derived Play grant invalid on Test device logout. Existing Worker681 runtime and
bundle smoke are rerun. No actual cloud login, external provider call or deploy.

Before live rollout: restore official Cloudflare authorization and verify current
deployed version/source/settings and bindings again; compare exact code and
review all changes in isolated runtime; verify actual Play source and approved
owner-admission candidate; configure approved candidate host, audience and
immutable owner subject with explicit consent; confirm privacy/retention and
budget; deploy only after further approval. The 33 historically verified live
bindings remain untouched. Android candidate is unsigned/default-disabled and
must not be published as working until genuine device/owner approval and
end-to-end live verification succeeds.
