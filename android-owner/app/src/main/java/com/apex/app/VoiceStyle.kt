package com.apex.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Anlatım tarzı (owner 2026-12-19): always his own ElevenLabs voice, read "Fikret tarzı" (warm, conversational) or
 * "Kiper tarzı" (deep, slow, emotional, like reciting a poem). Sent as `voiceStyle` with poem reading (`/voice/read`),
 * voice replies (`/voice/tts`) and own-voice dubbing (`/dub`). Songs keep the trained singing clone.
 */
object VoiceStylePref {
    private const val PREFS = "apex_voice"
    private const val KEY = "voice_style"
    val OPTIONS = listOf("" to "Kendi sesim", "fikret" to "Fikret tarzı", "kiper" to "Kiper tarzı")
    @Volatile var current: String = ""
        private set

    fun load(context: Context) {
        current = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
    }

    fun set(context: Context, value: String) {
        current = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, value).apply()
    }

    fun label(value: String = current) = OPTIONS.firstOrNull { it.first == value }?.second ?: "Kendi sesim"
}

@Composable
internal fun VoiceStyleRow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(VoiceStylePref.current) }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        VoiceStylePref.OPTIONS.forEach { (key, label) ->
            FramedButton(label, Modifier.weight(1f).height(44.dp), selected = selected == key) {
                VoiceStylePref.set(context, key); selected = key
            }
        }
    }
}
