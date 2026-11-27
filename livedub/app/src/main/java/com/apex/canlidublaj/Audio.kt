package com.apex.canlidublaj

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Pure audio helpers (no Android types, unit tested on the JVM). */
object Audio {
    /** 16-bit PCM mono WAV file bytes. */
    fun wav(pcm: ShortArray, sampleRate: Int): ByteArray {
        val data = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) data.putShort(s)
        val out = ByteArrayOutputStream(44 + pcm.size * 2)
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + pcm.size * 2); h.put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1)
        h.putInt(sampleRate); h.putInt(sampleRate * 2); h.putShort(2); h.putShort(16)
        h.put("data".toByteArray()); h.putInt(pcm.size * 2)
        out.write(h.array()); out.write(data.array())
        return out.toByteArray()
    }

    class Pcm(val samples: FloatArray, val sampleRate: Int)

    /** Reads a PCM16 WAV (what TextToSpeech.synthesizeToFile writes) into mono floats in -1..1. */
    fun readWav(bytes: ByteArray): Pcm? {
        if (bytes.size < 44 || String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var channels = 1; var rate = 0; var bits = 16
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4)
            var size = b.getInt(pos + 4)
            val body = pos + 8
            // Some engines stream the file and leave the data size at 0 or -1.
            if (id == "data" && (size <= 0 || body + size > bytes.size)) size = bytes.size - body
            if (id == "fmt ") {
                channels = b.getShort(body + 2).toInt().coerceAtLeast(1)
                rate = b.getInt(body + 4)
                bits = b.getShort(body + 14).toInt()
            } else if (id == "data") {
                if (bits != 16 || rate <= 0) return null
                val frames = size / (2 * channels)
                val out = FloatArray(frames)
                for (i in 0 until frames) {
                    var acc = 0f
                    for (c in 0 until channels) acc += b.getShort(body + (i * channels + c) * 2) / 32768f
                    out[i] = acc / channels
                }
                return Pcm(out, rate)
            }
            pos = body + size + (size and 1)
        }
        return null
    }

    /** Linear resampling (speech quality is enough for the dub voice). */
    fun resample(input: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to || input.isEmpty()) return input
        val n = (input.size.toLong() * to / from).toInt()
        val out = FloatArray(n)
        val step = from.toDouble() / to
        for (i in 0 until n) {
            val x = i * step
            val j = x.toInt()
            val f = (x - j).toFloat()
            val a = input[min(j, input.size - 1)]
            val c = input[min(j + 1, input.size - 1)]
            out[i] = a + (c - a) * f
        }
        return out
    }

    fun rms(x: ShortArray, from: Int = 0, to: Int = x.size): Double {
        if (to <= from) return 0.0
        var s = 0.0
        for (i in from until to) { val v = x[i].toDouble(); s += v * v }
        return sqrt(s / (to - from))
    }

    /**
     * Median fundamental frequency (Hz) of the voiced frames of 16 kHz speech, or 0 if none.
     * Normalised autocorrelation over 70–400 Hz on 40 ms frames.
     */
    fun medianPitch(pcm: ShortArray, sampleRate: Int = 16000): Double {
        val frame = sampleRate / 25
        val hop = frame / 2
        val minLag = sampleRate / 400
        val maxLag = sampleRate / 70
        val loud = max(400.0, rms(pcm) * 0.8)
        val found = ArrayList<Double>()
        var start = 0
        while (start + frame + maxLag < pcm.size) {
            if (rms(pcm, start, start + frame) >= loud) {
                var e0 = 0.0
                for (i in 0 until frame) { val v = pcm[start + i].toDouble(); e0 += v * v }
                val r = DoubleArray(maxLag + 1)
                var best = 0.0
                for (lag in minLag..maxLag) {
                    var c = 0.0; var e1 = 0.0
                    for (i in 0 until frame) {
                        val a = pcm[start + i].toDouble(); val b2 = pcm[start + i + lag].toDouble()
                        c += a * b2; e1 += b2 * b2
                    }
                    r[lag] = c / sqrt(e0 * e1 + 1e-9)
                    if (r[lag] > best) best = r[lag]
                }
                // Shortest lag close to the best peak (avoids picking 2× the period = an octave too low).
                var bestLag = 0
                if (best > 0.5) for (lag in minLag + 1 until maxLag) {
                    if (r[lag] >= best * 0.9 && r[lag] >= r[lag - 1] && r[lag] >= r[lag + 1]) { bestLag = lag; break }
                }
                if (bestLag > 0) found.add(sampleRate.toDouble() / bestLag)
            }
            start += hop * 2 // every other frame is enough and halves the cost
        }
        if (found.size < 3) return 0.0
        found.sort()
        return found[found.size / 2]
    }

    fun clip(v: Float): Short = (max(-1f, min(1f, v)) * 32767f).toInt().toShort()

    @Suppress("unused") fun peak(x: FloatArray): Float { var m = 0f; for (v in x) m = max(m, abs(v)); return m }
}
