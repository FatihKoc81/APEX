package com.apex.canlidublaj

/**
 * Decides which dub lines are due at the film's current position. A jump (seek, skip intro, rewind)
 * re-finds the place; lines missed by more than [lateMs] are skipped so the dub never runs behind.
 */
class CueClock(private val starts: LongArray, private val leadMs: Long = 60, private val lateMs: Long = 1200) {
    var next = 0; private set
    private var last = Long.MIN_VALUE

    data class Tick(val jumped: Boolean, val due: List<Int>)

    fun tick(pos: Long): Tick {
        val jumped = last == Long.MIN_VALUE || pos < last - 400 || pos > last + 2500
        if (jumped) next = firstAtOrAfter(pos - lateMs)
        last = pos
        val due = ArrayList<Int>(2)
        while (next < starts.size && starts[next] <= pos + leadMs) {
            if (pos - starts[next] <= lateMs) due.add(next)
            next++
        }
        return Tick(jumped, due)
    }

    fun reset() { last = Long.MIN_VALUE }

    private fun firstAtOrAfter(t: Long): Int {
        var lo = 0; var hi = starts.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (starts[m] < t) lo = m + 1 else hi = m }
        return lo
    }
}

/** Speech rate that fits [chars] of Turkish (~14 chars/s at 1.0) into [slotMs]. */
fun fitRate(chars: Int, slotMs: Long): Float = (chars / 14.0 * 1000 / maxOf(700L, slotMs)).coerceIn(1.0, 1.6).toFloat()

object PlayServiceTitle {
    /** "Inception (2010)" vs "Inception" → match; used to prefer the right film app when several play. */
    fun score(a: String, b: String): Int {
        fun words(x: String) = x.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()
        return words(a).intersect(words(b)).size
    }
}
