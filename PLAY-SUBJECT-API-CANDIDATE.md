# Historical Play authenticated subject response candidate (DO NOT DEPLOY)

Base ec3c22a8999755c8b9c3a97a38ec2103be218799, prepare/apex-play-review-release.
The currently visible Render APEX service in the confirmed workspace uses
apex-oknl.onrender.com and exact commit 3782f488d6ca0c4cc52fdb58bf10d97bea5bf9bc;
its source tree does not contain the dedicated Play backend. APEX Play 702
explicitly uses apex-play-api.onrender.com and rejects the old owner origin.
No service named apex-play-api was found in the confirmed workspace. Therefore
this historical source is not verified as the deployed Play source. Do not
deploy this branch to either host. No role/enrollment/provider changes.

Minimal protocol candidate: add verified immutable Google subject to the
account presentation of the authenticated normal MEMBER only, derived from
the already validated server-side p.sub, never from request body/email.
Review and legacy owner sessions omit the new field. The Play Android
pairing candidate can require this field, after actual service source is
located and independently verified. Tests verify two member accounts stay
separate, owner-email impersonation remains a MEMBER with its own Google
subject, review gets no subject, legacy owner unchanged, and auth/me
matches the authenticated session. No production keys or deployment.

Before any live change: locate the exact actual apex-play-api service/
workspace/source commit, inspect current auth/me and sign-in route logic,
compare and rebase only this minimal field, run tests on isolated fixture,
review privacy and obtain authorization. Never use apex-oknl as Play fallback.
