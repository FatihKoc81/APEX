package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.credentials.exceptions.GetCredentialCancellationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

@Composable
internal fun PlayAccountGate(activity: ComponentActivity) {
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<PlaySession?>(null) }
    var busy by remember { mutableStateOf(PlayAccountApi.configured) }
    var error by remember { mutableStateOf<String?>(null) }
    var ownerExtensionsOpen by remember { mutableStateOf(false) }
    var reviewAvailable by remember { mutableStateOf(false) }
    var reviewDialog by remember { mutableStateOf(false) }
    var reviewCode by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        if (!PlayAccountApi.configured) return@LaunchedEffect
        try { reviewAvailable = PlayAccountApi.reviewAvailable() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { }
    }
    suspend fun accept(value: PlaySession) {
        if (!withContext(Dispatchers.IO) { PlaySessionStore.save(activity, value) }) {
            runCatching { PlayAccountApi.revoke(value) }
            throw IllegalStateException("Oturum güvenli şekilde kaydedilemedi.")
        }
        if (value.access == PlayAccess.OWNER) {
            GithubLink.load(activity)
            Links.load(activity)
            if (!GithubLink.handleIntent(activity, activity.intent)) Links.handleIntent(activity, activity.intent)
        }
        ReviewVoiceScope.bind(value)
        session = value
    }
    LaunchedEffect(Unit) {
        if (!PlayAccountApi.configured) return@LaunchedEffect
        try {
            val saved = withContext(Dispatchers.IO) {
                activity.getSharedPreferences("apex_device_auth", android.content.Context.MODE_PRIVATE)
                    .edit().remove("device_token").remove("device_id").commit()
                PlaySessionStore.load(activity)
            }
            if (saved != null) accept(PlayAccountApi.resume(saved))
        } catch (e: CancellationException) { throw e }
        catch (e: PlayHttpError) {
            if (e.status == 401 || e.status == 403) withContext(Dispatchers.IO) { PlaySessionStore.clear(activity) }
            else error = "Oturum doğrulanamadı. Bağlantını kontrol et."
        } catch (_: Exception) { error = "Oturum doğrulanamadı. Tekrar giriş yap." }
        finally { busy = false }
    }

    fun finishSession(revoke: Boolean, deleted: Boolean, pending: Boolean = false) {
        val old = session ?: return
        ReviewVoiceScope.clear()
        session = null; ownerExtensionsOpen = false; busy = true; error = null
        if (old.review) {
            activity.stopService(Intent(activity, WakeService::class.java))
            ScreenShare.stop(activity)
        }
        if (old.access == PlayAccess.OWNER) {
            http.dispatcher.cancelAll()
            activity.stopService(Intent(activity, WakeService::class.java))
            if (ScreenShare.active.value) ScreenShare.stop(activity)
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    PlaySessionStore.clear(activity)
                    if (deleted && old.access == PlayAccess.OWNER) {
                        check(activity.getSharedPreferences("apex_device_auth", android.content.Context.MODE_PRIVATE)
                            .edit().remove("chat_history").remove("chat_archive").remove("pending_merge_task").commit())
                    }
                }
                if (deleted && old.access == PlayAccess.OWNER) {
                    GithubLink.forget(activity)
                    listOf("gmail", "google_calendar", "google_drive", "slack").forEach { Links.forget(activity, it) }
                }
                if (revoke) PlayAccountApi.revoke(old)
                if (deleted) android.widget.Toast.makeText(activity,
                    if (pending) "Silme talebi alındı. Sunucudaki son temizleme sürüyor." else "APEX hesabın silindi.",
                    android.widget.Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                error = if (pending) "Silme talebi alındı; bu telefondaki bazı veriler temizlenemedi."
                else if (deleted) "Hesap silindi; bu telefondaki bazı veriler temizlenemedi."
                else "Bu telefonda çıkış yapıldı; sunucu oturumunun sonlandırıldığı doğrulanamadı."
            }
            finally { runCatching { PlayAccountApi.clearGoogleState(activity) }; busy = false }
        }
    }
    fun closeSession(revoke: Boolean) = finishSession(revoke, deleted = false)
    fun closeDeletedAccount(pending: Boolean) = finishSession(revoke = false, deleted = true, pending = pending)

    MaterialTheme(colorScheme = darkColorScheme(background = Color(0xFF090909))) {
        val current = session
        if (current != null && current.access == PlayAccess.OWNER) key(current.token, ownerExtensionsOpen) {
            if (ownerExtensionsOpen) PlayMemberHome(activity, current, ::closeSession, ::closeDeletedAccount, onBack = { ownerExtensionsOpen = false })
            else ApexHome(current, onAddModel = { ownerExtensionsOpen = true }, onSessionEnd = ::closeSession, onAccountDeleted = ::closeDeletedAccount)
        }
        else if (current != null && current.access == PlayAccess.MEMBER) key(current.token) { PlayMemberHome(activity, current, ::closeSession, ::closeDeletedAccount) }
        else {
            if (reviewDialog) AlertDialog(
                onDismissRequest = { if (!busy) { reviewDialog = false; reviewCode = "" } },
                title = { Text("Google Play inceleme girişi") },
                text = { Column {
                    Text("Yalnızca Google Play inceleme ekibi içindir. Normal hesaplar Google ile giriş yapar.")
                    OutlinedTextField(reviewCode, { reviewCode = it.take(96) }, enabled = !busy, singleLine = true,
                        label = { Text("İnceleme kodu") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), visualTransformation = PasswordVisualTransformation())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                } },
                confirmButton = { TextButton(enabled = !busy && reviewCode.trim().length in 43..96, onClick = {
                    val code = reviewCode.trim()
                    reviewCode = ""; busy = true; error = null
                    scope.launch {
                        try { accept(PlayAccountApi.signInForReview(code)); reviewDialog = false }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { error = "İnceleme girişi tamamlanamadı. Kodu kontrol edip yeniden dene." }
                        finally { busy = false }
                    }
                }) { Text("İncelemeye başla") } },
                dismissButton = { TextButton(enabled = !busy, onClick = { reviewDialog = false; reviewCode = ""; error = null }) { Text("Vazgeç") } })
            val drawer = rememberDrawerState(DrawerValue.Closed)
            ModalNavigationDrawer(drawerState = drawer, drawerContent = {
                ModalDrawerSheet {
                    Column(Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)) {
                        Text("APEX", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.weight(1f))
                        TextButton(enabled = !busy && PlayAccountApi.configured, onClick = {
                            busy = true; error = null
                            scope.launch {
                                try {
                                    drawer.close()
                                    accept(PlayAccountApi.signIn(activity))
                                } catch (e: CancellationException) { throw e }
                                catch (_: GetCredentialCancellationException) {}
                                catch (_: Exception) { error = "Google ile giriş tamamlanamadı. Tekrar dene." }
                                finally { busy = false }
                            }
                        }) { Icon(Icons.Outlined.Person, null); Spacer(Modifier.width(8.dp)); Text("Giriş yap") }
                        if (reviewAvailable) TextButton(enabled = !busy, onClick = {
                            reviewCode = ""; error = null; reviewDialog = true
                            scope.launch { drawer.close() }
                        }) { Text("Google Play inceleme girişi") }
                    }
                }
            }) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        IconButton(onClick = { scope.launch { drawer.open() } }, modifier = Modifier.align(Alignment.TopStart)) {
                            Icon(Icons.Default.Menu, "Menüyü aç")
                        }
                        Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Image(painterResource(R.drawable.apex_mark), contentDescription = null, modifier = Modifier.size(78.dp))
                            Spacer(Modifier.height(12.dp))
                            Text("APEX", style = MaterialTheme.typography.headlineSmall)
                            Text(if (busy) "Oturum kontrol ediliyor…" else "Başlamak için menüden giriş yap.")
                            if (!PlayAccountApi.configured) Text("Play giriş ayarları hazır değil.", color = MaterialTheme.colorScheme.error)
                            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
}

internal fun playInitials(name: String?): String {
    if (name.isNullOrBlank()) return ""
    val words = name.trim().split(Regex("\\s+")).mapNotNull { word -> word.firstOrNull { it.isLetterOrDigit() } }
    return when (words.size) {
        0 -> ""
        1 -> words.first().toString()
        else -> "" + words.first() + words.last()
    }.uppercase(Locale("tr", "TR"))
}

@Composable
internal fun PlayProfileAvatar(displayName: String?, onClick: () -> Unit) {
    val initials = playInitials(displayName)
    Surface(onClick = onClick, shape = CircleShape, color = Color(0xFF23644D),
        modifier = Modifier.size(48.dp).semantics { contentDescription = "Ayarlar" }) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            if (initials.isNotEmpty()) Text(initials, color = Color.White)
            else Icon(Icons.Outlined.Person, null, tint = Color.White)
        }
    }
}

@Composable
internal fun PlaySettings(activity: ComponentActivity, session: PlaySession, close: () -> Unit, models: () -> Unit,
    logout: () -> Unit, onAccountDeleted: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var deleteBusy by remember { mutableStateOf(false) }
    var deleteConfirm by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var reviewDeleteCode by remember { mutableStateOf("") }
    var logOutConfirm by remember { mutableStateOf(false) }
    var privacy by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = close, title = { Text("Ayarlar") }, text = {
        Column(Modifier.fillMaxWidth()) {
            Text(session.displayName ?: "Google hesabı", style = MaterialTheme.typography.titleMedium)
            Text(if (session.review) "Google Play inceleme hesabı" else "Hesap · Google ile giriş")
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            TextButton(onClick = models) { Text(if (session.access == PlayAccess.OWNER) "Model eklentileri" else "Ücretsiz model") }
            TextButton(onClick = { privacy = true }) { Text("Veri kontrolleri") }
            TextButton(onClick = { logOutConfirm = true }) { Text("Oturumu kapat", color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Kapat") } })
    if (logOutConfirm) AlertDialog(
        onDismissRequest = { logOutConfirm = false }, title = { Text("Oturum kapatılsın mı?") },
        text = { Text(if (session.review) "Yeniden inceleme koduyla giriş yapabilirsin." else "Bu telefonda Google ile yeniden giriş yapman gerekecek.") },
        confirmButton = { TextButton(onClick = logout) { Text("Oturumu kapat") } },
        dismissButton = { TextButton(onClick = { logOutConfirm = false }) { Text("Vazgeç") } })
    if (privacy) AlertDialog(onDismissRequest = { privacy = false }, title = { Text("Veri kontrolleri") },
        text = { Column {
            Text(if (session.review) "Bu geçici inceleme hesabında kişisel Google hesabı kullanılmaz. Normal kullanıcılar için hesap silme sayfasını açabilirsin." else "APEX hesabını kalıcı olarak silebilir veya silme sayfasını web tarayıcısında açabilirsin.")
            TextButton(onClick = {
                runCatching {
                    val url = PlayOrigin.url("/privacy/data-deletion")
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
                }.onFailure {
                    android.widget.Toast.makeText(activity, "Silme sayfası açılamadı.", android.widget.Toast.LENGTH_LONG).show()
                }
            }) { Text("Web sayfasını aç") }
        } },
        confirmButton = { TextButton(onClick = {
            privacy = false; deleteConfirm = true; deleteError = null; reviewDeleteCode = ""
        }) { Text(if (session.review) "İnceleme hesabını sil" else "Hesabı sil", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { privacy = false }) { Text("Vazgeç") } })
    if (deleteConfirm) AlertDialog(
        onDismissRequest = { if (!deleteBusy) { deleteConfirm = false; reviewDeleteCode = "" } },
        title = { Text("APEX hesabın kalıcı olarak silinsin mi?") },
        text = { Column {
            Text(if (session.review) "Bu işlem inceleme hesabını ve oturumlarını siler. Aynı inceleme koduyla daha sonra temiz bir hesap açabilirsin." else "Bu işlem geri alınamaz. APEX hesabın, oturumların ve bağlı model anahtarların silinir. Google hesabın silinmez. Aynı Google hesabını yeniden doğrulaman gerekir.")
            if (session.review) OutlinedTextField(reviewDeleteCode, { reviewDeleteCode = it.take(96) },
                enabled = !deleteBusy, singleLine = true, label = { Text("İnceleme kodu") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), visualTransformation = PasswordVisualTransformation())
            if (deleteBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 16.dp))
            deleteError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp)) }
        } },
        confirmButton = { TextButton(enabled = !deleteBusy && (!session.review || reviewDeleteCode.trim().length in 43..96), onClick = {
            val code = reviewDeleteCode.trim(); reviewDeleteCode = ""
            deleteBusy = true; deleteError = null
            scope.launch {
                try {
                    val complete = if (session.review) { PlayAccountApi.deleteReviewAccount(session, code); true }
                        else PlayAccountApi.deleteAccount(activity, session)
                    onAccountDeleted(!complete)
                } catch (e: CancellationException) { throw e }
                catch (_: GetCredentialCancellationException) { }
                catch (e: PlayHttpError) {
                    deleteError = if (session.review) "İnceleme hesabı silinemedi. Kodu kontrol et."
                    else if (e.status == 403) "Bu APEX hesabına bağlı Google hesabını seç."
                    else "Silme işlemi doğrulanamadı. Daha sonra tekrar dene."
                } catch (_: Exception) { deleteError = "Silme işlemi doğrulanamadı. Bağlantını kontrol et." }
                finally { deleteBusy = false }
            }
        }) { Text(if (session.review) "Kodla doğrula ve sil" else "Google ile doğrula ve sil", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(enabled = !deleteBusy, onClick = { deleteConfirm = false; reviewDeleteCode = "" }) { Text("Vazgeç") } })

}

private data class PlayProvider(val id: String, val label: String, val configured: Boolean, val defaultModel: String)
private data class MemberTurn(val role: String, val text: String, val reportId: String? = null)
private data class MemberChat(val id: String = UUID.randomUUID().toString(), val turns: List<MemberTurn> = emptyList())

@Composable
private fun PlayMemberHome(activity: ComponentActivity, session: PlaySession, onSessionEnd: (Boolean) -> Unit,
    onAccountDeleted: (Boolean) -> Unit, onBack: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    var settings by remember { mutableStateOf(false) }
    var providers by remember { mutableStateOf(emptyList<PlayProvider>()) }
    var configure by remember { mutableStateOf(onBack != null) }
    var chosen by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<String?>(null) }
    var keyInput by remember { mutableStateOf("") }
    var chats by remember { mutableStateOf(listOf(MemberChat())) }
    var chatId by remember { mutableStateOf(chats.first().id) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var reportTarget by remember { mutableStateOf<MemberTurn?>(null) }
    var reported by remember { mutableStateOf(setOf<String>()) }
    val owner = session.access == PlayAccess.OWNER && !session.review
    DisposableEffect(session.token) {
        onDispose {
            if (session.review && ReviewVoiceScope.matches(session)) {
                ReviewVoiceScope.disableWake(session.token)
                activity.stopService(Intent(activity, WakeService::class.java))
                ScreenShare.stop(activity)
            }
        }
    }
    val chat = chats.first { it.id == chatId }
    val ready = providers.filter { it.configured }
    val active = ready.firstOrNull { it.id == chosen }

    suspend fun refresh() {
        val data = PlayAccountApi.providers(session)
        providers = (0 until data.length()).map { data.getJSONObject(it) }.mapNotNull {
            val id = it.getString("id")
            if (id != "groq" && !(owner && id in setOf("deepseek", "kimi"))) null
            else PlayProvider(id, it.getString("label"), it.optBoolean("configured"), it.optString("defaultModel"))
        }
        if (providers.none { it.id == chosen && it.configured }) chosen = providers.firstOrNull { it.configured }?.id
    }
    fun request(error: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true; notice = null
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: PlayHttpError) { if (e.status == 401) onSessionEnd(false) else notice = if (e.status == 429) "Kullanım sınırına ulaştın. Biraz sonra tekrar dene." else error }
            catch (_: Exception) { notice = error }
            finally { busy = false }
        }
    }
    LaunchedEffect(session.token) { request("Sağlayıcılar alınamadı.") { refresh() } }
    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        ModalDrawerSheet {
            Column(Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)) {
                Text("APEX", style = MaterialTheme.typography.headlineSmall)
                if (session.reviewVision && session.review && session.access == PlayAccess.MEMBER) ReviewVoiceControls(activity, session)
                LazyColumn(Modifier.weight(1f)) {
                    items(chats, key = { it.id }) { item ->
                        TextButton(onClick = { chatId = item.id; input = ""; scope.launch { drawer.close() } }) {
                            Text(item.turns.firstOrNull()?.text?.take(60) ?: "Yeni sohbet", maxLines = 1)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        if (chats.last().turns.isNotEmpty()) chats = chats + MemberChat()
                        chatId = chats.last().id; input = ""
                        scope.launch { drawer.close() }
                    }) { Text("Sohbet") }
                    PlayProfileAvatar(session.displayName) { scope.launch { drawer.close() }; settings = true }
                }
            }
        }
    }) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(12.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = ApexHeaderMargin - 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ApexHeaderButton(label = "Menüyü aç", onClick = { scope.launch { drawer.open() } }) {
                        Icon(Icons.Default.Menu, contentDescription = null, tint = Color.White)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(active?.defaultModel?.ifBlank { "APEX" } ?: "APEX", modifier = Modifier.weight(1f))
                    if (onBack != null) TextButton(onClick = onBack) { Text("Ana ekran") }
                    TextButton(onClick = { configure = true }) { Text(if (owner) "Model ekle" else "Ücretsiz") }
                }
                if (ready.isEmpty()) Text("Ücretsiz model şu anda hazır değil.")
                if (ready.size > 1) Row { ready.forEach { p -> TextButton(onClick = { chosen = p.id }, enabled = p.id != chosen) { Text(p.label) } } }
                LazyColumn(Modifier.weight(1f)) {
                    items(chat.turns) { t ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.padding(10.dp)) {
                                Text(if (t.role == "user") "Sen" else "APEX")
                                Text(t.text)
                                if (t.role == "assistant" && t.reportId != null) {
                                    if (t.reportId in reported) Text("Bildirildi", style = MaterialTheme.typography.labelSmall)
                                    else TextButton(enabled = !busy, onClick = { reportTarget = t }) { Text("Yanıtı bildir") }
                                }
                            }
                        }
                    }
                }
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(input, { input = it.take(if (owner && active?.id != "groq") 8_000 else 4_000) }, Modifier.weight(1f), enabled = active != null,
                        label = { Text("Mesaj") }, maxLines = 4)
                    TextButton(enabled = !busy && input.isNotBlank() && active != null, onClick = {
                        val provider = active ?: return@TextButton
                        val submitted = input.trim()
                        val currentId = chat.id
                        val turns = (chat.turns + MemberTurn("user", submitted)).takeLast(20)
                        fun encode(t: List<MemberTurn>) = JSONArray(t.map { JSONObject().put("role", it.role).put("content", it.text) })
                        var context = turns
                        val bytes = if (provider.id == "groq") 8_000 else 64_000
                        while (context.size > 1 && encode(context).toString().toByteArray(Charsets.UTF_8).size > bytes) context = context.drop(1)
                        val data = encode(context)
                        if (data.toString().toByteArray(Charsets.UTF_8).size > bytes) { notice = "Mesaj çok uzun. Kısaltıp tekrar dene."; return@TextButton }
                        request(if (owner && provider.id != "groq") "Mesaj gönderilemedi. Sağlayıcını ve anahtarını kontrol et." else "Mesaj gönderilemedi. Biraz sonra tekrar dene.") {
                            val reply = PlayAccountApi.chat(session, provider.id, data)
                            chats = chats.map { if (it.id == currentId) it.copy(turns = turns + MemberTurn("assistant", reply.text, reply.reportId)) else it }
                            if (chatId == currentId && input.trim() == submitted) input = ""
                        }
                    }) { Text("Gönder") }
                }
            }
        }
    }
    reportTarget?.let { selected ->
        AlertDialog(
            onDismissRequest = { if (!busy) reportTarget = null },
            title = { Text("Bu yanıtı bildir?") },
            text = { Text("Yalnızca seçtiğin APEX yanıtının ilk 1.600 karakteri incelenmek üzere geliştiriciye gönderilir. Mesajların ve diğer sohbetlerin eklenmez.") },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                val id = selected.reportId ?: return@TextButton
                reportTarget = null
                request("Yanıt bildirilemedi. Bildirme süresi dolmuş olabilir.") {
                    PlayAccountApi.report(session, id)
                    reported = reported + id
                    notice = "Yanıt bildirildi."
                }
            }) { Text("Bildir") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { reportTarget = null }) { Text("Vazgeç") } },
        )
    }
    if (settings) PlaySettings(activity, session, { settings = false }, { settings = false; configure = true },
        { onSessionEnd(true) }, onAccountDeleted)
    if (configure) AlertDialog(onDismissRequest = { configure = false }, title = { Text(if (owner) "Model eklentileri" else "Ücretsiz Groq") },
        text = { Column {
            Text(if (owner) "Sahip çalışma alanında, kendi sağlayıcı hesabından ek modeller bağlayabilirsin." else "Groq ile ücretsiz sohbet edebilirsin. Abonelik veya API anahtarı gerekmez. Kullanım sınırlıdır.")
            if (providers.isEmpty()) TextButton(enabled = !busy, onClick = { request("Sağlayıcılar alınamadı.") { refresh() } }) { Text("Yenile") }
            providers.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.label, modifier = Modifier.weight(1f))
                    if (owner && p.id != "groq") TextButton(enabled = !busy, onClick = { keyInput = ""; edit = p.id }) { Text(if (p.configured) "Değiştir" else "Anahtar ekle") }
                    if (owner && p.configured && p.id != "groq") TextButton(enabled = !busy, onClick = {
                        request("Anahtar kaldırılamadı.") { PlayAccountApi.removeProvider(session, p.id); refresh() }
                    }) { Text("Kaldır") }
                }
            }
            notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton(onClick = { configure = false }) { Text("Kapat") } })
    edit?.let { id ->
        AlertDialog(onDismissRequest = { keyInput = ""; edit = null }, title = { Text("Sağlayıcı API anahtarı") },
            text = { OutlinedTextField(keyInput, { keyInput = it.take(512) }, visualTransformation = PasswordVisualTransformation(),
                singleLine = true, label = { Text("Gizli API anahtarı") }) },
            confirmButton = { TextButton(enabled = !busy && keyInput.isNotBlank(), onClick = {
                val credential = keyInput.trim(); keyInput = ""; edit = null
                request("Anahtar kaydedilemedi.") { PlayAccountApi.saveProvider(session, id, credential); refresh() }
            }) { Text("Kaydet") } },
            dismissButton = { TextButton(onClick = { keyInput = ""; edit = null }) { Text("Vazgeç") } })
    }
}
