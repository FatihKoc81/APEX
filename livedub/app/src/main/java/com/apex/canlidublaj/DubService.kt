package com.apex.canlidublaj

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Live dubbing engine:
 *  capture (other apps' media sound, AudioPlaybackCapture) → Segmenter (pieces at pauses) → APEX /livedub/segment
 *  (Whisper + Turkish translation) → on-device Turkish TTS, one voice per speaker → mixer → own AudioTrack.
 * The device's media volume is muted (when possible) and this app plays on the alarm channel, so only the dub
 * plus a little of the original music/effects is heard. This app's own sound is never captured
 * (android:allowAudioPlaybackCapture=false; the TTS engine plays nothing, it writes to a file).
 */
class DubService : Service() {
    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL = "canli_dublaj"
        private const val NOTIF_ID = 7
        private const val RATE = 48000
        private const val TAG = "CanliDublaj"
        /** Lines older than this when their turn comes are dropped, so the dub stays live. */
        private const val MAX_LAG_MS = 9000L

        fun stop(ctx: Context) { ctx.startService(Intent(ctx, DubService::class.java).setAction(ACTION_STOP)) }

        /** Gives back the media and alarm volumes (also after a crash left them changed). */
        fun restoreVolume(ctx: Context) {
            val prefs = Prefs(ctx)
            val am = ctx.getSystemService(AUDIO_SERVICE) as AudioManager
            if (prefs.savedMusicVolume >= 0) { runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, prefs.savedMusicVolume, 0) }; prefs.savedMusicVolume = -1 }
            if (prefs.savedAlarmVolume >= 0) { runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, prefs.savedAlarmVolume, 0) }; prefs.savedAlarmVolume = -1 }
        }
    }

    private lateinit var prefs: Prefs
    private lateinit var audio: AudioManager
    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    @Volatile private var running = false
    private var captureThread: Thread? = null
    private var netThread: Thread? = null
    private var ttsThread: Thread? = null
    private val pieces = LinkedBlockingDeque<Piece>()
    private val toSpeak = LinkedBlockingDeque<Spoken>()
    private val dub = PcmQueue()
    private val speakers = Speakers()
    private val context = ArrayList<String>()
    private var tts: TextToSpeech? = null
    private var trVoices: List<Voice> = emptyList()
    private var volumeObserver: ContentObserver? = null
    private val main = Handler(Looper.getMainLooper())

    private class Piece(val pcm: ShortArray, val endedAt: Long)
    private class Spoken(val text: String, val voice: Speakers.Voice, val durationMs: Long, val endedAt: Long)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { shutdown(); return START_NOT_STICKY }
            ACTION_START -> {
                // Android 14+: the mediaProjection foreground service must be running before getMediaProjection().
                val notif = notification("Dublaj başlıyor…")
                if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                else startForeground(NOTIF_ID, notif)
                val code = intent.getIntExtra(EXTRA_CODE, 0)
                @Suppress("DEPRECATION")
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_DATA, Intent::class.java) else intent.getParcelableExtra(EXTRA_DATA)
                if (data == null || running) return START_NOT_STICKY
                runCatching { begin(code, data) }.onFailure {
                    Log.w(TAG, "start failed", it)
                    LiveState.warning("Başlatılamadı: ${it.message ?: it.javaClass.simpleName}")
                    shutdown()
                }
            }
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun begin(code: Int, data: Intent) {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(code, data) ?: error("Ekran/ses izni alınamadı")
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() { override fun onStop() { main.post { shutdown() } } }, main)

        val config = AudioPlaybackCaptureConfiguration.Builder(mp)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val inFormat = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val minIn = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord.Builder().setAudioFormat(inFormat).setBufferSizeInBytes(max(minIn * 4, 19200)).setAudioPlaybackCaptureConfig(config).build()
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); error("Ses yakalanamadı (cihaz desteklemiyor)") }
        record = rec

        val usage = if (prefs.separateChannel) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_MEDIA
        val outFormat = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val minOut = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setAudioFormat(outFormat).setBufferSizeInBytes(max(minOut * 2, 19200)).setTransferMode(AudioTrack.MODE_STREAM).build()

        running = true
        speakers.reset(); context.clear(); pieces.clear(); toSpeak.clear(); dub.clear()
        LiveState.ui.update { it.copy(running = true, warning = "", status = "Dinliyor…", lines = emptyList()) }
        muteOriginal()
        startTts()
        rec.startRecording()
        track!!.play()
        captureThread = Thread(::captureLoop, "dub-capture").also { it.priority = Thread.MAX_PRIORITY; it.start() }
        netThread = Thread(::netLoop, "dub-net").also { it.start() }
        ttsThread = Thread(::ttsLoop, "dub-tts").also { it.start() }
        notify("Dublaj açık — film sesi Türkçeye çevriliyor")
    }

    // ---- capture + mixer ----------------------------------------------------------------------------------

    private fun captureLoop() {
        val rec = record ?: return
        val out = track ?: return
        val frames = 960 // 20 ms
        val inBuf = ShortArray(frames * 2)
        val outBuf = ShortArray(frames * 2)
        val mono = FloatArray(frames)
        val voice = FloatArray(frames)
        val seg = Segmenter(onPiece = { pcm, at ->
            if (pieces.size >= 3) pieces.pollFirst() // fall behind → drop the oldest, stay live
            pieces.offerLast(Piece(pcm, at))
        })
        var silentFor = 0L
        var levelTick = 0
        var bed = prefs.bedPercent / 100f
        while (running) {
            val n = rec.read(inBuf, 0, inBuf.size)
            if (n <= 0) { if (n < 0) { Log.w(TAG, "read $n"); Thread.sleep(20) }; continue }
            val f = n / 2
            var peak = 0
            for (i in 0 until f) {
                val l = inBuf[2 * i].toInt(); val r = inBuf[2 * i + 1].toInt()
                mono[i] = (l + r) / 2f
                peak = max(peak, max(abs(l), abs(r)))
            }
            seg.feed48k(mono, f)
            val speaking = dub.read(voice, f)
            // Duck the original under the dub voice; follow setting changes smoothly.
            val target = (prefs.bedPercent / 100f) * (if (speaking) 0.35f else 1f)
            val gain = prefs.dubPercent / 100f
            for (i in 0 until f) {
                bed += (target - bed) * 0.002f
                val v = voice[i] * gain
                outBuf[2 * i] = Audio.clip(inBuf[2 * i] / 32768f * bed + v)
                outBuf[2 * i + 1] = Audio.clip(inBuf[2 * i + 1] / 32768f * bed + v)
            }
            out.write(outBuf, 0, n)

            silentFor = if (peak < 30) silentFor + 20 else 0
            if (silentFor == 15_000L) LiveState.warning("15 sn'dir ses gelmiyor. Film oynuyorsa o uygulama ses yakalamayı engelliyor olabilir (Netflix, HBO Max, Disney+ engeller). Tarayıcı veya YouTube deneyin.")
            if (silentFor == 0L && LiveState.ui.value.warning.startsWith("15 sn")) LiveState.warning("")
            if (++levelTick % 10 == 0) { val lv = peak / 32768f; LiveState.ui.update { it.copy(level = lv) } }
        }
        seg.flush()
    }

    // ---- network ------------------------------------------------------------------------------------------

    private fun netLoop() {
        var failures = 0
        while (running) {
            val p = try { pieces.pollFirst(500, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { null } ?: continue
            val pitch = Audio.medianPitch(p.pcm)
            try {
                LiveState.status("Çeviriyor…")
                val line = Api.segment(prefs.token, Audio.wav(p.pcm, 16000), synchronized(context) { context.toList() }, prefs.sourceLang)
                failures = 0
                if (line.source.isNotBlank() && line.skipped.isEmpty()) synchronized(context) { context.add(line.source); while (context.size > 6) context.removeAt(0) }
                when {
                    line.skipped == "turkish" -> LiveState.status("Konuşma zaten Türkçe — dublaj yapılmıyor")
                    line.text.isBlank() -> LiveState.status("Dinliyor…")
                    else -> {
                        val v = speakers.assign(pitch)
                        LiveState.line(DubLine(line.source, line.text, v.speakerId, v.female))
                        if (toSpeak.size >= 2) toSpeak.pollFirst()
                        toSpeak.offerLast(Spoken(line.text, v, p.pcm.size / 16L, p.endedAt))
                        LiveState.status("Dinliyor…")
                    }
                }
            } catch (e: ApiError) {
                if (e.status == 401) {
                    prefs.token = ""
                    LiveState.ui.update { it.copy(needsEnroll = true, warning = "Cihaz bağlantısı geçersiz. Davet koduyla yeniden bağlayın.") }
                    main.post { shutdown() }
                    return
                }
                failures++
                LiveState.warning(if (e.status == 429) "Ücretsiz çeviri sınırı doldu, biraz bekleniyor…" else e.message ?: "Sunucu hatası")
                if (e.status == 429) Thread.sleep(5000)
            } catch (e: Exception) {
                failures++
                LiveState.warning("İnternet/sunucu hatası: ${e.message ?: e.javaClass.simpleName}")
                Thread.sleep(min(5000L, 500L * failures))
            }
            if (failures == 0 && LiveState.ui.value.warning.let { it.startsWith("Ücretsiz") || it.startsWith("İnternet") || it.startsWith("Sunucu") }) LiveState.warning("")
        }
    }

    // ---- speech -------------------------------------------------------------------------------------------

    private fun startTts() {
        val ready = CountDownLatch(1)
        var ok = false
        tts = TextToSpeech(this) { status -> ok = status == TextToSpeech.SUCCESS; ready.countDown() }
        Thread {
            ready.await(10, TimeUnit.SECONDS)
            val t = tts ?: return@Thread
            val tr = Locale("tr", "TR")
            if (!ok || t.isLanguageAvailable(tr) < TextToSpeech.LANG_AVAILABLE) {
                LiveState.warning("Türkçe ses paketi yok. Ayarlar › Metin okuma (TTS) › Google › Türkçe sesi indirin.")
                return@Thread
            }
            t.language = tr
            // Local Turkish voices first (network voices add delay), stable order so speakers keep their voice.
            trVoices = runCatching {
                t.voices.orEmpty().filter { it.locale.language == "tr" && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                    .sortedWith(compareBy<Voice>({ it.isNetworkConnectionRequired }, { it.name }))
            }.getOrDefault(emptyList())
        }.start()
    }

    private fun ttsLoop() {
        val file = File(cacheDir, "dub_line.wav")
        while (running) {
            val s = try { toSpeak.pollFirst(500, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { null } ?: continue
            val t = tts ?: continue
            if (System.currentTimeMillis() - s.endedAt > MAX_LAG_MS) continue
            // Fit the line into the original duration (Turkish ≈ 14 characters a second at rate 1.0).
            val needed = s.text.length / 14.0 * 1000
            val backlog = if (toSpeak.isNotEmpty() || dub.pendingMs(RATE) > 1500) 1.15 else 1.0
            val rate = (needed / max(800.0, s.durationMs.toDouble()) * backlog).coerceIn(1.0, 1.5).toFloat()
            val pcm = synthesize(t, s, rate, file) ?: continue
            dub.add(pcm)
        }
    }

    private fun synthesize(t: TextToSpeech, s: Spoken, rate: Float, file: File): FloatArray? {
        val done = CountDownLatch(1)
        var ok = false
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { ok = true; done.countDown() }
            @Deprecated("old API") override fun onError(id: String?) { done.countDown() }
            override fun onError(id: String?, code: Int) { done.countDown() }
        })
        if (trVoices.isNotEmpty()) runCatching { t.voice = trVoices[(s.voice.voiceIndex * 2 + (if (s.voice.female) 0 else 1)) % trVoices.size] }
        t.setPitch(s.voice.ttsPitch)
        t.setSpeechRate(rate)
        file.delete()
        if (t.synthesizeToFile(s.text, null, file, "l${System.nanoTime()}") != TextToSpeech.SUCCESS) return null
        if (!done.await(15, TimeUnit.SECONDS) || !ok) return null
        val wav = runCatching { Audio.readWav(file.readBytes()) }.getOrNull() ?: return null
        return Audio.resample(wav.samples, wav.sampleRate, RATE)
    }

    // ---- volume -------------------------------------------------------------------------------------------

    /**
     * Silences the original: media volume → 0 while this app plays on the alarm channel. Volume keys (TV remote)
     * then change the dub: a raised media volume is moved over to the alarm channel and media goes back to 0.
     * HDMI sticks/boxes often have a fixed media volume (the TV's own volume is used); then muting is impossible.
     */
    private fun muteOriginal() {
        if (!prefs.muteOriginal) return
        if (!prefs.separateChannel) { LiveState.warning("“Ayrı ses kanalı” kapalıyken orijinal ses kısılamaz."); return }
        if (audio.isVolumeFixed) {
            LiveState.warning("Bu cihazın medya sesi sabit (HDMI). Orijinal ses kısılamıyor; TV'nin sesi ikisini birlikte değiştirir.")
            return
        }
        val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (prefs.savedMusicVolume < 0) prefs.savedMusicVolume = now
        val maxMusic = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val maxAlarm = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
        if (prefs.savedAlarmVolume < 0) prefs.savedAlarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        // Start the dub as loud as the film was.
        val alarm = ((max(now, prefs.savedMusicVolume).toFloat() / maxMusic) * maxAlarm).toInt().coerceIn(1, maxAlarm)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, alarm, 0) }
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0) }
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) != 0) {
            LiveState.warning("Medya sesi kısılamadı; orijinal ses de duyulabilir.")
            return
        }
        val obs = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                if (!running) return
                val m = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (m <= 0) return
                val a = audio.getStreamVolume(AudioManager.STREAM_ALARM)
                runCatching {
                    audio.setStreamVolume(AudioManager.STREAM_ALARM, min(maxAlarm, a + 1), 0)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                }
            }
        }
        volumeObserver = obs
        contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, obs)
    }

    // ---- lifecycle ----------------------------------------------------------------------------------------

    private fun shutdown() {
        val wasRunning = running
        running = false
        volumeObserver?.let { contentResolver.unregisterContentObserver(it) }
        volumeObserver = null
        listOf(captureThread, netThread, ttsThread).forEach { runCatching { it?.join(1500) } }
        runCatching { record?.stop() }; runCatching { record?.release() }; record = null
        runCatching { track?.stop() }; runCatching { track?.release() }; track = null
        runCatching { projection?.stop() }; projection = null
        runCatching { tts?.shutdown() }; tts = null
        restoreVolume(this)
        LiveState.ui.update { it.copy(running = false, status = if (wasRunning) "Durdu" else it.status, level = 0f) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { if (running) shutdown(); super.onDestroy() }

    private fun notification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Canlı dublaj", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, DubService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Canlı Dublaj")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Durdur", stop).build())
            .build()
    }

    private fun notify(text: String) { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text)) }
}

/** Dub voice samples waiting to be mixed in (48 kHz mono, -1..1). */
class PcmQueue {
    private val q = ArrayDeque<FloatArray>()
    private var pos = 0
    @Synchronized fun add(x: FloatArray) { if (x.isNotEmpty()) q.addLast(x) }
    @Synchronized fun clear() { q.clear(); pos = 0 }
    @Synchronized fun pendingMs(rate: Int): Long = (q.sumOf { it.size.toLong() } - pos) * 1000 / rate
    /** Fills [out] (zeros when idle); true while a voice is playing. */
    @Synchronized fun read(out: FloatArray, n: Int): Boolean {
        var i = 0
        val had = q.isNotEmpty()
        while (i < n && q.isNotEmpty()) {
            val head = q.first()
            val k = min(n - i, head.size - pos)
            System.arraycopy(head, pos, out, i, k)
            i += k; pos += k
            if (pos >= head.size) { q.removeFirst(); pos = 0 }
        }
        while (i < n) out[i++] = 0f
        return had
    }
}
