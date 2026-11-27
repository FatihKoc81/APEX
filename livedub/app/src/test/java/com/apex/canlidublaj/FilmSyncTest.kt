package com.apex.canlidublaj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmSyncTest {
    private val starts = longArrayOf(1000, 4000, 4500, 9000, 60_000)

    @Test fun linesComeDueAtTheirStart() {
        val c = CueClock(starts)
        assertEquals(emptyList<Int>(), c.tick(500).due)
        var p = 500L
        val got = ArrayList<Int>()
        while (p < 10_000) { p += 40; got += c.tick(p).due }
        assertEquals(listOf(0, 1, 2, 3), got)
    }

    @Test fun seekForwardSkipsAndSeekBackReplays() {
        val c = CueClock(starts)
        c.tick(900); c.tick(1000)
        val fwd = c.tick(59_990)
        assertTrue(fwd.jumped)
        assertEquals(listOf(4), fwd.due)
        val back = c.tick(3_990)
        assertTrue(back.jumped)
        assertEquals(listOf(1), back.due) // 4000 ≤ 3990 + 60
    }

    @Test fun startingMidLineSkipsLinesTooLate() {
        val c = CueClock(starts)
        // Film already at 6 s when the dub starts: 4.0 and 4.5 s lines are too late, nothing plays until 9 s.
        assertEquals(emptyList<Int>(), c.tick(6000).due)
        assertEquals(3, c.next)
        val c2 = CueClock(starts)
        assertEquals(listOf(1, 2), c2.tick(4700).due) // within 1.2 s: still spoken
    }

    @Test fun rateFitsTheSlot() {
        assertEquals(1.0f, fitRate(10, 3000), 0.001f)
        assertEquals(1.6f, fitRate(80, 1000), 0.001f)
        assertTrue(fitRate(30, 1800) in 1.1f..1.3f)
    }

    @Test fun castGivesMainCharactersDifferentVoices() {
        val v = castVoices(listOf("Cobb" to "m", "Ariadne" to "f", "Arthur" to "m", "Mal" to "f", "?" to "?"))
        assertTrue(!v["Cobb"]!!.female && v["Ariadne"]!!.female)
        assertNotEquals(v["Cobb"]!!.ttsPitch, v["Arthur"]!!.ttsPitch)
        assertNotEquals(v["Ariadne"]!!.voiceIndex, v["Mal"]!!.voiceIndex)
        assertEquals(1.0f, v["?"]!!.ttsPitch, 0f)
    }

    @Test fun titlesMatchLoosely() {
        assertEquals(1, PlayServiceTitle.score("Inception (2010)", "Inception"))
        assertEquals(0, PlayServiceTitle.score("Dune", "Inception"))
    }
}
