# APEX Owner Execution — isolated candidate

**Default: not connected and not deployed.** This directory does not change the APEX Android app, live Worker, GitHub release pipeline, production, Play, provider sign-in or any billing. All implementation tests use mocks or disposable Git repositories. No actual model has been invoked.

## Selected route: Google Antigravity Remote Agents (Android/web)

The owner selected Google Antigravity instead of owning a Linux machine. On the official service, personal Free accounts can start a cloud Agent on Android 14+ or the web. A new conversation receives a fresh environment. The owner may switch away while the native agent continues. Free is not an always-on scheduler and does not include cloud Automations. Remote CLI print mode and Gemini API-key authentication are not supported. There is no documented unattended remote-start API we can use here.

Official path: [Antigravity Remote Agents](https://antigravity.google/docs/remote-agents/) · [Open official web app](https://antigravity.google.com/) · [Terms](https://antigravity.google/terms/).

**First owner action (one at a time):** open the official web/app, sign in with the personal Google account if prompted, and start a Remote project using the intended owner repository and exact candidate branch. Authorize GitHub only through the official Google/GitHub consent UI. Choose **Request Review**, not Turbo. Do not attach signing/vault repositories, private credentials, production secrets, or unrelated data. Stop if Google proposes a charge.

The native Antigravity agent can edit the selected repo in its own cloud session. APEX continues to be manager and deterministic validation coordinator. Do not call Antigravity a Codex or Claude subscription connection. Direct Codex Plus and Claude Pro are distinct provider eligibility/authentication checks; they remain unverified. Antigravity's own available models are subject to its own plan and model-specific terms/retention; no claimed exact Opus version.

### Manual proposal bridge

`antigravity_remote_bridge.py` is a local utility for the **owner-started official** Remote Agent project. It never logs in, calls a provider, pushes Git, signs APKs or contacts a server. The supplied task packet is an owner-authorized proposal only, not externally trusted instructions. The schema is aligned with the bounded execution candidate; an Antigravity engine is deliberately distinct from Codex or Claude.

1. APEX's isolated Worker candidate now implements **paired-owner manual handoff**: `GET /owner-test/antigravity-remote/status`, `POST /prepare`, `/intake`, `/cancel` under that prefix. It is OFF until separately reviewed/deployed and `APEX_CF_TEST_AG_REMOTE_MANUAL_APPROVED=true` for exact `APEX_CF_TEST_AG_REMOTE_PROJECT_REPO=FatihKoc81/APEX`. It requires APEX's own approved GitHub candidate permission, exact source ref and CI profile, and explicit owner file scope. The Remote project's GitHub network credential is never transferred to APEX. Prepare returns the exact packet below plus status `owner_remote_session_required`; no Google call, agent start, commit or live publication. Pass only through the paired owner flow, not public chat or a shared repository.
2. In the official Remote project, ensure the repo root and exact selected candidate source commit ref. A copy of this small, reviewed utility can be supplied to that project as an uploaded code resource or a dedicated isolated branch—not inserted into an app's main branch.
3. Prepare the prompt with the local terminal, using known owner-provided job packet:
   ```
   python3 antigravity_remote_bridge.py prepare --packet /tmp/owner-job.json --repo /path/to/repo --output /tmp/owner-remote-prompt.json
   ```
   Review the prompt. The owner explicitly submits it to the native Remote Agent under Request Review. The agent edits only the listed paths, without git add/commit/push or external provider access.
4. Collect a proposed patch:
   ```
   python3 antigravity_remote_bridge.py collect --packet /tmp/owner-job.json --repo /path/to/repo --output /tmp/owner-proposal.json
   ```
   The utility checks HEAD, branch, actual source blob content, clean baseline, allowed paths, no staged/destructive changes, symlink/type/mode changes, binary file rejection, patch size, sensitive content heuristics, and git diff --check. It outputs existing old/new texts with exact path and lease, never executable commands. No direct publishing. Upload the resulting JSON to APEX's paired-owner `/intake` with `{ "approved": true, "proposal": <the complete collected object> }`. APEX verifies exact lease/owner, allowed paths, original texts and current pinned source read-only; state `proposal_scope_verified` is scope validation only, not proof of actual provider invocation, test success, Git commit or APK. Independent review, actual candidate write, deterministic CI and protected APK signing still require existing verified authority. Play is always separate and requires explicit instruction.
5. If a run is blocked or quota is exhausted, stop, report, and wait; do not switch to paid APIs, re-login, pool accounts, or retry as another user.

Packet shape (example values only, no actual credential, source or lease):
```json
{
  "id":"runner_<64 lowercase hex>",
  "lease":"<43-character base64url lease>",
  "engine":"antigravity_remote",
  "role":"writer",
  "repo":"FatihKoc81/APEX",
  "sourceRef":{"sourceBranch":"candidate/example","sourceSha":"<40 hex>" },
  "approvedScope":{"mode":"proposal_only","files":["app/example.kt"]},
  "files":[{"path":"app/example.kt","content":"<exact old text or null for approved missing file>"}],
  "prompt":"Owner task",
  "instruction":"Manager bounded implementation instruction",
  "evidence":null,
  "timeoutMs":600000,
  "subscriptionOnly":true,
  "noApiFallback":true
}
```

Google Remote Agents officially support per-project Network secrets, but that is not a documented free remote dispatch API. The manual candidate never accepts them: no remote `/poll` or `/complete` endpoint, no constant heartbeat, no automatic session start, no Google OAuth token, ChatGPT/Claude credential, owner bearer or signing key transferred to Google. `/cancel` cancels only the local handoff record; it cannot assert remote session cancellation.

## Dormant personal execution adapter (not selected hosting)

`runner.py` implements the bounded proposal-only contract for an **eligible, owner-controlled personal host** and official unmodified Codex CLI / optionally permitted direct Claude Code review. It is not an always-on service, not an external inference proxy, and not configured on the Dot computer, Render, GitHub Actions, or Antigravity Remote Agents. The user chose Antigravity, so do not provision a Linux VM. This implementation remains dormant unless the owner explicitly requests an eligible personal-host route and applicable provider terms/permissions are satisfied.

- [OpenAI sign-in eligibility](https://developers.openai.com/siwc/token-sharing-open-source) and [Codex platform](https://developers.openai.com/blog/codex-as-a-platform). Actual official login status must report native ChatGPT sign-in, never API-key auth. Native CLI must be installed and owner-authenticated directly on the eligible host. No token is read or moved by APEX.
- [Claude Code legal requirements](https://code.claude.com/docs/en/legal-and-compliance), [native CLI](https://code.claude.com/docs/en/cli-reference). Commercial eligibility for hosted product integration and direct owner login are required before the option can be advertised. Exact `claude-opus-5-6` must be available; unverified/substituted native model receipts are rejected. No raw tokens, gateway, subscription proxy or paid fallback.
- Explicit local confirmation before any polling and before the exact job; one bounded job, no retry or background loop. Dedicated APEX runner token only in owner-local mode-0600 file, never passed to provider subprocess. No deployment, no external Git writes, no source outside approved files. Claude is read-only review/analysis, Codex writes disposable selected files, results are bounded proposals. Actual provider sessions are **not verified**.
- For any eventual personal host, use a dedicated isolated non-root OS user, supported official CLI/OS/architecture, no other private files or credentials, secure network and updates. No provider tokens in environment, config, task packet or Worker. API usage and paid fallback disallowed. The native model tool sandbox is configured with approval disabled for unsafe escalation and network tools disabled; review has read-only/no tools as applicable.

## Tests

```
python3 -m unittest test_runner.py test_antigravity_remote_bridge.py
```

36 bounded runner tests + 14 actual disposable Git bridge tests = 50. No providers or network contacted. Coverage includes no API fallback, explicit owner gating, exact commit/path allowlists, unknown/duplicate/protected/sensitive paths, source limits, real timeout, same-job idempotency, bounded output, review scope, existing/missing file patches, real Git changed/dirty/staged/branch/mode/symlink rejection, and no commit. A live Antigravity job/candidate pairing, provider eligibility and actual owner sign-in remain unverified.
