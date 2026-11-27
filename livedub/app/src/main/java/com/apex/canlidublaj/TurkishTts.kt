package com.apex.canlidublaj

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** On-device Turkish speech, rendered to PCM (never played by the engine itself, so it is never captured). */
class TurkishTts(private val ctx: Context, private val fileName: String) {
    private var tts: TextToSpeech? = null
    private var voices: List<Voice> = emptyList()
    var error: String = ""; private set
    @Volatile var ready = false; private set

    /** Blocks up to 10 s; false (with [error]) when there is no Turkish voice. */
    fun start(): Boolean {
        val init = CountDownLatch(1)
        var ok = false
        tts = TextToSpeech(ctx) { s -> ok = s == TextToSpeech.SUCCESS; init.countDown() }
        init.await(10, TimeUnit.SECONDS)
        val t = tts ?: return false
        val tr = Locale("tr", "TR")
        if (!ok || t.isLanguageAvailable(tr) < TextToSpeech.LANG_AVAILABLE) {
            error = "Türkçe ses paketi yok. Ayarlar › Metin okuma (TTS) › Google › Türkçe sesi indirin."
            return false
        }
        t.language = tr
        // Local Turkish voices first (network voices add delay), stable order so speakers keep their voice.
        voices = runCatching {
            t.voices.orEmpty().filter { it.locale.language == "tr" && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                .sortedWith(compareBy<Voice>({ it.isNetworkConnectionRequired }, { it.name }))
        }.getOrDefault(emptyList())
        ready = true
        return true
    }

    /** Mono PCM (-1..1) at [rate] Hz, or null. Not thread-safe: call from one thread. */
    fun render(text: String, v: Speakers.Voice, speed: Float, rate: Int): FloatArray? {
        val t = tts ?: return null
        val file = File(ctx.cacheDir, fileName)
        val done = CountDownLatch(1)
        var ok = false
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { ok = true; done.countDown() }
            @Deprecated("old API") override fun onError(id: String?) { done.countDown() }
            override fun onError(id: String?, code: Int) { done.countDown() }
        })
        if (voices.isNotEmpty()) runCatching { t.voice = voices[(v.voiceIndex * 2 + (if (v.female) 0 else 1)) % voices.size] }
        t.setPitch(v.ttsPitch)
        t.setSpeechRate(speed)
        file.delete()
        if (t.synthesizeToFile(text, null, file, "l${System.nanoTime()}") != TextToSpeech.SUCCESS) return null
        if (!done.await(15, TimeUnit.SECONDS) || !ok) return null
        val wav = runCatching { Audio.readWav(file.readBytes()) }.getOrNull() ?: return null
        return Audio.resample(wav.samples, wav.sampleRate, rate)
    }

    fun shutdown() { runCatching { tts?.shutdown() }; tts = null; ready = false }
}
