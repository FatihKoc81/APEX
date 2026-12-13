package com.apex.app

import android.content.ContentValues
import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * "Ş" (owner 2026-12-13): list of well-known poems; "Oku" has the server read the poem in the owner's own cloned voice
 * (`POST /voice/read`, piece by piece), joins the MP3 pieces and saves the file to Music/APEX on the phone, then plays it.
 */
private val uploadHttp by lazy { http.newBuilder().writeTimeout(15, TimeUnit.MINUTES).readTimeout(10, TimeUnit.MINUTES).callTimeout(30, TimeUnit.MINUTES).build() }
private val readHttp by lazy { http.newBuilder().readTimeout(200, TimeUnit.SECONDS).callTimeout(210, TimeUnit.SECONDS).build() }

private fun readPiece(token: String, text: String): ByteArray {
    val req = Request.Builder().url(apiUrl("/voice/read")).header("Authorization", "Bearer $token")
        .post(JSONObject().put("text", text).toString().toRequestBody(JSON_TYPE)).build()
    return readHttp.newCall(req).execute().use { r ->
        if (!r.isSuccessful) throw readError(r.code, r.body?.string() ?: "")
        r.body!!.bytes()
    }
}

/** MP3 pieces are joined frame-wise; an ID3 tag at the start of a later piece is skipped. */
private fun stripId3(b: ByteArray): ByteArray {
    if (b.size < 10 || b[0] != 'I'.code.toByte() || b[1] != 'D'.code.toByte() || b[2] != '3'.code.toByte()) return b
    val size = ((b[6].toInt() and 0x7f) shl 21) or ((b[7].toInt() and 0x7f) shl 14) or ((b[8].toInt() and 0x7f) shl 7) or (b[9].toInt() and 0x7f)
    val start = 10 + size
    return if (start < b.size) b.copyOfRange(start, b.size) else b
}

private fun saveToMusic(context: Context, name: String, data: ByteArray): Uri {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IllegalStateException("Kaydetmek için Android 10 veya üstü gerekli.")
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Audio.Media.DISPLAY_NAME, name)
        put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
        put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/APEX")
        put(MediaStore.Audio.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
        ?: throw IllegalStateException("Ses dosyası kaydedilemedi.")
    try {
        resolver.openOutputStream(uri)?.use { it.write(data) } ?: throw IllegalStateException("Ses dosyası kaydedilemedi.")
        resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
    return uri
}

/** Sends a poem file to `POST /poems/parse` and returns its poems. */
private fun parsePoemFile(context: Context, token: String, uri: Uri): List<Poem> {
    val resolver = context.contentResolver
    val mime = resolver.getType(uri) ?: "application/octet-stream"
    var name = "Dosyadan"
    resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) ?: name }
    var size = -1L
    resolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) size = c.getLong(0) }
    if (size > 200L * 1024 * 1024) throw IllegalStateException("Dosya 200 MB'tan büyük")
    // Streamed, never read whole into memory (owner: files up to 200 MB).
    val body = object : okhttp3.RequestBody() {
        override fun contentType() = mime.toMediaType()
        override fun contentLength() = size
        override fun writeTo(sink: okio.BufferedSink) {
            resolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) { val n = input.read(buf); if (n < 0) break; sink.write(buf, 0, n) }
            } ?: throw java.io.IOException("Dosya açılamadı")
        }
    }
    val req = Request.Builder().url(apiUrl("/poems/parse")).header("Authorization", "Bearer $token")
        .header("x-apex-name", java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20"))
        .post(body).build()
    return uploadHttp.newCall(req).execute().use { r ->
        val raw = r.body?.string() ?: ""
        if (!r.isSuccessful) throw readError(r.code, raw)
        val arr = JSONObject(raw).optJSONArray("poems") ?: org.json.JSONArray()
        (0 until arr.length()).map { i -> arr.getJSONObject(i).let { Poem(it.optString("title"), it.optString("poet"), it.optString("text"), it.optString("category", "Dosyadan")) } }
    }
}

/** Which poems were already read and saved (title|poet → MediaStore uri), so the list shows "▶ Dinle". */
internal object SavedPoems {
    private const val PREF = "apex_poems"
    fun key(p: Poem) = p.title + "|" + p.poet
    fun load(ctx: Context): Map<String, Uri> = try {
        val o = JSONObject(ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("saved", "{}") ?: "{}")
        o.keys().asSequence().associateWith { Uri.parse(o.getString(it)) }
    } catch (_: Exception) { emptyMap() }
    private fun store(ctx: Context, m: Map<String, Uri>): Map<String, Uri> {
        val o = JSONObject(); m.forEach { (k, v) -> o.put(k, v.toString()) }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("saved", o.toString()).apply()
        return m
    }
    fun put(ctx: Context, p: Poem, uri: Uri) = store(ctx, load(ctx) + (key(p) to uri))
    fun remove(ctx: Context, p: Poem) = store(ctx, load(ctx) - key(p))
}

private fun fileName(p: Poem): String {
    val tr = mapOf('ç' to 'c', 'ğ' to 'g', 'ı' to 'i', 'ö' to 'o', 'ş' to 's', 'ü' to 'u', 'Ç' to 'C', 'Ğ' to 'G', 'İ' to 'I', 'Ö' to 'O', 'Ş' to 'S', 'Ü' to 'U')
    val base = p.title.map { tr[it] ?: it }.joinToString("").replace(Regex("[^A-Za-z0-9 ]"), "").trim().replace(Regex("\\s+"), "-")
    return "Siir-$base-${System.currentTimeMillis() / 1000}.mp3"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PoemSheet(token: String, onDismiss: () -> Unit, onAuthLoss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf<Poem?>(null) }
    // Owner 2026-12-13 ("hepsi soluk oluyor", "hangisini okuduğu belli değil", "kaydetme seçeneği çıkmadı"): reading and
    // importing are separate; only the poem being read shows progress; a bar shows the saved file with play/share.
    var busy by remember { mutableStateOf<String?>(null) }      // reading status line
    var reading by remember { mutableStateOf<Poem?>(null) }
    var readStep by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf<String?>(null) }
    var importNote by remember { mutableStateOf<String?>(null) }
    var lastSaved by remember { mutableStateOf<Pair<String, Uri>?>(null) }
    var playing by remember { mutableStateOf(false) }
    var savedMap by remember { mutableStateOf(SavedPoems.load(context)) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Tümü") }
    var imported by remember { mutableStateOf(ImportedPoems.load(context)) }
    val all = remember(imported) { POEMS + imported }
    val categories = remember(all) { listOf("Tümü") + (POEM_CATEGORIES.drop(1) + all.map { it.category }).distinct().filter { c -> all.any { it.category == c } } }
    // Owner 2026-12-13 ("Tek seferde sadece bir"): several files at once, read one after another.
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty() || importing != null) return@rememberLauncherForActivityResult
        scope.launch {
            var added = 0
            val failed = mutableListOf<String>()
            try {
                uris.forEachIndexed { i, uri ->
                    importing = "Şiir dosyası okunuyor ${i + 1}/${uris.size}…"
                    try {
                        val got = withContext(Dispatchers.IO) { parsePoemFile(context, token, uri) }
                        val merged = (imported + got).distinctBy { it.title + "|" + it.text.take(80) }
                        withContext(Dispatchers.IO) { ImportedPoems.save(context, merged) }
                        added += merged.size - imported.size
                        imported = merged
                    } catch (e: ApiException) {
                        if (e.status == 401) { onAuthLoss(); return@launch }
                        failed += (e.message ?: "hata")
                    } catch (e: Exception) {
                        failed += (e.message ?: "hata")
                    }
                }
                val msg = "$added şiir eklendi" + if (failed.isNotEmpty()) " · ${failed.size} dosya okunamadı: ${failed.first()}" else ""
                importNote = msg
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } finally { importing = null }
        }
    }
    var ownText by remember { mutableStateOf("") }
    var writing by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { player?.release() } }

    fun play(uri: Uri) {
        player?.release()
        player = MediaPlayer().apply {
            setDataSource(context, uri)
            setOnCompletionListener { playing = false }
            prepare(); start()
        }
        playing = true
    }

    fun read(p: Poem) {
        reading?.let { if (it != p) Toast.makeText(context, "Önce “${it.title}” bitsin", Toast.LENGTH_SHORT).show(); return }
        val pieces = poemChunks(p.text, 450)
        reading = p
        readStep = "0/${pieces.size}"
        busy = "“${p.title}” · sesin hazırlanıyor (ilk seferde 1-2 dk) 0/${pieces.size}"
        scope.launch {
            try {
                val audio = withContext(Dispatchers.IO) {
                    val out = ByteArrayOutputStream()
                    pieces.forEachIndexed { i, t ->
                        val b = readPiece(token, t)
                        out.write(if (i == 0) b else stripId3(b))
                        withContext(Dispatchers.Main) { readStep = "${i + 1}/${pieces.size}"; busy = "“${p.title}” · sesinle okunuyor ${i + 1}/${pieces.size}" }
                    }
                    out.toByteArray()
                }
                val uri = withContext(Dispatchers.IO) { saveToMusic(context, fileName(p), audio) }
                savedMap = SavedPoems.put(context, p, uri)
                lastSaved = p.title to uri
                play(uri)
            } catch (e: ApiException) {
                if (e.status == 401) onAuthLoss() else Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Okunamadı", Toast.LENGTH_LONG).show()
            } finally { busy = null; reading = null; readStep = "" }
        }
    }

    val back = { if (writing) writing = false else if (open != null) open = null else onDismiss() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(ApexCanvas).statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = back) { Text(if (open != null || writing) "‹ Geri" else "Kapat", color = TextMuted) }
                Spacer(Modifier.weight(1f))
                Text(open?.title ?: if (writing) "Kendi metnin" else "Şiirler", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f)); Spacer(Modifier.width(64.dp))
            }
            val p = open
            if (writing) {
                OutlinedTextField(ownText, { ownText = it }, Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp),
                    placeholder = { Text("Okunacak şiiri buraya yaz ya da yapıştır", color = TextMuted) },
                    textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 16.sp, lineHeight = 24.sp))
                Button(onClick = {
                    val t = ownText.trim()
                    if (t.isNotEmpty()) read(Poem(t.lineSequence().first().take(40), "Kendi metnin", t))
                }, enabled = reading == null && ownText.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)) { Text("Oku ve kaydet", fontSize = 16.sp) }
            } else if (p == null) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
                    placeholder = { Text("Şiir ya da şair ara", color = TextMuted) },
                    textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 15.sp))
                val tr = java.util.Locale("tr", "TR")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    categories.forEach { c ->
                        val n = if (c == "Tümü") all.size else all.count { it.category == c }
                        FilterChip(selected = category == c, onClick = { category = c }, label = { Text("$c ($n)") },
                            colors = FilterChipDefaults.filterChipColors(labelColor = TextMuted, selectedContainerColor = AccentBlue, selectedLabelColor = Color.White))
                    }
                }
                val shown = all.filter { (category == "Tümü" || it.category == category) && (query.isBlank() || (it.title + " " + it.poet).lowercase(tr).contains(query.trim().lowercase(tr))) }
                LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().background(CardColor, RoundedCornerShape(14.dp))
                                .clickable(enabled = importing == null) { picker.launch(arrayOf("text/plain", "application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/msword")) }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("＋ Şiir dosyası ekle", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Text(importing ?: importNote ?: if (imported.isEmpty()) "Şiir kitabı ya da listesi: .txt, .pdf, .docx (birden fazla seçebilirsin)" else "Dosyalardan ${imported.size} şiir eklendi",
                                    color = TextMuted, fontSize = 13.sp)
                            }
                            if (imported.isNotEmpty()) TextButton(onClick = {
                                ImportedPoems.save(context, emptyList()); imported = emptyList(); category = "Tümü"
                            }, enabled = importing == null) { Text("Temizle", color = TextMuted) }
                        }
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().background(CardColor, RoundedCornerShape(14.dp)).clickable { writing = true }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("＋ Kendi şiirini oku", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Text("İstediğin şiiri yapıştır, sesinle kaydedilsin", color = TextMuted, fontSize = 13.sp)
                            }
                        }
                    }
                    items(shown) { poem ->
                        Row(
                            Modifier.fillMaxWidth().background(CardColor, RoundedCornerShape(14.dp)).clickable { open = poem }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(poem.title, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Text(poem.poet, color = TextMuted, fontSize = 13.sp)
                            }
                            val saved = savedMap[SavedPoems.key(poem)]
                            if (saved != null && reading != poem) TextButton(onClick = { lastSaved = poem.title to saved; runCatching { play(saved) }.onFailure {
                                savedMap = SavedPoems.remove(context, poem); Toast.makeText(context, "Kayıt bulunamadı, yeniden oku", Toast.LENGTH_SHORT).show() } }) {
                                Text("▶ Dinle", color = AccentBlue)
                            }
                            Button(onClick = { read(poem) }, colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)) {
                                if (reading == poem) {
                                    CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp)); Text(readStep)
                                } else Text("Oku")
                            }
                        }
                    }
                }
            } else {
                Text(p.poet, color = TextMuted, fontSize = 14.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
                Text(p.text, color = TextMain, fontSize = 16.sp, lineHeight = 24.sp,
                    modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp))
                Button(onClick = { read(p) }, enabled = reading == null, modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)) { Text("Oku ve kaydet", fontSize = 16.sp) }
            }
            busy?.let {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = AccentBlue, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp)); Text(it, color = TextMuted, fontSize = 14.sp)
                }
            }
            lastSaved?.let { (title, uri) ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp).background(CardColor, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("✓ $title", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text("Kaydedildi: Müzik/APEX", color = TextMuted, fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        val pl = player
                        if (playing && pl != null) { pl.pause(); playing = false }
                        else if (pl != null && !playing && pl.currentPosition > 0 && pl.currentPosition < pl.duration) { pl.start(); playing = true }
                        else runCatching { play(uri) }
                    }) { Text(if (playing) "Durdur" else "Oynat", color = AccentBlue) }
                    TextButton(onClick = {
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("audio/mpeg")
                            .putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(android.content.Intent.createChooser(send, "Şiiri paylaş"))
                    }) { Text("Paylaş", color = AccentBlue) }
                }
            }
        }
    }
}
