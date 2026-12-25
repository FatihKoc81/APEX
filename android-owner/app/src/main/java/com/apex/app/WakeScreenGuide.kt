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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
        ScreenSendConsent.cancelAll()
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

        repeat(6) {
            if (!allowed(session)) return
            val spoken = listen(session)?.trim()?.take(1200) ?: return
            if (spoken.isBlank()) return
            when (reviewScreenGuideCommand(spoken)) {
                ScreenGuideCommand.STOP -> return
                ScreenGuideCommand.QUESTION -> {
                    val reply = runCatching { scopedTextGuide(session, token, spoken) }.getOrNull()
                    if (!allowed(session) || ReviewVoiceScope.wakeSession()?.token != token) return
                    if (!say(session, reply ?: if (english()) "The voice assistant is unavailable right now." else "Sesli yanıt şu anda alınamadı.")) return
                }
                ScreenGuideCommand.CAPTURE -> {
                    val projection = ScreenShare.service
                    val permittedFrame = { allowed(session) && projection != null && ScreenShare.service === projection && ReviewVoiceScope.projectionSession()?.token == token }
                    if (!permittedFrame()) {
                        if (!say(session, "Önce menüden ekran paylaşımını başlat ve Android iznini onayla. Sesli sohbet açık kalır.")) return
                        return@repeat
                    }
                    val frame = projection?.captureJpegBase64(freshOnly = true)?.let(::boundedReviewImage)
                    if (frame == null) {
                        if (!say(session, "Bu ekranın resmi alınamadı veya ekran korumalı. Güvenli bir ekranda tekrar çek de.")) return
                        return@repeat
                    }
                    val question = if (english()) "Briefly describe the visible screen and useful visible controls." else "Ekranda görünenleri ve yardımcı olabilecek görünür düğmeleri Türkçe kısaca açıkla."
                    if (!say(session, "Bildirime dokun. Resmi kontrol edip Gönder'e bas; vazgeçersen hiçbir resim gönderilmez.")) return
                    if (!ScreenSendConsent.awaitReview(context, frame, question, "APEX sunucusu ve Groq", permittedFrame) || !permittedFrame()) {
                        if (allowed(session) && !say(session, "Resim gönderilmedi. Sesli sohbete devam edebiliriz.")) return
                        return@repeat
                    }
                    val reply = runCatching { reviewGuide(session, token, question, frame) }.getOrNull()
                    if (!permittedFrame()) return
                    if (!say(session, reply ?: "Ekran için şu anda sunucudan yanıt alamadım.")) return
                }
            }
        }
    }

    /** Outcome of one listening turn. Every branch is answered out loud: "Hey APEX" never just goes quiet on the owner. */
    private sealed interface Heard {
        class Words(val text: String) : Heard
        class Unclear(val say: String) : Heard
        data object Silence : Heard
        data object Ended : Heard
    }
    /** At most one explicitly requested, local-only draft in this voice session. It is consumed before send. */
    private class Shot(val image: String, val at: Long, val projection: ScreenShareService)
    /** Android's recognizer failed for a reason that will not pass by itself (no Turkish pack, no permission). */
    @Volatile private var systemSpeechBroken = false

    /** The owner's voice question goes to the same free route as the app's voice screen; after "çek" the picture goes along. */
    private fun ownerConversation(session: Int) {
        val grant = OwnerWakeScope.current()
        if (grant == null) { say(session, "Önce APEX’i açıp giriş yapman gerekiyor."); return }
        // The server may be asleep; wake it while the owner is still speaking.
        Thread({ runCatching { runBlocking { grant.api.realtimeStatus(grant.session) } } }, "apex-wake-warm").apply { isDaemon = true; start() }
        if (!say(session, "Dinliyorum.")) return
        val turns = mutableListOf<OwnerIngressTurn>()
        var picture: Shot? = null
        var misses = 0
        var answered = false
        var useOwnEars = systemSpeechBroken
        repeat(16) {
            if (!allowed(session)) return
            if (picture?.let { SystemClock.elapsedRealtime() - it.at >= DRAFT_MS || ScreenShare.service !== it.projection } == true) picture = null
            val heard = ownerHear(session, grant, useOwnEars) { useOwnEars = true }
            if (!allowed(session)) return
            val words = when (heard) {
                is Heard.Words -> heard.text
                is Heard.Ended -> return
                is Heard.Unclear -> {
                    if (++misses >= 3) { say(session, "Seni anlayamadım. Hazır olunca yeniden Hey APEX de."); return }
                    if (!say(session, heard.say)) return
                    return@repeat
                }
                is Heard.Silence -> {
                    misses++
                    // After an answer, silence simply means the talk is over. While a picture waits, look around a little longer.
                    if (answered && misses >= (if (picture != null) 2 else 1)) return
                    if (misses >= 3) { say(session, "Seni duyamadım. Hazır olunca yeniden Hey APEX de."); return }
                    if (!answered && picture == null && !say(session, "Seni duyamadım, tekrar söyle.")) return
                    return@repeat
                }
            }
            misses = 0
            val order = wakeOrder(words.trim().take(1200))
            if (order.command == ScreenGuideCommand.STOP) { say(session, "Tamam."); return }
            val question = order.question
            if (order.command == ScreenGuideCommand.CAPTURE) {
                turns.clear()
                picture = null
                val projection = ScreenShare.service
                if (projection == null) {
                    if (!say(session, "Önce APEX menüsünden ekran paylaşımını başlatıp Android iznine onay ver. Sesli sohbet açık kalır.")) return
                    return@repeat
                }
                val frame = projection.captureJpegBase64(freshOnly = true)?.takeIf { it.length in 200..900_000 }
                if (frame == null || ScreenShare.service !== projection || !allowed(session)) {
                    if (!say(session, "Resim alınamadı veya ekran korumalı. Güvenli bir ekranda tekrar çek de.")) return
                    return@repeat
                }
                picture = Shot(frame, SystemClock.elapsedRealtime(), projection)
                if (question.isBlank()) {
                    if (!say(session, "Resim yalnız önizleme için hazır. Ne sormak istiyorsun?")) return
                    return@repeat
                }
            }
            if (question.isBlank()) return@repeat
            val seen = picture?.takeIf { SystemClock.elapsedRealtime() - it.at < DRAFT_MS && ScreenShare.service === it.projection }
            picture = null // consumed; cannot be reused for any later question, even if declined
            if (seen != null) {
                val permittedFrame = { allowed(session) && ScreenShare.service === seen.projection && OwnerWakeScope.current()?.session?.identityKey == grant.session.identityKey }
                if (!permittedFrame()) return
                if (!say(session, "Bildirime dokun, resmini ve sorunu kontrol et. Gönder'e basarsan Google Gemini’ye gider; iptal edersen gönderilmez.")) return
                if (!ScreenSendConsent.awaitReview(context, seen.image, question, "APEX sunucusu ve Google Gemini (ücretsiz)", permittedFrame) || !permittedFrame()) {
                    if (allowed(session) && !say(session, "Resim gönderilmedi. Sesli sohbete devam edebiliriz.")) return
                    return@repeat
                }
            }
            val request = OwnerIngressRequest(question, "realtime", "auto", turns.takeLast(8), freeOnly = true)
            val result = asking(session, allowRetry = seen == null) {
                if (seen != null) {
                    if (!allowed(session) || ScreenShare.service !== seen.projection || OwnerWakeScope.current()?.session?.identityKey != grant.session.identityKey) throw CancellationException("screen sharing ended")
                    OwnerIngressReply("chat", grant.api.screenGuide(grant.session, seen.image, question, emptyList()))
                } else grant.api.ingress(grant.session, request)
            } ?: return
            if (!allowed(session)) return
            val reply = result.getOrNull()
            if (reply == null) {
                val why = result.exceptionOrNull()
                val message = if (seen != null) screenFailureText(why) else "Cevap alamadım. " + ownerMultiFailureText(why ?: Exception())
                if (!say(session, message)) return
                return@repeat
            }
            if (reply.kind == "command") OwnerTaskNotifications.recordReceipt(context, reply)
            // An image-derived answer is spoken but never carried into a later question's history.
            if (seen == null) {
                turns.add(OwnerIngressTurn("user", question))
                turns.add(OwnerIngressTurn("assistant", reply.text.take(1200)))
            } else turns.clear()
            answered = true
            if (!say(session, reply.text.take(1200))) return
        }
    }

    /** One turn of listening. Android's recognizer first; if it cannot work here, the Turkish model inside the app takes over. */
    private fun ownerHear(session: Int, grant: OwnerWakeScope.Grant, ownEars: Boolean, onSystemFailed: () -> Unit): Heard {
        // With a saved voice profile only the owner's own voice is understood here, too.
        if (OwnerVoiceProfileStore623.required(context, grant.session)) return recording { rec ->
            val checked = waiting(session) { verifiedTurkish623(context, grant.session, rec, shortWords = { TurkishOffline623.command(context, it) }) }
            when {
                checked == null -> if (allowed(session)) Heard.Unclear("Mikrofonu açamadım, tekrar söyle.") else Heard.Ended
                checked.first != null -> Heard.Words(checked.first.orEmpty())
                checked.second.orEmpty().startsWith("Konuşma algılanmadı") -> Heard.Silence
                else -> Heard.Unclear(checked.second.orEmpty().replace(" Mesaj gönderilmedi.", "").replace("; mesaj gönderilmedi", ""))
            }
        }
        if (!ownEars) {
            val turn = systemListen(session)
            if (!allowed(session)) return Heard.Ended
            turn.text?.trim()?.takeIf { it.isNotEmpty() }?.let { return Heard.Words(it) }
            if (turn.error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) return Heard.Silence
            if (turn.error == SpeechRecognizer.ERROR_NO_MATCH || turn.error == null) {
                if (turn.spoke) onSystemFailed() // Next try with the app's own model instead of failing the same way again.
                return if (turn.spoke) Heard.Unclear("Anlayamadım, tekrar söyle.") else Heard.Silence
            }
            android.util.Log.w("ApexWakeService", "System speech recognizer error ${turn.error}; using the bundled Turkish model")
            if (turn.error in LASTING_SPEECH_ERRORS) systemSpeechBroken = true
            onSystemFailed()
            // It usually fails at once, before the owner has said anything; otherwise ask for the words again.
            if (turn.spoke || turn.tookMs > 1500) return Heard.Unclear("Tekrar söyler misin?")
        }
        return recording { rec ->
            val pcm = try { rec.capture() } catch (_: Exception) { return@recording if (allowed(session)) Heard.Unclear("Mikrofonu açamadım, tekrar söyle.") else Heard.Ended }
            if (!allowed(session)) { pcm?.fill(0); return@recording Heard.Ended }
            if (pcm == null) return@recording Heard.Silence
            try {
                val text = runCatching {
                    (if (pcm.size / 2 < SPEAKER_623_MIN_SAMPLES) TurkishOffline623.command(context, pcm) else null)
                        ?: if (pcm.isEmpty()) "" else TurkishOffline623.transcribe(context, pcm)
                }.getOrDefault("")
                if (text.isBlank()) Heard.Unclear("Anlayamadım, tekrar söyle.") else Heard.Words(text)
            } finally { pcm.fill(0) }
        }
    }

    private fun recording(step: (VoiceCapture623) -> Heard): Heard {
        val rec = VoiceCapture623(context, brief = true)
        capture = rec
        val stuck = Runnable { rec.close() } // Listening itself ends after 22 seconds; this only frees a dead microphone line.
        main.postDelayed(stuck, 40_000)
        return try { step(rec) } finally { main.removeCallbacks(stuck); capture = null; rec.close() }
    }

    /** Runs the question; says "bakıyorum" when the answer takes a while; retries once when the connection drops. Null = cancelled. */
    private fun <T> asking(session: Int, allowRetry: Boolean = true, step: suspend () -> T): Result<T>? {
        var out: Result<T>? = null
        waiting(session) {
            coroutineScope {
                val notice = launch { delay(4500); speakOver(session, "Bir saniye, bakıyorum.") }
                try {
                    out = runCatching { step() }
                    val first = out?.exceptionOrNull()
                    if (first is CancellationException) throw first
                    if (allowRetry && first is java.io.IOException && first !is OwnerHttpError) { delay(1500); out = runCatching { step() } }
                } finally { notice.cancel() }
                Unit
            }
        }
        return out?.takeIf { allowed(session) && it.exceptionOrNull() !is CancellationException }
    }

    private fun screenFailureText(e: Throwable?) = when {
        e is OwnerHttpError && e.status == 404 -> "Resmi aldım ama ekranı yorumlamam için APEX sunucusunun güncellenmesi gerekiyor."
        e is OwnerHttpError && e.status == 429 -> "Ücretsiz görüntü sınırı doldu. Biraz sonra tekrar dene."
        else -> "Ekran için cevap alamadım. " + ownerMultiFailureText(e ?: Exception())
    }

    private fun speakOver(session: Int, text: String) {
        main.post { if (allowed(session)) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hey-apex-notice") }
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

    private class SystemTurn(val text: String?, val error: Int?, val spoke: Boolean, val tookMs: Long)

    private fun systemListen(session: Int): SystemTurn {
        val began = SystemClock.elapsedRealtime()
        val done = CountDownLatch(1)
        var text: String? = null
        var partial: String? = null
        var error: Int? = null
        var spoke = false
        main.post {
            if (!allowed(session)) { done.countDown(); return@post }
            val listener = object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() { spoke = true }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(code: Int) { error = code; done.countDown() }
                override fun onResults(results: Bundle?) {
                    text = bestHeard(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty())
                    done.countDown()
                }
                override fun onPartialResults(results: Bundle?) {
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { partial = it; spoke = true }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            }
            runCatching {
                // The phone's normal recognizer knows Turkish online. The on-device one is only used when nothing else exists:
                // without a downloaded Turkish pack it fails at once, which used to end "Hey APEX" without a word.
                val recognizer = if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context)
                else if (android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                else throw IllegalStateException("no recognizer")
                speech = recognizer
                recognizer.setRecognitionListener(listener)
                recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName))
            }.onFailure { error = SpeechRecognizer.ERROR_CLIENT; done.countDown() }
        }
        val finished = await(session, done, 18_000)
        val released = CountDownLatch(1)
        main.post { speech?.cancel(); speech?.destroy(); speech = null; released.countDown() }
        await(session, released, 1200)
        val took = SystemClock.elapsedRealtime() - began
        return SystemTurn(text?.takeIf { it.isNotBlank() } ?: partial, if (finished) error else SpeechRecognizer.ERROR_CLIENT, spoke, took)
    }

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

    private companion object {
        const val DRAFT_MS = 45_000L
        /** Permission, language not supported, language pack missing: the same call would fail again. */
        val LASTING_SPEECH_ERRORS = setOf(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, 12, 13)
    }
}
