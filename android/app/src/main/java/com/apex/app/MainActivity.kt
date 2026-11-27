package com.apex.app

import android.Manifest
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

data class ProviderInfo(val id: String, val label: String, val configured: Boolean, val model: String, val healthy: Boolean, val lastError: String)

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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Draw behind the status and navigation bars (ChatGPT-style full-screen canvas);
        // dark style keeps the system bar icons light on the dark background.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent { ApexHome() }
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
    // More parts sent with the same message (a big project as several ZIPs of up to 5 MB each).
    var extraUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    // Task whose PRs wait for the owner's "birleştir" (APEX never merges on its own).
    var pendingMergeTask by remember { mutableStateOf(prefs.getString("pending_merge_task", null)) }
    var webSearchEnabled by remember { mutableStateOf(false) }
    var connectorsOpen by remember { mutableStateOf(false) }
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
    var archive by remember { mutableStateOf(loadArchive(prefs)) }
    var historyOpen by remember { mutableStateOf(false) }
    var videoOpen by remember { mutableStateOf(false) }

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
        if (sending) return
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
                        else -> "✗ $label: ${o.optString("error")}"}
                }
            } catch (e: Exception) { "Test başarısız: ${e.message}" }
            activity.runOnUiThread { providerTestResult = text; providerTestBusy = false; refreshProviders() }
        }.start()
    }

    fun encodeOne(uri: Uri): JSONArray {
        val attachments = JSONArray()
        val resolver = activity.contentResolver
        // Real file name (content:// Uris have ids like "msf:123" as their last segment).
        val displayName = try {
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (_: Exception) { null }
        val fileName = (displayName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "ek-dosya").take(120)
        val mimeType = resolver.getType(uri)?.takeIf { it != "application/octet-stream" }
            ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(fileName.substringAfterLast('.', "").lowercase())
            ?: if (uri.path?.endsWith(".jpg") == true) "image/jpeg" else "application/octet-stream"
        // Before this, non-image files were sent with empty data, so ZIPs never reached the server.
        // Read at most limit + 1 bytes, so an unknown size (-1) can never load a huge file into memory.
        val limit = if (mimeType.startsWith("image/")) 8L * 1024 * 1024 else 5L * 1024 * 1024
        val size = try { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L } catch (_: Exception) { -1L }
        if (size > limit) throw Exception(if (mimeType.startsWith("image/")) "Görsel 8 MB sınırını aşıyor. Daha küçük bir görsel seçin." else "$fileName 5 MB sınırını aşıyor. Projeyi en fazla 4 parça ZIP'e bölüp birlikte gönderin.")
        // Before this, non-image files were sent with empty data, so ZIPs never reached the server.
        // Read at most limit + 1 bytes, so an unknown size (-1) can never load a huge file into memory.
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024); var total = 0L
            while (true) { val n = input.read(buf); if (n < 0) break; total += n; if (total > limit) break; out.write(buf, 0, n) }
            if (total > limit) ByteArray((limit + 1).toInt()) else out.toByteArray()
        } ?: throw Exception("Eklenen dosya okunamadı")
        if (bytes.size > limit) throw Exception(if (mimeType.startsWith("image/")) "Görsel 8 MB sınırını aşıyor. Daha küçük bir görsel seçin." else "$fileName 5 MB sınırını aşıyor. Projeyi en fazla 4 parça ZIP'e bölüp birlikte gönderin.")
        attachments.put(JSONObject().put("name", fileName).put("mimeType", mimeType).put("data", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)))
        return attachments
    }
    fun encodeAttachment(uri: Uri?, extras: List<Uri> = emptyList()): JSONArray {
        val all = JSONArray()
        for (u in listOfNotNull(uri) + extras) { val one = encodeOne(u); for (i in 0 until one.length()) all.put(one.get(i)) }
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
        val token = deviceToken
        sending = true
        taskEvents = listOf("Görev başladı")
        Thread {
            try {
                while (true) {
                    Thread.sleep(2500)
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
                    activity.runOnUiThread { taskEvents = visible.takeLast(10) }
                    if (taskStatus in listOf("completed", "blocked", "failed", "paused", "cancelled")) {
                        val result = task.optString("result").trim()
                        activity.runOnUiThread {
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
                            taskEvents = emptyList(); persist()
                        }
                        break
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    val lost = e is ApiException && e.status == 404
                    if (lost && !instruction.isNullOrBlank() && !restarted) {
                        chatMessages.add(ChatMsg("assistant", "Sunucu yeniden başladığı için görev kaydı silindi. Görevi baştan başlatıyorum.", "görev"))
                        taskEvents = emptyList(); persist(); sending = false
                        mainHandler.post { restartTask(instruction) }
                        return@runOnUiThread
                    }
                    val reason = if (lost) "Sunucu yeniden başladığı için görev kaydı silindi. Emri tekrar gönderin." else e.message
                    chatMessages.add(ChatMsg("assistant", "Görev izlenemedi: $reason", error = true)); taskEvents = emptyList(); persist()
                }
            } finally {
                activity.runOnUiThread { sending = false }
            }
        }.start()
    }

    /** The owner said "birleştir": merge the task's PRs on the server (green checks only). */
    fun mergeTask(id: String, force: Boolean = false) {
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
                activity.runOnUiThread {
                    chatMessages.add(ChatMsg("assistant", text + if (waiting) "\n\nKontroller bitince tekrar “birleştir” yaz; beklemeden yine de birleştirmemi istersen “yap” yaz." else "", "görev"))
                    if (!waiting) { pendingMergeTask = null; prefs.edit().remove("pending_merge_task").apply() }
                    taskEvents = emptyList(); persist()
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    chatMessages.add(ChatMsg("assistant", "Birleştirme yapılamadı: ${e.message}", error = true)); taskEvents = emptyList(); persist()
                }
            } finally {
                activity.runOnUiThread { sending = false }
            }
        }
    }

    /** Long-running agent task (GitHub tools). Triggered with the "/görev " prefix. */
    fun startTask(instruction: String, file: Uri? = null, extras: List<Uri> = emptyList(), restarted: Boolean = false) {
        val token = deviceToken
        sending = true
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
                activity.runOnUiThread { sending = false; pollTask(id, instruction, restarted) }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    chatMessages.add(ChatMsg("assistant", "Görev başlatılamadı: ${e.message}", error = true)); taskEvents = emptyList(); persist()
                    sending = false
                }
            }
        }.start()
    }
    restartTask = { instruction -> startTask(instruction, restarted = true) }

    /**
     * Send a chat message. Guarded by [sending] so a double tap cannot create a
     * duplicate request. On retry the user bubble already exists and is reused.
     */
    fun sendChat(rawText: String, isRetry: Boolean = false) {
        if (sending) return
        val text = rawText.trim()
        val fileToSend = if (isRetry) null else attachmentUri
        val extrasToSend = if (isRetry) emptyList() else extraUris
        if (text.isBlank() && fileToSend == null) { status = "ÖNCE BİR MESAJ YAZIN"; return }
        if (deviceToken.isBlank()) { status = "ÖNCE BU CİHAZI YETKİLENDİRİN"; enrollmentOpen = true; return }
        val message = text.ifBlank { "Eklediğim dosyayı incele." }
        if (!isRetry) {
            chatMessages.add(ChatMsg("user", message, attachment = attachmentLabel))
            command = ""; attachmentUri = null; extraUris = emptyList(); attachmentLabel = ""
        }
        persist()
        val mergeFor = pendingMergeTask
        if (mergeFor != null && fileToSend == null && isForceMergeCommand(message)) { mergeTask(mergeFor, force = true); return }
        if (mergeFor != null && fileToSend == null && isMergeCommand(message)) { mergeTask(mergeFor); return }
        if (message.startsWith("/görev ", ignoreCase = true)) { startTask(message.removePrefix("/görev ").trim(), fileToSend, extrasToSend); return }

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
                        if (stoppedByUser[0]) throw IOException("Canceled")
                        val call = client.newCall(req)
                        chatCall[0] = call
                        reply = call.execute().use { r ->
                            val raw = r.body?.string() ?: "{}"
                            if (!r.isSuccessful) throw readError(r.code, raw)
                            JSONObject(raw)
                        }
                        break
                    } catch (e: SocketTimeoutException) { lastError = e; break }
                    catch (e: IOException) { lastError = e; if (stoppedByUser[0]) break; if (attempt == 0) Thread.sleep(3000) }
                }
                chatCall[0] = null
                if (stoppedByUser[0]) throw IOException("Canceled")
                val result = reply ?: throw (lastError ?: IOException("Bağlantı hatası"))
                val answer = result.optString("reply").trim()
                val label = result.optString("providerLabel").ifBlank { result.optString("provider") }
                // Files APEX produced (PDF is rendered here, ZIP/other files are written as sent).
                val outFiles = materializeFiles(activity, result.optJSONArray("files"))
                activity.runOnUiThread {
                    chatMessages.add(ChatMsg("assistant", answer.ifBlank { "(Boş yanıt)" }, provider = label, files = outFiles))
                    // The server turned the order into an agent task: follow it in this chat.
                    val taskId = result.optString("taskId")
                    if (taskId.isNotBlank()) pollTask(taskId, rawText)
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    chatMessages.add(ChatMsg("assistant", "Hata: ${e.message}", error = true))
                }
            } finally {
                activity.runOnUiThread { sending = false }
            }
        }.start()
    }

    // UI
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        VeeIcon(Color(0xFF2F7BE5))
                        Spacer(Modifier.width(8.dp))
                        Text("APEX", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    }
                },
                actions = {
                    IconButton(onClick = { menuExpanded = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Menü") }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(text = { Text("Yenile") }, onClick = { menuExpanded = false; refreshProviders() })
                        DropdownMenuItem(text = { Text("Çıkış") }, onClick = { activity.finish() })
                    }
                }
            )
        },
        content = { padding ->
            Column(Modifier.padding(padding).fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    // The main chat area
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                        reverseLayout = true,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(chatMessages) { index, msg ->
                            ChatMessage(msg, index == chatMessages.lastIndex)
                        }
                    }
                    // The input area
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                        BasicTextField(
                            value = command,
                            onValueChange = { command = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp, max = 120.dp)
                                .background(Color(0xFF1A1A1A), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .semantics { contentDescription = "Komut girişi" },
                            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 16.sp),
                            maxLines = 5
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Button(onClick = { sendChat(command) }, enabled = command.isNotBlank()) {
                                Text("Gönder")
                            }
                        }
                    }
                }
                // The bottom bar
                Row(Modifier.fillMaxWidth().height(48.dp).background(Color(0xFF2F2F2F)), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Emret",
                        modifier = Modifier.padding(horizontal = 12.dp),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
            }
        }
    )
}
