package com.apex.canlidublaj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeTtsTest {
    @Test fun gecBilinenDeger() {
        // 2024-01-01T00:00:00Z → Windows ticks 133485408000000000 (edge-tts ile aynı formül)
        val g = EdgeTts.gec(1704067200000L)
        assertEquals(64, g.length)
        val beklenen = java.security.MessageDigest.getInstance("SHA-256").digest("1334854080000000006A5AA1D4EAFF4E9FB37E23D68491D6F4".toByteArray()).joinToString("") { "%02X".format(it) }
        assertEquals(beklenen, g)
    }
    @Test fun ssmlSesVeKacis() {
        val x = EdgeTts.ssml("Tom & Jerry <geldi>", female = false, rank = 1, speed = 1.2f)
        assertTrue(x.contains("AhmetNeural")); assertTrue(x.contains("Tom &amp; Jerry &lt;geldi&gt;")); assertTrue(x.contains("pitch='-5Hz'"))
        assertTrue(EdgeTts.ssml("a", true, 0, 1f).contains("EmelNeural"))
    }
}
