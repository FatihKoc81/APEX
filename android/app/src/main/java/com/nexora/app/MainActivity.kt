package com.nexora.app

import android.content.Intent
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

private val Night = Color(0xFF080B14)
private val Panel = Color(0xFF141A29)
private val Cyan = Color(0xFF65E5FF)
private val Violet = Color(0xFF9A7BFF)
private val http = OkHttpClient.Builder()
    .connectTimeout(60, TimeUnit.SECONDS)
    .readTimeout(120, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .callTimeout(150, TimeUnit.SECONDS)
    .build()

/** The device needs (a new) invite code before it can talk to the server. */
class InviteRequired(message: String) : Exception(message)
/** The server rejected the device token (e.g. its device list was reset). */
class TokenRejected : Exception("Cihaz yetkisi geçersiz")

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        setContent { ApexHome() }
    }
    override fun onInit(result: Int) {
        if (result == TextToSpeech.SUCCESS) tts?.language = Locale("tr", "TR")
    }
    fun speak(text: String) {
        if (text.isNotBlank()) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "apex_reply")
    }
    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApexHome() {
    val activity = androidx.compose.ui.platform.LocalContext.current as ComponentActivity
    var command by remember { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("SUNUCU BAĞLANTISI DENETLENİYOR") }
    var menuExpanded by remember { mutableStateOf(false) }
    var addExpanded by remember { mutableStateOf(false) }
    var webSearchEnabled by remember { mutableStateOf(true) }
    var attachmentLabel by remember { mutableStateOf("") }
    var providers by remember { mutableStateOf(mapOf("freellmapi" to false, "openrouter" to false)) }
    var taskId by remember { mutableStateOf("") }
    var chatMessages by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    var voiceEnabled by remember { mutableStateOf(true) }
    var updateDialog by remember { mutableStateOf(false) }
    var updateDownloadUrl by remember { mutableStateOf("") }
    var updateMessage by remember { mutableStateOf("") }

    var inviteDialog by remember { mutableStateOf(false) }
    var inviteInput by remember { mutableStateOf("") }
    var inviteError by remember { mutableStateOf("") }
    val authPrefs = remember { activity.getSharedPreferences("apex_private", Context.MODE_PRIVATE) }

    /**
     * Returns the saved device token, or enrolls with the saved invite code.
     * The invite code is kept on the device so the app can silently re-enroll
     * when the server's device list is reset (Render restarts wipe its disk).
     */
    fun ensureDeviceToken(): String {
        val saved = authPrefs.getString("device_token", null)
        if (!saved.isNullOrBlank()) return saved
        val invite = authPrefs.getString("invite_code", null)
        if (invite.isNullOrBlank()) throw InviteRequired("Davet kodu gerekli")
        val payload = JSONObject().put("inviteCode", invite).put("deviceName", android.os.Build.MODEL).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url(BuildConfig.API_BASE_URL.trimEnd('/') + "/auth/enroll")
            .post(payload).build()
        return http.newCall(request).execute().use { response ->
            val data = try { JSONObject(response.body?.string() ?: "{}") } catch (_: Exception) { JSONObject() }
            if (response.code == 403 || response.code == 400) {
                authPrefs.edit().remove("invite_code").apply()
                throw InviteRequired(data.optString("error", "Davet kodu geçersiz"))
            }
            if (!response.isSuccessful) throw Exception(data.optString("error", "Cihaz kaydı yapılamadı (HTTP ${response.code})"))
            val token = data.getString("token")
            authPrefs.edit().putString("device_token", token).apply()
            token
        }
    }

    /** Runs [block] with a token; on 401 drops the token, re-enrolls once and retries. */
    fun <T> withDeviceToken(block: (String) -> T): T = try {
        block(ensureDeviceToken())
    } catch (e: TokenRejected) {
        authPrefs.edit().remove("device_token").apply()
        block(ensureDeviceToken())
    }

    fun showInviteDialog(message: String) {
        inviteError = if (message == "Davet kodu gerekli") "" else message
        inviteDialog = true
        status = "DAVET KODU GEREKLİ"
    }

    fun checkForUpdates() {
        status = "GÜNCELLEME DENETLENİYOR..."
        Thread {
            try {
                val request = Request.Builder()
                    .url("https://api.github.com/repos/FatihKoc81/APEX/releases/latest")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "APEX-Android")
                    .get().build()
                val release = http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw Exception("Sürüm bilgisi alınamadı (HTTP ${response.code})")
                    JSONObject(response.body?.string() ?: "{}")
                }
                val tag = release.optString("tag_name")
                val buildNumber = Regex("apex-build-(\\d+)").find(tag)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?: throw Exception("Yayın etiketi tanınmadı")
                val currentVersion = activity.packageManager.getPackageInfo(activity.packageName, 0).versionCode
                val assets = release.optJSONArray("assets") ?: JSONArray()
                var apkUrl = ""
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    if (asset.optString("name").endsWith(".apk", true)) {
                        apkUrl = asset.optString("browser_download_url")
                        break
                    }
                }
                if (apkUrl.isBlank()) throw Exception("Yayında APK dosyası bulunamadı")
                activity.runOnUiThread {
                    if (buildNumber + 100 > currentVersion) {
                        updateDownloadUrl = apkUrl
                        updateMessage = "Yeni APEX sürümü hazır. Mevcut sürüm: $currentVersion • Yeni sürüm: ${buildNumber + 100}"
                        updateDialog = true
                        status = "YENİ GÜNCELLEME BULUNDU"
                    } else {
                        status = "APEX GÜNCEL • YENİ SÜRÜM YOK"
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread { status = "GÜNCELLEME DENETLENEMEDİ • ${e.message ?: "Bağlantı hatası"}" }
            }
        }.start()
    }

    fun refreshProviders() {
        Thread {
            try {
                val result = withDeviceToken { deviceToken ->
                    val req = Request.Builder()
                        .url(BuildConfig.API_BASE_URL.trimEnd('/') + "/providers")
                        .header("Authorization", "Bearer " + deviceToken)
                        .get().build()
                    http.newCall(req).execute().use { response ->
                        if (response.code == 401) throw TokenRejected()
                        if (!response.isSuccessful) throw Exception("Sağlayıcı durumu alınamadı: HTTP ${response.code}")
                        JSONArray(response.body?.string() ?: "[]")
                    }
                }
                val state = mutableMapOf("freellmapi" to false, "openrouter" to false)
                val missing = mutableListOf<String>()
                for (i in 0 until result.length()) {
                    val item = result.getJSONObject(i)
                    val provider = item.optString("provider")
                    val configured = item.optBoolean("configured")
                    if (provider in state.keys) state[provider] = configured
                    if (!configured) {
                        val expected = when(provider) { "freellmapi" -> "FREELLMAPI_BASE_URL + FREELLMAPI_API_KEY"; "openrouter" -> "OPENROUTER_API_KEY (yalnızca ücretsiz model)"; else -> provider.uppercase() }
                        missing.add(expected)
                    }
                }
                activity.runOnUiThread {
                    providers = state
                    status = if (state.values.any { it })
                        "SUNUCU BAĞLI • ÜCRETSİZ: " + state.filterValues { it }.keys.joinToString(", ").uppercase()
                    else "SUNUCU BAĞLI • ÜCRETSİZ SAĞLAYICI EKSİK: " + missing.joinToString(", ")
                }
            } catch (e: InviteRequired) {
                activity.runOnUiThread { showInviteDialog(e.message ?: "") }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    status = "SUNUCU BAĞLANTISI HATASI • ${e.message ?: "Bağlantıyı kontrol edin"}"
                }
            }
        }.start()
    }

    fun startTask() {
        if (command.isBlank()) { status = "ÖNCE BİR TALİMAT YAZIN"; return }
        val instruction = command.trim()
        if (isSending) return
        isSending = true
        command = ""
        chatMessages = chatMessages + ("user" to instruction)
        status = "APEX ekibi çalışıyor..."
        Thread {
            try {
                val json = JSONObject().put("instruction", instruction).toString()
                val (deviceToken, id) = withDeviceToken { token ->
                    val req = Request.Builder()
                        .url(BuildConfig.API_BASE_URL.trimEnd('/') + "/tasks")
                        .header("Authorization", "Bearer " + token)
                        .post(json.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
                    http.newCall(req).execute().use { response ->
                        if (response.code == 401) throw TokenRejected()
                        val result = try { JSONObject(response.body?.string() ?: "{}") } catch (_: Exception) { JSONObject() }
                        if (!response.isSuccessful) throw Exception(result.optString("error", "HTTP ${response.code}"))
                        token to result.getString("id")
                    }
                }
                activity.runOnUiThread {
                    taskId = id
                    status = "APEX ekibi çalışıyor..."
                }
                while (true) {
                    Thread.sleep(2500)
                    val poll = Request.Builder()
                        .url(BuildConfig.API_BASE_URL.trimEnd('/') + "/tasks/" + id)
                        .header("Authorization", "Bearer " + deviceToken)
                        .get().build()
                    val task = http.newCall(poll).execute().use { response ->
                        if (!response.isSuccessful) throw Exception("Görev durumu alınamadı: HTTP ${response.code}")
                        JSONObject(response.body?.string() ?: "{}")
                    }
                    val taskStatus = task.optString("status", "running")
                    val transcript = task.optString("result", "")
                    val step = task.optInt("step", 0)
                    val message = when (taskStatus) {
                        "completed" -> "GÖREV TAMAMLANDI • ${step} TUR"
                        "blocked" -> "GÖREV ENGELDE • ${task.optString("error")}"
                        "failed" -> "GÖREV HATASI • ${task.optString("error")}"
                        "paused" -> "GÜVENLİ DURAKLATMA • ${step} TUR KAYDEDİLDİ"
                        "queued" -> "OPENROUTER OTOMATİK DEVAM İÇİN SIRADA • ${step} TUR"
                        "cancelled" -> "GÖREV İPTAL EDİLDİ"
                        else -> "OPENROUTER DEVAM EDİYOR • ${step}. TUR • GEMINI DENETLİYOR"
                    }
                    activity.runOnUiThread {
                        status = message
                        if (taskStatus in listOf("completed", "blocked", "failed")) {
                            val answer = transcript.ifBlank { message }
                            chatMessages = chatMessages + ("assistant" to answer)
                            if (voiceEnabled) (activity as? MainActivity)?.speak(answer.takeLast(3500))
                        }
                    }
                    if (taskStatus in listOf("completed", "blocked", "failed", "paused", "cancelled")) {
                        activity.runOnUiThread { isSending = false }
                        break
                    }
                }
            } catch (e: InviteRequired) {
                activity.runOnUiThread {
                    isSending = false
                    chatMessages = chatMessages + ("assistant" to "Mesaj gönderilemedi: önce davet kodunu girin, sonra tekrar gönderin.")
                    showInviteDialog(e.message ?: "")
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    isSending = false
                    val reason = if (e is TokenRejected) "Cihaz yetkisi geçersiz" else (e.message ?: "Bağlantı hatası")
                    chatMessages = chatMessages + ("assistant" to "Mesaj gönderilemedi: $reason. Tekrar deneyin.")
                    status = "GÖREV GÖNDERİLEMEDİ • $reason"
                }
            }
        }.start()
    }

    LaunchedEffect(Unit) { refreshProviders() }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) attachmentLabel = "Fotoğraf seçildi (henüz sunucuya aktarılmıyor)"
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) attachmentLabel = "Dosya seçildi (henüz sunucuya aktarılmıyor)"
    }
    val cameraCapture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        attachmentLabel = if (bitmap != null) "Kamera görüntüsü alındı (henüz sunucuya aktarılmıyor)" else "Kamera işlemi iptal edildi"
    }
    val speechInput = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            command = listOf(command, spoken).filter { it.isNotBlank() }.joinToString(" ")
            status = "SESLİ TALİMAT METNE DÖNÜŞTÜRÜLDÜ"
        }
    }

    if (inviteDialog) {
        AlertDialog(
            onDismissRequest = { inviteDialog = false },
            title = { Text("APEX davet kodu") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Bu cihazı APEX sunucusuna bağlamak için yöneticinin verdiği davet kodunu girin. Kod bu telefonda saklanır; sunucu sıfırlansa bile yeniden sormaz.")
                    if (inviteError.isNotBlank()) Text(inviteError, color = Color(0xFFFF8A80), fontSize = 13.sp)
                    OutlinedTextField(
                        value = inviteInput, onValueChange = { inviteInput = it },
                        label = { Text("Davet kodu") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = inviteInput.isNotBlank(), onClick = {
                    authPrefs.edit().putString("invite_code", inviteInput.trim()).remove("device_token").apply()
                    inviteInput = ""; inviteError = ""; inviteDialog = false
                    status = "CİHAZ YETKİLENDİRİLİYOR..."
                    refreshProviders()
                }) { Text("BAĞLAN") }
            },
            dismissButton = { TextButton(onClick = { inviteDialog = false }) { Text("İPTAL") } }
        )
    }

    if (updateDialog) {
        AlertDialog(
            onDismissRequest = { updateDialog = false },
            title = { Text("APEX güncellemesi") },
            text = { Text(updateMessage) },
            confirmButton = {
                TextButton(onClick = {
                    updateDialog = false
                    try {
                        val downloadManager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                        val request = DownloadManager.Request(Uri.parse(updateDownloadUrl))
                            .setTitle("APEX güncellemesi")
                            .setDescription("Yeni APEX APK dosyası indiriliyor")
                            .setMimeType("application/vnd.android.package-archive")
                            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            .setAllowedOverMetered(true)
                            .setAllowedOverRoaming(false)
                            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "APEX-update.apk")
                        downloadManager.enqueue(request)
                        status = "APEX APK İNDİRİLİYOR • TAMAMLANINCA BİLDİRİMDEN AÇIN"
                    } catch (e: Exception) {
                        status = "İNDİRME BAŞLATILAMADI • ${e.message ?: "İzin veya bağlantı hatası"}"
                    }
                }) { Text("İNDİR VE KUR") }
            },
            dismissButton = {
                TextButton(onClick = { updateDialog = false }) { Text("DAHA SONRA") }
            }
        )
    }

    MaterialTheme(colorScheme = darkColorScheme(background = Color.Black, surface = Panel, primary = Cyan, secondary = Violet)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(Color.Black).imePadding()
        ) {
            val compact = maxHeight < 700.dp
            Column(
                modifier = Modifier.fillMaxSize()
                    .padding(horizontal = 14.dp).padding(top = 8.dp)
            ) {
                // Minimal top bar from the approved APEX reference.
                Row(
                    Modifier.fillMaxWidth().height(62.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(color = Color(0xFF20232B), shape = RoundedCornerShape(18.dp)) {
                        Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(Icons.Default.Menu, contentDescription = "Menü", tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(color = Color(0xFF20232B), shape = RoundedCornerShape(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = {
                                if (!isSending) {
                                    chatMessages = emptyList()
                                    command = ""
                                    taskId = ""
                                    status = "YENİ SOHBET HAZIR"
                                }
                            }) {
                                Icon(Icons.Default.Edit, contentDescription = "Yeni sohbet", tint = Color.White, modifier = Modifier.size(24.dp))
                            }
                            Box(Modifier.width(1.dp).height(30.dp).background(Color(0xFF454954)))
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "Diğer işlemler", tint = Color.White)
                            }
                        }
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Bağlantıları yenile") },
                            onClick = { menuExpanded = false; refreshProviders() }
                        )
                        DropdownMenuItem(
                            text = { Text("Davet kodunu değiştir") },
                            onClick = { menuExpanded = false; inviteError = ""; inviteDialog = true }
                        )
                        DropdownMenuItem(
                            text = { Text("Güncellemeleri denetle") },
                            onClick = { menuExpanded = false; checkForUpdates() }
                        )
                        DropdownMenuItem(
                            text = { Text("Sesli yanıt: ${if (voiceEnabled) "Açık" else "Kapalı"}") },
                            onClick = { menuExpanded = false; voiceEnabled = !voiceEnabled }
                        )
                        DropdownMenuItem(
                            enabled = false,
                            text = {
                                Column {
                                    Text("APEX EKİBİ", fontWeight = FontWeight.Bold, color = Cyan)
                                    Text("FreeLLMAPI: ${if (providers["freellmapi"] == true) "Hazır" else "Kapalı"}", fontSize = 11.sp)
                                    Text("OpenRouter Free: ${if (providers["openrouter"] == true) "Hazır" else "Kapalı"}", fontSize = 11.sp)
                                    Text(status, fontSize = 10.sp, color = Cyan, maxLines = 2)
                                }
                            },
                            onClick = {}
                        )
                    }
                }

                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (chatMessages.isEmpty()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Image(
                                painter = painterResource(R.drawable.apex_logo),
                                contentDescription = "APEX resmi logosu",
                                modifier = Modifier.size(if (compact) 112.dp else 128.dp)
                            )
                            Spacer(Modifier.height(24.dp))
                            Text(
                                "Aklında ne var?",
                                color = Color(0xFFF5F5F7),
                                fontSize = 25.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                "Fikrini yaz. Birlikte gerçeğe dönüştürelim.",
                                color = Color(0xFF858894),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    } else {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            items(chatMessages) { message ->
                                if (message.first == "user") {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        Surface(
                                            color = Color(0xFF292B31),
                                            shape = RoundedCornerShape(22.dp),
                                            modifier = Modifier.widthIn(max = 310.dp)
                                        ) {
                                            Text(
                                                message.second,
                                                Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                                                color = Color.White,
                                                fontSize = 15.sp,
                                                lineHeight = 23.sp
                                            )
                                        }
                                    }
                                } else {
                                    Column(Modifier.fillMaxWidth().padding(end = 6.dp)) {
                                        Image(
                                            painter = painterResource(R.drawable.apex_logo),
                                            contentDescription = "APEX",
                                            modifier = Modifier.size(38.dp)
                                        )
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            message.second,
                                            color = Color(0xFFE8E9ED),
                                            fontSize = 15.sp,
                                            lineHeight = 24.sp
                                        )
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                            TextButton(onClick = { (activity as? MainActivity)?.speak(message.second) }) {
                                                Icon(Icons.Default.Mic, null, tint = Cyan)
                                                Spacer(Modifier.width(5.dp))
                                                Text("Sesli oku", color = Cyan)
                                            }
                                        }
                                    }
                                }
                            }
                            if (isSending) item {
                                Text(status, color = Cyan, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
                            }
                        }
                    }
                }

                // Rounded composer, matching the approved black APEX chat screen.
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF27282D),
                    shape = RoundedCornerShape(40.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF55565D))
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        IconButton(
                            onClick = { addExpanded = true },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Ekle", tint = Color.White, modifier = Modifier.size(34.dp))
                        }
                        Box(Modifier.weight(1f).padding(vertical = 7.dp)) {
                            if (command.isBlank()) {
                                Text(
                                    "APEX'e mesaj yaz",
                                    color = Color(0xFFB8B9C2),
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            BasicTextField(
                                value = command,
                                onValueChange = { command = it },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp),
                                textStyle = androidx.compose.ui.text.TextStyle(
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                maxLines = 4
                            )
                        }
                        IconButton(
                            onClick = {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Konuşmaya başlayın")
                                }
                                try { speechInput.launch(intent) } catch (_: Exception) { status = "SES TANIMA HİZMETİ BULUNAMADI" }
                            },
                            modifier = Modifier.size(42.dp)
                        ) {
                            Icon(Icons.Default.Mic, contentDescription = "Sesli mesaj", tint = Color.White, modifier = Modifier.size(29.dp))
                        }
                        Surface(
                            color = Color(0xFF315BEA),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.size(44.dp)
                        ) {
                            IconButton(
                                enabled = !isSending,
                                onClick = {
                                    if (command.isNotBlank()) startTask() else voiceEnabled = !voiceEnabled
                                }
                            ) {
                                Text(if (command.isNotBlank()) "↑" else "∿", color = Color.White, fontSize = if (command.isNotBlank()) 32.sp else 29.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

            }

            if (addExpanded) {
                ModalBottomSheet(
                    onDismissRequest = { addExpanded = false },
                    containerColor = Color(0xFF171717),
                    contentColor = Color.White,
                    shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
                    dragHandle = {
                        Box(
                            Modifier.padding(top = 8.dp, bottom = 12.dp)
                                .width(36.dp).height(5.dp)
                                .background(Color(0xFF55565D), RoundedCornerShape(50))
                        )
                    }
                ) {
                    Column(
                        Modifier.fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().height(48.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { addExpanded = false },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Text("×", color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Light)
                            }
                            Spacer(Modifier.weight(1f))
                            Text("Sohbete ekle", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            Spacer(Modifier.width(48.dp))
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val tileModifier = Modifier.weight(1f).height(108.dp)
                            Surface(
                                modifier = tileModifier,
                                color = Color(0xFF222222),
                                shape = RoundedCornerShape(22.dp),
                                onClick = { addExpanded = false; cameraCapture.launch(null) }
                            ) {
                                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Box(Modifier.size(46.dp).background(Color(0xFF3A3A3A), RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Outlined.CameraAlt, contentDescription = null, tint = Color.White, modifier = Modifier.size(25.dp))
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text("Kamera", color = Color.White, fontSize = 16.sp)
                                }
                            }
                            Surface(
                                modifier = tileModifier,
                                color = Color(0xFF222222),
                                shape = RoundedCornerShape(22.dp),
                                onClick = { addExpanded = false; photoPicker.launch("image/*") }
                            ) {
                                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Box(Modifier.size(46.dp).background(Color(0xFF3A3A3A), RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Outlined.Image, contentDescription = null, tint = Color.White, modifier = Modifier.size(25.dp))
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text("Fotoğraflar", color = Color.White, fontSize = 16.sp)
                                }
                            }
                            Surface(
                                modifier = tileModifier,
                                color = Color(0xFF222222),
                                shape = RoundedCornerShape(22.dp),
                                onClick = { addExpanded = false; filePicker.launch(arrayOf("*/*")) }
                            ) {
                                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Box(Modifier.size(46.dp).background(Color(0xFF3A3A3A), RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Outlined.InsertDriveFile, contentDescription = null, tint = Color.White, modifier = Modifier.size(25.dp))
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text("Dosyalar", color = Color.White, fontSize = 16.sp)
                                }
                            }
                        }

                        Surface(
                            modifier = Modifier.fillMaxWidth().height(70.dp),
                            color = Color(0xFF222222),
                            shape = RoundedCornerShape(22.dp),
                            onClick = { attachmentLabel = "Projeye eklenecek proje bulunamadı" }
                        ) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(42.dp).background(Color(0xFF3A3A3A), RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.Inventory2, contentDescription = null, tint = Color.White, modifier = Modifier.size(23.dp))
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                                    Text("Projeye ekle", color = Color.White, fontSize = 18.sp)
                                    Text("Yok", color = Color(0xFFB7B7B7), fontSize = 14.sp)
                                }
                                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = Color.LightGray, modifier = Modifier.size(24.dp))
                            }
                        }

                        Surface(
                            modifier = Modifier.fillMaxWidth().height(60.dp),
                            color = Color(0xFF222222),
                            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
                        ) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(42.dp).background(Color(0xFF3A3A3A), RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.Language, contentDescription = null, tint = Color.White, modifier = Modifier.size(23.dp))
                                }
                                Spacer(Modifier.width(12.dp))
                                Text("Web araması", color = Color.White, fontSize = 18.sp, modifier = Modifier.weight(1f))
                                Switch(
                                    checked = webSearchEnabled,
                                    onCheckedChange = { webSearchEnabled = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = Color(0xFF3478D4),
                                        uncheckedThumbColor = Color.LightGray,
                                        uncheckedTrackColor = Color(0xFF444444)
                                    )
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier.fillMaxWidth().height(60.dp),
                            color = Color(0xFF222222),
                            shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp, topStart = 4.dp, topEnd = 4.dp),
                            onClick = { attachmentLabel = "Bağdaştırıcılar" }
                        ) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(42.dp).background(Color(0xFF3A3A3A), RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.Extension, contentDescription = null, tint = Color.White, modifier = Modifier.size(23.dp))
                                }
                                Spacer(Modifier.width(12.dp))
                                Text("Bağdaştırıcılar", color = Color.White, fontSize = 18.sp, modifier = Modifier.weight(1f))
                                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = Color.LightGray, modifier = Modifier.size(24.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderTile(name: String, role: String, configured: Boolean, accent: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxHeight(), color = Panel, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(if (configured) Color(0xFF48D597) else accent, RoundedCornerShape(50)))
                Spacer(Modifier.width(7.dp))
                Text(name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Spacer(Modifier.height(5.dp))
            Text(role, color = Color.LightGray, fontSize = 9.sp, maxLines = 2)
            Spacer(Modifier.height(4.dp))
            Text(if (configured) "API HAZIR" else "API ANAHTARI EKSİK", color = if (configured) Color(0xFF48D597) else Color.Gray, fontSize = 8.sp, maxLines = 1)
        }
    }
}

@Composable
private fun ProviderPill(name: String, ready: Boolean) {
    Surface(color = if (ready) Color(0x223CCB91) else Color(0x222F3542), shape = RoundedCornerShape(50)) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(5.dp).background(if (ready) Color(0xFF48D597) else Color.Gray, RoundedCornerShape(50)))
            Spacer(Modifier.width(4.dp))
            Text(name, color = if (ready) Color(0xFFB8F3D8) else Color.LightGray, fontSize = 8.sp, maxLines = 1)
        }
    }
}