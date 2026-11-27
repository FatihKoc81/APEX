package com.apex.canlidublaj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class PureAudioTest {
    private fun tone(hz: Double, ms: Int, rate: Int = 16000, amp: Double = 8000.0) =
        ShortArray(rate * ms / 1000) { i -> (amp * sin(2 * PI * hz * i / rate)).toInt().toShort() }

    @Test fun wavRoundTrip() {
        val pcm = tone(220.0, 300)
        val back = Audio.readWav(Audio.wav(pcm, 16000))
        assertNotNull(back)
        assertEquals(16000, back!!.sampleRate)
        assertEquals(pcm.size, back.samples.size)
        assertEquals(pcm[100] / 32768f, back.samples[100], 1e-4f)
    }

    @Test fun resampleKeepsDuration() {
        val x = FloatArray(22050) { 0.5f }
        val y = Audio.resample(x, 22050, 48000)
        assertEquals(48000, y.size)
        assertEquals(0.5f, y[1234], 1e-6f)
    }

    @Test fun pitchOfLowAndHighVoices() {
        assertEquals(120.0, Audio.medianPitch(tone(120.0, 1000)), 6.0)
        assertEquals(230.0, Audio.medianPitch(tone(230.0, 1000)), 10.0)
        assertEquals(0.0, Audio.medianPitch(ShortArray(16000)), 0.0)
    }

    @Test fun segmenterCutsAtPauses() {
        val pieces = ArrayList<ShortArray>()
        val seg = Segmenter(onPiece = { p, _ -> pieces.add(p) })
        fun feed(x: ShortArray) { var i = 0; while (i + 320 <= x.size) { seg.onFrame(x.copyOfRange(i, i + 320)); i += 320 } }
        feed(ShortArray(16000))            // 1 s silence: nothing
        feed(tone(150.0, 3000))            // 3 s speech
        feed(ShortArray(16000))            // pause → one piece
        feed(tone(200.0, 9000))            // long speech → cut at 7 s, rest at the pause
        feed(ShortArray(32000))
        assertEquals(3, pieces.size)
        assertTrue(pieces[0].size in 16000 * 3..16000 * 4)
        assertTrue(pieces[1].size <= 16000 * 7)
    }

    @Test fun segmenterDropsClicks() {
        val pieces = ArrayList<ShortArray>()
        val seg = Segmenter(onPiece = { p, _ -> pieces.add(p) })
        fun feed(x: ShortArray) { var i = 0; while (i + 320 <= x.size) { seg.onFrame(x.copyOfRange(i, i + 320)); i += 320 } }
        feed(ShortArray(8000)); feed(tone(300.0, 100)); feed(ShortArray(48000))
        assertEquals(0, pieces.size)
    }

    @Test fun segmenterTakes48kInput() {
        val pieces = ArrayList<ShortArray>()
        val seg = Segmenter(onPiece = { p, _ -> pieces.add(p) })
        val speech = FloatArray(48000 * 3) { i -> (8000 * sin(2 * PI * 150 * i / 48000)).toFloat() }
        val silence = FloatArray(48000 * 2)
        for (chunk in listOf(silence, speech, silence)) { var i = 0; while (i < chunk.size) { val n = minOf(961, chunk.size - i); seg.feed48k(chunk.copyOfRange(i, i + n), n); i += n } }
        assertEquals(1, pieces.size)
        assertTrue(pieces[0].size in 16000 * 3..16000 * 4)
    }

    @Test fun speakersKeepTheirVoice() {
        val s = Speakers()
        val man = s.assign(110.0)
        val woman = s.assign(220.0)
        val man2 = s.assign(160.0 * 0.8) // another, clearly different man
        assertEquals(man.speakerId, s.assign(115.0).speakerId)
        assertEquals(woman.speakerId, s.assign(215.0).speakerId)
        assertTrue(!man.female && woman.female)
        assertNotEquals(man.speakerId, man2.speakerId)
        assertNotEquals(man.ttsPitch, man2.ttsPitch)
        assertEquals(woman.speakerId, s.assign(0.0).let { s.assign(222.0) }.speakerId)
    }

    @Test fun pcmQueueMixesInOrder() {
        val q = PcmQueue()
        q.add(FloatArray(3) { 1f }); q.add(FloatArray(2) { 2f })
        val out = FloatArray(4)
        assertTrue(q.read(out, 4))
        assertEquals(listOf(1f, 1f, 1f, 2f), out.toList())
        assertTrue(q.read(out, 4))
        assertEquals(listOf(2f, 0f, 0f, 0f), out.toList())
        assertTrue(!q.read(out, 4))
    }
}
