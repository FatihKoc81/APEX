package com.nexora.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.*
import androidx.compose.runtime.DisposableEffect
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject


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
    var command by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("SUNUCU BAĞLANTISI DENETLENİYOR") }
    var menuExpanded by remember { mutableStateOf(false) }
    var addExpanded by remember { mutableStateOf(false) }
    var attachmentLabel by remember { mutableStateOf("") }
    var attachmentUri by remember { mutableStateOf<Uri?>(null) }
    var webSearchEnabled by remember { mutableStateOf(true) }
    var connectorsOpen by remember { mutableStateOf(false) }
    var projectInfoOpen by remember { mutableStateOf(false) }
    var liveVoice by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var speechPreview by remember { mutableStateOf("") }
    var speechRecognizer: SpeechRecognizer? by remember { mutableStateOf(null) }
    val chatMessages = remember { mutableStateListOf<Pair<String, String>>() }
    var startVoiceCapture: (() -> Unit)? by remember { mutableStateOf<(() -> Unit)?>(null) }
    val tts = remember { TextToSpeech(activity, null) }
    var providers by remember { mutableStateOf(mapOf("openai" to false, "gemini" to false)) }
    var taskId by remember { mutableStateOf("") }
    var taskEvents by remember { mutableStateOf(listOf<String>()) }
    val prefs = remember { activity.getSharedPreferences("apex_device_auth", android.content.Context.MODE_PRIVATE) }
    var deviceToken by remember { mutableStateOf(prefs.getString("device_token", "") ?: "") }
    var inviteCode by remember { mutableStateOf("") }
    var enrollmentOpen by remember { mutableStateOf(false) }
    var enrollmentBusy by remember { mutableStateOf(false) }

    fun enrollThisDevice() {
        if (inviteCode.isBlank()) { status = "DAVET KODU GEREKLİ"; return }
        enrollmentBusy = true
        Thread {
            try {
                val payload = JSONObject().put("inviteCode", inviteCode.trim()).put("deviceName", android.os.Build.MODEL ?: "Android cihaz").toString()
                val body = payload.toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url(BuildConfig.API_BASE_URL.trimEnd('/') + "/auth/enroll").post(body).build()
                val result = http.newCall(req).execute().use { response ->
                    val raw = response.body?.string() ?: "{}"
                    if (!response.isSuccessful) throw Exception(JSONObject(raw).optString("error", "HTTP ${response.code}"))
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
        Thread {
            try {
                val req = Request.Builder()
                    .url(BuildConfig.API_BASE_URL.trimEnd('/') + "/providers")
                    .header("Authorization", "Bearer " + deviceToken).get().build()
                val result = http.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) throw Exception("Sağlayıcı durumu alınamadı: HTTP ${response.code}")
                    JSONArray(response.body?.string() ?: "[]")
                }
                val state = mutableMapOf("openai" to false, "gemini" to false)
                val missing = mutableListOf<String>()
                for (i in 0 until result.length()) {
                    val item = result.getJSONObject(i)
                    val provider = item.optString("provider")
                    val configured = item.optBoolean("configured")
                    if (provider in state.keys) state[provider] = configured
                    if (!configured) {
                        val expected = if (provider == "openai") "OPENAI_API_KEY" else "GEMINI_API_KEY"
                        missing.add(expected)
                    }
                }
                activity.runOnUiThread {
                    providers = state
                    status = if (state["openai"] == true && state["gemini"] == true)
                        "SUNUCU BAĞLI • GPT VE GEMINI HAZIR"
                    else "SUNUCU BAĞLI • EKSİK: " + missing.joinToString(", ")
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    status = "SUNUCU BAĞLANTISI HATASI • ${e.message ?: "Bağlantıyı kontrol edin"}"
                }
            }
        }.start()
    }

    fun startTask(voiceInstruction: String? = null) {
        val instruction = (voiceInstruction ?: command).trim()
        val fileToSend = attachmentUri
        if (instruction.isBlank() && fileToSend == null) { status = "ÖNCE BİR TALİMAT YAZIN"; return }
        if (deviceToken.isBlank()) { status = "ÖNCE BU CİHAZI YETKİLENDİRİN"; enrollmentOpen = true; return }
        taskEvents = listOf("Emir alındı • sunucuya gönderiliyor")
        status = "EMİR SUNUCUYA GÖNDERİLİYOR..."
        Thread {
            try {
                val json = JSONObject().put("instruction", instruction).toString()
                val body = json.toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url(BuildConfig.API_BASE_URL.trimEnd('/') + "/tasks")
                    .header("Authorization", "Bearer " + deviceToken).post(body).build()
                val id = http.newCall(req).execute().use { response ->
                    val result = JSONObject(response.body?.string() ?: "{}")
                    if (!response.isSuccessful) throw Exception(result.optString("error", "HTTP ${response.code}"))
                    result.getString("id")
                }
                activity.runOnUiThread {
                    taskId = id
                    status = "EMİR GPT'YE İLETİLDİ • OTOMATİK DEVAM BAŞLADI"
                }
                while (true) {
                    Thread.sleep(2500)
                    val poll = Request.Builder()
                        .url(BuildConfig.API_BASE_URL.trimEnd('/') + "/tasks/" + id)
                        .header("Authorization", "Bearer " + deviceToken).get().build()
                    val task = http.newCall(poll).execute().use { response ->
                        if (!response.isSuccessful) throw Exception("Görev durumu alınamadı: HTTP ${response.code}")
                        JSONObject(response.body?.string() ?: "{}")
                    }
                    val taskStatus = task.optString("status", "running")
                    val step = task.optInt("step", 0)
                    val eventsJson = task.optJSONArray("events") ?: JSONArray()
                    val visibleEvents = mutableListOf<String>()
                    for (eventIndex in 0 until eventsJson.length()) {
                        val ev = eventsJson.optJSONObject(eventIndex) ?: continue
                        val stage = ev.optString("stage", "agent").uppercase()
                        val provider = ev.optString("provider", "")
                        val detail = ev.optString("detail", "")
                        visibleEvents.add(listOf(stage, provider, detail).filter { it.isNotBlank() }.joinToString(" • "))
                    }
                    if (taskStatus == "completed") {
                        val answerText = task.optString("result", "").trim()
                        if (answerText.isNotBlank()) {
                            visibleEvents.add(answerText.takeLast(5000))
                            activity.runOnUiThread {
                                chatMessages.add("assistant" to answerText)
                                if (liveVoice) tts.speak(answerText, TextToSpeech.QUEUE_FLUSH, null, "apex-live-reply")
                            }
                        }
                    }
                    val message = when (taskStatus) {
                        "completed" -> "GÖREV TAMAMLANDI • ${step} TUR"
                        "blocked" -> "GÖREV ENGELDE • ${task.optString("error")}"
                        "failed" -> "GÖREV HATASI • ${task.optString("error")}"
                        "paused" -> "GÜVENLİ DURAKLATMA • ${step} TUR KAYDEDİLDİ"
                        "queued" -> "GPT OTOMATİK DEVAM İÇİN SIRADA • ${step} TUR"
                        "cancelled" -> "GÖREV İPTAL EDİLDİ"
                        else -> "GPT DEVAM EDİYOR • ${step}. TUR • GEMINI DENETLİYOR"
                    }
                    activity.runOnUiThread {
                        status = message
                        taskEvents = visibleEvents.takeLast(12).ifEmpty { listOf("Görev sırada • ilk ajan yanıtı bekleniyor") }
                    }
                    if (taskStatus in listOf("completed", "blocked", "failed", "paused", "cancelled")) break
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    status = "GÖREV GÖNDERİLEMEDİ • ${e.message ?: "Bağlantı hatası"}"
                }
            }
        }.start()
    }

    LaunchedEffect(deviceToken) {
        if (deviceToken.isNotBlank()) refreshProviders()
        else Thread {
            try {
                val req = Request.Builder().url(BuildConfig.API_BASE_URL.trimEnd('/') + "/auth/status").get().build()
                val result = http.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) throw Exception("HTTP ${response.code}")
                    JSONObject(response.body?.string() ?: "{}")
                }
                activity.runOnUiThread {
                    status = if (result.optBoolean("enrollmentConfigured")) "BU CİHAZ HENÜZ YETKİLENDİRİLMEDİ • DAVET KODU GEREKLİ"
                    else "SUNUCUDA DAVET KODU TANIMLI DEĞİL • YÖNETİCİ AYARI GEREKLİ"
                    if (!result.optBoolean("enrollmentConfigured")) enrollmentOpen = false
                }
            } catch (_: Exception) {
                activity.runOnUiThread { status = "YETKİ SUNUCUSUNA ULAŞILAMIYOR" }
            }
        }.start()
    }
    LaunchedEffect(tts) {
        tts.language = Locale("tr", "TR")
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                activity.runOnUiThread { if (liveVoice) startVoiceCapture?.invoke() }
            }
            override fun onError(utteranceId: String?) {
                activity.runOnUiThread { status = "SESLİ YANIT OKUNAMADI" }
            }
        })
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) { attachmentUri = uri; attachmentLabel = "Fotoğraf eklendi • gönderilmeye hazır" }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { attachmentUri = uri; attachmentLabel = "Dosya eklendi • gönderilmeye hazır" }
    }
    val cameraCapture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            val output = java.io.ByteArrayOutputStream()
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, output)
            val saved = java.io.File(activity.cacheDir, "apex-camera-${System.currentTimeMillis()}.jpg")
            saved.writeBytes(output.toByteArray())
            attachmentUri = Uri.fromFile(saved)
            attachmentLabel = "Kamera görüntüsü eklendi • gönderilmeye hazır"
        } else attachmentLabel = "Kamera işlemi iptal edildi"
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
            override fun onRmsChanged(rmsdB: Float) { }
            override fun onBufferReceived(buffer: ByteArray?) { }
            override fun onEndOfSpeech() { }
            override fun onError(error: Int) {
                listening = false
                if (liveVoice && error != SpeechRecognizer.ERROR_CLIENT) status = "TEKRAR DİNLEMEYE HAZIR"
                else { liveVoice = false; status = "SESLİ GİRİŞ TAMAMLANAMADI ($error)" }
            }
            override fun onResults(results: Bundle?) {
                listening = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                speechPreview = ""
                if (spoken.isNotBlank()) {
                    chatMessages.add("user" to spoken)
                    status = if (liveVoice) "CANLI SOHBET • YANIT HAZIRLANIYOR" else "SESLİ MESAJ GÖNDERİLİYOR"
                    startTask(spoken)
                } else if (liveVoice) startVoiceCapture?.invoke()
            }
            override fun onPartialResults(partialResults: Bundle?) {
                speechPreview = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            }
            override fun onEvent(eventType: Int, params: Bundle?) { }
        })
        onDispose { recognizer?.destroy(); speechRecognizer = null }
    }
    startVoiceCapture = {
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            val recognizer = speechRecognizer
            if (recognizer == null) {
                status = "BU CİHAZDA SES TANIMA HİZMETİ BULUNAMADI"
                liveVoice = false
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
            AlertDialog(onDismissRequest = { connectorsOpen = false }, title = { Text("Bağdaştırıcılar") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Bağlı sağlayıcılar", color = Color.White)
                    Text("OpenAI / GPT: ${if (providers["openai"] == true) "Bağlı" else "Kontrol gerekli"}", color = Color.LightGray)
                    Text("Gemini: ${if (providers["gemini"] == true) "Bağlı" else "Kontrol gerekli"}", color = Color.LightGray)
                    Text("Diğer servisler sunucu tarafında yapılandırılır.", color = Color.Gray, fontSize = 12.sp)
                } }, confirmButton = { TextButton(onClick = { connectorsOpen = false }) { Text("Kapat") } })
        }
        if (projectInfoOpen) {
            AlertDialog(onDismissRequest = { projectInfoOpen = false }, title = { Text("Projeye ekle") },
                text = { Text("Henüz bu sohbete bağlı bir proje yok. Proje alanı hazır olduğunda buradan seçilebilecek.") },
                confirmButton = { TextButton(onClick = { projectInfoOpen = false }) { Text("Tamam") } })
        }
        BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF101A31), Color(0xFF0B1121), Color(0xFF080D19))))) {
            val compact = maxHeight < 700.dp
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(15.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().height(72.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.apex_logo),
                            contentDescription = "APEX logosu",
                            modifier = Modifier.size(62.dp)
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("APEX", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp)
                            Text("MULTI-INTELLIGENCE", color = Cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.1.sp)
                        }
                        Surface(color = Color(0xFF123F55), shape = RoundedCornerShape(30.dp)) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).background(Color(0xFF55E8FF), RoundedCornerShape(50)))
                                Spacer(Modifier.width(7.dp))
                                Text("ONLINE", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Box {
                            IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.Menu, "Menü", tint = Color.White, modifier = Modifier.size(29.dp))
                            }
                            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                DropdownMenuItem(text = { Text("Yeni sohbet") }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = {
                                    menuExpanded = false; command = ""; chatMessages.clear(); taskEvents = emptyList(); taskId = ""; attachmentUri = null; attachmentLabel = ""; status = "YENİ SOHBET"
                                })
                                DropdownMenuItem(text = { Text("Güncellemeleri denetle") }, leadingIcon = { Icon(Icons.Default.SystemUpdate, null) }, onClick = {
                                    menuExpanded = false; checkApkUpdate(activity, "apex-", "APEX")
                                })
                                DropdownMenuItem(text = { Text("Bu cihazı yetkilendir") }, onClick = { menuExpanded = false; enrollmentOpen = true })
                                DropdownMenuItem(text = { Text("Bağlantıları yenile") }, onClick = { menuExpanded = false; if (deviceToken.isBlank()) enrollmentOpen = true else refreshProviders() })
                                DropdownMenuItem(text = { Text("Bağdaştırıcılar") }, onClick = { menuExpanded = false; connectorsOpen = true })
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("APEX EKİBİ", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
                        Text(status, color = Cyan, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf("GPT", "Gemini", "Router", "Kimi", "DeepSeek").forEach { provider ->
                            Surface(color = Color(0xFF141F33), shape = RoundedCornerShape(20.dp)) {
                                Row(Modifier.padding(horizontal = 9.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(7.dp).background(
                                        if ((provider == "GPT" && providers["openai"] == true) || (provider == "Gemini" && providers["gemini"] == true)) Color(0xFF48D597) else Color(0xFF7E8796),
                                        RoundedCornerShape(50)
                                    ))
                                    Spacer(Modifier.width(6.dp))
                                    Text(provider, color = Color(0xFFD7DCE6), fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp)
                ) {
                    if (chatMessages.isEmpty() && taskEvents.isEmpty()) {
                        Column(
                            modifier = Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            // Compact centered welcome mark; keep the launcher icon separate.
                            Image(
                                painter = painterResource(R.drawable.apex_logo),
                                contentDescription = "APEX Yapay Zeka Üssü",
                                modifier = Modifier.size(124.dp)
                            )
                            Text(
                                "Aklında ne var?",
                                color = Color(0xFFF1F3F5),
                                fontSize = 25.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = (-0.35).sp
                            )
                            Text(
                                "Fikrini yaz. Birlikte gerçeğe dönüştürelim.",
                                color = Color(0xFF858B96),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Normal
                            )
                        }
                    }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    if (taskId.isNotBlank()) {
                        Text("AKTİF GÖREV  •  ${taskId.take(8)}", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    }
                    chatMessages.forEach { (role, message) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (role == "user") Arrangement.End else Arrangement.Start) {
                            Surface(
                                modifier = Modifier.widthIn(max = 320.dp),
                                color = if (role == "user") Color(0xFF25272B) else Color.Transparent,
                                shape = RoundedCornerShape(20.dp)
                            ) {
                                Text(message, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp,
                                    modifier = Modifier.padding(horizontal = if (role == "user") 15.dp else 2.dp, vertical = 10.dp))
                            }
                        }
                    }
                    if (taskEvents.isNotEmpty()) {
                        Text("CANLI AJAN AKIŞI", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        taskEvents.takeLast(10).forEachIndexed { index, line ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                Box(Modifier.padding(top = 4.dp).size(7.dp).background(if (index == taskEvents.lastIndex) Cyan else Color(0xFF536078), RoundedCornerShape(50)))
                                Text(line, color = if (index == taskEvents.lastIndex) Color.White else Color(0xFF9EA9BC), fontSize = 11.sp, lineHeight = 16.sp)
                            }
                        }
                    }
                    }
                }
                if (listening) {
                    val pulse = rememberInfiniteTransition(label = "voice-pulse")
                    val scale by pulse.animateFloat(initialValue = 0.94f, targetValue = 1.08f, animationSpec = infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "voice-scale")
                    Surface(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), color = Color(0xFF17191E), shape = RoundedCornerShape(24.dp)) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size((78 * scale).dp).background(Color(0xFF2456D8), RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.GraphicEq, null, tint = Color.White, modifier = Modifier.size(34.dp))
                            }
                            Text("APEX DİNLİYOR", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)
                            Text(speechPreview.ifBlank { "Konuşmaya başlayabilirsin…" }, color = Color.LightGray, fontSize = 13.sp)
                            TextButton(onClick = { speechRecognizer?.cancel(); listening = false; liveVoice = false; speechPreview = "" }) {
                                Icon(Icons.Default.Close, null); Spacer(Modifier.width(6.dp)); Text("Durdur")
                            }
                        }
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding(),
                    color = Color(0xFF0B1121),
                    shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        color = Color(0xFF141C2E),
                        shape = RoundedCornerShape(30.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF1D2A43))
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 7.dp, end = 7.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            IconButton(onClick = { addExpanded = true }, modifier = Modifier.size(42.dp)) {
                                Icon(Icons.Default.Add, contentDescription = "Ekle", tint = Color.White, modifier = Modifier.size(29.dp))
                            }
                            Box(Modifier.weight(1f).heightIn(min = 38.dp, max = 118.dp).padding(vertical = 7.dp), contentAlignment = Alignment.CenterStart) {
                                if (command.isEmpty()) Text("APEX'e mesaj yaz", color = Color(0xFFBFC0C5), fontSize = 16.sp)
                                BasicTextField(
                                    value = command,
                                    onValueChange = { command = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 16.sp, lineHeight = 22.sp),
                                    maxLines = 5
                                )
                            }
                            if (command.isBlank() && attachmentUri == null) {
                                IconButton(onClick = { liveVoice = false; startVoiceCapture?.invoke() }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Default.Mic, "Sesli mesaj", tint = Color.White, modifier = Modifier.size(25.dp))
                                }
                                FilledIconButton(
                                    onClick = {
                                        if (liveVoice) { liveVoice = false; tts.stop(); status = "CANLI SOHBET DURDURULDU" }
                                        else { liveVoice = true; status = "CANLI SESLİ SOHBET BAŞLATILDI"; startVoiceCapture?.invoke() }
                                    },
                                    modifier = Modifier.size(42.dp),
                                    shape = RoundedCornerShape(50),
                                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFF315FEA), contentColor = Color.White)
                                ) {
                                    Icon(if (liveVoice) Icons.Default.Stop else Icons.Default.GraphicEq,
                                        contentDescription = if (liveVoice) "Canlı sohbeti durdur" else "Canlı sohbet", modifier = Modifier.size(24.dp))
                                }
                            } else {
                                FilledIconButton(
                                    onClick = {
                                        val message = command.ifBlank { "Eklediğim dosyayı incele." }
                                        chatMessages.add("user" to (message + if (attachmentLabel.isNotBlank()) "\n📎 " + attachmentLabel else ""))
                                        startTask(message)
                                        command = ""
                                        attachmentUri = null
                                        attachmentLabel = ""
                                    },
                                    modifier = Modifier.size(40.dp),
                                    shape = RoundedCornerShape(50),
                                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = Color.Black)
                                ) { Icon(Icons.Default.Send, contentDescription = "Gönder") }
                            }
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
                        Text("Sohbete ekle", modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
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
                            Text("Web araması", modifier = Modifier.weight(1f), fontSize = 17.sp)
                            Switch(checked = webSearchEnabled, onCheckedChange = { webSearchEnabled = it })
                        }
                    }
                    Surface(onClick = { addExpanded = false; connectorsOpen = true }, modifier = Modifier.fillMaxWidth(), color = Color(0xFF252527), shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp, topStart = 4.dp, topEnd = 4.dp)) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Extension, null, tint = Color.White, modifier = Modifier.size(27.dp)); Spacer(Modifier.width(14.dp))
                            Text("Bağdaştırıcılar", modifier = Modifier.weight(1f), fontSize = 17.sp); Text("›", color = Color.Gray, fontSize = 26.sp)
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
