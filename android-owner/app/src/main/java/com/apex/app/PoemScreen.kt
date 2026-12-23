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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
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
private val readHttp by lazy { http.newBuilder().readTimeout(300, TimeUnit.SECONDS).callTimeout(310, TimeUnit.SECONDS).build() }

internal fun readPiece(token: String, text: String, style: String = "siir"): ByteArray {
    val req = Request.Builder().url(apiUrl("/voice/read")).header("Authorization", "Bearer $token")
        .post(JSONObject().put("text", text).put("style", style).apply { if (VoiceStylePref.current.isNotBlank()) put("voiceStyle", VoiceStylePref.current) }.toString().toRequestBody(JSON_TYPE)).build()
    return readHttp.newCall(req).execute().use { r ->
        if (!r.isSuccessful) throw readError(r.code, r.body?.string() ?: "")
        r.body!!.bytes()
    }
}

/** MP3 pieces are joined frame-wise; an ID3 tag at the start of a later piece is skipped. */
internal fun stripId3(b: ByteArray): ByteArray {
    if (b.size < 10 || b[0] != 'I'.code.toByte() || b[1] != 'D'.code.toByte() || b[2] != '3'.code.toByte()) return b
    val size = ((b[6].toInt() and 0x7f) shl 21) or ((b[7].toInt() and 0x7f) shl 14) or ((b[8].toInt() and 0x7f) shl 7) or (b[9].toInt() and 0x7f)
    val start = 10 + size
    return if (start < b.size) b.copyOfRange(start, b.size) else b
}

internal fun saveToMusic(context: Context, name: String, data: ByteArray, folder: String = "Music/APEX"): Uri {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IllegalStateException("Kaydetmek için Android 10 veya üstü gerekli.")
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Audio.Media.DISPLAY_NAME, name)
        put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
        put(MediaStore.Audio.Media.RELATIVE_PATH, folder)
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
    fun putKey(ctx: Context, k: String, uri: Uri) = store(ctx, load(ctx) + (k to uri))
    fun remove(ctx: Context, p: Poem) = store(ctx, load(ctx) - key(p))
}

internal fun fileName(p: Poem): String {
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
    val all = remember(imported) { imported.reversed() + POEMS }   // newest first for "Son Eklenen Şiirler"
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
    var songsOpen by remember { mutableStateOf(false) }
    var songGenre by remember { mutableStateOf("Tümü") }
    var catSongs by remember { mutableStateOf(true) }   // owner 2026-12-18: Şarkılar seçili gelsin, Şiir ayrıca seçilir.
      // Kategoriler: Şiir / Şarkı   // owner 2026-12-15: Şarkılar replaces Sesli Kitap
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

    // Owner 2026-12-15 ("Bi defa yap dediğimde yapıp telefona kaydetsin otomatik"): one tap starts a background job
    // (`CoverWorker`): the poem's YouTube recitation with its music in the owner's voice, else read from the text; saved by itself.
    val running by remember { androidx.work.WorkManager.getInstance(context).getWorkInfosByTagFlow(CoverWorker.TAG) }
        .collectAsState(initial = emptyList())
    val runningKeys = running.filter { !it.state.isFinished }.flatMap { w -> w.tags.filter { it.startsWith(CoverWorker.TAG + ":") }.map { it.removePrefix(CoverWorker.TAG + ":") } }.toSet()
    LaunchedEffect(running.count { it.state.isFinished }) { savedMap = SavedPoems.load(context) }
    fun read(p: Poem) {
        val k = SavedPoems.key(p)
        if (k in runningKeys) { Toast.makeText(context, "“${p.title}” hazırlanıyor, bitince kendiliğinden kaydedilecek", Toast.LENGTH_SHORT).show(); return }
        CoverWorker.enqueue(context, if (p.poet == "Kendi metnin") "text" else "poem", k, p.title, p.poet, p.text)
        Toast.makeText(context, "“${p.title}” senin sesinle hazırlanıyor; bitince Müzik/APEX'e kaydedilecek", Toast.LENGTH_LONG).show()
    }

    // ---- Owner 2026-12-13 16:26 (screenshot "Böyle olsun Ş butonu"): dark-navy + gold design with the owner's banner,
    // search pill with mic, icon chips, two action cards, poem rows with picture / ▶ / Oku / bookmark, bottom tabs.
    var tab by remember { mutableStateOf(0) }          // 0 Ana Sayfa, 1 Şairler, 2 Kategoriler, 3 Favoriler, 4 İndirilenler
    var favs by remember { mutableStateOf(PoemFavorites.load(context)) }
    var menuOpen by remember { mutableStateOf(false) }
    var showAll by remember { mutableStateOf(false) }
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

    val back = { if (songsOpen) songsOpen = false else if (writing) writing = false else if (open != null) open = null else if (tab != 0) tab = 0 else onDismiss() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
      // Owner: "Aynısı olsun" — the phone's large font scale and system font made everything bigger and wrapped the titles;
      // this screen uses fixed text sizes (fontScale 1) and its own font (Source Sans 3, OFL) like the design.
      CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(androidx.compose.ui.platform.LocalDensity.current.density, 1f)) {
      ProvideTextStyle(androidx.compose.ui.text.TextStyle(fontFamily = SiirFont)) {
        Box(Modifier.fillMaxSize().background(SiirBg)) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                val p = open
                if (songsOpen) SongList(songGenre, onBack = back) else if (writing || p != null) {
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
                        }, enabled = (p == null || SavedPoems.key(p) !in runningKeys) && (p != null || ownText.isNotBlank()), modifier = Modifier.fillMaxWidth().height(54.dp),
                            shape = RoundedCornerShape(27.dp), colors = ButtonDefaults.buttonColors(containerColor = SiirBlue, contentColor = Color.White)) {
                            Icon(androidx.compose.material.icons.Icons.Outlined.RecordVoiceOver, null); Spacer(Modifier.width(8.dp))
                            Text("Sesimle hazırla ve kaydet", fontSize = 16.sp)
                        }
                    }
                } else {
                    val tr = java.util.Locale("tr", "TR")
                    val q = query.trim().lowercase(tr)
                    val listing = tab == 3 || tab == 4 || category != "Tümü" || q.isNotEmpty() || showAll
                    val base = when (tab) { 3 -> all.filter { PoemFavorites.key(it) in favs }; 4 -> all.filter { SavedPoems.key(it) in savedMap }; else -> all }
                    val shown = base.filter { (category == "Tümü" || it.tile() == category) && (q.isEmpty() || (it.title + " " + it.poet).lowercase(tr).contains(q)) }
                    // Owner 17:54 ("Tek sayfa yap, kategoriler ekranda olsun. Üsttekileri azalt"): the home page fits one screen —
                    // only as many recent poems as leave room for the whole category grid (≥ 1, ≤ 3).
                    // Owner 18:54 ("Kategorileri bir tık alta al, alttaki boşluğu değerlendir, üste en az bir şiir daha"): the
                    // number of recent poems is measured from the real free height, so the grid sits at the bottom edge.
                    val songUi = rememberSongUi()
                    val allSongs = remember { Songs.load(context) }
                    // Owner 2026-12-18: entries named after a website ("… antoloji.com") are not shown at the top.
                    val mixed = remember(all, allSongs) { mixPoemsSongs(all.filterNot { looksLikeSite(it.title + " " + it.poet) }, allSongs.filterNot { looksLikeSite(it.title + " " + it.artist) }) }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val wDp = maxWidth.value
                    val fixed = wDp * 255f / 841f + 50f + (12f + ((wDp - 34f) / 2f) * 198f / 389f) + 44f + 40f +
                        ((wDp - 38f) / 4f * 113f / 191f) * 4f + 18f + 8f
                    val homeRows = ((maxHeight.value - fixed) / 74f).toInt().coerceIn(2, 8)
                    val bannerBlock: @Composable () -> Unit = {
                            // Banner = the owner's picture; its three icons get invisible buttons on top.
                            BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(841f / 255f)) {
                                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.siir_banner), null,
                                    Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                                val w = maxWidth; val h = maxHeight
                                @Composable fun Hot(x: Float, desc: String, onClick: () -> Unit) =
                                    Box(Modifier.offset(x = w * x, y = h * 0.075f).size(w * 0.087f, h * 0.255f).clip(RoundedCornerShape(14.dp))
                                        .clickable(onClick = onClick).semantics { contentDescription = desc })
                                Hot(0.671f, "Favoriler") { tab = 3; category = "Tümü"; query = "" }
                                Hot(0.778f, "Bildirimler") { seenNote = importNote; Toast.makeText(context, importNote ?: busy ?: "Yeni bildirim yok", Toast.LENGTH_LONG).show() }
                                Box(Modifier.offset(x = w * 0.885f, y = h * 0.075f)) {
                                    Box(Modifier.size(w * 0.087f, h * 0.255f).clip(RoundedCornerShape(14.dp)).clickable { menuOpen = true }.semantics { contentDescription = "Ayarlar" })
                                    DropdownMenu(menuOpen, { menuOpen = false }) {
                                        DropdownMenuItem(text = { Text("Eklenen şiirleri temizle (${imported.size})") }, enabled = imported.isNotEmpty() && importing == null, onClick = {
                                            ImportedPoems.save(context, emptyList()); imported = emptyList(); category = "Tümü"; importNote = null; menuOpen = false })
                                        VoiceStylePref.OPTIONS.forEach { (k, label) ->
                                            DropdownMenuItem(text = { Text((if (VoiceStylePref.current == k) "✓ " else "") + "Okuma sesi: " + label) },
                                                onClick = { VoiceStylePref.set(context, k); menuOpen = false })
                                        }
                                        DropdownMenuItem(text = { Text("Kapat") }, onClick = { menuOpen = false; onDismiss() })
                                    }
                                }
                            }
                        }
                    val searchBlock: @Composable () -> Unit = {
                            Row(Modifier.padding(horizontal = 16.dp).offset(y = (-2).dp).fillMaxWidth().height(50.dp)
                                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF2A2C35), Color(0xFF1B1E27))), RoundedCornerShape(25.dp))
                                .border(1.dp, Color(0xFF6A5A3C), RoundedCornerShape(25.dp)).padding(start = 16.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(androidx.compose.material.icons.Icons.Outlined.Search, null, tint = TextMain, modifier = Modifier.size(24.dp))
                                Spacer(Modifier.width(12.dp))
                                Box(Modifier.weight(1f)) {
                                    if (query.isEmpty()) Text("Şiir, şarkı, şair, sanatçı ara...", color = Color(0xFFC9CCD3), fontSize = 16.sp)
                                    androidx.compose.foundation.text.BasicTextField(query, { query = it }, singleLine = true,
                                        textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 16.sp, fontFamily = SiirFont),
                                        cursorBrush = androidx.compose.ui.graphics.SolidColor(SiirGold), modifier = Modifier.fillMaxWidth())
                                }
                                IconButton(onClick = {
                                    if (query.isNotEmpty()) query = "" else runCatching {
                                        voiceSearch.launch(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "tr-TR"))
                                    }
                                }) { Icon(if (query.isNotEmpty()) androidx.compose.material.icons.Icons.Outlined.Close else androidx.compose.material.icons.Icons.Filled.Mic, "Sesle ara", tint = TextMain) }
                            }
                        }
                    val cardsBlock: @Composable () -> Unit = {
                            // The two cards are the owner's own pictures.
                            Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                PictureCard(Modifier.weight(1f), R.drawable.siir_kart_dosya, "Şiir Dosyası Ekle") {
                                    if (importing == null) picker.launch(arrayOf("text/plain", "application/pdf", "application/epub+zip",
                                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/msword", "application/octet-stream"))
                                }
                                PictureCard(Modifier.weight(1f), R.drawable.siir_kart_oku, "Kendi Şiirini Oku") { writing = true }
                            }
                            importing?.let { Text(it, color = SiirGold, fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp, top = 6.dp)) }
                        }
                    val headerBlock: @Composable () -> Unit = {
                                val title = when { tab == 3 -> "Favoriler"; tab == 4 -> "İndirilenler"; category != "Tümü" -> category
                                    q.isNotEmpty() -> "Arama sonuçları"; else -> "Tüm Şiirler" }
                                Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(androidx.compose.material.icons.Icons.Outlined.HistoryEdu, null, tint = SiirGold, modifier = Modifier.size(28.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Text(title, color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    if (listing && tab == 0) TextButton(onClick = { category = "Tümü"; query = ""; showAll = false }) { Text("‹ Ana sayfa", color = SiirGold, fontSize = 15.sp) }
                                    else if (tab == 0) TextButton(onClick = { showAll = true }) { Text("Tümünü Gör  ›", color = SiirGold, fontSize = 15.sp) }
                                }
                            }
                    val poemRow: @Composable (Poem) -> Unit = { poem ->
                                val saved = SavedPoems.key(poem) in savedMap
                                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().height(IntrinsicSize.Min)
                                    .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF1C222E), Color(0xFF151A24))), RoundedCornerShape(14.dp))
                                    .border(1.dp, Color(0xFF3A4152), RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
                                    .clickable { open = poem }.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    PoemThumb(poem)
                                    Column(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
                                        Text(poem.title, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, lineHeight = 18.sp)
                                        Spacer(Modifier.height(3.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(androidx.compose.material.icons.Icons.Outlined.Person, null, tint = Color(0xFFC9CCD3), modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(5.dp)); Text(poem.poet, color = Color(0xFFC9CCD3), fontSize = 14.sp, maxLines = 1)
                                        }
                                    }
                                    Box(Modifier.size(32.dp).background(Color(0xFF2A2418), androidx.compose.foundation.shape.CircleShape)
                                        .border(1.5.dp, if (saved) SiirGold else Color(0xFF9C7A3C), androidx.compose.foundation.shape.CircleShape)
                                        .clickable { if (saved) listen(poem) else Toast.makeText(context, "Önce “Oku”ya bas, sesinle kaydedilsin", Toast.LENGTH_SHORT).show() },
                                        contentAlignment = Alignment.Center) {
                                        Icon(androidx.compose.material.icons.Icons.Filled.PlayArrow, "Dinle", tint = SiirGold, modifier = Modifier.size(20.dp))
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Row(Modifier.height(34.dp)
                                        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF1C6FE0), Color(0xFF0F4CA8))), RoundedCornerShape(17.dp))
                                        .border(1.dp, Color(0xFF4A9BFF), RoundedCornerShape(17.dp))
                                        .clickable { read(poem) }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        if (SavedPoems.key(poem) in runningKeys) {
                                            CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                                            Spacer(Modifier.width(6.dp)); Text("Hazırlanıyor", color = Color.White, fontSize = 15.sp)
                                        } else {
                                            Icon(androidx.compose.material.icons.Icons.Outlined.MenuBook, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp)); Text("Oku", color = Color.White, fontSize = 15.sp)
                                        }
                                    }
                                    IconButton(onClick = { toggleFav(poem) }, modifier = Modifier.size(40.dp)) {
                                        Icon(if (PoemFavorites.key(poem) in favs) androidx.compose.material.icons.Icons.Filled.Bookmark else androidx.compose.material.icons.Icons.Outlined.BookmarkBorder,
                                            "Favori", tint = if (PoemFavorites.key(poem) in favs) SiirGold else TextMain)
                                    }
                                }
                            }
                    if (!listing && tab == 0) {
                        // Owner 20:27 ("Sığdır"): the home page never scrolls — fixed parts on top, the category grid takes the rest.
                        // Owner 2026-12-15: no "Son Eklenen" header, poems and songs mixed on top; ("Böyle değil. Önceki gibi. Kategoriler
                        // olsun. Şiir için de, şarkı için de.") the page fits one screen again with the category grid at the bottom.
                        Column(Modifier.fillMaxSize()) {
                            bannerBlock(); searchBlock(); cardsBlock(); Spacer(Modifier.height(6.dp))
                            mixed.take(homeRows).forEach { item -> if (item is Poem) poemRow(item) else SongRow(item as Song, songUi, card = true) }
                            CategoryTitle(catSongs) { catSongs = it }
                            if (catSongs) SongCategoryGrid(allSongs, songUi.saved.keys, Modifier.weight(1f).padding(bottom = 6.dp)) { g -> songGenre = g; songsOpen = true }
                            else CategoryGrid(all, Modifier.weight(1f).padding(bottom = 6.dp)) { c -> category = c; showAll = c == "Tümü" }
                        }
                    } else
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 4.dp)) {
                        item {
                            bannerBlock()
                        }
                        item {
                            searchBlock()
                        }
                        if (!listing && tab == 0) item {
                            cardsBlock()
                        }
                        if (tab == 1) {
                            item { SectionTitle("Şairler") }
                            items(all.groupBy { it.poet }.toList().sortedByDescending { it.second.size }) { (poet, list) ->
                                SiirRowShell(onClick = { query = poet; tab = 0 }) {
                                    Icon(androidx.compose.material.icons.Icons.Outlined.Person, null, tint = SiirGold, modifier = Modifier.size(24.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Text(poet, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    Text("${list.size} şiir", color = TextMuted, fontSize = 14.sp)
                                }
                            }
                        } else if (tab == 2) {
                            item { CategoryTitle(false) { if (it) { songGenre = "Tümü"; songsOpen = true } } }
                            item { CategoryGrid(all) { c -> category = c; showAll = c == "Tümü"; tab = 0 } }
                        } else {
                            item {
                            headerBlock()
                        }
                            val rows = if (listing) shown else all.take(homeRows)
                            if (rows.isEmpty() && !(tab == 0 && category == "Tümü" && q.isNotEmpty() && allSongs.any { (it.title + " " + it.artist).lowercase(tr).contains(q) })) item {
                                Text(when (tab) { 3 -> "Henüz favori yok. Şiirin yanındaki işarete bas."; 4 -> "Henüz kaydedilen şiir yok. Bir şiirde “Oku”ya bas."; else -> "Sonuç bulunamadı." },
                                    color = TextMuted, fontSize = 15.sp, modifier = Modifier.padding(24.dp))
                            }
                            if (tab == 0 && category == "Tümü" && q.isNotEmpty()) items(mixPoemsSongs(rows, allSongs.filter { (it.title + " " + it.artist).lowercase(tr).contains(q) })) { item ->
                                if (item is Poem) poemRow(item) else SongRow(item as Song, songUi, card = true)
                            } else items(rows) { poem ->
                            poemRow(poem)
                        }
                            if (!listing && tab == 0) {
                                item { CategoryTitle(false) { if (it) { songGenre = "Tümü"; songsOpen = true } } }
                                item { CategoryGrid(all) { c -> category = c; showAll = c == "Tümü" } }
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
                            Triple("Şarkılar", androidx.compose.material.icons.Icons.Outlined.MusicNote, 2),   // owner 2026-12-15 "Hani şarkılar?"
                            Triple("Favoriler", androidx.compose.material.icons.Icons.Outlined.FavoriteBorder, 3),
                            Triple("İndirilenler", androidx.compose.material.icons.Icons.Outlined.Download, 4),
                        ).forEach { (label, icon, i) ->
                            val sel = tab == i
                            Column(Modifier.weight(1f).fillMaxHeight()
                                .background(if (sel) androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF8A6526), Color(0xFF4A3412)))
                                    else androidx.compose.ui.graphics.SolidColor(Color.Transparent), RoundedCornerShape(18.dp))
                                .clickable { if (i == 2) { songGenre = "Tümü"; songsOpen = true; return@clickable }; tab = i; if (i == 0) { category = "Tümü"; query = ""; showAll = false; open = null; writing = false } }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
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
      }
}

private val SiirBg = Color(0xFF0B101A)
private val SiirFont = androidx.compose.ui.text.font.FontFamily(
    androidx.compose.ui.text.font.Font(R.font.siir_sans_400, FontWeight.Normal),
    androidx.compose.ui.text.font.Font(R.font.siir_sans_600, FontWeight.SemiBold),
    androidx.compose.ui.text.font.Font(R.font.siir_sans_700, FontWeight.Bold),
)

private val TILE_PICTURES = mapOf(
    "Tümü" to R.drawable.siir_kat_tum, "Milli" to R.drawable.siir_kat_milli, "Aşk" to R.drawable.siir_kat_ask,
    "Tasavvuf" to R.drawable.siir_kat_tasavvuf, "Doğa" to R.drawable.siir_kat_doga, "Vatan" to R.drawable.siir_kat_vatan,
    "Şehir" to R.drawable.siir_kat_sehir, "Ayrılık" to R.drawable.siir_kat_ayrilik, "Hiciv" to R.drawable.siir_kat_hiciv,
    "Çocuk" to R.drawable.siir_kat_cocuk, "Dini" to R.drawable.siir_kat_dini, "Serbest" to R.drawable.siir_kat_serbest,
    "Gazel" to R.drawable.siir_kat_gazel, "Rubai" to R.drawable.siir_kat_rubai, "Ağıt" to R.drawable.siir_kat_agit,
    "Diğer" to R.drawable.siir_kat_diger,
)

@Composable
private fun PictureCard(modifier: Modifier, pic: Int, desc: String, onClick: () -> Unit) {
    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(pic), desc,
        modifier.aspectRatio(389f / 198f).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
        contentScale = androidx.compose.ui.layout.ContentScale.Crop)
}

@Composable
private fun SectionTitle(t: String) {
    Text(t, color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
}

@Composable
private fun CategoryTitle(songs: Boolean, onKind: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(26.dp).height(2.dp).background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Transparent, SiirGold))))
        Text("Kategoriler", color = TextMain, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp))
        Box(Modifier.weight(1f).height(2.dp).background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(SiirGold, Color.Transparent))))
        Spacer(Modifier.width(8.dp))
        Row(Modifier.height(32.dp).border(1.dp, SiirGold, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))) {
            listOf(false to "Şiir", true to "Şarkı").forEach { (k, t) ->
                val on = songs == k
                Row(Modifier.fillMaxHeight().background(if (on) SiirGold else Color(0xFF2A2418)).clickable { onKind(k) }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (k) androidx.compose.material.icons.Icons.Outlined.MusicNote else androidx.compose.material.icons.Icons.Outlined.MenuBook, null,
                        tint = if (on) Color(0xFF1B1E27) else SiirGold, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp)); Text(t, color = if (on) Color(0xFF1B1E27) else SiirGold, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** Song categories (`SONG_GENRES`) as coloured tiles, 2 per row; a tap opens the song list filtered to that category. */
@Composable
private fun SongCategoryGrid(songs: List<Song>, saved: Set<String>, modifier: Modifier, onPick: (String) -> Unit) {
    val colors = mapOf("Tümü" to listOf(Color(0xFF8A5A1C), Color(0xFF3A2610)), "Pop" to listOf(Color(0xFFB0306A), Color(0xFF4A1230)),
        "Rap" to listOf(Color(0xFF3E3E46), Color(0xFF141418)), "Rock & Alternatif" to listOf(Color(0xFF8E2A22), Color(0xFF34100C)),
        "Arabesk & Fantezi" to listOf(Color(0xFF7A4E9A), Color(0xFF2C1840)), "Elektronik" to listOf(Color(0xFF1E7FA8), Color(0xFF0C2C40)),
        "Kaydettiklerim" to listOf(Color(0xFF2E8A50), Color(0xFF0E3320)), "Diğer" to listOf(Color(0xFF2E4A7A), Color(0xFF101C33)))
    Column(modifier.padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SONG_GENRES.chunked(2).forEach { row ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { g ->
                    val n = when (g) { "Tümü" -> songs.size; "Kaydettiklerim" -> songs.count { it.spotifyId in saved }; else -> songs.count { it.genre() == g } }
                    Row(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp))
                        .background(androidx.compose.ui.graphics.Brush.linearGradient(colors.getValue(g))).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(12.dp))
                        .clickable { onPick(g) }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (g == "Kaydettiklerim") androidx.compose.material.icons.Icons.Filled.Download else androidx.compose.material.icons.Icons.Filled.MusicNote,
                            null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(26.dp))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(if (g == "Tümü") "Tüm Şarkılar" else g, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text("($n)", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

/** The owner's 16 category pictures (text removed from them; name and real count drawn here). */
@Composable
private fun CategoryGrid(all: List<Poem>, modifier: Modifier? = null, onPick: (String) -> Unit) {
    val fill = modifier != null
    Column((modifier ?: Modifier).padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        POEM_CATEGORIES.chunked(4).forEach { row ->
            Row(if (fill) Modifier.weight(1f) else Modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { c ->
                    val n = if (c == "Tümü") all.size else all.count { it.tile() == c }
                    Box(Modifier.weight(1f).then(if (fill) Modifier.fillMaxHeight() else Modifier.aspectRatio(191f / 113f))
                        .clip(RoundedCornerShape(12.dp)).clickable { onPick(c) }) {
                        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(TILE_PICTURES.getValue(c)), null,
                            Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val shadow = androidx.compose.ui.graphics.Shadow(Color.Black, blurRadius = 6f)
                            Text(if (c == "Tümü") "Tüm Şiirler" else c, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                style = androidx.compose.ui.text.TextStyle(shadow = shadow), maxLines = 1)
                            Text("($n)", color = Color.White, fontSize = 13.sp, style = androidx.compose.ui.text.TextStyle(shadow = shadow))
                        }
                    }
                }
            }
        }
    }
}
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
    val shape = RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp)
    val pic = POEM_PICTURES[p.title]
    if (pic != null) {
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(pic), null,
            Modifier.width(78.dp).fillMaxHeight().heightIn(min = 52.dp).clip(shape), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    } else {
        // No picture: a gradient tile by category, so every row keeps the same shape.
        val hue = (p.category.hashCode() and 0xFF) / 255f * 360f
        Box(Modifier.width(78.dp).fillMaxHeight().heightIn(min = 52.dp).clip(shape)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color.hsv(hue, 0.55f, 0.45f), Color(0xFF141A26)))),
            contentAlignment = Alignment.Center) {
            Icon(categoryIcon(p.category), null, tint = Color(0xCCF5E2B8), modifier = Modifier.size(26.dp))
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

/** Song tap logic shared by the song list and the mixed home/search list of the Ş screen (owner 2026-12-15: "şarkı şiir karışık"). */
internal class SongUi(val context: Context) {
    var saved by mutableStateOf(SavedSongs.loadExisting(context))
    var playing by mutableStateOf<String?>(null)
    var confirmDelete by mutableStateOf<Song?>(null)
    var runningKeys by mutableStateOf<Set<String>>(emptySet())
    private var player: MediaPlayer? = null
    fun stop() { player?.release(); player = null; playing = null }
    fun tap(s: Song) {
        val uri = saved[s.spotifyId]
        if (uri != null) {
            if (playing == s.spotifyId) { stop(); return }
            stop()
            runCatching {
                player = MediaPlayer().apply { setDataSource(context, uri); setOnCompletionListener { stop() }; prepare(); start() }
                playing = s.spotifyId
            }.onFailure { SavedSongs.remove(context, s.spotifyId); saved = SavedSongs.load(context); Toast.makeText(context, "Kayıt bulunamadı, yeniden dokun", Toast.LENGTH_SHORT).show() }
            return
        }
        if (s.spotifyId in runningKeys) { Toast.makeText(context, "“${s.title}” hazırlanıyor, bitince kendiliğinden kaydedilecek", Toast.LENGTH_SHORT).show(); return }
        CoverWorker.enqueue(context, "song", s.spotifyId, s.title, s.artist)
        Toast.makeText(context, "“${s.title}” senin sesinle hazırlanıyor; bitince Müzik/APEX/Şarkılar'a kaydedilecek", Toast.LENGTH_LONG).show()
    }
}

@Composable
internal fun rememberSongUi(): SongUi {
    val context = LocalContext.current
    val ui = remember { SongUi(context) }
    DisposableEffect(Unit) { onDispose { ui.stop() } }
    val works by remember { androidx.work.WorkManager.getInstance(context).getWorkInfosByTagFlow(CoverWorker.TAG) }.collectAsState(initial = emptyList())
    ui.runningKeys = works.filter { !it.state.isFinished }.flatMap { w -> w.tags.filter { it.startsWith(CoverWorker.TAG + ":") }.map { it.removePrefix(CoverWorker.TAG + ":") } }.toSet()
    LaunchedEffect(works.count { it.state.isFinished }) { ui.saved = SavedSongs.loadExisting(context) }
    ui.confirmDelete?.let { s ->
        AlertDialog(onDismissRequest = { ui.confirmDelete = null },
            title = { Text("Kaydı sil") },
            text = { Text("“${s.title}” kaydın silinsin mi? Sonra şarkıya dokunup yeniden hazırlatabilirsin.") },
            confirmButton = { TextButton(onClick = {
                if (ui.playing == s.spotifyId) ui.stop()
                SavedSongs.delete(context, s.spotifyId); ui.saved = SavedSongs.loadExisting(context); ui.confirmDelete = null
                Toast.makeText(context, "Silindi. Yeniden hazırlamak için şarkıya dokun.", Toast.LENGTH_SHORT).show()
            }) { Text("Sil", color = Color(0xFFFF6B6B)) } },
            dismissButton = { TextButton(onClick = { ui.confirmDelete = null }) { Text("Vazgeç") } })
    }
    return ui
}

@Composable
internal fun SongRow(s: Song, ui: SongUi, card: Boolean = false) {
    val context = LocalContext.current
    val busy = s.spotifyId in ui.runningKeys
    val done = s.spotifyId in ui.saved
    val mod = if (card) Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth()
        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF1C222E), Color(0xFF151A24))), RoundedCornerShape(14.dp))
        .border(1.dp, Color(0xFF3A4152), RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
    else Modifier.fillMaxWidth().background(if (ui.playing == s.spotifyId) Color(0xFF1E2636) else Color.Transparent)
    Row(mod.clickable { ui.tap(s) }.padding(horizontal = if (card) 12.dp else 16.dp, vertical = if (card) 10.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (card) Icon(androidx.compose.material.icons.Icons.Filled.MusicNote, null, tint = SiirGold, modifier = Modifier.size(28.dp).padding(end = 4.dp))
        else Text("${s.rank}", color = SiirGold, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(44.dp))
        Column(Modifier.weight(1f).padding(start = if (card) 8.dp else 0.dp)) {
            Text(s.title, color = if (done) SiirGold else TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(if (busy) "Senin sesinle hazırlanıyor…" else s.artist, color = TextMuted, fontSize = 14.sp, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        when {
            busy -> CircularProgressIndicator(Modifier.size(22.dp), color = SiirGold, strokeWidth = 2.dp)
            done -> Icon(if (ui.playing == s.spotifyId) androidx.compose.material.icons.Icons.Filled.Stop else androidx.compose.material.icons.Icons.Filled.PlayArrow,
                "Dinle", tint = SiirGold, modifier = Modifier.size(28.dp))
            else -> Icon(androidx.compose.material.icons.Icons.Outlined.RecordVoiceOver, "Sesimle hazırla", tint = TextMuted, modifier = Modifier.size(24.dp))
        }
        if (done && !busy) TextButton(onClick = { ui.confirmDelete = s }, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text("Sil", color = Color(0xFFFF6B6B), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        IconButton(onClick = { Songs.spotify(context, s) }, modifier = Modifier.size(40.dp)) {
            Icon(androidx.compose.material.icons.Icons.Filled.PlayCircle, "Spotify'da aç", tint = Color(0xFF1DB954), modifier = Modifier.size(26.dp))
        }
    }
}

/** Poems and songs mixed one after another (owner 2026-12-15); leftover songs follow. */
internal fun mixPoemsSongs(poems: List<Poem>, songs: List<Song>): List<Any> {
    val out = ArrayList<Any>(poems.size + songs.size)
    val n = maxOf(poems.size, songs.size)
    for (i in 0 until n) { if (i < poems.size) out += poems[i]; if (i < songs.size) out += songs[i] }
    return out
}

/** Şarkılar (owner 2026-12-15): the most-streamed Turkish songs (`Songs`), searchable. One tap and nothing to watch:
 *  `CoverWorker` takes the song's sound from YouTube, Modal sings it in the owner's voice over the song's own music and the MP3 is
 *  saved to Music/APEX/Şarkılar by itself (notification). A saved song plays on tap; the green button opens Spotify. */
@Composable
private fun SongList(genre: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val songs = remember { Songs.load(context) }
    var q by remember { mutableStateOf("") }
    val ui = rememberSongUi()
    val tr = java.util.Locale("tr", "TR")
    val needle = q.trim().lowercase(tr)
    val inGenre = when (genre) { "Tümü" -> songs; "Kaydettiklerim" -> songs.filter { it.spotifyId in ui.saved }; else -> songs.filter { it.genre() == genre } }
    val shown = if (needle.isEmpty()) inGenre else inGenre.filter { (it.title + " " + it.artist).lowercase(tr).contains(needle) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.ArrowBack, "Geri", tint = SiirGold) }
            Text(if (genre == "Tümü") "En Çok Dinlenen Türkçe Şarkılar" else genre, color = TextMain, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), singleLine = true,
            placeholder = { Text("Şarkı ya da sanatçı ara", color = TextMuted) },
            leadingIcon = { Icon(androidx.compose.material.icons.Icons.Outlined.Search, null, tint = TextMuted) },
            shape = RoundedCornerShape(24.dp), textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 16.sp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = SiirGold, unfocusedBorderColor = SiirLine, cursorColor = SiirGold))
        Text("Dokun: senin sesinle hazırlanır ve kaydedilir · ${shown.size} şarkı", color = TextMuted, fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp)) {
            items(shown, key = { it.rank }) { s -> SongRow(s, ui) }
        }
    }
}

/** A title that carries a website name ("Antoloji.com", "www.siir.gen.tr") instead of a song or poem name. */
internal fun looksLikeSite(s: String): Boolean =
    Regex("(?i)(www\\.|https?://|\\b[a-z0-9-]+\\.(com|net|org|gen|tr|info|biz)\\b)").containsMatchIn(s)
