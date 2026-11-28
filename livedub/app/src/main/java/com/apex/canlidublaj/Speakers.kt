package com.apex.canlidublaj

import kotlin.math.abs

/**
 * Tells speakers apart by voice pitch so each character keeps one Turkish voice: men low, women high,
 * and different people get different voices / pitch settings. Not a voice clone (that needs a GPU server).
 */
/** Erkek/kadın sınırı (Hz). Sahip 2026-11-29: iki erkek konuşurken birine kadın sesi veriliyordu; 165 Hz yüksek sesle
 * konuşan erkekleri kadın sayıyordu. */
private const val ESIK = 185.0

class Speakers(private val max: Int = 6) {
    data class Speaker(val id: Int, var pitchHz: Double, var count: Int, var lastUsed: Long) {
        val female get() = pitchHz >= ESIK
    }
    /** TTS settings for one line. */
    data class Voice(val speakerId: Int, val female: Boolean, val voiceIndex: Int, val ttsPitch: Float)

    private val list = ArrayList<Speaker>()
    private var nextId = 0
    private var tick = 0L
    private var last: Speaker? = null

    fun reset() { list.clear(); nextId = 0; last = null }

    fun assign(pitchHz: Double): Voice {
        tick++
        val s = if (pitchHz <= 0) last ?: create(140.0) else match(pitchHz) ?: create(pitchHz)
        if (pitchHz > 0) { s.pitchHz = (s.pitchHz * s.count + pitchHz) / (s.count + 1); s.count = minOf(s.count + 1, 20) }
        s.lastUsed = tick
        last = s
        // Same-gender speakers ranked by order of appearance: 0, 1, 2… → different voice + pitch.
        val rank = list.filter { it.female == s.female }.sortedBy { it.id }.indexOf(s).coerceAtLeast(0)
        val pitch = if (s.female) 1.05f + 0.1f * (rank % 3) else 0.9f - 0.08f * (rank % 3)
        return Voice(s.id, s.female, rank, pitch)
    }

    private fun match(p: Double): Speaker? =
        list.filter { abs(it.pitchHz - p) / it.pitchHz <= 0.12 && (it.female == (p >= ESIK)) }
            .minByOrNull { abs(it.pitchHz - p) }

    private fun create(p: Double): Speaker {
        if (list.size >= max) list.remove(list.minByOrNull { it.lastUsed })
        return Speaker(nextId++, p, 0, tick).also { list.add(it) }
    }
}

/**
 * Voices for a prepared film: characters ranked by how much they speak, so the main ones get clearly different
 * voices; men low, women high, unknown speakers a neutral narrator voice.
 */
fun castVoices(speakers: List<Pair<String, String>>): Map<String, Speakers.Voice> {
    val out = HashMap<String, Speakers.Voice>()
    var men = 0; var women = 0
    speakers.forEachIndexed { id, (name, g) ->
        out[name] = when (g) {
            "f" -> { val r = women++; Speakers.Voice(id, true, r, 1.05f + 0.1f * (r % 3)) }
            "m" -> { val r = men++; Speakers.Voice(id, false, r, 0.9f - 0.08f * (r % 3)) }
            else -> Speakers.Voice(id, false, 0, 1.0f)
        }
    }
    return out
}
