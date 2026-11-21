package com.apexstudio.app

import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private val http = OkHttpClient()
private val Bg = Color(0xFF070B14)
private val Panel = Color(0xFF121B2C)
private val Panel2 = Color(0xFF18243A)
private val Cyan = Color(0xFF65E8FF)
private val Muted = Color(0xFF9BAAC0)

private fun checkApkUpdate(activity: ComponentActivity) {
    Thread {
        try {
            val request = Request.Builder()
                .url("https://api.github.com/repos/FatihKoc81/APEX/releases?per_page=30")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "APEX-STUDIO-Updater").get().build()
            val releases = http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("Güncelleme sunucusu HTTP ${response.code}")
                JSONArray(response.body?.string() ?: "[]")
            }
            var url: String? = null
            var version = ""
            for (i in 0 until releases.length()) {
                val release = releases.getJSONObject(i)
                if (!release.optString("tag_name").startsWith("studio-")) continue
                val assets = release.optJSONArray("assets") ?: JSONArray()
                for (j in 0 until assets.length()) {
                    val asset = assets.getJSONObject(j)
                    if (asset.optString("name").endsWith(".apk", true)) {
                        url = asset.optString("browser_download_url")
                        version = release.optString("name", release.optString("tag_name"))
                        break
                    }
                }
                if (url != null) break
            }
            activity.runOnUiThread {
                if (url.isNullOrBlank()) {
                    android.widget.Toast.makeText(activity, "Yeni sürüm bulunamadı.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    android.app.AlertDialog.Builder(activity).setTitle("APEX STUDIO güncellemesi")
                        .setMessage("$version indirilsin ve kurulsun?")
                        .setNegativeButton("Vazgeç", null)
                        .setPositiveButton("İndir ve kur") { _, _ ->
                            try {
                                if (android.os.Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
                                    activity.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        android.net.Uri.parse("package:" + activity.packageName)))
                                    android.widget.Toast.makeText(activity, "APK yükleme iznini açın, ardından tekrar deneyin.", android.widget.Toast.LENGTH_LONG).show()
                                } else {
                                    val manager = activity.getSystemService(android.content.Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
                                    val req = android.app.DownloadManager.Request(android.net.Uri.parse(url))
                                        .setTitle("APEX STUDIO güncellemesi")
                                        .setDescription("Güncelleme indiriliyor")
                                        .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                        .setDestinationInExternalFilesDir(activity, android.os.Environment.DIRECTORY_DOWNLOADS, "apex-studio-update.apk")
                                    val id = manager.enqueue(req)
                                    val receiver = object : android.content.BroadcastReceiver() {
                                        override fun onReceive(context: android.content.Context, intent: Intent) {
                                            if (intent.getLongExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, -1) != id) return
                                            try {
                                                val uri = manager.getUriForDownloadedFile(id) ?: error("APK bulunamadı")
                                                activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
                                                    setDataAndType(uri, "application/vnd.android.package-archive")
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                })
                                            } catch (e: Exception) {
                                                android.widget.Toast.makeText(activity, e.message ?: "Kurulum açılamadı", android.widget.Toast.LENGTH_LONG).show()
                                            } finally { try { activity.unregisterReceiver(this) } catch (_: Exception) {} }
                                        }
                                    }
                                    val filter = android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE)
                                    if (android.os.Build.VERSION.SDK_INT >= 33) activity.registerReceiver(receiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
                                    else @Suppress("DEPRECATION") activity.registerReceiver(receiver, filter)
                                    android.widget.Toast.makeText(activity, "APK indiriliyor.", android.widget.Toast.LENGTH_LONG).show()
                                }
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(activity, e.message ?: "Güncelleme başlatılamadı", android.widget.Toast.LENGTH_LONG).show()
                            }
                        }.show()
                }
            }
        } catch (e: Exception) {
            activity.runOnUiThread { android.widget.Toast.makeText(activity, e.message ?: "Güncelleme kontrol edilemedi", android.widget.Toast.LENGTH_LONG).show() }
        }
    }.start()
}

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var message by remember { mutableStateOf("") }
            var status by remember { mutableStateOf("Sunucuya bağlanılıyor…") }
            var integrations by remember { mutableStateOf(listOf<Pair<String, Boolean>>()) }
            var jobs by remember { mutableStateOf(listOf<String>()) }
            var busy by remember { mutableStateOf(false) }
            var menuOpen by remember { mutableStateOf(false) }
            var addOpen by remember { mutableStateOf(false) }
            var selectedMedia by remember { mutableStateOf("") }
            var aspect by remember { mutableStateOf("Dikey 9:16") }
            var platforms by remember { mutableStateOf(setOf("YouTube", "Instagram", "TikTok")) }
            val scope = rememberCoroutineScope()
            val ownerKey = BuildConfig.STUDIO_OWNER_TOKEN.trim()
            val client = remember { OkHttpClient() }
            val chat = remember { mutableStateListOf<Pair<String, String>>() }
            val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) {
                    try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                    selectedMedia = uri.toString()
                    status = "Referans dosyası eklendi"
                }
            }
            val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
                if (spoken.isNotBlank()) message = listOf(message, spoken).filter { it.isNotBlank() }.joinToString(" ")
            }

            fun api(path: String, method: String = "GET", body: String? = null): String {
                val builder = Request.Builder().url(BuildConfig.API_BASE_URL.trimEnd('/') + path)
                if (ownerKey.isNotBlank()) builder.addHeader("X-Studio-Owner", ownerKey)
                if (body != null) builder.method(method, body.toRequestBody("application/json".toMediaType()))
                else if (method != "GET") builder.method(method, ByteArray(0).toRequestBody())
                return client.newCall(builder.build()).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}: $text")
                    text
                }
            }

            fun refresh() {
                scope.launch {
                    busy = true
                    try {
                        if (ownerKey.isBlank()) error("STUDIO_OWNER_TOKEN derleme anahtarı eksik. Sunucu yöneticisi anahtarı GitHub Actions secret olarak tanımlamalı.")
                        val cfg = withContext(Dispatchers.IO) { JSONObject(api("/studio/config")) }
                        val arr = cfg.getJSONArray("integrations")
                        integrations = (0 until arr.length()).map { i ->
                            val x = arr.getJSONObject(i); x.getString("name") to x.getBoolean("configured")
                        }
                        val list = withContext(Dispatchers.IO) { JSONArray(api("/studio/jobs")) }
                        jobs = (0 until list.length()).map { i ->
                            val x = list.getJSONObject(i)
                            "${x.optString("status").uppercase()} • ${x.optString("topic")}"
                        }
                        status = "Çalışma alanı bağlı"
                    } catch (e: Exception) { status = e.message ?: "Bağlantı hatası" }
                    busy = false
                }
            }

            fun send() {
                val prompt = message.trim()
                if (prompt.isBlank() && selectedMedia.isBlank()) return
                val reference = selectedMedia
                chat.add("user" to (prompt.ifBlank { "Referans dosyası seçildi" }))
                val fullPrompt = buildString {
                    append(prompt)
                    if (selectedMedia.isNotBlank()) append("\n\nReferans dosyası URI: ").append(selectedMedia)
                    append("\n\nÇıktı biçimi: ").append(aspect)
                    append("\nYayın platformları: ").append(platforms.joinToString(", "))
                }
                message = ""
                selectedMedia = ""
                scope.launch {
                    busy = true
                    try {
                        val payload = JSONObject()
                            .put("topic", fullPrompt)
                            .put("durationSeconds", 60)
                            .put("aspectRatio", if (aspect.startsWith("Geniş")) "16:9" else "9:16")
                            .put("platforms", JSONArray(platforms.toList()))
                            .put("referenceUri", reference)
                        withContext(Dispatchers.IO) { api("/studio/jobs", "POST", payload.toString()) }
                        chat.add("assistant" to "Video görevin kuyruğa alındı. Üretim ve yayın durumu görev geçmişinde görünecek.")
                        status = "Video görevi kuyruğa alındı"
                        refresh()
                    } catch (e: Exception) {
                        chat.add("assistant" to (e.message ?: "Görev gönderilemedi"))
                        status = e.message ?: "Görev gönderilemedi"
                    }
                    busy = false
                }
            }

            LaunchedEffect(Unit) { refresh() }

            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Cyan)) {
                Surface(Modifier.fillMaxSize(), color = Bg) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(painterResource(R.drawable.apex_studio_brand), null, modifier = Modifier.size(46.dp))
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)) {
                                Text("APEX STUDIO", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                                Text("AI CONTENT COMMAND CENTER", color = Cyan, fontSize = 9.sp, letterSpacing = 1.8.sp, fontWeight = FontWeight.Bold)
                            }
                            IconButton(onClick = { checkApkUpdate(this@MainActivity) }) { Icon(Icons.Default.SystemUpdate, "Güncelle", tint = Cyan) }
                            Box {
                                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "Menü", tint = Color.White) }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(text = { Text("Bağlantıları yenile") }, onClick = { menuOpen = false; refresh() })
                                    DropdownMenuItem(text = { Text("Yeni sohbet") }, onClick = { menuOpen = false; chat.clear(); message = "" })
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CloudDone, null, tint = if (status.contains("bağlı")) Color(0xFF43D9A0) else Color(0xFFFFB45D), modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(status, color = Muted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = { refresh() }, enabled = !busy) { Icon(Icons.Default.Refresh, null, tint = Cyan); Text("Yenile", color = Cyan) }
                        }

                        LazyColumn(
                            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(top = 10.dp, bottom = 18.dp)
                        ) {
                            if (chat.isEmpty()) item {
                                Column(Modifier.fillMaxWidth().padding(top = 38.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Icon(Icons.Default.VideoLibrary, null, tint = Cyan, modifier = Modifier.size(48.dp))
                                    Text("Ne üretelim?", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                    Text("Fikrini anlat, bir video gönder veya örnek göster.\nAPEX STUDIO üretim talimatını hazırlasın.", color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
                                }
                            }
                            items(chat) { item ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (item.first == "user") Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (item.first == "user") Color(0xFF24334A) else Panel,
                                        shape = RoundedCornerShape(18.dp),
                                        modifier = Modifier.widthIn(max = 330.dp)
                                    ) {
                                        Text(item.second, color = Color.White, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(14.dp))
                                    }
                                }
                            }
                            if (integrations.isNotEmpty()) item {
                                Text("SERVİS DURUMU  •  " + integrations.filter { it.second }.joinToString("  · ") { it.first }, color = Muted, fontSize = 10.sp)
                            }
                            if (jobs.isNotEmpty()) item {
                                Text("SON GÖREVLER", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                jobs.take(5).forEach { job ->
                                    Surface(color = Panel2, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                                        Text(job, color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(11.dp))
                                    }
                                }
                            }
                        }

                        Surface(color = Bg, modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { aspect = if (aspect.startsWith("Dikey")) "Geniş 16:9" else "Dikey 9:16" }) {
                                        Text(aspect, color = Cyan, fontSize = 11.sp)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    platforms.forEach { p -> Text(p.take(1), color = Cyan, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 4.dp)) }
                                }
                                Surface(color = Color(0xFF202B3D), shape = RoundedCornerShape(26.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF35465E))) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        IconButton(onClick = { addOpen = true }, modifier = Modifier.size(42.dp)) {
                                            Icon(Icons.Default.Add, "Dosya ekle", tint = Color.White, modifier = Modifier.size(27.dp))
                                        }
                                        Box(Modifier.weight(1f).heightIn(min = 42.dp, max = 116.dp), contentAlignment = Alignment.CenterStart) {
                                            if (message.isEmpty()) Text("Bir video fikri anlat veya talimat ver…", color = Muted, fontSize = 13.sp)
                                            androidx.compose.foundation.text.BasicTextField(
                                                value = message, onValueChange = { message = it },
                                                modifier = Modifier.fillMaxWidth(),
                                                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 14.sp, lineHeight = 19.sp),
                                                maxLines = 5
                                            )
                                        }
                                        if (message.isBlank()) {
                                            IconButton(onClick = {
                                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "APEX STUDIO'ya talimat verin")
                                                }
                                                try { speechLauncher.launch(intent) } catch (_: Exception) {
                                                    status = "Bu cihazda ses tanıma hizmeti bulunamadı"
                                                }
                                            }, modifier = Modifier.size(42.dp)) {
                                                Icon(Icons.Default.Mic, "Sesli talimat", tint = Cyan, modifier = Modifier.size(25.dp))
                                            }
                                        } else {
                                            IconButton(onClick = { send() }, enabled = !busy, modifier = Modifier.size(42.dp)) {
                                                Icon(Icons.Default.Send, "Gönder", tint = Cyan, modifier = Modifier.size(25.dp))
                                            }
                                        }
                                    }
                                }
                                if (selectedMedia.isNotBlank()) {
                                    Text("Referans dosyası eklendi", color = Cyan, fontSize = 11.sp, modifier = Modifier.padding(start = 12.dp))
                                }
                            }
                        }
                    }
                }
            }

            if (addOpen) {
                ModalBottomSheet(onDismissRequest = { addOpen = false }, containerColor = Panel, contentColor = Color.White) {
                    Column(Modifier.fillMaxWidth().padding(18.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Sohbete dosya ekle", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        listOf("Fotoğraf", "Video", "Herhangi bir dosya").forEach { label ->
                            Surface(onClick = {
                                addOpen = false
                                val mime = when (label) {
                                    "Fotoğraf" -> arrayOf("image/*")
                                    "Video" -> arrayOf("video/*")
                                    else -> arrayOf("*/*")
                                }
                                mediaPicker.launch(mime)
                            }, color = Panel2, shape = RoundedCornerShape(16.dp)) {
                                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Image, null, tint = Cyan)
                                    Spacer(Modifier.width(12.dp))
                                    Text(label, modifier = Modifier.weight(1f))
                                    Text("›", color = Muted, fontSize = 22.sp)
                                }
                            }
                        }
                        Text("Destinasyon ve görüntü oranı", color = Muted, fontSize = 12.sp)
                        listOf("YouTube", "Instagram", "TikTok").forEach { p ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = p in platforms, onCheckedChange = { checked ->
                                    platforms = if (checked) platforms + p else platforms - p
                                })
                                Text(p)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Dikey 9:16", "Geniş 16:9").forEach { a ->
                                FilterChip(selected = aspect == a, onClick = { aspect = a }, label = { Text(a) })
                            }
                        }
                    }
                }
            }
        }
    }
}
