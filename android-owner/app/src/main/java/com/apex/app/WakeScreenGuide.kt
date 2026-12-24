package com.apex.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Short, user-triggered, guidance-only conversation. It never opens an activity. */
internal class WakeScreenGuide(private val context: Context, private val reviewMode: () -> Boolean, private val permitted: () -> Boolean) {
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger()
    private var speech: SpeechRecognizer? = null // main thread only
    private var tts: TextToSpeech? = null // main thread only
    @Volatile private var voiceReady = false
    @Volatile private var engineReady = false
    @Volatile private var request: Call? = null
    @Volatile private var work: Job? = null
    @Volatile private var capture: VoiceCapture623? = null

    init {
        tts = TextToSpeech(context.applicationContext) { result ->
            if (result == TextToSpeech.SUCCESS) {
                engineReady = true
                val status = tts?.setLanguage(Locale.forLanguageTag("tr-TR"))
                voiceReady = status != null && status >= TextToSpeech.LANG_AVAILABLE
            }
        }
    }

    fun cancel() {
        generation.incrementAndGet()
        request?.cancel()
        capture?.close()
        work?.cancel()
        main.post {
            speech?.cancel()
            speech?.destroy()
            speech = null
            tts?.stop()
        }
    }

    fun close() {
        cancel()
        main.post { tts?.shutdown(); tts = null; voiceReady = false; engineReady = false }
    }

    private fun allowed(session: Int) = generation.get() == session && permitted()

    private fun english() = Locale.getDefault().language == "en"
    fun runSession() {
        val session = generation.get()
        if (!reviewMode()) { ownerConversation(session); return }
        val token = ReviewVoiceScope.wakeSession()?.token.orEmpty()
        if (!allowed(session)) return
        if (token.isBlank()) { say(session, "Önce APEX’te bu cihazı yetkilendirmen gerekiyor."); return }
        if (!say(session, if (english()) "I am listening. Say capture screen to inspect the screen." else "Dinliyorum. Ekranı incelemek için çek de.")) return

        // Keep the shot only in this in-memory session and only while its projection remains active.
        var frame: String? = null
        var projection: ScreenShareService? = null
        var capturedAt = 0L
        repeat(6) {
            if (!allowed(session)) return
            val spoken = listen(session)?.trim()?.take(1200) ?: return
            if (spoken.isBlank()) return
            val command = reviewScreenGuideCommand(spoken)
            if (command == ScreenGuideCommand.STOP) return
            if (command == ScreenGuideCommand.CAPTURE) {
                frame = null
                projection = ScreenShare.service
                if (projection == null || ReviewVoiceScope.projectionSession()?.token != token) {
                    say(session, if (english()) "Start screen sharing in the menu and confirm Android permission, then say capture screen." else "Ekranı göremiyorum. APEX menüsünden ekran paylaşımını başlatıp Android’de izin ver, sonra tekrar çek de.")
                    return
                }
                frame = projection?.captureJpegBase64(freshOnly = true)?.let(::boundedReviewImage)
                capturedAt = SystemClock.elapsedRealtime()
                if (frame == null) {
                    if (!say(session, if (english()) "I could not capture this screen. It may be protected. Try another screen." else "Bu ekranın görüntüsünü alamadım. Ekran korumalı olabilir. Uygunsa tekrar çek de.")) return
                    return@repeat
                }
            }
            // The same consented member voice path serves both a spoken
            // question and an explicit screenshot request. A question alone
            // does not request a screen image, even while projection is active.
            if (command == ScreenGuideCommand.QUESTION) {
                val reply = runCatching { scopedTextGuide(session, token, spoken) }.getOrNull()
                if (!allowed(session) || ReviewVoiceScope.wakeSession()?.token != token) return
                if (!say(session, reply ?: if (english()) "The voice assistant is unavailable right now." else "Sesli yanıt şu anda alınamadı.")) return
                return@repeat
            }
            val image = frame
            if (image == null || projection !== ScreenShare.service || SystemClock.elapsedRealtime() - capturedAt > 120_000) {
                frame = null
                if (!say(session, if (english()) "Say capture screen to send one screenshot." else "Ekranı göndermem için çek de.")) return
                return@repeat
            }
            if (!allowed(session) || projection !== ScreenShare.service) return
            if (ReviewVoiceScope.projectionSession()?.token != token) return
            val reply = runCatching {
                reviewGuide(session, token, spoken, image)
            }.getOrNull()
            frame = null  // each reviewer request needs a new explicit capture
            if (!allowed(session) || ReviewVoiceScope.projectionSession()?.token != token) return
            if (reply.isNullOrBlank()) {
                if (!say(session, if (english()) "The screen guide is unavailable right now." else "Ekran için şu anda sunucudan yanıt alamadım.")) return
            } else {
                if (!say(session, reply)) return
            }
        }
    }

    /** The owner's voice question goes to the same free route as the app's voice screen. */
    private fun ownerConversation(session: Int) {
        val grant = OwnerWakeScope.current()
        if (grant == null) { say(session, "Önce APEX’i açıp giriş yapman gerekiyor."); return }
        if (!say(session, "Dinliyorum.")) return
        val turns = mutableListOf<OwnerIngressTurn>()
        repeat(6) {
            if (!allowed(session)) return
            // With a saved voice profile only the owner's own voice is understood here, too.
            val spoken = if (OwnerVoiceProfileStore623.required(context, grant.session)) {
                val rec = VoiceCapture623(context)
                capture = rec
                val checked = try { waiting(session) { verifiedTurkish623(context, grant.session, rec) } } finally { capture = null; rec.close() }
                if (checked == null) return
                if (checked.first == null) { if (turns.isEmpty()) say(session, checked.second ?: "Seni duyamadım."); return }
                checked.first
            } else listen(session)
            val question = spoken?.trim()?.take(1200).orEmpty()
            if (question.isBlank() || screenGuideCommand(question) == ScreenGuideCommand.STOP) return
            val reply = waiting(session) {
                grant.api.ingress(grant.session, OwnerIngressRequest(question, "realtime", "auto", turns.takeLast(8), freeOnly = true))
            }
            if (!allowed(session)) return
            if (reply == null) { if (!say(session, "Şu anda yanıt alamadım.")) return; return@repeat }
            if (reply.kind == "command") OwnerTaskNotifications.recordReceipt(context, reply)
            turns.add(OwnerIngressTurn("user", question))
            turns.add(OwnerIngressTurn("assistant", reply.text.take(1200)))
            if (!say(session, reply.text.take(1200))) return
        }
    }

    /** Runs one suspending step on this worker thread; cancel() ends it at once. */
    private fun <T> waiting(session: Int, step: suspend () -> T): T? = try {
        runBlocking {
            val job = async { step() }
            work = job
            if (!allowed(session)) job.cancel()
            job.await()
        }
    } catch (_: InterruptedException) { Thread.currentThread().interrupt(); null } catch (_: Exception) { null } finally { work = null }

    private val reviewHttp = okhttp3.OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(60, TimeUnit.SECONDS).build()

    private fun scopedTextGuide(session: Int, token: String, spoken: String): String? {
        if (!allowed(session) || ReviewVoiceScope.wakeSession()?.token != token) return null
        val body = JSONObject().put("provider", "groq").put("messages", JSONArray().put(
            JSONObject().put("role", "user").put("content", spoken)))
        val call = reviewHttp.newCall(Request.Builder().url(PlayOrigin.url("/play/chat"))
            .header("Authorization", "Bearer $token").post(body.toString().toRequestBody(JSON_TYPE)).build())
        request = call
        try {
            if (!allowed(session) || ReviewVoiceScope.wakeSession()?.token != token) { call.cancel(); return null }
            return call.execute().use { response ->
                if (response.code == 401) ReviewVoiceScope.clear()
                if (!response.isSuccessful || !allowed(session) || ReviewVoiceScope.wakeSession()?.token != token) null
                else {
                    val data = JSONObject(response.body?.string().orEmpty())
                    val text = data.optString("text").take(1200)
                    ReviewVoiceScope.rememberReport(token, data.optString("reportId").takeIf { it.isNotBlank() }, text, requiresProjection = false)
                    text.takeIf { it.isNotBlank() }
                }
            }
        } finally { request = null }
    }

    private fun reviewGuide(session: Int, token: String, spoken: String, image: String): String? {
        if (!allowed(session) || ReviewVoiceScope.projectionSession()?.token != token) return null
        val body = JSONObject().put("consent", true).put("image", image).put("spoken",
            if (reviewScreenGuideCommand(spoken) == ScreenGuideCommand.CAPTURE)
                if (english()) "Briefly describe what is visible on the screen and which visible controls could help me." else "Ekranda görünenleri ve yardımcı olabilecek görünür düğmeleri Türkçe kısaca açıkla." else spoken)
        val call = reviewHttp.newCall(Request.Builder().url(PlayOrigin.url("/play/review/vision"))
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(JSON_TYPE)).build())
        request = call
        try {
            if (!allowed(session) || ReviewVoiceScope.projectionSession()?.token != token) { call.cancel(); return null }
            return call.execute().use { response ->
                if (response.code == 401) ReviewVoiceScope.clear()
                if (!response.isSuccessful || !allowed(session) || ReviewVoiceScope.projectionSession()?.token != token) null
                else {
                    val responseBody = JSONObject(response.body?.string().orEmpty())
                    val text = responseBody.optString("reply").take(1200)
                    ReviewVoiceScope.rememberReport(token, responseBody.optString("reportId").takeIf { it.isNotBlank() }, text)
                    text
                }
            }
        } finally { request = null }
    }

    private fun boundedReviewImage(raw: String): String? {
        if (raw.length <= 700_000) return raw
        val decoded = android.util.Base64.decode(raw, android.util.Base64.NO_WRAP)
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(decoded, 0, decoded.size) ?: return null
        try {
            for (max in listOf(1280, 960, 640)) {
                val scale = minOf(1f, max.toFloat() / maxOf(bitmap.width, bitmap.height))
                val scaled = android.graphics.Bitmap.createScaledBitmap(bitmap,
                    maxOf(1, (bitmap.width * scale).toInt()), maxOf(1, (bitmap.height * scale).toInt()), true)
                try {
                    val output = java.io.ByteArrayOutputStream()
                    if (scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 65, output) && output.size() <= 525_000)
                        return android.util.Base64.encodeToString(output.toByteArray(), android.util.Base64.NO_WRAP)
                } finally { if (scaled !== bitmap) scaled.recycle() }
            }
            return null
        } finally { bitmap.recycle() }
    }

    private fun listen(session: Int): String? {
        val done = CountDownLatch(1)
        var text: String? = null
        main.post {
            if (!allowed(session)) { done.countDown(); return@post }
            val listener = object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) { done.countDown() }
                override fun onResults(results: Bundle?) {
                    text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    done.countDown()
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            }
            runCatching {
                val recognizer = if (android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                else SpeechRecognizer.createSpeechRecognizer(context)
                speech = recognizer
                recognizer.setRecognitionListener(listener)
                recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (english()) "en-US" else "tr-TR")
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
            }.onFailure { done.countDown() }
        }
        val finished = await(session, done, 18_000)
        val released = CountDownLatch(1)
        main.post { speech?.cancel(); speech?.destroy(); speech = null; released.countDown() }
        if (!await(session, released, 1200)) return null
        return if (finished) text else null
    }

    private fun say(session: Int, text: String): Boolean {
        val deadline = SystemClock.elapsedRealtime() + 1500
        fun ttsReady() = if (english()) engineReady else voiceReady
        while (!ttsReady() && allowed(session) && SystemClock.elapsedRealtime() < deadline) {
            try { Thread.sleep(60) } catch (_: InterruptedException) { return false }
        }
        if (!ttsReady() || !allowed(session)) return false
        val done = CountDownLatch(1)
        val id = "hey-apex-$session-${SystemClock.elapsedRealtime()}"
        main.post {
            val engine = tts
            if (engine == null || !allowed(session)) { done.countDown(); return@post }
            if (english() && engine.setLanguage(Locale.US) < TextToSpeech.LANG_AVAILABLE) { done.countDown(); return@post }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { if (utteranceId == id) done.countDown() }
                @Deprecated("Deprecated by Android") override fun onError(utteranceId: String?) { if (utteranceId == id) done.countDown() }
            })
            if (engine.speak(speakableText(text), TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.ERROR) done.countDown()
        }
        return await(session, done, 23_000L + text.length * 60L)
    }

    private fun await(session: Int, latch: CountDownLatch, timeout: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeout
        try {
            while (allowed(session) && SystemClock.elapsedRealtime() < deadline) {
                if (latch.await(100, TimeUnit.MILLISECONDS)) return allowed(session)
            }
        } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        return false
    }
}
