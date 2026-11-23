# APEX

Turkish-first, multi-provider AI command center: a Kotlin/Jetpack Compose Android client and a
Node.js/TypeScript API hosted on Render (`https://apex-oknl.onrender.com`).

## Architecture
- `android/` – Compose client. Talks only to the APEX API; never holds provider keys.
- `server/` – Express API: `/chat` multi-provider router with fallback, device auth, agent task worker.
- `cloudflare/` – optional OpenAI-compatible Worker gateway for Custom GPT Actions.
- `docs/` – architecture notes. Development rules live in [`CLAUDE.md`](CLAUDE.md).

## Providers (server-side env vars; configure any subset)
OpenAI (`OPENAI_API_KEY`), Anthropic Claude (`ANTHROPIC_API_KEY`), Google Gemini (`GEMINI_API_KEY`),
OpenRouter (`OPENROUTER_API_KEY`), Groq (`GROQ_API_KEY`), DeepSeek (`DEEPSEEK_API_KEY`),
FreeLLMAPI / OmniRoute / 9Router (`*_BASE_URL` + `*_API_KEY`). See `server/.env.example`.

## Run server
```bash
cd server
cp .env.example .env   # fill in at least one provider key and APEX_ENROLLMENT_CODE
npm install
npm run dev            # or: npm run build && npm start
npm test
```

## Android
CI builds a signed debug APK on every push to `main` touching `android/**` and publishes it as a
GitHub release (`apex-v<run>`); pull requests only build. To point the app at another server,
set `APEX_API_BASE_URL` as a Gradle property.
