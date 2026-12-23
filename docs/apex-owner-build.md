# APEX owner Test build (separate from normal/Play)

The `android-owner/` Gradle project is intentionally isolated. It targets `com.fatihkoc.apexassistant.test`, not the existing legacy `android/` application or the Play upload. The latter projects, their application IDs, keys and release workflows are untouched.

For local verification with Node 22 and JDK 17, Android SDK 36, Gradle 8.11.1:

- `cd server && npm ci && npm run build && npm test && node --test src/ownerTest/*.test.mjs`
- `cd android-owner && gradle --no-daemon :app:testReleaseUnitTest :app:bundleRelease`

The pinned Vosk model may be supplied through `APEX_WAKE_MODEL_ARCHIVE`; the build verifies the digest and exact size. The default version code is for **unsigned validation only**. Explicit signed Test release preparation uses `APEX_OWNER_TEST_VERSION_CODE` (monotonic), the verified public Google OAuth client ID and account API origin through existing `APEX_PLAY_GOOGLE_CLIENT_ID` and `APEX_PLAY_ACCOUNT_API_ORIGIN` configuration; no Play upload key or release secret is included. The separate protected Test release process supplies verified owner routing configuration plus the genuine Test signature outside this repository. Do not publish unsigned validation output as an upgrade.

Owner multi-agent service remains opt-in and only mounted behind enrolled Google owner authorization. Its provider keys and GitHub credentials are server-only; the Firestore task queue uses authenticated encryption and stale leases are recovered. Default task/daily paid budgets are zero; configure budgets and approve individual task spending. Unsupported external actions are blocked rather than reported as completed. Existing member/reviewer endpoints and legacy UI are separate.

Verification fixture credentials, mock providers and disposable APK signing are not production source. No live provider, Play upload or paid activation is implied by test completion.

Voice transport is Gemini Live Free only, with owner authentication and input-transcript gating. There is no paid OpenAI voice or separate paid transcription. Android fallback uses its existing speech recognition/installed offline TTS; free-model task routing remains separate from voice and model quota limits.

Recent task state retains 12 active/recent rows; completed lease-free tasks move atomically to separate owner-encrypted archive documents without deletion. Older history is explicitly paginated; archive request IDs, receipts, detail/retry, and verified APK references remain available. Existing free Firestore quota still applies; no billing service is enabled here.

The permanent read-only Android owner CI builds JVM tests and unsigned APK on owner paths only, verifies package/digest, and retains a short-lived bounded artifact. It cannot publish or sign. Signed Test artifacts require the separate protected release approval/process; unsigned artifact is not installable and the task adapter rejects it as a completed APK.
