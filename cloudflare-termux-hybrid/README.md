# APEX MERKEZI — Hybrid Cloudflare + Termux

This folder implements the architecture shown in the approved APEX design:
- APEX MERKEZI: task routing and provider orchestration.
- OpenAI: primary executor (when configured).
- Gemini: expert/reviewer provider.
- OmniRoute: model pool; prefers the phone's local Termux endpoint while the power module is online, otherwise uses a configured remote endpoint.
- FreeLLMAPI and 9Router: optional fallback providers.
- Other providers can be added through the provider registry.
- Optional Termux power module: local health, safe device commands, and local OmniRoute bridge. APEX cloud chat remains available when Termux disconnects.

## Cloudflare setup
1. Create a KV namespace named `APEX_QUEUE` in Cloudflare Dashboard → Workers & Pages → KV.
2. Copy its namespace ID into `wrangler.toml` in place of the placeholder.
3. Create a Worker named `apex-merkezi-hybrid`; upload `worker.js` from this folder and deploy.
4. In Worker Settings → Bindings, bind the KV namespace as `APEX_QUEUE`.
5. In Settings → Variables and Secrets add these as **Secrets**:
   - `APEX_ACCESS_TOKEN`: long random secret used by Custom GPT and the Android app.
   - `TERMUX_DEVICE_TOKEN`: a different long random secret used only by Termux.
   - At least one of `OPENAI_API_KEY` or `GEMINI_API_KEY`.
   - Optional: `OMNIROUTE_API_KEY`, `OMNIROUTE_BASE_URL`, `FREELLM_API_KEY`, `FREELLM_BASE_URL`, `ROUTER9_API_KEY`, `ROUTER9_BASE_URL`.
6. Optional model variables: `OPENAI_MODEL`, `GEMINI_MODEL`, `OMNIROUTE_MODEL`, `FREELLM_MODEL`, `ROUTER9_MODEL`.
7. Deploy again after saving settings.

For OmniRoute remote URLs, use its OpenAI-compatible API root. The Worker appends `/chat/completions`. Do not use `127.0.0.1` as a Cloudflare secret URL; that address means the Cloudflare runtime itself.

## Termux setup (Android phone only)
Install Termux from a trusted source, then run:
```sh
pkg update -y && pkg install nodejs-lts termux-api -y
mkdir -p ~/apex-power && cd ~/apex-power
```
Copy `termux-agent.js` from this folder into `~/apex-power/termux-agent.js`.
Set your Worker URL and device token (replace the example values):
```sh
export APEX_WORKER_URL="https://YOUR-WORKER.YOUR-SUBDOMAIN.workers.dev"
export APEX_DEVICE_TOKEN="YOUR_TERMUX_DEVICE_TOKEN"
export OMNIROUTE_URL="http://127.0.0.1:8080"
node termux-agent.js
```
Keep Termux running. Android battery optimization may stop background work; exempt Termux from battery optimization if you want continuous availability. The module reconnects automatically after temporary network failures.

Optional Termux shortcuts:
```sh
mkdir -p ~/.termux
printf 'cd ~/apex-power && node termux-agent.js\n' > ~/start-apex-power.sh
chmod +x ~/start-apex-power.sh
```

## Custom GPT
1. In ChatGPT open GPTs → Create/Edit → Configure → Actions.
2. Paste `apex-openapi.yaml`.
3. Replace the server URL placeholder with the deployed Worker URL.
4. Set Authentication to API Key → Bearer and enter `APEX_ACCESS_TOKEN`.
5. Save and test `apexChat`.

Suggested GPT instructions:
"You are APEX. For AI requests, call apexChat and pass the conversation messages. Report the provider only from the returned apex.provider metadata. Never claim Termux is online unless the response confirms local_power_module=true. Never expose tokens or API keys."

## Local command safety
The cloud endpoint accepts only these Termux command identifiers: `device_status`, `battery_status`, `storage_status`, `wifi_status`, and `termux_info`. The agent maps these identifiers to fixed executable paths/arguments. It does not accept arbitrary shell text, scripts, file deletion, or unrestricted command execution.

## Endpoints
- `GET /health`: public service health.
- `POST /v1/chat/completions`: Custom GPT chat endpoint; requires APEX token.
- `POST /agent/heartbeat`, `/agent/poll`, `/agent/result`: Termux-only endpoints; require the separate device token.
- `GET /agent/status`: authenticated status for the APEX owner.
- `POST /agent/command`: authenticated queue for allow-listed local device commands.

The Termux power module is optional. When offline, local OmniRoute is skipped and cloud-configured providers continue in order. Actual availability depends on provider credentials, quotas, model access, and the local OmniRoute service.
