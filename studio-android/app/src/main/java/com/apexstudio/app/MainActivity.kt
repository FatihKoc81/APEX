package com.apexstudio.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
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

private val http = OkHttpClient()
private val Bg = Color(0xFF070B14)
private val Panel = Color(0xFF121B2C)
private val Panel2 = Color(0xFF18243A)
private val Cyan = Color(0xFF65E8FF)
private val Purple = Color(0xFFAA82FF)
private val Muted = Color(0xFF9BAAC0)

private fun checkApkUpdate(activity: ComponentActivity) {
    Thread {
        try {
            val request = Request.Builder()
                .url("https://api.github.com/repos/FatihKoc81/APEX/releases?per_page=30")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "APEX-STUDIO-Updater").get().build()
            val releases = http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IllegalStateException("Güncelleme sunucusu HTTP ${response.code}")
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
                        .setMessage("$version indirilsin ve kurulsun mu?")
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
                                            if (intent.getLongExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, -1L) != id) return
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var topic by remember { mutableStateOf("") }
            var status by remember { mutableStateOf("Sunucuya bağlanılıyor…") }
            var integrations by remember { mutableStateOf(listOf<Pair<String, Boolean>>()) }
            var jobs by remember { mutableStateOf(listOf<String>()) }
            var busy by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            val ownerKey = BuildConfig.STUDIO_OWNER_TOKEN.trim()
            val client = remember { OkHttpClient() }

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
                        if (ownerKey.isBlank()) error("Bu APK'ya STUDIO_OWNER_TOKEN henüz eklenmemiş. Güvenli çoklu cihaz erişimi için derleme anahtarı yapılandırılmalı.")
                        val cfg = withContext(Dispatchers.IO) { JSONObject(api("/studio/config")) }
                        val arr = cfg.getJSONArray("integrations")
                        integrations = (0 until arr.length()).map { i ->
                            val x = arr.getJSONObject(i); x.getString("name") to x.getBoolean("configured")
                        }
                        val list = withContext(Dispatchers.IO) { JSONArray(api("/studio/jobs")) }
                        jobs = (0 until list.length()).map { i ->
                            val x = list.getJSONObject(i)
                            "${x.optString("status").uppercase()}  •  ${x.optString("topic")}"
                        }
                        status = "Özel çalışma alanı bağlı"
                    } catch (e: Exception) { status = e.message ?: "Bağlantı hatası" }
                    busy = false
                }
            }

            LaunchedEffect(Unit) { refresh() }

            MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Cyan)) {
                Surface(Modifier.fillMaxSize(), color = Bg) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 20.dp, bottom = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(R.drawable.apex_studio_brand), null, modifier = Modifier.size(48.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("APEX STUDIO", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                                Text("AI CONTENT COMMAND CENTER", color = Cyan, fontSize = 9.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
                            }
                            IconButton(onClick = { checkApkUpdate(this@MainActivity) }) { Icon(Icons.Default.SystemUpdate, "Güncelle", tint = Cyan) }
                            IconButton(onClick = { refresh() }, enabled = !busy) { Icon(Icons.Default.Refresh, "Yenile", tint = Color.White) }
                        }
                        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
                            contentPadding = PaddingValues(bottom = 24.dp)) {
                            item {
                                Card(shape = RoundedCornerShape(26.dp), colors = CardDefaults.cardColors(containerColor = Panel),
                                    modifier = Modifier.fillMaxWidth()) {
                                    Box(Modifier.background(Brush.linearGradient(listOf(Color(0xFF172B49), Color(0xFF111827), Color(0xFF241A42)))).padding(20.dp)) {
                                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Default.AutoAwesome, null, tint = Cyan)
                                                Spacer(Modifier.width(8.dp))
                                                Text("YAPAY ZEKÂ ÜSSÜ", color = Cyan, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.5.sp)
                                            }
                                            Text("Fikirleri\nüretime dönüştür.", color = Color.White, fontSize = 30.sp, lineHeight = 35.sp, fontWeight = FontWeight.ExtraBold)
                                            Text("Sen fikri ver. APEX STUDIO senaryoyu, sesi, görselleri ve videoyu hazırlasın.", color = Color(0xFFC0CADD), fontSize = 13.sp, lineHeight = 19.sp)
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Default.CloudDone, null, tint = if (status.contains("bağlı")) Color(0xFF4FE0A2) else Color(0xFFFFB45D), modifier = Modifier.size(17.dp))
                                                Spacer(Modifier.width(7.dp))
                                                Text(status, color = Muted, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    MetricCard("60 sn", "HEDEF SÜRE", Modifier.weight(1f))
                                    MetricCard("24/7", "OTOMASYON", Modifier.weight(1f))
                                    MetricCard("Çoklu", "PLATFORM", Modifier.weight(1f))
                                }
                            }
                            item {
                                Text("BAĞLI YAPAY ZEKÂ VE SERVİSLER", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    integrations.chunked(2).forEach { row ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            row.forEach { (name, ready) ->
                                                Card(Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                                                    colors = CardDefaults.cardColors(containerColor = Panel2)) {
                                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                                        Box(Modifier.size(8.dp).background(if (ready) Color(0xFF43D9A0) else Color(0xFFFFB45D), RoundedCornerShape(50)))
                                                        Spacer(Modifier.width(8.dp))
                                                        Text(name, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                                        Text(if (ready) "HAZIR" else "EKSİK", color = if (ready) Color(0xFF43D9A0) else Color(0xFFFFB45D), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                            }
                                            if (row.size == 1) Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                            item {
                                Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = Panel)) {
                                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.VideoLibrary, null, tint = Cyan)
                                            Spacer(Modifier.width(8.dp))
                                            Text("YENİ VİDEO GÖREVİ", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        }
                                        OutlinedTextField(value = topic, onValueChange = { topic = it }, modifier = Modifier.fillMaxWidth(),
                                            label = { Text("Video konusu veya üretim talimatı") }, minLines = 3,
                                            placeholder = { Text("Örn. Yapay zekânın geleceği hakkında merak uyandıran 60 saniyelik video…") })
                                        Button(onClick = {
                                            scope.launch {
                                                busy = true
                                                try {
                                                    val payload = JSONObject().put("topic", topic).put("durationSeconds", 60)
                                                    withContext(Dispatchers.IO) { api("/studio/jobs", "POST", payload.toString()) }
                                                    topic = ""; status = "Video görevi kuyruğa alındı"; refresh()
                                                } catch (e: Exception) { status = e.message ?: "Görev gönderilemedi" }
                                                busy = false
                                            }
                                        }, enabled = !busy && topic.isNotBlank() && ownerKey.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                                            colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Bg)) {
                                            Icon(Icons.Default.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text("ÜRETİMİ BAŞLAT", fontWeight = FontWeight.ExtraBold)
                                        }
                                    }
                                }
                            }
                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("ÜRETİM GEÇMİŞİ", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Spacer(Modifier.weight(1f))
                                    TextButton(onClick = { refresh() }) { Text("Yenile", color = Cyan) }
                                }
                            }
                            if (jobs.isEmpty()) item {
                                Text("Henüz video görevi yok. İlk fikrini yukarıya yaz.", color = Muted, fontSize = 12.sp,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp))
                            }
                            items(jobs) { job ->
                                Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Panel2)) {
                                    Text(job, color = Color.White, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(14.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCard(value: String, label: String, modifier: Modifier = Modifier) {
    Card(modifier, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(vertical = 14.dp, horizontal = 10.dp)) {
            Text(value, color = Cyan, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
            Text(label, color = Muted, fontSize = 9.sp, letterSpacing = 0.6.sp)
        }
    }
}
