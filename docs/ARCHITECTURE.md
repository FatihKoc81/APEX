# APEX Architecture

## Approved hybrid design
- **APEX MERKEZI** is the central task planner, agent manager, and work dispatcher.
- **OpenAI** is the primary executor when configured.
- **Gemini** is the expert/reviewer provider.
- **OmniRoute** is the model pool. If the Termux power module is online and its local OmniRoute health check succeeds, APEX routes through the phone. Otherwise it uses a configured remote OmniRoute endpoint or skips it.
- **FreeLLMAPI** and **9Router** are optional alternative routing providers.
- **Other providers** can be added through the provider registry.
- **Termux local power module** is optional: local OmniRoute bridge, device health, and a strict allow-list of local commands.

## Proposed safety rules (added as implementation defaults)
1. **Cloud first:** APEX's central API remains on Cloudflare; Termux is an optional connected worker, never a single point of failure.
2. **Safe local execution:** the cloud cannot send arbitrary shell commands. Only named, allow-listed operations can execute on the phone.
3. **Secrets stay server-side:** provider keys and device credentials never ship in the Android APK, browser, GitHub source, or GPT instructions.

## Availability behavior
- Termux heartbeat expires automatically after 45 seconds without contact.
- When Termux disconnects, local OmniRoute is marked unavailable; cloud providers continue.
- When Termux reconnects and local OmniRoute health is healthy, the local route becomes eligible again.
- The Termux agent polls the cloud; no inbound phone port or public phone IP is required.

## Implementation notes
- Cloudflare Worker uses KV as a lightweight mailbox and requires an `APEX_QUEUE` namespace binding.
- The current Termux queue is designed for one personal device/agent, not a distributed multi-agent fleet.
- Provider quotas, model availability, and OpenAI-compatible endpoint behavior depend on each provider.
