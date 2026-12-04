package com.apex.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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

/**
 * "Hey APEX" (owner 2026-12-04: "Hey Apex diyince dinlemeye başlasın, telefon kapalıyken de"). A microphone foreground
 * service listens all the time with an offline Vosk model (English small model, grammar "hey apex" only — nothing leaves
 * the phone until the wake phrase is heard). On the phrase it wakes the screen and opens APEX in voice mode, which takes
 * the order; the service releases the microphone meanwhile and starts again when voice mode ends ([resume]).
 */
class WakeService : Service() {
    @Volatile private var running = false
    private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    // Owner 2026-12-04: "telefon cebimdeyken kendi kendine uyanıyor" — no wake while the proximity sensor is covered.
    @Volatile private var covered = false
    private var proximity: SensorEventListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopEverything(); stopSelf(); return START_NOT_STICKY }
            ACTION_RESUME -> paused = false
        }
        notify("Hey APEX dinleniyor")
        if (worker?.isAlive != true) {
            running = true
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "apex:hey").apply { acquire() }
            worker = Thread { loop() }.apply { start() }
            val sm = getSystemService(SENSOR_SERVICE) as SensorManager
            sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sensor ->
                val l = object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) { covered = e.values[0] < minOf(sensor.maximumRange, 3f) }
                    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
                }
                proximity = l
                sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() { stopEverything(); super.onDestroy() }

    private fun stopEverything() {
        running = false
        worker?.interrupt(); worker = null
        runCatching { wakeLock?.release() }; wakeLock = null
        proximity?.let { runCatching { (getSystemService(SENSOR_SERVICE) as SensorManager).unregisterListener(it) } }; proximity = null
        state.value = "off"
    }

    private fun loop() {
        val model = try { loadModel() } catch (e: Exception) {
            state.value = "error"; notify("Hey APEX modeli indirilemedi: ${e.message ?: "bağlantı"}"); running = false; return
        }
        notify("Hey APEX dinleniyor")
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val buf = ByteArray(maxOf(min, 4096))
        while (running) {
            if (paused) {
                state.value = "paused"
                if (!voiceActive && System.currentTimeMillis() - pausedAt > 4 * 60_000) paused = false else { Thread.sleep(500); continue }
            }
            state.value = "listening"
            val rec = try {
                @Suppress("MissingPermission")
                AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buf.size * 2)
            } catch (_: Exception) { Thread.sleep(3000); continue }
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); Thread.sleep(3000); continue }
            // "apex" alone woke the phone from pocket noise; only the full phrase, heard clearly, wakes it now.
            val recognizer = Recognizer(model, rate.toFloat(), "[\"hey apex\", \"okay apex\", \"hi apex\", \"hey\", \"okay\", \"[unk]\"]")
            recognizer.setWords(true)
            var heard = false
            try {
                rec.startRecording()
                while (running && !paused) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) { Thread.sleep(50); continue }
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
            if (heard) wake()
        }
    }

    private fun boost(b: ByteArray, n: Int, k: Float) {
        var i = 0
        while (i + 1 < n) {
            val v = ((b[i].toInt() and 0xff) or (b[i + 1].toInt() shl 8)).toShort() * k
            val c = v.coerceIn(-32768f, 32767f).toInt()
            b[i] = (c and 0xff).toByte(); b[i + 1] = ((c shr 8) and 0xff).toByte()
            i += 2
        }
    }

    /** Screen on + APEX in voice mode; the mic stays free until [resume] (or 4 minutes). */
    private fun wake() {
        paused = true; pausedAt = System.currentTimeMillis()
        state.value = "woke"
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        runCatching { pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "apex:screen").acquire(10_000) }
        val open = Intent(this, MainActivity::class.java).setAction(ACTION_WAKE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        // Direct start works with "Diğer uygulamaların üzerinde göster"; the full-screen notification covers the lock screen.
        runCatching { startActivity(open) }
        val pi = PendingIntent.getActivity(this, 7, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(WAKE_CHANNEL, "Hey APEX uyanma", NotificationManager.IMPORTANCE_HIGH))
        nm.notify(WAKE_NOTE, Notification.Builder(this, WAKE_CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("APEX dinliyor").setContentText("Talimatını söyle").setCategory(Notification.CATEGORY_CALL)
            .setFullScreenIntent(pi, true).setContentIntent(pi).setAutoCancel(true).setTimeoutAfter(15_000).build())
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
        const val ACTION_WAKE = "com.apex.app.HEY_APEX"
        private const val ACTION_STOP = "stop"
        private const val ACTION_RESUME = "resume"
        private const val CHANNEL = "hey_apex"
        private const val WAKE_CHANNEL = "hey_apex_wake"
        private const val NOTE = 4711
        private const val WAKE_NOTE = 4712
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        private const val MIN_CONF = 0.7
        @Volatile var paused = false
        /** Set when the wake phrase opened APEX; the UI clears it when voice mode starts. */
        @Volatile var pendingWake = false
        /** APEX voice mode holds the microphone (set by the UI). */
        @Volatile var voiceActive = false
        @Volatile private var pausedAt = 0L
        /** off / download / listening / paused / woke / error */
        val state = MutableStateFlow("off")
        /** Bumped when the wake phrase opens APEX; the UI starts voice mode. */
        val wakes = MutableStateFlow(0)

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
