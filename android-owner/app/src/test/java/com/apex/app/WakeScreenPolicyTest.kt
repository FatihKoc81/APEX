package com.apex.app

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeScreenPolicyTest {
    @Test fun allFourConditionsMustPermitListening() {
        for (enabled in listOf(false, true)) for (on in listOf(false, true))
            for (locked in listOf(false, true)) for (covered in listOf(false, true)) {
                val expected = listOf(enabled, on, !locked, !covered).all { it }
                assertEquals(expected, canUseHeyApex(enabled, on, locked, covered))
            }
    }

    @Test fun onlyIntentionalCaptureCommandsRequestAScreenshot() {
        assertEquals(ScreenGuideCommand.CAPTURE, screenGuideCommand(" ÇEK! "))
        assertEquals(ScreenGuideCommand.CAPTURE, screenGuideCommand("Ekranı çek."))
        assertEquals(ScreenGuideCommand.QUESTION, screenGuideCommand("Buradaki çek yazısı ne anlama geliyor?"))
        assertEquals(ScreenGuideCommand.STOP, screenGuideCommand("İPTAL."))
    }
}
