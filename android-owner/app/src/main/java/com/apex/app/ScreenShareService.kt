package com.apex.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Android's explicit MediaProjection session. Frames are discarded unless a current capture request exists;
 * a captured frame is returned once for local review and never automatically sent or reused. */
class ScreenShareService : Service() {
    private var projection: MediaProjection? = null
    private var reviewProjectionToken: String? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private val frameLock = Any()
    private class FrameRequest {
        val latch = CountDownLatch(1)
        var image: String? = null
    }
    private var requested: FrameRequest? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val resultCode = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            else @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        reviewProjectionToken = ReviewVoiceScope.projectionSession()?.token

        // Must be in the foreground with the mediaProjection type before getMediaProjection().
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            val mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (Build.VERSION.SDK_INT >= 30 && mic) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTIFICATION_ID, notification, types)
        } else startForeground(NOTIFICATION_ID, notification)

        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = manager.getMediaProjection(resultCode, data) ?: run { stopSelf(); return START_NOT_STICKY }
            projection = mp
            val worker = HandlerThread("apex-screen").also { it.start() }
            thread = worker
            val handler = Handler(worker.looper)
            // Android 14+ requires a callback before the virtual display is created.
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { ScreenShare.stop(this@ScreenShareService); stopSelf() }
            }, handler)

            val metrics = resources.displayMetrics
            // Downscale: about 720 px wide is enough for the model and keeps uploads small.
            val scale = (720f / metrics.widthPixels).coerceAtMost(1f)
            val width = (metrics.widthPixels * scale).toInt().coerceAtLeast(1)
            val height = (metrics.heightPixels * scale).toInt().coerceAtLeast(1)
            val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            synchronized(frameLock) { reader = r }
            // Do not retain a rolling screen buffer. Close every frame unless an explicit capture is waiting.
            r.setOnImageAvailableListener({ source ->
                synchronized(frameLock) {
                    val image = runCatching { source.acquireLatestImage() }.getOrNull()
                    if (image != null) image.use { frame ->
                        val pending = requested
                        if (reader === source && pending != null && pending.latch.count > 0L) {
                            runCatching { display?.setSurface(null) }
                            pending.image = encodeFrame(frame)
                            pending.latch.countDown()
                        }
                    }
                }
            }, handler)
            display = mp.createVirtualDisplay("apex-screen", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, handler)
            if (display == null) { stopSelf(); return START_NOT_STICKY }
            ScreenShare.service = this
            ScreenShare.active.value = true
        } catch (e: Exception) {
            ScreenShare.lastError = e.message ?: e.javaClass.simpleName
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Returns a fresh post-request frame once, never a previous/cached frame. A static screen may time out. */
    fun captureJpegBase64(freshOnly: Boolean = true): String? {
        if (!freshOnly || ScreenShare.service !== this) return null
        val pending = FrameRequest()
        synchronized(frameLock) {
            val r = reader ?: return null
            if (requested != null || ScreenShare.service !== this) return null
            val currentDisplay = display ?: return null
            runCatching { r.acquireLatestImage()?.close() }
            requested = pending
            // Android permits attaching a surface to the one consented display; detached between requests.
            // Attaching only on “çek” yields a fresh frame even when the visible app is static.
            if (runCatching { currentDisplay.setSurface(r.surface) }.isFailure) { requested = null; return null }
        }
        return try {
            if (!pending.latch.await(5, TimeUnit.SECONDS) || ScreenShare.service !== this) null else pending.image
        } catch (_: InterruptedException) { Thread.currentThread().interrupt(); null }
        finally { synchronized(frameLock) {
            if (requested === pending) { requested = null; runCatching { display?.setSurface(null) } }
            pending.image = null
        } }
    }

    private fun encodeFrame(image: Image): String? {
        return try {
            val plane = image.planes[0]
            val rowPadding = plane.rowStride - plane.pixelStride * image.width
            val padded = Bitmap.createBitmap(image.width + rowPadding / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888)
            try {
                plane.buffer.rewind()
                padded.copyPixelsFromBuffer(plane.buffer)
                val bitmap = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
                try {
                    // Never attempt to reveal content obscured by Android's secure-window protection.
                    if ((0 until 8).all { row -> (0 until 8).all { col ->
                        bitmap.getPixel((bitmap.width - 1) * col / 7, (bitmap.height - 1) * row / 7) and 0x00ffffff == 0
                    } }) return null
                    val out = ByteArrayOutputStream()
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 70, out) || out.size() > 640_000) return null
                    Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                } finally { if (bitmap !== padded) bitmap.recycle() }
            } finally { padded.recycle() }
        } catch (_: Exception) { null }
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Ekran paylaşımı", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("APEX ekran paylaşımı açık")
            .setContentText("Yalnız çek ve Gönder onayıyla resim gönderilir. Durdurabilirsin.")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Durdur", stop).build())
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        reviewProjectionToken?.let { ReviewVoiceScope.stopProjection(it) }
        ScreenSendConsent.cancelAll()
        if (ScreenShare.service === this) ScreenShare.service = null
        ScreenShare.active.value = false
        try { display?.release() } catch (_: Exception) {}
        synchronized(frameLock) {
            requested?.let { it.image = null; it.latch.countDown() }
            requested = null
            runCatching { reader?.close() }
            reader = null
        }
        try { projection?.stop() } catch (_: Exception) {}
        thread?.quitSafely()
        display = null; projection = null; thread = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "com.apex.app.STOP_SCREEN_SHARE"
        private const val CHANNEL = "apex_screen_share"
        private const val NOTIFICATION_ID = 4107
    }
}

/** Shared state between the service and the Compose UI. */
object ScreenShare {
    val active = androidx.compose.runtime.mutableStateOf(false)
    @Volatile var service: ScreenShareService? = null
    @Volatile var lastError: String? = null

    fun start(context: Context, resultCode: Int, data: Intent) {
        val i = Intent(context, ScreenShareService::class.java).putExtra(ScreenShareService.EXTRA_CODE, resultCode).putExtra(ScreenShareService.EXTRA_DATA, data)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
    }

    fun stop(context: Context) {
        service = null
        ScreenSendConsent.cancelAll()
        active.value = false
        try { context.stopService(Intent(context, ScreenShareService::class.java)) } catch (_: Exception) {}
    }
}
