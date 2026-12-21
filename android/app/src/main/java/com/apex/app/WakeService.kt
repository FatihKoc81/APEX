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
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Offline phrase detector. The microphone is idle while the screen is off or locked. */
class WakeService : Service() {
    @Volatile private var running = false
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
        guide = WakeScreenGuide(this) { ready() && !voiceActive }
    }

    private fun ready() = running && canUseHeyApex(
        enabled = getSharedPreferences("apex_device_auth", MODE_PRIVATE).getBoolean("hey_apex", false),
        screenOn = !screenOff && getSystemService(PowerManager::class.java).isInteractive,
        locked = getSystemService(KeyguardManager::class.java).let { it.isKeyguardLocked || it.isDeviceLocked },
        covered = covered,
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                getSharedPreferences("apex_device_auth", MODE_PRIVATE).edit().putBoolean("hey_apex", false).apply()
                stopEverything(); stopSelf(); return START_NOT_STICKY
            }
            ACTION_RESUME -> paused = false
        }
        if (!getSharedPreferences("apex_device_auth", MODE_PRIVATE).getBoolean("hey_apex", false)) {
            stopSelf()
            return START_NOT_STICKY
        }
        notify("Hey APEX açık. Yalnız ekran açık ve kilit kaldırılmışken dinler.")
        if (worker?.isAlive != true) {
            running = true
            worker = Thread { loop() }.apply { start() }
            val sm = getSystemService(SENSOR_SERVICE) as SensorManager
            sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sensor ->
                val l = object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) {
                        covered = e.values[0] < minOf(sensor.maximumRange, 3f)
                        if (covered) guide?.cancel()
                    }
                    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
                }
                proximity = l
                sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopEverything()
        unregisterReceiver(screenEvents)
        guide?.close()
        guide = null
        super.onDestroy()
    }

    private fun stopEverything() {
        running = false
        worker?.interrupt(); worker = null
        guide?.cancel()
        proximity?.let { runCatching { (getSystemService(SENSOR_SERVICE) as SensorManager).unregisterListener(it) } }; proximity = null
        state.value = "off"
    }

    private fun loop() {
        val model = try { loadModel() } catch (e: Exception) {
            state.value = "error"; notify("Hey APEX modeli indirilemedi: ${e.message ?: "bağlantı"}"); running = false; return
        }
        try { detect(model) } finally { model.close() }
    }

    private fun detect(model: Model) {
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val buf = ByteArray(maxOf(min, 4096))
        while (running) {
            if (!ready()) {
                state.value = "screen_paused"
                if (!waitFor(250)) return
                continue
            }
            if (paused || voiceActive) {
                state.value = "paused"
                if (!waitFor(250)) return
                continue
            }
            state.value = "listening"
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
                while (ready() && !paused) {
                    val n = rec.read(buf, 0, buf.size)
                    if (!ready() || paused) break
                    if (n <= 0) { if (!waitFor(50)) return; continue }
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
                state.value = "woke"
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

    private fun notify(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Hey APEX", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 6, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 8, Intent(this, WakeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("APEX")
            .setContentText(text).setOngoing(true).setContentIntent(open).setShowWhen(false).setVisibility(Notification.VISIBILITY_SECRET)
            .addAction(Notification.Action.Builder(null, "Kapat", stop).build()).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(NOTE, n)
    }

    /** vosk-model-small-en-us-0.15 (~40 MB) downloaded once into filesDir. */
    private fun loadModel(): Model {
        val dir = File(filesDir, "vosk-en")
        val ready = File(dir, ".ok")
        if (!ready.exists()) {
            state.value = "download"; notify("Hey APEX modeli indiriliyor (40 MB, bir kez)")
            dir.deleteRecursively(); dir.mkdirs()
            val c = URL(MODEL_URL).openConnection() as HttpURLConnection
            c.connectTimeout = 20_000; c.readTimeout = 60_000
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            ZipInputStream(c.inputStream.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val rel = e.name.substringAfter('/', "")
                    if (rel.isEmpty() || rel.contains("..")) continue
                    val out = File(dir, rel)
                    if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); out.outputStream().use { zip.copyTo(it) } }
                }
            }
            ready.writeText("1")
        }
        return Model(dir.absolutePath)
    }

    companion object {
        private const val ACTION_STOP = "stop"
        private const val ACTION_RESUME = "resume"
        private const val CHANNEL = "hey_apex"
        private const val NOTE = 4711
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        private const val MIN_CONF = 0.7
        @Volatile var paused = false
        /** APEX voice mode holds the microphone (set by the UI). */
        @Volatile var voiceActive = false
        /** off / download / listening / paused / woke / error */
        val state = MutableStateFlow("off")

        fun start(context: Context) { paused = false; context.startForegroundService(Intent(context, WakeService::class.java)) }
        fun stop(context: Context) { context.startService(Intent(context, WakeService::class.java).setAction(ACTION_STOP)) }
        /** Voice mode ended: listen for "Hey APEX" again. */
        fun resume(context: Context) {
            if (state.value == "off" || state.value == "error") return
            paused = false
            runCatching { context.startService(Intent(context, WakeService::class.java).setAction(ACTION_RESUME)) }
        }
    }
}
