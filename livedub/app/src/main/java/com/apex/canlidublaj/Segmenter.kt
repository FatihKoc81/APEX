package com.apex.canlidublaj

import kotlin.math.max

/**
 * Cuts the captured film sound into spoken pieces for Whisper: 48 kHz mono in, 16 kHz pieces out.
 * A piece ends at a pause once it is long enough, or at [maxMs] while people keep talking (or music plays).
 * Groq's free Whisper allows 20 requests a minute, so short lines are joined until [minMs].
 */
class Segmenter(
    private val minMs: Int = 2500,
    private val maxMs: Int = 7000,
    private val pauseMs: Int = 350,
    private val longPauseMs: Int = 1100,
    private val onPiece: (pcm: ShortArray, endedAtMs: Long) -> Unit,
) {
    private val rate = 16000
    private val frame = 320 // 20 ms at 16 kHz
    private val buf = ShortArray(rate * (maxMs / 1000 + 2))
    private var len = 0
    private val cur = ShortArray(frame)
    private var curLen = 0
    private var pending = FloatArray(0)
    private var floor = 300.0
    private var speechFrames = 0
    private var silentMs = 0
    private var active = false
    private val preRoll = ArrayDeque<ShortArray>()
    var clock: () -> Long = { System.currentTimeMillis() }

    /** 48 kHz mono samples in -32768..32767. */
    fun feed48k(x: FloatArray, n: Int) {
        // Box filter + decimate by 3 (crude low-pass, fine for speech recognition).
        val all = if (pending.isEmpty()) x.copyOf(n) else pending + x.copyOf(n)
        val usable = all.size / 3 * 3
        var i = 0
        while (i < usable) {
            val v = (all[i] + all[i + 1] + all[i + 2]) / 3f
            cur[curLen++] = v.coerceIn(-32768f, 32767f).toInt().toShort()
            if (curLen == frame) { onFrame(cur.copyOf()); curLen = 0 }
            i += 3
        }
        pending = all.copyOfRange(usable, all.size)
    }

    /** 16 kHz frames (used directly by tests). */
    fun onFrame(f: ShortArray) {
        val e = Audio.rms(f)
        val speech = e > max(floor * 2.2, 350.0)
        // Noise floor follows quiet parts quickly and loud parts very slowly (~40 s), so a steady music bed
        // stops counting as speech while dialogue over it (louder) still does.
        floor = if (e < floor) floor * 0.9 + e * 0.1 else floor * 0.9995 + e * 0.0005
        if (!active) {
            preRoll.addLast(f); if (preRoll.size > 10) preRoll.removeFirst()
            if (speech) {
                active = true; len = 0; speechFrames = 0; silentMs = 0
                for (p in preRoll) append(p)
                preRoll.clear()
                speechFrames = 1
            }
            return
        }
        append(f)
        if (speech) { speechFrames++; silentMs = 0 } else silentMs += 20
        val ms = len * 1000 / rate
        val enoughSpeech = speechFrames * 20 >= 400
        when {
            ms >= maxMs -> emit()
            silentMs >= pauseMs && ms >= minMs -> emit()
            silentMs >= longPauseMs -> if (enoughSpeech) emit() else reset()
        }
    }

    fun flush() { if (active && speechFrames * 20 >= 400) emit() else reset() }

    private fun append(f: ShortArray) {
        val n = minOf(f.size, buf.size - len)
        System.arraycopy(f, 0, buf, len, n); len += n
    }

    private fun emit() {
        // Drop the trailing silence beyond 200 ms.
        val trim = max(0, (silentMs - 200)) * rate / 1000
        val end = max(0, len - trim)
        val piece = buf.copyOf(end)
        reset()
        if (piece.size >= rate / 2) onPiece(piece, clock())
    }

    private fun reset() { active = false; len = 0; speechFrames = 0; silentMs = 0 }
}
