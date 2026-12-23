package com.apex.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** A dubbing job this device started. The server keeps no state; GitHub holds the run. */
data class DubJob(val id: String, val url: String, val createdAt: Long)

data class DubJobStatus(val status: String, val step: String = "", val conclusion: String = "", val runUrl: String = "", val videoReady: Boolean = false, val reason: String = "")

private const val DUB_JOBS_KEY = "dub_jobs"
// Owner 2026-12-18 (Render çıkış verisi): durum dakikada bir sorulur.
private const val DUB_POLL_MS = 60_000L

internal fun loadDubJobs(prefs: SharedPreferences): List<DubJob> = try {
    val arr = JSONArray(prefs.getString(DUB_JOBS_KEY, "[]") ?: "[]")
    (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        DubJob(o.getString("id"), o.optString("url"), o.optLong("createdAt"))
    }
} catch (_: Exception) { emptyList() }

internal fun saveDubJobs(prefs: SharedPreferences, jobs: List<DubJob>) {
    val arr = JSONArray()
    jobs.take(20).forEach { arr.put(JSONObject().put("id", it.id).put("url", it.url).put("createdAt", it.createdAt)) }
    prefs.edit().putString(DUB_JOBS_KEY, arr.toString()).apply()
}

/** Turkish, user-facing label for a job state (pure, so it can be unit tested). */
internal fun dubStatusLabel(s: DubJobStatus?, ageMs: Long): String = when (s?.status) {
    null -> "Durum alınıyor…"
    "pending" -> if (ageMs > 10 * 60_000) "İş başlamadı. GitHub iş akışını kontrol edin." else "Başlatılıyor…"
    "queued" -> "Sırada (Kaggle aynı anda tek iş çalıştırır)"
    "running" -> if (s.step.isBlank()) "Çalışıyor…" else "Çalışıyor: ${s.step}"
    "done" -> if (s.videoReady) "Hazır" else "Bitti ama video bulunamadı (süresi dolmuş olabilir)"
    "failed" -> when {
        s.reason.isNotBlank() -> "Başarısız: ${s.reason}"
        s.conclusion == "cancelled" -> "İptal edildi"
        else -> "Başarısız" + if (s.conclusion.isBlank()) "" else " (${s.conclusion})"
    }
    else -> s.status
}

internal fun isFinalDubState(s: DubJobStatus?) = s?.status == "done" || s?.status == "failed"

internal fun isHttpsUrl(u: String) = Regex("^https://[^\\s/]+\\.[^\\s]+$").matches(u.trim())

private val downloadHttp by lazy {
    http.newBuilder().readTimeout(5, TimeUnit.MINUTES).callTimeout(90, TimeUnit.MINUTES).build()
}

internal fun apiPost(path: String, token: String): JSONObject {
    val req = Request.Builder().url(apiUrl(path)).header("Authorization", "Bearer $token")
        .post("{}".toRequestBody(JSON_TYPE)).build()
    return http.newCall(req).execute().use { r ->
        val raw = r.body?.string() ?: "{}"
        if (!r.isSuccessful) throw readError(r.code, raw)
        JSONObject(raw)
    }
}

internal fun apiGet(path: String, token: String): JSONObject {
    val req = Request.Builder().url(apiUrl(path)).header("Authorization", "Bearer $token").get().build()
    return http.newCall(req).execute().use { r ->
        val raw = r.body?.string() ?: "{}"
        if (!r.isSuccessful) throw readError(r.code, raw)
        JSONObject(raw)
    }
}

/**
 * Sends a video picked on the phone to `POST /dub/upload` (YouTube blocks GitHub/Kaggle, owner has no
 * computer for cookies) and returns the server URL the workflow downloads. Streams from the content
 * resolver, never loads the file into memory; [onProgress] gets 0..100.
 */
internal fun uploadDubSource(context: Context, token: String, uri: Uri, onProgress: (Int) -> Unit): String {
    val resolver = context.contentResolver
    val size = resolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
    } ?: -1L
    val type = resolver.getType(uri)?.takeIf { it.startsWith("video/") || it.startsWith("audio/") || it.startsWith("image/") } ?: "video/mp4"
    return uploadDubStream(token, size, type, { resolver.openInputStream(uri) ?: throw IllegalStateException("Video açılamadı.") }, onProgress)
}

/** Same upload for a file the app downloaded itself (a YouTube link fetched on the phone). */
internal fun uploadDubFile(token: String, file: java.io.File, mime: String? = null, onProgress: (Int) -> Unit): String {
    val type = mime ?: if (file.extension.equals("webm", true)) "video/webm" else "video/mp4"
    return uploadDubStream(token, file.length(), type, { file.inputStream() }, onProgress)
}

/** One request carries one part (server limit 64 MB); the server joins them, so videos of any length fit. */
private const val UPLOAD_PART_BYTES = 16 * 1024 * 1024

/**
 * Sends the video in 16 MB parts (`x-apex-upload` + `x-apex-offset` after the first). A part that fails on a
 * weak connection is sent again; a 409 tells how much the server already has (a part whose answer was lost).
 */
private fun uploadDubStream(token: String, size: Long, mime: String, open: () -> java.io.InputStream, onProgress: (Int) -> Unit): String {
    val type = mime.toMediaType()
    val client = downloadHttp.newBuilder().writeTimeout(5, TimeUnit.MINUTES).build()
    val buf = ByteArray(UPLOAD_PART_BYTES)
    var name: String? = null
    var sourceUrl: String? = null
    var offset = 0L
    open().use { input ->
        while (true) {
            var n = 0
            while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
            if (n == 0) break
            val partStart = offset
            val body = object : RequestBody() {
                override fun contentType(): MediaType = type
                override fun contentLength(): Long = n.toLong()
                override fun writeTo(sink: BufferedSink) {
                    var sent = 0
                    while (sent < n) {
                        val len = minOf(256 * 1024, n - sent)
                        sink.write(buf, sent, len); sink.emit(); sent += len
                        if (size > 0) onProgress(((partStart + sent) * 100 / size).toInt().coerceIn(0, 100))
                    }
                }
            }
            var attempt = 0
            while (true) {
                val rb = Request.Builder().url(apiUrl("/dub/upload")).header("Authorization", "Bearer $token").post(body)
                name?.let { rb.header("x-apex-upload", it).header("x-apex-offset", offset.toString()) }
                val (code, raw) = try {
                    client.newCall(rb.build()).execute().use { r -> r.code to (r.body?.string() ?: "{}") }
                } catch (e: java.io.IOException) {
                    if (++attempt >= 5) throw IllegalStateException("Yükleme kesildi; bağlantını kontrol edip tekrar dene.")
                    Thread.sleep(3000L * attempt); continue
                }
                if (code in 200..299) {
                    val o = JSONObject(raw); name = o.getString("name"); sourceUrl = o.getString("sourceUrl"); break
                }
                if (code == 409) {
                    val stored = try { JSONObject(raw).optLong("stored", -1L) } catch (_: Exception) { -1L }
                    if (stored == offset + n) break               // the server got it, only the answer was lost
                    if (stored == offset && ++attempt < 5) continue
                }
                if (code >= 500 && code != 507 && ++attempt < 5) { Thread.sleep(3000L * attempt); continue }
                throw readError(code, raw)
            }
            offset += n
            if (n < buf.size) break
        }
    }
    return sourceUrl ?: throw IllegalStateException("Video dosyası boş.")
}

/** Display name of a picked file (for the link pill and the jobs list). */
internal fun pickedName(context: Context, uri: Uri): String =
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
    }?.replace('/', '_') ?: "video.mp4"

/** Downloads the dubbed video into Movies/APEX and returns its content URI (Android 10+). */
private fun downloadDub(context: Context, token: String, id: String, full: Boolean = false): Uri =
    downloadToMovies(context, token, "/dub/$id/video" + (if (full) "?full=1" else ""), "APEX-dublaj-$id.mp4").also { uri ->
        context.getSharedPreferences("apex_device_auth", Context.MODE_PRIVATE).edit().putString(DUB_URI_PREFIX + id, uri.toString()).apply()
    }

private const val DUB_URI_PREFIX = "dub_uri_"
private const val DUB_DROP_KEY = "dub_drop_pending"

/**
 * Owner 2026-12-18 ("aynı video bir daha inmesin"): the dub already on the phone (its saved URI, or a file named
 * APEX-dublaj-<id> in Movies/APEX from before this) is played from the phone; null when it is not there any more.
 */
internal fun localDubUri(context: Context, prefs: SharedPreferences, id: String): Uri? {
    fun readable(u: Uri) = try { context.contentResolver.openFileDescriptor(u, "r")?.use { true } ?: false } catch (_: Exception) { false }
    prefs.getString(DUB_URI_PREFIX + id, null)?.let { Uri.parse(it) }?.let { if (readable(it)) return it }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val coll = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    return try {
        context.contentResolver.query(coll, arrayOf(MediaStore.Video.Media._ID), "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?",
            arrayOf("APEX-dublaj-$id%"), null)?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(coll, c.getLong(0)) else null }
            ?.takeIf { readable(it) }?.also { prefs.edit().putString(DUB_URI_PREFIX + id, it.toString()).apply() }
    } catch (_: Exception) { null }
}

internal fun isDubDropPending(prefs: SharedPreferences, id: String) = prefs.getStringSet(DUB_DROP_KEY, emptySet())!!.contains(id)

/**
 * Owner 2026-12-18 ("telefon indirince video sunucudan silinsin"): after a successful save the server copy is deleted
 * (`POST /dub/<id>/saved`). If that call fails, the id waits in `dub_drop_pending` and `DubSaveWorker` tries again.
 * Returns true when nothing is left to delete.
 */
internal fun dropServerDub(prefs: SharedPreferences, token: String, id: String): Boolean {
    val pending = prefs.getStringSet(DUB_DROP_KEY, emptySet())!!
    val ok = try { apiPost("/dub/$id/saved", token); true } catch (e: ApiException) {
        e.status == 400 || e.status == 404 || e.status == 410   // nothing (more) to delete
    } catch (_: Exception) { false }
    prefs.edit().putStringSet(DUB_DROP_KEY, if (ok) pending - id else pending + id).apply()
    return ok
}

/** Streams an MP4 from the API into Movies/APEX and returns its content URI (Android 10+). */
internal fun downloadToMovies(context: Context, token: String, path: String, displayName: String): Uri {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IllegalStateException("Videoyu kaydetmek için Android 10 veya üstü gerekli.")
    val req = Request.Builder().url(apiUrl(path)).header("Authorization", "Bearer $token").get().build()
    return downloadHttp.newCall(req).execute().use { r ->
        if (!r.isSuccessful) throw readError(r.code, r.body?.string() ?: "")
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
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

private const val DUB_SAVED_KEY = "dub_saved"
private val dubSaving = java.util.Collections.synchronizedSet(mutableSetOf<String>())

internal fun isDubSaved(prefs: SharedPreferences, id: String) = prefs.getStringSet(DUB_SAVED_KEY, emptySet())!!.contains(id)

internal fun markDubSaved(prefs: SharedPreferences, id: String) {
    prefs.edit().putStringSet(DUB_SAVED_KEY, prefs.getStringSet(DUB_SAVED_KEY, emptySet())!! + id).apply()
}

/**
 * Owner 2026-12-08: "biter bitmez direk galeriye kaydetsin. Sormadan." Saves a finished dub into Movies/APEX
 * once (pref `dub_saved`); returns the URI, or null when it is not ready, already saved or being saved.
 */
internal fun autoSaveDub(context: Context, prefs: SharedPreferences, token: String, id: String): Uri? {
    if (isDubSaved(prefs, id) || !dubSaving.add(id)) return null
    try {
        val uri = downloadDub(context, token, id)
        markDubSaved(prefs, id)
        dropServerDub(prefs, token, id)
        return uri
    } finally { dubSaving.remove(id) }
}

/** App start (MainActivity): every unsaved dub of the last 7 days gets its background saver (`DubSaveWorker`). */
internal fun watchDubsForGallery(context: Context, prefs: SharedPreferences, token: String) {
    if (token.isBlank()) return
    val week = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
    loadDubJobs(prefs).filter { it.createdAt > week && (!isDubSaved(prefs, it.id) || isDubDropPending(prefs, it.id)) }
        .forEach { DubSaveWorker.enqueue(context, it.id) }
}

/** Source languages the tile cycles through ("" = detect automatically). */
internal val DUB_LANGS = listOf("", "tr", "en", "de", "fr", "es", "it", "ru", "ar", "ja", "ko", "zh")

internal fun dubLangLabel(code: String) = if (code.isBlank()) "Otomatik" else code.uppercase(Locale.ROOT)

internal fun nextDubLang(code: String): String = DUB_LANGS[(DUB_LANGS.indexOf(code).coerceAtLeast(0) + 1) % DUB_LANGS.size]

private const val DUB_CONSENT_KEY = "dub_consent"
private const val SELF_VOICE_KEY = "dub_self_voice_uri"
private const val SELF_FACE_KEY = "dub_self_face_uri"

/** Same height as the + sheet (three 100 dp tiles + two rows), so both sheets open to the same line. */
internal val DubPanelHeight = 280.dp

/**
 * Dubbing panel inside the ⋯ bottom sheet (owner request 2026-11-25): as tall as the + sheet, no
 * explanatory text, tile buttons like the + sheet. Consent is asked once in a dialog.
 */
@Composable
fun DubPanel(token: String, prefs: SharedPreferences, onClose: () -> Unit, onAuthLoss: () -> Unit,
             order: MediaOrder.Dub? = null, orderUri: Uri? = null, onOrderTaken: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var jobs by remember { mutableStateOf(loadDubJobs(prefs)) }
    val statuses = remember { mutableStateMapOf<String, DubJobStatus>() }
    val cancelling = remember { mutableStateListOf<String>() }
    var url by remember { mutableStateOf("") }
    var lang by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf<String?>(null) }
    var showJobs by remember { mutableStateOf(false) }
    var askConsent by remember { mutableStateOf(false) }
    // A video chosen on the phone instead of a link (sent with POST /dub/upload first).
    var picked by remember { mutableStateOf<Uri?>(null) }
    var pickedLabel by remember { mutableStateOf("") }
    var phase by remember { mutableStateOf<String?>(null) }   // "İndiriliyor %40", "Yükleniyor %10"
    val videoPicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) { picked = uri; pickedLabel = pickedName(context, uri); url = "" }
    }

    // "Ben" (owner 2026-12-03: "bunu benim sesim ve yüzümle yeniden oluştur"): the owner's voice sample and
    // face photo are kept (persistable URIs) and replace the speakers' voices / the faces in the video.
    var selfVoice by remember { mutableStateOf(false) }
    var selfFace by remember { mutableStateOf(false) }
    var voiceRef by remember { mutableStateOf(prefs.getString(SELF_VOICE_KEY, null)?.let(Uri::parse)) }
    var faceRef by remember { mutableStateOf(prefs.getString(SELF_FACE_KEY, null)?.let(Uri::parse)) }
    var selfMenu by remember { mutableStateOf(false) }
    var voiceLib by remember { mutableStateOf(false) }
    var startWhenReady by remember { mutableStateOf(false) }
    val startRef = remember { arrayOf<() -> Unit>({}) }

    fun keep(uri: Uri) = try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
    lateinit var continueSelf: () -> Unit
    val facePicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { keep(uri); faceRef = uri; prefs.edit().putString(SELF_FACE_KEY, uri.toString()).apply(); continueSelf() }
        else { selfFace = false; startWhenReady = false }
    }
    val voicePicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { keep(uri); voiceRef = uri; prefs.edit().putString(SELF_VOICE_KEY, uri.toString()).apply(); continueSelf() }
        else { selfVoice = false; startWhenReady = false }
    }
    continueSelf = {
        when {
            startWhenReady -> { startWhenReady = false; startRef[0]() }
        }
    }

    fun toast(t: String) = android.widget.Toast.makeText(context, t, android.widget.Toast.LENGTH_SHORT).show()

    fun fail(e: Exception) {
        if (e is ApiException && e.status == 401) { onAuthLoss(); onClose(); return }
        toast(e.message ?: "Sunucuya ulaşılamadı.")
    }

    suspend fun refresh(job: DubJob) {
        try {
            val o = withContext(Dispatchers.IO) { apiGet("/dub/${job.id}", token) }
            statuses[job.id] = DubJobStatus(o.optString("status"), o.optString("step"), o.optString("conclusion"), o.optString("runUrl"), o.optBoolean("videoReady"), o.optString("reason"))
        } catch (e: Exception) { fail(e) }
    }

    // Closing the panel ends a phone-side download too (yt-dlp is a separate process).
    DisposableEffect(Unit) { onDispose { PhoneDownload.cancel() } }

    LaunchedEffect(token) {
        // Dubs already on the phone are not asked about again (owner 2026-12-18: less server traffic).
        withContext(Dispatchers.IO) { jobs.filter { localDubUri(context, prefs, it.id) != null } }
            .forEach { statuses[it.id] = DubJobStatus("done", videoReady = true) }
        while (true) {
            jobs.filter { !isFinalDubState(statuses[it.id]) }.forEach { refresh(it) }
            delay(DUB_POLL_MS)
        }
    }

    fun start() {
        if (!prefs.getBoolean(DUB_CONSENT_KEY, false)) { askConsent = true; return }
        busy = true
        val file = picked
        scope.launch {
            try {
                val link = url.trim()
                val source = withContext(Dispatchers.IO) {
                    when {
                        file != null -> { phase = "Yükleniyor %0"; uploadDubSource(context, token, file) { phase = "Yükleniyor %$it" } }
                        // YouTube & co. block GitHub/Kaggle, not the phone: download here, then upload the file.
                        isPageUrl(link) -> {
                            phase = "İndiriliyor %0"
                            val video = PhoneDownload.download(context, prefs, link) { phase = "İndiriliyor %$it" }
                            try {
                                phase = "Yükleniyor %0"
                                uploadDubFile(token, video) { phase = "Yükleniyor %$it" }
                            } finally { video.delete() }
                        }
                        else -> link
                    }
                }
                phase = null
                val body = JSONObject().put("sourceUrl", source).put("consent", true)
                if (lang.isNotBlank()) body.put("sourceLang", lang)
                // Voice: the owner's ElevenLabs voice first; a phone sample (optional) is the Kaggle fallback's reference.
                if (selfVoice) body.put("selfVoice", true)
                if (selfVoice && VoiceStylePref.current.isNotBlank()) body.put("voiceStyle", VoiceStylePref.current)
                // Face: a phone photo if one was picked, otherwise the owner's photo kept by APEX.
                if (selfFace) body.put("selfFace", true)
                val v = voiceRef.takeIf { selfVoice }
                val f = faceRef.takeIf { selfFace }
                if (v != null) body.put("voiceUrl", withContext(Dispatchers.IO) { phase = "Sesin yükleniyor"; uploadDubSource(context, token, v) {} })
                if (f != null) body.put("faceUrl", withContext(Dispatchers.IO) { phase = "Yüzün yükleniyor"; uploadDubSource(context, token, f) {} })
                phase = null
                val id = withContext(Dispatchers.IO) {
                    val req = Request.Builder().url(apiUrl("/dub")).header("Authorization", "Bearer $token")
                        .post(body.toString().toRequestBody(JSON_TYPE)).build()
                    http.newCall(req).execute().use { r ->
                        val raw = r.body?.string() ?: "{}"
                        if (!r.isSuccessful) throw readError(r.code, raw)
                        JSONObject(raw).getString("id")
                    }
                }
                val label = if (file == null) url.trim() else pickedLabel
                val job = DubJob(id, if (selfVoice || f != null) "🎭 " + label.substringAfterLast('/') else label, System.currentTimeMillis())
                jobs = listOf(job) + jobs; saveDubJobs(prefs, jobs); DubSaveWorker.enqueue(context.applicationContext, job.id)
                statuses[id] = DubJobStatus("pending")
                url = ""; picked = null; pickedLabel = ""; showJobs = true; toast("Dublaj başladı")
            } catch (e: Exception) { fail(e) } finally { busy = false; phase = null }
        }
    }

    startRef[0] = { start() }

    // A chat order ("bu videoyu benim sesim ve yüzümle yeniden oluştur", "şunu dublajla <link>") fills the
    // panel and starts it; a missing voice sample / face photo is asked first.
    LaunchedEffect(order) {
        val o = order ?: return@LaunchedEffect
        onOrderTaken()
        if (orderUri != null) { picked = orderUri; pickedLabel = pickedName(context, orderUri); url = "" }
        else if (o.url.isNotBlank()) { url = o.url; picked = null }
        if (o.lang.isNotBlank()) lang = o.lang
        selfVoice = o.selfVoice; selfFace = o.selfFace
        val hasSource = orderUri != null || isHttpsUrl(o.url)
        if (!hasSource) { toast(if (o.self) "Videonun bağlantısını yapıştır ya da telefondan seç" else "Video bağlantısını yapıştır"); continueSelf(); return@LaunchedEffect }
        startWhenReady = true
        continueSelf()
    }

    if (selfMenu) AlertDialog(
        onDismissRequest = { selfMenu = false },
        containerColor = CardColor,
        title = { Text("Benim sesim ve yüzüm", color = TextMain) },
        text = {
            Column {
                Text("Ses: ElevenLabs'teki kaydın" + (voiceRef?.let { " (yedek: " + pickedName(context, it) + ")" } ?: ""), color = TextMuted, fontSize = 13.sp)
                Text("Yüz fotoğrafı: " + (faceRef?.let { pickedName(context, it) } ?: "APEX'teki fotoğrafın"), color = TextMuted, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                SelfOption("Sesim", selfVoice, { selfVoice = !selfVoice }) { selfVoice = true; voicePicker.launch(arrayOf("audio/*", "video/*")) }
                Spacer(Modifier.height(12.dp))
                SelfOption("Yüzüm", selfFace, { selfFace = !selfFace }) { selfFace = true; facePicker.launch(arrayOf("image/*")) }
                Spacer(Modifier.height(12.dp))
                FramedButton("Ses kayıtlarım", Modifier.fillMaxWidth().height(48.dp)) { voiceLib = true }
                Spacer(Modifier.height(20.dp))
                FramedButton("Tamam", Modifier.fillMaxWidth().height(48.dp)) { selfMenu = false }
            }
        },
        confirmButton = {}
    )

    if (voiceLib) VoiceLibraryDialog(token) { voiceLib = false }

    fun download(job: DubJob) {
        if (job.id in dubSaving) { toast("Video indiriliyor, bitince Filmler/APEX'te"); return }
        downloading = job.id
        scope.launch {
            try {
                // Owner 2026-12-18: a dub already on the phone is opened from the phone, never downloaded twice.
                val local = withContext(Dispatchers.IO) { localDubUri(context, prefs, job.id) }
                val uri = local ?: withContext(Dispatchers.IO) {
                    if (!dubSaving.add(job.id)) throw IllegalStateException("Video zaten indiriliyor.")
                    try {
                        downloadDub(context, token, job.id, full = true).also { markDubSaved(prefs, job.id); dropServerDub(prefs, token, job.id) }
                    } finally { dubSaving.remove(job.id) }
                }
                if (local == null) toast("Kaydedildi: Filmler/APEX")
                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (e: android.content.ActivityNotFoundException) {
                toast("Kaydedildi: Filmler/APEX")
            } catch (e: Exception) { fail(e) } finally { downloading = null }
        }
    }

    if (askConsent) AlertDialog(
        onDismissRequest = { askConsent = false },
        containerColor = CardColor,
        title = { Text("Haklar sende mi?", color = TextMain) },
        text = { Text("Videonun ve seslerin hakları sende, ticari olmayan kullanım. Videoya \"Yapay zekâ ile dublajlandı\" etiketi eklenir.", color = TextMuted) },
        confirmButton = { TextButton(onClick = { askConsent = false; prefs.edit().putBoolean(DUB_CONSENT_KEY, true).apply(); start() }) { Text("Evet, başlat", color = AccentBlue) } },
        dismissButton = { TextButton(onClick = { askConsent = false }) { Text("Vazgeç", color = TextMuted) } }
    )

    val urlOk = isHttpsUrl(url) || picked != null
    // Opens as tall as the + sheet every time; a swipe up makes it full screen, a swipe down shrinks it
    // back (and a second swipe down closes the sheet as usual).
    var full by remember { mutableStateOf(false) }
    val fullHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp
    val panelHeight by androidx.compose.animation.core.animateDpAsState(if (full) fullHeight else DubPanelHeight, label = "dubHeight")
    Column(
        Modifier.fillMaxWidth().height(panelHeight).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var total = 0f
                var mine = false
                var passed = false
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    if (mine) { change.consume(); continue }
                    if (passed) continue
                    if (change.isConsumed) { passed = true; continue }   // an inner list is scrolling
                    total += change.positionChange().y
                    if (kotlin.math.abs(total) > viewConfiguration.touchSlop) {
                        val expand = dubSheetSwipe(full, total)
                        if (expand != null) { full = expand; mine = true; change.consume() } else passed = true
                    }
                }
            }
        },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!showJobs || full) {
            // Link pill: paste button on the right, red outline only for a wrong link.
            Row(
                Modifier.fillMaxWidth().height(56.dp).background(ApexCanvas, RoundedCornerShape(18.dp))
                    .border(1.dp, if (url.isNotBlank() && !urlOk) ErrorRed else Color.Transparent, RoundedCornerShape(18.dp))
                    .padding(start = 16.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(if (picked != null) Icons.Outlined.VideoLibrary else Icons.Outlined.Link, contentDescription = null, tint = TextMuted, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) {
                    if (picked != null) Text(pickedLabel, color = TextMain, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    else {
                        if (url.isEmpty()) Text("Video bağlantısı", color = TextMuted, fontSize = 16.sp)
                        androidx.compose.foundation.text.BasicTextField(
                            value = url, onValueChange = { url = it.trim() }, singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 16.sp),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(TextMain), modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                if (picked != null) IconButton(onClick = { picked = null; pickedLabel = "" }, enabled = !busy) {
                    Icon(Icons.Outlined.Close, contentDescription = "Temizle", tint = TextMuted)
                } else if (url.isEmpty()) {
                    IconButton(onClick = { videoPicker.launch("video/*") }) {
                        Icon(Icons.Outlined.FileUpload, contentDescription = "Telefondan video seç", tint = TextMain)
                    }
                    IconButton(onClick = { clipboard.getText()?.text?.trim()?.let { url = it } }) {
                        Icon(Icons.Outlined.ContentPaste, contentDescription = "Yapıştır", tint = TextMain)
                    }
                } else IconButton(onClick = { url = "" }) {
                    Icon(Icons.Outlined.Close, contentDescription = "Temizle", tint = TextMuted)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DubTile(Icons.Outlined.Translate, dubLangLabel(lang), Modifier.weight(1f)) { lang = nextDubLang(lang) }
                DubTile(Icons.Outlined.Person, "Ben", Modifier.weight(1f), active = selfVoice || selfFace) {
                    if (selfVoice || selfFace) selfMenu = true else { selfVoice = true; selfFace = true; continueSelf() }
                }
                DubTile(Icons.Outlined.VideoLibrary, if (jobs.isEmpty()) "İşlerim" else "İşlerim (${jobs.size})", Modifier.weight(1f)) { showJobs = true }
            }
            Button(
                onClick = { start() }, enabled = !busy && urlOk, shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White, disabledContainerColor = ApexCanvas, disabledContentColor = TextMuted),
                modifier = if (full) Modifier.fillMaxWidth().height(72.dp) else Modifier.fillMaxWidth().weight(1f)
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                else Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                Text(phase ?: if (busy) "Başlatılıyor…" else "Dublajı başlat", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (showJobs || full) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!full) IconButton(onClick = { showJobs = false }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Geri", tint = TextMain) }
                else Spacer(Modifier.width(6.dp))
                Text("İşlerim", color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (jobs.isEmpty()) Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.VideoLibrary, contentDescription = "İş yok", tint = CardBorder, modifier = Modifier.size(44.dp))
                }
                val fmt = remember { SimpleDateFormat("d MMM HH:mm", Locale("tr", "TR")) }
                jobs.forEach { job ->
                    val st = statuses[job.id]
                    Row(Modifier.fillMaxWidth().background(ApexCanvas, RoundedCornerShape(18.dp)).padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(job.url.substringAfterLast('/').ifBlank { job.url }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, color = TextMain)
                            Text(fmt.format(Date(job.createdAt)) + " • " + dubStatusLabel(st, System.currentTimeMillis() - job.createdAt),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                                color = if (st?.status == "failed") ErrorRed else if (st?.status == "done") Color(0xFF7BE495) else TextMuted)
                        }
                        if (st?.status == "done" && st.videoReady) FilledIconButton(
                            onClick = { download(job) }, enabled = downloading == null,
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = AccentBlue, contentColor = Color.White)
                        ) {
                            if (downloading == job.id) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                            else Icon(Icons.Outlined.Download, contentDescription = "İndir ve aç")
                        }
                        if (st != null && st.runUrl.isNotBlank()) IconButton(onClick = {
                            try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(st.runUrl))) } catch (_: Exception) {}
                        }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "GitHub'da gör", tint = TextMuted) }
                        if (isFinalDubState(st)) IconButton(onClick = {
                            jobs = jobs - job; saveDubJobs(prefs, jobs); statuses.remove(job.id)
                        }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Sil", tint = TextMuted)
                        } else IconButton(onClick = {
                            // İş sürerken: iptal (GitHub'daki koşu da durur, sonraki dublajlar beklemez).
                            cancelling.add(job.id)
                            scope.launch {
                                try {
                                    val o = withContext(Dispatchers.IO) { apiPost("/dub/${job.id}/cancel", token) }
                                    if (o.optBoolean("cancelled") || !o.has("status")) {
                                        statuses[job.id] = DubJobStatus("failed", conclusion = "cancelled")
                                        toast("Dublaj iptal edildi.")
                                    }
                                } catch (e: Exception) {
                                    toast("İptal edilemedi: ${e.message ?: "bağlantı hatası"}")
                                } finally { cancelling.remove(job.id) }
                            }
                        }, enabled = job.id !in cancelling) {
                            if (job.id in cancelling) CircularProgressIndicator(Modifier.size(18.dp), color = TextMuted, strokeWidth = 2.dp)
                            else Icon(Icons.Outlined.Close, contentDescription = "İptal et", tint = ErrorRed)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Swipe on the dubbing sheet: up while compact → true (full screen), down while full → false
 * (back to the + sheet height), anything else → null (the sheet handles it, e.g. closes).
 */
internal fun dubSheetSwipe(full: Boolean, dy: Float): Boolean? = when {
    dy < 0 && !full -> true
    dy > 0 && full -> false
    else -> null
}

/** A 100 dp tile like the + sheet's Kamera/Fotoğraflar/Dosyalar; [active] adds a blue outline and icon. */
@Composable
internal fun DubTile(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, modifier: Modifier, active: Boolean = false, onClick: () -> Unit) {
    Surface(
        modifier = modifier.height(100.dp), color = ApexCanvas, shape = RoundedCornerShape(20.dp), onClick = onClick,
        border = if (active) androidx.compose.foundation.BorderStroke(1.5.dp, AccentBlue) else null
    ) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, contentDescription = null, tint = if (active) AccentBlue else TextMain, modifier = Modifier.size(26.dp))
            Spacer(Modifier.height(8.dp)); Text(title, color = TextMain, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Owner 2026-12-08: full-width framed toggle ("✓ Sesim") with its "Yedek seç" button inside on the right. */
@Composable
private fun SelfOption(label: String, selected: Boolean, onToggle: () -> Unit, onPick: () -> Unit) {
    val brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFF2F2F2), Color(0xFF9AA0A6), AccentBlue))
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().height(56.dp).clip(shape)
            .background(if (selected) AccentBlue.copy(alpha = 0.22f) else Color.Transparent)
            .border(androidx.compose.foundation.BorderStroke(1.5.dp, brush), shape)
            .clickable(onClick = onToggle).padding(start = 18.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text((if (selected) "✓ " else "") + label, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        FramedButton("Yedek seç", onClick = onPick)
    }
}

/** Owner 2026-12-08: dialog buttons as rounded rectangles with the same gradient frame as the header D | V (`MediaPill`). */
@Composable
internal fun FramedButton(text: String, modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit) {
    val brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFF2F2F2), Color(0xFF9AA0A6), AccentBlue))
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier.height(36.dp).clip(shape).background(if (selected) AccentBlue.copy(alpha = 0.22f) else Color.Transparent).border(androidx.compose.foundation.BorderStroke(1.5.dp, brush), shape)
            .clickable(onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
