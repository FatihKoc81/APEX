package com.apex.app

import android.Manifest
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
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
            activity.runOnUiThread {
                if (downloadUrl.isNullOrBlank()) {
                    android.widget.Toast.makeText(activity, "Henüz yayınlanmış güncelleme bulunamadı.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    android.app.AlertDialog.Builder(activity)
                        .setTitle("$appTitle güncellemesi")
                        .setMessage("$releaseName sürümü indirilsin ve kurulsun mu?")
                        .setNegativeButton("Şimdi değil", null)
                        .setPositiveButton("İndir ve kur") { _, _ ->
                            try {
                                if (android.os.Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
                                    val settings = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        android.net.Uri.parse("package:" + activity.packageName))
                                    activity.startActivity(settings)
                                    android.widget.Toast.makeText(activity, "Bu uygulama için APK yükleme iznini açıp tekrar Güncelle'ye dokunun.", android.widget.Toast.LENGTH_LONG).show()
                                } else {
                                    val manager = activity.getSystemService(android.content.Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
                                    val req = android.app.DownloadManager.Request(android.net.Uri.parse(downloadUrl))
                                        .setTitle("$appTitle güncellemesi")
                                        .setDescription("APK indiriliyor")
                                        .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                        .setDestinationInExternalFilesDir(activity, android.os.Environment.DIRECTORY_DOWNLOADS, "$prefix-update.apk")
                                    val downloadId = manager.enqueue(req)
                                    val receiver = object : android.content.BroadcastReceiver() {
                                        override fun onReceive(context: android.content.Context, intent: Intent) {
                                            if (intent.getLongExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, -1L) != downloadId) return
                                            try {
                                                val apkUri = manager.getUriForDownloadedFile(downloadId) ?: throw IllegalStateException("İndirilen APK bulunamadı")
                                                val install = Intent(Intent.ACTION_VIEW).apply {
                                                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                activity.startActivity(install)
                                            } catch (e: Exception) {
                                                android.widget.Toast.makeText(activity, e.message ?: "Kurulum başlatılamadı", android.widget.Toast.LENGTH_LONG).show()
                                            } finally {
                                                try { activity.unregisterReceiver(this) } catch (_: Exception) {}
                                            }
                                        }
                                    }
                                    val filter = android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE)
                                    if (android.os.Build.VERSION.SDK_INT >= 33) activity.registerReceiver(receiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
                                    else @Suppress("DEPRECATION") activity.registerReceiver(receiver, filter)
                                    android.widget.Toast.makeText(activity, "APK indiriliyor. Tamamlanınca kurulum açılacak.", android.widget.Toast.LENGTH_LONG).show()
                                }
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(activity, e.message ?: "Güncelleme başlatılamadı", android.widget.Toast.LENGTH_LONG).show()
                            }
                        }.show()
                }
            }
        } catch (e: Exception) {
            activity.runOnUiThread {
                android.widget.Toast.makeText(activity, e.message ?: "Güncelleme kontrol edilemedi", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }.start()
}

private val Cyan = Color(0xFF65E5FF)
private val Violet = Color(0xFF9A7BFF)
private val Night = Color(0xFF080B14)
private val Panel = Color(0xFF141A29)
private val ErrorRed = Color(0xFFFF8A80)

// Render's free tier can take ~50 s to wake up, and a fallback chain can take
// longer than one provider, so the read timeout is generous.
private val http = OkHttpClient.Builder()
    .connectTimeout(60, TimeUnit.SECONDS)
    .readTimeout(150, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .callTimeout(180, TimeUnit.SECONDS)
    .build()

private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
private fun apiUrl(path: String) = BuildConfig.API_BASE_URL.trimEnd('/') + path

data class ChatMsg(
    val role: String,                // "user" | "assistant"
    val text: String,
    val provider: String = "",
    val attachment: String = "",
    val error: Boolean = false,
)

data class ProviderInfo(val id: String, val label: String, val configured: Boolean, val model: String, val healthy: Boolean, val lastError: String)

/** HTTP error carrying the server's JSON `code`, so the UI can react (e.g. re-enroll on 401). */
class ApiException(val status: Int, val code: String, message: String) : Exception(message)

private fun loadHistory(prefs: android.content.SharedPreferences): List<ChatMsg> = try {
    val arr = JSONArray(prefs.getString("chat_history", "[]") ?: "[]")
    (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        ChatMsg(o.optString("role"), o.optString("text"), o.optString("provider"), o.optString("attachment"), o.optBoolean("error"))
    }.filter { it.role == "user" || it.role == "assistant" }
} catch (_: Exception) { emptyList() }

private fun saveHistory(prefs: android.content.SharedPreferences, messages: List<ChatMsg>) {
    val arr = JSONArray()
    messages.takeLast(200).forEach { m ->
        arr.put(JSONObject().put("role", m.role).put("text", m.text).put("provider", m.provider).put("attachment", m.attachment).put("error", m.error))
    }
    prefs.edit().putString("chat_history", arr.toString()).apply()
}

private fun readError(code: Int, raw: String): ApiException {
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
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
    var modelMenuExpanded by remember { mutableStateOf(false) }
    var addExpanded by remember { mutableStateOf(false) }
    var attachmentLabel by remember { mutableStateOf("") }
    var attachmentUri by remember { mutableStateOf<Uri?>(null) }
    var webSearchEnabled by remember { mutableStateOf(false) }
    var connectorsOpen by remember { mutableStateOf(false) }
    var projectInfoOpen by remember { mutableStateOf(false) }
    var liveVoice by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var speechPreview by remember { mutableStateOf("") }
    var speechRecognizer: SpeechRecognizer? by remember { mutableStateOf(null) }
    val chatMessages = remember { mutableStateListOf<ChatMsg>().apply { addAll(loadHistory(prefs)) } }
    var sending by remember { mutableStateOf(false) }
    var startVoiceCapture: (() -> Unit)? by remember { mutableStateOf<(() -> Unit)?>(null) }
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
                        else -> "✗ $label: ${o.optString("error")}"
                    }
                }
            } catch (e: Exception) { "Test başarısız: ${e.message}" }
            activity.runOnUiThread { providerTestResult = text; providerTestBusy = false; refreshProviders() }
        }.start()
    }

    fun encodeAttachment(uri: Uri?): JSONArray {
        val attachments = JSONArray()
        if (uri == null) return attachments
        val mimeType = activity.contentResolver.getType(uri) ?: if (uri.path?.endsWith(".jpg") == true) "image/jpeg" else "application/octet-stream"
        val fileName = uri.lastPathSegment?.substringAfterLast('/')?.take(120) ?: "ek-dosya"
        if (mimeType.startsWith("image/")) {
            val bytes = activity.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Exception("Eklenen görsel okunamadı")
            if (bytes.size > 8 * 1024 * 1024) throw Exception("Görsel 8 MB sınırını aşıyor. Daha küçük bir görsel seçin.")
            attachments.put(JSONObject().put("name", fileName).put("mimeType", mimeType).put("data", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)))
        } else {
            attachments.put(JSONObject().put("name", fileName).put("mimeType", mimeType).put("data", ""))
        }
        return attachments
    }

    /** Long-running agent task (GitHub tools). Triggered with the "/görev " prefix. */
    fun startTask(instruction: String) {
        val token = deviceToken
        sending = true
        taskEvents = listOf("Görev sunucuya gönderiliyor")
        Thread {
            try {
                val json = JSONObject().put("instruction", instruction).put("attachments", JSONArray()).toString()
                val req = Request.Builder().url(apiUrl("/tasks")).header("Authorization", "Bearer $token").post(json.toRequestBody(JSON_TYPE)).build()
                val id = http.newCall(req).execute().use { r ->
                    val raw = r.body?.string() ?: "{}"
                    if (!r.isSuccessful) throw readError(r.code, raw)
                    JSONObject(raw).getString("id")
                }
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
                            taskEvents = emptyList(); persist()
                        }
                        break
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    chatMessages.add(ChatMsg("assistant", "Görev başlatılamadı: ${e.message}", error = true)); taskEvents = emptyList(); persist()
                }
            } finally {
                activity.runOnUiThread { sending = false }
            }
        }.start()
    }

    /**
     * Send a chat message. Guarded by [sending] so a double tap cannot create a
     * duplicate request. On retry the user bubble already exists and is reused.
     */
    fun sendChat(rawText: String, isRetry: Boolean = false) {
        if (sending) return
        val text = rawText.trim()
        val fileToSend = if (isRetry) null else attachmentUri
        if (text.isBlank() && fileToSend == null) { status = "ÖNCE BİR MESAJ YAZIN"; return }
        if (deviceToken.isBlank()) { status = "ÖNCE BU CİHAZI YETKİLENDİRİN"; enrollmentOpen = true; return }
        val message = text.ifBlank { "Eklediğim dosyayı incele." }
        if (!isRetry) {
            chatMessages.add(ChatMsg("user", message, attachment = attachmentLabel))
            command = ""; attachmentUri = null; attachmentLabel = ""
        }
        persist()
        if (message.startsWith("/görev ", ignoreCase = true)) { startTask(message.removePrefix("/görev ").trim()); return }

        // Conversation context: successful turns only, most recent last.
        val history = chatMessages.filter { !it.error }.takeLast(30)
        val token = deviceToken
        val provider = selectedProvider
        sending = true
        Thread {
            try {
                val messages = JSONArray()
                history.forEach { m -> messages.put(JSONObject().put("role", m.role).put("content", m.text)) }
                val body = JSONObject().put("messages", messages).put("provider", provider).put("attachments", encodeAttachment(fileToSend)).toString()
                var lastError: Exception? = null
                var reply: JSONObject? = null
                // One automatic retry for connection failures (e.g. Render waking up), never for HTTP errors.
                for (attempt in 0..1) {
                    try {
                        val req = Request.Builder().url(apiUrl("/chat")).header("Authorization", "Bearer $token").post(body.toRequestBody(JSON_TYPE)).build()
                        reply = http.newCall(req).execute().use { r ->
                            val raw = r.body?.string() ?: "{}"
                            if (!r.isSuccessful) throw readError(r.code, raw)
                            JSONObject(raw)
                        }
                        break
                    } catch (e: SocketTimeoutException) { lastError = e; break }
                    catch (e: IOException) { lastError = e; if (attempt == 0) Thread.sleep(3000) }
                }
                val result = reply ?: throw (lastError ?: IOException("Bağlantı hatası"))
                val answer = result.optString("reply").trim()
                val label = result.optString("providerLabel").ifBlank { result.optString("provider") }
                activity.runOnUiThread {
                    chatMessages.add(ChatMsg("assistant", answer.ifBlank { "(Boş yanıt)" }, provider = label))
                    status = if (result.optBoolean("fallbackUsed")) "YANIT: $label • YEDEK SAĞLAYICIYA GEÇİLDİ" else "YANIT: $label • ${result.optLong("latencyMs")} ms"
                    persist()
                    if (liveVoice && answer.isNotBlank()) tts.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "apex-live-reply")
                }
            } catch (e: Exception) {
                val friendly = when (e) {
                    is ApiException -> e.message ?: "Sunucu hatası"
                    is SocketTimeoutException -> "Sunucu zamanında yanıt vermedi. Sunucu uyku modundan uyanıyor olabilir; tekrar deneyin."
                    is IOException -> "Sunucuya bağlanılamadı. İnternet bağlantınızı kontrol edip tekrar deneyin."
                    else -> e.message ?: "Beklenmeyen hata"
                }
                activity.runOnUiThread {
                    if (e is ApiException && e.status == 401) handleAuthLoss()
                    chatMessages.add(ChatMsg("assistant", friendly, error = true))
                    status = "YANIT ALINAMADI"
                    persist()
                }
            } finally {
                activity.runOnUiThread { sending = false }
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

    fun newChat() {
        if (sending) return
        command = ""; chatMessages.clear(); taskEvents = emptyList()
        attachmentUri = null; attachmentLabel = ""; status = "YENİ SOHBET"; persist()
    }

    LaunchedEffect(chatMessages.size, sending) {
        val count = chatMessages.size + (if (sending) 1 else 0)
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    LaunchedEffect(deviceToken) {
        if (deviceToken.isNotBlank()) refreshProviders()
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
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { activity.runOnUiThread { if (liveVoice) startVoiceCapture?.invoke() } }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { activity.runOnUiThread { status = "SESLİ YANIT OKUNAMADI" } }
        })
    }
    DisposableEffect(tts) { onDispose { tts.stop(); tts.shutdown() } }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) { attachmentUri = uri; attachmentLabel = "Fotoğraf eklendi" }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { attachmentUri = uri; attachmentLabel = "Dosya eklendi" }
    }
    val cameraCapture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            val output = java.io.ByteArrayOutputStream()
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, output)
            val saved = java.io.File(activity.cacheDir, "apex-camera-${System.currentTimeMillis()}.jpg")
            saved.writeBytes(output.toByteArray())
            attachmentUri = Uri.fromFile(saved)
            attachmentLabel = "Kamera görüntüsü eklendi"
        } else attachmentLabel = ""
    }
    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoiceCapture?.invoke() else { status = "MİKROFON İZNİ GEREKLİ"; listening = false; liveVoice = false }
    }
    DisposableEffect(activity) {
        val recognizer = if (SpeechRecognizer.isRecognitionAvailable(activity)) SpeechRecognizer.createSpeechRecognizer(activity) else null
        speechRecognizer = recognizer
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { listening = true; speechPreview = "Seni dinliyorum…" }
            override fun onBeginningOfSpeech() { listening = true }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                listening = false
                if (liveVoice && error != SpeechRecognizer.ERROR_CLIENT) status = "TEKRAR DİNLEMEYE HAZIR"
                else { liveVoice = false; status = "SESLİ GİRİŞ TAMAMLANAMADI ($error)" }
            }
            override fun onResults(results: Bundle?) {
                listening = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                speechPreview = ""
                if (spoken.isNotBlank()) sendChat(spoken)
                else if (liveVoice) startVoiceCapture?.invoke()
            }
            override fun onPartialResults(partialResults: Bundle?) {
                speechPreview = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        onDispose { recognizer?.destroy(); speechRecognizer = null }
    }
    startVoiceCapture = {
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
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
                }
                try { speechPreview = "Seni dinliyorum…"; recognizer.startListening(intent) }
                catch (_: Exception) { listening = false; liveVoice = false; status = "MİKROFON BAŞLATILAMADI" }
            }
        }
    }

    val selectedLabel = if (selectedProvider == "auto") "Otomatik" else providers.firstOrNull { it.id == selectedProvider }?.label ?: selectedProvider

    MaterialTheme(colorScheme = darkColorScheme(background = Night, surface = Panel, primary = Cyan, secondary = Violet)) {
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
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp).height(54.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box {
                        Surface(
                            onClick = { modelMenuExpanded = true; if (deviceToken.isNotBlank() && providers.isEmpty()) refreshProviders() },
                            color = Color(0xFF20232B), shape = RoundedCornerShape(18.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF343741))
                        ) {
                            Row(Modifier.height(50.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("APEX", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Spacer(Modifier.width(8.dp))
                                Text(selectedLabel, color = Color(0xFFBFC0C5), fontSize = 13.sp, maxLines = 1)
                                Icon(Icons.Default.ArrowDropDown, contentDescription = "Model seç", tint = Color.White)
                            }
                        }
                        DropdownMenu(expanded = modelMenuExpanded, onDismissRequest = { modelMenuExpanded = false }) {
                            DropdownMenuItem(text = { Text("Otomatik (en hızlı çalışan)") }, onClick = {
                                selectedProvider = "auto"; prefs.edit().putString("selected_provider", "auto").apply(); modelMenuExpanded = false
                            })
                            providers.filter { it.configured }.forEach { p ->
                                DropdownMenuItem(text = { Text("${p.label} • ${p.model}" + if (!p.healthy) " (sorunlu)" else "") }, onClick = {
                                    selectedProvider = p.id; prefs.edit().putString("selected_provider", p.id).apply(); modelMenuExpanded = false
                                })
                            }
                            if (providers.none { it.configured }) DropdownMenuItem(text = { Text("Hazır sağlayıcı yok") }, onClick = { modelMenuExpanded = false }, enabled = false)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.background(Color(0xFF20232B), RoundedCornerShape(18.dp))) {
                        IconButton(onClick = { newChat() }, modifier = Modifier.size(width = 52.dp, height = 50.dp)) {
                            Icon(Icons.Default.Edit, contentDescription = "Yeni sohbet", tint = Color.White, modifier = Modifier.size(25.dp))
                        }
                        Box(Modifier.width(1.dp).height(28.dp).background(Color(0xFF41434B)))
                        Box {
                            IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(width = 52.dp, height = 50.dp)) {
                                Icon(Icons.Default.MoreVert, contentDescription = "Diğer seçenekler", tint = Color.White, modifier = Modifier.size(25.dp))
                            }
                            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                DropdownMenuItem(text = { Text("Yeni sohbet") }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menuExpanded = false; newChat() })
                                DropdownMenuItem(text = { Text("Güncellemeleri denetle") }, leadingIcon = { Icon(Icons.Default.SystemUpdate, null) }, onClick = {
                                    menuExpanded = false; checkApkUpdate(activity, "apex-", "APEX")
                                })
                                DropdownMenuItem(text = { Text("Bu cihazı yetkilendir") }, onClick = { menuExpanded = false; enrollmentOpen = true })
                                DropdownMenuItem(text = { Text("Bağlantıları yenile") }, onClick = { menuExpanded = false; if (deviceToken.isBlank()) enrollmentOpen = true else refreshProviders() })
                                DropdownMenuItem(text = { Text("Yapay zekâ sağlayıcıları") }, onClick = { menuExpanded = false; connectorsOpen = true })
                            }
                        }
                    }
                }
                Text(status, color = if (status.contains("HATA") || status.contains("ALINAMADI") || status.contains("GEÇERSİZ") || status.contains("ULAŞILAMIYOR")) ErrorRed else Color(0xFF6E7380),
                    fontSize = 10.sp, letterSpacing = 0.6.sp, maxLines = 1, modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 4.dp))

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (chatMessages.isEmpty() && !sending && taskEvents.isEmpty()) {
                        Column(
                            modifier = Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            Image(painter = painterResource(R.drawable.apex_logo), contentDescription = "APEX Yapay Zeka Üssü", modifier = Modifier.size(124.dp))
                            Text("Aklında ne var?", color = Color(0xFFF4F4F5), fontSize = 25.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.35).sp)
                            Text("Fikrini yaz. Birlikte gerçeğe dönüştürelim.", color = Color(0xFF85858D), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(13.dp)
                        ) {
                            itemsIndexed(chatMessages) { index, msg ->
                                MessageBubble(msg, showRetry = msg.error && index == chatMessages.lastIndex && !sending, onRetry = { retryLast() })
                            }
                            if (sending) item { TypingIndicator(taskEvents) }
                        }
                    }
                }

                if (listening) {
                    val pulse = rememberInfiniteTransition(label = "voice-pulse")
                    val scale by pulse.animateFloat(initialValue = 0.94f, targetValue = 1.08f, animationSpec = infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "voice-scale")
                    Surface(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp), color = Color(0xFF17191E), shape = RoundedCornerShape(24.dp)) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.size((68 * scale).dp).background(Color(0xFF2456D8), RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.GraphicEq, null, tint = Color.White, modifier = Modifier.size(32.dp))
                            }
                            Text("APEX DİNLİYOR", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)
                            Text(speechPreview.ifBlank { "Konuşmaya başlayabilirsin…" }, color = Color.LightGray, fontSize = 13.sp)
                            TextButton(onClick = { speechRecognizer?.cancel(); listening = false; liveVoice = false; speechPreview = "" }) {
                                Icon(Icons.Default.Close, null); Spacer(Modifier.width(6.dp)); Text("Durdur")
                            }
                        }
                    }
                }

                if (attachmentLabel.isNotBlank()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("📎 $attachmentLabel", color = Color.LightGray, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { attachmentUri = null; attachmentLabel = "" }) { Text("Kaldır") }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
                    color = Color(0xFF25262B),
                    shape = RoundedCornerShape(38.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF494B54))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        IconButton(onClick = { addExpanded = true }, modifier = Modifier.size(46.dp).background(Color(0xFF3B3D43), RoundedCornerShape(50))) {
                            Icon(Icons.Default.Add, contentDescription = "Ekle", tint = Color.White, modifier = Modifier.size(29.dp))
                        }
                        Box(Modifier.weight(1f).heightIn(min = 42.dp, max = 118.dp).padding(horizontal = 5.dp, vertical = 7.dp), contentAlignment = Alignment.CenterStart) {
                            if (command.isEmpty()) Text(if (sending) "APEX yanıtlıyor…" else "APEX'e mesaj yaz", color = Color(0xFFBFC0C5), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                            BasicTextField(
                                value = command,
                                onValueChange = { command = it },
                                modifier = Modifier.fillMaxWidth(),
                                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 16.sp, lineHeight = 22.sp),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                                maxLines = 5
                            )
                        }
                        if (sending) {
                            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp, color = Color.White)
                            }
                        } else if (command.isBlank() && attachmentUri == null) {
                            IconButton(onClick = { liveVoice = false; startVoiceCapture?.invoke() }, modifier = Modifier.size(42.dp)) {
                                Icon(Icons.Default.Mic, "Sesli mesaj", tint = Color.White, modifier = Modifier.size(25.dp))
                            }
                            FilledIconButton(
                                onClick = {
                                    if (liveVoice) { liveVoice = false; tts.stop(); status = "CANLI SOHBET DURDURULDU" }
                                    else { liveVoice = true; status = "CANLI SESLİ SOHBET BAŞLATILDI"; startVoiceCapture?.invoke() }
                                },
                                modifier = Modifier.size(46.dp),
                                shape = RoundedCornerShape(50),
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFF315FEA), contentColor = Color.White)
                            ) {
                                Icon(if (liveVoice) Icons.Default.Stop else Icons.Default.GraphicEq,
                                    contentDescription = if (liveVoice) "Canlı sohbeti durdur" else "Canlı sohbet", modifier = Modifier.size(25.dp))
                            }
                        } else {
                            FilledIconButton(
                                onClick = { sendChat(command) },
                                modifier = Modifier.size(44.dp),
                                shape = RoundedCornerShape(50),
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = Color.Black)
                            ) { Icon(Icons.Default.Send, contentDescription = "Gönder") }
                        }
                    }
                }
            }
        }
        if (addExpanded) {
            ModalBottomSheet(onDismissRequest = { addExpanded = false }, containerColor = Color(0xFF1B1B1D), contentColor = Color.White) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(36.dp))
                        Text("Sohbete ekle", modifier = Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = { addExpanded = false }) { Text("×", fontSize = 26.sp, color = Color.White) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf("Kamera", "Fotoğraflar", "Dosyalar").forEachIndexed { index, title ->
                            val icon = when (index) { 0 -> Icons.Default.CameraAlt; 1 -> Icons.Default.Image; else -> Icons.Default.Description }
                            Surface(onClick = {
                                addExpanded = false
                                when (index) { 0 -> cameraCapture.launch(null); 1 -> photoPicker.launch("image/*"); else -> filePicker.launch(arrayOf("*/*")) }
                            }, modifier = Modifier.weight(1f).height(112.dp), color = Color(0xFF252527), shape = RoundedCornerShape(20.dp)) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Surface(color = Color(0xFF3A3A3C), shape = RoundedCornerShape(50), modifier = Modifier.size(48.dp)) {
                                        Box(contentAlignment = Alignment.Center) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(25.dp)) }
                                    }
                                    Spacer(Modifier.height(8.dp)); Text(title, fontSize = 14.sp)
                                }
                            }
                        }
                    }
                    Surface(onClick = { addExpanded = false; projectInfoOpen = true }, modifier = Modifier.fillMaxWidth(), color = Color(0xFF252527), shape = RoundedCornerShape(18.dp)) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Extension, null, tint = Color.White, modifier = Modifier.size(28.dp)); Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) { Text("Projeye ekle", fontSize = 17.sp); Text("Henüz bağlı proje yok", color = Color.Gray, fontSize = 12.sp) }
                            Text("›", color = Color.Gray, fontSize = 26.sp)
                        }
                    }
                    Surface(Modifier.fillMaxWidth(), color = Color(0xFF252527), shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 4.dp, bottomEnd = 4.dp)) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Public, null, tint = Color.White, modifier = Modifier.size(27.dp)); Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) { Text("Web araması", fontSize = 17.sp); Text("Yakında • henüz sunucuda etkin değil", color = Color.Gray, fontSize = 12.sp) }
                            Switch(checked = webSearchEnabled, onCheckedChange = { webSearchEnabled = it }, enabled = false)
                        }
                    }
                    Surface(onClick = { addExpanded = false; connectorsOpen = true }, modifier = Modifier.fillMaxWidth(), color = Color(0xFF252527), shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp, topStart = 4.dp, topEnd = 4.dp)) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Extension, null, tint = Color.White, modifier = Modifier.size(27.dp)); Spacer(Modifier.width(14.dp))
                            Text("Yapay zekâ sağlayıcıları", modifier = Modifier.weight(1f), fontSize = 17.sp); Text("›", color = Color.Gray, fontSize = 26.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMsg, showRetry: Boolean, onRetry: () -> Unit) {
    val isUser = msg.role == "user"
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (isUser) Alignment.End else Alignment.Start) {
        Surface(
            modifier = Modifier.widthIn(max = if (isUser) 320.dp else 640.dp),
            color = when { isUser -> Color(0xFF25272B); msg.error -> Color(0xFF2A1A1A); else -> Color.Transparent },
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(Modifier.padding(horizontal = if (isUser || msg.error) 15.dp else 2.dp, vertical = 10.dp)) {
                SelectionContainer {
                    Text(if (msg.error) "⚠ ${msg.text}" else msg.text, color = if (msg.error) ErrorRed else Color.White, fontSize = 15.sp, lineHeight = 22.sp)
                }
                if (msg.attachment.isNotBlank()) Text("📎 ${msg.attachment}", color = Color.Gray, fontSize = 12.sp)
            }
        }
        if (!isUser && !msg.error && msg.provider.isNotBlank()) Text(msg.provider, color = Color(0xFF5C6270), fontSize = 10.sp, modifier = Modifier.padding(start = 2.dp))
        if (showRetry) TextButton(onClick = onRetry) { Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Tekrar dene") }
    }
}

@Composable
private fun TypingIndicator(taskEvents: List<String>) {
    val transition = rememberInfiniteTransition(label = "typing")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            repeat(3) { i ->
                val alpha by transition.animateFloat(
                    initialValue = 0.25f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(600, delayMillis = i * 180), RepeatMode.Reverse), label = "dot$i"
                )
                Box(Modifier.size(8.dp).background(Cyan.copy(alpha = alpha), RoundedCornerShape(50)))
            }
            Spacer(Modifier.width(6.dp))
            Text("APEX yanıt hazırlıyor…", color = Color(0xFF9EA9BC), fontSize = 12.sp)
        }
        taskEvents.takeLast(6).forEach { line -> Text("• $line", color = Color(0xFF7E8798), fontSize = 11.sp, lineHeight = 15.sp) }
    }
}
