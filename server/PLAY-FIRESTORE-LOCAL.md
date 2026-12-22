# APEX Play Firestore backup adapter (local verification only)

This checkout is based on 0e0ede10e84f0ee9dc4156abcb4ae17794332b85.
No Cloud data, deployment or credentials were used in the mocked route/REST tests.

## Isolated Render web service environment

Set only on a new dedicated Play Node service (do not copy legacy credentials):
- APEX_AUTH_MODE=google-play
- APEX_PLAY_STORAGE=firestore (production fails closed otherwise)
- APEX_PLAY_FIRESTORE_PROJECT_ID=apex-play-c9ea6
- Render Secret File: apex-play-firebase.json mounted at /etc/secrets/apex-play-firebase.json.
  Alternative only: APEX_PLAY_FIRESTORE_SERVICE_ACCOUNT_JSON set to the secret JSON.
  The dedicated service account must match the exact Play project and have Datastore entity read/write (no Editor/Owner role; never publish its key). Client Firestore rules remain deny-all; the server account reaches the Firestore API through IAM.
- APEX_PLAY_GOOGLE_CLIENT_ID is the OAuth web client audience for APEX Play, not an API key. Register the signed Android package SHA and authorized web origin separately.
- APEX_PLAY_OWNER_SUB is supplied only after verifying the owner's Google ID token (never accept client-supplied email/role/sub as proof). Owner mode still requires the configured sub AND verified owner email.
- APEX_PLAY_BYOK_KEY_B64 is a fresh dedicated base64-encoded random 32 byte encryption key, persisted as a secret and not shared with legacy. Rotate only as a coordinated migration.

Firestore stores three server-only collections: apexPlayChallenges, apexPlayAccounts, apexPlaySessions. Sessions are opaque, hashed and expire in 12h; challenge hashes expire after 5m and are purpose-bound. Account document holds at most 24 bounded sessions. Keys remain AEAD-encrypted in the account record. Real deletion uses one Firestore transaction to remove the account document, all of its session pointers and the consumed challenge. App data cannot be restored by logging in again; that action creates a new empty account. Offline device copies/application storage and any owner-only private app services beyond this Play identity store need their own deletion handling and policy review. Not a claim that third-party AI provider records are erased.

## Android and web delete API

1. POST /play/auth/challenge with JSON {"purpose":"delete"} and note the returned nonce. Normal login still requests {} and uses POST /play/auth/google.
2. In a user-triggered flow, ask Google Identity Services / Android Credential Manager for a fresh signed ID token with THAT nonce (do not put tokens in URLs). Explicitly confirm account/data deletion in UI.
3. POST /play/auth/delete-account with {"confirm":true,"idToken":<new Google token>}. Native should send the current Play Authorization bearer; a mismatch is rejected. The authenticated web deletion flow can omit a Play bearer because the server verifies Google ID token and nonce, allowing deletion without installing the app. The web page must run on its authorized origin, prefer same-origin requests, avoid exposing/logging tokens, and show success only after {"ok":true}. For a GIS redirect POST, use official double-submit CSRF validation; for JS callback use nonce, CSP, same-origin fetch/cookie-free API. The dedicated Play service now serves this exact JS callback flow at /privacy/data-deletion. The unchanged legacy informational page is not a substitute. The verification button only obtains fresh proof; the separate permanent-delete button sends the deletion request. No token is placed in URLs, logs or browser storage.
4. Android clears only after server success: local session, Play-profile chat/settings and cached account artifacts. No delete of Google account.

Route error codes include confirmation_required (400), google_identity_invalid / google_challenge_invalid / play_auth_required (401), account_subject_mismatch (403), play_account_store_unavailable (503). A delete-purpose nonce cannot log in and a login nonce cannot delete. Client retries of consumed nonces fail closed.

Data-store failure never unlocks the owner/private routes. Production has no SQLite fallback. Hobby-instance disk cannot be considered durable and should not be used for Play account state. Backups/provider caches and deletion retention need accurate disclosure; do not promise instant removal from third-party model providers.

## Tests

Install locked Node v22 dependencies; npm run build. Run:
NODE_ENV=test APEX_ACTIVE_MODELS=all node --import tsx --test --test-concurrency=1 test/playAccess.test.ts test/playFirestore.test.ts
The new tests stub Google identity, model responses, Firestore transactions and network transport. They do not contact Google, providers, Render or production.


## Release and smoke-check sequence (no production or legacy mutation)

1. Publish the reviewed integrated commit as a dedicated Play branch based on exact 0e0ede10e84f0ee9dc4156abcb4ae17794332b85; do not merge to main and do not use the default Render Blueprint (it describes legacy apex-api).
2. In the dedicated Render APEX Play Hobby workspace only, manually create a Node Web Service linked to that exact branch (Frankfurt, Free, auto-deploy off). Root directory server; build npm ci && npm run build; start npm start; Node 22; health path /health; let Render supply PORT. Explicitly set NODE_ENV=production; set APEX_ISSUE_JOBS=false and do not attach legacy provider, GitHub, OAuth, R2 or voice credentials. Link the dedicated secret group; leave legacy token/enrollment unset. Do not describe owner-only local-disk service data as durable; callbacks and owner-feature dependencies need a separate isolated review.
3. In Google Auth Platform on the same Play Web OAuth client used for token audience, add the exact new HTTPS service origin (scheme + host, no path) to Authorized JavaScript origins. No redirect URI is necessary for GIS's JavaScript popup callback. The dedicated Android OAuth package/SHA and Google consent/test users are separate. Use the real Google Play app signing certificate as applicable, not just the upload cert.
4. GET /health should identify APEX Play, and GET /privacy/data-deletion should be public and show the Turkish action. Health does not verify a Firestore round trip. With an authorized disposable Google tester, exercise sign-in, install-independent web confirmation, session invalidation, and sign-in recreating an empty account. Never use the owner's real application account for destructive smoke tests.
5. Pass the exact HTTPS origin and Web OAuth client ID as APEX_PLAY_ACCOUNT_API_ORIGIN and APEX_PLAY_GOOGLE_CLIENT_ID to Android's Play bundle build. Existing CI workflow has a branch allowlist, creates only an unsigned verification AAB, and passes neither production audience nor origin. Do not represent its artifact as ready for Play. A separate controlled signed bundle must use APEX_PLAY_VERSION_CODE greater than Play Console's maximum plus auth-ready config, configured through the existing Gradle upload signing variables; never paste their values or use the debug key.
6. Use the new HTTPS origin's /privacy/data-deletion in Play Console only after the disposable-flow smoke check and privacy/data safety review. Claims are limited to the APEX Play identity store; dedicated owner service data and third-party data need accurate independent handling.

## Owner provisioning without credentials in chat

For the first isolated deploy only, set APEX_PLAY_OWNER_BOOTSTRAP=true and leave APEX_PLAY_OWNER_SUB unset. This mode never grants any owner privileges; the two settings are mutually exclusive. After registering the final HTTPS origin on the Play Web OAuth client, open /privacy/owner-setup and choose the owner Google account. Only a fresh nonce-bound Google assertion with the exact and verified owner email can receive its own subject in that browser; neither the assertion nor session is displayed. The unused bootstrap session is revoked best effort. Save the subject directly into APEX_PLAY_OWNER_SUB on the isolated Render server, then remove APEX_PLAY_OWNER_BOOTSTRAP and redeploy. The setup URL and enrollment-subject response are disabled thereafter. Repeat normal Google sign-in for a new owner session; previous bootstrap sessions remain members. Do not paste credentials into chat or inspect Firestore records for provisioning.
