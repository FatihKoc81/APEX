package com.apex.app

import androidx.compose.ui.graphics.Color
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Owner, 2026-12-24: "Bu çirkin eski görüntüsünü her yerden sil, bi daha asla görünmesin." */
class ApexLookTest {
    private val sources = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.toList()
    private fun purple(r: Int, g: Int, b: Int) = r > g + 13 && b > g + 13

    @Test fun oldScreensAreGoneFromTheCode() {
        assertTrue(sources.size > 20)
        val gone = listOf("fun ApexHome", "fun OwnerStartupGate", "Hey APEX: başlat", "Oturum kontrol ediliyor", "Oturum doğrulanıyor",
            "Başlamak için menüden giriş yap", "Hesaba bağlanılamadı")
        for (f in sources) for (old in gone) assertFalse("${f.name}: $old", f.readText().contains(old))
        // One drawer in the whole app: the current one.
        assertEquals(1, sources.sumOf { Regex("""\bModalNavigationDrawer\(""").findAll(it.readText()).count() })
    }
    @Test fun everyScreenUsesTheOneThemeAndNothingIsPurple() {
        for (f in sources) {
            val text = f.readText()
            if (f.name != "ApexTheme.kt") assertFalse(f.name, Regex("""\b(darkColorScheme|lightColorScheme|MaterialTheme)\(""").containsMatchIn(text))
            for (m in Regex("""0xFF([0-9A-Fa-f]{6})\b""").findAll(text)) {
                val v = m.groupValues[1].toInt(16)
                assertFalse("${f.name} ${m.value}", purple(v shr 16, v shr 8 and 255, v and 255))
            }
        }
        val c = ApexColors
        val roles: List<Color> = listOf(c.primary, c.onPrimary, c.primaryContainer, c.onPrimaryContainer, c.inversePrimary, c.secondary, c.onSecondary,
            c.secondaryContainer, c.onSecondaryContainer, c.tertiary, c.onTertiary, c.tertiaryContainer, c.onTertiaryContainer, c.background, c.onBackground,
            c.surface, c.onSurface, c.surfaceVariant, c.onSurfaceVariant, c.surfaceTint, c.inverseSurface, c.inverseOnSurface, c.outline, c.outlineVariant,
            c.surfaceBright, c.surfaceDim, c.surfaceContainer, c.surfaceContainerHigh, c.surfaceContainerHighest, c.surfaceContainerLow, c.surfaceContainerLowest)
        roles.forEachIndexed { i, x -> assertFalse("role $i", purple((x.red * 255).toInt(), (x.green * 255).toInt(), (x.blue * 255).toInt())) }
    }
    /** Owner, 2026-12-24: "Hey Apex'in sağındaki açma kapama butonunu oradan kaldır... O çizgiler mavi olsun Hey Apex açık olduğu zaman." */
    @Test fun heyApexRowHasNoSwitchAndOnlyRealListeningTurnsTheWavesBlue() {
        for (state in listOf("ready", "listening", "screen_paused", "paused", "woke")) assertEquals(state, HeyApexLook.ON, heyApexLook(state))
        assertEquals(HeyApexLook.OFF, heyApexLook("off")); assertEquals(HeyApexLook.OFF, heyApexLook("error")); assertEquals(HeyApexLook.PREPARING, heyApexLook("preparing"))
        assertEquals(AccentBlue, heyApexWaveColor(HeyApexLook.ON)); assertEquals(Apex642Lavender, heyApexWaveColor(HeyApexLook.OFF)); assertEquals(Apex642Lavender, heyApexWaveColor(HeyApexLook.PREPARING))
        val row = sources.single { it.name == "HeyApex.kt" }.readText()
        assertFalse(Regex("""\bSwitch\(""").containsMatchIn(row)); assertTrue(row.contains("heyApexPerson, null, tint = Apex642Lavender"))
    }
    /** Owner, 2026-12-24: "kayan ekran değil de ekranın belli yerlerinde butonlar olsun". */
    @Test fun antigravityIsItsOwnScreenAndNeverEndsTheSession() {
        val screen = sources.single { it.name == "OwnerAntigravityScreen.kt" }.readText()
        assertFalse(screen.contains("AlertDialog")); assertFalse(screen.contains("Dosyayı indir")); assertFalse(screen.contains("onSessionEnd")); assertFalse(screen.contains("Yenile\"")); assertTrue(screen.contains("BackHandler { desk.back() }"))
    }
    @Test fun chatsSurviveRestartBoundedAndWithoutForeignFields() {
        val open = MemberChat("chat-open-0001", listOf(MemberTurn("user", "Merhaba"), MemberTurn("assistant", "Selam", "report-id")))
        val many = listOf(open) + (1..60).map { MemberChat("chat-many-%04d".format(it), List(130) { n -> MemberTurn("user", "m$n") }) } + MemberChat()
        val (chats, id) = decodeOwnerChats(JSONObject(encodeOwnerChats(many, open.id).toString()))
        assertEquals(open.id, id); assertEquals(SAVED_CHATS, chats.size); assertEquals("Selam", chats.first().turns[1].text)
        assertTrue(chats.all { it.turns.size <= SAVED_TURNS && it.turns.isNotEmpty() }); assertEquals("m129", chats.last().turns.last().text)
        val (none, noId) = decodeOwnerChats(JSONObject("""{"chatId":"x","chats":[{"id":"../../x","turns":[{"role":"system","text":"a"}]}]}"""))
        assertTrue(none.isEmpty()); assertNull(noId)
    }
    @Test fun cachedModelListKeepsOnlyWhatTheHomeScreenDraws() {
        val kept = ownerConfigForCache(JSONObject("""{"providers":[{"id":"openai","configured":true,"model":"m","free":false,"balance":"1.25"}],"account":"x"}"""))
        assertFalse(kept.toString().contains("1.25")); assertFalse(kept.has("account")); assertTrue(kept.getJSONArray("providers").getJSONObject(0).getBoolean("configured"))
    }
    @Test fun storedSessionOpensTheWorkspaceEvenWhenTheShortTokenHasEnded() {
        val s = OwnerTestSession("apxownertest1." + "A".repeat(43), 1000, "Fixture", "dev_" + "B".repeat(43), 9000, "x")
        assertEquals(s.active(500) || s.renewable(500), s.usable(500)); assertFalse(s.usable(9001))
    }
    @Test fun exactDrawerUsesBundledTypefaceAndRealVectorGeometry() {
        val visual=sources.single{it.name=="ApexDrawer642.kt"}.readText()
        val screen=sources.single{it.name=="PlayAccountScreen.kt"}.readText()
        assertTrue(visual.contains("Font(R.font.siir_sans_600"))
        assertTrue(visual.contains("fontFamily=Apex646DrawerFont"))
        assertTrue(visual.contains("strokeLineWidth=1.55f"))
        assertTrue(visual.contains("Apex646Glyph.PUZZLE"))
        assertTrue(visual.contains("Apex646Glyph.TUNE"))
        assertTrue(visual.contains("apex646DrawerBackground"))
        assertTrue(screen.contains("Apex644Wordmark()"))
        assertTrue(screen.contains("Apex646Glyph.SEARCH"))
        assertTrue(screen.contains("Henüz kayıtlı sohbet yok."))
        assertTrue(screen.contains("ownerDrafts"))
        assertTrue(screen.contains("messagesScroll.scrollToItem(chat.turns.lastIndex)"))
    }

}
