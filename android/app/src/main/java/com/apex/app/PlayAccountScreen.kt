package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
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

    fun closeSession(revoke: Boolean) {
        val old = session ?: return
        session = null; ownerExtensionsOpen = false; busy = true
        if (old.access == PlayAccess.OWNER) {
            http.dispatcher.cancelAll()
            activity.stopService(Intent(activity, WakeService::class.java))
            if (ScreenShare.active.value) ScreenShare.stop(activity)
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { PlaySessionStore.clear(activity) }
                if (revoke) PlayAccountApi.revoke(old)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Bu telefonda çıkış yapıldı; sunucu oturumunun sonlandırıldığı doğrulanamadı." }
            finally { runCatching { PlayAccountApi.clearGoogleState(activity) }; busy = false }
        }
    }
    MaterialTheme(colorScheme = darkColorScheme(background = Color(0xFF090909))) {
        val current = session
        if (current != null && current.access == PlayAccess.OWNER) key(current.token, ownerExtensionsOpen) {
            if (ownerExtensionsOpen) PlayMemberHome(activity, current, ::closeSession, onBack = { ownerExtensionsOpen = false })
            else ApexHome(current, onAddModel = { ownerExtensionsOpen = true }, onSessionEnd = ::closeSession)
        }
        else if (current != null && current.access == PlayAccess.MEMBER) key(current.token) { PlayMemberHome(activity, current, ::closeSession) }
        else {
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
internal fun PlaySettings(activity: ComponentActivity, session: PlaySession, close: () -> Unit, models: () -> Unit, logout: () -> Unit) {
    var logOutConfirm by remember { mutableStateOf(false) }
    var privacy by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = close, title = { Text("Ayarlar") }, text = {
        Column(Modifier.fillMaxWidth()) {
            Text(session.displayName ?: "Google hesabı", style = MaterialTheme.typography.titleMedium)
            Text("Hesap · Google ile giriş")
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            TextButton(onClick = models) { Text("Model eklentileri") }
            TextButton(onClick = { privacy = true }) { Text("Veri kontrolleri") }
            TextButton(onClick = { logOutConfirm = true }) { Text("Oturumu kapat", color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Kapat") } })
    if (logOutConfirm) AlertDialog(
        onDismissRequest = { logOutConfirm = false }, title = { Text("Oturum kapatılsın mı?") },
        text = { Text("Bu telefonda Google ile yeniden giriş yapman gerekecek.") },
        confirmButton = { TextButton(onClick = logout) { Text("Oturumu kapat") } },
        dismissButton = { TextButton(onClick = { logOutConfirm = false }) { Text("Vazgeç") } })
    if (privacy) AlertDialog(onDismissRequest = { privacy = false }, title = { Text("Veri kontrolleri") },
        text = { Text("APEX hesabı ve verileri için silme talebini web üzerinden başlatabilirsin. Bağlantıyı açmak verileri silmez.") },
        confirmButton = { TextButton(onClick = {
            runCatching {
                val url = PlayOrigin.url("/privacy/data-deletion")
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
            }.onSuccess { privacy = false }.onFailure {
                android.widget.Toast.makeText(activity, "Silme sayfası açılamadı.", android.widget.Toast.LENGTH_LONG).show()
            }
        }) { Text("Silme talebi başlat") } },
        dismissButton = { TextButton(onClick = { privacy = false }) { Text("Vazgeç") } })
}

private data class PlayProvider(val id: String, val label: String, val configured: Boolean, val defaultModel: String)
private data class MemberTurn(val role: String, val text: String)
private data class MemberChat(val id: String = UUID.randomUUID().toString(), val turns: List<MemberTurn> = emptyList())

@Composable
private fun PlayMemberHome(activity: ComponentActivity, session: PlaySession, onSessionEnd: (Boolean) -> Unit, onBack: (() -> Unit)? = null) {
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
    val chat = chats.first { it.id == chatId }
    val ready = providers.filter { it.configured }
    val active = ready.firstOrNull { it.id == chosen }

    suspend fun refresh() {
        val data = PlayAccountApi.providers(session)
        providers = (0 until data.length()).map { data.getJSONObject(it) }.mapNotNull {
            val id = it.getString("id")
            if (id !in setOf("deepseek", "kimi")) null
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
            catch (e: PlayHttpError) { if (e.status == 401) onSessionEnd(false) else notice = error }
            catch (_: Exception) { notice = error }
            finally { busy = false }
        }
    }
    LaunchedEffect(session.token) { request("Sağlayıcılar alınamadı.") { refresh() } }
    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        ModalDrawerSheet {
            Column(Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)) {
                Text("APEX", style = MaterialTheme.typography.headlineSmall)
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Default.Menu, "Menüyü aç") }
                    Text(active?.defaultModel?.ifBlank { "APEX" } ?: "APEX", modifier = Modifier.weight(1f))
                    if (onBack != null) TextButton(onClick = onBack) { Text("Ana ekran") }
                    TextButton(onClick = { configure = true }) { Text("Model ekle") }
                }
                if (ready.isEmpty()) Text("Henüz model yok. Kendi API anahtarınla DeepSeek veya Kimi ekleyebilirsin.")
                if (ready.size > 1) Row { ready.forEach { p -> TextButton(onClick = { chosen = p.id }, enabled = p.id != chosen) { Text(p.label) } } }
                LazyColumn(Modifier.weight(1f)) {
                    items(chat.turns) { t ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.padding(10.dp)) { Text(if (t.role == "user") "Sen" else "APEX"); Text(t.text) }
                        }
                    }
                }
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(input, { input = it.take(8_000) }, Modifier.weight(1f), enabled = active != null,
                        label = { Text("Mesaj") }, maxLines = 4)
                    TextButton(enabled = !busy && input.isNotBlank() && active != null, onClick = {
                        val provider = active ?: return@TextButton
                        val submitted = input.trim()
                        val currentId = chat.id
                        val turns = (chat.turns + MemberTurn("user", submitted)).takeLast(20)
                        val data = JSONArray(turns.map { JSONObject().put("role", it.role).put("content", it.text) })
                        request("Mesaj gönderilemedi. Sağlayıcını ve anahtarını kontrol et.") {
                            val reply = PlayAccountApi.chat(session, provider.id, data)
                            chats = chats.map { if (it.id == currentId) it.copy(turns = turns + MemberTurn("assistant", reply)) else it }
                            if (chatId == currentId && input.trim() == submitted) input = ""
                        }
                    }) { Text("Gönder") }
                }
            }
        }
    }
    if (settings) PlaySettings(activity, session, { settings = false }, { settings = false; configure = true }, { onSessionEnd(true) })
    if (configure) AlertDialog(onDismissRequest = { configure = false }, title = { Text("Model eklentileri") },
        text = { Column {
            Text("APEX içinde ücretli paket yok. Model kullanımı kendi sağlayıcı hesabına aittir.")
            if (providers.isEmpty()) TextButton(enabled = !busy, onClick = { request("Sağlayıcılar alınamadı.") { refresh() } }) { Text("Yenile") }
            providers.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.label, modifier = Modifier.weight(1f))
                    TextButton(enabled = !busy, onClick = { keyInput = ""; edit = p.id }) { Text(if (p.configured) "Değiştir" else "Anahtar ekle") }
                    if (p.configured) TextButton(enabled = !busy, onClick = {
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
