package com.apex.app

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File

/** One recording in the owner's voice library (`GET /voice/samples`). */
internal data class VoiceSample(val id: String, val name: String, val bytes: Long, val savedAt: String, val source: String, val eleven: Boolean)

private fun sourceLabel(s: VoiceSample) = when (s.source) {
    "app" -> if (s.eleven) "Telefondan · ElevenLabs'e de eklendi" else "Telefondan"
    "elevenlabs" -> "ElevenLabs"
    "eleven-tts" -> "ElevenLabs'te üretildi"
    "owner-file" -> "Gönderdiğin dosya"
    "saved" -> "Kayıtlı ses"
    else -> s.source
}

private fun voiceRequest(path: String, token: String) = Request.Builder().url(apiUrl(path)).header("Authorization", "Bearer $token")

private fun voiceCall(req: Request): JSONObject = http.newCall(req).execute().use { r ->
    val raw = r.body?.string() ?: "{}"
    if (!r.isSuccessful) throw readError(r.code, raw)
    JSONObject(raw)
}

internal fun loadVoiceSamples(token: String): List<VoiceSample> {
    val arr = voiceCall(voiceRequest("/voice/samples", token).get().build()).optJSONArray("samples") ?: return emptyList()
    return (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        VoiceSample(o.optString("id"), o.optString("name"), o.optLong("bytes"), o.optString("savedAt"), o.optString("source"), o.optBoolean("eleven"))
    }
}

/** Owner 2026-12-08: a recording from the phone goes into the library (and his ElevenLabs voice when the key allows it). */
internal fun uploadVoiceSample(token: String, bytes: ByteArray, mime: String, name: String): Boolean {
    val req = voiceRequest("/voice/samples", token).header("x-apex-name", Uri.encode(name))
        .post(bytes.toRequestBody(mime.toMediaType())).build()
    return voiceCall(req).optBoolean("added")
}

/**
 * "Ses kayıtlarım": every recording of the owner's voice APEX keeps. Record here (up to 3 min), add a file, pull everything from
 * ElevenLabs, delete. Each dub picks the recording whose delivery suits the video (server side, `media/voice_match.py`).
 */
@Composable
internal fun VoiceLibraryDialog(token: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var samples by remember { mutableStateOf<List<VoiceSample>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recFile by remember { mutableStateOf<File?>(null) }
    var recSeconds by remember { mutableIntStateOf(0) }
    fun toast(t: String) = Toast.makeText(context, t, Toast.LENGTH_LONG).show()
    fun fail(e: Exception) = toast((e as? ApiException)?.message ?: "Bağlantı hatası: " + (e.message ?: ""))

    fun reload() = scope.launch {
        try { samples = withContext(Dispatchers.IO) { loadVoiceSamples(token) } } catch (e: Exception) { samples = emptyList(); fail(e) }
    }
    LaunchedEffect(Unit) { reload() }

    fun send(bytes: ByteArray, mime: String, name: String) {
        busy = "Gönderiliyor…"
        scope.launch {
            try {
                val added = withContext(Dispatchers.IO) { uploadVoiceSample(token, bytes, mime, name) }
                toast(if (added) "Ses kaydın eklendi" else "Bu kayıt zaten var")
                reload()
            } catch (e: Exception) { fail(e) } finally { busy = null }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val mime = context.contentResolver.getType(uri) ?: "audio/mpeg"
        val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        when {
            bytes == null -> toast("Dosya açılamadı")
            bytes.size > 25 * 1024 * 1024 -> toast("Dosya 25 MB'tan büyük")
            else -> send(bytes, mime, pickedName(context, uri))
        }
    }

    fun stopRecording(save: Boolean) {
        val rec = recorder ?: return
        recorder = null
        runCatching { rec.stop() }; rec.release()
        val f = recFile
        if (save && f != null && f.length() > 4096 && recSeconds >= 3) send(f.readBytes(), "audio/mp4", "Kayıt " + java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale("tr")).format(java.util.Date()))
        else if (save) toast("Kayıt çok kısa (en az 3 sn)")
        f?.delete()
    }

    fun startRecording() {
        val f = File(context.cacheDir, "ses_kaydi.m4a")
        try {
            val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioChannels(1); rec.setAudioSamplingRate(44_100); rec.setAudioEncodingBitRate(128_000)
            rec.setMaxDuration(180_000)
            rec.setOnInfoListener { _, what, _ -> if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) stopRecording(true) }
            rec.setOutputFile(f.absolutePath)
            rec.prepare(); rec.start()
            recFile = f; recSeconds = 0; recorder = rec
        } catch (e: Exception) { toast("Kayıt başlatılamadı: " + (e.message ?: "")) }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startRecording() else toast("Kayıt için mikrofon izni gerekli")
    }

    LaunchedEffect(recorder) { while (recorder != null) { delay(1000); recSeconds++ } }
    DisposableEffect(Unit) { onDispose { recorder?.let { runCatching { it.stop() }; it.release() }; recorder = null } }

    AlertDialog(
        onDismissRequest = { stopRecording(false); onClose() },
        containerColor = CardColor,
        title = { Text("Ses kayıtlarım", color = TextMain) },
        text = {
            Column {
                Text("Her dublajda videoya en uygun tondaki kaydın seçilir. Sakin, coşkulu, yüksek sesle… farklı kayıtlar ekle.",
                    color = TextMuted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                Text("Anlatım tarzı (senin sesinle): şiir, dublaj ve sesli yanıtlar", color = TextMain, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                VoiceStyleRow()
                Spacer(Modifier.height(12.dp))
                if (recorder != null) {
                    FramedButton("■ Bitir ve gönder (%d:%02d)".format(recSeconds / 60, recSeconds % 60), Modifier.fillMaxWidth().height(48.dp), selected = true) { stopRecording(true) }
                } else {
                    FramedButton("● Ses kaydet", Modifier.fillMaxWidth().height(48.dp)) {
                        if (busy != null) return@FramedButton
                        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FramedButton("Dosya ekle", Modifier.weight(1f)) { if (busy == null && recorder == null) filePicker.launch("audio/*") }
                    FramedButton("ElevenLabs'ten al", Modifier.weight(1f)) {
                        if (busy != null || recorder != null) return@FramedButton
                        busy = "ElevenLabs'ten alınıyor…"
                        scope.launch {
                            try {
                                val r = withContext(Dispatchers.IO) { voiceCall(voiceRequest("/voice/samples/import", token).post(ByteArray(0).toRequestBody(null)).build()) }
                                toast("${r.optInt("added")} yeni kayıt alındı (toplam ${r.optInt("total")})")
                                reload()
                            } catch (e: Exception) { fail(e) } finally { busy = null }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                FramedButton("ElevenLabs'te farklı tonlar üret", Modifier.fillMaxWidth()) {
                    if (busy != null || recorder != null) return@FramedButton
                    busy = "ElevenLabs'te üretiliyor…"
                    scope.launch {
                        try {
                            val r = withContext(Dispatchers.IO) { voiceCall(voiceRequest("/voice/samples/generate", token).post(ByteArray(0).toRequestBody(null)).build()) }
                            toast(if (r.optInt("added") > 0) "${r.optInt("added")} yeni ton üretildi" else "Tonlar zaten var")
                            reload()
                        } catch (e: Exception) { fail(e) } finally { busy = null }
                    }
                }
                busy?.let { Spacer(Modifier.height(10.dp)); Text(it, color = AccentBlue, fontSize = 13.sp) }
                Spacer(Modifier.height(12.dp))
                val list = samples
                when {
                    list == null -> Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = AccentBlue, modifier = Modifier.size(24.dp)) }
                    list.isEmpty() -> Text("Henüz kayıt yok.", color = TextMuted, fontSize = 14.sp)
                    else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                        items(list, key = { it.id }) { s ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.name, color = TextMain, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(sourceLabel(s) + " · " + (s.bytes / 1024) + " KB", color = TextMuted, fontSize = 12.sp)
                                }
                                IconButton(onClick = {
                                    scope.launch {
                                        try {
                                            withContext(Dispatchers.IO) { voiceCall(voiceRequest("/voice/samples/${s.id}", token).delete().build()) }
                                            samples = samples?.filter { it.id != s.id }
                                        } catch (e: Exception) { fail(e) }
                                    }
                                }) { Icon(Icons.Outlined.Delete, contentDescription = "Sil", tint = TextMuted) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                FramedButton("Tamam", Modifier.fillMaxWidth().height(48.dp)) { stopRecording(true); onClose() }
            }
        },
        confirmButton = {}
    )
}
