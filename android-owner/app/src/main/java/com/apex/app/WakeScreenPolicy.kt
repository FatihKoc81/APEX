package com.apex.app

import java.util.Locale

internal fun canUseHeyApex(enabled: Boolean, screenOn: Boolean, locked: Boolean, covered: Boolean): Boolean =
    enabled && screenOn && !locked && !covered

internal enum class ScreenGuideCommand { CAPTURE, STOP, QUESTION }

internal fun screenGuideCommand(text: String): ScreenGuideCommand =
    when (text.trim().lowercase(Locale.forLanguageTag("tr")).trimEnd('.', '?', '!').trimEnd()) {
        "çek", "ekranı çek", "ekran görüntüsünü çek", "ekran görüntüsü al" -> ScreenGuideCommand.CAPTURE
        "dur", "durdur", "vazgeç", "iptal", "dinlemeyi kapat" -> ScreenGuideCommand.STOP
        else -> ScreenGuideCommand.QUESTION
    }

/** What the owner said after "Hey APEX". "çek" may carry the question in the same breath: "çek, nereye basıyorduk?" */
internal data class WakeOrder(val command: ScreenGuideCommand, val question: String)

private val trLocale = Locale.forLanguageTag("tr")
// Recognizers also write the single syllable "çek" as "check" or "cek" (owner's own dictation, 2026-12-25).
private val snapWords = setOf("çek", "cek", "check", "chek", "çeker", "çeksene")
private val beforeSnap = setOf("hey", "apex", "şimdi", "hadi", "tamam", "ekranı", "ekranımı", "ekran", "görüntüsü", "görüntüsünü", "görüntü", "ekranın", "resmini", "resim")
private val afterSnap = setOf("misin", "mısın", "bakalım", "bakayım", "lütfen", "apex", "ekranı", "ekranımı", "şunu", "bunu", "hadi", "çek", "check")

internal fun wakeOrder(text: String): WakeOrder {
    val clean = text.trim()
    if (screenGuideCommand(clean) == ScreenGuideCommand.STOP) return WakeOrder(ScreenGuideCommand.STOP, "")
    if (screenGuideCommand(clean) == ScreenGuideCommand.CAPTURE) return WakeOrder(ScreenGuideCommand.CAPTURE, "")
    val words = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
    val bare = words.map { w -> w.lowercase(trLocale).trim { !it.isLetterOrDigit() } }
    var i = 0
    while (i < bare.size && i < 5 && bare[i] in beforeSnap) i++
    if (i >= bare.size || bare[i] !in snapWords) return WakeOrder(ScreenGuideCommand.QUESTION, clean)
    var j = i + 1
    while (j < bare.size && bare[j] in afterSnap) j++
    return WakeOrder(ScreenGuideCommand.CAPTURE, words.drop(j).joinToString(" "))
}

/** A later question goes back to the last picture only when it is about the screen. */
internal fun asksAboutScreen(text: String): Boolean =
    Regex("ekran|nere[ydsl]|bas(?:ıyor|ayım|acağ|acak|malı|ıl)|düğme|buton|tuş|görüntü|menü|(?:şura|bura)", RegexOption.IGNORE_CASE).containsMatchIn(text.lowercase(trLocale))

/** A lone syllable is easily written as another word; if any of the recognizer's own guesses for it is "çek", it was "çek". */
internal fun bestHeard(guesses: List<String>): String? {
    val first = guesses.firstOrNull { it.isNotBlank() } ?: return null
    if (first.trim().split(Regex("\\s+")).size > 2) return first
    return guesses.firstOrNull { wakeOrder(it) == WakeOrder(ScreenGuideCommand.CAPTURE, "") } ?: first
}
