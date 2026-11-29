package com.apex.canlidublaj

import android.Manifest
import android.app.UiModeManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Blue = Color(0xFF2F6BF2)
private val Panel = Color(0xFF161616)
private val Muted = Color(0xFF9E9E9E)

class MainActivity : ComponentActivity() {
    private lateinit var prefs: Prefs

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == RESULT_OK && data != null) {
            val i = Intent(this, DubService::class.java).setAction(DubService.ACTION_START)
                .putExtra(DubService.EXTRA_CODE, r.resultCode).putExtra(DubService.EXTRA_DATA, data)
            startForegroundService(i)
            // Leave the screen so the film app can be opened.
            if (!isTv()) moveTaskToBack(true)
        } else LiveState.warning("Ses yakalama izni verilmedi.")
    }

    // Sahip 2026-11-29 "Dosya seç": altyazı dosyası (.srt/.vtt) seçilirse doğrudan o kullanılır; yabancı film videosu
    // seçilirse dosya adından filmin adı ve yılı çıkarılır (Inception.2010.1080p.mkv → "Inception 2010") ve altyazısı aranır.
    private var pickedSubtitle: ((String, String) -> Unit)? = null
    private var pickedVideo: ((String) -> Unit)? = null
    private val subtitleLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val name = contentResolver.query(uri, null, null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(android.provider.OpenableColumns.DISPLAY_NAME)) else null } ?: "film.srt"
            val mime = contentResolver.getType(uri).orEmpty()
            if (mime.startsWith("video/") || Prepare.videoMu(name)) {
                val ad = Prepare.filmAdi(name)
                require(ad.isNotBlank()) { "Dosya adından film adı çıkarılamadı" }
                pickedVideo?.invoke(ad)
                return@runCatching
            }
            val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            require(bytes.size <= 2_500_000) { "Dosya çok büyük" }
            pickedSubtitle?.invoke(Prepare.decodeSubtitle(bytes), name)
        }.onFailure { PlayState.ui.update { s -> s.copy(warning = "Dosya okunamadı: ${it.message}") } }
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true || has(Manifest.permission.RECORD_AUDIO)) askProjection()
        else LiveState.warning("Diğer uygulamaların sesini duyabilmek için ses kaydı izni gerekli (mikrofon kullanılmaz).")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        if (!LiveState.ui.value.running) DubService.restoreVolume(this)
        LiveState.ui.update { it.copy(needsEnroll = prefs.token.isBlank()) }
        Prepare.refresh(this)
        Prepare.follow(this)
        setContent { MaterialTheme(colorScheme = darkColorScheme(primary = Blue, background = Color.Black, surface = Panel)) { Screen() } }
    }

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun isTv() = (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

    private fun start() {
        val need = buildList {
            if (!has(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isEmpty()) askProjection() else permissionLauncher.launch(need.toTypedArray())
    }

    private fun askProjection() {
        LiveState.warning("")
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        runCatching { projectionLauncher.launch(mpm.createScreenCaptureIntent()) }
            .onFailure { LiveState.warning("Bu cihaz ses yakalama iznini (MediaProjection) göstermiyor: ${it.message}") }
    }

    @Composable
    private fun Screen() {
        val ui by LiveState.ui.collectAsState()
        val tv = remember { isTv() }
        // Sahip 2026-11-29: sayfalar kaymasın; her sekme tek ekranlık sabit sayfa. Uzun açıklamalar "?" penceresinde.
        var tab by remember { mutableIntStateOf(0) }
        var yardim by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding().imePadding()) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = if (tv) 48.dp else 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.dublajtr_logo), contentDescription = null,
                        modifier = Modifier.size(if (tv) 56.dp else 44.dp).clip(RoundedCornerShape(10.dp)))
                    Spacer(Modifier.width(10.dp))
                    Text("DublajTR", color = Color.White, fontSize = if (tv) 34.sp else 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    FocusButton("?", color = Color(0xFF2A2A2A)) { yardim = true }
                }
                if (ui.needsEnroll) Enroll() else {
                    // Sahip 2026-11-29: Anlık dublaj kaldırıldı; uygulama yalnız Film dublajı.
                    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) { FilmTab(tv) }
                }
            }
        }
        if (yardim) AlertDialog(
            onDismissRequest = { yardim = false },
            confirmButton = { TextButton(onClick = { yardim = false }) { Text("Tamam") } },
            title = { Text("Nasıl kullanılır?") },
            text = { Text(if (true)
                "1. Film linkini (Netflix, HBO Max, YouTube…) ya da adını yazıp Hazırla'ya basın. Sunucu altyazıyı bulur, Türkçeye çevirir, sözleri karakterlere ayırır; hazır olunca bildirim gelir.\n\n" +
                "2. Başlat'a basın, sonra filmi açın. Film sesi azalır, Türkçe ses aynı anda gelir. Ses erken/geç kalırsa Kayma ile ayarlayın.\n\n" +
                "Bildirim erişimi verirseniz dublaj filmin saniyesini kendisi takip eder."
            else
                "Hazırlık gerektirmez. Başlat'a basın, izni verin, sonra videoyu YouTube'da ya da tarayıcıda açın. Ses birkaç saniye geriden gelir; her konuşmacıya ayrı ses verilir.\n\n" +
                "Netflix, HBO Max, Disney+ başka uygulamaların sesini almasını engeller; onlarda Film dublajı'nı kullanın.\n\nAyarlar bir sonraki başlatmada geçerli olur.") },
        )
    }

    @Composable
    private fun Enroll() {
        var code by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("APEX'e bağlan", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Text("APEX uygulamasındaki davet kodunu girin.", color = Muted)
                OutlinedTextField(code, { code = it }, label = { Text("Davet kodu") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth())
                if (error.isNotEmpty()) Text(error, color = Color(0xFFFF6B6B))
                FocusButton(if (busy) "Bağlanıyor…" else "Bağlan", enabled = !busy && code.isNotBlank()) {
                    busy = true; error = ""
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { Api.enroll(code.trim(), "DublajTR · ${Build.MODEL}") } }
                        busy = false
                        r.onSuccess { prefs.token = it; LiveState.ui.update { s -> s.copy(needsEnroll = false, warning = "") } }
                            .onFailure { error = it.message ?: "Bağlanılamadı" }
                    }
                }
            }
        }
    }

    @Composable
    private fun ColumnScope.Controls(ui: LiveUi, tv: Boolean) {
        FocusButton(
            if (ui.running) "Anlık dublajı durdur" else "Anlık dublajı başlat",
            modifier = Modifier.fillMaxWidth().height(if (tv) 72.dp else 60.dp),
            color = if (ui.running) Color(0xFFC62828) else Blue,
        ) { if (ui.running) DubService.stop(this@MainActivity) else start() }

        if (ui.running || ui.status.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LinearProgressIndicator(progress = { ui.level.coerceIn(0f, 1f) }, modifier = Modifier.width(90.dp).height(6.dp), color = Blue)
            Text(ui.status, color = Muted, fontSize = 15.sp)
        }
        if (ui.warning.isNotEmpty()) Text(ui.warning, color = Color(0xFFFFB74D), fontSize = 15.sp)

        Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom)) {
                if (ui.lines.isEmpty()) Text("Çeviriler burada görünecek.", color = Muted, fontSize = 14.sp)
                ui.lines.takeLast(if (tv) 4 else 5).forEach { l ->
                    Column {
                        Text(l.source, color = Muted, fontSize = 13.sp)
                        Text("${if (l.female) "♀" else "♂"}${l.speaker + 1}  ${l.text}", color = Color.White, fontSize = if (tv) 20.sp else 16.sp, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
        }

        Settings()
    }

    private fun openAccessSettings() {
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, MediaListener::class.java).flattenToString())
        val ok = runCatching { startActivity(detail) }.isSuccess || runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }.isSuccess
        if (!ok) PlayState.ui.update { it.copy(warning = "Bu cihaz bildirim erişimi ekranını açmıyor. Elle senkron kullanılacak: filmi baştan başlatıp aynı anda Başlat'a basın.") }
    }

    /** Sahip 2026-11-29: kartlar mavi çerçeveli, köşeleri yuvarlak, başlıkları ortalı. */
    @Composable
    private fun Kart(baslik: String, modifier: Modifier = Modifier, icerik: @Composable ColumnScope.() -> Unit) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF0E1526)),
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(2.dp, Blue),
            modifier = modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(baslik, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 19.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
                icerik()
            }
        }
    }

    @Composable
    private fun ColumnScope.FilmTab(tv: Boolean) {
        val jobs by Prepare.jobs.collectAsState()
        val films by Prepare.films.collectAsState()
        val play by PlayState.ui.collectAsState()
        var input by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        var access by remember { mutableStateOf(PlayService.hasAccess(this@MainActivity)) }
        var offset by remember { mutableIntStateOf(prefs.offsetMs) }
        var filmPct by remember { mutableIntStateOf(prefs.filmPercent) }
        var kutuphane by remember { mutableStateOf<List<FilmApi.LibFilm>?>(null) }
        var kutuphaneDurum by remember { mutableStateOf("") }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); access = PlayService.hasAccess(this@MainActivity); offset = prefs.offsetMs } }
        fun prepare(subtitle: String?, name: String?) {
            error = ""
            if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            Prepare.start(this@MainActivity, input, subtitle, name) { error = it }
        }

        // Android TV (sahip 2026-11-29: "genel olarak Android TV'de kullanılacak"): yatay ekranda iki sütun —
        // solda hazırlama, sağda filmler; telefonda alt alta.
        val hazirla: @Composable ColumnScope.() -> Unit = {
        Kart("Filmi hazırla") {
                OutlinedTextField(input, { input = it }, placeholder = { Text("Film adı ya da linki", color = Muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
                    singleLine = true, shape = RoundedCornerShape(16.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 17.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Blue, unfocusedBorderColor = Color(0xFF34445F), cursorColor = Blue),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), modifier = Modifier.fillMaxWidth().focusRequester(focus))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FocusButton("Hazırla", modifier = Modifier.weight(1f).height(50.dp), enabled = input.isNotBlank(), fontSize = 16) { prepare(null, null) }
                    FocusButton("Dosya seç", modifier = Modifier.weight(1f).height(50.dp), color = Color(0xFF26324A), fontSize = 15) {
                        pickedSubtitle = { text, name -> prepare(text, name) }
                        pickedVideo = { ad -> input = ad; prepare(null, null) }
                        runCatching { subtitleLauncher.launch(arrayOf("*/*")) }.onFailure { error = "Dosya seçici açılamadı" }
                    }
                }
                FocusButton("Hazır filmler", modifier = Modifier.fillMaxWidth().height(46.dp), color = Color(0xFF1B2A44), fontSize = 15) {
                    kutuphaneDurum = "Yükleniyor…"; kutuphane = emptyList()
                    Thread {
                        val r = runCatching { FilmApi.library(prefs.token) }
                        runOnUiThread { r.onSuccess { kutuphane = it; kutuphaneDurum = if (it.isEmpty()) "Henüz kimse film hazırlamadı." else "" }.onFailure { kutuphaneDurum = it.message ?: "Liste alınamadı" } }
                    }.start()
                }
                if (error.isNotEmpty()) Text(error, color = Color(0xFFFF6B6B), maxLines = 2)
                jobs.values.filter { it.state != "done" }.toList().takeLast(2).forEach { j ->
                    Text(maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, text = if (j.state == "failed") "✗ ${j.title}: ${j.error}" else "… ${j.title.ifBlank { "Film" }}: ${j.step} ${if (j.progress > 0) "%${(j.progress * 100).toInt()}" else ""}",
                        color = if (j.state == "failed") Color(0xFFFFB74D) else Muted, fontSize = 15.sp)
                }
        }

        kutuphane?.let { liste ->
            AlertDialog(
                onDismissRequest = { kutuphane = null },
                confirmButton = { TextButton(onClick = { kutuphane = null }) { Text("Kapat") } },
                title = { Text("Hazır filmler") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Başkalarının hazırladığı filmler. Ücretsiz; sesi bir kez inen film telefonda kalır.", color = Muted, fontSize = 13.sp)
                        if (kutuphaneDurum.isNotEmpty()) Text(kutuphaneDurum, color = Muted)
                        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { items(liste.size) { k -> val lf = liste[k]
                            val var_ = FilmStore.has(this@MainActivity, lf.id)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(lf.title + if (lf.year > 0) " (${lf.year})" else "", fontSize = 16.sp)
                                    Text("${lf.lines} satır · ${lf.speakers} karakter", color = Muted, fontSize = 12.sp)
                                }
                                if (var_) Text("✓ Ekli", color = Muted) else FocusButton("Ekle") {
                                    kutuphaneDurum = "${lf.title} alınıyor…"
                                    Thread {
                                        val r = runCatching { FilmStore.save(this@MainActivity, lf.id, FilmApi.libraryScript(prefs.token, lf.id)) }
                                        runOnUiThread {
                                            r.onSuccess { Prepare.refresh(this@MainActivity); kutuphaneDurum = "${lf.title} eklendi. Başlat'a basıp filmi açın."; kutuphane = liste.toList() }
                                                .onFailure { kutuphaneDurum = it.message ?: "Alınamadı" }
                                        }
                                    }.start()
                                }
                            }
                        } }
                    }
                })
        }

        if (!access) Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Film senkronu için bildirim erişimi gerekli.", color = Muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                FocusButton("İzin ver", color = Color(0xFF2A2A2A)) { openAccessSettings() }
            }
        }

        }
        val liste: @Composable ColumnScope.() -> Unit = {
        Kart("Başlat, sonra filmi aç", modifier = Modifier.weight(1f)) {
                if (films.isEmpty()) Text("Henüz hazır film yok.", color = Muted)
                // film listesi kalan yeri doldurur; çok film olursa yalnız liste kendi içinde kayar
                androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { items(films.size) { idx -> val f = films[idx]
                    val active = play.running && play.filmId == f.id
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(f.title, color = Color.White, fontSize = if (tv) 19.sp else 16.sp)
                            Text("${f.lines} satır · ${f.speakers} karakter", color = Muted, fontSize = 12.sp)
                        }
                        FocusButton(if (active) "Durdur" else "Başlat", color = if (active) Color(0xFFC62828) else Blue) {
                            if (active) PlayService.stop(this@MainActivity) else {
                                PlayState.ui.update { it.copy(warning = "") }
                                startForegroundService(Intent(this@MainActivity, PlayService::class.java).setAction(PlayService.ACTION_START).putExtra(PlayService.EXTRA_FILM, f.id))
                            }
                        }
                        if (!active) FocusButton("Sil", color = Color(0xFF2A2A2A)) { FilmStore.delete(this@MainActivity, f.id); Prepare.refresh(this@MainActivity) }
                    }
                } }
                if (play.running) {
                    Text("Takip edilen: ${play.source}", color = Muted, fontSize = 14.sp)
                    if (play.position.isNotEmpty()) Text("Film: ${play.position}", color = Muted, fontSize = 14.sp)
                    if (play.line.isNotEmpty()) Text(play.line, color = Color.White, fontSize = if (tv) 20.sp else 16.sp, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                if (play.warning.isNotEmpty()) Text(play.warning, color = Color(0xFFFFB74D), fontSize = 14.sp)
                Stepper("Kayma", "%+.1f sn".format(offset / 1000f),
                    { if (play.running) PlayService.shift(this@MainActivity, -500) else prefs.offsetMs = prefs.offsetMs - 500; offset -= 500 },
                    { if (play.running) PlayService.shift(this@MainActivity, 500) else prefs.offsetMs = prefs.offsetMs + 500; offset += 500 })
                Stepper("Film sesi", "%$filmPct", { filmPct = (filmPct - 5).coerceAtLeast(10); prefs.filmPercent = filmPct }, { filmPct = (filmPct + 5).coerceAtMost(100); prefs.filmPercent = filmPct })
        }
        }
        if (tv) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) { hazirla() }
            Column(Modifier.weight(1.25f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) { liste() }
        } else { hazirla(); liste() }
    }

    @Composable
    private fun Settings() {
        var bed by remember { mutableIntStateOf(prefs.bedPercent) }
        var dubGain by remember { mutableIntStateOf(prefs.dubPercent) }
        var mute by remember { mutableStateOf(prefs.muteOriginal) }
        var separate by remember { mutableStateOf(prefs.separateChannel) }
        var lang by remember { mutableStateOf(prefs.sourceLang) }
        val langs = listOf("" to "Otomatik", "en" to "İngilizce", "es" to "İspanyolca", "fr" to "Fransızca", "de" to "Almanca", "it" to "İtalyanca",
            "ru" to "Rusça", "ko" to "Korece", "ja" to "Japonca", "zh" to "Çince", "hi" to "Hintçe", "ar" to "Arapça", "pt" to "Portekizce")
        Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Stepper("Arka plan (müzik/efekt)", "%$bed", { bed = (bed - 5).coerceAtLeast(0); prefs.bedPercent = bed }, { bed = (bed + 5).coerceAtMost(60); prefs.bedPercent = bed })
                Stepper("Dublaj sesi", "%$dubGain", { dubGain = (dubGain - 10).coerceAtLeast(30); prefs.dubPercent = dubGain }, { dubGain = (dubGain + 10).coerceAtMost(200); prefs.dubPercent = dubGain })
                Toggle("Orijinal sesi kapat", mute) { mute = it; prefs.muteOriginal = it }
                Toggle("Ayrı ses kanalı (önerilen)", separate) { separate = it; prefs.separateChannel = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Filmin dili", color = Color.White, modifier = Modifier.weight(1f))
                    FocusButton(langs.firstOrNull { it.first == lang }?.second ?: "Otomatik", color = Color(0xFF2A2A2A)) {
                        val i = langs.indexOfFirst { it.first == lang }
                        lang = langs[(i + 1) % langs.size].first; prefs.sourceLang = lang
                    }
                }
            }
        }
    }

    @Composable
    private fun Stepper(label: String, value: String, minus: () -> Unit, plus: () -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, color = Color.White, maxLines = 1, modifier = Modifier.weight(1f))
            FocusButton("−", color = Color(0xFF2A2A2A), onClick = minus)
            Text(value, color = Color.White, modifier = Modifier.widthIn(min = 52.dp))
            FocusButton("+", color = Color(0xFF2A2A2A), onClick = plus)
        }
    }

    @Composable
    private fun Toggle(label: String, on: Boolean, set: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Color.White, modifier = Modifier.weight(1f))
            FocusButton(if (on) "Açık" else "Kapalı", color = if (on) Blue else Color(0xFF2A2A2A)) { set(!on) }
        }
    }

    /** Button with a clear white focus ring for the TV remote (D-pad). */
    @Composable
    private fun FocusButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Blue, fontSize: Int = 17, onClick: () -> Unit) {
        val src = remember { MutableInteractionSource() }
        val focused by src.collectIsFocusedAsState()
        Button(
            onClick = onClick, enabled = enabled, modifier = modifier, interactionSource = src,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
            border = if (focused) BorderStroke(3.dp, Color.White) else null,
        ) { Text(text, fontSize = fontSize.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
    }
}
