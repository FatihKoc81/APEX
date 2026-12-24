package com.apex.app

import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import androidx.activity.ComponentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal sealed interface ScreenShot {
    class Taken(val jpegBase64: String) : ScreenShot
    data object NotAllowed : ScreenShot
    data object Protected : ScreenShot
    data object Failed : ScreenShot
}

/** Takes one picture of the current screen when the owner says "çek". Reads no text, no key presses, no events. */
class ScreenEyeService : AccessibilityService() {
    override fun onServiceConnected() { ScreenEye.service = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean { if (ScreenEye.service === this) ScreenEye.service = null; return super.onUnbind(intent) }
    override fun onDestroy() { if (ScreenEye.service === this) ScreenEye.service = null; super.onDestroy() }

    /** Blocks the caller (never the main thread) for at most a few seconds. */
    internal fun shoot(): ScreenShot {
        if (Build.VERSION.SDK_INT < 30) return ScreenShot.Failed
        repeat(3) {
            val done = CountDownLatch(1)
            val out = AtomicReference<ScreenShot?>(null)
            var tooSoon = false
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, { it.run() }, object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        out.set(runCatching {
                            result.hardwareBuffer.use { buffer ->
                                val hard = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) ?: return@runCatching ScreenShot.Failed
                                val soft = hard.copy(Bitmap.Config.ARGB_8888, false); hard.recycle()
                                try { ScreenEye.encode(soft)?.let { jpeg -> ScreenShot.Taken(jpeg) } ?: ScreenShot.Protected } finally { soft.recycle() }
                            }
                        }.getOrDefault(ScreenShot.Failed))
                        done.countDown()
                    }
                    override fun onFailure(errorCode: Int) {
                        if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) tooSoon = true
                        else out.set(if (errorCode == SECURE_WINDOW) ScreenShot.Protected else ScreenShot.Failed)
                        done.countDown()
                    }
                })
                if (!done.await(5, TimeUnit.SECONDS)) return ScreenShot.Failed
                if (!tooSoon) return out.get() ?: ScreenShot.Failed
                Thread.sleep(1100) // Android allows about one picture a second.
            } catch (_: InterruptedException) { Thread.currentThread().interrupt(); return ScreenShot.Failed }
            catch (_: Exception) { return ScreenShot.Failed }
        }
        return ScreenShot.Failed
    }
    private companion object { const val SECURE_WINDOW = 6 } // ERROR_TAKE_SCREENSHOT_SECURE_WINDOW, Android 14+
}

internal object ScreenEye {
    const val EXTRA_ASK = "apex_ekran_izni"
    private const val CHANNEL = "hey_apex_izin"
    private const val NOTE = 4712
    private const val MAX_SIDE = 1440
    private const val MAX_BYTES = 640_000 // base64 stays below the server's limit
    @Volatile var service: ScreenEyeService? = null
    /** The voice helper or a tapped notification wants the explanation dialog; the workspace shows it and clears this. */
    val askRequested = MutableStateFlow(false)

    fun request(intent: Intent?) { if (intent?.getBooleanExtra(EXTRA_ASK, false) == true) { intent.removeExtra(EXTRA_ASK); askRequested.value = true } }
    private fun component(c: Context) = ComponentName(c, ScreenEyeService::class.java)
    /** Declared only in APEX Test; the Play build has no such service. */
    fun available(c: Context) = Build.VERSION.SDK_INT >= 30 && runCatching { c.packageManager.getServiceInfo(component(c), 0) }.isSuccess
    fun shoot(): ScreenShot = service?.shoot() ?: ScreenShot.NotAllowed

    /** Null when every sampled point is black: Android hides protected screens that way. */
    fun encode(source: Bitmap): String? {
        if ((0 until 12).all { y -> (0 until 8).all { x -> source.getPixel((source.width - 1) * x / 7, (source.height - 1) * y / 11) and 0x00ffffff == 0 } }) return null
        var side = MAX_SIDE
        while (side >= 640) {
            val scale = minOf(1f, side.toFloat() / maxOf(source.width, source.height))
            val small = Bitmap.createScaledBitmap(source, maxOf(1, (source.width * scale).toInt()), maxOf(1, (source.height * scale).toInt()), true)
            // The canvas may be translucent; JPEG has no alpha, so paint it on black.
            val flat = Bitmap.createBitmap(small.width, small.height, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(flat).apply { drawColor(Color.BLACK); drawBitmap(small, 0f, 0f, null) }
            if (small !== source) small.recycle()
            val out = ByteArrayOutputStream()
            val ok = flat.compress(Bitmap.CompressFormat.JPEG, 78, out); flat.recycle()
            if (ok && out.size() <= MAX_BYTES) return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            side -= 320
        }
        return null
    }

    /** True when the explanation opens in APEX itself. From the background only a notification can lead there. */
    fun askFromVoice(c: Context): Boolean {
        val state = ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }
        if (state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) { askRequested.value = true; return true }
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Hey APEX izinleri", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 9, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_ASK, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { nm.notify(NOTE, Notification.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("“Çek” için ekran izni")
            .setContentText("Dokun, izni bir kez aç.").setContentIntent(open).setAutoCancel(true).build()) }
        return false
    }

    fun ask(activity: ComponentActivity) {
        activity.getSystemService(NotificationManager::class.java).cancel(NOTE)
        if (service != null || activity.isFinishing) return
        AlertDialog.Builder(activity).setTitle("“Çek” için ekran izni").setMessage(EXPLAIN)
            .setNegativeButton("Vazgeç", null)
            .setNeutralButton("Uygulama bilgisi") { _, _ -> open(activity, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))) }
            .setPositiveButton("Ayarı aç") { _, _ ->
                val key = component(activity).flattenToString()
                open(activity, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).putExtra(":settings:fragment_args_key", key)
                    .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) }))
            }.show()
    }
    private fun open(activity: ComponentActivity, intent: Intent) { runCatching { activity.startActivity(intent) } }

    const val EXPLAIN = "“Hey APEX” deyip “çek” dediğinde ekranının o anki resmi çekilir ve sorunla birlikte Google'ın ücretsiz Gemini modeline gönderilir. Resim telefonda saklanmaz. " +
        "Google, ücretsiz kullanımda gönderilenleri modellerini geliştirmek için kullanabilir; banka ya da şifre ekranında “çek” deme.\n\n" +
        "1. “Ayarı aç”a dokun, listeden APEX Test'i seçip aç.\n" +
        "2. “Kısıtlanmış ayar” uyarısı çıkarsa buraya dön, “Uygulama bilgisi”ne dokun, sağ üstteki üç noktadan “Kısıtlanmış ayarlara izin ver”i seç, sonra 1. adımı tekrarla.\n\n" +
        "Bir banka uygulaması bu izin yüzünden uyarırsa aynı yerden kapatabilirsin."
}
