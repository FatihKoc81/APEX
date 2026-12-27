package com.apex.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Everything the Antigravity screen shows. It lives beside the chat, not inside the screen: closing the
 * screen neither stops a running send nor loses a half-written order, and the chat below stays untouched.
 */
internal class OwnerAgDesk(private val context: Context, internal val api: OwnerTestApi, internal val session: OwnerTestSession, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("apex_owner_antigravity", Context.MODE_PRIVATE)
    var open by mutableStateOf(false)
    var managedOpen by mutableStateOf(false)
    var remoteManualOpen by mutableStateOf(false)
    fun showManaged(){show();managedOpen=true}
    var jobsTab by mutableStateOf(false)
    var jobId by mutableStateOf<String?>(null)
    var detail by mutableStateOf(false)
    var status by mutableStateOf<OwnerAgStatus?>(null); private set
    var jobs by mutableStateOf<List<OwnerAgJob>>(emptyList()); private set
    var loaded by mutableStateOf(false); private set
    var seen by mutableStateOf(prefs.getStringSet("seen_ids", null)?.toSet()); private set
    var order by mutableStateOf("")
    var repoText by mutableStateOf("")
    var following by mutableStateOf<OwnerAgJob?>(null)
    var consent by mutableStateOf(prefs.getBoolean("consent", false)); private set
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    private var pending: Pair<List<String?>, String>? = null

    fun agree(value: Boolean) { consent = value; prefs.edit().putBoolean("consent", value).apply() }
    val seenIds get() = seen.orEmpty()
    fun unread(job: OwnerAgJob) = job.look != OwnerAgLook.RUNNING && job.id !in seenIds
    private fun saveSeen(ids: Set<String>) { seen = ids; prefs.edit().putStringSet("seen_ids", ids).apply() }
    fun markSeen(job: OwnerAgJob) { if (unread(job)) saveSeen((seenIds + job.id).toList().takeLast(60).toSet()) }

    fun show(id: String? = null) { open = true; error = null; detail = false; jobId = id; jobsTab = id != null || jobs.any { it.look == OwnerAgLook.RUNNING || unread(it) } }
    /** One step back; true when the screen itself is done. */
    fun back() { error = null; when { detail -> detail = false; jobId != null -> jobId = null; else -> open = false } }

    private fun accept(rows: List<OwnerAgJob>) {
        // Results that ended before this version counted unread ones are not news.
        if (seen == null) { val last = prefs.getString("seen", null); saveSeen(rows.filter { it.look != OwnerAgLook.RUNNING && (it.id == last || it.id != rows.first().id) }.map { it.id }.toSet()) }
        jobs = rows; loaded = true
    }
    private fun upsert(job: OwnerAgJob) { jobs = if (jobs.any { it.id == job.id }) jobs.map { if (it.id == job.id) job else it } else (listOf(job) + jobs).take(10) }

    /** Refreshes by itself: quickly while a job runs or the screen is open, otherwise not at all. */
    suspend fun follow() {
        var wait = 5000L
        while (session.usable()) {
            try {
                if (open || status == null) status = api.agStatus(session)
                accept(api.agJobs(session)); wait = 5000L
                if (error == RETRYING) error = null
                for (job in jobs.filter { it.polled }) upsert(api.agDetail(session, job.id))
                OwnerAgFiles.saveFinished(context, api, session, jobs)
                withContext(Dispatchers.IO) { OwnerTaskNotifications.postAntigravity(context, jobs, OwnerAgWatch.visible) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (open) error = ownerAgFailure(e)
                delay(wait); wait = minOf(wait * 2, 60000L); continue
            }
            if (!open && jobs.none { it.polled } && OwnerAgFiles.due(jobs, OwnerAgFiles.entries.value).isEmpty()) return
            delay(if (jobs.any { it.polled }) 10000L else 30000L)
        }
    }

    private fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null
        scope.launch { try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { error = ownerAgFailure(e).replace("Yeniden deniyorum.", "Biraz sonra tekrar dokun.") } finally { busy = false } }
    }
    val repo get() = if (repoText.isBlank()) null else ownerAgRepo(repoText)
    val repoOk get() = repoText.isBlank() || repo != null
    val running get() = jobs.firstOrNull { it.state in AG_OPEN }
    /** The one thing that still keeps the order from being sent; null when it can go. */
    fun missing(): String? = when {
        status == null -> "Bağlantı bekleniyor."
        status?.available != true -> "Antigravity bağlantısı hazır değil."
        running != null -> "Çalışan iş bitince yeni emir gönderebilirsin."
        (status?.remainingToday ?: 0) <= 0 -> "Bugünkü hakkın doldu."
        order.isBlank() -> "Önce emrini yaz."
        following == null && !repoOk -> "Depoyu sahip/depo biçiminde yaz."
        !consent -> "Göndermek için kutuyu işaretle."
        else -> null
    }
    fun send() {
        if (missing() != null) return
        val text = order.trim(); val parent = following?.id; val target = if (parent == null) repo else null
        // The same order keeps its id, so a retry after a lost answer cannot start it twice.
        val key = listOf(text, target, parent)
        val id = pending?.takeIf { it.first == key }?.second ?: UUID.randomUUID().toString().also { pending = key to it }
        act {
            val job = api.agStart(session, ownerAgRequest(text, id, consent, target, parent))
            upsert(job); pending = null
            if (job.look != OwnerAgLook.FAILED) { order = ""; following = null; OwnerAgWatch.expect(context) }
            jobsTab = true; jobId = null
        }
    }
    fun stop(job: OwnerAgJob) = act { upsert(api.agCancel(session, job.id)) }
    fun improve(job: OwnerAgJob) { following = job; order = ""; jobId = null; detail = false; jobsTab = false; error = null }
    /** One tap for a job that is still unfinished after its own rounds; the owner agreed to Google's terms when sending it. */
    fun goOn(job: OwnerAgJob) {
        improve(job); order = OWNER_AG_GO_ON
        // Without the ticked box (or another free try today) the ready order waits on the order page, which says what is missing.
        if (missing() == null) send()
    }
    fun download(job: OwnerAgJob) = act {
        OwnerAgFiles.again(context, api, session, job)
    }
    private companion object { const val RETRYING = "Bağlantı kurulamadı. Yeniden deniyorum." }
}

private val AgGreen = Color(0xFF4CC38A)
private val AgRed = Color(0xFFFF7A70)
private val AgAmber = Color(0xFFF2B84B)
private fun lookColor(look: OwnerAgLook) = when (look) { OwnerAgLook.RUNNING -> AccentBlue; OwnerAgLook.DONE -> AgGreen; OwnerAgLook.HALF -> AgAmber; OwnerAgLook.FAILED -> AgRed; OwnerAgLook.STOPPED -> TextMuted }

@Composable
private fun AgIcon(icon: ImageVector, label: String, onClick: () -> Unit) = IconButton(onClick = onClick) { Icon(icon, label, tint = TextMain) }

@Composable
private fun AgHeader(title: String, right: String?, onBack: () -> Unit, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        AgIcon(Icons.AutoMirrored.Filled.ArrowBack, "Geri", onBack)
        Text(title, color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp))
        if (right != null) Text(right, color = TextMuted, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp))
        action?.invoke()
    }
}

@Composable
private fun AgPrimary(text: String, enabled: Boolean, busy: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled && !busy, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White, disabledContainerColor = CardColor, disabledContentColor = TextMuted)) {
        if (busy) { CircularProgressIndicator(Modifier.size(18.dp), color = TextMain, strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)) }
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun AgSecondary(text: String, enabled: Boolean, color: Color = TextMain, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, CardBorder),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color, disabledContentColor = TextMuted), modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(text, fontSize = 17.sp, textAlign = TextAlign.Center) }
}

/** Buttons never move: whatever is above them grows or scrolls, this block stays at the bottom. */
@Composable
private fun AgBottom(error: String?, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (error != null) Text(error, color = AgRed, fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        content()
    }
}

@Composable
private fun AgStatusMark(look: OwnerAgLook, size: Int = 14, text: String = look.label) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (look == OwnerAgLook.RUNNING) CircularProgressIndicator(Modifier.size(13.dp), color = AccentBlue, strokeWidth = 2.dp)
        else Box(Modifier.size(10.dp).background(lookColor(look), CircleShape))
        Spacer(Modifier.width(7.dp))
        Text(text, color = if (look == OwnerAgLook.RUNNING) Color(0xFF7FA5FF) else lookColor(look), fontSize = size.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun AgTabs(desk: OwnerAgDesk) {
    val unread = desk.jobs.count { desk.unread(it) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).background(CardColor, RoundedCornerShape(16.dp)).padding(4.dp)) {
        for ((label, jobs) in listOf("Yeni emir" to false, "İşlerim" to true)) {
            val chosen = desk.jobsTab == jobs
            Row(Modifier.weight(1f).heightIn(min = 46.dp).background(if (chosen) CardBorder else Color.Transparent, RoundedCornerShape(13.dp))
                .selectable(selected = chosen, role = Role.Tab) { desk.jobsTab = jobs; desk.error = null }.padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = if (chosen) TextMain else TextMuted, fontSize = 16.sp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                if (jobs && unread > 0) { Spacer(Modifier.width(7.dp)); Text("$unread", color = Color.White, fontSize = 12.sp, modifier = Modifier.background(AccentBlue, CircleShape).padding(horizontal = 7.dp, vertical = 1.dp)) }
            }
        }
    }
}

/** Full-screen Antigravity area above the chat. Nothing here can leave the app: back always goes one step back. */
@Composable
internal fun OwnerAntigravityScreen(desk: OwnerAgDesk) {
    if(desk.remoteManualOpen){OwnerRemoteManual657(desk.api,desk.session){desk.remoteManualOpen=false};return}
    if(desk.managedOpen){OwnerManagedAntigravityScreen(desk.api,desk.session){desk.managedOpen=false};return}

    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { keyboard?.hide(); focus.clearFocus(force = true) }
    BackHandler { desk.back() }
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // Swallows touches so nothing in the chat below can be pressed through this screen.
    Column(Modifier.fillMaxSize().background(ApexCanvas).clickable(remember { MutableInteractionSource() }, indication = null) { focus.clearFocus() }
        .statusBarsPadding().navigationBarsPadding().imePadding()) {
        val job = desk.jobId?.let { id -> desk.jobs.firstOrNull { it.id == id } }
        LaunchedEffect(job?.id, job?.look) { job?.let(desk::markSeen) }
        when {
            job != null && desk.detail -> AgTechnical(job, desk)
            job != null -> AgJob(job, desk)
            else -> {
                AgHeader(if (LocalDensity.current.fontScale > 1.25f) "Antigravity" else "Google Antigravity", desk.status?.takeIf { it.available }?.let { "Bugün kalan ${it.remainingToday}/${it.dailyLimit}" }, desk::back) {
                    AgIcon(Icons.AutoMirrored.Outlined.OpenInNew, "Antigravity uygulamasını aç") { openAntigravityApp(context, ownerAgHandoff(desk.order, desk.following?.repo ?: desk.repo)) }
                }
                Button(onClick={desk.remoteManualOpen=true},modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp)){Text("Antigravity · APEX uzak ajan")}
                TextButton(onClick={desk.managedOpen=true}){Text("Antigravity (Google AI Studio)")}
                if (desk.jobsTab) AgJobs(desk, Modifier.weight(1f)) else AgOrder(desk, typing, context, Modifier.weight(1f))
                if (!typing) { AgTabs(desk); Spacer(Modifier.height(10.dp)) }
            }
        }
    }
}

@Composable
private fun agField() = OutlinedTextFieldDefaults.colors(focusedBorderColor = AccentBlue, unfocusedBorderColor = CardBorder, focusedTextColor = TextMain, unfocusedTextColor = TextMain,
    focusedLabelColor = TextMuted, unfocusedLabelColor = TextMuted, cursorColor = AccentBlue, focusedPlaceholderColor = TextMuted, unfocusedPlaceholderColor = TextMuted)

@Composable
private fun AgOrder(desk: OwnerAgDesk, typing: Boolean, context: Context, modifier: Modifier) {
    val status = desk.status
    val keyboard = LocalSoftwareKeyboardController.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Fits without scrolling on an ordinary phone; only a very short window or huge text can scroll the form.
        val scale = LocalDensity.current.fontScale.coerceIn(1f, 2f)
        val need = (if (typing && desk.consent) 210.dp else if (typing) 270.dp else 330.dp) * scale
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), enabled = need > maxHeight).height(maxOf(maxHeight, need)).padding(horizontal = 16.dp).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (status != null && !status.available) {
                Text(if (status.reason == "disabled") "Bağlantı sunucuda kapalı." else "Sunucuda Gemini anahtarı yok. Ücretsiz anahtarı Google AI Studio'da al, Render'da APEX servisine APEX_ANTIGRAVITY_API_KEY adıyla ekle.", color = AgRed, fontSize = 14.sp)
                if (status.reason == "key_missing") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((label, url) in listOf("Anahtar al" to "https://aistudio.google.com/api-keys", "Render'ı aç" to "https://dashboard.render.com/"))
                        TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Text(label) }
                }
            }
            desk.following?.let { parent ->
                Row(Modifier.fillMaxWidth().background(CardColor, RoundedCornerShape(12.dp)).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Düzeltilecek iş: " + ownerAgName(parent), color = TextMain, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { desk.following = null }) { Text("Vazgeç", color = TextMuted) }
                }
            }
            OutlinedTextField(value = desk.order, onValueChange = { desk.order = it.take(OWNER_AG_MAX_PROMPT) }, label = { Text(if (desk.following != null) "Neyi düzeltsin?" else "Ne yapsın?") },
                shape = RoundedCornerShape(16.dp), colors = agField(), modifier = Modifier.fillMaxWidth().weight(1f))
            if (desk.following == null) OutlinedTextField(value = desk.repoText, onValueChange = { desk.repoText = it.take(200) }, singleLine = true, isError = !desk.repoOk, label = { Text("GitHub deposu (isteğe bağlı)", maxLines = 1) },
                placeholder = { Text("FatihKoc81/APEX", maxLines = 1) }, shape = RoundedCornerShape(16.dp), colors = agField(), modifier = Modifier.fillMaxWidth())
            // Until it is ticked the box stays in view, also above the keyboard: the button below asks for it.
            if (!typing || !desk.consent) Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { desk.agree(!desk.consent) }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = desk.consent, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = AccentBlue, uncheckedColor = TextMuted), modifier = Modifier.padding(6.dp))
                Text("Emrim Google'a gidebilir. Ücretsiz kullanımda Google içeriği inceleyebilir; şifre ve özel bilgi yazmam.", color = TextMuted, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
    val missing = desk.missing()
    AgBottom(desk.error) {
        if (missing != null && desk.error == null) Text(missing, color = TextMuted, fontSize = 13.sp, maxLines = 2)
        AgPrimary(if (desk.busy) "Gönderiliyor" else if (desk.following != null) "Düzeltmeyi gönder" else "Emri gönder", missing == null, desk.busy) { keyboard?.hide(); desk.send() }
    }
}

@Composable
private fun AgJobs(desk: OwnerAgDesk, modifier: Modifier) {
    if (desk.jobs.isEmpty()) Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(desk.error ?: if (desk.loaded) "Henüz iş yok. Yeni emir bölümünden ilk emrini gönder." else "İşlerin geliyor.", color = TextMuted, fontSize = 16.sp, textAlign = TextAlign.Center)
    } else LazyColumn(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(top = 4.dp, bottom = 10.dp)) {
        items(desk.jobs, key = { it.id }) { job ->
            val unread = desk.unread(job)
            Column(Modifier.fillMaxWidth().background(CardColor, RoundedCornerShape(16.dp)).clickable { desk.error = null; desk.detail = false; desk.jobId = job.id }.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ownerAgName(job), color = TextMain, fontSize = 17.sp, fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (unread) Text("Yeni", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp).background(AccentBlue, CircleShape).padding(horizontal = 9.dp, vertical = 2.dp))
                }
                if (job.repo != null && job.title.isNotBlank()) Text(job.title, color = TextMuted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AgStatusMark(job.look, text = job.label)
                    Spacer(Modifier.weight(1f))
                    Text(ownerAgWhen(job.createdAt), color = TextMuted, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
    }
    if (desk.jobs.isNotEmpty()) desk.error?.let { Text(it, color = AgRed, fontSize = 14.sp, maxLines = 2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
}

@Composable
private fun ColumnScope.AgJob(job: OwnerAgJob, desk: OwnerAgDesk) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    if (job.look == OwnerAgLook.RUNNING) LaunchedEffect(job.id) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val plain = remember(job.result) { ownerAgPlain(job.result) }
    val files by OwnerAgFiles.entries.collectAsState()
    val file = files[job.id]
    val context = LocalContext.current
    AgHeader(ownerAgName(job), null, desk::back)
    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.fillMaxWidth().background(CardColor, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AgStatusMark(job.look, 22, job.label)
            Text("Gönderildi: " + ownerAgWhen(job.createdAt), color = TextMuted, fontSize = 14.sp)
            if (job.look == OwnerAgLook.RUNNING) Text("Geçen süre: " + ownerAgElapsed(job.createdAt, now), color = TextMain, fontSize = 17.sp)
        }
        val summary = when (job.look) {
            OwnerAgLook.RUNNING -> if (job.cancelRequested) "Durduruluyor. Google onaylayınca burada görünür." else "Google'ın bilgisayarında çalışıyor. Bu ekranı kapatabilirsin, iş sürer."
            OwnerAgLook.DONE -> ownerAgSummary(plain).ifBlank { "İş bitti." }
            OwnerAgLook.HALF -> (ownerAgSummary(plain) + " Antigravity iş başı sınırına ulaştı, iş tamamlanmadı.").trim()
            OwnerAgLook.FAILED -> ownerAgReason(job).orEmpty()
            OwnerAgLook.STOPPED -> "Bu işi durdurdun."
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (job.look == OwnerAgLook.DONE || job.look == OwnerAgLook.HALF) "Ne yapıldı" else "Durum", color = TextMuted, fontSize = 13.sp)
            Text(summary, color = TextMain, fontSize = 17.sp, lineHeight = 24.sp)
        }
        if (job.hasFile) Column(Modifier.fillMaxWidth().background(CardColor, RoundedCornerShape(16.dp))
            .then(if (file?.kind == OwnerAgFiles.Kind.SAVED) Modifier.clickable { file?.let { OwnerAgFiles.open(context, it) } } else Modifier).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(when (file?.kind) {
                null -> "Dosya kaydediliyor"
                OwnerAgFiles.Kind.SAVED -> "İndirilenler'e kaydedildi"
                OwnerAgFiles.Kind.NONE, OwnerAgFiles.Kind.FOREIGN -> if (job.look == OwnerAgLook.HALF) "Dosya yok, iş yarım kaldı" else "Bu işin dosyası yok"
                OwnerAgFiles.Kind.FAILED -> "Dosya kaydedilemedi"
                OwnerAgFiles.Kind.OLD -> "Eski sürümde biten iş"
            }, color = if (file?.kind == OwnerAgFiles.Kind.SAVED) AgGreen else if (file?.kind == OwnerAgFiles.Kind.FAILED) AgRed else TextMuted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            when (file?.kind) {
                OwnerAgFiles.Kind.SAVED -> Text(file?.name.orEmpty(), color = TextMain, fontSize = 15.sp)
                OwnerAgFiles.Kind.OLD -> Text("Dosyası kendiliğinden inmez; istersen aşağıdan al.", color = TextMuted, fontSize = 14.sp)
                null -> {}
                OwnerAgFiles.Kind.NONE -> {}
                else -> if (!file?.reason.isNullOrBlank()) Text(file?.reason.orEmpty(), color = TextMuted, fontSize = 14.sp)
            }
        }
        if (job.title.isNotBlank()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Emrin", color = TextMuted, fontSize = 13.sp)
            Text(job.title + if (job.title.length >= 80) "…" else "", color = TextMain, fontSize = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
    AgBottom(desk.error) {
        if (plain.isNotBlank()) TextButton(onClick = { desk.detail = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Ayrıntı", color = Color(0xFF7FA5FF), fontSize = 16.sp) }
        if (job.hasFile && file?.kind in setOf(OwnerAgFiles.Kind.FAILED, OwnerAgFiles.Kind.OLD)) AgPrimary("Tekrar indir", true, desk.busy) { desk.download(job) }
        if (job.continuable) {
            if (job.look == OwnerAgLook.HALF) AgPrimary("Kaldığı yerden devam", desk.running == null, desk.busy) { desk.goOn(job) }
            else AgSecondary("Düzeltme iste", !desk.busy) { desk.improve(job) }
            Text(if (job.look == OwnerAgLook.HALF) "Aynı çalışma alanında sürer; bugünkü haktan bir tane kullanır." else "Aynı işin üstüne yeni isteğini yazarsın; baştan başlamaz.", color = TextMuted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        if (job.open) AgSecondary(if (job.cancelRequested) "Durduruluyor" else "Durdur", !desk.busy && !job.cancelRequested, AgRed) { desk.stop(job) }
        else if (!job.continuable) AgSecondary("Yeni emir yaz", true) { desk.back(); desk.jobsTab = false }
    }
}

@Composable
private fun ColumnScope.AgTechnical(job: OwnerAgJob, desk: OwnerAgDesk) {
    AgHeader("Ayrıntı", null, desk::back)
    SelectionContainer(Modifier.fillMaxWidth().weight(1f)) {
        Text(remember(job.result) { ownerAgPlain(job.result) }, color = TextMain, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp))
    }
}
