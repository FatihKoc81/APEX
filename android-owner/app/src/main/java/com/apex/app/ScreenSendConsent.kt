package com.apex.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.UUID

/** One local-only preview request. No disk writes or payload in notifications/intents; a new frame requires new approval. */
internal object ScreenSendConsent {
    private const val CHANNEL = "apex_screen_consent"
    private const val NOTE = 4108
    internal const val EXTRA_REQUEST = "screen_consent_request"
    internal const val TIMEOUT_MS = 60_000L
    internal class Pending(val id: String, val image: String, val question: String, val recipient: String,
        val deadline: Long, val stillAllowed: () -> Boolean) {
        val decision = OneFrameConsent()
        fun valid() = SystemClock.elapsedRealtime() < deadline && runCatching { stillAllowed() }.getOrDefault(false)
    }
    @Volatile private var pending: Pending? = null
    @Synchronized fun visible(id: String): Pending? = pending?.takeIf { it.id == id && it.decision.pending() && it.valid() }
    @Synchronized fun decide(id: String, approve: Boolean) {
        val p = pending?.takeIf { it.id == id && it.decision.pending() } ?: return
        p.decision.decide(approve && p.valid())
    }
    @Synchronized fun cancelAll() { pending?.let { decide(it.id, false) } }

    /** Called only from the voice worker; waits for the actual preview's dedicated Send button. */
    fun awaitReview(context: Context, image: String, question: String, recipient: String, stillAllowed: () -> Boolean): Boolean {
        if (image.length !in 200..900_000 || question.isBlank() || !stillAllowed()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        val p = Pending(UUID.randomUUID().toString(), image, question, recipient,
            SystemClock.elapsedRealtime() + TIMEOUT_MS, stillAllowed)
        synchronized(this) { if (pending != null) return false; pending = p }
        try {
            if (manager.getNotificationChannel(CHANNEL) == null) manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Ekran resmi gönderme onayı", NotificationManager.IMPORTANCE_HIGH))
            val intent = Intent(context, ScreenSendConsentActivity::class.java)
                .putExtra(EXTRA_REQUEST, p.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val open = PendingIntent.getActivity(context, 4108, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.notify(NOTE, Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("Ekran resmini kontrol et")
                .setContentText("Resmi ve hangi yapay zekâya göndereceğini görmek için dokun. Onaysız gönderilmez.")
                .setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build())
            while (p.valid() && p.decision.pending()) p.decision.awaitTick()
            return p.decision.consume(p.valid())
        } catch (_: InterruptedException) { Thread.currentThread().interrupt(); return false }
        catch (_: Exception) { return false }
        finally {
            synchronized(this) { if (pending === p) pending = null }
            manager.cancel(NOTE)
        }
    }
}

/** Non-exported, one-time dialog. FLAG_SECURE prevents recording its own screenshot preview. */
class ScreenSendConsentActivity : Activity() {
    private var id = ""
    private var image: Bitmap? = null
    private var settled = false
    private val handler = Handler(Looper.getMainLooper())
    private val check = object : Runnable {
        override fun run() {
            if (ScreenSendConsent.visible(id) == null) { finish(); return }
            handler.postDelayed(this, 200)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        id = intent.getStringExtra(ScreenSendConsent.EXTRA_REQUEST).orEmpty()
        val p = ScreenSendConsent.visible(id) ?: run { finish(); return }
        val raw = runCatching { Base64.decode(p.image, Base64.DEFAULT) }.getOrNull() ?: run { finish(); return }
        image = try { BitmapFactory.decodeByteArray(raw, 0, raw.size) } finally { raw.fill(0) }
        if (image == null) { finish(); return }
        fun text(value: String, size: Float = 16f) = TextView(this).apply { text = value; textSize = size; setPadding(0, 12, 0, 12) }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 32, 24, 24) }
        layout.addView(text("Bu ekran resmi gönderilsin mi?", 22f))
        layout.addView(text("Alıcı: ${p.recipient}. Yalnız bu resim ve soru gönderilir. Şifre, banka, kimlik, doğrulama kodu ya da başkasının özel bilgisi varsa İptal'e dokun."))
        if (p.recipient.contains("Gemini")) layout.addView(text("Ücretsiz Gemini’ye kişisel, gizli veya hassas bilgi gönderilmemelidir. Gönderilen resim, soru ve cevaplar insan incelemesine konu olabilir ve hizmet/model geliştirmede kullanılabilir."))
        layout.addView(text("Soru: ${p.question}"))
        layout.addView(ImageView(this).apply { setImageBitmap(image); adjustViewBounds = true; contentDescription = "Göndermeden önce kontrol edilecek ekran resmi" },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val noSensitiveContent = CheckBox(this).apply {
            text = "Resimde ve soruda bana ya da başkasına ait kişisel, gizli veya hassas bilgi olmadığını kontrol ettim."
            isChecked = false
        }
        val send = Button(this).apply {
            text = "Yalnız bu resmi ve soruyu gönder"
            isEnabled = false
            setOnClickListener { if (noSensitiveContent.isChecked) settle(true) }
        }
        noSensitiveContent.setOnCheckedChangeListener { _, checked -> send.isEnabled = checked }
        layout.addView(noSensitiveContent)
        layout.addView(send)
        layout.addView(Button(this).apply { text = "İptal — sesli sohbet açık kalsın"; setOnClickListener { settle(false) } })
        setContentView(ScrollView(this).apply { addView(layout) })
        handler.post(check)
    }
    private fun settle(approve: Boolean) {
        if (settled) return
        settled = true
        ScreenSendConsent.decide(id, approve)
        finish()
    }
    override fun onStop() { if (!settled) { ScreenSendConsent.decide(id, false); finish() }; super.onStop() }
    override fun onDestroy() {
        handler.removeCallbacks(check)
        if (!settled) ScreenSendConsent.decide(id, false)
        image?.recycle(); image = null
        super.onDestroy()
    }
}
