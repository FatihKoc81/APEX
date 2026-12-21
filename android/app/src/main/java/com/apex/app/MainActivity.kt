package com.apex.app

import android.Manifest
import androidx.compose.ui.text.withStyle
import android.os.Build
import android.util.Base64
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Share
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.TimeUnit

private fun checkApkUpdate(activity: ComponentActivity, prefix: String, appTitle: String) {
    Thread {
        try {
            val request = Request.Builder()
                .url("https://api.github.com/repos/FatihKoc81/APEX/releases?per_page=30")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "APEX-Android-Updater")
                .get().build()
            val releases = http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IllegalStateException("Güncelleme sunucusu: HTTP ${response.code}")
                JSONArray(response.body?.string() ?: "[]")
            }
            var downloadUrl: String? = null
            var releaseName = ""
            for (i in 0 until releases.length()) {
                val release = releases.getJSONObject(i)
                if (!release.optString("tag_name").startsWith(prefix)) continue
                val assets = release.optJSONArray("assets") ?: JSONArray()
                for (j in 0 until assets.length()) {
                    val asset = assets.getJSONObject(j)
                    if (asset.optString("name").endsWith(".apk", true)) {
                        downloadUrl = asset.optString("browser_download_url")
                        releaseName = release.optString("name", release.optString("tag_name"))
                        break
                    }
                }
                if (downloadUrl != null) break
            }
            val apkUrl = downloadUrl
            activity.runOnUiThread {
                if (apkUrl.isNullOrBlank()) {
                    android.widget.Toast.makeText(activity, "Henüz yayınlanmış güncelleme bulunamadı.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    showUpdateCard(activity, "$appTitle güncellemesi", "${if (releaseName.startsWith(appTitle, true)) releaseName else "$appTitle $releaseName"} sürümü indirilsin ve kurulsun mu?", apkUrl, "$prefix-update.apk")
                }
            }
        } catch (e: Exception) {
            activity.runOnUiThread {
                android.widget.Toast.makeText(activity, e.message ?: "Güncelleme kontrol edilemedi", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }.start()
}

/**
 * Update card exactly like ARENA's (owner 2026-11-27, ARENA `guncelleme.js`): navy #0B1528 card, 2 dp #2F7BE5 outline,
 * 24 dp corners; "İNDİR VE KUR" downloads inside the card (button "İNDİRİLİYOR %N" + progress bar), then opens the
 * installer and the button becomes "KUR". If APK installs are not allowed, it opens that setting and continues by itself
 * when the owner comes back. "ŞİMDİ DEĞİL" (or a tap outside) closes it.
 */
private fun showUpdateCard(activity: ComponentActivity, title: String, message: String, url: String, fileName: String) {
    val density = activity.resources.displayMetrics.density
    fun px(dp: Int) = (dp * density).toInt()
    fun outline(radiusDp: Int, fill: Int, stroke: Int) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = px(radiusDp).toFloat(); setColor(fill); if (stroke != 0) setStroke(px(2), stroke)
    }
    val main = android.os.Handler(android.os.Looper.getMainLooper())
    val dialog = android.app.Dialog(activity)
    val card = android.widget.LinearLayout(activity).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(px(22), px(26), px(22), px(22))
        background = outline(24, 0xFF0B1528.toInt(), 0xFF2F7BE5.toInt())
    }
    card.addView(android.widget.TextView(activity).apply {
        text = title.uppercase(Locale("tr", "TR"))
        setTextColor(android.graphics.Color.WHITE)
        textSize = 21f
        letterSpacing = 0.02f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    })
    val body = android.widget.TextView(activity).apply {
        text = message
        setTextColor(0xFFC9D3E6.toInt())
        textSize = 16f
        setLineSpacing(0f, 1.2f)
        setPadding(0, px(12), 0, 0)
    }
    card.addView(body)
    // Progress bar (hidden until the download starts), like ARENA's .ar-gunc-cubuk.
    val track = android.widget.FrameLayout(activity).apply { background = outline(99, 0xFF1B2A47.toInt(), 0); visibility = android.view.View.GONE }
    val fill = android.view.View(activity).apply {
        background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xFF2F7BE5.toInt(), 0xFF4EA0FF.toInt())).apply { cornerRadius = px(99).toFloat() }
    }
    track.addView(fill, android.widget.FrameLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
    card.addView(track, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, px(8)).apply { topMargin = px(14) })
    fun progress(pct: Int?) {
        if (pct == null) { track.visibility = android.view.View.GONE; return }
        track.visibility = android.view.View.VISIBLE
        track.post { fill.layoutParams = fill.layoutParams.apply { width = track.width * pct.coerceIn(0, 100) / 100 }; fill.requestLayout() }
    }
    fun button(label: String, stroke: Int, textColor: Int, topDp: Int) = android.widget.TextView(activity).apply {
        text = label
        gravity = android.view.Gravity.CENTER
        setTextColor(textColor)
        textSize = 16f
        letterSpacing = 0.03f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        background = outline(18, android.graphics.Color.TRANSPARENT, stroke)
        isClickable = true
        card.addView(this, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, px(54)).apply { topMargin = px(topDp) })
    }
    val install = button("İNDİR VE KUR", 0xFF2F7BE5.toInt(), 0xFF4EA0FF.toInt(), 22)
    val later = button("ŞİMDİ DEĞİL", 0xFF4D5A70.toInt(), 0xFFC9D3E6.toInt(), 12)
    val manager = activity.getSystemService(android.content.Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
    var downloadId = -1L
    var downloaded: android.net.Uri? = null
    var open = true
    fun canInstall() = android.os.Build.VERSION.SDK_INT < 26 || activity.packageManager.canRequestPackageInstalls()
    fun launchInstaller() {
        val apk = downloaded ?: return
        if (!canInstall()) {
            body.text = "İndirme tamam (%100). Açılan ekranda “Bu kaynaktan izin ver”i aç ve geri dön; kurulum kendiliğinden başlar."
            activity.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + activity.packageName)))
            fun waitForPermission() { main.postDelayed({ if (!open) return@postDelayed; if (canInstall()) launchInstaller() else waitForPermission() }, 1000) }
            waitForPermission()
            return
        }
        body.text = "İndirme tamam (%100). Kurulum ekranında “Güncelle”ye dokun."
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apk, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (e: Exception) { body.text = "Kurulum başlatılamadı: ${e.message ?: e}" }
    }
    fun failed(reason: String) {
        install.isEnabled = true; install.text = "İNDİR VE KUR"; progress(null)
        body.text = "Güncelleme başlatılamadı: $reason"
    }
    fun poll() {
        main.postDelayed({
            if (!open || downloadId < 0) return@postDelayed
            try {
                manager.query(android.app.DownloadManager.Query().setFilterById(downloadId)).use { c ->
                    if (!c.moveToFirst()) { failed("indirme kayboldu"); return@postDelayed }
                    val status = c.getInt(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS))
                    val done = c.getLong(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val total = c.getLong(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    when (status) {
                        android.app.DownloadManager.STATUS_SUCCESSFUL -> {
                            progress(100); install.isEnabled = true; install.text = "KUR"
                            downloaded = manager.getUriForDownloadedFile(downloadId)
                            if (downloaded == null) failed("indirilen APK bulunamadı") else launchInstaller()
                        }
                        android.app.DownloadManager.STATUS_FAILED -> failed("indirme başarısız oldu")
                        else -> {
                            if (total > 0) { val pct = (done * 100 / total).toInt(); install.text = "İNDİRİLİYOR %$pct"; progress(pct) }
                            else install.text = "İNDİRİLİYOR… ${done / 1_048_576} MB"
                            poll()
                        }
                    }
                }
            } catch (e: Exception) { failed(e.message ?: "bilinmeyen hata") }
        }, 400)
    }
    install.setOnClickListener {
        if (downloaded != null) { launchInstaller(); return@setOnClickListener }
        if (downloadId >= 0) return@setOnClickListener
        try {
            java.io.File(activity.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), fileName).delete()
            val req = android.app.DownloadManager.Request(android.net.Uri.parse(url))
                .setTitle(title)
                .setDescription("APK indiriliyor")
                .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(activity, android.os.Environment.DIRECTORY_DOWNLOADS, fileName)
            downloadId = manager.enqueue(req)
            install.isEnabled = false; install.text = "İNDİRİLİYOR %0"; progress(0)
            body.text = "${title.substringBefore(" ")} indiriliyor, uygulamadan çıkma."
            poll()
        } catch (e: Exception) { downloadId = -1L; failed(e.message ?: "bilinmeyen hata") }
    }
    later.setOnClickListener { dialog.dismiss() }
    dialog.setOnDismissListener { open = false }
    dialog.setContentView(card)
    dialog.window?.apply {
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        setLayout(activity.resources.displayMetrics.widthPixels - px(40), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    dialog.setCanceledOnTouchOutside(true)
    dialog.show()
}

private val Cyan = Color(0xFF65E5FF)
private val Violet = Color(0xFF9A7BFF)
private val Night = Color(0xFF080B14)
private val Panel = Color(0xFF141A29)
internal val ErrorRed = Color(0xFFFF8A80)

// Render's free tier can take ~50 s to wake up, and a fallback chain can take
// longer than one provider, so the read timeout is generous.
internal val http = OkHttpClient.Builder()
    .connectTimeout(60, TimeUnit.SECONDS)
    .readTimeout(150, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .callTimeout(180, TimeUnit.SECONDS)
    .addInterceptor(ServerFallback.interceptor)
    .addInterceptor(GithubLink.interceptor)
    .addInterceptor(Links.interceptor)
    .build()

internal val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
internal fun apiUrl(path: String) = BuildConfig.API_BASE_URL.trimEnd('/') + path

data class ChatMsg(
    val role: String,                // "user" | "assistant"
    val text: String,
    val provider: String = "",
    val attachment: String = "",
    val error: Boolean = false,
    val files: List<OutFile> = emptyList(),
)

data class ProviderInfo(val id: String, val label: String, val configured: Boolean, val model: String, val healthy: Boolean, val lastError: String, val effort: String = "")

/** HTTP error carrying the server's JSON `code`, so the UI can react (e.g. re-enroll on 401). */
class ApiException(val status: Int, val code: String, message: String) : Exception(message)

private fun loadHistory(prefs: android.content.SharedPreferences): List<ChatMsg> = try {
    val arr = JSONArray(prefs.getString("chat_history", "[]") ?: "[]")
    (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        ChatMsg(o.optString("role"), o.optString("text"), o.optString("provider"), o.optString("attachment"), o.optBoolean("error"), jsonToOutFiles(o.optJSONArray("files")))
    }.filter { it.role == "user" || it.role == "assistant" }
} catch (_: Exception) { emptyList() }

private fun saveHistory(prefs: android.content.SharedPreferences, messages: List<ChatMsg>) {
    val arr = JSONArray()
    messages.takeLast(200).forEach { m ->
        arr.put(JSONObject().put("role", m.role).put("text", m.text).put("provider", m.provider).put("attachment", m.attachment).put("error", m.error).put("files", outFilesToJson(m.files)))
    }
    prefs.edit().putString("chat_history", arr.toString()).apply()
}

/** A finished conversation kept in "Sohbet geçmişi". */
data class SavedChat(val id: String, val title: String, val updatedAt: Long, val messages: List<ChatMsg>)

private fun msgsToJson(messages: List<ChatMsg>): JSONArray = JSONArray().also { arr ->
    messages.takeLast(200).forEach { m ->
        arr.put(JSONObject().put("role", m.role).put("text", m.text).put("provider", m.provider).put("attachment", m.attachment).put("error", m.error))
    }
}
private fun jsonToMsgs(arr: JSONArray): List<ChatMsg> = (0 until arr.length()).map { i ->
    val o = arr.getJSONObject(i)
    ChatMsg(o.optString("role"), o.optString("text"), o.optString("provider"), o.optString("attachment"), o.optBoolean("error"))
}.filter { it.role == "user" || it.role == "assistant" }

private fun loadArchive(prefs: android.content.SharedPreferences): List<SavedChat> = try {
    val arr = JSONArray(prefs.getString("chat_archive", "[]") ?: "[]")
    (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        SavedChat(o.optString("id"), o.optString("title"), o.optLong("updatedAt"), jsonToMsgs(o.optJSONArray("messages") ?: JSONArray()))
    }.filter { it.messages.isNotEmpty() }
} catch (_: Exception) { emptyList() }

private fun saveArchive(prefs: android.content.SharedPreferences, chats: List<SavedChat>) {
    val arr = JSONArray()
    chats.take(50).forEach { c ->
        arr.put(JSONObject().put("id", c.id).put("title", c.title).put("updatedAt", c.updatedAt).put("messages", msgsToJson(c.messages)))
    }
    prefs.edit().putString("chat_archive", arr.toString()).apply()
}

internal fun readError(code: Int, raw: String): ApiException {
    val json = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
    val message = json.optString("error").ifBlank {
        when (code) {
            401 -> "Cihaz yetkisi geçersiz. Cihazı yeniden yetkilendirin."
            404 -> "Sunucu bu özelliği tanımıyor (HTTP 404). Sunucu güncel olmayabilir."
            429 -> "Çok fazla istek. Biraz bekleyip tekrar deneyin."
            in 500..599 -> "Sunucu hatası (HTTP $code)."
            else -> "HTTP $code"
        }
    }
    return ApiException(code, json.optString("code"), message)
}

/** Remove markdown and symbols that text-to-speech would read aloud. */
fun speakableText(raw: String): String = raw
    .replace(Regex("```[\\s\\S]*?```"), " ")
    .replace(Regex("`([^`]*)`"), "$1")
    .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
    .replace(Regex("(?m)^\\s{0,3}(#{1,6}|>|[-*+•]|\\d+[.)])\\s+"), "")
    .replace(Regex("[*_~#|]+"), "")
    .replace(Regex("https?://\\S+"), "bağlantı")
    .replace(Regex("[\\p{So}\\p{Cn}]"), "")
    .replace(Regex("\\s+"), " ")
    .trim()

/** Speak a reply sentence by sentence so speech starts sooner and pauses sound natural. */
fun speakLive(tts: TextToSpeech, answer: String) {
    val sentences = Regex("(?<=[.!?…])\\s+").split(speakableText(answer).take(3900)).map { it.trim() }.filter { it.isNotEmpty() }
    if (sentences.isEmpty()) { tts.speak(" ", TextToSpeech.QUEUE_FLUSH, null, "apex-live-reply"); return }
    sentences.forEachIndexed { i, sentence ->
        val id = if (i == sentences.lastIndex) "apex-live-reply" else "apex-live-$i"
        tts.speak(sentence, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        VoiceStylePref.load(this)
        // Draw behind the status and navigation bars (ChatGPT-style full-screen canvas);
        // dark style keeps the system bar icons light on the dark background.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        GithubLink.load(this)
        Links.load(this)
        GithubLink.handleIntent(this, intent)
        Links.handleIntent(this, intent)
        handleWake(intent)
        setContent { ApexHome() }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); if (!GithubLink.handleIntent(this, intent) && !Links.handleIntent(this, intent)) handleWake(intent) }

    /** "Hey APEX" from [WakeService]: show over the lock screen, turn the screen on, start voice mode. */
    private fun handleWake(i: Intent?) {
        if (i?.action != WakeService.ACTION_WAKE) return
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        getSystemService(android.app.NotificationManager::class.java).cancel(4712)
        WakeService.pendingWake = true
        WakeService.wakes.value = WakeService.wakes.value + 1
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApexHome() {
    val activity = androidx.compose.ui.platform.LocalContext.current as ComponentActivity
    val prefs = remember { activity.getSharedPreferences("apex_device_auth", android.content.Context.MODE_PRIVATE) }
    var command by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("SUNUCU BAĞLANTISI DENETLENİYOR") }
    var menuExpanded by remember { mutableStateOf(false) }
    var addExpanded by remember { mutableStateOf(false) }
    var attachmentLabel by remember { mutableStateOf("") }
    var attachmentUri by remember { mutableStateOf<Uri?>(null) }
    // Remaining media or documents sent with the same message.
    var extraUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    // Owner 2026-12-15: a photo sent first, then "Apex'i bu şekilde güncelle" → the task got no picture.
    // The last attachment (≤ 30 min) goes again with a message that points back at it.
    val lastAttach = remember { arrayOfNulls<Pair<Uri, List<Uri>>>(1) }
    val lastAttachAt = remember { longArrayOf(0L) }
    // Task whose PRs wait for the owner's "birleştir" (APEX never merges on its own).
    var pendingMergeTask by remember { mutableStateOf(prefs.getString("pending_merge_task", null)) }
    var webSearchEnabled by remember { mutableStateOf(false) }
    var connectorsOpen by remember { mutableStateOf(false) }
    var extensionsOpen by remember { mutableStateOf(false) }
    var skillsOpen by remember { mutableStateOf(false) }
    var projectInfoOpen by remember { mutableStateOf(false) }
    var liveVoice by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var speechPreview by remember { mutableStateOf("") }
    // Voice mode: "idle" | "listening" | "thinking" | "speaking" | "error"
    var voiceState by remember { mutableStateOf("idle") }
    var voiceRms by remember { mutableFloatStateOf(0f) }
    var voiceCaption by remember { mutableStateOf("") }
    // Barge-in: while APEX speaks the microphone stays open; real user speech stops the voice.
    var bargeIn by remember { mutableStateOf(false) }
    var speakingText by remember { mutableStateOf("") }
    // Barge-in sessions restarted during the current reply (each restart can beep; capped).
    var bargeRestarts by remember { mutableIntStateOf(0) }
    // The recognizer beeps on every start/stop. While APEX only listens, those streams are muted.
    val beepsMuted = remember { booleanArrayOf(false) }
    val audioManager = remember { activity.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager }
    fun muteBeeps(mute: Boolean) {
        if (beepsMuted[0] == mute) return
        for (stream in intArrayOf(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.STREAM_NOTIFICATION, android.media.AudioManager.STREAM_SYSTEM)) {
            try { audioManager.adjustStreamVolume(stream, if (mute) android.media.AudioManager.ADJUST_MUTE else android.media.AudioManager.ADJUST_UNMUTE, 0) } catch (_: Exception) {}
        }
        beepsMuted[0] = mute
        // Remembered so a crash or kill while muted is undone on the next start.
        prefs.edit().putBoolean("beeps_muted", mute).apply()
    }
    LaunchedEffect(Unit) {
        if (prefs.getBoolean("beeps_muted", false)) { beepsMuted[0] = true; muteBeeps(false) }
    }
    // Recent microphone levels for the dictation waveform inside the composer.
    val dictationLevels = remember { mutableStateListOf<Float>() }
    // Set when the user taps ✓ during dictation: the recognised text is sent right away.
    var sendAfterDictation by remember { mutableStateOf(false) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var speechRecognizer: SpeechRecognizer? by remember { mutableStateOf(null) }
    val chatMessages = remember { mutableStateListOf<ChatMsg>().apply { addAll(loadHistory(prefs)) } }
    var sending by remember { mutableStateOf(false) }
    var startVoiceCapture: (() -> Unit)? by remember { mutableStateOf<(() -> Unit)?>(null) }
    // Whisper dictation and the stop button (2026-11-26).
    var startWhisper: (() -> Unit)? by remember { mutableStateOf<(() -> Unit)?>(null) }
    val pendingWhisper = remember { booleanArrayOf(false) }
    var startLive: (() -> Unit)? by remember { mutableStateOf<(() -> Unit)?>(null) }
    val pendingLive = remember { booleanArrayOf(false) }
    var liveRecorder by remember { mutableStateOf<android.media.MediaRecorder?>(null) }
    var liveFile by remember { mutableStateOf<File?>(null) }
    var whisperRecorder by remember { mutableStateOf<android.media.MediaRecorder?>(null) }
    var whisperFile by remember { mutableStateOf<File?>(null) }
    var transcribing by remember { mutableStateOf(false) }
    val chatCall = remember { arrayOfNulls<okhttp3.Call>(1) }
    val stoppedByUser = remember { booleanArrayOf(false) }
    var toggleScreenShare: () -> Unit by remember { mutableStateOf({}) }
    val tts = remember { TextToSpeech(activity, null) }
    var providers by remember { mutableStateOf(listOf<ProviderInfo>()) }
    var selectedProvider by remember { mutableStateOf(prefs.getString("selected_provider", "auto") ?: "auto") }
    var providerTestResult by remember { mutableStateOf("") }
    var providerTestBusy by remember { mutableStateOf(false) }
    var taskEvents by remember { mutableStateOf(listOf<String>()) }
    var deviceToken by remember { mutableStateOf(prefs.getString("device_token", "") ?: "") }
    var inviteCode by remember { mutableStateOf("") }
    var enrollmentOpen by remember { mutableStateOf(false) }
    var enrollmentBusy by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun persist() = saveHistory(prefs, chatMessages.toList())
    /**
     * Chat generation (2026-11-28, owner: "yan menüdeki yeni sohbet hatası"): bumped when a new or saved chat is
     * opened while a reply/task is pending. Background callbacks of the old request run only through [ui] with
     * their own generation, so a late reply can never land in the new conversation.
     */
    val chatGen = remember { intArrayOf(0) }
    fun ui(gen: Int, block: () -> Unit) = activity.runOnUiThread { if (chatGen[0] == gen) block() }
    /** Leave a pending reply/task behind: cancel the chat call, ignore its callbacks, unlock the composer. */
    fun detachPending() {
        if (!sending) return
        chatGen[0]++
        chatCall[0]?.let { stoppedByUser[0] = true; it.cancel() }
        chatCall[0] = null
        sending = false; taskEvents = emptyList()
    }
    // Task the composer is waiting on (id; "" while POST /tasks has not answered yet).
    val activeTask = remember { arrayOfNulls<String>(1) }
    val cancelWhenStarted = remember { booleanArrayOf(false) }
    fun cancelTaskOnServer(id: String) {
        val token = deviceToken
        Thread { try { http.newCall(Request.Builder().url(apiUrl("/tasks/$id/cancel")).header("Authorization", "Bearer $token")
            .post("{}".toRequestBody(JSON_TYPE)).build()).execute().close() } catch (_: Exception) {} }.start()
    }
    /**
     * The ■ button (owner 2026-11-28: "durdurma çalışmıyor"). A chat reply is cancelled as before; an agent task
     * used to only show "Görev arka planda sürüyor". Now the task is cancelled on the server and the chat unlocks.
     */
    fun stopPending() {
        val call = chatCall[0]
        if (call != null) { stoppedByUser[0] = true; call.cancel(); return }
        val task = activeTask[0]
        if (task != null) { if (task.isEmpty()) cancelWhenStarted[0] = true else cancelTaskOnServer(task) }
        detachPending(); activeTask[0] = null
        chatMessages.add(ChatMsg("assistant", if (task != null) "Görev durduruldu." else "Durduruldu.", error = true)); status = "DURDURULDU"; persist()
    }

    var archive by remember { mutableStateOf(loadArchive(prefs)) }
    var historyOpen by remember { mutableStateOf(false) }
    var videoOpen by remember { mutableStateOf(false) }
    var poemOpen by remember { mutableStateOf(false) }
    var sesOpen by remember { mutableStateOf(false) }
    // A chat order handed to the V / D panel (owner 2026-12-03); consumed when the panel opens.
    var mediaOrder by remember { mutableStateOf<MediaOrder?>(null) }
    var mediaOrderUri by remember { mutableStateOf<Uri?>(null) }
    // A gallery order waiting for the media permission (asked once, then the order is sent again).
    val pendingGallery = remember { arrayOf<String?>(null) }
    var askGallery: (() -> Unit)? by remember { mutableStateOf<(() -> Unit)?>(null) }
    // A message order waiting for the contacts/SMS permission (owner 2026-12-04: "Aşkıma mesaj at").
    val pendingMessage = remember { arrayOf<String?>(null) }
    var askMessage: ((Boolean) -> Unit)? by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    // A WhatsApp order waiting for the owner to switch on the accessibility service; sent when APEX comes back.
    val pendingWa = remember { arrayOf<String?>(null) }
    // "Aşkıma mesaj at" without a text: the next sentence is the message (owner 2026-12-04, voice).
    val pendingMsgTo = remember { arrayOf<MessageOrder?>(null) }

    /** Move the current conversation into the history (if it has any messages). */
    fun archiveCurrent() {
        val msgs = chatMessages.toList()
        if (msgs.none { !it.error }) return
        val title = (msgs.firstOrNull { it.role == "user" }?.text ?: "Sohbet").replace("\n", " ").trim().take(60)
        archive = (listOf(SavedChat(java.util.UUID.randomUUID().toString(), title, System.currentTimeMillis(), msgs)) + archive).take(50)
        saveArchive(prefs, archive)
    }
    // Owner request (2026-11-27): reopening APEX starts a new chat; the last one stays in the drawer history.
    // rememberSaveable keeps the flag across rotation / process restore, so only a real launch resets the screen.
    var launchHandled by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (launchHandled) return@LaunchedEffect
        launchHandled = true
        if (chatMessages.isNotEmpty()) { archiveCurrent(); chatMessages.clear(); persist() }
    }
    fun openSavedChat(chat: SavedChat) {
        detachPending()
        archiveCurrent()
        archive = archive.filter { it.id != chat.id }
        saveArchive(prefs, archive)
        chatMessages.clear(); chatMessages.addAll(chat.messages); persist()
        taskEvents = emptyList(); status = "SOHBET AÇILDI"; historyOpen = false
    }
    fun deleteSavedChat(chat: SavedChat) {
        archive = archive.filter { it.id != chat.id }
        saveArchive(prefs, archive)
    }
    fun shareChat() {
        val transcript = chatMessages.filter { !it.error }.joinToString("\n\n") { m -> (if (m.role == "user") "Sen: " else "APEX: ") + m.text }
        if (transcript.isBlank()) { status = "PAYLAŞILACAK SOHBET YOK"; return }
        activity.startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "APEX sohbeti").putExtra(Intent.EXTRA_TEXT, transcript),
            "Sohbeti paylaş"))
    }

    fun handleAuthLoss() {
        prefs.edit().remove("device_token").apply()
        deviceToken = ""
        enrollmentOpen = true
        status = "CİHAZ YETKİSİ GEÇERSİZ • YENİDEN YETKİLENDİRİN"
    }

    fun enrollThisDevice() {
        if (inviteCode.isBlank()) { status = "DAVET KODU GEREKLİ"; return }
        enrollmentBusy = true
        Thread {
            try {
                val payload = JSONObject().put("inviteCode", inviteCode.trim()).put("deviceName", android.os.Build.MODEL ?: "Android cihaz").toString()
                val req = Request.Builder().url(apiUrl("/auth/enroll")).post(payload.toRequestBody(JSON_TYPE)).build()
                val result = http.newCall(req).execute().use { response ->
                    val raw = response.body?.string() ?: "{}"
                    if (!response.isSuccessful) throw readError(response.code, raw)
                    JSONObject(raw)
                }
                val token = result.getString("token")
                prefs.edit().putString("device_token", token).putString("device_id", result.optString("id")).apply()
                activity.runOnUiThread {
                    deviceToken = token; inviteCode = ""; enrollmentOpen = false; enrollmentBusy = false
                    status = "BU CİHAZ APEX'E YETKİLENDİRİLDİ"
                }
            } catch (e: Exception) {
                activity.runOnUiThread { enrollmentBusy = false; status = "YETKİLENDİRME BAŞARISIZ • ${e.message}" }
            }
        }.start()
    }

    fun refreshProviders() {
        val token = deviceToken
        Thread {
            try {
                val req = Request.Builder().url(apiUrl("/providers")).header("Authorization", "Bearer $token").get().build()
                val result = http.newCall(req).execute().use { response ->
                    val raw = response.body?.string() ?: "[]"
                    if (!response.isSuccessful) throw readError(response.code, raw)
                    JSONArray(raw)
                }
                val list = (0 until result.length()).map { i ->
                    val o = result.getJSONObject(i)
                    ProviderInfo(
                        id = o.optString("provider"),
                        label = o.optString("label").ifBlank { o.optString("provider") },
                        configured = o.optBoolean("configured"),
                        model = o.optString("model"),
                        healthy = o.optBoolean("healthy", true),
                        lastError = if (o.isNull("lastError")) "" else o.optString("lastError"),
                        // Owner 2026-12-21: "Deepseek Low, Muse Max modda çalışacak. Sabit." — shown, not changeable.
                        effort = if (o.isNull("effort")) "" else o.optString("effort"),
                    )
                }
                activity.runOnUiThread {
                    providers = list
                    val ready = list.count { it.configured }
                    if (selectedProvider != "auto" && list.none { it.id == selectedProvider && it.configured }) {
                        selectedProvider = "auto"; prefs.edit().putString("selected_provider", "auto").apply()
                    }
                    status = if (ready > 0) "SUNUCU BAĞLI • $ready AI SAĞLAYICISI HAZIR" else "SUNUCU BAĞLI • SUNUCUDA AI API ANAHTARI YOK"
                }
            } catch (e: ApiException) {
                activity.runOnUiThread { if (e.status == 401) handleAuthLoss() else status = "SUNUCU HATASI • ${e.message}" }
            } catch (e: Exception) {
                activity.runOnUiThread { status = "SUNUCUYA ULAŞILAMIYOR • ${e.message ?: "Bağlantıyı kontrol edin"}" }
            }
        }.start()
    }

    fun testProviders() {
        providerTestBusy = true; providerTestResult = "Her sağlayıcıya kısa bir test mesajı gönderiliyor…"
        val token = deviceToken
        Thread {
            val text = try {
                val req = Request.Builder().url(apiUrl("/providers/test")).header("Authorization", "Bearer $token")
                    .post("{}".toRequestBody(JSON_TYPE)).build()
                val body = http.newCall(req).execute().use { r ->
                    val raw = r.body?.string() ?: "{}"
                    if (!r.isSuccessful) throw readError(r.code, raw)
                    JSONObject(raw)
                }
                val results = body.optJSONArray("results") ?: JSONArray()
                (0 until results.length()).joinToString("\n") { i ->
                    val o = results.getJSONObject(i)
                    val label = o.optString("label")
                    when {
                        !o.optBoolean("configured") -> "○ $label: anahtar yok"
                        o.optBoolean("ok") -> "✓ $label: ${o.optLong("latencyMs")} ms (${o.optString("model")})"
                        else -> "✗ $label: ${o.optString("error")}"
                    }
                }
            } catch (e: Exception) { "Test başarısız: ${e.message}" }
            activity.runOnUiThread { providerTestResult = text; providerTestBusy = false; refreshProviders() }
        }.start()
    }

    /** Evenly spaced frames (≤ 1024 px JPEG), with their time in the attachment name. */
    fun videoFrames(uri: Uri, fileName: String, frameLimit: Int): JSONArray {
        val out = JSONArray()
        val mmr = android.media.MediaMetadataRetriever()
        try {
            mmr.setDataSource(activity, uri)
            val durUs = (mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000
            val n = if (durUs <= 0) 1 else frameLimit
            for (i in 0 until n) {
                val t = if (n == 1) 0L else durUs * (2 * i + 1) / (2 * n)
                var bmp = mmr.getFrameAtTime(t, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                val scale = 1024f / maxOf(bmp.width, bmp.height)
                if (scale < 1f) bmp = android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
                val buf = java.io.ByteArrayOutputStream()
                bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, buf)
                val sec = t / 1_000_000
                out.put(JSONObject().put("name", "${fileName.substringBeforeLast('.')}_kare${i + 1}_${sec / 60}m${sec % 60}s.jpg")
                    .put("mimeType", "image/jpeg").put("data", android.util.Base64.encodeToString(buf.toByteArray(), android.util.Base64.NO_WRAP)))
            }
        } catch (_: Exception) { } finally { try { mmr.release() } catch (_: Exception) { } }
        if (out.length() == 0) throw Exception("$fileName videosundan kare alınamadı.")
        return out
    }
    fun attachmentInfo(uri: Uri): Pair<String, String> {
        val resolver = activity.contentResolver
        // Real file name (content:// Uris have ids like "msf:123" as their last segment).
        val displayName = try {
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (_: Exception) { null }
        val fileName = (displayName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "ek-dosya").take(120)
        val mimeType = resolver.getType(uri)?.takeIf { it != "application/octet-stream" }
            ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(fileName.substringAfterLast('.', "").lowercase())
            ?: if (uri.path?.endsWith(".jpg") == true) "image/jpeg" else "application/octet-stream"
        return fileName to mimeType
    }
    fun encodeOne(uri: Uri, fileName: String, mimeType: String, frameLimit: Int): JSONArray {
        if (mimeType.startsWith("video/")) return videoFrames(uri, fileName, frameLimit)
        val attachments = JSONArray()
        val resolver = activity.contentResolver
        // Keep the existing 50 MB upload limit.
        val limit = 50L * 1024 * 1024
        val size = try { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L } catch (_: Exception) { -1L }
        if (size > limit) throw Exception("$fileName 50 MB sınırını aşıyor.")
        // Before this, non-image files were sent with empty data, so ZIPs never reached the server.
        // Read at most limit + 1 bytes, so an unknown size (-1) can never load a huge file into memory.
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024); var total = 0L
            while (true) { val n = input.read(buf); if (n < 0) break; total += n; if (total > limit) break; out.write(buf, 0, n) }
            if (total > limit) ByteArray((limit + 1).toInt()) else out.toByteArray()
        } ?: throw Exception("Eklenen dosya okunamadı")
        if (bytes.size > limit) throw Exception("$fileName 50 MB sınırını aşıyor.")
        attachments.put(JSONObject().put("name", fileName).put("mimeType", mimeType).put("data", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)))
        return attachments
    }
    fun encodeAttachment(uri: Uri?, extras: List<Uri> = emptyList()): JSONArray {
        val all = JSONArray()
        var b64 = 0L
        val uris = listOfNotNull(uri) + extras
        val info = uris.map(::attachmentInfo)
        val budgets = attachmentPartBudgets(info.map { (_, type) -> type.startsWith("video/") })
        for ((index, u) in uris.withIndex()) {
            val (name, type) = info[index]
            val one = encodeOne(u, name, type, budgets[index])
            for (i in 0 until one.length()) { all.put(one.get(i)); b64 += one.getJSONObject(i).optString("data").length }
            if (b64 / 4 * 3 > 50L * 1024 * 1024) throw Exception("Ekler toplam 50 MB sınırını aşıyor.")
        }
        return all
    }

    // Set after startTask is defined below (local functions cannot be referenced before their declaration).
    var restartTask: (String) -> Unit = {}
    /**
     * Follow an agent task until it ends; progress shows in the typing indicator.
     * Render's free disk is wiped on every deploy/restart, so a running task can vanish (404
     * task_not_found). Then the order is started again once, from the beginning.
     */
    fun pollTask(id: String, instruction: String? = null, restarted: Boolean = false) {
        val gen = chatGen[0]
        val token = deviceToken
        sending = true
        activeTask[0] = id
        taskEvents = listOf("Görev başladı")
        Thread {
            try {
                while (true) {
                    Thread.sleep(2500)
                    if (chatGen[0] != gen) break // a new chat was opened; stop following it here
                    val poll = Request.Builder().url(apiUrl("/tasks/$id")).header("Authorization", "Bearer $token").get().build()
                    val task = http.newCall(poll).execute().use { r ->
                        val raw = r.body?.string() ?: "{}"
                        if (!r.isSuccessful) throw readError(r.code, raw)
                        JSONObject(raw)
                    }
                    val taskStatus = task.optString("status", "running")
                    val eventsJson = task.optJSONArray("events") ?: JSONArray()
                    val visible = (0 until eventsJson.length()).mapNotNull { idx ->
                        val ev = eventsJson.optJSONObject(idx) ?: return@mapNotNull null
                        listOf(ev.optString("stage").uppercase(), if (ev.isNull("provider")) "" else ev.optString("provider"), ev.optString("detail"))
                            .filter { it.isNotBlank() }.joinToString(" • ")
                    }
                    ui(gen) { taskEvents = visible.takeLast(10) }
                    if (taskStatus in listOf("completed", "blocked", "failed", "paused", "cancelled")) {
                        val result = task.optString("result").trim()
                        PendingActions.refresh(activity, deviceToken)
                        ui(gen) {
                            if (taskStatus == "completed" && result.isNotBlank()) chatMessages.add(ChatMsg("assistant", result, "görev"))
                            else chatMessages.add(ChatMsg("assistant", "Görev durumu: $taskStatus • ${task.optString("error")}", error = taskStatus != "completed"))
                            // PRs this task opened. Owner decision 2026-11-27: the server merges them itself
                            // (`merges`); only a PR it could not merge waits for "birleştir"/"yap".
                            val prs = task.optJSONArray("pullRequests")
                            val merges = task.optJSONArray("merges")
                            if (merges != null && merges.length() > 0) {
                                val rows = (0 until merges.length()).map { i -> merges.getJSONObject(i) }
                                val text = rows.joinToString("\n") { r ->
                                    val head = "${r.optString("repo")} #${r.optInt("number")}"
                                    if (r.optBoolean("merged")) "✅ $head birleştirildi: ${r.optString("url")}" else "⚠️ $head birleştirilmedi: ${r.optString("reason")}"
                                }
                                val open = rows.any { !it.optBoolean("merged") }
                                chatMessages.add(ChatMsg("assistant", text + if (open) "\n\nYine de birleştirmemi istersen “yap” yaz." else "", "görev"))
                                if (open) { pendingMergeTask = id; prefs.edit().putString("pending_merge_task", id).apply() }
                            } else if (prs != null && prs.length() > 0) {
                                val links = (0 until prs.length()).joinToString("\n") { i -> prs.getJSONObject(i).let { p -> "• ${p.optString("repo")} #${p.optInt("number")}: ${p.optString("url")}" } }
                                chatMessages.add(ChatMsg("assistant", "Açtığım PR'lar:\n$links\n\nAPEX Ship incelemesi ve testler PR sayfasında. Birleştireyim mi? Onaylıyorsan “birleştir” yaz.", "görev"))
                                pendingMergeTask = id; prefs.edit().putString("pending_merge_task", id).apply()
                            }
                            // Owner 2026-12-12: the task builds the changed app and hands over the new APK; one tap installs it.
                            val apks = task.optJSONArray("apks")
                            if (apks != null && apks.length() > 0) {
                                val rows = (0 until apks.length()).map { i -> apks.getJSONObject(i) }
                                chatMessages.add(ChatMsg("assistant", "📦 Güncel APK hazır:\n" + rows.joinToString("\n") { "• ${it.optString("repo").substringAfter('/')}: ${it.optString("url")}" }, "görev"))
                                rows.forEachIndexed { i, r ->
                                    val name = r.optString("repo").substringAfter('/').ifBlank { "Uygulama" }
                                    mainHandler.postDelayed({
                                        showUpdateCard(activity, "$name APK", "$name uygulamasının güncel sürümü hazır. İndirilsin ve kurulsun mu?", r.optString("url"),
                                            "${name.replace(Regex("[^A-Za-z0-9_-]"), "_")}-guncel.apk")
                                    }, 600L + i * 400L)
                                }
                            }
                            taskEvents = emptyList(); persist()
                        }
                        break
                    }
                }
            } catch (e: Exception) {
                ui(gen) {
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    val lost = e is ApiException && e.status == 404
                    if (lost && !instruction.isNullOrBlank() && !restarted) {
                        chatMessages.add(ChatMsg("assistant", "Sunucu yeniden başladığı için görev kaydı silindi. Görevi baştan başlatıyorum.", "görev"))
                        taskEvents = emptyList(); persist(); sending = false
                        mainHandler.post { if (chatGen[0] == gen) restartTask(instruction) }
                        return@ui
                    }
                    val reason = if (lost) "Sunucu yeniden başladığı için görev kaydı silindi. Emri tekrar gönderin." else e.message
                    chatMessages.add(ChatMsg("assistant", "Görev izlenemedi: $reason", error = true)); taskEvents = emptyList(); persist()
                }
            } finally {
                ui(gen) { sending = false; if (activeTask[0] == id) activeTask[0] = null }
            }
        }.start()
    }

    /** The owner said "birleştir": merge the task's PRs on the server (green checks only). */
    fun mergeTask(id: String, force: Boolean = false) {
        val gen = chatGen[0]
        val token = deviceToken
        sending = true
        taskEvents = listOf("PR'lar birleştiriliyor")
        Thread {
            try {
                val req = Request.Builder().url(apiUrl("/tasks/$id/merge")).header("Authorization", "Bearer $token")
                    .post(JSONObject().put("confirm", true).put("force", force).toString().toRequestBody(JSON_TYPE)).build()
                val results = http.newCall(req).execute().use { r ->
                    val raw = r.body?.string() ?: "{}"
                    if (!r.isSuccessful) throw readError(r.code, raw)
                    JSONObject(raw).optJSONArray("results") ?: JSONArray()
                }
                val lines = (0 until results.length()).map { i -> results.getJSONObject(i) }
                // Red or still-running checks: the owner can force it with "yap".
                val waiting = lines.any { !it.optBoolean("merged") && Regex("başarısız|çalışıyor").containsMatchIn(it.optString("reason")) }
                val text = lines.joinToString("\n") { r ->
                    val head = "${r.optString("repo")} #${r.optInt("number")}"
                    if (r.optBoolean("merged")) "✅ $head birleştirildi." else "⚠️ $head birleştirilmedi: ${r.optString("reason")}"
                }
                ui(gen) {
                    chatMessages.add(ChatMsg("assistant", text + if (waiting) "\n\nKontroller bitince tekrar “birleştir” yaz; beklemeden yine de birleştirmemi istersen “yap” yaz." else "", "görev"))
                    if (!waiting) { pendingMergeTask = null; prefs.edit().remove("pending_merge_task").apply() }
                    taskEvents = emptyList(); persist()
                }
            } catch (e: Exception) {
                ui(gen) {
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    chatMessages.add(ChatMsg("assistant", "Birleştirme yapılamadı: ${e.message}", error = true)); taskEvents = emptyList(); persist()
                }
            } finally {
                ui(gen) { sending = false }
            }
        }.start()
    }

    /** Long-running agent task (GitHub tools). Triggered with the "/görev " prefix. */
    fun startTask(instruction: String, file: Uri? = null, extras: List<Uri> = emptyList(), restarted: Boolean = false) {
        val gen = chatGen[0]
        val token = deviceToken
        sending = true
        activeTask[0] = ""; cancelWhenStarted[0] = false
        taskEvents = listOf("Görev sunucuya gönderiliyor")
        Thread {
            try {
                val json = JSONObject().put("instruction", instruction).put("attachments", encodeAttachment(file, extras)).toString()
                val req = Request.Builder().url(apiUrl("/tasks")).header("Authorization", "Bearer $token").post(json.toRequestBody(JSON_TYPE)).build()
                val client = if (json.length > 2_000_000) http.newBuilder().callTimeout(10, TimeUnit.MINUTES).writeTimeout(5, TimeUnit.MINUTES).build() else http
                val id = client.newCall(req).execute().use { r ->
                    val raw = r.body?.string() ?: "{}"
                    if (!r.isSuccessful) throw readError(r.code, raw)
                    JSONObject(raw).getString("id")
                }
                if (cancelWhenStarted[0]) { cancelWhenStarted[0] = false; cancelTaskOnServer(id); return@Thread }
                ui(gen) { sending = false; pollTask(id, instruction, restarted) }
            } catch (e: Exception) {
                ui(gen) {
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    chatMessages.add(ChatMsg("assistant", "Görev başlatılamadı: ${e.message}", error = true)); taskEvents = emptyList(); persist()
                    sending = false
                }
            }
        }.start()
    }
    restartTask = { instruction -> startTask(instruction, restarted = true) }

    // Sends a message order from this phone (SMS directly, WhatsApp via the accessibility service). Used by the app's own
    // parser and by the server's `action` for phrasings the parser missed (owner 2026-12-04: never "gönderemiyorum").
    fun executeMessage(mo: MessageOrder, rawText: String) {
        if (mo.body.isBlank()) {
            pendingMsgTo[0] = mo
            chatMessages.add(ChatMsg("assistant", "✍️ ${mo.recipient.replaceFirstChar { it.uppercase() }} için ne yazayım?"))
            persist(); return
        }
        if (!Messages.granted(activity, mo.whatsapp)) { pendingMessage[0] = rawText; askMessage?.invoke(mo.whatsapp); return }
        val contact = runCatching { Messages.findContact(activity, mo.recipient) }.getOrNull()
        if (contact == null) {
            chatMessages.add(ChatMsg("assistant", "📇 Rehberde \"${mo.recipient}\" bulamadım. Kişinin rehberdeki adını ya da numarasını yaz."))
            persist(); return
        }
        val (name, number) = contact
        if (mo.whatsapp) {
            // WhatsApp has no sending API: APEX's accessibility service presses its Gönder button (enabled once).
            if (!WaSendService.enabled(activity)) {
                chatMessages.add(ChatMsg("assistant", "⚙️ WhatsApp'tan kendim gönderebilmem için bir kez izin gerekiyor: açılan Erişilebilirlik ekranında " +
                    "\"Yüklü uygulamalar → APEX WhatsApp gönderici\"yi aç, sonra APEX'e dön; mesajı hemen göndereceğim."))
                persist()
                pendingWa[0] = rawText
                runCatching { activity.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                return
            }
            val idx = chatMessages.size
            chatMessages.add(ChatMsg("assistant", "💬 WhatsApp'tan $name kişisine gönderiliyor: “${mo.body}”"))
            persist()
            WaSendService.pending = WaSendService.Pending(System.currentTimeMillis() + 25_000) { err ->
                mainHandler.post {
                    val text = if (err == null) "✅ WhatsApp'tan gönderildi → $name: “${mo.body}”" else "❌ WhatsApp mesajı gönderilemedi ($err) → $name"
                    if (idx < chatMessages.size) chatMessages[idx] = ChatMsg("assistant", text, error = err != null) else chatMessages.add(ChatMsg("assistant", text))
                    persist()
                }
            }
            if (!Messages.openWhatsApp(activity, number, mo.body)) {
                WaSendService.pending = null
                chatMessages[idx] = ChatMsg("assistant", "❌ WhatsApp açılamadı (yüklü mü?).", error = true); persist()
            }
            return
        }
        val idx = chatMessages.size
        chatMessages.add(ChatMsg("assistant", "✉️ $name ($number) kişisine SMS gönderiliyor: “${mo.body}”"))
        persist()
        Messages.sendSms(activity, number, mo.body) { err ->
            mainHandler.post {
                val text = if (err == null) "✅ SMS gönderildi → $name ($number): “${mo.body}”" else "❌ SMS gönderilemedi ($err) → $name"
                if (idx < chatMessages.size) chatMessages[idx] = ChatMsg("assistant", text, error = err != null) else chatMessages.add(ChatMsg("assistant", text))
                persist()
            }
        }
    }

    /**
     * Send a chat message. Guarded by [sending] so a double tap cannot create a
     * duplicate request. On retry the user bubble already exists and is reused.
     */
    fun sendChat(rawText: String, isRetry: Boolean = false) {
        if (sending) return
        val text = rawText.trim()
        val fresh = if (isRetry) null else attachmentUri
        val earlier = lastAttach[0]?.takeIf { fresh == null && System.currentTimeMillis() - lastAttachAt[0] < 30 * 60_000L && refersToEarlierAttachment(text) }
        val fileToSend = fresh ?: earlier?.first
        val extrasToSend = if (fresh != null) extraUris else earlier?.second ?: emptyList()
        if (fresh != null) { lastAttach[0] = fresh to extraUris; lastAttachAt[0] = System.currentTimeMillis() }
        if (text.isBlank() && fileToSend == null) { status = "ÖNCE BİR MESAJ YAZIN"; return }
        if (deviceToken.isBlank()) { status = "ÖNCE BU CİHAZI YETKİLENDİRİN"; enrollmentOpen = true; return }
        val message = text.ifBlank { if (extrasToSend.isEmpty()) "Eklediğim dosyayı incele." else "Eklediğim dosyaları incele." }
        // "Aşkıma mesaj at. Seni seviyorum yaz.": APEX sends it from this phone (SMS), or opens WhatsApp with the text.
        val waiting = pendingMsgTo[0]
        pendingMsgTo[0] = null
        var msgOrder = if (isRetry || fileToSend != null) null else parseMessageOrder(message)
        if (msgOrder == null && waiting != null && !isRetry && fileToSend == null && !isVoiceStopCommand(message) &&
            !Regex("^(vazgeç|vazgec|iptal|boşver|bosver)", RegexOption.IGNORE_CASE).containsMatchIn(message))
            msgOrder = waiting.copy(body = message.trim())
        val mo = msgOrder
        if (mo != null && mo.body.isBlank()) {
            pendingMsgTo[0] = mo
            chatMessages.add(ChatMsg("user", message)); command = ""
            chatMessages.add(ChatMsg("assistant", "✍️ ${mo.recipient.replaceFirstChar { it.uppercase() }} için ne yazayım?"))
            persist(); return
        }
        if (mo != null) {
            if (!Messages.granted(activity, mo.whatsapp)) { pendingMessage[0] = rawText; askMessage?.invoke(mo.whatsapp); return }
            chatMessages.add(ChatMsg("user", message)); command = ""
            executeMessage(mo, rawText)
            return
        }
        // "galerideki son resmi …" / "galerideki 3 dakikalık videoyu …": the newest matching gallery item is the source.
        val gallery = if (isRetry || fileToSend != null) null else galleryRef(message)
        if (gallery != null && !Gallery.granted(activity, gallery.image)) {
            pendingGallery[0] = rawText
            askGallery?.invoke()
            return
        }
        val galleryUri = gallery?.let { runCatching { Gallery.newest(activity, it) }.getOrNull() }
        if (gallery != null && galleryUri == null) {
            chatMessages.add(ChatMsg("user", message))
            chatMessages.add(ChatMsg("assistant", if (gallery.image) "📷 Galeride fotoğraf bulamadım."
                else if (gallery.seconds != null) "🎞️ Galeride yaklaşık ${gallery.seconds / 60} dakika ${gallery.seconds % 60} saniyelik bir video bulamadım."
                else "🎞️ Galeride video bulamadım."))
            command = ""; persist(); return
        }
        if (!isRetry) {
            chatMessages.add(ChatMsg("user", message, attachment = attachmentLabel))
            command = ""; attachmentUri = null; extraUris = emptyList(); attachmentLabel = ""
        }
        val source = fileToSend ?: galleryUri
        val sourceType = source?.let { activity.contentResolver.getType(it) }.orEmpty()
        val isVideoFile = sourceType.startsWith("video/")
        val isImageFile = sourceType.startsWith("image/")
        // The V/D actions take a single input; a batch belongs to chat instead.
        val order = if (isRetry || extrasToSend.isNotEmpty()) null else parseMediaOrder(message, isVideoFile, isImageFile)
        if (order != null) {
            mediaOrder = order
            mediaOrderUri = if (isVideoFile || (order is MediaOrder.Video && order.fromImage)) source else null
            chatMessages.add(ChatMsg("assistant", when (order) {
                is MediaOrder.Video -> if (order.fromImage) "🎬 V paneli açıldı: ${if (galleryUri != null) "galerideki son fotoğraftan" else "fotoğraftan"} video hazırlanıyor."
                    else "🎬 V paneli açıldı, video hazırlanıyor: \"${order.prompt.take(80)}\""
                is MediaOrder.Dub -> (if (galleryUri != null) "🎞️ Galeriden video alındı. " else "") + if (order.self) "🎭 D paneli açıldı: video senin " + listOfNotNull("sesin".takeIf { order.selfVoice }, "yüzün".takeIf { order.selfFace }).joinToString(" ve ") + " ile yeniden oluşturulacak."
                    else "🎙️ D paneli açıldı, dublaj başlıyor."
            }))
            persist()
            if (order is MediaOrder.Video) videoOpen = true else historyOpen = true
            return
        }
        persist()
        val mergeFor = pendingMergeTask
        if (mergeFor != null && fileToSend == null && isForceMergeCommand(message)) { mergeTask(mergeFor, force = true); return }
        if (mergeFor != null && fileToSend == null && isMergeCommand(message)) { mergeTask(mergeFor); return }
        if (message.startsWith("/görev ", ignoreCase = true)) { startTask(message.removePrefix("/görev ").trim(), fileToSend, extrasToSend); return }

        val gen = chatGen[0]
        // Conversation context: successful turns only, most recent last.
        val history = chatMessages.filter { !it.error }.takeLast(30)
        val token = deviceToken
        val provider = selectedProvider
        val voiceTurn = liveVoice
        sending = true
        stoppedByUser[0] = false
        Thread {
            try {
                val messages = JSONArray()
                history.forEach { m -> messages.put(JSONObject().put("role", m.role).put("content", m.text)) }
                // Screen sharing: a voice turn carries the current screen frame.
                val frame = if (voiceTurn && ScreenShare.active.value) ScreenShare.captureJpegBase64() else null
                val attachments = if (frame != null) JSONArray().put(JSONObject().put("name", "ekran.jpg").put("mimeType", "image/jpeg").put("data", frame))
                    else encodeAttachment(fileToSend, extrasToSend)
                val body = JSONObject().put("messages", messages).put("provider", provider).put("attachments", attachments)
                    .apply { if (voiceTurn) put("voice", true); if (frame != null) put("screen", true) }.toString()
                var lastError: Exception? = null
                var reply: JSONObject? = null
                // One automatic retry for connection failures (e.g. Render waking up), never for HTTP errors.
                for (attempt in 0..1) {
                    try {
                        val req = Request.Builder().url(apiUrl("/chat")).header("Authorization", "Bearer $token").post(body.toRequestBody(JSON_TYPE)).build()
                        // Large uploads (up to 50 MB) need more than the default 3-minute call budget.
                        val client = if (body.length > 2_000_000) http.newBuilder().callTimeout(10, TimeUnit.MINUTES).writeTimeout(5, TimeUnit.MINUTES).build() else http
                        if (stoppedByUser[0] || chatGen[0] != gen) throw IOException("Canceled")
                        val call = client.newCall(req)
                        chatCall[0] = call
                        reply = call.execute().use { r ->
                            val raw = r.body?.string() ?: "{}"
                            if (!r.isSuccessful) throw readError(r.code, raw)
                            JSONObject(raw)
                        }
                        break
                    } catch (e: SocketTimeoutException) { lastError = e; break }
                    catch (e: IOException) { lastError = e; if (stoppedByUser[0] || chatGen[0] != gen) break; if (attempt == 0) Thread.sleep(3000) }
                }
                if (chatGen[0] == gen) chatCall[0] = null
                if (stoppedByUser[0] || chatGen[0] != gen) throw IOException("Canceled")
                val result = reply ?: throw (lastError ?: IOException("Bağlantı hatası"))
                val answer = result.optString("reply").trim()
                val label = result.optString("providerLabel").ifBlank { result.optString("provider") }
                // Files APEX produced (PDF is rendered here, ZIP/other files are written as sent).
                val outFiles = materializeFiles(activity, result.optJSONArray("files"))
                val action = result.optJSONObject("action")
                val atype = action?.optString("type").orEmpty()
                if (action != null && atype in setOf("message", "call", "open", "alarm")) {
                    ui(gen) {
                        when (atype) {
                            "message" -> executeMessage(MessageOrder(action.optString("to"), action.optString("body"), action.optString("channel") == "whatsapp"), rawText)
                            "call" -> { chatMessages.add(ChatMsg("assistant", PhoneActions.call(activity, action.optString("to")))); persist() }
                            "open" -> { chatMessages.add(ChatMsg("assistant", PhoneActions.open(activity, action.optString("app")))); persist() }
                            else -> { chatMessages.add(ChatMsg("assistant", PhoneActions.alarm(activity, action.optInt("hour"), action.optInt("minute"), action.optString("label")))); persist() }
                        }
                        status = "TELEFON EMRİ"
                        val said = chatMessages.lastOrNull()?.takeIf { it.role == "assistant" }?.text.orEmpty()
                        if (liveVoice && said.isNotBlank()) { voiceState = "speaking"; voiceCaption = said; speakingText = speakableText(said); muteBeeps(false); VoiceTts.speak(activity, deviceToken, tts, said) }
                    }
                    return@Thread
                }
                ui(gen) {
                    chatMessages.add(ChatMsg("assistant", answer.ifBlank { "(Boş yanıt)" }, provider = label, files = outFiles))
                    // Mail to send / event to add / Slack message: shown as a card that waits for the owner's Onayla.
                    PendingActions.addFrom(result.optJSONArray("pendingActions"))
                    // The server turned the order into an agent task: follow it in this chat.
                    val taskId = result.optString("taskId")
                    if (taskId.isNotBlank()) mainHandler.post { if (chatGen[0] == gen) pollTask(taskId, message) }
                    status = if (result.optBoolean("fallbackUsed")) "YANIT: $label • YEDEK SAĞLAYICIYA GEÇİLDİ" else "YANIT: $label • ${result.optLong("latencyMs")} ms"
                    persist()
                    if (liveVoice && answer.isNotBlank()) {
                        voiceState = "speaking"; voiceCaption = answer; speakingText = speakableText(answer)
                        muteBeeps(false); bargeRestarts = 0
                        VoiceTts.speak(activity, deviceToken, tts, answer)
                        // Listen while speaking so the user can interrupt (after the first words started).
                        mainHandler.postDelayed({ if (liveVoice && voiceState == "speaking" && !bargeIn) { bargeIn = true; startVoiceCapture?.invoke() } }, 400)
                    }
                }
            } catch (e: Exception) {
                if (chatGen[0] == gen) chatCall[0] = null
                if (stoppedByUser[0]) {
                    // The user tapped ■: no error bubble, just a short note with a retry button.
                    ui(gen) { chatMessages.add(ChatMsg("assistant", "Durduruldu.", error = true)); status = "DURDURULDU"; persist() }
                    return@Thread
                }
                val friendly = when (e) {
                    is ApiException -> e.message ?: "Sunucu hatası"
                    is SocketTimeoutException -> "Sunucu zamanında yanıt vermedi. Sunucu uyku modundan uyanıyor olabilir; tekrar deneyin."
                    is IOException -> "Sunucuya bağlanılamadı. İnternet bağlantınızı kontrol edip tekrar deneyin."
                    else -> e.message ?: "Beklenmeyen hata"
                }
                ui(gen) {
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    chatMessages.add(ChatMsg("assistant", friendly, error = true))
                    status = "YANIT ALINAMADI"
                    if (liveVoice) { voiceState = "error"; voiceCaption = friendly }
                    persist()
                }
            } finally {
                ui(gen) { sending = false }
            }
        }.start()
    }

    fun retryLast() {
        if (sending) return
        while (chatMessages.isNotEmpty() && chatMessages.last().error) chatMessages.removeAt(chatMessages.lastIndex)
        val lastUser = chatMessages.lastOrNull { it.role == "user" } ?: return
        if (chatMessages.last().role != "user") return
        sendChat(lastUser.text, isRetry = true)
    }

    /** New chat: the current conversation is kept in "Sohbet geçmişi", never thrown away. */
    fun newChat() {
        detachPending()
        val hadMessages = chatMessages.isNotEmpty()
        archiveCurrent()
        command = ""; chatMessages.clear(); taskEvents = emptyList()
        attachmentUri = null; extraUris = emptyList(); attachmentLabel = ""; persist()
        status = if (hadMessages) "YENİ SOHBET • ÖNCEKİ SOHBET GEÇMİŞE KAYDEDİLDİ" else "YENİ SOHBET"
    }

    LaunchedEffect(chatMessages.size, sending) {
        val count = chatMessages.size + (if (sending) 1 else 0)
        if (count > 0) listState.animateScrollToItem(count - 1)
    }
    // Sahip 2026-11-28: klavye açılınca sohbet yukarı kalksın, son mesaj klavyenin üstünde görünsün.
    val klavyeYuk = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)
    LaunchedEffect(klavyeYuk > 0) {
        val count = chatMessages.size + (if (sending) 1 else 0)
        if (klavyeYuk > 0 && count > 0) { kotlinx.coroutines.delay(120); listState.scrollToItem(count - 1, Int.MAX_VALUE / 2) }
    }

    LaunchedEffect(deviceToken) { watchDubsForGallery(activity.applicationContext, prefs, deviceToken) }

    LaunchedEffect(deviceToken) {
        if (deviceToken.isNotBlank()) { refreshProviders(); GithubLink.refreshStatus(activity, deviceToken) }
        else Thread {
            try {
                val req = Request.Builder().url(apiUrl("/auth/status")).get().build()
                val result = http.newCall(req).execute().use { response ->
                    val raw = response.body?.string() ?: "{}"
                    if (!response.isSuccessful) throw readError(response.code, raw)
                    JSONObject(raw)
                }
                activity.runOnUiThread {
                    status = if (result.optBoolean("enrollmentConfigured")) "BU CİHAZ HENÜZ YETKİLENDİRİLMEDİ • DAVET KODU GEREKLİ"
                    else "SUNUCUDA DAVET KODU TANIMLI DEĞİL • YÖNETİCİ AYARI GEREKLİ"
                }
            } catch (e: Exception) {
                activity.runOnUiThread { status = "YETKİ SUNUCUSUNA ULAŞILAMIYOR • ${e.message}" }
            }
        }.start()
    }
    LaunchedEffect(tts) {
        tts.language = Locale("tr", "TR")
        tts.setSpeechRate(1.05f)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                activity.runOnUiThread { if (liveVoice && utteranceId?.startsWith("apex-live") == true) voiceState = "speaking" }
            }
            override fun onDone(utteranceId: String?) {
                // In voice mode, listen again as soon as APEX finishes speaking.
                activity.runOnUiThread {
                    if (liveVoice && utteranceId == "apex-live-reply" && voiceState == "speaking") {
                        // Drop the barge-in session (it may hold APEX's own echo) and listen afresh.
                        if (bargeIn) { bargeIn = false; speechRecognizer?.cancel() }
                        voiceState = "listening"
                        mainHandler.postDelayed({ if (liveVoice && voiceState == "listening") startVoiceCapture?.invoke() }, 150)
                    }
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                activity.runOnUiThread {
                    status = "SESLİ YANIT OKUNAMADI"
                    if (liveVoice) { voiceState = "listening"; startVoiceCapture?.invoke() }
                }
            }
        })
    }
    DisposableEffect(tts) { onDispose { tts.stop(); VoiceTts.stop(); tts.shutdown() } }

    // Owner 2026-12-03: "+ fotoğraf diyince ChatGPT gibi videoları da göstersin" → system photo picker, photos and videos.
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_SELECTED_MEDIA)
    ) { uris ->
        val selected = uris.distinct()
        val picked = selected.take(MAX_SELECTED_MEDIA)
        if (picked.isNotEmpty()) {
            attachmentUri = picked.first()
            extraUris = picked.drop(1)
            attachmentLabel = if (picked.size > 1) "${picked.size} medya eklendi"
                else if (attachmentInfo(picked.first()).second.startsWith("video/")) "Video eklendi"
                else "Fotoğraf eklendi"
            // Android's document-picker fallback does not enforce the contract maximum.
            if (selected.size > MAX_SELECTED_MEDIA) {
                android.widget.Toast.makeText(activity, "İlk $MAX_SELECTED_MEDIA fotoğraf veya video eklendi.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val picked = uris.take(4)
            attachmentUri = picked.first(); extraUris = picked.drop(1)
            attachmentLabel = if (picked.size == 1) "Dosya eklendi" else "${picked.size} dosya eklendi" + if (uris.size > 4) " (en fazla 4)" else ""
        }
    }
    val cameraCapture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            val output = java.io.ByteArrayOutputStream()
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, output)
            val saved = java.io.File(activity.cacheDir, "apex-camera-${System.currentTimeMillis()}.jpg")
            saved.writeBytes(output.toByteArray())
            attachmentUri = Uri.fromFile(saved)
            extraUris = emptyList()
            attachmentLabel = "Kamera görüntüsü eklendi"
        }
    }
    val screenCapture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == android.app.Activity.RESULT_OK && data != null) {
            try { ScreenShare.start(activity, r.resultCode, data); status = "EKRAN PAYLAŞILIYOR" }
            catch (e: Exception) { status = "EKRAN PAYLAŞIMI BAŞLATILAMADI" }
        } else status = "EKRAN PAYLAŞIMI İPTAL EDİLDİ"
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val galleryPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val again = pendingGallery[0]; pendingGallery[0] = null
        if (again != null) {
            if (result.values.any { it }) sendChat(again)
            else { chatMessages.add(ChatMsg("assistant", "📷 Galeri izni verilmedi; fotoğraf/video için izin gerekli.")); persist() }
        }
    }
    askGallery = { galleryPermission.launch(Gallery.permissions()) }
    val messagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val again = pendingMessage[0]; pendingMessage[0] = null
        if (again != null) {
            if (result.values.all { it }) sendChat(again)
            else { chatMessages.add(ChatMsg("assistant", "📵 Rehber/SMS izni verilmedi; mesaj göndermek için izin gerekli.")); persist() }
        }
    }
    askMessage = { wa -> messagePermission.launch(Messages.permissions(wa)) }
    val waLifecycle: androidx.lifecycle.LifecycleOwner = activity
    DisposableEffect(waLifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                val again = pendingWa[0]
                if (again != null && WaSendService.enabled(activity)) { pendingWa[0] = null; mainHandler.postDelayed({ sendChat(again) }, 400) }
            }
        }
        waLifecycle.lifecycle.addObserver(obs)
        onDispose { waLifecycle.lifecycle.removeObserver(obs) }
    }
    // "Hey APEX" (owner 2026-12-04): drawer switch, pref hey_apex; the service is (re)started whenever APEX opens.
    var heyApex by remember { mutableStateOf(prefs.getBoolean("hey_apex", false)) }
    val heyState by WakeService.state.collectAsState()
    fun heyStart() {
        WakeService.start(activity)
        if (!android.provider.Settings.canDrawOverlays(activity)) {
            toast(activity, "Ekran kapalıyken açılabilmem için \"Diğer uygulamaların üzerinde göster\" iznini aç")
            runCatching { activity.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + activity.packageName))) }
        } else {
            val pm = activity.getSystemService(android.os.PowerManager::class.java)
            val nm = activity.getSystemService(android.app.NotificationManager::class.java)
            nm.createNotificationChannel(android.app.NotificationChannel("hey_apex", "Hey APEX", android.app.NotificationManager.IMPORTANCE_MIN))
            // Owner 2026-12-04: "Ekranı açmıyor". On Android 14+ only a full-screen notification can turn the screen on and
            // show APEX over the lock screen, and that needs this special permission.
            if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) runCatching {
                toast(activity, "Ekranı açabilmem için \"Tam ekran bildirimleri\" iznini aç")
                activity.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + activity.packageName)))
            } else if (!pm.isIgnoringBatteryOptimizations(activity.packageName)) runCatching {
                @android.annotation.SuppressLint("BatteryLife")
                val i = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + activity.packageName))
                activity.startActivity(i)
            } else if ((nm.getNotificationChannel("hey_apex")?.importance ?: 0) != android.app.NotificationManager.IMPORTANCE_NONE) runCatching {
                // Owner 2026-12-04: "Bildirim çubuğunda sürekli bildirim olmasın". Android requires the service's notification,
                // but a switched-off channel hides it while listening goes on (the wake channel stays on).
                toast(activity, "Sürekli bildirimi gizlemek için bu ekrandaki anahtarı kapat; Hey APEX dinlemeye devam eder")
                activity.startActivity(Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, activity.packageName)
                    .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, "hey_apex"))
            }
        }
    }
    val heyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.RECORD_AUDIO] == true) heyStart()
        else { heyApex = false; prefs.edit().putBoolean("hey_apex", false).apply(); toast(activity, "Hey APEX için mikrofon izni gerekli") }
    }
    fun setHeyApex(on: Boolean) {
        heyApex = on; prefs.edit().putBoolean("hey_apex", on).apply()
        if (!on) { WakeService.stop(activity); return }
        val need = listOfNotNull(Manifest.permission.RECORD_AUDIO, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null)
            .filter { activity.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) heyStart() else heyPermission.launch(need.toTypedArray())
    }
    LaunchedEffect(Unit) {
        if (heyApex && activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            runCatching { WakeService.start(activity) }
    }
    toggleScreenShare = {
        if (ScreenShare.active.value) { ScreenShare.stop(activity); status = "EKRAN PAYLAŞIMI DURDURULDU" }
        else {
            // The notification lets the user stop sharing from anywhere (Android 13+ asks first).
            if (android.os.Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            val mpm = activity.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
            screenCapture.launch(mpm.createScreenCaptureIntent())
        }
    }
    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            when {
                pendingWhisper[0] -> { pendingWhisper[0] = false; startWhisper?.invoke() }
                pendingLive[0] -> { pendingLive[0] = false; startLive?.invoke() }
                else -> startVoiceCapture?.invoke()
            }
        } else {
            pendingWhisper[0] = false; pendingLive[0] = false; status = "MİKROFON İZNİ GEREKLİ"; listening = false; liveVoice = false; voiceState = "idle" }
    }
    DisposableEffect(activity) {
        val recognizer = if (SpeechRecognizer.isRecognitionAvailable(activity)) SpeechRecognizer.createSpeechRecognizer(activity) else null
        speechRecognizer = recognizer
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                listening = true; speechPreview = ""
                if (liveVoice && !bargeIn) { voiceState = "listening"; voiceCaption = "" }
            }
            override fun onBeginningOfSpeech() { listening = true }
            override fun onRmsChanged(rmsdB: Float) {
                voiceRms = rmsdB
                if (!liveVoice) {
                    dictationLevels.add(((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f))
                    if (dictationLevels.size > 32) dictationLevels.removeAt(0)
                }
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { voiceRms = 0f }
            override fun onError(error: Int) {
                listening = false; voiceRms = 0f
                if (!liveVoice) {
                    sendAfterDictation = false
                    if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT && error != SpeechRecognizer.ERROR_CLIENT)
                        status = "SESLİ GİRİŞ TAMAMLANAMADI ($error)"
                    return
                }
                if (bargeIn) {
                    // The barge-in session ended without the user speaking: reopen it while APEX still talks.
                    bargeIn = false
                    if (voiceState == "speaking" && bargeRestarts < 2) { bargeRestarts++; mainHandler.postDelayed({ if (liveVoice && voiceState == "speaking" && !bargeIn) { bargeIn = true; startVoiceCapture?.invoke() } }, 300) }
                    return
                }
                when (error) {
                    // Silence or nothing understood: keep the conversation open and listen again.
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        mainHandler.postDelayed({ if (liveVoice && voiceState == "listening") startVoiceCapture?.invoke() }, 250)
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> {
                        speechRecognizer?.cancel()
                        mainHandler.postDelayed({ if (liveVoice && voiceState == "listening") startVoiceCapture?.invoke() }, 600)
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { liveVoice = false; voiceState = "idle"; muteBeeps(false); status = "MİKROFON İZNİ GEREKLİ" }
                    else -> { voiceState = "error"; muteBeeps(false); voiceCaption = "Ses tanınamadı (kod $error). Tekrar denemek için küreye dokun." }
                }
            }
            override fun onResults(results: Bundle?) {
                listening = false; voiceRms = 0f
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                speechPreview = ""
                if (liveVoice && bargeIn) {
                    bargeIn = false
                    if (voiceState == "speaking") {
                        if (!isBargeIn(spoken, speakingText)) {
                            // Only APEX's own voice was heard: keep speaking and keep listening.
                            if (bargeRestarts < 2) { bargeRestarts++; mainHandler.postDelayed({ if (liveVoice && voiceState == "speaking" && !bargeIn) { bargeIn = true; startVoiceCapture?.invoke() } }, 200) }
                            return
                        }
                        tts.stop(); VoiceTts.stop()
                    }
                }
                if (liveVoice) {
                    if (spoken.isBlank()) { startVoiceCapture?.invoke(); return }
                    if (isVoiceStopCommand(spoken)) {
                        // "Konuşmayı kapat" etc.: end voice mode without sending it to the AI.
                        liveVoice = false; voiceState = "idle"; voiceRms = 0f
                        mainHandler.removeCallbacksAndMessages(null)
                        speechRecognizer?.cancel()
                        muteBeeps(false)
                        tts.speak("Tamam, görüşmek üzere.", TextToSpeech.QUEUE_FLUSH, null, "apex-voice-bye")
                        status = "SESLİ SOHBET KAPATILDI"
                        return
                    }
                    voiceState = "thinking"; voiceCaption = spoken
                    sendChat(spoken)
                } else {
                    val text = listOf(command.trim(), spoken).filter { it.isNotBlank() }.joinToString(" ")
                    if (sendAfterDictation && text.isNotBlank()) {
                        // ✓ was tapped: send immediately instead of waiting in the composer.
                        sendAfterDictation = false
                        sendChat(text)
                    } else {
                        // Dictation ended on its own: put the words into the composer.
                        sendAfterDictation = false
                        command = text
                    }
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                speechPreview = partial
                if (liveVoice && bargeIn && voiceState == "speaking") {
                    // The user started talking over APEX: stop speaking at once and keep capturing.
                    if (isBargeIn(partial, speakingText)) { tts.stop(); VoiceTts.stop(); bargeIn = false; voiceState = "listening"; voiceCaption = partial }
                    return
                }
                if (liveVoice && partial.isNotBlank()) voiceCaption = partial
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        onDispose { recognizer?.destroy(); speechRecognizer = null; muteBeeps(false) }
    }
    startVoiceCapture = {
        // Voice mode listens through Whisper (owner request 2026-11-26). While APEX speaks there is no
        // background listening any more; tapping the orb interrupts it.
        if (liveVoice) { if (bargeIn) bargeIn = false else startLive?.invoke() }
        else if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            val recognizer = speechRecognizer
            if (recognizer == null) {
                status = "BU CİHAZDA SES TANIMA HİZMETİ BULUNAMADI"; liveVoice = false
            } else {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    if (liveVoice) {
                        // End the turn sooner after the user stops talking (honoured by most recognizers).
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
                    }
                }
                // Only APEX listening (not speaking): mute the start/stop beeps of the recognizer.
                if (liveVoice && !bargeIn) muteBeeps(true)
                try { speechPreview = ""; recognizer.startListening(intent) }
                catch (_: Exception) { listening = false; liveVoice = false; voiceState = "idle"; muteBeeps(false); status = "MİKROFON BAŞLATILAMADI" }
            }
        }
    }

    fun newRecorder(f: File): android.media.MediaRecorder {
        val rec = if (Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(activity) else @Suppress("DEPRECATION") android.media.MediaRecorder()
        rec.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
        rec.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
        rec.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
        rec.setAudioChannels(1); rec.setAudioSamplingRate(16_000); rec.setAudioEncodingBitRate(48_000)
        rec.setOutputFile(f.absolutePath)
        return rec
    }
    /** Blocking (call off the main thread): Whisper on the server turns a recording into text. */
    fun transcribeFile(f: File, token: String): String {
        val b64 = Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
        val body = JSONObject().put("audio", b64).put("mimeType", "audio/mp4").toString()
        val req = Request.Builder().url(apiUrl("/transcribe")).header("Authorization", "Bearer $token").post(body.toRequestBody(JSON_TYPE)).build()
        return http.newCall(req).execute().use { r ->
            val raw = r.body?.string() ?: "{}"
            if (!r.isSuccessful) throw readError(r.code, raw)
            JSONObject(raw).optString("text").trim()
        }
    }

    // ---- Voice mode with Whisper: record, end the turn after ~1 s of silence, transcribe, send. ----
    fun stopLiveRecorder(): File? {
        val rec = liveRecorder ?: return null
        liveRecorder = null
        val ok = try { rec.stop(); true } catch (_: Exception) { false }
        try { rec.release() } catch (_: Exception) {}
        val f = liveFile; liveFile = null
        return if (ok) f else { f?.delete(); null }
    }
    startLive = start@{
        if (!liveVoice || liveRecorder != null) return@start
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingLive[0] = true; audioPermission.launch(Manifest.permission.RECORD_AUDIO); return@start
        }
        val f = File(activity.cacheDir, "canli-${System.currentTimeMillis()}.m4a")
        val rec = newRecorder(f)
        try {
            rec.prepare(); rec.start()
            liveFile = f; liveRecorder = rec; voiceState = "listening"; listening = true
        } catch (_: Exception) {
            try { rec.release() } catch (_: Exception) {}
            f.delete(); liveVoice = false; voiceState = "idle"; status = "MİKROFON BAŞLATILAMADI"
        }
    }
    fun finishLiveTurn(heard: Boolean) {
        val f = stopLiveRecorder()
        listening = false; voiceRms = 0f
        if (!liveVoice) { f?.delete(); return }
        if (!heard || f == null || f.length() < 1500) { f?.delete(); mainHandler.postDelayed({ startLive?.invoke() }, 100); return }
        voiceState = "thinking"; voiceCaption = ""
        val token = deviceToken
        Thread {
            try {
                val spoken = transcribeFile(f, token)
                activity.runOnUiThread {
                    if (!liveVoice) return@runOnUiThread
                    when {
                        stripWake(spoken).isBlank() -> { voiceState = "listening"; startLive?.invoke() }
                        isVoiceStopCommand(spoken) -> {
                            liveVoice = false; voiceState = "idle"; mainHandler.removeCallbacksAndMessages(null)
                            tts.speak("Tamam, görüşmek üzere.", TextToSpeech.QUEUE_FLUSH, null, "apex-voice-bye")
                            status = "SESLİ SOHBET KAPATILDI"
                        }
                        else -> {
                            val said = stripWake(spoken)
                            voiceCaption = said; sendChat(said)
                            // Handled on the phone (SMS, WhatsApp, V/D panel…): say the answer and listen again.
                            if (!sending && liveVoice) {
                                val last = chatMessages.lastOrNull { it.role == "assistant" }?.text.orEmpty()
                                voiceState = "speaking"; voiceCaption = last; speakingText = speakableText(last)
                                VoiceTts.speak(activity, deviceToken, tts, last.ifBlank { "Tamam." })
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    if (liveVoice) { voiceState = "error"; voiceCaption = (e as? ApiException)?.message ?: "Ses yazıya çevrilemedi. Dokunup tekrar deneyin." }
                }
            } finally { f.delete() }
        }.start()
    }
    // Simple voice-activity detection on the recorder's level: calibrate on the first 0.4 s, then a turn
    // starts with speech above the noise floor (low threshold, so quiet speech counts) and ends after 1.1 s of silence.
    LaunchedEffect(liveRecorder) {
        val rec = liveRecorder ?: return@LaunchedEffect
        var heard = false; var silentMs = 0; var totalMs = 0; var noise = 0f
        while (liveRecorder === rec) {
            kotlinx.coroutines.delay(100); totalMs += 100
            if (liveRecorder !== rec) break
            val amp = try { rec.maxAmplitude.toFloat() } catch (_: Exception) { 0f }
            voiceRms = kotlin.math.sqrt(amp / 32767f) * 12f
            if (totalMs <= 400) { noise = maxOf(noise, amp); continue }
            val threshold = maxOf(600f, noise * 2.2f)
            if (amp > threshold) { heard = true; silentMs = 0 } else if (heard) silentMs += 100
            if ((heard && silentMs >= 1100) || totalMs >= 30_000) { finishLiveTurn(heard); break }
            if (!heard && totalMs >= 15_000) { finishLiveTurn(false); break } // nothing said: start a fresh recording
        }
    }

    // Microphone level for the waveform while Whisper dictation records.
    LaunchedEffect(whisperRecorder) {
        val rec = whisperRecorder ?: return@LaunchedEffect
        while (whisperRecorder === rec) {
            val amp = try { rec.maxAmplitude } catch (_: Exception) { 0 }
            dictationLevels.add((kotlin.math.sqrt(amp / 32767f) * 1.7f).coerceIn(0.08f, 1f))
            if (dictationLevels.size > 32) dictationLevels.removeAt(0)
            kotlinx.coroutines.delay(80)
        }
    }
    fun stopWhisperRecorder(): File? {
        val rec = whisperRecorder ?: return null
        whisperRecorder = null
        val ok = try { rec.stop(); true } catch (_: Exception) { false }
        try { rec.release() } catch (_: Exception) {}
        val f = whisperFile; whisperFile = null
        return if (ok) f else { f?.delete(); null }
    }
    fun cancelWhisperDictation() { stopWhisperRecorder()?.delete(); dictationLevels.clear() }
    /** ✓ or auto-stop: Whisper on the server turns the recording into text (better than the phone on quiet speech). */
    fun finishWhisperDictation(send: Boolean) {
        val f = stopWhisperRecorder()
        dictationLevels.clear()
        if (f == null || f.length() < 1500) { f?.delete(); status = "SES KAYDI ÇOK KISA"; return }
        transcribing = true
        val token = deviceToken
        Thread {
            try {
                val text = transcribeFile(f, token)
                activity.runOnUiThread {
                    transcribing = false
                    val all = listOf(command.trim(), text).filter { it.isNotBlank() }.joinToString(" ")
                    if (text.isBlank()) status = "SES ANLAŞILAMADI, TEKRAR DENEYİN"
                    else if (send) { command = ""; sendChat(all) } else command = all
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    transcribing = false
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    status = "SES YAZIYA ÇEVRİLEMEDİ"
                    toast(activity, (e as? ApiException)?.message ?: "Ses yazıya çevrilemedi, internet bağlantısını kontrol edin")
                }
            } finally { f.delete() }
        }.start()
    }
    startWhisper = start@{
        if (deviceToken.isBlank()) { enrollmentOpen = true; return@start }
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingWhisper[0] = true; audioPermission.launch(Manifest.permission.RECORD_AUDIO); return@start
        }
        tts.stop(); VoiceTts.stop()
        val f = File(activity.cacheDir, "dikte-${System.currentTimeMillis()}.m4a")
        val rec = newRecorder(f)
        try {
            rec.setMaxDuration(5 * 60_000)
            rec.setOnInfoListener { _, what, _ -> if (what == android.media.MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) mainHandler.post { finishWhisperDictation(send = false) } }
            rec.prepare(); rec.start()
            dictationLevels.clear(); whisperFile = f; whisperRecorder = rec
        } catch (_: Exception) {
            try { rec.release() } catch (_: Exception) {}
            f.delete(); status = "MİKROFON BAŞLATILAMADI"
        }
    }

    fun startVoiceMode() {
        if (deviceToken.isBlank()) { enrollmentOpen = true; return }
        tts.stop(); VoiceTts.stop(); liveVoice = true; voiceState = "listening"; voiceCaption = ""; voiceRms = 0f
        startVoiceCapture?.invoke()
    }
    fun stopVoiceMode() {
        liveVoice = false; voiceState = "idle"; voiceRms = 0f; bargeIn = false
        muteBeeps(false)
        if (ScreenShare.active.value) ScreenShare.stop(activity)
        mainHandler.removeCallbacksAndMessages(null)
        tts.stop(); VoiceTts.stop(); speechRecognizer?.cancel(); listening = false
        stopLiveRecorder()?.delete()
    }
    /** Tap on the orb: interrupt APEX while it speaks, or retry after an error. */
    fun voiceTap() {
        when (voiceState) {
            "speaking", "error" -> { tts.stop(); VoiceTts.stop(); if (bargeIn) { bargeIn = false; speechRecognizer?.cancel() }; voiceState = "listening"; startVoiceCapture?.invoke() }
            // Tap while listening: end the turn now (Whisper gets what was said so far).
            "listening" -> { if (liveRecorder != null) finishLiveTurn(heard = true) else speechRecognizer?.stopListening() }
            else -> {}
        }
    }

    // Wake phrase → voice mode; the wake service gets the microphone back when voice mode ends.
    var lastWake by remember { mutableStateOf(WakeService.wakes.value) }
    val wakeCount by WakeService.wakes.collectAsState()
    LaunchedEffect(wakeCount) {
        // A fresh activity bumps the counter before the UI exists, so the pending flag (not the counter) starts voice mode.
        if (WakeService.pendingWake) { WakeService.pendingWake = false; lastWake = wakeCount; if (!liveVoice) { kotlinx.coroutines.delay(400); startVoiceMode() } }
    }
    LaunchedEffect(liveVoice) {
        WakeService.voiceActive = liveVoice
        if (liveVoice) WakeService.paused = true else WakeService.resume(activity)
    }

    val selectedLabel = if (selectedProvider == "auto") "Otomatik" else providers.firstOrNull { it.id == selectedProvider }?.label ?: selectedProvider

    MaterialTheme(colorScheme = darkColorScheme(background = Color(0xFF000000), surface = Color(0xFF303030), primary = Color(0xFFECECEC), secondary = Violet)) {
        if (enrollmentOpen) {
            AlertDialog(
                onDismissRequest = { if (!enrollmentBusy) enrollmentOpen = false },
                title = { Text("Cihaz yetkilendirme") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Yönetici tarafından verilen davet kodunu girin. Kod yalnızca bu cihazı kaydetmek için kullanılır.")
                    OutlinedTextField(value = inviteCode, onValueChange = { inviteCode = it }, label = { Text("Davet kodu") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                } },
                confirmButton = { TextButton(onClick = { enrollThisDevice() }, enabled = !enrollmentBusy) { Text(if (enrollmentBusy) "BAĞLANIYOR..." else "YETKİLENDİR") } },
                dismissButton = { TextButton(onClick = { enrollmentOpen = false }, enabled = !enrollmentBusy) { Text("İPTAL") } }
            )
        }
        if (skillsOpen) {
            SkillsDialog(activity, deviceToken, onEnroll = { skillsOpen = false; enrollmentOpen = true },
                onPick = { s -> skillsOpen = false; command = s.prefill + command.removePrefix(s.prefill) },
                onDismiss = { skillsOpen = false })
        }
        if (extensionsOpen) {
            ExtensionsDialog(activity, deviceToken, onEnroll = { extensionsOpen = false; enrollmentOpen = true }, onDismiss = { extensionsOpen = false })
        }
        if (connectorsOpen) {
            AlertDialog(onDismissRequest = { connectorsOpen = false }, title = { Text("Yapay zekâ sağlayıcıları") },
                text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (providers.isEmpty()) Text("Sağlayıcı listesi henüz alınmadı. Cihazı yetkilendirip bağlantıları yenileyin.", color = Color.LightGray)
                    providers.forEach { p ->
                        val state = when { !p.configured -> "Anahtar yok"; !p.healthy -> "Geçici olarak devre dışı"; else -> "Hazır" }
                        val color = when { !p.configured -> Color.Gray; !p.healthy -> ErrorRed; else -> Color(0xFF48D597) }
                        Text("${p.label}: $state", color = color, fontSize = 14.sp)
                        if (p.configured) Text("Model: ${p.model}", color = Color.Gray, fontSize = 11.sp)
                    }
                    if (providerTestResult.isNotBlank()) { Spacer(Modifier.height(6.dp)); Text(providerTestResult, color = Color.White, fontSize = 12.sp) }
                    Text("API anahtarları yalnızca sunucuda tutulur.", color = Color.Gray, fontSize = 11.sp)
                } },
                confirmButton = { TextButton(onClick = { connectorsOpen = false }) { Text("Kapat") } },
                dismissButton = { TextButton(onClick = { if (deviceToken.isBlank()) enrollmentOpen = true else testProviders() }, enabled = !providerTestBusy) { Text(if (providerTestBusy) "TEST EDİLİYOR…" else "BAĞLANTIYI TEST ET") } })
        }
        if (projectInfoOpen) {
            AlertDialog(onDismissRequest = { projectInfoOpen = false }, title = { Text("Projeye ekle") },
                text = { Text("Henüz bu sohbete bağlı bir proje yok. Proje alanı hazır olduğunda buradan seçilebilecek.") },
                confirmButton = { TextButton(onClick = { projectInfoOpen = false }) { Text("Tamam") } })
        }
        // Home and chat layout modelled on the ChatGPT mobile app (dark canvas,
        // model title in the top bar, single pill composer with white action
        // button), with APEX's own logo and name.
        var modelMenu by remember { mutableStateOf(false) }
        var nameDialog by remember { mutableStateOf(false) }
        var drawerSearchOpen by remember { mutableStateOf(false) }
        var drawerQuery by remember { mutableStateOf("") }
        var showAllChats by remember { mutableStateOf(false) }
        var pendingDelete by remember { mutableStateOf<SavedChat?>(null) }
        pendingDelete?.let { chat ->
            AlertDialog(onDismissRequest = { pendingDelete = null }, title = { Text("Sohbet silinsin mi?") },
                text = { Text(chat.title, maxLines = 2) },
                confirmButton = { TextButton(onClick = { deleteSavedChat(chat); pendingDelete = null }) { Text("Sil", color = ErrorRed) } },
                dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Vazgeç") } })
        }
        var nameInput by remember { mutableStateOf("") }
        val userName = remember(nameDialog) { prefs.getString("user_name", "")?.trim().orEmpty() }
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
        val greeting = when (hour) { in 5..11 -> "Günaydın"; in 12..17 -> "İyi günler"; in 18..22 -> "İyi akşamlar"; else -> "İyi geceler" } +
            if (userName.isNotBlank()) ", $userName" else ""

        if (nameDialog) {
            // Owner 2026-12-12: "Bağlantıları yenile" lives inside Özelleştir.
            AlertDialog(onDismissRequest = { nameDialog = false }, title = { Text("Özelleştir") },
                text = {
                    Column {
                        Text("Sana nasıl hitap edeyim?", modifier = Modifier.padding(bottom = 8.dp))
                        OutlinedTextField(value = nameInput, onValueChange = { nameInput = it.take(30) }, singleLine = true, label = { Text("Ad") })
                        Spacer(Modifier.height(16.dp))
                        OutlinedButton(onClick = { nameDialog = false; if (deviceToken.isBlank()) enrollmentOpen = true else refreshProviders() }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Bağlantıları yenile")
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { prefs.edit().putString("user_name", nameInput.trim()).apply(); nameDialog = false }) { Text("Kaydet") } },
                dismissButton = { TextButton(onClick = { nameDialog = false }) { Text("İptal") } })
        }

        // ChatGPT-style side drawer: swipe right (or tap the menu button) to open the
        // chat history on the left; settings live at the bottom of the drawer.
        val drawerState = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        fun closeDrawer() { scope.launch { drawerState.close() } }
        // Owner 2026-12-04: after "Hey APEX" the home page showed with the side menu open.
        val wakeSeen by WakeService.wakes.collectAsState()
        LaunchedEffect(wakeSeen) { if (wakeSeen > 0) drawerState.snapTo(DrawerValue.Closed) }
        // Owner 2026-11-27: opening the drawer (button or swipe) while typing must close the keyboard.
        val drawerKeyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        val drawerFocus = androidx.compose.ui.platform.LocalFocusManager.current
        androidx.compose.runtime.LaunchedEffect(drawerState) {
            androidx.compose.runtime.snapshotFlow { drawerState.targetValue == DrawerValue.Open || drawerState.isAnimationRunning && drawerState.currentValue == DrawerValue.Closed }
                .collect { opening -> if (opening) { drawerKeyboard?.hide(); drawerFocus.clearFocus(force = true) } }
        }
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = !liveVoice,
            scrimColor = Color.Black.copy(alpha = 0.55f),
            drawerContent = {
                // ChatGPT-style drawer: dark grey sheet, large title + search, menu rows, a flat
                // history list with the open chat highlighted, blue new-chat pill and a green avatar.
                ModalDrawerSheet(drawerContainerColor = DrawerColor, drawerShape = RoundedCornerShape(0.dp), modifier = Modifier.fillMaxWidth(0.8f)) {
                    Column(Modifier.fillMaxHeight().statusBarsPadding().navigationBarsPadding()) {
                        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (drawerSearchOpen) {
                                Surface(color = CardColor, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f).height(48.dp)) {
                                    Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                                        if (drawerQuery.isEmpty()) Text("Sohbetlerde ara", color = TextMuted, fontSize = 16.sp)
                                        BasicTextField(value = drawerQuery, onValueChange = { drawerQuery = it }, singleLine = true,
                                            textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 16.sp),
                                            cursorBrush = androidx.compose.ui.graphics.SolidColor(TextMain), modifier = Modifier.fillMaxWidth())
                                    }
                                }
                            } else {
                                Text("APEX", color = TextMain, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            }
                            Spacer(Modifier.width(10.dp))
                            Surface(color = Color.Transparent, shape = CircleShape, border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                                onClick = { drawerSearchOpen = !drawerSearchOpen; if (!drawerSearchOpen) drawerQuery = "" }, modifier = Modifier.size(52.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(if (drawerSearchOpen) Icons.Default.Close else Icons.Default.Search, contentDescription = "Sohbetlerde ara", tint = TextMain, modifier = Modifier.size(24.dp))
                                }
                            }
                        }
                        val query = drawerQuery.trim().lowercase(Locale("tr", "TR"))
                        val shown = archive.filter { query.isEmpty() || it.title.lowercase(Locale("tr", "TR")).contains(query) }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                            if (query.isEmpty()) {
                                item(key = "m0h") {
                                    val heyLabel = if (!heyApex) "Hey APEX: kapalı" else when (heyState) {
                                        "download" -> "Hey APEX: model indiriliyor…"; "error" -> "Hey APEX: hata (dokun, tekrar dene)"
                                        else -> "Hey APEX: açık" }
                                    DrawerRow(Icons.Default.RecordVoiceOver, heyLabel) { setHeyApex(!heyApex || heyState == "error") }
                                }
                                item(key = "m1") { DrawerRow(Icons.Default.Tune, "Yapay zekâ sağlayıcıları") { closeDrawer(); connectorsOpen = true } }
                                item(key = "m2") { DrawerRow(Icons.Outlined.Person, "Özelleştir") { closeDrawer(); nameInput = userName; nameDialog = true } }
                                // Owner 2026-12-20: "Eklentiler" (GitHub first) replaces the single "GitHub'a Bağlan" row.
                                item(key = "m4g") {
                                    val ghLabel = "Eklentiler" + if (GithubLink.connected.value) " • GitHub bağlı" else " • GitHub bağlı değil"
                                    DrawerRow(Icons.Default.Extension, ghLabel) { closeDrawer(); extensionsOpen = true }
                                }
                                item(key = "m4") { DrawerRow(Icons.Outlined.VerifiedUser, "Bu cihazı yetkilendir") { closeDrawer(); enrollmentOpen = true } }
                                item(key = "m5") { DrawerRow(Icons.Outlined.SystemUpdate, "Güncellemeleri denetle") { closeDrawer(); checkApkUpdate(activity, "apex-v", "APEX") } }
                                // Owner 2026-12-09: EVREN's free GPU pool (64 H200, credits by tasks; e-Devlet login, web only).
                                item(key = "div") { HorizontalDivider(color = CardBorder, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 12.dp)) }
                                if (chatMessages.isNotEmpty()) item(key = "current") {
                                    val title = chatMessages.firstOrNull { it.role == "user" }?.text?.replace("\n", " ")?.take(60) ?: "Şu anki sohbet"
                                    HistoryRow(title, selected = true, onClick = { closeDrawer() }, onLongClick = {})
                                }
                            }
                            if (shown.isEmpty() && (query.isNotEmpty() || chatMessages.isEmpty())) item(key = "empty") {
                                Text(if (query.isEmpty()) "Henüz kayıtlı sohbet yok." else "Eşleşen sohbet yok.", color = TextMuted, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
                            }
                            val visible = if (showAllChats || query.isNotEmpty()) shown else shown.take(8)
                            items(visible, key = { it.id }) { chat ->
                                HistoryRow(chat.title, selected = false, onClick = { openSavedChat(chat); closeDrawer() }, onLongClick = { pendingDelete = chat })
                            }
                            if (!showAllChats && query.isEmpty() && shown.size > 8) item(key = "all") {
                                Text("Tümünü gör…", color = TextMuted, fontSize = 17.sp,
                                    modifier = Modifier.fillMaxWidth().clickable { showAllChats = true }.padding(horizontal = 24.dp, vertical = 14.dp))
                            }
                            if (isErrorStatus(status)) item(key = "status") {
                                Text(status, fontSize = 12.sp, color = ErrorRed, maxLines = 2, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(color = AccentBlue, shape = RoundedCornerShape(50), onClick = { newChat(); closeDrawer() }, modifier = Modifier.height(54.dp)) {
                                Row(Modifier.padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Edit, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Text("Sohbet", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            // Owner 2026-12-03: APEX calls him "Efendim", but the avatar shows his real initials (FK)
                            // in a green rounded rectangle.
                            Surface(color = Color.Transparent, shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                                onClick = { closeDrawer(); nameInput = userName; nameDialog = true }, modifier = Modifier.size(54.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(AvatarGreen), contentAlignment = Alignment.Center) {
                                        Text(initials(OWNER_FULL_NAME), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        ) {
        Box(Modifier.fillMaxSize().background(ApexCanvas).imePadding()) {
            val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + HeaderHeight + 8.dp
            Column(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 12.dp).padding(bottom = 10.dp)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (chatMessages.isEmpty() && !sending && taskEvents.isEmpty()) {
                        Column(Modifier.align(Alignment.Center).padding(horizontal = 24.dp).padding(top = topInset, bottom = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Image(painter = painterResource(R.drawable.apex_mark), contentDescription = "APEX Yapay Zekâ Üssü", modifier = Modifier.size(96.dp).clip(RoundedCornerShape(20.dp)))
                            Spacer(Modifier.height(22.dp))
                            // Owner 2026-11-28: the question goes on its own line under the greeting.
                            Text(if (userName.isNotBlank()) "$greeting.\nNasıl yardımcı olabilirim?" else "Nasıl yardımcı olabilirim?",
                                color = TextMain, fontSize = 24.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                            if (isErrorStatus(status)) {
                                Spacer(Modifier.height(16.dp))
                                Text(status, color = ErrorRed, fontSize = 12.sp, textAlign = TextAlign.Center)
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = topInset, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            itemsIndexed(chatMessages) { index, msg ->
                                MessageBubble(
                                    msg,
                                    showRetry = msg.error && index == chatMessages.lastIndex && !sending,
                                    onRetry = { retryLast() },
                                    onSpeak = { tts.speak(msg.text.take(3900), TextToSpeech.QUEUE_FLUSH, null, "apex-read-$index") },
                                    onCopy = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(msg.text)); toast(activity, "Kopyalandı") },
                                    onCopyText = { t -> clipboard.setText(androidx.compose.ui.text.AnnotatedString(t)); toast(activity, "Kopyalandı") },
                                    onDownload = { f ->
                                        val uri = try { saveToDownloads(activity, f) } catch (_: Exception) { null }
                                        if (uri == null) toast(activity, "Dosya kaydedilemedi")
                                        else {
                                            toast(activity, "İndirilenler/APEX klasörüne kaydedildi: ${f.name}")
                                            openDownloaded(activity, uri, f.mimeType)
                                        }
                                    }
                                )
                            }
                            if (sending) item { TypingIndicator(taskEvents) }
                        }
                    }
                }

                if (attachmentLabel.isNotBlank()) {
                    Surface(color = CardColor, shape = RoundedCornerShape(14.dp), modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)) {
                        Row(Modifier.padding(start = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            // Owner 2026-12-03: the picked photo/video itself is shown, not only "eklendi".
                            val thumb = remember(attachmentUri) { attachmentUri?.let { attachmentThumbnail(it) } }
                            val firstIsVideo = remember(attachmentUri) {
                                attachmentUri?.let { attachmentInfo(it).second.startsWith("video/") } == true
                            }
                            if (thumb != null) {
                                Box(Modifier.size(64.dp).clip(RoundedCornerShape(10.dp))) {
                                    Image(thumb, contentDescription = attachmentLabel, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    if (firstIsVideo) Box(Modifier.align(Alignment.Center).size(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                    }
                                }
                                if (extraUris.isNotEmpty()) Text("  +${extraUris.size}", color = TextMain, fontSize = 13.sp)
                            } else Text("  📎 $attachmentLabel", color = TextMain, fontSize = 13.sp)
                            IconButton(onClick = { attachmentUri = null; extraUris = emptyList(); attachmentLabel = "" }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Eki kaldır", tint = TextMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                PendingActionCards(activity, deviceToken)
                // Single pill composer: + inside on the left, text, mic, and a white action
                // button (voice mode when empty, send when there is text, spinner while waiting).
                val canSend = command.isNotBlank() || attachmentUri != null
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Surface(modifier = Modifier.weight(1f), color = CardColor, shape = RoundedCornerShape(28.dp)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { addExpanded = true }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.Add, contentDescription = "Ekle", tint = TextMain, modifier = Modifier.size(24.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                            val whisperOn = whisperRecorder != null || transcribing
                            val dictating = (listening && !liveVoice) || whisperOn
                            if (transcribing) {
                                Row(Modifier.weight(1f).height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = TextMuted)
                                    Spacer(Modifier.width(10.dp))
                                    Text("Ses yazıya çevriliyor…", color = TextMuted, fontSize = 15.sp)
                                }
                            } else if (whisperRecorder != null) {
                                DictationWaveform(dictationLevels, Modifier.weight(1f).height(36.dp))
                                IconButton(onClick = { cancelWhisperDictation() }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "Dikteyi iptal et", tint = TextMain, modifier = Modifier.size(22.dp))
                                }
                                Spacer(Modifier.width(4.dp))
                                Box(
                                    Modifier.size(38.dp).clip(CircleShape).background(Color.White).clickable { finishWhisperDictation(send = true) },
                                    contentAlignment = Alignment.Center
                                ) { Icon(Icons.Default.Check, contentDescription = "Dikteyi bitir ve gönder", tint = Color.Black, modifier = Modifier.size(21.dp)) }
                            } else if (dictating) {
                                // ChatGPT-style dictation: live waveform in place of the text field,
                                // cancel (✕) and finish (✓) on the right; the composer does not move.
                                DictationWaveform(dictationLevels, Modifier.weight(1f).height(36.dp))
                                IconButton(onClick = { sendAfterDictation = false; speechRecognizer?.cancel(); listening = false; dictationLevels.clear() }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "Dikteyi iptal et", tint = TextMain, modifier = Modifier.size(22.dp))
                                }
                                Spacer(Modifier.width(4.dp))
                                Box(
                                    Modifier.size(38.dp).clip(CircleShape).background(Color.White).clickable { sendAfterDictation = true; speechRecognizer?.stopListening() },
                                    contentAlignment = Alignment.Center
                                ) { Icon(Icons.Default.Check, contentDescription = "Dikteyi bitir ve gönder", tint = Color.Black, modifier = Modifier.size(21.dp)) }
                            } else {
                            Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                if (command.isEmpty()) Text(if (sending) "APEX yanıtlıyor…" else "Emret...", color = TextMuted, fontSize = 16.sp)
                                BasicTextField(
                                    value = command,
                                    onValueChange = { command = it },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp),
                                    textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 16.sp, lineHeight = 22.sp),
                                    cursorBrush = androidx.compose.ui.graphics.SolidColor(TextMain),
                                    maxLines = 6
                                )
                            }
                            // The mic stays when only an attachment is waiting (owner: "mikrofon nereye gidiyor?").
                            if (command.isBlank() && !sending) {
                                IconButton(onClick = { liveVoice = false; dictationLevels.clear(); startWhisper?.invoke() }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Default.Mic, contentDescription = "Dikte et", tint = TextMain, modifier = Modifier.size(22.dp))
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(if (sending) Color.White else if (canSend) Color.White else AccentBlue)
                                    .clickable {
                                        when {
                                            // ■ stops the reply being written: the request is cancelled at once.
                                            sending -> stopPending()
                                            canSend -> sendChat(command)
                                            else -> startVoiceMode()
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                when {
                                    sending -> Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.dp)).background(Color.Black))
                                    canSend -> Icon(Icons.Default.ArrowUpward, contentDescription = "Gönder", tint = Color.Black, modifier = Modifier.size(21.dp))
                                    else -> Icon(Icons.Default.GraphicEq, contentDescription = "Sesli sohbet", tint = Color.White, modifier = Modifier.size(21.dp))
                                }
                            }
                            }
                        }
                    }
                }
            }

            // Gemini-style header: no bar, plain icons over the conversation ("endless" top).
            // A dark fade behind the status bar and the icons keeps them readable.
            Box(
                Modifier.fillMaxWidth().background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to ApexCanvas, 0.6f to ApexCanvas.copy(alpha = 0.85f), 1f to Color.Transparent
                    )
                ).padding(bottom = 18.dp)
            ) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 4.dp, end = 4.dp).height(HeaderHeight), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { drawerKeyboard?.hide(); drawerFocus.clearFocus(force = true); scope.launch { drawerState.open() }; if (deviceToken.isNotBlank() && providers.isEmpty()) refreshProviders() }) {
                        TwoLineMenuIcon(TextMain)
                    }
                    Box(Modifier.weight(1f, fill = false)) {
                        Row(
                            Modifier.clip(RoundedCornerShape(10.dp)).clickable { modelMenu = true; if (deviceToken.isNotBlank() && providers.isEmpty()) refreshProviders() }
                                .padding(start = 2.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("APEX", color = TextMain, fontSize = 19.sp, fontWeight = FontWeight.Normal)
                            Text(" " + if (selectedProvider == "auto") "Otomatik" else selectedLabel, color = TextMuted, fontSize = 19.sp, maxLines = 1)
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Model seç", tint = TextMuted, modifier = Modifier.size(18.dp))
                        }
                            if (modelMenu) ModelListPopup(
                                providers = providers, selected = selectedProvider,
                                onRetry = { if (deviceToken.isNotBlank()) refreshProviders() },
                                onPick = { id -> selectedProvider = id; prefs.edit().putString("selected_provider", id).apply(); modelMenu = false },
                                onDismiss = { modelMenu = false }
                            )
                    }
                    Spacer(Modifier.weight(1f))
                    // Video (formerly NEXORA); a new chat is the drawer's "Sohbet" pill.
                    // V (video) and D (dubbing) share one outlined frame (owner request 2026-11-27).
                    // Owner 2026-12-21: "Sağ üstteki 4 butonu birleştir. Tek buton olsun." → one button, D/V/Ş/S in its menu.
                    MediaMenuButton(
                        onVideo = { if (deviceToken.isBlank()) enrollmentOpen = true else videoOpen = true },
                        onDub = { historyOpen = true },
                        onPoem = { if (deviceToken.isBlank()) enrollmentOpen = true else poemOpen = true },
                        onVoice = { if (deviceToken.isBlank()) enrollmentOpen = true else sesOpen = true }
                    )
                    Spacer(Modifier.width(8.dp))
                }
            }

            if (liveVoice) VoiceModeScreen(
                state = voiceState, rms = voiceRms, caption = voiceCaption, model = selectedLabel,
                screenSharing = ScreenShare.active.value,
                onTap = { voiceTap() }, onEnd = { stopVoiceMode() }, onToggleScreen = { toggleScreenShare() }
            )

            if (historyOpen) {
                ModalBottomSheet(
                    onDismissRequest = { historyOpen = false },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    containerColor = CardColor,
                    contentColor = TextMain,
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    dragHandle = { Box(Modifier.padding(top = 8.dp, bottom = 12.dp).width(36.dp).height(5.dp).background(CardBorder, RoundedCornerShape(50))) }
                ) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (deviceToken.isBlank()) {
                            SheetRow(Icons.Outlined.VerifiedUser, "Önce bu cihazı yetkilendir", "Davet koduyla giriş") { historyOpen = false; enrollmentOpen = true }
                        } else DubPanel(token = deviceToken, prefs = prefs, onClose = { historyOpen = false }, onAuthLoss = { historyOpen = false; handleAuthLoss() },
                            order = mediaOrder as? MediaOrder.Dub, orderUri = mediaOrderUri, onOrderTaken = { mediaOrder = null; mediaOrderUri = null })
                    }
                }
            }

            if (sesOpen) SesSheet(onDismiss = { sesOpen = false })
            if (poemOpen) PoemSheet(token = deviceToken, onDismiss = { poemOpen = false }, onAuthLoss = { poemOpen = false; handleAuthLoss() })

            if (videoOpen) VideoSheet(token = deviceToken, prefs = prefs, onDismiss = { videoOpen = false; mediaOrder = null }, onAuthLoss = { videoOpen = false; handleAuthLoss() },
                order = mediaOrder as? MediaOrder.Video, orderImage = mediaOrderUri, onOrderTaken = { mediaOrder = null; mediaOrderUri = null })

            if (addExpanded) {
                ModalBottomSheet(
                    onDismissRequest = { addExpanded = false },
                    containerColor = CardColor,
                    contentColor = TextMain,
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    dragHandle = { Box(Modifier.padding(top = 8.dp, bottom = 12.dp).width(36.dp).height(5.dp).background(CardBorder, RoundedCornerShape(50))) }
                ) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Kamera", "Fotoğraflar", "Dosyalar").forEachIndexed { index, title ->
                                val icon = when (index) { 0 -> Icons.Outlined.CameraAlt; 1 -> Icons.Outlined.Image; else -> Icons.Outlined.InsertDriveFile }
                                Surface(
                                    modifier = Modifier.weight(1f).height(100.dp), color = ApexCanvas, shape = RoundedCornerShape(20.dp),
                                    onClick = { addExpanded = false; when (index) { 0 -> cameraCapture.launch(null); 1 -> photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)); else -> filePicker.launch(arrayOf("*/*")) } }
                                ) {
                                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                        Icon(icon, contentDescription = null, tint = TextMain, modifier = Modifier.size(26.dp))
                                        Spacer(Modifier.height(8.dp)); Text(title, color = TextMain, fontSize = 14.sp)
                                    }
                                }
                            }
                        }
                        SheetRow(Icons.Outlined.Inventory2, "Projeye ekle", "Henüz bağlı proje yok") { addExpanded = false; projectInfoOpen = true }
                        // Owner 2026-12-20: "Web araması butonu Eklentiler ve Skiller olarak yan yana iki buton olsun."
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(Triple("Eklentiler", Icons.Default.Extension, 0), Triple("Skiller", Icons.Default.AutoAwesome, 1)).forEach { (title, icon, which) ->
                                Surface(
                                    modifier = Modifier.weight(1f).height(76.dp), color = ApexCanvas, shape = RoundedCornerShape(20.dp),
                                    onClick = { addExpanded = false; if (which == 0) extensionsOpen = true else skillsOpen = true }
                                ) {
                                    Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                        Icon(icon, contentDescription = null, tint = TextMain, modifier = Modifier.size(24.dp))
                                        Spacer(Modifier.width(10.dp)); Text(title, color = TextMain, fontSize = 15.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

private val HeaderHeight = 52.dp

/**
 * Header monogram (owner request 2026-11-25): a shaped letter instead of ⋯ — "D" for dubbing. Bold italic letter with a steel-to-accent gradient inside a rounded outline.
 */
@Composable
internal fun LetterBadge(letter: String, accent: Color, description: String?, size: androidx.compose.ui.unit.Dp = 28.dp) {
    val brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFF2F2F2), Color(0xFF9AA0A6), accent))
    Box(
        Modifier.size(size)
            .border(androidx.compose.foundation.BorderStroke((size.value / 18f).dp, brush), RoundedCornerShape(size * 0.3f))
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Text(
            letter,
            style = androidx.compose.ui.text.TextStyle(
                brush = brush, fontSize = (size.value * 0.62f).sp, fontWeight = FontWeight.Black,
                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, letterSpacing = 0.sp
            )
        )
    }
}

/**
 * Header media pill (owner request 2026-11-27): D (dubbing) left, V (video) right (owner, same day) in one rounded frame with
 * LetterBadge's steel-to-accent outline and a thin divider; each half is its own 44 dp touch target.
 */
@Composable
internal fun MediaPill(onVideo: () -> Unit, onDub: () -> Unit, onPoem: () -> Unit, onVoice: () -> Unit = {}) {
    val brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFF2F2F2), Color(0xFF9AA0A6), AccentBlue))
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.height(36.dp).clip(shape).border(androidx.compose.foundation.BorderStroke(1.5.dp, brush), shape),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.fillMaxHeight().width(44.dp).clickable(onClick = onDub)
                .semantics { contentDescription = "Dublaj" },
            contentAlignment = Alignment.Center
        ) {
            Text(
                "D",
                style = androidx.compose.ui.text.TextStyle(
                    brush = brush, fontSize = 19.sp, fontWeight = FontWeight.Black,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                )
            )
        }
        Box(Modifier.width(1.dp).height(18.dp).background(Color(0xFF5F6368)))
        Box(
            Modifier.fillMaxHeight().width(44.dp).clickable(onClick = onVideo)
                .semantics { contentDescription = "Video" },
            contentAlignment = Alignment.Center
        ) {
            // Owner 2026-11-28: "D ve V aynı değil" — V uses exactly the D letter style.
            Text(
                "V",
                style = androidx.compose.ui.text.TextStyle(
                    brush = brush, fontSize = 19.sp, fontWeight = FontWeight.Black,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                )
            )
        }
        Box(Modifier.width(1.dp).height(18.dp).background(Color(0xFF5F6368)))
        // Owner 2026-12-13: "Ş" (şiirler) right next to V, same letter style.
        Box(
            Modifier.fillMaxHeight().width(44.dp).clickable(onClick = onPoem)
                .semantics { contentDescription = "Şiirler" },
            contentAlignment = Alignment.Center
        ) {
            Text(
                "Ş",
                style = androidx.compose.ui.text.TextStyle(
                    brush = brush, fontSize = 19.sp, fontWeight = FontWeight.Black,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                )
            )
        }
        Box(Modifier.width(1.dp).height(18.dp).background(Color(0xFF5F6368)))
        // Owner 2026-12-18: "S" (ses dosyasını kendi sesinle MP3 yap) next to Ş, same letter style.
        Box(
            Modifier.fillMaxHeight().width(44.dp).clickable(onClick = onVoice)
                .semantics { contentDescription = "Sesimle çevir" },
            contentAlignment = Alignment.Center
        ) {
            Text(
                "S",
                style = androidx.compose.ui.text.TextStyle(
                    brush = brush, fontSize = 19.sp, fontWeight = FontWeight.Black,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                )
            )
        }
    }
}

/**
 * One header button for D (dublaj), V (video), Ş (şiirler), S (sesimle çevir) (owner 2026-12-21: "Sağ üstteki 4 butonu
 * birleştir. Tek buton olsun."): the same steel-to-accent frame, a grid glyph, and a small menu with the four.
 */
@Composable
internal fun MediaMenuButton(onVideo: () -> Unit, onDub: () -> Unit, onPoem: () -> Unit, onVoice: () -> Unit = {}) {
    val brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFF2F2F2), Color(0xFF9AA0A6), AccentBlue))
    // Owner 2026-12-21: "Sol üstteki APEX yazısı ile aynı büyüklükte olsun. Bi tık geniş, dikdörtgen. Köşeleri yuvarla."
    // Visible frame as tall as the 19 sp "APEX" title (26 dp), a little wider than tall; the touch area stays 44 dp tall.
    val shape = RoundedCornerShape(8.dp)
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).clickable { open = true }.padding(horizontal = 2.dp)
                .semantics { contentDescription = "Dublaj, video, şiir, ses" },
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.size(width = 38.dp, height = 26.dp).border(androidx.compose.foundation.BorderStroke(1.2.dp, brush), shape),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.Apps, contentDescription = null, tint = Color(0xFFD5D8DC), modifier = Modifier.size(16.dp)) }
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false },
            containerColor = Color(0xFF1B1B1B), shape = RoundedCornerShape(12.dp)) {
            listOf(Triple("D", "Dublaj", onDub), Triple("V", "Video", onVideo), Triple("Ş", "Şiirler", onPoem), Triple("S", "Sesimle çevir", onVoice))
                .forEach { (letter, label, action) ->
                    androidx.compose.material3.DropdownMenuItem(
                        leadingIcon = { LetterBadge(letter, AccentBlue, null, 26.dp) },
                        text = { Text(label, color = TextMain, fontSize = 15.sp) },
                        onClick = { open = false; action() }
                    )
                }
        }
    }
}

/** Gemini's menu glyph: two thin lines, the lower one shorter. */
@Composable
private fun TwoLineMenuIcon(color: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(22.dp)) {
        val stroke = 1.8.dp.toPx()
        val y1 = size.height * 0.36f; val y2 = size.height * 0.64f
        drawLine(color, androidx.compose.ui.geometry.Offset(size.width * 0.12f, y1), androidx.compose.ui.geometry.Offset(size.width * 0.88f, y1), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(color, androidx.compose.ui.geometry.Offset(size.width * 0.12f, y2), androidx.compose.ui.geometry.Offset(size.width * 0.66f, y2), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
    }
}
internal val ApexCanvas = Color(0xFF000000)          // ChatGPT dark: pure black canvas
private val DrawerColor = Color(0xFF212121)
private val DrawerSelected = Color(0xFF424242)
internal val AccentBlue = Color(0xFF2F6BF2)
private val AvatarGreen = Color(0xFF1FA463)
/** The owner's real name for the avatar initials; the greeting keeps the chosen form of address ("Efendim"). */
private const val OWNER_FULL_NAME = "Fatih Koç"
internal val CardColor = Color(0xFF303030)
internal val CardBorder = Color(0xFF424242)
internal val TextMain = Color(0xFFECECEC)
internal val TextMuted = Color(0xFFB4B4B4)
private val Accent = Color(0xFF6B7CFF)

/**
 * True when speech heard while APEX talks is the user, not APEX's own voice picked up by the
 * microphone: a short command ("dur", "sus", "bekle", "tamam") or words that are mostly not in
 * the sentence being spoken.
 */
internal fun isBargeIn(heard: String, speaking: String): Boolean {
    val tr = Locale("tr", "TR")
    fun words(x: String) = x.lowercase(tr).replace(Regex("[^\\p{L}\\p{N}\\s]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }
    val heardWords = words(heard)
    if (heardWords.isEmpty()) return false
    if (heardWords.size <= 2 && heardWords.any { it in setOf("dur", "sus", "bekle", "tamam", "yeter", "kes", "apex", "hey", "dinle") }) return true
    if (heardWords.size < 2) return false
    val spoken = words(speaking).toSet()
    val foreign = heardWords.count { it !in spoken }
    return foreign * 2 > heardWords.size
}

/** "yap", "yine de birleştir", "zorla birleştir": merge even with red or running checks. */
internal fun isForceMergeCommand(text: String): Boolean {
    val t = text.lowercase(Locale("tr", "TR")).replace(Regex("[^\\p{L}\\s]"), " ").trim().replace(Regex("\\s+"), " ")
    if (t.isBlank() || t.split(" ").size > 5 || Regex("\\b(hayır|yapma|etme|dur)\\b").containsMatchIn(t)) return false
    return t == "yap" || t == "evet yap" || t == "tamam yap" || Regex("\\b(yine de|zorla)\\b").containsMatchIn(t)
}

/** "birleştir", "evet birleştir", "tamam, merge et"… — only short confirmations count. */
internal fun isMergeCommand(text: String): Boolean {
    val t = text.lowercase(Locale("tr", "TR")).replace(Regex("[^\\p{L}\\s]"), " ").trim().replace(Regex("\\s+"), " ")
    if (t.isBlank() || t.split(" ").size > 5) return false
    return Regex("\\b(birleştir|birlestir|merge)").containsMatchIn(t) && !Regex("\\b(birleştirme|etme|yapma|hayır|dur)\\b").containsMatchIn(t)
}

/**
 * True when a short utterance asks to end voice mode ("konuşmayı kapat", "sohbeti bitir",
 * "görüşürüz"...). Long sentences are never treated as a stop command, so a question that
 * merely contains "kapat" ("ışığı nasıl kapatırım?") still goes to the AI.
 */
internal fun isVoiceStopCommand(spoken: String): Boolean {
    val text = spoken.lowercase(Locale("tr", "TR")).replace(Regex("[^\\p{L}\\s]"), " ").trim().replace(Regex("\\s+"), " ")
    if (text.isBlank() || text.split(" ").size > 5) return false
    val exact = setOf("kapat", "kapa", "bitir", "dur", "çık", "yeter", "görüşürüz", "hoşça kal", "hoşçakal", "bay bay", "güle güle", "tamam kapat", "tamam bitir")
    if (text in exact) return true
    val subjects = listOf("konuşma", "sohbet", "sesli", "görüşme", "mikrofon", "dinleme")
    val verbs = listOf("kapat", "kapa", "bitir", "sonlandır", "durdur", "çık")
    return subjects.any { text.contains(it) } && verbs.any { text.contains(it) }
}

/** Scrolling level bars, newest on the right, like the ChatGPT dictation view. */
@Composable
private fun DictationWaveform(levels: List<Float>, modifier: Modifier = Modifier) {
    val bars = 32
    Row(modifier.padding(end = 6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
        val pad = (bars - levels.size).coerceAtLeast(0)
        repeat(bars) { i ->
            val level = if (i < pad) 0.08f else levels[i - pad]
            val h by animateFloatAsState(level, tween(90), label = "bar$i")
            Box(Modifier.width(3.dp).fillMaxHeight(h).clip(RoundedCornerShape(2.dp)).background(if (i < pad) TextMuted.copy(alpha = 0.35f) else TextMain))
        }
    }
}

private fun isErrorStatus(s: String) =
    listOf("HATA", "ALINAMADI", "GEÇERSİZ", "ULAŞILAMIYOR", "BAŞARISIZ", "TANIMLI DEĞİL", "GEREKLİ").any { s.contains(it) }

@Composable
private fun DrawerRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 24.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = if (enabled) TextMain else TextMuted, modifier = Modifier.size(25.dp))
        Spacer(Modifier.width(18.dp))
        Text(title, color = if (enabled) TextMain else TextMuted, fontSize = 18.sp)
    }
}

/** A chat in the drawer: flat full-width row, the open chat highlighted; long press to delete. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(title: String, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    Text(title, color = TextMain, fontSize = 17.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().background(if (selected) DrawerSelected else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 24.dp, vertical = 16.dp))
}

/** Up to two initials for the avatar ("Fatih Koç" → "FK"); "A" when no name is set. */
internal fun initials(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return "A"
    return parts.take(2).joinToString("") { it.first().uppercase(Locale("tr", "TR")) }
}

@Composable
private fun SheetRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(modifier = Modifier.fillMaxWidth(), color = ApexCanvas, shape = RoundedCornerShape(18.dp), enabled = enabled, onClick = onClick) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = if (enabled) TextMain else TextMuted, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = if (enabled) TextMain else TextMuted, fontSize = 16.sp)
                Text(subtitle, color = TextMuted, fontSize = 12.sp)
            }
            if (enabled) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = TextMuted)
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMsg, showRetry: Boolean, onRetry: () -> Unit, onSpeak: () -> Unit, onCopy: () -> Unit,
                          onCopyText: (String) -> Unit = {}, onDownload: (OutFile) -> Unit = {}) {
    if (msg.role == "user") {
        Column(Modifier.fillMaxWidth().padding(start = 48.dp), horizontalAlignment = Alignment.End) {
            Surface(color = CardColor, shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(horizontal = 15.dp, vertical = 10.dp)) {
                    SelectionContainer { Text(msg.text, color = TextMain, fontSize = 16.sp, lineHeight = 23.sp) }
                    if (msg.attachment.isNotBlank()) Text("📎 ${msg.attachment}", color = TextMuted, fontSize = 12.sp)
                }
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth()) {
        if (msg.error) {
            Surface(color = Color(0xFF3A2422), shape = RoundedCornerShape(16.dp)) {
                SelectionContainer {
                    Text(msg.text, color = Color(0xFFFFB4A9), fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                }
            }
            if (showRetry) TextButton(onClick = onRetry) {
                Icon(Icons.Default.Refresh, null, tint = TextMain, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Tekrar dene", color = TextMain)
            }
        } else {
            // Prose as text, code blocks in their own box with a copy button.
            splitSegments(msg.text).forEach { seg ->
                when (seg) {
                    is Segment.Prose -> SelectionContainer { Text(proseMarkdown(seg.text), color = TextMain, fontSize = 16.sp, lineHeight = 25.sp) }
                    is Segment.Code -> CodeBlock(seg.lang, seg.code) { onCopyText(seg.code) }
                }
            }
            msg.files.forEach { f ->
                // Sahip 2026-11-28: görselin altında ayrı indirme kartı yok; indirme düğmesi görselin sağ alt köşesinde.
                val gorsel = f.mimeType.startsWith("image/") && GeneratedImage(f) { onDownload(f) }
                if (!gorsel) FileCard(f) { onDownload(f) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onCopy, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.ContentCopy, contentDescription = "Kopyala", tint = TextMuted, modifier = Modifier.size(17.dp)) }
                IconButton(onClick = onSpeak, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.GraphicEq, contentDescription = "Sesli oku", tint = TextMuted, modifier = Modifier.size(18.dp)) }
                if (msg.provider.isNotBlank()) Text(msg.provider, color = TextMuted.copy(alpha = 0.7f), fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

/** Code block with its language and a copy button (ChatGPT style). */
@Composable
private fun CodeBlock(lang: String, code: String, onCopy: () -> Unit) {
    Surface(color = Color(0xFF171717), shape = RoundedCornerShape(14.dp), border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column {
            Row(Modifier.fillMaxWidth().background(Color(0xFF262626)).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(lang.ifBlank { "metin" }, color = TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onCopy, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, tint = TextMuted, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Kopyala", color = TextMuted, fontSize = 12.sp)
                }
            }
            SelectionContainer {
                Text(code, color = TextMain, fontSize = 13.sp, lineHeight = 19.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    modifier = Modifier.horizontalScroll(rememberScrollState()).padding(14.dp))
            }
        }
    }
}

/** A picture APEX drew (Pollinations / OpenAI), shown in the chat; tap saves and opens it. */
@Composable
private fun GeneratedImage(file: OutFile, onDownload: () -> Unit): Boolean {
    val bitmap = remember(file.path) {
        try {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 1080) sample *= 2
            android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Exception) { null }
    } ?: return false
    // Sahip 2026-11-28: dokununca inmez; tam ekran açılır. İndirme yalnız sağ üstteki küçük saydam düğmeyle.
    var tamEkran by remember { mutableStateOf(false) }
    var ilkBuyut by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var resimBoy by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(16.dp)).onSizeChanged { resimBoy = it }
        .pointerInput(Unit) { detectTapGestures(onTap = { ilkBuyut = null; tamEkran = true }, onDoubleTap = { o -> ilkBuyut = androidx.compose.ui.geometry.Offset(o.x / resimBoy.width.coerceAtLeast(1), o.y / resimBoy.height.coerceAtLeast(1)); tamEkran = true }) }) {
        Image(
            bitmap = bitmap.asImageBitmap(), contentDescription = "APEX görseli",
            contentScale = androidx.compose.ui.layout.ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            Modifier.align(Alignment.TopEnd).padding(10.dp).size(38.dp).clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.38f)).clickable(onClick = onDownload),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Download, contentDescription = "Görseli indir", tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(20.dp))
        }
    }
    if (tamEkran) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { tamEkran = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            // Sahip 2026-11-28: iki parmakla yakınlaştır/kaydır, çift dokun büyüt; paylaş; kalemle çiz (indirmeden).
            // Çizim yapılmışsa Kaydet/Paylaş çizilmiş hali kullanır.
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var olcek by remember { mutableStateOf(1f) }
            var kayma by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            // çift dokunulan nokta merkeze gelecek şekilde 2,5 kat büyüt (sınırlar içinde)
            fun buyut(o: androidx.compose.ui.geometry.Offset, w: Float, h: Float) {
                val z = 2.5f; olcek = z
                kayma = androidx.compose.ui.geometry.Offset(((w / 2 - o.x) * z).coerceIn(-w * (z - 1) / 2, w * (z - 1) / 2), ((h / 2 - o.y) * z).coerceIn(-h * (z - 1) / 2, h * (z - 1) / 2))
            }
            var cizim by remember { mutableStateOf(false) }
            var renk by remember { mutableStateOf(Color(0xFFFF3B30)) }
            var kalin by remember { mutableStateOf(8f) }
            val cizgiler = remember { mutableStateListOf<Triple<Color, Float, List<androidx.compose.ui.geometry.Offset>>>() }
            var aktif by remember { mutableStateOf(listOf<androidx.compose.ui.geometry.Offset>()) }
            var kutu by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
            // ekrandaki noktayı görsel pikseline çevir (ContentScale.Fit)
            fun pikselle(): android.graphics.Bitmap {
                if (cizgiler.isEmpty()) return bitmap
                val bw = bitmap.width.toFloat(); val bh = bitmap.height.toFloat()
                val sc = minOf(kutu.width / bw, kutu.height / bh); val sol = (kutu.width - bw * sc) / 2f; val ust = (kutu.height - bh * sc) / 2f
                val out = bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                val c = android.graphics.Canvas(out)
                cizgiler.forEach { (r, k, pts) ->
                    val boya = android.graphics.Paint().apply { color = r.toArgb(); strokeWidth = k / sc; style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND; isAntiAlias = true }
                    val yol = android.graphics.Path()
                    pts.forEachIndexed { i, o -> val x = (o.x - sol) / sc; val y = (o.y - ust) / sc; if (i == 0) yol.moveTo(x, y) else yol.lineTo(x, y) }
                    if (pts.size == 1) yol.lineTo((pts[0].x - sol) / sc + 0.1f, (pts[0].y - ust) / sc)
                    c.drawPath(yol, boya)
                }
                return out
            }
            fun dosyaYaz(): File {
                if (cizgiler.isEmpty()) return File(file.path)
                val f = File(File(ctx.filesDir, "apex-files").apply { mkdirs() }, "apex-cizim-" + System.currentTimeMillis() + ".png")
                f.outputStream().use { pikselle().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                return f
            }
            val paylas = {
                try {
                    val f = dosyaYaz()
                    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".paylas", f)
                    val gonder = android.content.Intent(android.content.Intent.ACTION_SEND).setType(if (cizgiler.isEmpty()) file.mimeType else "image/png")
                        .putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    ctx.startActivity(android.content.Intent.createChooser(gonder, "Görseli paylaş"))
                } catch (_: Exception) { android.widget.Toast.makeText(ctx, "Paylaşılamadı", android.widget.Toast.LENGTH_SHORT).show() }
            }
            val indir = {
                if (cizgiler.isEmpty()) onDownload() else try {
                    val v = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "apex-cizim-" + System.currentTimeMillis() + ".png")
                        put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                        if (android.os.Build.VERSION.SDK_INT >= 29) put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/APEX")
                    }
                    val uri = ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
                    ctx.contentResolver.openOutputStream(uri)!!.use { pikselle().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    android.widget.Toast.makeText(ctx, "Galeriye kaydedildi (Resimler/APEX)", android.widget.Toast.LENGTH_SHORT).show()
                } catch (_: Exception) { android.widget.Toast.makeText(ctx, "Kaydedilemedi", android.widget.Toast.LENGTH_SHORT).show() }
            }
            val yakinlastir = Modifier
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        olcek = (olcek * zoom).coerceIn(1f, 6f)
                        val sinirX = size.width * (olcek - 1) / 2f; val sinirY = size.height * (olcek - 1) / 2f
                        kayma = if (olcek == 1f) androidx.compose.ui.geometry.Offset.Zero else androidx.compose.ui.geometry.Offset(
                            (kayma.x + pan.x).coerceIn(-sinirX, sinirX), (kayma.y + pan.y).coerceIn(-sinirY, sinirY))
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { o -> if (olcek > 1f) { olcek = 1f; kayma = androidx.compose.ui.geometry.Offset.Zero } else buyut(o, size.width.toFloat(), size.height.toFloat()) }) }
            val ciz = Modifier.pointerInput(renk, kalin) {
                detectDragGestures(
                    onDragStart = { aktif = listOf(it) },
                    onDrag = { ch, _ -> aktif = aktif + ch.position },
                    onDragEnd = { if (aktif.isNotEmpty()) cizgiler.add(Triple(renk, kalin, aktif)); aktif = emptyList() },
                    onDragCancel = { aktif = emptyList() },
                )
            }
            LaunchedEffect(kutu) {
                val ilk = ilkBuyut
                if (ilk != null && kutu.width > 0) {
                    // sohbette çift dokunulan yeri tam ekrandaki karşılığına çevir (ContentScale.Fit)
                    val bw = bitmap.width.toFloat(); val bh = bitmap.height.toFloat(); val sc = minOf(kutu.width / bw, kutu.height / bh)
                    buyut(androidx.compose.ui.geometry.Offset((kutu.width - bw * sc) / 2 + ilk.x * bw * sc, (kutu.height - bh * sc) / 2 + ilk.y * bh * sc), kutu.width.toFloat(), kutu.height.toFloat())
                    ilkBuyut = null
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { kutu = it }.then(if (cizim) ciz else yakinlastir)) {
                Box(Modifier.fillMaxSize().graphicsLayer(scaleX = olcek, scaleY = olcek, translationX = kayma.x, translationY = kayma.y)) {
                    Image(
                        bitmap = bitmap.asImageBitmap(), contentDescription = "APEX görseli",
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        (cizgiler + listOfNotNull(if (aktif.isNotEmpty()) Triple(renk, kalin, aktif) else null)).forEach { (r, k, pts) ->
                            val yol = androidx.compose.ui.graphics.Path()
                            pts.forEachIndexed { i, o -> if (i == 0) yol.moveTo(o.x, o.y) else yol.lineTo(o.x, o.y) }
                            if (pts.size == 1) yol.lineTo(pts[0].x + 0.1f, pts[0].y)
                            drawPath(yol, r, style = androidx.compose.ui.graphics.drawscope.Stroke(width = k, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                        }
                    }
                }
                Row(Modifier.align(Alignment.TopEnd).padding(top = 36.dp, end = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(
                        Icons.Default.Edit to { cizim = !cizim; if (cizim) { olcek = 1f; kayma = androidx.compose.ui.geometry.Offset.Zero } },
                        Icons.Default.Share to paylas, Icons.Default.Download to indir, Icons.Default.Close to { tamEkran = false },
                    ).forEach { (ikon, is_) ->
                        val on = ikon == Icons.Default.Edit && cizim
                        Box(
                            Modifier.size(48.dp).clip(CircleShape).background(if (on) AccentBlue else Color.White.copy(alpha = 0.16f)).clickable(onClick = is_),
                            contentAlignment = Alignment.Center,
                        ) { Icon(ikon, contentDescription = when (ikon) { Icons.Default.Close -> "Kapat"; Icons.Default.Share -> "Paylaş"; Icons.Default.Edit -> "Kalem"; else -> "Kaydet" }, tint = Color.White, modifier = Modifier.size(24.dp)) }
                    }
                }
                if (cizim) {
                    Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 18.dp).clip(RoundedCornerShape(24.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 14.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf(0xFFFF3B30, 0xFFFFCC00, 0xFF34C759, 0xFF0A84FF, 0xFFFFFFFF, 0xFF000000).forEach { h ->
                                val c = Color(h)
                                Box(Modifier.size(if (renk == c) 34.dp else 28.dp).clip(CircleShape).background(Color.White).padding(2.dp).clip(CircleShape).background(c).clickable { renk = c })
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf(4f to "İnce", 8f to "Orta", 16f to "Kalın").forEach { (k, ad) ->
                                Surface(color = if (kalin == k) AccentBlue else Color.White.copy(alpha = 0.14f), shape = RoundedCornerShape(50), onClick = { kalin = k }) { Text(ad, color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
                            }
                            Surface(color = Color.White.copy(alpha = 0.14f), shape = RoundedCornerShape(50), onClick = { if (cizgiler.isNotEmpty()) cizgiler.removeAt(cizgiler.lastIndex) }) { Text("↶ Geri", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
                            Surface(color = Color.White.copy(alpha = 0.14f), shape = RoundedCornerShape(50), onClick = { cizgiler.clear() }) { Text("Sil", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
                        }
                    }
                }
            }
        }
    }
    return true
}

/** A file APEX produced: icon, name, size and a download button. */
@Composable
private fun FileCard(file: OutFile, onDownload: () -> Unit) {
    val icon = when {
        file.mimeType == "application/pdf" -> Icons.Default.PictureAsPdf
        file.mimeType == "application/zip" -> Icons.Default.FolderZip
        else -> Icons.Default.Description
    }
    Surface(color = CardColor, shape = RoundedCornerShape(16.dp), onClick = onDownload, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(AccentBlue.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = AccentBlue, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(file.name, color = TextMain, fontSize = 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(humanSize(file.size), color = TextMuted, fontSize = 12.sp)
            }
            Surface(color = AccentBlue, shape = RoundedCornerShape(50), onClick = onDownload) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("İndir", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

private fun toast(context: android.content.Context, text: String) =
    android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()

private val ThinkingOrange = Color(0xFFD97757)
private val ThinkingWords = listOf("Düşünüyor", "Tartıyor", "Araştırıyor", "Bağlantı kuruyor", "Yanıtı hazırlıyor", "Gözden geçiriyor")

/** Claude-style "thinking" line: animated dots and a rotating verb in warm orange. */
@Composable
private fun TypingIndicator(taskEvents: List<String>) {
    var wordIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(2200); wordIndex = (wordIndex + 1) % ThinkingWords.size } }
    val transition = rememberInfiniteTransition(label = "thinking")
    val phase by transition.animateFloat(0f, 3f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "dots")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            repeat(3) { i ->
                val on = phase.toInt() == i
                Box(Modifier.padding(end = 4.dp).size(5.dp).clip(CircleShape).background(ThinkingOrange.copy(alpha = if (on) 1f else 0.35f)))
            }
            Spacer(Modifier.width(8.dp))
            androidx.compose.animation.Crossfade(targetState = ThinkingWords[wordIndex], label = "word") { word ->
                Text("$word…", color = ThinkingOrange, fontSize = 16.sp)
            }
        }
        taskEvents.takeLast(6).forEach { line -> Text("• $line", color = TextMuted, fontSize = 11.sp, lineHeight = 15.sp) }
    }
}

/** Full-screen voice conversation: listen → think → speak → listen again. */
@Composable
private fun VoiceModeScreen(state: String, rms: Float, caption: String, model: String, screenSharing: Boolean, onTap: () -> Unit, onEnd: () -> Unit, onToggleScreen: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "voice")
    val breathe by transition.animateFloat(0.92f, 1.06f, infiniteRepeatable(tween(if (state == "speaking") 420 else 1300), RepeatMode.Reverse), label = "breathe")
    val glowSpin by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(if (state == "thinking") 1400 else 6000, easing = LinearEasing)), label = "glow")
    val level by animateFloatAsState(if (state == "listening") (rms.coerceIn(0f, 10f) / 10f) else 0f, tween(120), label = "level")
    val scale = when (state) { "listening" -> 0.95f + level * 0.25f; "error", "idle" -> 0.9f; else -> breathe }
    val label = when (state) {
        "listening" -> "Dinliyorum…"
        "thinking" -> "Düşünüyorum…"
        "speaking" -> "Konuşuyor • kesmek için dokun"
        "error" -> "Bir sorun oldu"
        else -> "Hazır"
    }
    Box(Modifier.fillMaxSize().background(ApexCanvas).clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Sesli sohbet", color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Text(model, color = TextMuted, fontSize = 12.sp)
            if (screenSharing) {
                Spacer(Modifier.height(10.dp))
                Surface(color = AccentBlue.copy(alpha = 0.18f), shape = RoundedCornerShape(50)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(AccentBlue))
                        Spacer(Modifier.width(8.dp))
                        Text("Ekranın paylaşılıyor • başka uygulamaya geçip konuşabilirsin", color = TextMain, fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(210.dp).graphicsLayer { scaleX = scale; scaleY = scale }
                    .clip(CircleShape).clickable(onClick = onTap),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = glowSpin }.background(
                    androidx.compose.ui.graphics.Brush.sweepGradient(listOf(Color(0xFFFF2A2A), Color(0xFFB8BEC8), Color(0xFF8A0F0F), Color(0xFFFF2A2A))), CircleShape))
                Box(Modifier.fillMaxSize(0.86f).background(
                    androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color(0xFF1A0A0A), Color(0xFF0A0A0A))), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Image(painter = painterResource(R.drawable.apex_mark), contentDescription = null, modifier = Modifier.fillMaxSize(0.82f).clip(RoundedCornerShape(30.dp)))
                }
            }
            Spacer(Modifier.height(28.dp))
            Text(label, color = if (state == "error") ErrorRed else TextMain, fontSize = 18.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(10.dp))
            Text(caption, color = TextMuted, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center, maxLines = 5,
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp))
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(60.dp).clip(CircleShape).background(if (screenSharing) AccentBlue else CardColor).clickable(onClick = onToggleScreen), contentAlignment = Alignment.Center) {
                    Icon(if (screenSharing) Icons.Default.StopScreenShare else Icons.Default.ScreenShare,
                        contentDescription = if (screenSharing) "Ekran paylaşımını durdur" else "Ekranı paylaş", tint = Color.White, modifier = Modifier.size(26.dp))
                }
                Box(Modifier.size(60.dp).clip(CircleShape).background(CardColor).clickable(onClick = onTap), contentAlignment = Alignment.Center) {
                    Icon(if (state == "speaking") Icons.Default.Stop else Icons.Default.Mic, contentDescription = "Kes / tekrar dinle", tint = TextMain, modifier = Modifier.size(26.dp))
                }
                Box(Modifier.size(60.dp).clip(CircleShape).background(Color(0xFFE5484D)).clickable(onClick = onEnd), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Close, contentDescription = "Sesli sohbeti bitir", tint = Color.White, modifier = Modifier.size(28.dp))
                }
            }
        }
    }
}

/** Light markdown for prose (owner screenshot 2026-11-28 showed raw **bold** and # headings): bold, headings, bullets. */
internal fun proseMarkdown(text: String): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    val lines = text.lines()
    lines.forEachIndexed { i, raw ->
        val heading = Regex("^#{1,6}\\s+").find(raw)
        var line = if (heading != null) raw.substring(heading.range.last + 1) else raw
        line = line.replace(Regex("^(\\s*)[*-]\\s+"), "$1• ")
        val start = length
        var bold = false
        Regex("\\*\\*|__").split(line).forEachIndexed { j, part ->
            if (j > 0) bold = !bold
            if (bold) withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)) { append(part) } else append(part)
        }
        if (heading != null) addStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold), start, length)
        if (i < lines.size - 1) append("\n")
    }
}


/** Thumbnail of a picked photo or video (first frame), or null for other files. */
@Composable
private fun attachmentThumbnail(uri: Uri): androidx.compose.ui.graphics.ImageBitmap? {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, uri) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val cr = context.contentResolver
                val type = cr.getType(uri) ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(uri.toString().substringAfterLast('.').lowercase()).orEmpty()
                when {
                    android.os.Build.VERSION.SDK_INT >= 29 && uri.scheme == "content" && (type.startsWith("image/") || type.startsWith("video/")) ->
                        cr.loadThumbnail(uri, android.util.Size(256, 256), null)
                    type.startsWith("video/") -> android.media.MediaMetadataRetriever().run {
                        try { setDataSource(context, uri); getFrameAtTime(0) } finally { release() }
                    }
                    type.startsWith("image/") -> cr.openInputStream(uri)?.use {
                        android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 })
                    }
                    else -> null
                }?.asImageBitmap()
            }.getOrNull()
        }
    }
    return bmp
}

/** "Burda göster resmi", "Apex'i bu şekilde güncelle", "eklediğim fotoğrafa göre": the message means an earlier attachment. */
fun refersToEarlierAttachment(text: String): Boolean {
    val t = text.lowercase(java.util.Locale("tr"))
    return Regex("(resm|resim|fotoğraf|fotograf|görsel|gorsel|görüntü|ekran ?görüntü|dosya|ekteki|eklediğim|attığım|gönderdiğim|bu şekil|bunun gibi|buna göre|böyle yap|aynısı)").containsMatchIn(t)
}
