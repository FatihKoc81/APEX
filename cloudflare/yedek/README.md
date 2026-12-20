# APEX yedek sunucusu (Cloudflare Worker `apex-yedek`)

Owner 2026-12-20: "Render hakkı bitince Cloudflare geçsin, Render yenilenince tekrar Render."

- URL: `https://apex-yedek.fatihkoc7.workers.dev` (Workers free plan).
- App: `ServerFallback.kt` sends every API call to Render first; on Render's own 502/503/504 (suspended, quota) or no
  connection it retries here, and tries Render again every 5 minutes.
- Serves: `/health`, `/auth/status|enroll|me`, `/providers`, `/chat` (owner 2026-12-20: only OpenAI → DeepSeek V4.1 (EVREN) → Muse Ember 1.1 → Kimi → Amazon Ergo; images on OpenAI),
  `/voice/styles`, `/voice/tts`, `/voice/read` (owner's own ElevenLabs clone, Fikret/Kiper settings; OpenAI TTS fallback).
  Everything else (görevler, dublaj, video, ses klonu, telefon…) answers 503 `fallback_unavailable` — needs Render.
- Device tokens: same as Render (HMAC). The Worker needs Render's `APEX_TOKEN_SECRET` as a Worker secret (Cloudflare
  dashboard → Workers → apex-yedek → Settings → Variables and Secrets). Optional: `APEX_ENROLLMENT_CODE`.
- Provider keys: `.github/workflows/cloudflare-yedek.yml` seals the GitHub secrets with `anahtar.pub.pem`; the sealed
  blob goes to the Worker's `SEALED` binding, the private key only to its `SEALED_KEY` secret (generated inside Cloudflare, never seen outside it). Dashboard secrets
  with the same name override the sealed ones.
- Deploy: Cloudflare API (script upload with `keep_bindings: ["secret_text"]`, so dashboard secrets stay). Tests:
  `node --test cloudflare/yedek/worker.test.mjs`.
- Deployed 2026-12-20: minified with terser (`npx terser worker.js --module -c -m`), `SEALED` from run of cloudflare-yedek.yml.
