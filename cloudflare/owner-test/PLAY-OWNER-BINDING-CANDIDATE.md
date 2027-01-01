# APEX candidate: private owner binding for Play (not deployed)

## Observed current cause

The normal Play APK only accepts MEMBER sessions (PlayGoogleAuth); private Test pairing
is restricted to com.fatihkoc.apexassistant.test by OwnerTestApi, OwnerLoginRouting,
and OwnerSessionStore. The production Play member backend implementation was not
found in the exact 702 source tree. Existing private Worker device pairing is a
first-device setup mode; it must not be reused or reset to enroll Play.

## Offline candidate and scope

play-owner-binding-candidate.mjs is an intentionally unmounted authentication core. The
play-owner-route-candidate.mjs wrapper implements a fixed POST-only HTTPS route namespace,
16 KB bounded JSON, mandatory trusted rate-limit admission callback, and hard-coded read DTO
projection with a final revocation check. It is not imported or mounted by worker.mjs.
It independently verifies a fresh Google ID token against Google's signed RSA JWKS,
requires the correct issuer, dedicated configured OAuth audience, nonce, immutable
subject matching an independently approved verified Play owner-subject allowlist, verified
email claim (never email-as-authority), issuance/expiration, plus
an ECDSA P-256 device proof. The actual verified Test owner must approve the exact
subject and key fingerprint with a signed action. Binding challenge is one-time and
expires after five minutes; each read requires a new challenge and current Google
assertion with the same subject and device proof, and is invalidated on use. Binding
expires after 24 hours and the owner can revoke it. It cannot mint an owner-Test token.
No live profile, account, keys, provider credits, or workspace were accessed.

Initial allowed read scopes: team.read, connections.status.read, profile.read.
These can return minimal owner-approved, non-secret views only. They do not allow
task dispatch, paid chat, GitHub write, connectors, secret read/write, external
messages, account management, owner Test token export, or arbitrary RPC. Privileged
functionality requires separate explicit scope design and validation. APEX's ordinary
MEMBER users retain ordinary member functions; no owner UI state is derived from an
email address, display name, package name alone, or an unverified flag.

## Required production integration, not implemented or approved for deployment

1. Create a dedicated Play owner-binding Android key (AndroidKeyStore P-256,
   non-exportable) distinct from the Test device and all APK signing keys. Do not
   change signing, package, current Play sign-in, or private Test installation.
2. Add a separate narrow Worker API namespace only after security review. It uses
   existing Google verifier with the verified Play OAuth client audience. The Play
   sign-in flow requests fresh nonce-bound Google assertions using that audience;
   verify actual release SHA and OAuth configuration in a test environment. No email
   matching or owner Test bearer/token travels to the Play app.
3. In the private paired Test app, show an explicit request UI for the user to
   compare the Play-generated one-time code, verified Google subject and new key
   fingerprint; display available read scopes and expiry. Authenticate and verify
   its registered device key. The candidate includes server-internal store.resolveOwnerDeviceInTransaction(token, tx)
   helper. Wire it as resolver to read the existing owner store through the SAME
   durable transaction, checking live Test session and device-family revocation and
   retrieving server-side registered P-256 public key; never expose the helper
   directly or trust any subject/key from client JSON.
   The candidate verifies a signed approval over exact subject/key/nonce with that
   key. Test authorizes each pairing, never a generic permanent grant.
4. Rate limit and cap outstanding challenges at route admission, reject untrusted
   origin/malformed JSON/bodies, enforce TLS, disable sensitive token logging,
   protect against replay from multiple processes with durable transactions, and
   garbage-collect expired challenges and grants. Add Android Play Integrity
   attestation only after verifying existing project configuration and consent.
   The wrapper requires trusted admission and limits HTTP bodies; the actual rate limiter,
   Cloudflare deployment configuration and storage cleanup are still required.
5. Implement only fixed read handlers for the three scoped views after
   authorizeRead; never forward arbitrary paths or payloads to the existing
   privileged owner Test API. A revocation must prevent subsequent reads;
   if a read spans external operations, re-check immediately before returning;
   never create persistent side effects. For usability, review a short-lived
   account-bound authorization session protocol before reducing fresh Google
   assertion frequency. Do not weaken device proof or nonce validation.
6. Integrate a separate Play owner-session UI state ONLY when the backend returns
   a verified authorization, combine with the separate visual drawer fix after
   review, and keep normal member auth/data intact. Test sign-out, account switch,
   revocation, app restart, fresh consent, wrong accounts, copied token, expired
   challenge, device replacement, concurrent approval, and private Test unchanged.
7. No deployment, production Worker edits, OAuth secret changes, Play upload, or
   private data access until review and explicit authorization. Run independent
   end-to-end tests with synthetic accounts and an isolated Worker before using
   Fatih's actual account.

Offline test: node --test cloudflare/owner-test/play-owner-binding-candidate.test.mjs
The fixture uses real RSA JWT signatures and EC key proofs with synthetic keys
generated at runtime; it mocks Google's JWKS fetch and models serial transactions.
The tests additionally exercise actual owner store and unmounted HTTP wrapper, wrong
Google subject even with valid signed JWT and device proof, DTO filtering and revocation
race. This verifies protocol/wrapper, not real Google login or deployed route.

Exact live Play API source discovered: 4ce7f1fcb3953fe27fb2616aa3093d430aa5098c in separate apex-play-api Render service. It already uses exact verified Google subject for FTV owner-only maintenance. The separate live-source candidate adds owner-only admission/profile; configure allowedGoogleSubject only from authorized verified owner mapping after review, never from email or user-supplied claim. Play tokens remain at Play origin. The private Worker independently enforces approved subject plus verified Test-device consent and proof. No live credentials or deployment.

Candidate adds createPlayOwnerPrivateReadViews and team.candidateReadOnlyStatus using actual already initialized private adapter/vault readiness. Crucially it does NOT call the existing team.view() (that seeds orders), connections() (that can wake a bridge), provider refresh/probes, or task scheduling. Names/roles and cached configured readiness only; no secret, credit amounts, task prompts or external calls. It remains unmounted; isolate and verify exact private Worker deployed source before wiring.
