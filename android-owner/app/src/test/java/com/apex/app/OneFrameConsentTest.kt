package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class OneFrameConsentTest {
    @Test fun defaultsToNoSendEvenWhenScopeActive() {
        val c = OneFrameConsent(); assertTrue(c.pending()); assertFalse(c.consume(true))
        c.decide(true); assertFalse(c.consume(true))
    }
    @Test fun oneExplicitApprovalCanNeverBeReused() {
        val c = OneFrameConsent(); c.decide(true); assertFalse(c.pending()); assertTrue(c.consume(true)); assertFalse(c.consume(true))
    }
    @Test fun declineAndRevocationAreIrreversibleForThisFrame() {
        val denied = OneFrameConsent(); denied.decide(false); denied.decide(true); assertFalse(denied.consume(true))
        val revoked = OneFrameConsent(); revoked.decide(true); assertFalse(revoked.consume(false)); assertFalse(revoked.consume(true))
    }
}
