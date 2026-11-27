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

    private var pickedSubtitle: ((String, String) -> Unit)? = null
    private val subtitleLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            require(bytes.size <= 2_500_000) { "Dosya çok büyük" }
            val name = contentResolver.query(uri, null, null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(android.provider.OpenableColumns.DISPLAY_NAME)) else null } ?: "film.srt"
            pickedSubtitle?.invoke(Prepare.decodeSubtitle(bytes), name)
        }.onFailure { LiveState.warning("Altyazı dosyası okunamadı: ${it.message}") }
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
        Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (tv) 48.dp else 16.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("Canlı Dublaj", color = Color.White, fontSize = if (tv) 34.sp else 28.sp, fontWeight = FontWeight.Bold)
                Text("Her dildeki film sesini canlı olarak Türkçe seslendirir.", color = Muted, fontSize = 15.sp)
                if (ui.needsEnroll) Enroll() else {
                    var tab by remember { mutableIntStateOf(0) }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FocusButton("Film dublajı", color = if (tab == 0) Blue else Color(0xFF2A2A2A)) { tab = 0 }
                        FocusButton("Anlık dublaj", color = if (tab == 1) Blue else Color(0xFF2A2A2A)) { tab = 1 }
                    }
                    if (tab == 0) FilmTab(tv) else Controls(ui, tv)
                }
            }
        }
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
                        val r = withContext(Dispatchers.IO) { runCatching { Api.enroll(code.trim(), "Canlı Dublaj · ${Build.MODEL}") } }
                        busy = false
                        r.onSuccess { prefs.token = it; LiveState.ui.update { s -> s.copy(needsEnroll = false, warning = "") } }
                            .onFailure { error = it.message ?: "Bağlanılamadı" }
                    }
                }
            }
        }
    }

    @Composable
    private fun Controls(ui: LiveUi, tv: Boolean) {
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

        if (ui.lines.isNotEmpty()) Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ui.lines.takeLast(if (tv) 4 else 6).forEach { l ->
                    Column {
                        Text(l.source, color = Muted, fontSize = 13.sp)
                        Text("${if (l.female) "♀" else "♂"}${l.speaker + 1}  ${l.text}", color = Color.White, fontSize = if (tv) 20.sp else 17.sp)
                    }
                }
            }
        }

        Settings()

        Text(
            "Anlık dublaj: hazırlık gerektirmez. Dublajı başlatın, izni verin, sonra filmi YouTube'da veya bir tarayıcıda (Chrome, Yandex…) açın. " +
                "Ses birkaç saniye geriden gelir. Her konuşmacıya ses tonuna göre ayrı bir Türkçe ses verilir.\n\n" +
                "Netflix, HBO Max, Disney+ gibi uygulamalar başka uygulamaların seslerini almasını kendileri engelliyor; onlarda çalışmaz.",
            color = Muted, fontSize = 14.sp,
        )
    }

    private fun openAccessSettings() {
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, MediaListener::class.java).flattenToString())
        val ok = runCatching { startActivity(detail) }.isSuccess || runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }.isSuccess
        if (!ok) PlayState.ui.update { it.copy(warning = "Bu cihaz bildirim erişimi ekranını açmıyor. Elle senkron kullanılacak: filmi baştan başlatıp aynı anda Başlat'a basın.") }
    }

    @Composable
    private fun FilmTab(tv: Boolean) {
        val jobs by Prepare.jobs.collectAsState()
        val films by Prepare.films.collectAsState()
        val play by PlayState.ui.collectAsState()
        var input by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        var access by remember { mutableStateOf(PlayService.hasAccess(this)) }
        var offset by remember { mutableIntStateOf(prefs.offsetMs) }
        var filmPct by remember { mutableIntStateOf(prefs.filmPercent) }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); access = PlayService.hasAccess(this@MainActivity); offset = prefs.offsetMs } }
        fun prepare(subtitle: String?, name: String?) {
            error = ""
            if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            Prepare.start(this, input, subtitle, name) { error = it }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("1. Filmi hazırla", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                OutlinedTextField(input, { input = it }, label = { Text("Film linki veya adı (Netflix, HBO Max, YouTube…)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), modifier = Modifier.fillMaxWidth().focusRequester(focus))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FocusButton("Hazırla", enabled = input.isNotBlank()) { prepare(null, null) }
                    FocusButton("Altyazı dosyası seç", color = Color(0xFF2A2A2A)) {
                        pickedSubtitle = { text, name -> prepare(text, name) }
                        runCatching { subtitleLauncher.launch(arrayOf("*/*")) }.onFailure { error = "Dosya seçici açılamadı" }
                    }
                }
                if (error.isNotEmpty()) Text(error, color = Color(0xFFFF6B6B))
                jobs.values.filter { it.state != "done" }.forEach { j ->
                    Text(if (j.state == "failed") "✗ ${j.title}: ${j.error}" else "… ${j.title.ifBlank { "Film" }}: ${j.step} ${if (j.progress > 0) "%${(j.progress * 100).toInt()}" else ""}",
                        color = if (j.state == "failed") Color(0xFFFFB74D) else Muted, fontSize = 15.sp)
                }
                Text("Sunucu filmin altyazısını bulur, Türkçeye çevirir, hangi sözü hangi karakterin söylediğini belirler. Hazır olunca bildirim gelir.", color = Muted, fontSize = 13.sp)
            }
        }

        if (!access) Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Film senkronu için izin", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("Dublajın filmle aynı saniyede konuşması için “Canlı Dublaj”a bildirim erişimi verin. Uygulama bununla yalnızca hangi filmin hangi saniyede oynadığını okur.", color = Muted, fontSize = 14.sp)
                FocusButton("İzin ekranını aç", color = Color(0xFF2A2A2A)) { openAccessSettings() }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("2. Başlat, sonra filmi aç", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                if (films.isEmpty()) Text("Henüz hazır film yok.", color = Muted)
                films.forEach { f ->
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
                }
                if (play.running) {
                    Text("Takip edilen: ${play.source}", color = Muted, fontSize = 14.sp)
                    if (play.position.isNotEmpty()) Text("Film: ${play.position}", color = Muted, fontSize = 14.sp)
                    if (play.line.isNotEmpty()) Text(play.line, color = Color.White, fontSize = if (tv) 20.sp else 16.sp)
                }
                if (play.warning.isNotEmpty()) Text(play.warning, color = Color(0xFFFFB74D), fontSize = 14.sp)
                Stepper("Dublaj kayması", "%+.1f sn".format(offset / 1000f),
                    { if (play.running) PlayService.shift(this@MainActivity, -500) else prefs.offsetMs = prefs.offsetMs - 500; offset -= 500 },
                    { if (play.running) PlayService.shift(this@MainActivity, 500) else prefs.offsetMs = prefs.offsetMs + 500; offset += 500 })
                Stepper("Film sesi", "%$filmPct", { filmPct = (filmPct - 5).coerceAtLeast(10); prefs.filmPercent = filmPct }, { filmPct = (filmPct + 5).coerceAtMost(100); prefs.filmPercent = filmPct })
                Text("Başlat'a basın, sonra filmi Netflix, HBO Max, YouTube veya tarayıcıda açın. Film sesi üçte bire iner, Türkçe ses aynı anda TV hoparlöründen gelir. " +
                    "Ses erken/geç kalırsa kaymayı ayarlayın (telefonda bildirimden de olur).", color = Muted, fontSize = 13.sp)
            }
        }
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
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                Text("Ayarlar bir sonraki başlatmada geçerli olur (sesler anında).", color = Muted, fontSize = 12.sp)
            }
        }
    }

    @Composable
    private fun Stepper(label: String, value: String, minus: () -> Unit, plus: () -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, color = Color.White, modifier = Modifier.weight(1f))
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
    private fun FocusButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Blue, onClick: () -> Unit) {
        val src = remember { MutableInteractionSource() }
        val focused by src.collectIsFocusedAsState()
        Button(
            onClick = onClick, enabled = enabled, modifier = modifier, interactionSource = src,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
            border = if (focused) BorderStroke(3.dp, Color.White) else null,
        ) { Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
    }
}
