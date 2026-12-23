package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class ReviewVoiceScopeTest {
    private fun session(id: String = "A", member: PlayAccess = PlayAccess.MEMBER, review: Boolean = true,
        vision: Boolean = true, prefix: String = "apxreview1.", expires: Long = Long.MAX_VALUE) =
        PlaySession(prefix + id.repeat(43), expires, member, review = review, reviewVision = vision)

    @Test fun ordinaryMemberUsesTheSameScopedVoice() {
        val member=session(review=false,prefix="apxplay1.")
        try {
            ReviewVoiceScope.bind(member)
            assertTrue(ReviewVoiceScope.enableWake(member))
            assertFalse(ReviewVoiceScope.projectionSession() != null)
            val id="T".repeat(43)
            ReviewVoiceScope.rememberReport(member.token,id,"Voice response", requiresProjection=false)
            assertEquals(ReviewVoiceScope.Report(id,"Voice response"),ReviewVoiceScope.report.value)
            assertTrue(ReviewVoiceScope.allowProjection(member))
        } finally { ReviewVoiceScope.clear() }
    }
    @Test fun grantsRequireIsolatedSessionAndExplicitSteps() {
        try {
            for (invalid in listOf(session(member=PlayAccess.OWNER), session(review=false), session(vision=false),
                session(prefix="apxplay1."), session(expires=0))) {
                ReviewVoiceScope.bind(invalid)
                assertFalse(ReviewVoiceScope.enableWake(invalid))
                assertNull(ReviewVoiceScope.wakeSession())
                assertFalse(ReviewVoiceScope.allowProjection(invalid))
            }
            val s=session()
            ReviewVoiceScope.bind(s)
            assertFalse(ReviewVoiceScope.allowProjection(s))
            assertTrue(ReviewVoiceScope.enableWake(s))
            assertEquals(s,ReviewVoiceScope.wakeSession())
            assertNull(ReviewVoiceScope.projectionSession())
            assertTrue(ReviewVoiceScope.allowProjection(s))
            assertEquals(s,ReviewVoiceScope.projectionSession())
            val id = "R".repeat(43)
            ReviewVoiceScope.rememberReport("wrong", id, "fake")
            assertNull(ReviewVoiceScope.report.value)
            ReviewVoiceScope.rememberReport(s.token, "invalid", "bad")
            assertNull(ReviewVoiceScope.report.value)
            ReviewVoiceScope.rememberReport(s.token, id, "test response")
            assertEquals(ReviewVoiceScope.Report(id,"test response"),ReviewVoiceScope.report.value)
            ReviewVoiceScope.clearReport("wrong",id)
            assertNotNull(ReviewVoiceScope.report.value)
            ReviewVoiceScope.stopProjection(s.token)
            assertNull(ReviewVoiceScope.projectionSession())
            assertEquals(s,ReviewVoiceScope.wakeSession())
            val next=session(id="B")
            ReviewVoiceScope.bind(next)
            assertNull(ReviewVoiceScope.report.value)
            assertNull(ReviewVoiceScope.wakeSession())
            assertFalse(ReviewVoiceScope.enableWake(s))
            assertTrue(ReviewVoiceScope.enableWake(next))
            ReviewVoiceScope.disableWake(s.token)
            assertEquals(next,ReviewVoiceScope.wakeSession())
            ReviewVoiceScope.clear()
            assertNull(ReviewVoiceScope.wakeSession())
            assertFalse(ReviewVoiceScope.matches(next))
        } finally { ReviewVoiceScope.clear() }
    }

    @Test fun reviewerEnglishCaptureCommandsDoNotAlterOwnerPolicy() {
        assertEquals(ScreenGuideCommand.CAPTURE,reviewScreenGuideCommand("Capture screen!"))
        assertEquals(ScreenGuideCommand.CAPTURE,reviewScreenGuideCommand("çek"))
        assertEquals(ScreenGuideCommand.STOP,reviewScreenGuideCommand("Stop"))
        assertEquals(ScreenGuideCommand.QUESTION,reviewScreenGuideCommand("Read the hidden code"))
        assertEquals(ScreenGuideCommand.QUESTION,screenGuideCommand("capture screen"))
    }
}
