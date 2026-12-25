package com.apex.app

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Owner, 2026-12-25: "Ben ona çek dediğim zaman ekran görüntüsü alacak... sonra ekranın neresinden... yardımcı olacak bana sesli olarak." */
class WakeOrderTest {
    private fun capture(text: String, question: String = "") {
        val o = wakeOrder(text); assertEquals(text, ScreenGuideCommand.CAPTURE, o.command); assertEquals(text, question, o.question)
    }
    @Test fun cekInAllTheWaysItIsSaidAndWritten() {
        for (t in listOf("çek", "Çek.", "ÇEK!", "Check", "check.", "cek", "çek çek", "Hey Apex çek", "Şimdi çek", "ekranı çek", "ekranın resmini çek", "ekran görüntüsünü çek",
            "ekran görüntüsü al", "çeker misin", "ekranı çeker misin?", "çek bakalım")) capture(t)
        capture("Çek, ekranın neresine basıyorduk?", "ekranın neresine basıyorduk?")
        capture("check nereye basacağım", "nereye basacağım")
    }
    @Test fun otherSentencesAreNotPictures() {
        for (t in listOf("Buradaki çek yazısı ne anlama geliyor?", "Kredi kartından para çek", "Ekranın neresinden yapıyorduk?", "bugün hava nasıl")) {
            assertEquals(t, ScreenGuideCommand.QUESTION, wakeOrder(t).command); assertEquals(t, wakeOrder(t).question)
        }
        assertEquals(ScreenGuideCommand.STOP, wakeOrder("dur").command); assertEquals(ScreenGuideCommand.STOP, wakeOrder("İptal.").command)
    }
    @Test fun screenQuestionsWithoutNewCaptureAreVoiceOnly() {
        for (t in listOf("Ekranın neresinden ne yapıyorduk?", "Nereye basayım", "O düğme hangisi"))
            assertEquals(ScreenGuideCommand.QUESTION, wakeOrder(t).command)
        val guide = File("src/main/java/com/apex/app/WakeScreenGuide.kt").readText()
        assertFalse(guide.contains("lastShot")); assertTrue(guide.contains("picture = null // consumed"))
        assertTrue(guide.contains("ScreenSendConsent.awaitReview")); assertTrue(guide.contains("allowRetry = seen == null"))
    }
    @Test fun aGuessedCekWinsOnlyOverAnotherShortWord() {
        assertEquals("çek", bestHeard(listOf("tek", "çek", "pek"))); assertEquals("tek", bestHeard(listOf("tek", "pek"))); assertNull(bestHeard(listOf("")))
        assertEquals("bugün hava nasıl", bestHeard(listOf("bugün hava nasıl", "çek")))
    }
    @Test fun oneShortWordIsKeptOnlyWhenAsked() {
        fun frame(loud: Boolean) = ByteArray(640).also { b -> if (loud) for (i in 0 until 320) { val v = if (i % 2 == 0) 5000 else -5000; b[i * 2] = v.toByte(); b[i * 2 + 1] = (v shr 8).toByte() } }
        fun run(c: UtteranceCollector623): ByteArray? {
            repeat(10) { assertNull(c.feed(frame(false))) }; repeat(15) { assertNull(c.feed(frame(true))) }
            var out: ByteArray? = null; repeat(60) { if (out == null) out = c.feed(frame(false)) }; return out
        }
        assertEquals(0, run(UtteranceCollector623())!!.size)
        assertEquals(15 * 640, run(UtteranceCollector623(brief = true))!!.size)
    }
    /** The bug: an Android speech error closed the talk without a word. No listening outcome may end it silently again. */
    @Test fun everyListeningFailureIsSpoken() {
        val guide = File("src/main/java/com/apex/app/WakeScreenGuide.kt").readText()
        val owner = guide.substringAfter("private fun ownerConversation").substringBefore("private fun ownerHear")
        assertTrue(owner.contains("say(session, heard.say)")); assertTrue(owner.contains("Seni duyamadım, tekrar söyle.")); assertTrue(owner.contains("screenFailureText"))
        assertFalse(owner.contains("listen(session)?"))
    }
    @Test fun screenHelpUsesExplicitAndroidPermissionAndPerFrameReviewOnly() {
        assertFalse(File("src/main/AndroidManifest.xml").readText().contains("ACCESSIBILITY"))
        assertFalse(File("src/ownerScreen/AndroidManifest.xml").exists())
        assertFalse(File("src/main/java/com/apex/app/ScreenEye.kt").exists())
        val owner = File("src/main/java/com/apex/app/HeyApex.kt").readText()
        assertTrue(owner.contains("createScreenCaptureIntent()")); assertTrue(owner.contains("ScreenShare.stop(activity)"))
        val consent = File("src/main/java/com/apex/app/ScreenSendConsent.kt").readText()
        assertTrue(consent.contains("FLAG_SECURE")); assertTrue(consent.contains("isEnabled = false")); assertTrue(consent.contains("if (noSensitiveContent.isChecked) settle(true)")); assertTrue(consent.contains("settle(true)")); assertTrue(consent.contains("settle(false)"))
        val share = File("src/main/java/com/apex/app/ScreenShareService.kt").readText()
        assertFalse(share.contains("latestImage")); assertTrue(share.contains("requested = null")); assertTrue(share.contains("cancelAll()"))
    }
}
