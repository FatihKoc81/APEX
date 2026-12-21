# Android APEX Play Google sign-in candidate

This branch intentionally fails closed without configuration. It does not enable production, deploy a server, or publish any APK.

- Set `APEX_PLAY_ACCOUNT_API_ORIGIN` (dedicated HTTPS Play server, not legacy Render or Worker), and `APEX_PLAY_GOOGLE_CLIENT_ID` (Web OAuth client ID; **not** a secret). The backend must validate the same audience and nonce and issue its own session.
- In Google Cloud configure the Web OAuth client and an Android OAuth client for `com.fatihkoc.apexassistant`, using the certificate SHA-1 used on the installed build (Play App Signing certificate for Play deliveries). Use only registered synthetic Google accounts in testing mode if necessary.
- The backend must return its verified account display name and owner/member capabilities. An absent name shows a neutral avatar. Owner entitlement is determined exclusively on the server.
- Signed-out drawer footer **Giriş yap** opens the native Google chooser; signed-in footer initials open Settings. Members can configure only DeepSeek/Kimi through their own key, no default service, owner connectors, or payments. Member chats in this candidate live in memory for the current app session.
- The dedicated origin must provide `/privacy/data-deletion` for the Data Controls link (the separate deletion change must be staged first). No device token, provider key, or account identifier is attached to that external link.
- Acceptance: check drawer/cancel with no login, then verify owner and non-owner on two Android phones through Play test with production providers disabled. Check no model with no key; use a synthetic provider in the end-to-end test. Verify logout, an expired session, and account switch. Do not connect a live paid provider during validation.
