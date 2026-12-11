import { test } from "node:test";
import assert from "node:assert/strict";
import { resolveTurnStatus, hasBlockEvidence, MAX_UNPROVEN } from "../src/blockguard.js";

test("BLOCKED without evidence continues", () => {
  const r = resolveTurnStatus("BLOCKED", "list_files ok, RESET-NIGHT okundu", true, 0);
  assert.equal(r.status, "CONTINUE"); assert.equal(r.overridden, true); assert.equal(r.unproven, 1);
});
test("BLOCKED with token error stands", () => {
  assert.equal(resolveTurnStatus("BLOCKED", "Hata: Bad credentials", true, 0).status, "BLOCKED");
  assert.equal(resolveTurnStatus("BLOCKED", "GitHub HTTP 403 forbidden", true, 0).status, "BLOCKED");
});
test("no executor counts as evidence", () => { assert.ok(hasBlockEvidence("", false)); });
test("repeated unproven blocks are accepted at the cap", () => {
  assert.equal(resolveTurnStatus("BLOCKED", "", true, MAX_UNPROVEN - 1).status, "BLOCKED");
});
test("other statuses reset the counter", () => {
  assert.deepEqual(resolveTurnStatus("CONTINUE", "", true, 2), { status: "CONTINUE", unproven: 0, overridden: false });
});
