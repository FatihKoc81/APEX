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
