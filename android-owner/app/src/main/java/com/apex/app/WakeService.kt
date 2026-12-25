package com.apex.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.IOException
import java.util.UUID

/** Offline phrase detector. The microphone is idle while the screen is off or locked. */
class WakeService : Service() {
    @Volatile private var running = false
    @Volatile private var reviewMode = false
    @Volatile private var reviewToken: String? = null
    @Volatile private var covered = false
    @Volatile private var screenOff = false
    private var worker: Thread? = null
    private var proximity: SensorEventListener? = null
    private var guide: WakeScreenGuide? = null
    private val screenEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                screenOff = true
                guide?.cancel()
                ScreenShare.stop(this@WakeService)
            } else {
                screenOff = false
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        screenOff = !getSystemService(PowerManager::class.java).isInteractive
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenEvents, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(screenEvents, filter)
        // A hand or face near the sensor must not cut off a talk that has already begun; it only blocks waking up.
        guide = WakeScreenGuide(this, { reviewMode }) { (if (reviewMode) ready() else awake()) && !voiceActive }
    }

    private fun allowed() = if (reviewMode) reviewToken != null && ReviewVoiceScope.wakeSession()?.token == reviewToken
        else OwnerWakeScope.current() != null && OwnerWakeScope.wanted(this)

    private fun awake() = usable(covered = false)
    private fun ready() = usable(covered)
    private fun usable(covered: Boolean) = running && canUseHeyApex(
        enabled = allowed(),
        screenOn = !screenOff && getSystemService(PowerManager::class.java).isInteractive,
        locked = getSystemService(KeyguardManager::class.java).let { it.isKeyguardLocked || it.isDeviceLocked },
        covered = covered,
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP, ACTION_STOP_REVIEW -> {
                if (reviewMode) { ReviewVoiceScope.disableWake(reviewToken); ScreenShare.stop(this) }
                else if (intent?.action == ACTION_STOP) { OwnerWakeScope.want(this, false); ScreenShare.stop(this) }
                stopEverything()
                getSystemService(NotificationManager::class.java).cancel(NOTE)
                stopSelf(); return START_NOT_STICKY
            }
            ACTION_RESUME -> paused = false
            ACTION_START_REVIEW -> {
                val candidate = ReviewVoiceScope.wakeSession()
                if (candidate == null || (worker?.isAlive == true && (!reviewMode || reviewToken != candidate.token))) {
                    candidate?.let { ReviewVoiceScope.disableWake(it.token) }
                    stopSelf(); return START_NOT_STICKY
                }
                reviewMode = true
                reviewToken = candidate.token
            }
        }
        if (!allowed()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker?.isAlive != true) {
            running = true
            modelProgress.value = 0
            state.value = "preparing"
            startForegroundNotice("Ses modeli hazırlanıyor…")
            worker = Thread { loop() }.apply { start() }
            val sm = getSystemService(SENSOR_SERVICE) as SensorManager
            sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sensor ->
                val l = object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) {
                        covered = e.values[0] < minOf(sensor.maximumRange, 3f)
                        if (covered && reviewMode) guide?.cancel()
                    }
                    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
                }
                proximity = l
                sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
        return START_NOT_STICKY // A restart from the background may not open the microphone; the app turns it on again.
    }

    override fun onDestroy() {
        stopEverything(preserveError = state.value == "error")
        if (reviewMode) ReviewVoiceScope.disableWake(reviewToken)
        ScreenShare.stop(this)
        unregisterReceiver(screenEvents)
        guide?.close()
        guide = null
        super.onDestroy()
    }

    private fun stopEverything(preserveError: Boolean = false) {
        running = false
        worker?.interrupt(); worker = null
        guide?.cancel()
        proximity?.let { runCatching { (getSystemService(SENSOR_SERVICE) as SensorManager).unregisterListener(it) } }; proximity = null
        if (!preserveError) state.value = "off"
    }

    private fun loop() {
        val model = try { loadModel() } catch (_: InterruptedException) { return } catch (e: Throwable) {
            if (alive()) {
                android.util.Log.w("ApexWakeService", "Bundled wake model could not be initialized", e)
                publish("error", "Ses modeli açılamadı. Hey APEX’e dokunarak tekrar deneyin.")
                running = false
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf()
            }
            return
        }
        try {
            if (!alive()) return
            modelProgress.value = 100
            publish("ready", "Hey APEX hazır. Ekran açık ve kilit kaldırılmışken dinler.")
            detect(model)
        } finally { model.close() }
    }

    private fun alive() = running && !Thread.currentThread().isInterrupted

    private fun detect(model: Model) {
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val buf = ByteArray(maxOf(min, 4096))
        while (running) {
            if (!allowed()) { stopSelf(); return }
            if (!ready()) {
                publish("screen_paused", "Hey APEX beklemede. Ekran kapalı, kilitli veya örtülü.")
                if (!waitFor(250)) return
                continue
            }
            if (paused || voiceActive) {
                publish("paused", "Hey APEX beklemede. Uygulamada sesli sohbet açık.")
                if (!waitFor(250)) return
                continue
            }
            val rec = try {
                @Suppress("MissingPermission")
                AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buf.size * 2)
            } catch (_: Exception) { if (!waitFor(1000)) return; continue }
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); if (!waitFor(1000)) return; continue }
            // "apex" alone woke the phone from pocket noise; only the full phrase, heard clearly, wakes it now.
            val recognizer = Recognizer(model, rate.toFloat(), "[\"hey apex\", \"okay apex\", \"hi apex\", \"hey\", \"okay\", \"[unk]\"]")
            recognizer.setWords(true)
            var heard = false
            try {
                if (!ready() || paused) continue
                rec.startRecording()
                publish("listening", "Hey APEX dinliyor. Durdurmak için Kapat’a dokun.")
                var lastSound = SystemClock.elapsedRealtime()
                while (ready() && !paused) {
                    val n = rec.read(buf, 0, buf.size, AudioRecord.READ_NON_BLOCKING)
                    if (!ready() || paused) break
                    if (n <= 0) {
                        // A microphone line that stops delivering would leave "Hey APEX" deaf while it claims to listen: open a new one.
                        if (SystemClock.elapsedRealtime() - lastSound > SILENT_LINE_MS) { android.util.Log.w("ApexWakeService", "Microphone delivers nothing; reopening"); break }
                        if (!waitFor(40)) return
                        continue
                    }
                    lastSound = SystemClock.elapsedRealtime()
                    boost(buf, n, 2.0f)
                    if (!recognizer.acceptWaveForm(buf, n)) continue
                    if (covered) continue
                    val res = JSONObject(recognizer.result)
                    if (!Regex("\\b(hey|okay|hi) apex\\b").containsMatchIn(res.optString("text"))) continue
                    val words = res.optJSONArray("result") ?: continue
                    var apexConf = 0.0
                    for (i in 0 until words.length()) words.optJSONObject(i)?.let { if (it.optString("word") == "apex") apexConf = maxOf(apexConf, it.optDouble("conf")) }
                    if (apexConf >= MIN_CONF) { heard = true; break }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { rec.stop() }; rec.release(); recognizer.close()
            }
            if (heard && ready() && !paused) {
                publish("woke", "Hey APEX uyandı.")
                guide?.runSession()
            }
        }
    }

    private fun waitFor(ms: Long): Boolean = try { Thread.sleep(ms); running } catch (_: InterruptedException) { false }

    private fun boost(b: ByteArray, n: Int, k: Float) {
        var i = 0
        while (i + 1 < n) {
            val v = ((b[i].toInt() and 0xff) or (b[i + 1].toInt() shl 8)).toShort() * k
            val c = v.coerceIn(-32768f, 32767f).toInt()
            b[i] = (c and 0xff).toByte(); b[i + 1] = ((c shr 8) and 0xff).toByte()
            i += 2
        }
    }

    private fun notice(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        val legacy = nm.getNotificationChannel(OLD_CHANNEL)
        // Existing user-customized or blocked channel choices take precedence.
        val channel = if (legacy != null && (legacy.importance == NotificationManager.IMPORTANCE_NONE ||
            (Build.VERSION.SDK_INT >= 29 && legacy.hasUserSetImportance()))) OLD_CHANNEL else CHANNEL
        if (nm.getNotificationChannel(channel) == null)
            nm.createNotificationChannel(NotificationChannel(channel, "Hey APEX", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 6, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 8, Intent(this, WakeService::class.java).setAction(if (reviewMode) ACTION_STOP_REVIEW else ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, channel).setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("APEX")
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(open).setShowWhen(false).setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, "Kapat", stop).build()).build()
    }

    private fun startForegroundNotice(text: String) {
        val n = notice(text)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(NOTE, n)
    }

    private fun publish(value: String, text: String, force: Boolean = false) {
        if (!alive() || (!force && state.value == value)) return
        state.value = value
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTE, notice(text)) }
    }

    private fun loadModel(): Model = synchronized(MODEL_LOCK) {
        if (!alive()) throw InterruptedException()
        val root = File(filesDir, "wake-model")
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Ses modeli klasörü açılamadı.")
        val current = File(root, "en-us-0.15")
        val marker = File(current, ".verified")
        if (runCatching { marker.readText() == MODEL_SHA256 }.getOrDefault(false) &&
            WakeModelArchive.hasRequiredFiles(current, REQUIRED_FILES)) {
            try { return@synchronized Model(current.absolutePath) } catch (_: Exception) { current.deleteRecursively() }
        }
        val stage = File(root, "stage-" + UUID.randomUUID())
        if (!stage.mkdir()) throw IOException("Ses modeli hazırlanamıyor.")
        try {
            val input = "wake/$MODEL_FOLDER.zip"
            publish("preparing", "Paket içindeki ses modeli doğrulanıyor…", force = true)
            WakeModelArchive.verify(assets.open(input), MODEL_BYTES, MODEL_SHA256, ::alive)
            WakeModelArchive.unpack(assets.open(input), stage, MODEL_FOLDER, REQUIRED_FILES, MODEL_OUTPUT_BYTES, ::alive) { written ->
                val pct = (written * 90 / MODEL_OUTPUT_BYTES).toInt().coerceIn(0, 90)
                if (pct / 10 > modelProgress.value / 10) {
                    modelProgress.value = pct
                    publish("preparing", "Cihazda ses modeli hazırlanıyor: %$pct", force = true)
                }
            }
            if (!alive()) throw InterruptedException()
            modelProgress.value = 95
            publish("preparing", "Ses modeli açılıyor…", force = true)
            // Vosk's native loader, not merely successful unzip, validates the staged model.
            Model(stage.absolutePath).close()
            if (!alive()) throw InterruptedException()
            File(stage, ".verified").writeText(MODEL_SHA256)
            if (current.exists() && !current.deleteRecursively()) throw IOException("Eski ses modeli kaldırılamadı.")
            if (!stage.renameTo(current)) throw IOException("Ses modeli cihazda kaydedilemedi.")
            return@synchronized Model(current.absolutePath)
        } finally {
            if (stage.exists()) stage.deleteRecursively()
        }
    }

    companion object {
        private const val ACTION_STOP = "stop"
        private const val ACTION_STOP_REVIEW = "review_stop"
        private const val ACTION_RESUME = "resume"
        private const val ACTION_START_REVIEW = "review_start"
        private const val OLD_CHANNEL = "hey_apex"
        private const val CHANNEL = "hey_apex_status"
        private const val NOTE = 4711
        private const val MODEL_FOLDER = "vosk-model-small-en-us-0.15"
        private const val MODEL_BYTES = 41_205_931L
        private const val MODEL_OUTPUT_BYTES = 70_898_967L
        private const val MODEL_SHA256 = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
        private val MODEL_LOCK = Any()
        private val REQUIRED_FILES = setOf("am/final.mdl", "conf/mfcc.conf", "graph/HCLr.fst", "graph/Gr.fst", "ivector/final.ie")
        private const val MIN_CONF = 0.7
        private const val SILENT_LINE_MS = 5000L
        @Volatile var paused = false
        /** APEX voice mode holds the microphone (set by the UI). */
        @Volatile var voiceActive = false
        val modelProgress = MutableStateFlow(0)
        /** off / preparing / ready / listening / screen_paused / paused / woke / error */
        val state = MutableStateFlow("off")

        internal fun startOwner(context: Context): Boolean {
            if (OwnerWakeScope.current() == null) return false
            paused = false
            return runCatching { context.startForegroundService(Intent(context, WakeService::class.java)); true }.getOrDefault(false)
        }
        internal fun startReview(context: Context, session: PlaySession): Boolean {
            if (!ReviewVoiceScope.enableWake(session)) return false
            paused = false
            return runCatching {
                context.startForegroundService(Intent(context, WakeService::class.java).setAction(ACTION_START_REVIEW))
                true
            }.getOrElse { ReviewVoiceScope.disableWake(session.token); false }
        }
        fun stop(context: Context) { context.startService(Intent(context, WakeService::class.java).setAction(ACTION_STOP)) }
        /** Voice mode ended: listen for "Hey APEX" again. */
        fun resume(context: Context) {
            if (state.value == "off" || state.value == "error") return
            paused = false
            runCatching { context.startService(Intent(context, WakeService::class.java).setAction(ACTION_RESUME)) }
        }
    }
}
