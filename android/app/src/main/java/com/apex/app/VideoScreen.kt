package com.apex.app

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.CropLandscape
import androidx.compose.material.icons.outlined.CropPortrait
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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

/** A video job this device started (formerly NEXORA). GitHub holds the run; the server keeps nothing. */
val VIDEO_STYLES = listOf("" to "Oto", "kinetic" to "Kinetik", "explainer" to "3D", "story" to "Hikâye")

data class VideoJob(val id: String, val prompt: String, val aspect: String, val createdAt: Long, val publish: Boolean = false)

private const val VIDEO_JOBS_KEY = "video_jobs"
private const val VIDEO_POLL_MS = 15_000L

internal fun loadVideoJobs(prefs: SharedPreferences): List<VideoJob> = try {
    val arr = JSONArray(prefs.getString(VIDEO_JOBS_KEY, "[]") ?: "[]")
    (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        VideoJob(o.getString("id"), o.optString("prompt"), o.optString("aspect", "9:16"), o.optLong("createdAt"), o.optBoolean("publish"))
    }
} catch (_: Exception) { emptyList() }

internal fun saveVideoJobs(prefs: SharedPreferences, jobs: List<VideoJob>) {
    val arr = JSONArray()
    jobs.take(30).forEach { arr.put(JSONObject().put("id", it.id).put("prompt", it.prompt).put("aspect", it.aspect).put("createdAt", it.createdAt).put("publish", it.publish)) }
    prefs.edit().putString(VIDEO_JOBS_KEY, arr.toString()).apply()
}

internal fun videoStatusLabel(s: DubJobStatus?, ageMs: Long): String = when (s?.status) {
    null -> "Durum alınıyor…"
    "pending" -> if (ageMs > 10 * 60_000) "İş başlamadı. GitHub iş akışını kontrol edin." else "Başlatılıyor…"
    "queued" -> "Sırada"
    "running" -> if (s.step.isBlank()) "Hazırlanıyor…" else "Hazırlanıyor: ${s.step}"
    "done" -> if (s.videoReady) "Hazır" else "Bitti ama video bulunamadı (süresi dolmuş olabilir)"
    "failed" -> "Başarısız" + if (s.conclusion.isBlank()) "" else " (${s.conclusion})"
    else -> s.status
}

internal val VIDEO_DURATIONS = listOf(30, 60, 90, 120)
/** Voice tile: Erkek → Kadın → Benim sesim (the owner's own voice, cloned by Chatterbox in the workflow). */
internal fun nextVideoVoice(v: String) = when (v) { "erkek" -> "kadın"; "kadın" -> "benim"; else -> "erkek" }
internal fun videoVoiceLabel(v: String) = when (v) { "kadın" -> "Kadın"; "benim" -> "Sesim"; else -> "Erkek" }
internal const val MY_VOICE_FILE = "my_voice.m4a"
internal const val MY_VOICE_MAX_MS = 40_000

internal fun nextVideoDuration(s: Int) = VIDEO_DURATIONS[(VIDEO_DURATIONS.indexOf(s).coerceAtLeast(0) + 1) % VIDEO_DURATIONS.size]

/** Stylised V for the header (replaces the pen): a wide left blade and a thin right stroke. */
@Composable
fun VeeIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(24.dp)) {
        val u = size.width / 24f
        val blade = Path().apply {
            moveTo(2.2f * u, 4.2f * u); lineTo(7.4f * u, 4.2f * u)
            lineTo(12.9f * u, 17.2f * u); lineTo(11.8f * u, 20.4f * u); close()
        }
        drawPath(blade, color)
        drawLine(color, Offset(12.6f * u, 19.6f * u), Offset(21.2f * u, 3.6f * u), 2.1f * u, StrokeCap.Round)
    }
}

private val HandleBlock = 25.dp      // 8 dp + 5 dp handle + 12 dp, as in the + sheet
private val SheetBottomPad = 8.dp

/**
 * Video sheet: opens at the + sheet's height (280 dp of content); drag it up for full screen,
 * down to shrink it again or close it. Own overlay instead of ModalBottomSheet so the sheet can
 * stop at both heights.
 */
@Composable
fun VideoSheet(token: String, prefs: SharedPreferences, onDismiss: () -> Unit, onAuthLoss: () -> Unit) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = with(density) { (HandleBlock + DubPanelHeight + SheetBottomPad + navInset).toPx() }
        val full = with(density) { (maxHeight - topInset).toPx() }.coerceAtLeast(compact)
        val height = remember { Animatable(0f) }
        var closing by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { height.animateTo(compact, tween(220)) }

        fun close() {
            if (closing) return
            closing = true
            scope.launch { height.animateTo(0f, tween(180)); onDismiss() }
        }
        fun settle(velocity: Float) = scope.launch {
            val h = height.value
            when {
                h < compact * 0.7f || (velocity > 1800f && h <= compact * 1.05f) -> close()
                velocity < -900f -> height.animateTo(full)
                velocity > 900f -> height.animateTo(compact)
                else -> height.animateTo(if (h > (compact + full) / 2) full else compact)
            }
        }
        BackHandler { if (height.value > compact * 1.1f) scope.launch { height.animateTo(compact) } else close() }

        val expanded = height.value > compact * 1.2f
        val scrimAlpha = (height.value / compact).coerceIn(0f, 1f) * 0.45f
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = scrimAlpha))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { close() })
        val drag = rememberDraggableState { delta -> scope.launch { height.snapTo((height.value - delta).coerceIn(0f, full)) } }
        Surface(
            color = CardColor, contentColor = TextMain, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(with(density) { height.value.toDp() })
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .draggable(drag, Orientation.Vertical, onDragStopped = { v -> settle(v) })
        ) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(HandleBlock).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    scope.launch { height.animateTo(if (expanded) compact else full) }
                }, contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.padding(top = 8.dp).width(36.dp).height(5.dp).background(CardBorder, RoundedCornerShape(50)))
                }
                Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp).padding(bottom = SheetBottomPad + navInset)) {
                    VideoPanel(token, prefs, expanded,
                        onExpand = { scope.launch { height.animateTo(if (expanded) compact else full) } },
                        onAuthLoss = { onAuthLoss(); close() })
                }
            }
        }
    }
}

@Composable
private fun VideoPanel(token: String, prefs: SharedPreferences, expanded: Boolean, onExpand: () -> Unit, onAuthLoss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var jobs by remember { mutableStateOf(loadVideoJobs(prefs)) }
    val statuses = remember { mutableStateMapOf<String, DubJobStatus>() }
    var prompt by remember { mutableStateOf(prefs.getString("video_draft", "") ?: "") }
    var aspect by remember { mutableStateOf(prefs.getString("video_aspect", "9:16") ?: "9:16") }
    var duration by remember { mutableIntStateOf(prefs.getInt("video_duration", 60)) }
    var voice by remember { mutableStateOf(prefs.getString("video_voice", "erkek") ?: "erkek") }
    // Üslup: "" = sunucu seçer; kinetic = kinetik yazı (sahibin "Heretic" örneği), explainer = 3D anlatım, story = hikâye.
    var style by remember { mutableStateOf(prefs.getString("video_style", "") ?: "") }
    // "Yayınla": the extra video also goes to the owner's TikTok, Reels and Shorts.
    var publish by remember { mutableStateOf(prefs.getBoolean("video_publish", false)) }
    val publishFailed = remember { mutableStateMapOf<String, Boolean>() }
    // Hourly autopilot (APEX autopilot.yml, on by default); null = not loaded yet.
    var autopilot by remember { mutableStateOf<JSONObject?>(null) }
    var autopilotBusy by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf<String?>(null) }
    // "Benim sesim": a 20–40 s recording of the owner's voice kept on the phone, sent with each job.
    val voiceFile = remember { java.io.File(context.filesDir, MY_VOICE_FILE) }
    var hasVoice by remember { mutableStateOf(voiceFile.length() > 2000) }
    var voiceDialog by remember { mutableStateOf(false) }

    fun toast(t: String) = android.widget.Toast.makeText(context, t, android.widget.Toast.LENGTH_SHORT).show()
    fun fail(e: Exception) {
        if (e is ApiException && e.status == 401) { onAuthLoss(); return }
        toast(e.message ?: "Sunucuya ulaşılamadı.")
    }
    fun save(key: String, value: Any) = prefs.edit().apply {
        when (value) { is Int -> putInt(key, value); is Boolean -> putBoolean(key, value); else -> putString(key, value.toString()) }
    }.apply()

    LaunchedEffect(token) {
        while (true) {
            jobs.filter { !isFinalDubState(statuses[it.id]) }.forEach { job ->
                try {
                    val o = withContext(Dispatchers.IO) { apiGet("/video/${job.id}", token) }
                    statuses[job.id] = DubJobStatus(o.optString("status"), o.optString("step"), o.optString("conclusion"), o.optString("runUrl"), o.optBoolean("videoReady"))
                    if (o.optBoolean("publishFailed")) publishFailed[job.id] = true
                } catch (e: Exception) { fail(e) }
            }
            delay(VIDEO_POLL_MS)
        }
    }

    LaunchedEffect(token, expanded) {
        if (!expanded) return@LaunchedEffect
        try { autopilot = withContext(Dispatchers.IO) { apiGet("/video/autopilot", token) } } catch (e: Exception) { if (e is ApiException && e.status == 401) onAuthLoss() }
    }

    fun switchAutopilot(on: Boolean) {
        autopilotBusy = true
        scope.launch {
            try {
                autopilot = withContext(Dispatchers.IO) {
                    val req = Request.Builder().url(apiUrl("/video/autopilot")).header("Authorization", "Bearer $token")
                        .post(JSONObject().put("enabled", on).toString().toRequestBody(JSON_TYPE)).build()
                    http.newCall(req).execute().use { r ->
                        val raw = r.body?.string() ?: "{}"
                        if (!r.isSuccessful) throw readError(r.code, raw)
                        JSONObject(raw)
                    }
                }
                toast(if (on) "Otomatik video açık (4 saatte bir)" else "Otomatik video kapalı")
            } catch (e: Exception) { fail(e) } finally { autopilotBusy = false }
        }
    }

    fun start() {
        if (voice == "benim" && !hasVoice) { voiceDialog = true; return }
        busy = true
        val text = prompt.trim()
        val body = JSONObject().put("prompt", text).put("aspect", aspect).put("durationSeconds", duration).put("voice", voice).put("publish", publish)
            .apply { if (style.isNotEmpty()) put("style", style) }
        scope.launch {
            try {
                val id = withContext(Dispatchers.IO) {
                    if (voice == "benim") body.put("voiceSampleUrl", uploadVoiceSample(token, voiceFile))
                    val req = Request.Builder().url(apiUrl("/video")).header("Authorization", "Bearer $token")
                        .post(body.toString().toRequestBody(JSON_TYPE)).build()
                    http.newCall(req).execute().use { r ->
                        val raw = r.body?.string() ?: "{}"
                        if (!r.isSuccessful) throw readError(r.code, raw)
                        JSONObject(raw).getString("id")
                    }
                }
                jobs = listOf(VideoJob(id, text, aspect, System.currentTimeMillis(), publish)) + jobs; saveVideoJobs(prefs, jobs)
                statuses[id] = DubJobStatus("pending")
                prompt = ""; save("video_draft", "")
                toast(if (publish) "Video hazırlanıyor, hesaplarına yüklenecek" else "Video hazırlanıyor")
                if (!expanded) onExpand()
            } catch (e: Exception) { fail(e) } finally { busy = false }
        }
    }

    fun download(job: VideoJob) {
        downloading = job.id
        scope.launch {
            try {
                val uri = withContext(Dispatchers.IO) { downloadToMovies(context, token, "/video/${job.id}/file", "APEX-video-${job.id}.mp4") }
                toast("Kaydedildi: Filmler/APEX")
                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (_: android.content.ActivityNotFoundException) {
                toast("Kaydedildi: Filmler/APEX")
            } catch (e: Exception) { fail(e) } finally { downloading = null }
        }
    }

    if (voiceDialog) MyVoiceDialog(voiceFile, hasVoice, onSaved = { hasVoice = true; toast("Sesin kaydedildi; videolar bu sesle anlatılacak") },
        onDismiss = { voiceDialog = false; if (!hasVoice && voice == "benim") { voice = "erkek"; save("video_voice", voice) } })

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Prompt pill, like the dubbing link pill.
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).background(ApexCanvas, RoundedCornerShape(18.dp)).padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Outlined.Lightbulb, contentDescription = null, tint = TextMuted, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                if (prompt.isEmpty()) Text("Video konusu", color = TextMuted, fontSize = 16.sp)
                androidx.compose.foundation.text.BasicTextField(
                    value = prompt, onValueChange = { prompt = it.take(1500); save("video_draft", prompt) },
                    maxLines = if (expanded) 6 else 2,
                    textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 16.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(TextMain), modifier = Modifier.fillMaxWidth()
                )
            }
            if (prompt.isNotEmpty()) IconButton(onClick = { prompt = ""; save("video_draft", "") }) {
                Icon(Icons.Outlined.Close, contentDescription = "Temizle", tint = TextMuted)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DubTile(if (aspect == "16:9") Icons.Outlined.CropLandscape else Icons.Outlined.CropPortrait, aspect, Modifier.weight(1f)) {
                aspect = if (aspect == "16:9") "9:16" else "16:9"; save("video_aspect", aspect)
            }
            DubTile(Icons.Outlined.Timer, "$duration sn", Modifier.weight(1f)) { duration = nextVideoDuration(duration); save("video_duration", duration) }
            DubTile(Icons.Outlined.RecordVoiceOver, videoVoiceLabel(voice), Modifier.weight(1f), active = voice == "benim") {
                voice = nextVideoVoice(voice); save("video_voice", voice)
                if (voice == "benim") voiceDialog = true
            }
            DubTile(Icons.Outlined.TextFields, VIDEO_STYLES.firstOrNull { it.first == style }?.second ?: "Oto", Modifier.weight(1f), active = style.isNotEmpty()) {
                style = VIDEO_STYLES[(VIDEO_STYLES.indexOfFirst { it.first == style } + 1) % VIDEO_STYLES.size].first; save("video_style", style)
            }
            DubTile(if (publish) Icons.Outlined.CloudUpload else Icons.Outlined.CloudOff, if (publish) "Yayınla" else "Yayınlama", Modifier.weight(1f), active = publish) {
                publish = !publish; save("video_publish", publish)
                toast(if (publish) "TikTok, Reels ve Shorts'a herkese açık yüklenecek" else "Yalnızca video hazırlanacak")
            }
            DubTile(Icons.Outlined.VideoLibrary, if (jobs.isEmpty()) "İşlerim" else "İşlerim (${jobs.size})", Modifier.weight(1f), active = expanded) { onExpand() }
        }
        Button(
            onClick = { start() }, enabled = !busy, shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White, disabledContainerColor = ApexCanvas, disabledContentColor = TextMuted),
            modifier = Modifier.fillMaxWidth().then(if (expanded) Modifier.height(64.dp) else Modifier.weight(1f))
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
            else Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(if (busy) "Başlatılıyor…" else "Videoyu oluştur", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        if (expanded) Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AutopilotRow(autopilot, autopilotBusy) { switchAutopilot(it) }
            if (jobs.isEmpty()) Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.VideoLibrary, contentDescription = "İş yok", tint = CardBorder, modifier = Modifier.size(48.dp))
            }
            val fmt = remember { SimpleDateFormat("d MMM HH:mm", Locale("tr", "TR")) }
            jobs.forEach { job ->
                val st = statuses[job.id]
                Row(Modifier.fillMaxWidth().background(ApexCanvas, RoundedCornerShape(18.dp)).padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (job.aspect == "16:9") Icons.Outlined.CropLandscape else Icons.Outlined.CropPortrait, contentDescription = job.aspect, tint = TextMuted, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(job.prompt.ifBlank { "Serbest konu" }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, color = TextMain)
                        Text(fmt.format(Date(job.createdAt)) + " • " + videoStatusLabel(st, System.currentTimeMillis() - job.createdAt) + publishNote(job.publish, st, publishFailed[job.id] == true),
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
                    IconButton(onClick = { jobs = jobs - job; saveVideoJobs(prefs, jobs); statuses.remove(job.id) }) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Listeden kaldır", tint = TextMuted)
                    }
                }
            }
        }
    }
}

/**
 * Records (or picks) the owner's voice sample. Chatterbox uses about 10 s of it, so 20–40 s of clear, natural
 * speech in a quiet room is enough; the file stays on the phone and goes up with each "Benim sesim" job.
 */
@Composable
private fun MyVoiceDialog(file: java.io.File, hasVoice: Boolean, onSaved: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var recorder by remember { mutableStateOf<android.media.MediaRecorder?>(null) }
    var startedAt by remember { mutableLongStateOf(0L) }
    var elapsed by remember { mutableIntStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }
    val tmp = remember { java.io.File(context.cacheDir, "my_voice_rec.m4a") }

    fun stop(keep: Boolean) {
        val rec = recorder ?: return
        recorder = null
        val ms = System.currentTimeMillis() - startedAt
        try { rec.stop() } catch (_: Exception) { tmp.delete() }
        rec.release()
        if (!keep) { tmp.delete(); return }
        if (ms < 8_000 || tmp.length() < 2000) { note = "Çok kısa: en az 10 saniye konuş."; tmp.delete(); return }
        tmp.copyTo(file, overwrite = true); tmp.delete()
        onSaved(); onDismiss()
    }
    fun record() {
        try {
            val rec = if (android.os.Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(context) else @Suppress("DEPRECATION") android.media.MediaRecorder()
            rec.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
            rec.setAudioChannels(1); rec.setAudioSamplingRate(44_100); rec.setAudioEncodingBitRate(128_000)
            rec.setMaxDuration(MY_VOICE_MAX_MS)
            rec.setOutputFile(tmp.absolutePath)
            rec.setOnInfoListener { _, what, _ -> if (what == android.media.MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) scope.launch { stop(true) } }
            rec.prepare(); rec.start()
            recorder = rec; startedAt = System.currentTimeMillis(); elapsed = 0; note = null
        } catch (e: Exception) { note = "Mikrofon açılamadı." }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) record() else note = "Mikrofon izni gerekli."
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
            if (file.length() > 25L * 1024 * 1024) { file.delete(); note = "Dosya çok büyük (en çok 25 MB)." }
            else { onSaved(); onDismiss() }
        } catch (_: Exception) { note = "Dosya okunamadı." }
    }
    LaunchedEffect(recorder) { while (recorder != null) { elapsed = ((System.currentTimeMillis() - startedAt) / 1000).toInt(); delay(250) } }
    DisposableEffect(Unit) { onDispose { recorder?.let { try { it.stop() } catch (_: Exception) {}; it.release() }; recorder = null } }

    AlertDialog(
        onDismissRequest = { stop(false); onDismiss() },
        containerColor = ApexCanvas,
        title = { Text("Benim sesim", color = TextMain) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (recorder != null) "Kaydediliyor… $elapsed sn / ${MY_VOICE_MAX_MS / 1000} sn"
                    else "Sessiz bir yerde, doğal anlatıcı sesinle 20–40 saniye konuş (ör. bir paragraf oku). Videolar bu sesle anlatılır.",
                    color = TextMain, fontSize = 15.sp
                )
                if (hasVoice && recorder == null) Text("Kayıtlı bir sesin var; yenisi onun yerine geçer.", color = TextMuted, fontSize = 13.sp)
                note?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (recorder != null) stop(true)
                else if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) record()
                else permission.launch(android.Manifest.permission.RECORD_AUDIO)
            }) { Text(if (recorder != null) "Bitir" else if (hasVoice) "Yeniden kaydet" else "Kaydet", color = AccentBlue) }
        },
        dismissButton = {
            Row {
                if (recorder == null) TextButton(onClick = { picker.launch("audio/*") }) { Text("Dosya seç", color = TextMuted) }
                TextButton(onClick = { stop(false); onDismiss() }) { Text(if (hasVoice && recorder == null) "Kayıtlıyı kullan" else "Vazgeç", color = TextMuted) }
            }
        }
    )
}

internal fun publishNote(asked: Boolean, s: DubJobStatus?, failed: Boolean): String = when {
    !asked -> ""
    failed -> " • yükleme başarısız"
    s?.status == "done" -> " • hesaplara yüklendi"
    s?.status == "failed" -> ""
    else -> " • yüklenecek"
}

// "Otomatik video": every 4 hours a new video goes to TikTok, Reels and Shorts (autopilot.yml).
@Composable
private fun AutopilotRow(info: JSONObject?, busy: Boolean, onSwitch: (Boolean) -> Unit) {
    val available = info?.optBoolean("available", false) == true
    val enabled = info?.optBoolean("enabled", false) == true
    val last = info?.optJSONArray("runs")?.optJSONObject(0)
    val sub = when {
        info == null -> "Yükleniyor…"
        !available -> "Henüz kurulmadı"
        last == null -> if (enabled) "4 saatte bir TikTok, Reels, Shorts" else "Kapalı"
        else -> "Son: " + autopilotWhen(last.optString("at")) + " • " + when (last.optString("status")) {
            "done" -> "yüklendi"; "failed" -> "başarısız"; "running" -> "hazırlanıyor"; else -> "sırada"
        }
    }
    Row(Modifier.fillMaxWidth().background(ApexCanvas, RoundedCornerShape(18.dp)).padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Schedule, contentDescription = null, tint = if (enabled) AccentBlue else TextMuted, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Otomatik video", fontSize = 15.sp, color = TextMain)
            Text(sub, fontSize = 12.sp, color = if (last?.optString("status") == "failed") ErrorRed else TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = AccentBlue, strokeWidth = 2.dp)
        else Switch(checked = enabled, enabled = available, onCheckedChange = onSwitch,
            colors = SwitchDefaults.colors(checkedTrackColor = AccentBlue, checkedThumbColor = Color.White))
    }
}

internal fun autopilotWhen(iso: String): String = try {
    val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
    SimpleDateFormat("HH:mm", Locale("tr", "TR")).format(f.parse(iso)!!)
} catch (_: Exception) { "—" }
