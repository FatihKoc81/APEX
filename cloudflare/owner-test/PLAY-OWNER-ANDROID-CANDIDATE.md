# Play owner Android candidate (fixture only; NOT a production release)

This branch combines the isolated six-row Play drawer design with the unmounted owner
binding backend candidate. It does not include real credentials or enable any production
origin. Both BuildConfig candidate origin and host are blank by default. No connection
can be initiated in existing Play or Test installs.

## Android flow
- The signed-in Play account must receive ownerLinkEligible=true and a verified immutable
  googleSubject from the authenticated server. Exact production source was identified
  (4ce7f1fcb3953fe27fb2616aa3093d430aa5098c); live candidate ee4ce6e7 implements
  these fields solely for the actual verified owner MEMBER and admission/read endpoint.
  It has not been deployed. It is not inferred from a display name or email.
  It is not stored in the existing session cache; after restart the authenticated /me
  response must provide it again. If absent, the candidate stays unavailable.
- In Play: Ekibim > Güvenli bağlantıyı başlat obtains one-time challenge, requests a
  nonce-bound Google ID token and checks it corresponds to the same verified member
  subject, creates a distinct non-exportable P-256 device proof key, submits a signed
  claim. User can copy the pairing code and compare the displayed fingerprint.
- In private Test: Settings > APEX Play hesabını eşleştir; paste code, inspect subject
  and fingerprint. Approve explicitly with the existing registered Test device key
  and active Test session; no APK signing key changes. Test token is accepted only on
  inspect/approve/revoke routes and never sent to the Play package.
- Play user clicks Test onayı verildi · bağlan; server consumes once using current
  Google subject and Play device proof. Read-only team, connection status and profile views can then be fetched using
  another fresh challenge/Google assertion and device signature. Any denied/failed
  read clears binding and locally held proof key. Account switch or composable teardown
  also clears candidate key and binding. A generation guard rejects in-flight results after
  account teardown; UI clears expired grants and cached views. A process restart requires re-pairing in this
  candidate; durable secure storage and renewal are a separate production design task.
- Test user may revoke using the binding reference copied explicitly from Play.
  Local disconnect clears the local proof key and does not claim server-side revocation.

## Verification and rollout prerequisites
Candidate client protocol and real Android Keystore proofs use synthetic fixtures only.
Fixture transport substitutes ephemeral test identities and never calls external services.
Backend tests use real RSA and EC cryptographic assertions; no live deploy. Android
instrumentation verifies blocked approval bypass, wrong account, Test approval,
successful reads in all three scopes, revocation, stale in-flight read after logout,
visible Play pairing dialog and explicit Test approval dialog, normal user denial and
current Play owner admission revoked before read. Release build is
unsigned and NOT FOR PLAY.

Before live use: confirm precise OAuth audience and registered app hashes; add
authenticated immutable subject to Play backend session/me response; implement reviewed
trusted rate limit and cleanup and mount only candidate namespace in isolated Worker;
connect controlled, minimal read adapters (never arbitrary owner API); Test app
build with same verified exact dedicated HTTPS host, Play build with approved candidate
origin and host. Do not use existing owner-Test token from Play or email as authority.
Run isolated end-to-end tests with synthetic accounts and exact Android signing
configuration, privacy review, then the owner's explicit device consent with real
accounts. Do not deploy or publish until instructed. Existing owner authority,
keys, main, Play 702 draft, and production configuration are untouched.

Authoritative backend candidates are separate: exact LIVE Play API `chatgpt/apex-play-live-owner-link-candidate` ee4ce6e79828bdc2bf561aa8286c36317e782c5f (admission/read verified); exact previously active Worker681 mounted candidate `chatgpt/apex-worker681-play-owner-mount-candidate` db7b5a98fdc8b08615c57be646d820edfa8eb036 (runtime tests pending). The Play client rechecks owner admission at the exact Play origin before and after pairing/read, and never sends the Play bearer to the private Worker. The private Worker independently checks approved exact owner subject and cryptographic Test-device consent. This Android branch's unmounted protocol source is not a Worker deployment artifact.
