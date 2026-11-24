package com.apex.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** A dubbing job this device started. The server keeps no state; GitHub holds the run. */
data class DubJob(val id: String, val url: String, val createdAt: Long, val lipsync: Boolean)

data class DubJobStatus(val status: String, val step: String = "", val conclusion: String = "", val runUrl: String = "", val videoReady: Boolean = false)

private const val DUB_JOBS_KEY = "dub_jobs"
private const val DUB_POLL_MS = 20_000L

internal fun loadDubJobs(prefs: SharedPreferences): List<DubJob> = try {
    val arr = JSONArray(prefs.getString(DUB_JOBS_KEY, "[]") ?: "[]")
    (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        DubJob(o.getString("id"), o.optString("url"), o.optLong("createdAt"), o.optBoolean("lipsync", true))
    }
} catch (_: Exception) { emptyList() }

internal fun saveDubJobs(prefs: SharedPreferences, jobs: List<DubJob>) {
    val arr = JSONArray()
    jobs.take(20).forEach { arr.put(JSONObject().put("id", it.id).put("url", it.url).put("createdAt", it.createdAt).put("lipsync", it.lipsync)) }
    prefs.edit().putString(DUB_JOBS_KEY, arr.toString()).apply()
}

/** Turkish, user-facing label for a job state (pure, so it can be unit tested). */
internal fun dubStatusLabel(s: DubJobStatus?, ageMs: Long): String = when (s?.status) {
    null -> "Durum alınıyor…"
    "pending" -> if (ageMs > 10 * 60_000) "İş başlamadı. GitHub iş akışını kontrol edin." else "Başlatılıyor…"
    "queued" -> "Sırada (Kaggle aynı anda tek iş çalıştırır)"
    "running" -> if (s.step.isBlank()) "Çalışıyor…" else "Çalışıyor: ${s.step}"
    "done" -> if (s.videoReady) "Hazır" else "Bitti ama video bulunamadı (süresi dolmuş olabilir)"
    "failed" -> "Başarısız" + if (s.conclusion.isBlank()) "" else " (${s.conclusion})"
    else -> s.status
}

internal fun isFinalDubState(s: DubJobStatus?) = s?.status == "done" || s?.status == "failed"

internal fun isHttpsUrl(u: String) = Regex("^https://[^\\s/]+\\.[^\\s]+$").matches(u.trim())

private val downloadHttp by lazy {
    http.newBuilder().readTimeout(5, TimeUnit.MINUTES).callTimeout(20, TimeUnit.MINUTES).build()
}

private fun apiGet(path: String, token: String): JSONObject {
    val req = Request.Builder().url(apiUrl(path)).header("Authorization", "Bearer $token").get().build()
    return http.newCall(req).execute().use { r ->
        val raw = r.body?.string() ?: "{}"
        if (!r.isSuccessful) throw readError(r.code, raw)
        JSONObject(raw)
    }
}

/** Downloads the dubbed video into Movies/APEX and returns its content URI (Android 10+). */
private fun downloadDub(context: Context, token: String, id: String): Uri {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IllegalStateException("Videoyu kaydetmek için Android 10 veya üstü gerekli.")
    val req = Request.Builder().url(apiUrl("/dub/$id/video")).header("Authorization", "Bearer $token").get().build()
    return downloadHttp.newCall(req).execute().use { r ->
        if (!r.isSuccessful) throw readError(r.code, r.body?.string() ?: "")
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "APEX-dublaj-$id.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/APEX")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IllegalStateException("Video kaydedilemedi.")
        try {
            resolver.openOutputStream(uri)?.use { out -> r.body!!.byteStream().copyTo(out) } ?: throw IllegalStateException("Video kaydedilemedi.")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null); throw e
        }
        uri
    }
}

@Composable
fun DubScreen(token: String, prefs: SharedPreferences, onClose: () -> Unit, onAuthLoss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var jobs by remember { mutableStateOf(loadDubJobs(prefs)) }
    val statuses = remember { mutableStateMapOf<String, DubJobStatus>() }
    var url by remember { mutableStateOf("") }
    var lang by remember { mutableStateOf("") }
    var lipsync by remember { mutableStateOf(true) }
    var consent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onClose)

    fun fail(e: Exception) {
        if (e is ApiException && e.status == 401) { onAuthLoss(); onClose(); return }
        message = e.message ?: "Sunucuya ulaşılamadı."
    }

    suspend fun refresh(job: DubJob) {
        try {
            val o = withContext(Dispatchers.IO) { apiGet("/dub/${job.id}", token) }
            statuses[job.id] = DubJobStatus(o.optString("status"), o.optString("step"), o.optString("conclusion"), o.optString("runUrl"), o.optBoolean("videoReady"))
        } catch (e: Exception) { fail(e) }
    }

    LaunchedEffect(token) {
        while (true) {
            jobs.filter { !isFinalDubState(statuses[it.id]) }.forEach { refresh(it) }
            delay(DUB_POLL_MS)
        }
    }

    fun start() {
        busy = true; message = ""
        val body = JSONObject().put("sourceUrl", url.trim()).put("lipsync", lipsync).put("consent", true)
        if (lang.isNotBlank()) body.put("sourceLang", lang.trim().lowercase(Locale.ROOT))
        scope.launch {
            try {
                val id = withContext(Dispatchers.IO) {
                    val req = Request.Builder().url(apiUrl("/dub")).header("Authorization", "Bearer $token")
                        .post(body.toString().toRequestBody(JSON_TYPE)).build()
                    http.newCall(req).execute().use { r ->
                        val raw = r.body?.string() ?: "{}"
                        if (!r.isSuccessful) throw readError(r.code, raw)
                        JSONObject(raw).getString("id")
                    }
                }
                val job = DubJob(id, url.trim(), System.currentTimeMillis(), lipsync)
                jobs = listOf(job) + jobs; saveDubJobs(prefs, jobs)
                statuses[id] = DubJobStatus("pending")
                url = ""; message = "Dublaj başladı. Bu ekranı kapatabilirsin; durum burada güncellenir."
            } catch (e: Exception) { fail(e) } finally { busy = false }
        }
    }

    fun download(job: DubJob) {
        downloading = job.id; message = "Video indiriliyor…"
        scope.launch {
            try {
                val uri = withContext(Dispatchers.IO) { downloadDub(context, token, job.id) }
                message = "Kaydedildi: Filmler/APEX"
                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (e: android.content.ActivityNotFoundException) {
                message = "Kaydedildi: Filmler/APEX (açacak oynatıcı bulunamadı)"
            } catch (e: Exception) { fail(e) } finally { downloading = null }
        }
    }

    Surface(Modifier.fillMaxSize(), color = ApexCanvas, contentColor = TextMain) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri", tint = TextMain) }
                Text("Dublaj", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                Text("Videoyu oyuncuların kendi sesiyle Türkçeye çevirir, istersen dudakları da uydurur. " +
                    "Ücretsiz Kaggle GPU'sunda çalışır; 1 dakikalık video 15–40 dakika sürebilir.", color = TextMuted, fontSize = 14.sp)
                Spacer(Modifier.height(16.dp))
                val fieldColors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextMain, unfocusedTextColor = TextMain, focusedBorderColor = AccentBlue, unfocusedBorderColor = CardBorder, focusedLabelColor = TextMuted, unfocusedLabelColor = TextMuted, cursorColor = TextMain)
                OutlinedTextField(url, { url = it }, label = { Text("Video bağlantısı (https://…mp4)") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(lang, { lang = it.take(3) }, label = { Text("Kaynak dil, ör. en (boş = otomatik)") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Dudak senkronu", fontSize = 16.sp)
                        Text("Daha uzun sürer; yüzü net çekimlerde iyi çalışır", color = TextMuted, fontSize = 12.sp)
                    }
                    Switch(lipsync, { lipsync = it }, colors = SwitchDefaults.colors(checkedTrackColor = AccentBlue))
                }
                Row(Modifier.fillMaxWidth().clickable { consent = !consent }.padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
                    Checkbox(consent, { consent = it }, colors = CheckboxDefaults.colors(checkedColor = AccentBlue))
                    Text("Videonun haklarına sahibim ve sesi kopyalanacak kişiler izin verdi. Ses klonu modeli (XTTS-v2) yalnızca ticari olmayan kullanım içindir; videoya \"Yapay zekâ ile dublajlandı\" etiketi eklenir.",
                        color = TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                }
                Button(onClick = { start() }, enabled = !busy && consent && isHttpsUrl(url), colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                    modifier = Modifier.fillMaxWidth().height(48.dp)) { Text(if (busy) "Başlatılıyor…" else "Dublajı başlat", fontSize = 16.sp) }
                if (url.isNotBlank() && !isHttpsUrl(url)) Text("Bağlantı https:// ile başlamalı.", color = ErrorRed, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                if (message.isNotBlank()) Text(message, color = TextMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))

                Spacer(Modifier.height(24.dp))
                Text("İşlerim", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                if (jobs.isEmpty()) Text("Henüz dublaj işi yok.", color = TextMuted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
                val fmt = remember { SimpleDateFormat("d MMM HH:mm", Locale("tr", "TR")) }
                jobs.forEach { job ->
                    val st = statuses[job.id]
                    Column(Modifier.padding(top = 10.dp).fillMaxWidth().background(CardColor, RoundedCornerShape(14.dp))
                        .border(1.dp, CardBorder, RoundedCornerShape(14.dp)).padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(job.url.substringAfterLast('/').ifBlank { job.url }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                                Text(fmt.format(Date(job.createdAt)) + if (job.lipsync) " • dudak senkronu" else "", color = TextMuted, fontSize = 12.sp)
                            }
                            IconButton(onClick = { jobs = jobs - job; saveDubJobs(prefs, jobs); statuses.remove(job.id) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Listeden kaldır", tint = TextMuted)
                            }
                        }
                        val label = dubStatusLabel(st, System.currentTimeMillis() - job.createdAt)
                        Text(label, color = if (st?.status == "failed") ErrorRed else if (st?.status == "done") Color(0xFF7BE495) else TextMain, fontSize = 14.sp)
                        Row(Modifier.padding(top = 6.dp)) {
                            if (st?.status == "done" && st?.videoReady == true) {
                                Button(onClick = { download(job) }, enabled = downloading == null, colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)) {
                                    Text(if (downloading == job.id) "İndiriliyor…" else "İndir ve aç")
                                }
                                Spacer(Modifier.width(8.dp))
                            }
                            if (st != null && st.runUrl.isNotBlank()) TextButton(onClick = {
                                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(st.runUrl))) } catch (_: Exception) {}
                            }) { Text("GitHub'da gör", color = TextMuted) }
                        }
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}
