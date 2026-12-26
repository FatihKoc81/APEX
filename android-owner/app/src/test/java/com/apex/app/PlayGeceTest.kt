package com.apex.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayGeceTest {
    @Test fun showsLastNight() {
        val v=PlayGece(true,"2026-12-27",false,"Yeni hata yok, hiçbir şey değişmedi.")
        assertEquals("27 Aralık gecesi: Yeni hata yok, hiçbir şey değişmedi.",playGeceText(v))
        assertEquals("Henüz bir gece çalışmadı.",playGeceText(PlayGece(true,"",false,"")))
        assertEquals("Şu an çalışıyor.",playGeceText(v.copy(running=true)))
        assertEquals("Sonuç yazılmadı.",playGeceText(PlayGece(false,"2026-99-27",false,"")))
    }
    @Test fun readsServerAnswer() {
        val v=parsePlayGece(org.json.JSONObject("""{"acik":false,"sonGece":{"gece":"2026-12-27","durum":"bitti","ozet":" a  b "}}"""))
        assertFalse(v.open);assertFalse(v.running);assertEquals("a b",v.summary)
        assertTrue(parsePlayGece(org.json.JSONObject("""{"acik":true,"sonGece":null}""")).night.isEmpty())
    }
}
