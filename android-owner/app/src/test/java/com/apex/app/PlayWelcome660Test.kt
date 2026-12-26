package com.apex.app
import org.junit.Assert.*
import org.junit.Test
class PlayWelcome660Test{
    @Test fun profileNamePunctuationAndLocale(){
        assertEquals("Fatih KOÇ\nNasıl yardımcı olabilirim?",playWelcomeText660(" Fatih Koç. "))
        assertEquals("İpek IŞIK\nNasıl yardımcı olabilirim?",playWelcomeText660("İpek Işık"))
        assertEquals("Ada\nNasıl yardımcı olabilirim?",playWelcomeText660("Ada..."))
        assertEquals("Nasıl yardımcı olabilirim?",playWelcomeText660(null))
        assertEquals("Nasıl yardımcı olabilirim?",playWelcomeText660("  ... "))
        assertEquals("Deniz Can YILMAZ\nNasıl yardımcı olabilirim?",playWelcomeText660("Deniz   Can Yılmaz"))
    }
}
