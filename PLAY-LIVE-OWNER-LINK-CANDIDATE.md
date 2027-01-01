# Exact deployed Play API owner-link candidate (NO DEPLOY)

Base live SHA 4ce7f1fcb3953fe27fb2616aa3093d430aa5098c, branch
verify/apex-review-vision-614. The verified separate Render service is
apex-play-api, https://apex-play-api.onrender.com, auto-deploy off. The other
APEX Render host is not Play and must never be used as fallback.

This exact source already authorizes the owner's F TV nightly maintenance
commands using the verified Google subject (not email) against the configured
ownerSub even under publicOnly; review and ordinary accounts are denied. Public
MEMBER role and BYOK/legacy owner restrictions remain. This candidate reuses
that identical subject gate for an owner-link admission flag and endpoint.
No other member's subject is exposed. Review and legacy-owner sessions omit
the new flag and field. Current owner login/me remains MEMBER and adds only
ownerLinkEligible and its own verified immutable subject.

GET /play/owner-link/eligibility requires a current owner MEMBER session, returns
eligible + verified Google subject + explicit private Test consent requirement.
POST /play/owner-link/read accepts only profile.read, returns own Play display
name and existing verified FTV authorization status. It never pretends private
workspace is connected; it rejects team.read, connections.status.read, any
other scope, and arbitrary proxies. Existing owner FTV maintenance remains
unchanged. No provider keys, other user data, tokens, external calls, writes,
or new privilege are returned by these endpoints.

The separate private Test Worker owns the actual private workspace; its paired
device subject is distinct from Play Google identity. It must separately
verify the same approved immutable Google subject, signed Google nonce, new
Play device proof, and explicit cryptographic approval by the actual Test owner.
Do not send an existing Test token to Play or a Play token to the Worker; the
Android client rechecks active owner admission on the exact Play API origin
and the Worker verifies Google subject and Test-device approval independently.
This candidate does not mount the private Worker route. Real team/provider
status adapters remain private and require isolated verification and explicit
production rollout approval. No Render config, keys, or deployments changed.

Tests use isolated SQLite, synthetic auth and review credentials; check normal
user/reviewer/lookalike denial, owner member-only profile, no arbitrary scope,
logout and expiration, and existing public scope/FTV protections.
