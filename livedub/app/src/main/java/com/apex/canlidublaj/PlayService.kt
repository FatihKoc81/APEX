package com.apex.canlidublaj

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import java.io.File
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Plays a prepared Turkish dub script in sync with the film app (Netflix, HBO Max, YouTube, a browser…):
 * the film's position comes from its MediaSession (notification access), each line is rendered by the Turkish
 * TTS ~20 s ahead and written to an AudioTrack on the alarm channel exactly when its subtitle starts.
 * The film app keeps playing at a third of its volume (media channel); volume keys keep that ratio.
 * Without notification access it falls back to a manual clock that starts at Başlat and pauses when no media plays.
 */
class PlayService : Service() {
    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_SHIFT = "shift"
        const val EXTRA_FILM = "film"
        const val EXTRA_SHIFT = "shift_ms"
        private const val CHANNEL = "film_dublaj"
        private const val NOTIF_ID = 8
        private const val RATE = 24000
        private const val TAG = "FilmDublaj"

        fun hasAccess(ctx: Context) = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        fun stop(ctx: Context) { ctx.startService(Intent(ctx, PlayService::class.java).setAction(ACTION_STOP)) }
        fun shift(ctx: Context, ms: Int) { ctx.startService(Intent(ctx, PlayService::class.java).setAction(ACTION_SHIFT).putExtra(EXTRA_SHIFT, ms)) }

    }

    private lateinit var prefs: Prefs
    private lateinit var audio: AudioManager
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var film: Film? = null
    private var track: AudioTrack? = null
    private var tts: TurkishTts? = null
    private val rendered = ConcurrentHashMap<Int, FloatArray>()
    private val out = LinkedBlockingDeque<FloatArray>()
    @Volatile private var clockNext = 0
    @Volatile private var lastPos = 0L
    @Volatile private var flushRequested = false
    private var threads = listOf<Thread>()
    private var controller: MediaController? = null
    private var sessions: MediaSessionManager? = null
    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { pickController(it) }
    // Manual clock (no notification access).
    private var manualBase = 0L
    private var manualStartedAt = 0L
    private var manualRunning = false
    private var quietSince = 0L
    private var volumeObserver: ContentObserver? = null
    @Volatile private var ourVolumeChange = false

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); prefs = Prefs(this); audio = getSystemService(AUDIO_SERVICE) as AudioManager }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> shutdown()
            ACTION_SHIFT -> { prefs.offsetMs = prefs.offsetMs + intent.getIntExtra(EXTRA_SHIFT, 0); flushRequested = true; notifyText() }
            ACTION_START -> {
                startForeground(NOTIF_ID, notification("Hazırlanıyor…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                if (running) shutdown(keepService = true)
                val f = FilmStore.load(this, intent.getStringExtra(EXTRA_FILM) ?: "")
                if (f == null || f.lines.isEmpty()) { PlayState.ui.update { it.copy(warning = "Dublaj dosyası okunamadı.") }; shutdown(); return START_NOT_STICKY }
                begin(f)
            }
        }
        return START_NOT_STICKY
    }

    private fun begin(f: Film) {
        film = f
        running = true
        rendered.clear(); out.clear(); clockNext = 0
        PlayState.ui.value = PlayUi(filmId = f.id, title = f.title, running = true, source = "Film bekleniyor…")
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(max(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2, 9600))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        track!!.play()
        if (hasAccess(this)) {
            val msm = getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
            sessions = msm
            runCatching {
                val cn = ComponentName(this, MediaListener::class.java)
                msm.addOnActiveSessionsChangedListener(sessionsListener, cn, main)
                pickController(msm.getActiveSessions(cn))
            }.onFailure { warn("Film uygulaması okunamadı: ${it.message}") }
        } else {
            manualBase = 0; manualStartedAt = SystemClock.elapsedRealtime(); manualRunning = true
            PlayState.ui.update { it.copy(source = "Elle senkron: film baştan başlatılmalı") }
        }
        lowerFilm()
        val t = TurkishTts(this, "film_line.wav"); tts = t
        threads = listOf(Thread(::renderLoop, "film-tts"), Thread(::scheduleLoop, "film-clock"), Thread(::writeLoop, "film-out"))
        threads.forEach { it.start() }
        notifyText()
    }

    // ---- where is the film? -------------------------------------------------------------------------------

    private fun pickController(list: List<MediaController>?) {
        val title = film?.title ?: ""
        val candidates = list.orEmpty().filter { it.packageName != packageName }
        val best = candidates.sortedWith(compareByDescending<MediaController> { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            .thenByDescending { PlayServiceTitle.score(it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "", title) }).firstOrNull()
        if (best != null && best.sessionToken != controller?.sessionToken) {
            controller = best
            val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(best.packageName, 0)).toString() }.getOrDefault(best.packageName)
            val what = best.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
            PlayState.ui.update { it.copy(source = if (what.isBlank()) app else "$app — $what") }
            flushRequested = true
        }
    }

    /** Film position in ms (with the user's offset) or null while paused / unknown. */
    private fun position(): Long? {
        val off = prefs.offsetMs
        if (sessions != null) {
            val c = controller
            val st = c?.playbackState
            if (c == null || st == null || st.state != PlaybackState.STATE_PLAYING) {
                // Re-pick now and then (the film app may have started after Başlat).
                if (SystemClock.elapsedRealtime() % 1000 < 50) main.post { runCatching { pickController(sessions?.getActiveSessions(ComponentName(this, MediaListener::class.java))) } }
                return null
            }
            val since = SystemClock.elapsedRealtime() - st.lastPositionUpdateTime
            return st.position + (since * st.playbackSpeed).toLong() - off
        }
        // Manual clock: pauses while no media plays (the film was paused).
        val now = SystemClock.elapsedRealtime()
        val active = audio.isMusicActive
        if (!active) { if (quietSince == 0L) quietSince = now } else quietSince = 0
        val paused = quietSince != 0L && now - quietSince > 700
        if (paused && manualRunning) { manualBase += now - manualStartedAt; manualRunning = false }
        if (!paused && !manualRunning) { manualStartedAt = now; manualRunning = true }
        if (!manualRunning) return null
        return manualBase + (now - manualStartedAt) - off
    }

    // ---- threads ------------------------------------------------------------------------------------------

    private fun scheduleLoop() {
        val f = film ?: return
        val clock = CueClock(LongArray(f.lines.size) { f.lines[it].s })
        var wasPlaying = false
        var tick = 0
        while (running) {
            Thread.sleep(40)
            val pos = position()
            if (pos == null) {
                if (wasPlaying) { flushAudio(resume = false); wasPlaying = false }
                clock.reset()
                continue
            }
            if (!wasPlaying) { track?.play(); wasPlaying = true }
            if (flushRequested) { flushRequested = false; flushAudio(); clock.reset() }
            val t = clock.tick(pos)
            if (t.jumped) { flushAudio(); rendered.clear() }
            lastPos = pos; clockNext = clock.next
            for (i in t.due) {
                val pcm = rendered.remove(i) ?: continue // not rendered in time: skip rather than lag
                out.offerLast(pcm)
                PlayState.ui.update { it.copy(line = "${f.lines[i].sp}: ${f.lines[i].t}") }
            }
            if (++tick % 25 == 0) PlayState.ui.update { it.copy(position = clockText(pos)) }
        }
    }

    private fun renderLoop() {
        val t = tts ?: return
        if (!t.start()) { warn(t.error); return }
        val f = film ?: return
        val voices = castVoices(f.speakers)
        val sesDir = FilmStore.sesDir(this, f.id)
        // Sahip 2026-11-29 "OpenAI ile hazırla": her satır sunucuda OpenAI ile, karakterin sesi ve satırın duygusuyla seslendirilir.
        // Sunucu yeni sürüme geçmemişse (404) ya da ulaşılamazsa telefonun kendi sesine düşülür.
        var bulut = true; var bulutHata = 0; var bulutUyari = false
        val narrator = Speakers.Voice(0, false, 0, 1.0f)
        while (running) {
            val from = clockNext
            val horizon = lastPos + 20_000
            var did = false
            var i = from
            while (running && i < f.lines.size && f.lines[i].s <= horizon && rendered.size < 14) {
                if (!rendered.containsKey(i)) {
                    val l = f.lines[i]
                    val slot = min(l.e - l.s, (f.lines.getOrNull(i + 1)?.s ?: l.e + 2000) - l.s)
                    val v = voices[l.sp] ?: narrator
                    val hiz = fitRate(l.t.length, slot)
                    // Ortak kütüphane (2026-11-29): satır sesi önce telefonda (indirilmiş film), sonra sunucunun deposunda aranır;
                    // OpenAI'a yalnız hiç seslendirilmemiş satır için gidilir. İnen ses telefonda kalır.
                    val yerel = File(sesDir, sesAnahtari(l.t, l.g, v.voiceIndex, l.d, hiz))
                    val pcm = (if (yerel.exists()) Decode.pcm(this, yerel.readBytes(), RATE) else null) ?: (if (bulut) runCatching {
                        val ses = FilmApi.tts(prefs.token, l.t, l.g, v.voiceIndex, l.d, hiz)
                        val p = Decode.pcm(this, ses, RATE) ?: error("Geçersiz ses")
                        runCatching { sesDir.mkdirs(); yerel.writeBytes(ses) }
                        p
                    }.onSuccess { bulutHata = 0 }.onFailure { e ->
                        bulutHata++
                        if ((e is ApiError && (e.status == 404 || e.status == 503 || e.status == 429)) || bulutHata >= 3) {
                            bulut = false
                            if (!bulutUyari) { bulutUyari = true; warn(if (e is ApiError && e.status == 404) "Doğal ses sunucuda henüz açık değil; telefonun kendi sesi kullanılıyor."
                                else if (e is ApiError && e.status == 429) "Bu ayın doğal ses bütçesi doldu; yeni satırlar telefonun sesiyle okunuyor."
                                else "Doğal ses alınamadı (${e.message}); telefonun kendi sesi kullanılıyor.") }
                        }
                    }.getOrNull() else null) ?: t.render(l.t, v, hiz, RATE)
                    if (pcm != null && i >= clockNext) rendered[i] = pcm
                    did = true
                    break
                }
                i++
            }
            if (!did) Thread.sleep(100)
        }
    }

    private fun sesAnahtari(t: String, g: String, rank: Int, d: String, hiz: Float): String {
        val h = java.security.MessageDigest.getInstance("SHA-1").digest("$t|$g|$rank|$d|${Math.round(hiz.coerceIn(1f, 1.6f) * 20)}".toByteArray())
        return h.joinToString("") { "%02x".format(it) } + ".ses"
    }

    private fun writeLoop() {
        val buf = ShortArray(2400)
        while (running) {
            val pcm = try { out.pollFirst(200, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { null } ?: continue
            val gain = prefs.dubPercent / 100f
            var k = 0
            while (k < pcm.size && running && !flushRequested) {
                val n = min(buf.size, pcm.size - k)
                for (j in 0 until n) buf[j] = Audio.clip(pcm[k + j] * gain)
                track?.write(buf, 0, n)
                k += n
            }
        }
    }

    /** Drops what is queued or playing (seek, pause, shift). */
    private fun flushAudio(resume: Boolean = true) {
        out.clear()
        runCatching { track?.pause(); track?.flush(); if (resume) track?.play() }
    }

    // ---- volume -------------------------------------------------------------------------------------------

    /** Film app (media channel) → a third of its volume; the dub (alarm channel) at the film's old level. */
    private fun lowerFilm() {
        if (audio.isVolumeFixed) { warn("Bu cihazda medya sesi sabit (HDMI): film sesi kısılamıyor, TV kumandasıyla ikisi birlikte değişir."); return }
        val maxMusic = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val maxAlarm = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
        val music = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (prefs.savedMusicVolume < 0) prefs.savedMusicVolume = music
        if (prefs.savedAlarmVolume < 0) prefs.savedAlarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val level = max(music, 1)
        setVol(AudioManager.STREAM_ALARM, (level.toFloat() / maxMusic * maxAlarm).roundToInt().coerceIn(1, maxAlarm))
        setVol(AudioManager.STREAM_MUSIC, max(1, (level * prefs.filmPercent / 100f).roundToInt()))
        // Volume keys change the film; keep the dub at film × 3 so the ratio stays.
        val obs = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                if (!running || ourVolumeChange) return
                val m = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                val dubLevel = m * 100f / prefs.filmPercent
                setVol(AudioManager.STREAM_ALARM, (dubLevel / maxMusic * maxAlarm).roundToInt().coerceIn(if (m == 0) 0 else 1, maxAlarm))
            }
        }
        volumeObserver = obs
        contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, obs)
    }

    private fun setVol(stream: Int, v: Int) {
        ourVolumeChange = true
        runCatching { audio.setStreamVolume(stream, v, 0) }
        main.postDelayed({ ourVolumeChange = false }, 300)
    }

    // ---- lifecycle ----------------------------------------------------------------------------------------

    private fun warn(s: String) { PlayState.ui.update { it.copy(warning = s) } }

    private fun shutdown(keepService: Boolean = false) {
        running = false
        volumeObserver?.let { contentResolver.unregisterContentObserver(it) }; volumeObserver = null
        runCatching { sessions?.removeOnActiveSessionsChangedListener(sessionsListener) }; sessions = null; controller = null
        threads.forEach { runCatching { it.join(1500) } }; threads = emptyList()
        runCatching { track?.stop() }; runCatching { track?.release() }; track = null
        tts?.shutdown(); tts = null
        DubService.restoreVolume(this)
        PlayState.ui.update { it.copy(running = false, line = "") }
        if (!keepService) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    }

    override fun onDestroy() { if (running) shutdown(keepService = true); super.onDestroy() }

    private fun clockText(ms: Long): String { val s = max(0L, ms / 1000); return "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) }

    private fun notifyText() {
        val off = prefs.offsetMs
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification("${film?.title ?: ""} — Türkçe dublaj açık" + if (off != 0) " (kayma ${"%+.1f".format(off / 1000f)} sn)" else ""))
    }

    private fun notification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Film dublajı", NotificationManager.IMPORTANCE_LOW))
        fun svc(code: Int, i: Intent) = PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val earlier = svc(11, Intent(this, PlayService::class.java).setAction(ACTION_SHIFT).putExtra(EXTRA_SHIFT, -500))
        val later = svc(12, Intent(this, PlayService::class.java).setAction(ACTION_SHIFT).putExtra(EXTRA_SHIFT, 500))
        val stop = svc(13, Intent(this, PlayService::class.java).setAction(ACTION_STOP))
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("DublajTR")
            .setContentText(text)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Ses erken", earlier).build())
            .addAction(Notification.Action.Builder(null, "Ses geç", later).build())
            .addAction(Notification.Action.Builder(null, "Durdur", stop).build())
            .build()
    }

    @Suppress("unused") private fun log(s: String) = Log.d(TAG, s)
}
