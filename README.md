# APEX

Android + backend starter for a multi-provider AI orchestration system.

## Architecture
- `android/`: Kotlin + Jetpack Compose Android client.
- `server/`: Node.js/TypeScript API and durable orchestration worker.
- `cloudflare-termux-hybrid/`: Cloudflare APEX central gateway, Custom GPT Action schema, and optional Termux local power module.
- `docs/`: architecture and provider setup notes.

## Hybrid APEX Merkezi
See [Cloudflare + Termux hybrid setup](cloudflare-termux-hybrid/README.md). Cloudflare is the always-available center and Termux is an optional connected local power module. The architecture includes OpenAI, Gemini, OmniRoute, FreeLLMAPI, 9Router, and extension points for additional providers. Provider credentials remain server-side; local Termux commands are restricted to an allow-list.

## Existing backend
The hybrid gateway is an additive deployment path. It does not replace the existing Render service or automatically change Android app configuration.
