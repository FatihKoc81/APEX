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
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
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

    // ---- Owner 2026-12-13 16:26 (screenshot "Böyle olsun Ş butonu"): dark-navy + gold design with the owner's banner,
    // search pill with mic, icon chips, two action cards, poem rows with picture / ▶ / Oku / bookmark, bottom tabs.
    var tab by remember { mutableStateOf(0) }          // 0 Ana Sayfa, 1 Şairler, 2 Kategoriler, 3 Favoriler, 4 İndirilenler
    var favs by remember { mutableStateOf(PoemFavorites.load(context)) }
    var menuOpen by remember { mutableStateOf(false) }
    var seenNote by remember { mutableStateOf<String?>(null) }
    val voiceSearch = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { query = it; tab = 0 }
    }
    fun toggleFav(p: Poem) { favs = PoemFavorites.toggle(context, p) }
    fun listen(p: Poem) {
        val saved = savedMap[SavedPoems.key(p)] ?: return
        lastSaved = p.title to saved
        runCatching { play(saved) }.onFailure { savedMap = SavedPoems.remove(context, p); Toast.makeText(context, "Kayıt bulunamadı, yeniden oku", Toast.LENGTH_SHORT).show() }
    }

    val back = { if (writing) writing = false else if (open != null) open = null else if (tab != 0) tab = 0 else onDismiss() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(SiirBg)) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                val p = open
                if (writing || p != null) {
                    // Detail / own text: simple dark page in the same colours.
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = back) { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.ArrowBack, "Geri", tint = SiirGold) }
                        Text(p?.title ?: "Kendi Şiirini Oku", color = TextMain, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                            modifier = Modifier.weight(1f))
                        if (p != null) IconButton(onClick = { toggleFav(p) }) {
                            Icon(if (PoemFavorites.key(p) in favs) androidx.compose.material.icons.Icons.Filled.Bookmark else androidx.compose.material.icons.Icons.Outlined.BookmarkBorder,
                                "Favori", tint = SiirGold)
                        }
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                        if (p != null) {
                            Text(p.poet, color = SiirGold, fontSize = 14.sp)
                            Text(p.text, color = TextMain, fontSize = 17.sp, lineHeight = 26.sp,
                                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp))
                        } else {
                            OutlinedTextField(ownText, { ownText = it }, Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp),
                                placeholder = { Text("Okunacak şiiri buraya yaz ya da yapıştır", color = TextMuted) },
                                textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 16.sp, lineHeight = 24.sp),
                                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = SiirGold, unfocusedBorderColor = SiirLine, cursorColor = SiirGold))
                        }
                        Button(onClick = {
                            if (p != null) read(p) else ownText.trim().takeIf { it.isNotEmpty() }?.let { t -> read(Poem(t.lineSequence().first().take(40), "Kendi metnin", t)) }
                        }, enabled = reading == null && (p != null || ownText.isNotBlank()), modifier = Modifier.fillMaxWidth().height(54.dp),
                            shape = RoundedCornerShape(27.dp), colors = ButtonDefaults.buttonColors(containerColor = SiirBlue, contentColor = Color.White)) {
                            Icon(androidx.compose.material.icons.Icons.Outlined.RecordVoiceOver, null); Spacer(Modifier.width(8.dp))
                            Text("Sesimle oku ve kaydet", fontSize = 16.sp)
                        }
                    }
                } else {
                    val tr = java.util.Locale("tr", "TR")
                    val q = query.trim().lowercase(tr)
                    val base = when (tab) { 3 -> all.filter { PoemFavorites.key(it) in favs }; 4 -> all.filter { SavedPoems.key(it) in savedMap }; else -> all }
                    val shown = base.filter { (category == "Tümü" || it.category == category) && (q.isEmpty() || (it.title + " " + it.poet).lowercase(tr).contains(q)) }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
                        item {
                            // Banner (owner's picture) with working buttons drawn over its three icons.
                            BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(841f / 307f)) {
                                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.siir_banner), null,
                                    Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                                val w = maxWidth; val h = maxHeight
                                @Composable fun TopIcon(x: Float, icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, dot: Boolean = false, onClick: () -> Unit) {
                                    Box(Modifier.offset(x = w * x, y = h * 0.095f).size(w * 0.092f).background(Color(0xFF232836), RoundedCornerShape(14.dp))
                                        .clickable(onClick = onClick), contentAlignment = Alignment.Center) {
                                        Icon(icon, desc, tint = Color.White, modifier = Modifier.size(w * 0.045f))
                                        if (dot) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(8.dp).background(Color(0xFFE53935), androidx.compose.foundation.shape.CircleShape))
                                    }
                                }
                                TopIcon(0.655f, androidx.compose.material.icons.Icons.Outlined.BookmarkBorder, "Favoriler") { tab = 3 }
                                TopIcon(0.768f, androidx.compose.material.icons.Icons.Outlined.Notifications, "Bildirimler", dot = importNote != null && importNote != seenNote) {
                                    seenNote = importNote
                                    Toast.makeText(context, importNote ?: busy ?: "Yeni bildirim yok", Toast.LENGTH_LONG).show()
                                }
                                Box(Modifier.offset(x = w * 0.881f, y = h * 0.095f)) {
                                    TopIcon(0f, androidx.compose.material.icons.Icons.Outlined.Settings, "Ayarlar") { menuOpen = true }
                                    DropdownMenu(menuOpen, { menuOpen = false }) {
                                        DropdownMenuItem(text = { Text("Eklenen şiirleri temizle (${imported.size})") }, enabled = imported.isNotEmpty() && importing == null, onClick = {
                                            ImportedPoems.save(context, emptyList()); imported = emptyList(); category = "Tümü"; importNote = null; menuOpen = false })
                                        DropdownMenuItem(text = { Text("Kapat") }, onClick = { menuOpen = false; onDismiss() })
                                    }
                                }
                            }
                        }
                        item {
                            // Search pill with voice search.
                            Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(56.dp)
                                .background(Color(0xFF1A2130), RoundedCornerShape(28.dp))
                                .border(1.dp, SiirLine, RoundedCornerShape(28.dp)).padding(start = 18.dp, end = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(androidx.compose.material.icons.Icons.Outlined.Search, null, tint = TextMain)
                                Spacer(Modifier.width(12.dp))
                                Box(Modifier.weight(1f)) {
                                    if (query.isEmpty()) Text("Şiir veya şair ara...", color = TextMuted, fontSize = 16.sp)
                                    androidx.compose.foundation.text.BasicTextField(query, { query = it }, singleLine = true,
                                        textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 16.sp),
                                        cursorBrush = androidx.compose.ui.graphics.SolidColor(SiirGold), modifier = Modifier.fillMaxWidth())
                                }
                                IconButton(onClick = {
                                    if (query.isNotEmpty()) query = "" else runCatching {
                                        voiceSearch.launch(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "tr-TR"))
                                    }
                                }) { Icon(if (query.isNotEmpty()) androidx.compose.material.icons.Icons.Outlined.Close else androidx.compose.material.icons.Icons.Outlined.Mic, "Sesle ara", tint = TextMain) }
                            }
                        }
                        item {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                categories.forEach { c ->
                                    val n = if (c == "Tümü") base.size else base.count { it.category == c }
                                    val sel = category == c
                                    Row(Modifier.height(44.dp)
                                        .background(if (sel) androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFFF5C76A), Color(0xFFD9982E)))
                                            else androidx.compose.ui.graphics.SolidColor(Color(0xFF151B27)), RoundedCornerShape(16.dp))
                                        .border(1.dp, if (sel) Color(0xFFF5C76A) else SiirLine, RoundedCornerShape(16.dp))
                                        .clickable { category = c }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(categoryIcon(c), null, tint = if (sel) Color(0xFF2A1C05) else TextMain, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("$c ($n)", color = if (sel) Color(0xFF2A1C05) else TextMain, fontSize = 15.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                                    }
                                }
                            }
                        }
                        if (tab == 0) item {
                            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                ActionCard(Modifier.weight(1f), listOf(Color(0xFF3B2160), Color(0xFF221436)), Color(0xFF8E63D6),
                                    androidx.compose.material.icons.Icons.Outlined.AutoStories, "Şiir Dosyası Ekle",
                                    importing ?: importNote ?: "Cihazından şiir dosyası yükle (TXT, PDF, DOCX, EPUB)") {
                                    if (importing == null) picker.launch(arrayOf("text/plain", "application/pdf", "application/epub+zip",
                                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/msword", "application/octet-stream"))
                                }
                                ActionCard(Modifier.weight(1f), listOf(Color(0xFF0F3566), Color(0xFF0A1D3A)), Color(0xFF2F7DEB),
                                    androidx.compose.material.icons.Icons.Outlined.Mic, "Kendi Şiirini Oku", "Şiirini seslendir, kaydet ve paylaş") { writing = true }
                            }
                        }
                        item {
                            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(androidx.compose.material.icons.Icons.Outlined.HistoryEdu, null, tint = SiirGold, modifier = Modifier.size(26.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(when (tab) { 1 -> "Şairler"; 2 -> "Kategoriler"; 3 -> "Favoriler"; 4 -> "İndirilenler"; else -> if (category == "Tümü" && q.isEmpty()) "Son Eklenen Şiirler" else "Şiirler" },
                                    color = TextMain, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                if (tab == 0 && (category != "Tümü" || q.isNotEmpty())) TextButton(onClick = { category = "Tümü"; query = "" }) { Text("Tümünü Gör ›", color = SiirGold) }
                            }
                        }
                        when (tab) {
                            1 -> items(shown.groupBy { it.poet }.toList().sortedByDescending { it.second.size }) { (poet, list) ->
                                SiirRowShell(onClick = { query = poet; tab = 0 }) {
                                    Icon(androidx.compose.material.icons.Icons.Outlined.Person, null, tint = SiirGold, modifier = Modifier.size(28.dp))
                                    Spacer(Modifier.width(14.dp))
                                    Text(poet, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    Text("${list.size} şiir", color = TextMuted, fontSize = 14.sp)
                                }
                            }
                            2 -> items(categories.drop(1)) { c ->
                                SiirRowShell(onClick = { category = c; tab = 0 }) {
                                    Icon(categoryIcon(c), null, tint = SiirGold, modifier = Modifier.size(28.dp))
                                    Spacer(Modifier.width(14.dp))
                                    Text(c, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    Text("${all.count { it.category == c }} şiir", color = TextMuted, fontSize = 14.sp)
                                }
                            }
                            else -> {
                                if (shown.isEmpty()) item {
                                    Text(when (tab) { 3 -> "Henüz favori yok. Şiirin yanındaki işarete bas."; 4 -> "Henüz kaydedilen şiir yok. Bir şiirde “Oku”ya bas."; else -> "Şiir bulunamadı." },
                                        color = TextMuted, fontSize = 15.sp, modifier = Modifier.padding(24.dp))
                                }
                                items(shown) { poem ->
                                    val saved = SavedPoems.key(poem) in savedMap
                                    SiirRowShell(onClick = { open = poem }, padded = false) {
                                        PoemThumb(poem)
                                        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp)) {
                                            Text(poem.title, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, lineHeight = 21.sp)
                                            Spacer(Modifier.height(4.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(androidx.compose.material.icons.Icons.Outlined.Person, null, tint = TextMuted, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.width(5.dp)); Text(poem.poet, color = TextMuted, fontSize = 14.sp, maxLines = 1)
                                            }
                                        }
                                        // ▶ plays the saved recording (gold when there is one).
                                        Box(Modifier.size(38.dp).border(1.5.dp, if (saved) SiirGold else SiirLine, androidx.compose.foundation.shape.CircleShape)
                                            .clickable { if (saved) listen(poem) else Toast.makeText(context, "Önce “Oku”ya bas, sesinle kaydedilsin", Toast.LENGTH_SHORT).show() },
                                            contentAlignment = Alignment.Center) {
                                            Icon(androidx.compose.material.icons.Icons.Filled.PlayArrow, "Dinle", tint = if (saved) SiirGold else TextMuted, modifier = Modifier.size(22.dp))
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Row(Modifier.height(40.dp)
                                            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF1E66D0), Color(0xFF124496))), RoundedCornerShape(20.dp))
                                            .border(1.dp, Color(0xFF3D8BFF), RoundedCornerShape(20.dp))
                                            .clickable { read(poem) }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                            if (reading == poem) {
                                                CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                                Spacer(Modifier.width(6.dp)); Text(readStep, color = Color.White, fontSize = 15.sp)
                                            } else {
                                                Icon(androidx.compose.material.icons.Icons.Outlined.MenuBook, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp)); Text("Oku", color = Color.White, fontSize = 15.sp)
                                            }
                                        }
                                        IconButton(onClick = { toggleFav(poem) }) {
                                            Icon(if (PoemFavorites.key(poem) in favs) androidx.compose.material.icons.Icons.Filled.Bookmark else androidx.compose.material.icons.Icons.Outlined.BookmarkBorder,
                                                "Favori", tint = if (PoemFavorites.key(poem) in favs) SiirGold else TextMain)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                busy?.let {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = SiirGold, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp)); Text(it, color = TextMuted, fontSize = 14.sp)
                    }
                }
                lastSaved?.let { (title, uri) ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).background(Color(0xFF151B27), RoundedCornerShape(16.dp))
                        .border(1.dp, SiirLine, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("✓ $title", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text("Kaydedildi: Müzik/APEX", color = TextMuted, fontSize = 12.sp)
                        }
                        TextButton(onClick = {
                            val pl = player
                            if (playing && pl != null) { pl.pause(); playing = false }
                            else if (pl != null && !playing && pl.currentPosition > 0 && pl.currentPosition < pl.duration) { pl.start(); playing = true }
                            else runCatching { play(uri) }
                        }) { Text(if (playing) "Durdur" else "Oynat", color = SiirGold) }
                        TextButton(onClick = {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("audio/mpeg")
                                .putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(android.content.Intent.createChooser(send, "Şiiri paylaş"))
                        }) { Text("Paylaş", color = SiirGold) }
                    }
                }
                if (open == null && !writing) {
                    // Bottom tabs.
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).height(70.dp)
                        .background(Color(0xFF111724), RoundedCornerShape(22.dp)).border(1.dp, Color(0x55C9A055), RoundedCornerShape(22.dp)).padding(5.dp)) {
                        listOf(
                            Triple("Ana Sayfa", androidx.compose.material.icons.Icons.Outlined.Home, 0),
                            Triple("Şairler", androidx.compose.material.icons.Icons.Outlined.MenuBook, 1),
                            Triple("Kategoriler", androidx.compose.material.icons.Icons.Outlined.GridView, 2),
                            Triple("Favoriler", androidx.compose.material.icons.Icons.Outlined.FavoriteBorder, 3),
                            Triple("İndirilenler", androidx.compose.material.icons.Icons.Outlined.Download, 4),
                        ).forEach { (label, icon, i) ->
                            val sel = tab == i
                            Column(Modifier.weight(1f).fillMaxHeight()
                                .background(if (sel) androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF8A6526), Color(0xFF4A3412)))
                                    else androidx.compose.ui.graphics.SolidColor(Color.Transparent), RoundedCornerShape(18.dp))
                                .clickable { tab = i }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Icon(icon, label, tint = if (sel) Color(0xFFF5C76A) else TextMain, modifier = Modifier.size(24.dp))
                                Text(label, color = if (sel) Color(0xFFF5E2B8) else TextMain, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val SiirBg = Color(0xFF0A0F1A)
private val SiirGold = Color(0xFFE8B04B)
private val SiirBlue = Color(0xFF1E66D0)
private val SiirLine = Color(0xFF2E3647)

private fun categoryIcon(c: String): androidx.compose.ui.graphics.vector.ImageVector = when (c) {
    "Tümü" -> androidx.compose.material.icons.Icons.Outlined.GridView
    "Milli" -> androidx.compose.material.icons.Icons.Outlined.Flag
    "Tasavvuf" -> androidx.compose.material.icons.Icons.Outlined.SelfImprovement
    "Divan" -> androidx.compose.material.icons.Icons.Outlined.HistoryEdu
    "Aşk", "Aşk ve Doğa" -> androidx.compose.material.icons.Icons.Outlined.FavoriteBorder
    else -> androidx.compose.material.icons.Icons.Outlined.AutoStories
}

private val POEM_PICTURES = mapOf(
    "İstiklal Marşı" to R.drawable.siir_istiklal,
    "Çanakkale Şehitlerine (son bölüm)" to R.drawable.siir_canakkale,
    "Çanakkale Şehitlerine (ilk bölüm)" to R.drawable.siir_canakkale,
    "Ben Yürürüm Yane Yane" to R.drawable.siir_yunus1,
    "Dağlar ile Taşlar ile" to R.drawable.siir_yunus2,
    "Beni Candan Usandırdı" to R.drawable.siir_fuzuli,
)

@Composable
private fun PoemThumb(p: Poem) {
    val shape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)
    val pic = POEM_PICTURES[p.title]
    if (pic != null) {
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(pic), null,
            Modifier.width(104.dp).height(86.dp).clip(shape), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    } else {
        // No picture: a gradient tile by category, so every row keeps the same shape.
        val hue = (p.category.hashCode() and 0xFF) / 255f * 360f
        Box(Modifier.width(104.dp).height(86.dp).clip(shape)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color.hsv(hue, 0.55f, 0.45f), Color(0xFF141A26)))),
            contentAlignment = Alignment.Center) {
            Icon(categoryIcon(p.category), null, tint = Color(0xCCF5E2B8), modifier = Modifier.size(34.dp))
        }
    }
}

@Composable
private fun SiirRowShell(onClick: () -> Unit, padded: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()
        .background(Color(0xFF131A27), RoundedCornerShape(18.dp)).border(1.dp, SiirLine, RoundedCornerShape(18.dp))
        .clickable(onClick = onClick).then(if (padded) Modifier.padding(16.dp) else Modifier.padding(end = 4.dp)),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
private fun ActionCard(modifier: Modifier, colors: List<Color>, edge: Color, icon: androidx.compose.ui.graphics.vector.ImageVector,
                       title: String, sub: String, onClick: () -> Unit) {
    Column(modifier.height(150.dp).background(androidx.compose.ui.graphics.Brush.linearGradient(colors), RoundedCornerShape(20.dp))
        .border(1.dp, edge, RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(14.dp)) {
        Box(Modifier.size(46.dp).background(edge.copy(alpha = 0.55f), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.weight(1f))
        Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(sub, color = Color(0xFFD5DAE5), fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2)
    }
}

/** Bookmarked poems (title|poet), prefs `apex_poems`. */
internal object PoemFavorites {
    fun key(p: Poem) = p.title + "|" + p.poet
    fun load(ctx: Context): Set<String> = ctx.getSharedPreferences("apex_poems", Context.MODE_PRIVATE).getStringSet("favs", emptySet())!!.toSet()
    fun toggle(ctx: Context, p: Poem): Set<String> {
        val cur = load(ctx); val next = if (key(p) in cur) cur - key(p) else cur + key(p)
        ctx.getSharedPreferences("apex_poems", Context.MODE_PRIVATE).edit().putStringSet("favs", next).apply()
        return next
    }
}
