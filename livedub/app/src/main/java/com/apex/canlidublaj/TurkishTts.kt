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
        // Sahip 2026-11-29: "indiren herkes ayar yapmasın". Telefonun varsayılan motoru ne olursa olsun (Samsung'da
        // Samsung TTS) Google'ın Türkçe sesleri kullanılır; Google motoru yoksa varsayılana düşülür.
        val google = "com.google.android.tts"
        val googleVar = runCatching { ctx.packageManager.getPackageInfo(google, 0); true }.getOrDefault(false)
        tts = if (googleVar) TextToSpeech(ctx, { s -> ok = s == TextToSpeech.SUCCESS; init.countDown() }, google)
              else TextToSpeech(ctx) { s -> ok = s == TextToSpeech.SUCCESS; init.countDown() }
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
        // Sahip 2026-11-29: "bir kadın iki adamı seslendiriyor". Eskiden sesler adlarına göre sıralanıp tek/çift diye
        // kadın/erkek sayılıyordu; Google'ın Türkçe seslerinin çoğu kadın olduğu için erkeklere kadın sesi düşüyordu.
        // Artık bilinen erkek sesler (Google: mfm, tmc; adında male/erkek geçen) erkeklere ayrılır; erkek ses
        // yoksa erkek satırları aynı sesle ama belirgin kalın (perde 0,7) okunur.
        val erkek = voices.filter { ERKEK.containsMatchIn(it.name) }
        val kadin = voices.filter { !ERKEK.containsMatchIn(it.name) }
        var perde = v.ttsPitch
        runCatching {
            if (v.female) { if (kadin.isNotEmpty()) t.voice = kadin[v.voiceIndex % kadin.size] }
            else if (erkek.isNotEmpty()) t.voice = erkek[v.voiceIndex % erkek.size]
            else { if (kadin.isNotEmpty()) t.voice = kadin[v.voiceIndex % kadin.size]; perde = minOf(v.ttsPitch, 0.72f - 0.06f * (v.voiceIndex % 3)) }
        }
        t.setPitch(perde)
        t.setSpeechRate(speed)
        file.delete()
        if (t.synthesizeToFile(text, null, file, "l${System.nanoTime()}") != TextToSpeech.SUCCESS) return null
        if (!done.await(15, TimeUnit.SECONDS) || !ok) return null
        val wav = runCatching { Audio.readWav(file.readBytes()) }.getOrNull() ?: return null
        return Audio.resample(wav.samples, wav.sampleRate, rate)
    }

    companion object { private val ERKEK = Regex("mfm|tmc|male|erkek|-m-|_m_", RegexOption.IGNORE_CASE) }

    fun shutdown() { runCatching { tts?.shutdown() }; tts = null; ready = false }
}
