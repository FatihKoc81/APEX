package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.credentials.exceptions.GetCredentialCancellationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

private class OwnerGatewayUnavailable:Exception()

internal enum class PlayGoogleLoginIssue { CANCELLED, PROVIDER, SERVER, NETWORK }

/** No raw OAuth exception, token, email or private account information is displayed. */
internal fun playGoogleLoginFailureText(issue: PlayGoogleLoginIssue, testPackage: Boolean): String {
    val detail = when (issue) {
        PlayGoogleLoginIssue.CANCELLED -> "Google ile giriş tamamlanmadı. Tekrar deneyebilirsin."
        PlayGoogleLoginIssue.PROVIDER -> "Google giriş hizmeti işlemi tamamlayamadı. Tekrar deneyebilirsin."
        PlayGoogleLoginIssue.SERVER -> "Google hesabı APEX sunucusunda doğrulanamadı. Tekrar deneyebilirsin."
        PlayGoogleLoginIssue.NETWORK -> "Google giriş bağlantısı tamamlanamadı. İnternetini kontrol edip tekrar dene."
    }
    return if (testPackage && (issue == PlayGoogleLoginIssue.CANCELLED || issue == PlayGoogleLoginIssue.PROVIDER))
        "$detail\nHesabı seçtiğin halde geri dönüyorsa APEX Test'in ayrı Android OAuth paket ve imza kaydını kontrol et." else detail
}

@Composable
internal fun PlayAccountGate(activity: ComponentActivity) {
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<PlaySession?>(null) }
    var busy by remember { mutableStateOf(PlayAccountApi.reviewConfigured) }
    var error by remember { mutableStateOf<String?>(null) }
    var googleHelp by remember { mutableStateOf(false) }
    val testPackage = activity.packageName == APEX_TEST_PACKAGE
    val ownerApi=remember(testPackage) { OwnerTestApi.create(activity.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,activity) }
    val ownerEnabled=ownerApi!=null
    var ownerSession by remember { mutableStateOf<OwnerTestSession?>(null) }
    var ownerInitialConfig by remember { mutableStateOf<JSONObject?>(null) }
    var ownerSnapshot by remember { mutableStateOf(OwnerWorkspaceSnapshot()) }
    // False until the server has confirmed the stored owner session once in this process.
    var ownerVerified by remember { mutableStateOf(false) }
    // Only the short read of the encrypted local session: nothing but the plain background is drawn meanwhile.
    var restoring by remember { mutableStateOf(true) }
    var ownerMarker by remember { mutableStateOf(OwnerTestBuild.SUBJECT_MARKER.takeIf{it.matches(Regex("[a-f0-9]{64}"))}?:OwnerRoutingMarkerStore.load(activity)) }
    var enrollDialog by remember { mutableStateOf(false) }
    var enrollCode by remember { mutableStateOf("") }
    fun rememberOwnerMarker(marker:String){val pinned=OwnerTestBuild.SUBJECT_MARKER;if(pinned.isNotBlank()&&pinned!=marker)throw OwnerGatewayUnavailable();val cached=ownerMarker;if(cached!=null&&cached!=marker)throw OwnerGatewayUnavailable();check(OwnerRoutingMarkerStore.save(activity,marker));ownerMarker=marker}
    fun showGoogleFailure(issue: PlayGoogleLoginIssue) {
        error = playGoogleLoginFailureText(issue, testPackage)
        googleHelp = testPackage && (issue == PlayGoogleLoginIssue.CANCELLED || issue == PlayGoogleLoginIssue.PROVIDER)
    }
    var reviewAvailable by remember { mutableStateOf(false) }
    var reviewDialog by remember { mutableStateOf(false) }
    var reviewCode by remember { mutableStateOf("") }
    LaunchedEffect(restoring,ownerSession,session) {
        if (!PlayAccountApi.reviewConfigured || restoring||ownerSession!=null||session!=null) return@LaunchedEffect
        try { reviewAvailable = PlayAccountApi.reviewAvailable() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { }
    }
    suspend fun accept(value: PlaySession) {
        if (!withContext(Dispatchers.IO) { PlaySessionStore.save(activity, value) }) {
            runCatching { PlayAccountApi.revoke(value) }
            throw IllegalStateException("Oturum güvenli şekilde kaydedilemedi.")
        }
        ReviewVoiceScope.bind(value)
        session = value
    }
    suspend fun acceptOwner(value:OwnerTestSession) {
        val api=checkNotNull(ownerApi)
        val data=api.initialConfiguration(value)
        data.getJSONArray("providers")
        check(value.active())
        if(!withContext(Dispatchers.IO){OwnerSessionStore.save(activity,value)}){runCatching{api.logout(value)};throw IllegalStateException("Özel oturum kaydedilemedi.")}
        withContext(Dispatchers.IO){PlaySessionStore.clear(activity)}
        withContext(Dispatchers.IO){OwnerWorkspaceStore.saveConfig(activity,data)}
        ownerSnapshot=withContext(Dispatchers.IO){OwnerWorkspaceStore.load(activity)}
        ReviewVoiceScope.clear();session=null;ownerInitialConfig=data;ownerVerified=true;ownerSession=value
    }
    suspend fun unifiedGoogleLogin() {
        if(!ownerEnabled){accept(PlayAccountApi.signIn(activity));return}
        val api=checkNotNull(ownerApi)
        val ownerChallenge=try{api.challenge()}catch(e:CancellationException){throw e}catch(_:Exception){null}
        if(ownerChallenge!=null)rememberOwnerMarker(ownerChallenge.routingMarker)
        val marker=ownerMarker?:throw OwnerGatewayUnavailable()
        val nonce=ownerChallenge?.nonce?:PlayAccountApi.signInChallenge()
        val token=PlayAccountApi.googleTokenForNonce(activity,nonce)
        when(selectOwnerRoute(unverifiedGoogleSubjectForRouting(token),marker,ownerChallenge!=null)){
            OwnerLoginRoute.OWNER -> try{acceptOwner(api.exchangeGoogleToken(token).copy(displayName=unverifiedGoogleDisplayName(token)))}catch(e:CancellationException){throw e}catch(_:Exception){throw OwnerGatewayUnavailable()}
            OwnerLoginRoute.MEMBER -> accept(PlayAccountApi.signInWithGoogleToken(token))
            OwnerLoginRoute.OWNER_UNAVAILABLE -> throw OwnerGatewayUnavailable()
        }
    }
    // Start: open the stored account's workspace at once from this phone; the server is asked afterwards.
    LaunchedEffect(Unit) {
        if (!PlayAccountApi.reviewConfigured&&!ownerEnabled) {restoring=false;busy=false;return@LaunchedEffect}
        try {
            if(ownerEnabled){
                val local=withContext(Dispatchers.IO){OwnerSessionStore.restore(activity)}
                if(local.status in setOf(OwnerRestoreStatus.VALID,OwnerRestoreStatus.RENEWABLE)){
                    val snapshot=withContext(Dispatchers.IO){OwnerWorkspaceStore.load(activity)}
                    ownerSnapshot=snapshot;ownerInitialConfig=snapshot.config;ownerVerified=false
                    ownerSession=checkNotNull(local.session)
                    return@LaunchedEffect
                }
                if(local.status in setOf(OwnerRestoreStatus.EXPIRED,OwnerRestoreStatus.UNREADABLE)){
                    withContext(Dispatchers.IO){PlaySessionStore.clear(activity)}
                    if(local.status==OwnerRestoreStatus.UNREADABLE)OwnerTaskNotifications.suspendChecks(activity)
                    error=if(local.status==OwnerRestoreStatus.EXPIRED)"Kişisel APEX oturumunun süresi doldu. Google ile yeniden giriş yap."else"Kişisel oturum güvenli biçimde açılamadı. Google ile yeniden giriş yap."
                    return@LaunchedEffect
                }
                // One-time Test-only migration: old member token lacks owner routing evidence.
                val migrated=withContext(Dispatchers.IO){val p=activity.getSharedPreferences("apex_owner_login_migration",android.content.Context.MODE_PRIVATE);val done=p.getString("marker",null)=="owner-routing-v1";if(!done){PlaySessionStore.clear(activity);p.edit().putString("marker","owner-routing-v1").commit()};done}
                if(!migrated)return@LaunchedEffect
            }
            val saved = withContext(Dispatchers.IO) {
                activity.getSharedPreferences("apex_device_auth", android.content.Context.MODE_PRIVATE)
                    .edit().remove("device_token").remove("device_id").commit()
                PlaySessionStore.load(activity)
            }
            if (saved != null) { ReviewVoiceScope.bind(saved); session = saved }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "Kayıtlı oturum okunamadı. Google ile yeniden giriş yap." }
        finally { restoring=false;busy=false }
        // Member account: confirm in the background; only a definite refusal closes it.
        val stored=session?:return@LaunchedEffect
        var wait=2000L
        while(session?.token==stored.token&&stored.active()){
            try{
                val fresh=PlayAccountApi.resume(stored)
                if(session?.token==stored.token)accept(fresh)
                return@LaunchedEffect
            }catch(e:CancellationException){throw e}
            catch(e:PlayHttpError){
                if(e.status==401||e.status==403){
                    if(session?.token!=stored.token)return@LaunchedEffect
                    ReviewVoiceScope.clear();session=null
                    withContext(Dispatchers.IO){PlaySessionStore.clear(activity)}
                    error="Oturum artık geçerli değil. Google ile yeniden giriş yap.";return@LaunchedEffect
                }
            }catch(_:Exception){}
            kotlinx.coroutines.delay(wait);wait=minOf(wait*2,60000)
        }
    }
    // The stored owner session is confirmed and renewed while the workspace stays on screen. A sleeping
    // server or missing internet never hides it; a definite refusal or the end of its life does.
    LaunchedEffect(ownerSession?.identityKey) {
        val current=ownerSession?:return@LaunchedEffect
        val api=ownerApi?:return@LaunchedEffect
        var retry=1000L
        while(ownerSession?.identityKey==current.identityKey){
            var refused=false
            if(current.usable()){
                try{
                    if(ownerVerified)api.ensureFresh(current)
                    else{
                        val config=api.startupConfiguration(current)
                        withContext(Dispatchers.IO){OwnerWorkspaceStore.saveConfig(activity,config)}
                        ownerInitialConfig=config;ownerVerified=true
                    }
                    retry=1000L
                    kotlinx.coroutines.delay((current.expiresAt-System.currentTimeMillis()-(if(current.renewable())360000 else 0)).coerceAtLeast(1000))
                    continue
                }catch(e:CancellationException){throw e}catch(e:Exception){refused=ownerRestoreRejected(e)}
                if(!refused){kotlinx.coroutines.delay(retry);retry=minOf(retry*2,30000);continue}
            }
            scope.launch{
                if(ownerSession?.identityKey!=current.identityKey)return@launch
                busy=true;ownerSession=null;ownerInitialConfig=null;ownerVerified=false
                try{
                    withContext(Dispatchers.IO){OwnerSessionStore.clear(activity);PlaySessionStore.clear(activity);current.deviceAlias?.let{OwnerDeviceProof.clear(it)}}
                    if(refused)OwnerTaskNotifications.suspendChecks(activity)
                    ReviewVoiceScope.clear();OwnerWakeScope.clear();activity.stopService(Intent(activity,WakeService::class.java));ScreenShare.stop(activity)
                    error=if(refused)"Kişisel APEX oturumu artık geçerli değil. Google ile yeniden giriş yap."else"Kişisel APEX oturumunun süresi doldu. Google ile yeniden giriş yap."
                }finally{busy=false}
            }
            return@LaunchedEffect
        }
    }

    fun finishSession(revoke: Boolean, deleted: Boolean, pending: Boolean = false) {
        val old = session ?: return
        ReviewVoiceScope.clear()
        session = null; busy = true; error = null
        if (old.scopedVoice()) {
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

    fun closeOwnerSession(revoke:Boolean=true){val old=ownerSession?:return;ownerSession=null;ownerInitialConfig=null;ownerVerified=false;busy=true;error=if(revoke)null else "Kişisel oturum artık geçerli değil. Google ile yeniden giriş yap.";OwnerTaskNotifications.suspendChecks(activity);ReviewVoiceScope.clear();OwnerWakeScope.clear();activity.stopService(Intent(activity,WakeService::class.java));ScreenShare.stop(activity)
        scope.launch{try{withContext(Dispatchers.IO){OwnerSessionStore.clear(activity);if(revoke){OwnerWorkspaceStore.clear(activity);OwnerWakeScope.want(activity,false)}};if(revoke)ownerApi?.logout(old)else old.deviceAlias?.let{OwnerDeviceProof.clear(it)}}catch(e:CancellationException){throw e}catch(_:Exception){error="Bu cihazdan çıkış yapıldı; sunucu oturumunu sonlandırma doğrulanamadı."}finally{runCatching{PlayAccountApi.clearGoogleState(activity)};busy=false}}
    }
    ApexTheme {
        val currentOwner=ownerSession
        val current = session
        if(currentOwner!=null&&ownerApi!=null)key(currentOwner.identityKey){PlayMemberHome(activity,null,{revoke->closeOwnerSession(revoke)},{},owner=OwnerWorkspace(ownerApi,currentOwner,ownerInitialConfig,ownerSnapshot))}
        else if(restoring)Box(Modifier.fillMaxSize().background(ApexCanvas))
        else if (current != null && current.access == PlayAccess.MEMBER) key(current.token) { PlayMemberHome(activity, current, ::closeSession, ::closeDeletedAccount) }
        else {
            if(enrollDialog)AlertDialog(onDismissRequest={if(!busy){enrollDialog=false;enrollCode=""}},title={Text("Kişisel APEX hesabını kur")},text={Column{
                Text("Tek kullanımlık kurulum kodunu gir. Ardından yalnız kendi Google hesabını seç. Şifre veya Google token paylaşılmaz.")
                OutlinedTextField(enrollCode,{enrollCode=it.take(43)},singleLine=true,enabled=!busy,label={Text("Kurulum kodu")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),visualTransformation=PasswordVisualTransformation())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            }},confirmButton={TextButton(enabled=!busy&&enrollCode.matches(Regex("[A-Za-z0-9_-]{43}")),onClick={val code=enrollCode;enrollCode="";busy=true;error=null;scope.launch{
                try{val api=checkNotNull(ownerApi);val nonce=api.enrollmentChallenge(code);val googleToken=PlayAccountApi.googleTokenForNonce(activity,nonce);val enrolled=api.nativeEnrollment(googleToken,nonce);rememberOwnerMarker(enrolled.routingMarker);enrollDialog=false
                    if(enrolled.session!=null)acceptOwner(enrolled.session)else error="Kişisel hesap doğrulandı. Şimdi Google ile giriş yap."
                }catch(e:CancellationException){throw e}catch(_:GetCredentialCancellationException){error="Google hesabı seçilmedi. Kurulum tamamlanmadı."}catch(_:Exception){error="Kişisel hesap kurulumu tamamlanamadı. Kod kullanılmış olabilir; yeni kurulum bağlantısı iste."}finally{busy=false}
            }}){Text("Google ile doğrula")}},dismissButton={TextButton(enabled=!busy,onClick={enrollDialog=false;enrollCode=""}){Text("Vazgeç")}})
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
            // Signed out: one page with one button. There is no empty menu to open.
            Box(Modifier.fillMaxSize().background(ApexCanvas).statusBarsPadding().navigationBarsPadding()) {
                Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(painterResource(R.drawable.apex_mark), contentDescription = "APEX Yapay Zekâ Üssü", modifier = Modifier.size(96.dp).clip(RoundedCornerShape(20.dp)))
                    Spacer(Modifier.height(22.dp))
                    Text("APEX", color = TextMain, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(28.dp))
                    Button(enabled = !busy && PlayAccountApi.configured, shape = RoundedCornerShape(50), modifier = Modifier.fillMaxWidth().height(54.dp), onClick = {
                        busy = true; error = null; googleHelp = false
                        scope.launch {
                            try { unifiedGoogleLogin() }
                            catch (e: CancellationException) { throw e }
                            catch (_: OwnerGatewayUnavailable) { error=if(ownerMarker==null)"Kişisel hesap kurulumu veya bağlantısı henüz hazır değil. Kurulum koduyla doğrula veya tekrar dene."else "Kişisel model bağlantısı şu anda kullanılamıyor. Groq hesabına geçilmedi; tekrar dene." }
                            catch (_: GetCredentialCancellationException) { showGoogleFailure(PlayGoogleLoginIssue.CANCELLED) }
                            catch (e: PlayHttpError) { showGoogleFailure(if (e.status == 401 || e.status == 403) PlayGoogleLoginIssue.SERVER else PlayGoogleLoginIssue.NETWORK) }
                            catch (_: androidx.credentials.exceptions.GetCredentialException) { showGoogleFailure(PlayGoogleLoginIssue.PROVIDER) }
                            catch (_: java.io.IOException) { showGoogleFailure(PlayGoogleLoginIssue.NETWORK) }
                            catch (_: Exception) { showGoogleFailure(PlayGoogleLoginIssue.PROVIDER) }
                            finally { busy = false }
                        }
                    }) {
                        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = TextMain, strokeWidth = 2.dp)
                        else Text("Google ile giriş yap", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if(ownerEnabled&&ownerMarker==null&&OwnerTestBuild.SUBJECT_MARKER.isBlank())TextButton(enabled=!busy,onClick={enrollDialog=true;enrollCode="";error=null}){Text("Kişisel hesabı kur")}
                    if (reviewAvailable) TextButton(enabled = !busy, onClick = { reviewCode = ""; error = null; googleHelp = false; reviewDialog = true }) { Text("Google Play inceleme girişi", color = TextMuted) }
                    if (!PlayAccountApi.configured) Text("Google ile giriş ayarı hazır değil.", color = MaterialTheme.colorScheme.error)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp)) }
                    if (googleHelp) TextButton(onClick = {
                        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.cloud.google.com/auth/clients?project=apex-play-c9ea6"))) }
                            .onFailure { error = "Google Cloud istemci sayfası açılamadı." }
                    }) { Text("Google giriş kaydını aç", color = AccentBlue) }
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

internal const val APEX_TEST_PACKAGE = "com.fatihkoc.apexassistant.test"
private fun testPackageName(activity: ComponentActivity) = activity.packageName == APEX_TEST_PACKAGE
internal const val APEX_TEST_CERT_SHA256 = "99c7198653692072ef9f0c3a0c3fb917bed66dc41978b2f6ceb588b19cfd6634"
internal fun testReleaseUrl(packageName: String, version: Int, signerSha256: String): String? =
    if (packageName == APEX_TEST_PACKAGE && version > 0 && signerSha256.replace(":", "").lowercase(Locale.ROOT) == APEX_TEST_CERT_SHA256)
        "https://github.com/FatihKoc81/APEX/releases/tag/apex-test-$version" else null

private val PlayDrawerColor = Color(0xFF212121)
private val PlayDrawerSelected = Color(0xFF424242)
private val PlayAvatarGreen = Color(0xFF1FA463)

@Composable
internal fun PlayDrawerIconRow(icon: ImageVector, title: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 24.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (enabled) TextMain else TextMuted, modifier = Modifier.size(25.dp))
        Spacer(Modifier.width(18.dp))
        Text(title, color = if (enabled) TextMain else TextMuted, fontSize = 18.sp)
    }
}

@Composable
private fun PlayMenuButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = "Menüyü aç" }) {
        Canvas(Modifier.size(22.dp)) {
            val stroke = 1.8.dp.toPx()
            drawLine(TextMain, Offset(size.width * .12f, size.height * .36f), Offset(size.width * .88f, size.height * .36f), stroke, StrokeCap.Round)
            drawLine(TextMain, Offset(size.width * .12f, size.height * .64f), Offset(size.width * .66f, size.height * .64f), stroke, StrokeCap.Round)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayHistoryRow(title:String,selected:Boolean,pinned:Boolean,menuExpanded:Boolean,onDismiss:()->Unit,onClick:()->Unit,onLongClick:()->Unit,onDelete:()->Unit,onPin:()->Unit,onRename:()->Unit) {
    Box(Modifier.fillMaxWidth()){
        Row(Modifier.fillMaxWidth().background(if(selected)PlayDrawerSelected else Color.Transparent)
            .combinedClickable(onClick=onClick,onLongClick=onLongClick).semantics { contentDescription="Sohbet: $title";stateDescription=if(pinned)"Sabitlenmiş sohbet"else"Sabitlenmemiş sohbet" }.padding(horizontal=24.dp,vertical=16.dp),verticalAlignment=Alignment.CenterVertically){
            Text(title,color=TextMain,fontSize=17.sp,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
            if(pinned){Spacer(Modifier.width(8.dp));Icon(Icons.Outlined.PushPin,contentDescription=null,tint=TextMuted,modifier=Modifier.size(17.dp))}
        }
        DropdownMenu(expanded=menuExpanded,onDismissRequest=onDismiss,modifier=Modifier.width(240.dp),
            shape=RoundedCornerShape(20.dp),containerColor=Color(0xFF2D2D2D),border=BorderStroke(.75.dp,Color(0xFF484848))){
            val red=Color(0xFFFF6868)
            DropdownMenuItem(text={Text("Sil",color=red,fontSize=16.sp)},leadingIcon={Icon(Icons.Outlined.Delete,null,tint=red)},onClick=onDelete)
            DropdownMenuItem(text={Text(if(pinned)"Sabitlemeyi kaldır"else"Sabitle",color=Color.White,fontSize=16.sp)},leadingIcon={Icon(Icons.Outlined.PushPin,null,tint=Color.White)},onClick=onPin)
            DropdownMenuItem(text={Text("Yeniden adlandır",color=Color.White,fontSize=16.sp)},leadingIcon={Icon(Icons.Outlined.Edit,null,tint=Color.White)},onClick=onRename)
        }
    }
}

@Composable
internal fun PlayProfileAvatar(displayName: String?, onClick: () -> Unit) {
    val initials = playInitials(displayName)
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = Color.Transparent, border = BorderStroke(1.dp, CardBorder),
        modifier = Modifier.size(54.dp).semantics { contentDescription = "Ayarlar" }) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(PlayAvatarGreen), contentAlignment = Alignment.Center) {
                if (initials.isNotEmpty()) Text(initials, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                else Icon(Icons.Outlined.Person, null, tint = Color.White)
            }
        }
    }
}

@Composable
internal fun PlaySettings(activity: ComponentActivity, session: PlaySession, close: () -> Unit, models: () -> Unit,
    logout: () -> Unit, onAccountDeleted: (Boolean) -> Unit, initialPrivacy: Boolean = false) {
    val scope = rememberCoroutineScope()
    var deleteBusy by remember { mutableStateOf(false) }
    var deleteConfirm by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var reviewDeleteCode by remember { mutableStateOf("") }
    var logOutConfirm by remember { mutableStateOf(false) }
    var privacy by remember { mutableStateOf(initialPrivacy) }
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

internal data class PlayProvider(val id: String, val label: String, val configured: Boolean, val defaultModel: String,val free:Boolean=false)

// Names match the normal APK; a name alone is never evidence of credentials or availability.
internal fun testProviderCatalog(groq: List<PlayProvider>): List<PlayProvider> = listOf(
    PlayProvider("kimi", "Kimi K3.1 Pro", false, "kimi-k3.1-pro"),
    PlayProvider("amazon_ergo", "Amazon Ergo 1.0", false, "global.amazon.ergo-1.0"),
    PlayProvider("openai", "OpenAI / ChatGPT", false, "gpt-4.1-mini"),
    PlayProvider("deepseek_v41", "DeepSeek V4.1", false, "deepseek-flash"),
    PlayProvider("muse_ember", "Muse Ember 1.1", false, "meta/muse-ember-1.1:free")
) + groq.filter { it.id == "groq" }

internal fun selectReadyProvider(providers: List<PlayProvider>, choice: String?): PlayProvider? =
    if (choice == null || choice == "auto") providers.firstOrNull { it.id == "groq" && it.configured }
    else providers.firstOrNull { it.id == choice && it.configured }

internal data class MemberTurn(val role: String, val text: String, val reportId: String? = null,val requestId:String?=null)
internal data class MemberChat(val id:String=UUID.randomUUID().toString(),val turns:List<MemberTurn> = emptyList(),val customTitle:String?=null,val pinned:Boolean=false){
    val title:String get()=customTitle?.takeIf{it.isNotBlank()}?:turns.firstOrNull{it.role=="user"}?.text?.replace("\n"," ")?.take(60)?:"Yeni sohbet"
}

internal data class OwnerWorkspace(val api:OwnerTestApi,val session:OwnerTestSession,val initialConfig:JSONObject?=null,val snapshot:OwnerWorkspaceSnapshot=OwnerWorkspaceSnapshot())
@Composable
internal fun PlayMemberHome(activity: ComponentActivity, session: PlaySession?, onSessionEnd: (Boolean) -> Unit,
    onAccountDeleted: (Boolean) -> Unit, onBack: (() -> Unit)? = null, owner:OwnerWorkspace?=null,
    memberProviders: suspend (PlaySession) -> JSONArray = PlayAccountApi::providers,
    memberChat: suspend (PlaySession, String, JSONArray) -> PlayChatReply = PlayAccountApi::chat) {
    check((session!=null)!=(owner!=null))
    val sessionKey=session?.token?:checkNotNull(owner).session.identityKey
    val displayName=session?.displayName?:owner?.session?.displayName
    // A renewable owner session is usable: every server call renews it first.
    fun sessionActive()=session?.active()?:owner?.session?.let{it.usable()}==true
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    // Nearly the same menu width in both orientations: with a much wider one the closed menu would read as "open" after rotating.
    val drawerWidth = minOf(LocalConfiguration.current.screenWidthDp * .8f, 340f).dp
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    var settings by remember { mutableStateOf(false) }
    var legacySettings by remember { mutableStateOf(false) }
    var settingsPrivacy by remember { mutableStateOf(false) }
    var providers by remember { mutableStateOf(emptyList<PlayProvider>()) }
    var configure by remember { mutableStateOf(false) }
    var chooseModel by remember { mutableStateOf(false) }
    var chosen by remember(sessionKey) { mutableStateOf<String?>("auto") }
    val listedProviders = providers
    val publicSnapshot=remember(sessionKey){session?.let{PlayMemberCache.load(activity,it)}}
    var chats by remember(sessionKey){mutableStateOf(publicSnapshot?.chats?:owner?.snapshot?.chats?.takeIf{it.isNotEmpty()}?:listOf(MemberChat()))}
    var temporary by remember(sessionKey){mutableStateOf(false)}
    var tempChat by remember(sessionKey){mutableStateOf(MemberChat())}
    var temporaryInfo by remember{mutableStateOf(false)}
    var voiceOpen by remember(sessionKey){mutableStateOf(false)}
    var voiceAutoStart by remember(sessionKey){mutableStateOf(false)}
    var realtimeOpen by remember(sessionKey){mutableStateOf(false)}
    var autoDictation by remember(sessionKey){mutableStateOf(false)}
    var ownerVoiceEnrollment by remember(sessionKey){mutableStateOf(false)}
    var ownerVoiceFilterVersion by remember(sessionKey){mutableIntStateOf(0)}
    val ownerVoiceProtected=remember(sessionKey,ownerVoiceFilterVersion){owner!=null&&OwnerVoiceProfileStore623.required(activity,owner.session)}
    var chatId by remember(sessionKey){mutableStateOf(publicSnapshot?.selected?.takeIf{id->chats.any{it.id==id}}?:owner?.snapshot?.chatId?.takeIf{id->chats.any{it.id==id}}?:chats.first().id)}
    var ownerDispatches by remember(sessionKey){mutableStateOf(owner?.snapshot?.dispatches.orEmpty())}
    var ownerSending by remember(sessionKey){mutableStateOf<String?>(null)}
    var ownerRepositoryPicker by remember(sessionKey){mutableStateOf(false)}
    var ownerRepository by remember(sessionKey){mutableStateOf<OwnerRepositoryTarget?>(null)}
    if(owner!=null)LaunchedEffect(sessionKey,chats,chatId,ownerDispatches){
        kotlinx.coroutines.delay(150)
        val savedChats=chats; val savedId=chatId;val savedDispatches=ownerDispatches
        withContext(Dispatchers.IO){OwnerWorkspaceStore.saveChats(activity,savedChats,savedId,savedDispatches)}
    }
    var publicDrafts by remember(sessionKey){mutableStateOf(publicSnapshot?.drafts.orEmpty())}
    var input by remember(sessionKey){mutableStateOf(publicDrafts[chatId].orEmpty())}
    val publicRevision=remember(sessionKey){java.util.concurrent.atomic.AtomicLong(System.nanoTime())}
    var notice by remember { mutableStateOf<String?>(null) }
    fun stashPublicDraft(){if(session!=null&&!temporary)publicDrafts=playDraftsWith(publicDrafts,chatId,input)}
    fun currentPublicDrafts()=if(session!=null&&!temporary)playDraftsWith(publicDrafts,chatId,input)else publicDrafts
    fun choosePublicChat(id:String){stashPublicDraft();temporary=false;tempChat=MemberChat();chatId=id;input=if(session!=null)publicDrafts[id].orEmpty()else ""}
    fun publicSnapshotNow():PlayMemberSnapshot{stashPublicDraft();return PlayMemberSnapshot(chats,chatId,publicDrafts,publicRevision.incrementAndGet())}
    if(session!=null){
        LaunchedEffect(sessionKey,chats,chatId,input,temporary,publicDrafts){
            val snapshot=publicSnapshotNow()
            kotlinx.coroutines.delay(150)
            val saved=withContext(Dispatchers.IO){PlayMemberCache.save(activity,session,snapshot)}
            if(!saved&&session.active()&&snapshot.revision==publicRevision.get())notice="Yerel sohbet geçmişi kaydedilemedi. Depolama alanını kontrol et."
        }
        val currentSnapshot by rememberUpdatedState(newValue={publicSnapshotNow()})
        DisposableEffect(sessionKey){
            val observer=androidx.lifecycle.LifecycleEventObserver{_,event->
                if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP)PlayMemberCache.save(activity,session,currentSnapshot())
            }
            activity.lifecycle.addObserver(observer)
            onDispose{activity.lifecycle.removeObserver(observer)}
        }
    }
    var busy by remember { mutableStateOf(false) }
    /** Commit menu mutations synchronously before presenting success. A stale debounced snapshot has a lower revision and cannot resurrect a deletion. */
    fun commitPublicHistory(next:List<MemberChat>,nextId:String,drafts:Map<String,String>):Boolean{
        val s=session?:return false
        if(busy||!s.active()||next.none{it.id==nextId}){notice="Önce devam eden mesaj tamamlanmalı.";return false}
        if(!PlayMemberCache.save(activity,s,PlayMemberSnapshot(next,nextId,drafts,publicRevision.incrementAndGet()))){notice="Sohbet değişikliği güvenli kaydedilemedi; önceki durum korundu.";return false}
        val changed=chatId!=nextId
        chats=next;chatId=nextId;publicDrafts=drafts
        if(changed)input=drafts[nextId].orEmpty()
        notice=null
        return true
    }
    var reportTarget by remember { mutableStateOf<MemberTurn?>(null) }
    var reported by remember { mutableStateOf(setOf<String>()) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<MemberChat?>(null) }
    var historyMenuId by remember(sessionKey){mutableStateOf<String?>(null)}
    var pendingRename by remember(sessionKey){mutableStateOf<String?>(null)}
    var renameText by remember(sessionKey){mutableStateOf("")}
    var nickname by remember(sessionKey) { mutableStateOf("") }
    var nicknameInput by remember { mutableStateOf("") }
    var customize by remember { mutableStateOf(false) }
    var additions by remember { mutableStateOf(false) }
    var dictationConsent by remember { mutableStateOf(false) }
    var testUpdateDialog by remember { mutableStateOf(false) }
    val ownerTaskNotifyPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        if(granted&&owner!=null&&sessionActive())OwnerTaskNotifications.enable(activity)
    }
    fun taskAccepted(reply:OwnerIngressReply){
        OwnerTaskNotifications.recordReceipt(activity,reply)
        if(OwnerTaskNotifications.notificationPermissionNeeded(activity)){
            runCatching{ownerTaskNotifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)}
        }
    }
    var ownerDictationSubmission by remember(sessionKey){mutableStateOf<String?>(null)}
    val dictation = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK && sessionActive()) {
            result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { spoken ->
                val recognized=spoken.trim()
                if(recognized.isNotBlank()){
                    input = (input + if (input.isBlank()) recognized else " " + recognized).take(4_000)
                    if(owner!=null)ownerDictationSubmission=input
                }
            }
        }
    }
    val importText = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && sessionActive()) scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching {
                activity.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                    val data = CharArray(4_001); var count = 0
                    while (count < data.size) { val n = reader.read(data,count,data.size-count); if(n < 0) break; count += n }
                    String(data,0,count).take(4_000)
                }
            }.getOrNull() }
            if (text != null && sessionActive()) input = text else notice = "Metin dosyası okunamadı."
        }
    }
    DisposableEffect(sessionKey) {
        onDispose {
            if (session!=null && ReviewVoiceScope.matches(session)) {
                ReviewVoiceScope.disableWake(session.token)
                activity.stopService(Intent(activity, WakeService::class.java))
                ScreenShare.stop(activity)
            }
        }
    }
    val chat = if(temporary)tempChat else chats.first { it.id == chatId }
    val messagesScroll=rememberLazyListState()
    LaunchedEffect(chat.id,chat.turns.size){if(chat.turns.isNotEmpty())messagesScroll.scrollToItem(chat.turns.lastIndex)}
    val active = if(owner!=null) {
        if(chosen=="auto")providers.firstOrNull{it.configured&&it.free}
        else providers.firstOrNull{it.configured&&it.id==chosen}
    } else selectReadyProvider(providers, chosen)
    var ownerTaskMode by remember(sessionKey){mutableStateOf(false)}
    var ownerTaskScreen by remember(sessionKey){mutableStateOf(false)}
    val ownerAg=remember(sessionKey){owner?.let{OwnerAgDesk(activity.applicationContext,it.api,it.session,scope)}}
    fun openAntigravity(job:String?=null){if(temporary)notice="Gizli oturumda Antigravity kullanılmaz." else ownerAg?.show(job)}
    var ownerTaskRows by remember(sessionKey){mutableStateOf(emptyList<OwnerTaskView>())}
    var ownerTaskNextCursor by remember(sessionKey){mutableStateOf<String?>(null)}
    var ownerTasksLoading by remember(sessionKey){mutableStateOf(false)}
    var ownerTaskError by remember(sessionKey){mutableStateOf<String?>(null)}
    var ownerTaskRefresh by remember(sessionKey){mutableIntStateOf(0)}
    var ownerCreative by remember{mutableStateOf(false)}
    var ownerSocial by remember{mutableStateOf(false)}
    var ownerMediaReady by remember(sessionKey){mutableStateOf(false)}
    val acceptsInput=if(owner!=null){if(chosen=="auto")providers.isEmpty()||providers.any{it.configured}else providers.any{it.id==chosen&&it.configured}}else active!=null
    fun closeDrawer() { scope.launch { drawer.close() } }
    fun openDrawer() { keyboard?.hide(); focus.clearFocus(force = true); scope.launch { drawer.open() } }
    LaunchedEffect(drawer) {
        snapshotFlow { drawer.targetValue == DrawerValue.Open }.collect { opening ->
            if (opening) { keyboard?.hide(); focus.clearFocus(force = true) }
        }
    }
    fun openSettings(privacy:Boolean=false){closeDrawer();if(privacy){settingsPrivacy=true;legacySettings=true}else settings=true}
    fun openLegacy(privacy:Boolean){settings=false;settingsPrivacy=privacy;legacySettings=true}
    fun startUpdate(){
        closeDrawer()
        when(activity.packageName){
            APEX_TEST_PACKAGE -> testUpdateDialog=true
            "com.fatihkoc.apexassistant" -> runCatching {
                // Play-distributed packages update through Google Play, never through an APK sideload.
                activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("market://details?id=com.fatihkoc.apexassistant")).setPackage("com.android.vending"))
            }.recoverCatching{
                activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://play.google.com/store/apps/details?id=com.fatihkoc.apexassistant")))
            }.onFailure { android.widget.Toast.makeText(activity,"Google Play açılamadı; bağlantını kontrol et.",android.widget.Toast.LENGTH_LONG).show() }
            else -> android.widget.Toast.makeText(activity,"Bu paket için güvenli güncelleme kanalı bulunamadı.",android.widget.Toast.LENGTH_LONG).show()
        }
    }
    fun openVoice(){if(busy||!sessionActive())return; if(owner!=null&&!temporary)realtimeOpen=true else if(providers.any{it.configured&&(if(owner!=null)it.free else it.id=="groq")})voiceOpen=true else notice="Hazır sesli model yok."}
    fun toggleTemporary(){if(busy||ownerDispatches.any{it.request.temporary})return;stashPublicDraft();temporary=!temporary;tempChat=MemberChat();input=if(!temporary&&session!=null)publicDrafts[chatId].orEmpty()else "";notice=null;ownerTaskMode=false;if(temporary)temporaryInfo=true}
    fun updateChat(id:String,turns:List<MemberTurn>){if(tempChat.id==id&&temporary)tempChat=tempChat.copy(turns=turns)else chats=chats.map{if(it.id==id)it.copy(turns=turns)else it}}
    fun newChat() {
        if (busy) return
        if(temporary){if(ownerDispatches.any{it.request.temporary})return;tempChat=MemberChat();input="";notice=null;closeDrawer();return}
        stashPublicDraft()
        val empty=if(session!=null)playBlankChat(chats,publicDrafts)else chats.firstOrNull{it.turns.isEmpty()}?:MemberChat()
        if(chats.none{it.id==empty.id}){if(session!=null&&chats.size>=300){notice="Yerel sohbet sınırı doldu. Bir sohbeti silmeden yeni sohbet açılamaz.";return};chats=chats+empty}
        choosePublicChat(empty.id);notice=null;closeDrawer()
    }
    suspend fun refresh(initialConfig:JSONObject?=null) {
        if(owner!=null){
            val data=initialConfig?:owner.api.configuration(owner.session);val rows=data.getJSONArray("providers");val media=data.optJSONArray("creative");ownerMediaReady=media!=null&&(0 until media.length()).any{media.getJSONObject(it).let{r->r.optString("id")=="image"&&r.optBoolean("ready")}}
            val labels=linkedMapOf("kimi" to "Kimi K3.1 Pro","amazon_ergo" to "Amazon Ergo 1.0","openai" to "OpenAI / ChatGPT","deepseek_v41" to "DeepSeek V4.1","muse_ember" to "Muse Ember 1.1")
            val mapped=(0 until rows.length()).map{rows.getJSONObject(it)}.associateBy{it.optString("id")}
            providers=labels.map{(id,label)->val r=mapped[id];PlayProvider(id,label,r?.optBoolean("configured")==true,r?.optString("model").orEmpty(),r?.optBoolean("free")==true)}
            if(chosen!="auto"&&providers.none{it.id==chosen&&it.configured}){chosen="auto";ownerTaskMode=false}
            return
        }
        val data = memberProviders(checkNotNull(session))
        providers = (0 until data.length()).map { data.getJSONObject(it) }.mapNotNull {
            val id = it.getString("id")
            if (id != "groq") null else PlayProvider(id, it.getString("label"), it.optBoolean("configured"), it.optString("defaultModel"))
        }
        if (chosen != "auto" && providers.none { it.id == chosen && it.configured }) chosen = "auto"
    }
    fun request(error: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true; notice = null
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: PlayHttpError) { if (e.status == 401) onSessionEnd(false) else notice = if (e.status == 429) "Kullanım sınırına ulaştın. Biraz sonra tekrar dene." else error }
            catch(e:OwnerHttpError){if(owner!=null&&ownerWorkspaceAuthRejected(e))onSessionEnd(false)else notice=ownerMultiFailureText(e)}
            catch (e: Exception) { notice = if(owner!=null)ownerFailureText(e)else error }
            finally { busy = false }
        }
    }
    fun turnsFor(entry:OwnerDispatchEntry)=if(entry.request.temporary&&tempChat.id==entry.chatId)tempChat.turns else chats.firstOrNull{it.id==entry.chatId}?.turns.orEmpty()
    suspend fun persistOwnerDispatches():Boolean{
        val savedChats=chats;val savedId=chatId;val savedDispatches=ownerDispatches
        return withContext(Dispatchers.IO){OwnerWorkspaceStore.saveChats(activity,savedChats,savedId,savedDispatches)}
    }
    fun concludeLocal(entry:OwnerDispatchEntry,text:String){
        updateChat(entry.chatId,ownerDispatchComplete(turnsFor(entry),entry.id,text))
        ownerDispatches=ownerDispatches.filterNot{it.id==entry.id}
    }
    fun dispatchOwner(entry:OwnerDispatchEntry,approvedPaid:Boolean=false){
        val o=owner?:return
        if(ownerSending!=null||!sessionActive())return
        val current=ownerDispatches.firstOrNull{it.id==entry.id}?:return
        if(approvedPaid&&current.status!="approval"||!approvedPaid&&current.status!="queued"&&!current.retryable())return
        if(current.attempts>=OWNER_OUTBOX_ATTEMPTS){notice="Yeniden deneme sınırı doldu. Görevleri kontrol et.";return}
        val frozen=current.request.let{if(current.attempts==0&&!it.temporary)it.copy(history=ownerDispatchHistory(turnsFor(current),current.id))else it}
        val sending=current.copy(request=frozen,status="sending",attempts=current.attempts+1,error="")
        ownerDispatches=ownerDispatchReplace(ownerDispatches,sending);ownerSending=sending.id;notice=null
        scope.launch{
            try{
                // Durable request UUID and exact history reach storage BEFORE any network side effect.
                if(!sending.request.temporary&&!persistOwnerDispatches())error("outbox_save_failed")
                val result=o.api.ingress(o.session,sending.request,approvePaid=approvedPaid)
                if(!sessionActive())return@launch
                if(result.kind=="approval"){
                    if(result.action=="paid_chat")ownerDispatches=ownerDispatchReplace(ownerDispatches,sending.copy(status="approval",approvalText=result.text))
                    else {concludeLocal(sending,"İşlem için görev ekranından açık onay gerekli.");ownerTaskRefresh++}
                }else{
                    val answer=if(result.kind=="command")when(result.status){
                        "waiting_approval"->"Görev kaydedildi. Onay bekliyor; henüz çalışmadı."
                        "completed"->"Bu görev daha önce tamamlandı. Ayrıntısını görevlerde görebilirsin."
                        "failed"->"Bu görev daha önce durdu. Ayrıntısını görevlerde görebilirsin."
                        "cancelled"->"Bu görev daha önce iptal edildi."
                        else->"Görev kaydedildi. Kimi yönetici ve uzman ekibi görev ekranında takip edilebilir."
                    }else result.text
                    concludeLocal(sending,answer)
                    if(result.kind=="command"){taskAccepted(result);ownerTaskRefresh++}
                }
                if(!sending.request.temporary)persistOwnerDispatches()
            }catch(e:CancellationException){throw e}
            catch(e:OwnerHttpError){
                if(ownerWorkspaceAuthRejected(e))onSessionEnd(false)
                else {ownerDispatches=ownerDispatchReplace(ownerDispatches,sending.copy(status="retry",error=ownerMultiFailureText(e)));if(!sending.request.temporary)persistOwnerDispatches()}
            }catch(e:Exception){
                ownerDispatches=ownerDispatchReplace(ownerDispatches,sending.copy(status="retry",error=if(e.message=="outbox_save_failed")"Yerel kayıt alınamadığı için gönderilmedi."else ownerMultiFailureText(e)))
                if(!sending.request.temporary)persistOwnerDispatches()
            }finally{ownerSending=null}
        }
    }
    // Serial request transport, not serial tasks: after a real task receipt, the composer and queue
    // continue whilst the encrypted server-side Kimi workers run independently.
    LaunchedEffect(sessionKey,ownerSending,ownerDispatches){
        if(ownerSending==null&&sessionActive())ownerDispatches.firstOrNull{it.status=="queued"}?.let{dispatchOwner(it)}
    }
    fun sendOwner(source:String="text"){
        if(owner==null||!sessionActive()){notice="Kişisel oturum sona erdi. Google ile yeniden giriş yap.";return}
        val submitted=input.trim();if(submitted.isBlank())return
        if(ownerDispatches.size>=OWNER_OUTBOX_LIMIT){notice="Yerel gönderim kuyruğu dolu. Bekleyen bir isteği sonuçlandır.";return}
        if(temporary&&ownerDispatches.any{it.request.temporary}){notice="Gizli oturumun yanıtını bekle.";return}
        val target=ownerRepository.takeIf{ownerTaskMode&&!temporary}
        val req=OwnerIngressRequest(text=submitted,source=source,provider=chosen?:"auto",
            history=if(temporary)emptyList()else boundedOwnerHistory(chat.turns.map{OwnerIngressTurn(it.role,it.text)}),
            temporary=temporary,forceCommand=ownerTaskMode&&!temporary,repository=target?.name,sourceBranch=target?.branch)
        if(!req.valid()||((target?.name?.length?:0)+submitted.length>3960&&target!=null)){notice="İstek çok uzun veya depo seçimi geçersiz.";return}
        val item=OwnerDispatchEntry(chat.id,req)
        // Critical latency fix: visible bubble and empty editable composer, without network wait.
        updateChat(chat.id,ownerDispatchAppend(chat.turns,item));input="";notice=null;ownerTaskMode=false;ownerRepository=null
        ownerDispatches=ownerDispatches+item
        keyboard?.hide();focus.clearFocus(force=true)
    }
    LaunchedEffect(ownerDictationSubmission){
        val dictated=ownerDictationSubmission?:return@LaunchedEffect
        ownerDictationSubmission=null
        if(owner!=null&&sessionActive()&&input==dictated)sendOwner("microphone")
    }
    // Antigravity refreshes itself beside the chat; opening or closing its screen only changes how often.
    if(ownerAg!=null){
        LaunchedEffect(ownerAg,ownerAg.open){ownerAg.follow()}
        DisposableEffect(ownerAg){
            val watch=androidx.lifecycle.LifecycleEventObserver{_,_->OwnerAgWatch.visible=activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)}
            activity.lifecycle.addObserver(watch);onDispose{activity.lifecycle.removeObserver(watch);OwnerAgWatch.visible=false}
        }
        val asked by OwnerAgWatch.requested.collectAsState()
        LaunchedEffect(asked){asked?.let{OwnerAgWatch.requested.value=null;closeDrawer();openAntigravity(it)}}
    }
    LaunchedEffect(sessionKey,ownerTaskScreen,ownerTaskRefresh){
        val o=owner?:return@LaunchedEffect
        OwnerTaskNotifications.resumeIfEnabled(activity)
        while(sessionActive()){
            ownerTasksLoading=true
            try{
                val page=o.api.multiTaskPage(o.session)
                if(!sessionActive())break
                val rows=page.tasks;ownerTaskRows=rows;ownerTaskNextCursor=page.nextCursor;ownerTaskError=null
                withContext(Dispatchers.IO){OwnerTaskNotifications.observe(activity,rows,o.session)}
            }catch(e:CancellationException){throw e}catch(e:OwnerHttpError){if(ownerWorkspaceAuthRejected(e)){onSessionEnd(false);break}else ownerTaskError=ownerMultiFailureText(e)}catch(e:Exception){ownerTaskError=ownerMultiFailureText(e)}
            finally{ownerTasksLoading=false}
            kotlinx.coroutines.delay(if(ownerTaskScreen)5000 else 12000)
        }
    }
    fun send() {
        if(owner!=null){sendOwner();return}
        val provider = active ?: return
        val submitted = input.trim(); if (submitted.isBlank() || busy || !sessionActive()) return
        val currentId = chat.id
        val turns = (chat.turns + MemberTurn("user", submitted)).takeLast(20)
        fun encode(t: List<MemberTurn>) = JSONArray(t.map { JSONObject().put("role", it.role).put("content", it.text) })
        var context = turns
        while (context.size > 1 && encode(context).toString().toByteArray(Charsets.UTF_8).size > 8_000) context = context.drop(1)
        val data = encode(context)
        if (data.toString().toByteArray(Charsets.UTF_8).size > 8_000) { notice = "Mesaj çok uzun. Kısaltıp tekrar dene."; return }
        keyboard?.hide(); focus.clearFocus(force = true)
        // The public member sees their own message immediately, without waiting for network response.
        updateChat(currentId,turns); input = "";if(!temporary)publicDrafts=publicDrafts-currentId
        request("Mesaj gönderilemedi. Biraz sonra tekrar dene.") {
            val reply = memberChat(checkNotNull(session), provider.id, data)
            updateChat(currentId,turns+MemberTurn("assistant",reply.text,if(temporary)null else reply.reportId))
        }
    }
    // The model list fills in quietly; the message box is never blocked by it.
    LaunchedEffect(sessionKey,owner?.initialConfig) {
        if(owner!=null){owner.initialConfig?.let{runCatching{refresh(it)}};return@LaunchedEffect}
        var wait=2000L
        while(sessionActive()){
            try{refresh();break}catch(e:CancellationException){throw e}
            catch(e:PlayHttpError){if(e.status==401){onSessionEnd(false);break}}catch(_:Exception){}
            kotlinx.coroutines.delay(wait);wait=minOf(wait*2,60000)
        }
    }
    // One back gesture too many after closing a screen must not throw the owner out of APEX: leaving takes two.
    var leaving by remember{mutableStateOf(false)}
    BackHandler(enabled=!leaving){
        leaving=true;android.widget.Toast.makeText(activity,"Çıkmak için bir daha geri git.",android.widget.Toast.LENGTH_SHORT).show()
        scope.launch{kotlinx.coroutines.delay(2500);leaving=false}
    }
    // Back closes the open menu first; dialogs and screens close themselves.
    BackHandler(enabled=drawer.isOpen){closeDrawer()}
    ModalNavigationDrawer(drawerState = drawer, scrimColor = Color.Black.copy(alpha = .55f), drawerContent = {
        ModalDrawerSheet(drawerContainerColor = PlayDrawerColor, drawerShape = RoundedCornerShape(0.dp), modifier = Modifier.width(drawerWidth)) {
            Column(Modifier.fillMaxHeight().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (searching) {
                        Surface(color = CardColor, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f).height(48.dp)) {
                            Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) Text("Sohbetlerde ara", color = TextMuted, fontSize = 16.sp)
                                BasicTextField(query, { query = it }, singleLine = true, textStyle = TextStyle(color = TextMain, fontSize = 16.sp),
                                    cursorBrush = SolidColor(TextMain), modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Sohbetlerde ara" })
                            }
                        }
                    } else Text("APEX", color = TextMain, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(10.dp))
                    Surface(color = Color.Transparent, shape = CircleShape, border = BorderStroke(1.dp, CardBorder),
                        onClick = { searching = !searching; if (!searching) query = "" }, modifier = Modifier.size(52.dp)) {
                        Box(contentAlignment = Alignment.Center) { Icon(if (searching) Icons.Default.Close else Icons.Default.Search, contentDescription = "Sohbetlerde ara", tint = TextMain, modifier = Modifier.size(24.dp)) }
                    }
                }
                val filtered=(if(temporary)emptyList()else chats).filter{(it.turns.isNotEmpty()||session!=null&&!publicDrafts[it.id].isNullOrBlank())&&(query.isBlank()||playHistoryTitle(it,publicDrafts).contains(query.trim(),ignoreCase=true))}
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if (query.isBlank()) {
                        item("customize") { PlayDrawerIconRow(Icons.Outlined.Person, "Özelleştir") { closeDrawer(); nicknameInput = nickname; customize = true } }
                        if (session!=null&&session.scopedVoice()) item("wake") { ReviewVoiceControls(activity, session) } else if(owner!=null)item("wake"){OwnerWakeRow(activity)}
                        item("models") { PlayDrawerIconRow(Icons.Default.Tune, "Yapay zekâ sağlayıcıları") { closeDrawer(); configure = true } }
                        item("account") { PlayDrawerIconRow(Icons.Outlined.VerifiedUser, "Hesap ve güvenlik") { openSettings() } }
                        // The owner's data controls live in the settings behind the profile picture; Antigravity takes this row.
                        if(owner!=null)item("antigravity"){PlayDrawerIconRow(Icons.Default.Tune,"Google Antigravity"){closeDrawer();openAntigravity()}}
                        // Public privacy and Play update controls are in the same profile Settings panel.
                        item("div") { HorizontalDivider(color = CardBorder, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) }
                    }
                    if (filtered.isEmpty()) item("empty") { Text(if (query.isBlank()) "Henüz kayıtlı sohbet yok." else "Eşleşen sohbet yok.", color = TextMuted, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) }
                    val sorted=if(session!=null)sortPlayChats660(filtered,chatId)else filtered.sortedByDescending{it.id==chatId}
                    val visible = if (showAll || query.isNotBlank()) sorted else sorted.take(8)
                    items(visible,key={it.id}){item->
                        PlayHistoryRow(playHistoryTitle(item,publicDrafts),item.id==chatId,item.pinned,historyMenuId==item.id,
                            onDismiss={historyMenuId=null},
                            onClick={if(!busy&&ownerDispatches.none{it.request.temporary}){choosePublicChat(item.id);notice=null;closeDrawer()}},
                            onLongClick={if(!busy){if(session!=null)historyMenuId=item.id else if(ownerDispatches.any{it.chatId==item.id})notice="Önce bu sohbetin bekleyen isteğini sonuçlandır."else pendingDelete=item}},
                            onDelete={historyMenuId=null;pendingDelete=item},
                            onPin={historyMenuId=null;if(session!=null)commitPublicHistory(chats.map{if(it.id==item.id)it.copy(pinned=!it.pinned)else it},chatId,currentPublicDrafts())},
                            onRename={historyMenuId=null;pendingRename=item.id;renameText=playHistoryTitle(item,publicDrafts)})
                    }
                    if (!showAll && query.isBlank() && sorted.size > 8) item("all") { Text("Tümünü gör…", color = TextMuted, fontSize = 17.sp, modifier = Modifier.fillMaxWidth().clickable { showAll = true }.padding(horizontal = 24.dp, vertical = 14.dp)) }
                }
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = AccentBlue, shape = RoundedCornerShape(50), onClick = { newChat() }, modifier = Modifier.height(54.dp)) {
                        Row(Modifier.padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Outlined.Edit, null, tint = Color.White, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(10.dp)); Text("Sohbet", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
                    }
                    Spacer(Modifier.weight(1f)); PlayProfileAvatar(displayName) { openSettings() }
                }
            }
        }
    }) {
        Box(Modifier.fillMaxSize().background(ApexCanvas).imePadding()) {
            val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 60.dp
            Column(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 12.dp).padding(bottom = 10.dp)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (chat.turns.isEmpty()) Column(Modifier.align(Alignment.Center).padding(horizontal = 24.dp).padding(top = topInset, bottom = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(painterResource(R.drawable.apex_mark), contentDescription = "APEX Yapay Zekâ Üssü", modifier = Modifier.size(96.dp).clip(RoundedCornerShape(20.dp)))
                        Spacer(Modifier.height(22.dp))
                        Text(if(temporary)"Gizli oturum"else playWelcomeText660(displayName), color = TextMain, fontSize = 24.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        if(temporary)Text("Geçici sohbet geçmişe eklenmez; sağlayıcının veri politikaları geçerlidir.",color=TextMuted,fontSize=13.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=12.dp));if (!acceptsInput&&providers.isNotEmpty()) Text(if(owner!=null)"Hazır kişisel model bulunamadı."else"Ücretsiz model şu anda hazır değil.", color = TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 16.dp))
                    } else LazyColumn(Modifier.fillMaxSize(), state=messagesScroll, contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = topInset, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        items(chat.turns) { t ->
                            if (t.role == "user") Column(Modifier.fillMaxWidth().padding(start = 48.dp), horizontalAlignment = Alignment.End) {
                                Surface(color = CardColor, shape = RoundedCornerShape(20.dp)) { Text(t.text, color = TextMain, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 15.dp, vertical = 10.dp)) }
                                ownerDispatches.firstOrNull{it.id==t.requestId}?.let{entry->
                                    Text(when(entry.status){"queued"->"Gönderim sırasında";"sending"->"Gönderiliyor…";"approval"->"Açık onay bekliyor";else->entry.error.ifBlank{"Gönderim doğrulanamadı"}},color=TextMuted,fontSize=12.sp)
                                    if(entry.retryable())TextButton(enabled=ownerSending==null,onClick={dispatchOwner(entry)}){Text("Aynı isteği yeniden denetle")}
                                    if(entry.status=="queued"||entry.status=="retry")TextButton(onClick={concludeLocal(entry,if(entry.attempts==0)"Yerel gönderim iptal edildi."else"Yerel yeniden deneme kaldırıldı. Sunucu görevi başladıysa Görevler ekranından durdurabilirsin.")}){Text("Kuyruktan kaldır")}
                                }
                            } else Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                                Text(t.text, color = TextMain, fontSize = 16.sp, lineHeight = 24.sp)
                                if (t.reportId != null) {
                                    if (t.reportId in reported) Text("Bildirildi", color = TextMuted, fontSize = 12.sp)
                                    else TextButton(enabled = !busy, onClick = { reportTarget = t }) { Text("Yanıtı bildir", color = TextMuted) }
                                }
                            }
                        }
                    }
                }
                if(owner!=null&&!temporary)Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                    val activeCount=ownerTaskRows.count{it.status=="running"||it.status=="queued"}
                    val approvalCount=ownerTaskRows.count{it.status=="waiting_approval"}
                    Text("Kimi yönetici · $activeCount çalışan/sırada"+(if(approvalCount>0)" · $approvalCount onay bekliyor"else "")+(if(ownerDispatches.isNotEmpty())" · "+ownerDispatches.size+" gönderim"else ""),modifier=Modifier.weight(1f),color=TextMuted,fontSize=12.sp)
                    TextButton(onClick={ownerTaskScreen=true;ownerTaskRefresh++}){Text("Görevler")}
                }
                if(ownerAg!=null&&!temporary)ownerAgStrip(ownerAg.jobs,ownerAg.seenIds)?.let{line->Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(line,modifier=Modifier.weight(1f),color=TextMuted,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    TextButton(onClick={openAntigravity(ownerAgStripJob(ownerAg.jobs,ownerAg.seenIds)?.id)}){Text("Gör")}
                }}
                if(owner!=null&&!temporary&&ownerRepository!=null)Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(ownerRepository!!.name+(ownerRepository!!.branch?.let{" · "+it}?:""),modifier=Modifier.weight(1f),color=TextMuted,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    TextButton(onClick={ownerRepository=null}){Text("Kaldır")}
                }
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(4.dp)) }
                Surface(modifier = Modifier.fillMaxWidth(), color = CardColor, shape = RoundedCornerShape(28.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { additions = true }, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.Add, "Ekle", tint = TextMain) }
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            if (input.isEmpty()) Text(if (busy&&owner==null) "APEX yanıtlıyor…" else "Emret...", color = TextMuted, fontSize = 16.sp)
                            BasicTextField(input, { input = it.take(4_000) }, enabled = owner!=null||!busy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp).semantics { contentDescription = "Mesaj" },
                                textStyle = TextStyle(color = TextMain, fontSize = 16.sp, lineHeight = 22.sp), cursorBrush = SolidColor(TextMain), maxLines = 6)
                        }
                        if (input.isBlank() && !busy) IconButton(onClick = { dictationConsent = true }, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.Mic, "Dikte et", tint = TextMain, modifier = Modifier.size(22.dp)) }
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(38.dp).clip(CircleShape).background(if (input.isNotBlank() || busy) Color.White else AccentBlue)
                            .clickable(enabled = (owner!=null||!busy) && (input.isBlank() || acceptsInput)) { if(input.isBlank())openVoice()else send() }, contentAlignment = Alignment.Center) {
                            when { busy&&owner==null -> CircularProgressIndicator(Modifier.size(19.dp), color = Color.Black, strokeWidth = 2.dp)
                                input.isNotBlank() -> Icon(Icons.Default.ArrowUpward, "Gönder", tint = Color.Black, modifier = Modifier.size(21.dp))
                                else -> Icon(Icons.Default.GraphicEq, "Sesli sohbet", tint = Color.White, modifier = Modifier.size(21.dp)) }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to ApexCanvas, .6f to ApexCanvas.copy(alpha = .85f), 1f to Color.Transparent)).padding(bottom = 18.dp)) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                    PlayMenuButton { openDrawer() }
                    Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { chooseModel = true }.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("APEX", color = TextMain, fontSize = 19.sp)
                        Text(" " + (if(ownerTaskMode) "Kimi yönetici" else if (chosen == "auto") "Otomatik" else active?.label ?: "Otomatik"), color = TextMuted, fontSize = 19.sp, maxLines = 1)
                        Icon(Icons.Default.KeyboardArrowDown, "Model seç", tint = TextMuted, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(onClick={toggleTemporary()},enabled=!busy&&ownerDispatches.none{it.request.temporary},color=if(temporary)AccentBlue else Color.Transparent,
                        shape=RoundedCornerShape(14.dp),border=BorderStroke(1.dp,if(temporary)AccentBlue else CardBorder),
                        modifier=Modifier.height(36.dp).width(44.dp).semantics{
                            contentDescription=if(temporary)"Gizli sohbeti kapat"else "Gizli sohbet"
                            stateDescription=if(temporary)"Açık"else "Kapalı"
                            selected=temporary
                        }){Box(contentAlignment=Alignment.Center){ApexPrivateChatGlyph(Color.White,Modifier.size(24.dp))}}
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
    }
    if(testUpdateDialog)ApexTestUpdaterDialog(activity){testUpdateDialog=false}
    if (customize) AlertDialog(onDismissRequest = { customize = false }, title = { Text("Özelleştir") }, text = { Column { Text("Bu oturumda sana nasıl hitap edeyim?"); OutlinedTextField(nicknameInput, { nicknameInput = it.take(30) }, singleLine = true, label = { Text("Ad") }) } }, confirmButton = { TextButton(onClick = { nickname = nicknameInput.trim(); customize = false }) { Text("Kaydet") } }, dismissButton = { TextButton(onClick = { customize = false }) { Text("Vazgeç") } })
    pendingRename?.let{id->
        val selected=chats.find{it.id==id}
        if(selected!=null)AlertDialog(onDismissRequest={pendingRename=null},title={Text("Sohbeti yeniden adlandır")},
            text={Column{OutlinedTextField(renameText,{renameText=it.take(80)},label={Text("Sohbet adı")},singleLine=true);notice?.let{Text(it,color=MaterialTheme.colorScheme.error)}}},
            confirmButton={TextButton(enabled=!busy&&normalizePlayChatTitle660(renameText).isNotBlank(),onClick={
                val name=normalizePlayChatTitle660(renameText)
                if(commitPublicHistory(chats.map{if(it.id==id)it.copy(customTitle=name)else it},chatId,currentPublicDrafts()))pendingRename=null
            }){Text("Kaydet")}},dismissButton={TextButton(onClick={pendingRename=null}){Text("Vazgeç")}})
    }
    pendingDelete?.let{selected->
        AlertDialog(onDismissRequest={pendingDelete=null},title={Text("Sohbet silinsin mi?")},
            text={Column{Text(playHistoryTitle(selected,publicDrafts)+(if(session!=null)"\nBu sohbet ve varsa yerel taslağı bu cihazdaki geçmişten kaldırılır. Diğer sohbetler korunur."else""));notice?.let{Text(it,color=MaterialTheme.colorScheme.error)}}},
            confirmButton={TextButton(enabled=!busy,onClick={
                val found=chats.any{it.id==selected.id}
                if(!found){pendingDelete=null}
                else if(ownerDispatches.any{it.chatId==selected.id}){notice="Önce bu sohbetin bekleyen isteğini sonuçlandır.";pendingDelete=null}
                else if(session!=null){
                    val drafts=currentPublicDrafts()-selected.id
                    var next=chats.filterNot{it.id==selected.id}
                    val nextId=if(chatId==selected.id){val blank=playBlankChat(next,drafts);if(next.none{it.id==blank.id})next=next+blank;blank.id}else chatId
                    if(commitPublicHistory(next,nextId,drafts)){pendingDelete=null}
                }else{chats=chats.filterNot{it.id==selected.id}.ifEmpty{listOf(MemberChat())};if(chatId==selected.id){chatId=chats.first().id;input=""};pendingDelete=null}
            }){Text("Sil",color=Color(0xFFFF6868))}},
            dismissButton={TextButton(onClick={pendingDelete=null}){Text("Vazgeç")}})
    }
    if (additions) AlertDialog(onDismissRequest = { additions = false }, title = { Text("Ekle") }, text = { Column { PlayDrawerIconRow(Icons.Outlined.InsertDriveFile, "Metin dosyası") { additions = false; importText.launch("text/plain") }; PlayDrawerIconRow(Icons.Outlined.Edit, "Yeni sohbet") { additions = false; newChat() }; PlayDrawerIconRow(Icons.Default.Tune, "Yapay zekâ sağlayıcıları") { additions = false; configure = true };if(owner!=null&&!temporary){PlayDrawerIconRow(Icons.Default.Add,"Görsel oluştur"){additions=false;ownerCreative=true};PlayDrawerIconRow(Icons.Default.Tune,"Kimi ile görev yürüt"){additions=false;ownerTaskMode=true;chosen="auto";notice="Görevini yaz ve gönder."};PlayDrawerIconRow(Icons.Default.Share,"Social Studio"){additions=false;ownerSocial=true}} } }, confirmButton = { TextButton(onClick = { additions = false }) { Text("Kapat") } })
    if (dictationConsent) AlertDialog(onDismissRequest = { dictationConsent = false }, title = { Text("Dikte et") }, text = { Text(if(owner!=null)"Ses filtresi açıksa yalnız kayıtlı ses çevrimdışı olarak doğrulanır ve yazıya çevrilir. Diğer durumda Android ses tanıma kullanılır. Sessizlikten sonra boş olmayan sonuç otomatik gönderilir. Ücretli isteklerde mevcut onay gerekir. Android hizmeti ağ bağlantısı kullanabilir."else"Android ses tanıma özelliği konuşmanı yazıya çevirir. Android hizmeti kendi ağ bağlantısını kullanabilir. Metni APEX'e yalnız Gönder'e bastığında iletirsin.") }, confirmButton = { TextButton(onClick = { dictationConsent = false; if(owner!=null)autoDictation=true else runCatching { dictation.launch(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag()).putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, true)) }.onFailure { notice = "Android ses tanıma kullanılamıyor." } }) { Text("Devam") } }, dismissButton = { TextButton(onClick = { dictationConsent = false }) { Text("Vazgeç") } })
    if(autoDictation&&owner!=null){
        val submit:(String)->Unit={spoken->
            if(sessionActive()&&spoken.isNotBlank()&&!busy){val hadDraft=input.isNotBlank();input=(input+if(hadDraft)" "+spoken else spoken).take(4000);if(!hadDraft)ownerDictationSubmission=input else notice="Dikte eklendi; önceki taslak korunuyor."}
        }
        if(ownerVoiceProtected)OwnerVerifiedDictation623Dialog(activity,owner.session,{autoDictation=false},submit)
        else Dictation621Dialog(activity,{autoDictation=false},submit)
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
                    PlayAccountApi.report(checkNotNull(session), id)
                    reported = reported + id
                    notice = "Yanıt bildirildi."
                }
            }) { Text("Bildir") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { reportTarget = null }) { Text("Vazgeç") } },
        )
    }
    if(settings)Apex619Settings(displayName,if(owner!=null)"Kişisel Google hesabı"else if(session?.review==true)"İnceleme hesabı"else "Google hesabı",(if(testPackageName(activity))"Test " else "")+BuildConfig.VERSION_CODE,{settings=false},{settings=false;onSessionEnd(true)},{settings=false;nicknameInput=nickname;customize=true},{settings=false;configure=true},{openLegacy(true)},{openLegacy(false)},{settings=false;startUpdate()},{settings=false;openVoice()},onVoiceProfile=if(owner!=null){{settings=false;ownerVoiceEnrollment=true}}else null)
    if(ownerVoiceEnrollment&&owner!=null)OwnerVoiceEnrollment623Dialog(activity,owner.session,{ownerVoiceEnrollment=false},{ownerVoiceFilterVersion++})
    if(legacySettings&&session!=null)PlaySettings(activity,session,{legacySettings=false},{legacySettings=false;configure=true},{onSessionEnd(true)},onAccountDeleted,settingsPrivacy)
    if(legacySettings&&owner!=null)OwnerWorkspaceSettings(displayName,{legacySettings=false},{legacySettings=false;configure=true},{onSessionEnd(true)},settingsPrivacy)
    if(temporaryInfo)AlertDialog(onDismissRequest={temporaryInfo=false},title={Text("Gizli oturum")},text={Text("Bu geçici sohbet normal geçmişe eklenmez. Önceki sohbet metinleri kullanılmaz, kapatıldığında bu cihazdaki geçici konuşma silinir. Model sağlayıcısı ve sunucu kendi veri işleme ve saklama kurallarını uygulayabilir; tamamen anonim değildir. Kimi görevleri ve medya üretimi geçici oturumda kapalıdır.")},confirmButton={TextButton(onClick={temporaryInfo=false}){Text("Anladım")}})
    if(realtimeOpen&&owner!=null&&!temporary)Realtime621Dialog(activity,owner.api,owner.session,{realtimeOpen=false},{automatically->realtimeOpen=false;voiceAutoStart=automatically;voiceOpen=true}){reply->
        if(sessionActive()){taskAccepted(reply);ownerTaskRefresh++}
    }
    if(voiceOpen&&ownerVoiceProtected&&owner!=null)OwnerVerifiedVoice623Dialog(activity,owner.session,voiceAutoStart,{voiceOpen=false;voiceAutoStart=false}){turns->
        check(sessionActive());val spoken=turns.lastOrNull{it.role=="user"}?.text.orEmpty();check(spoken.isNotBlank());val routed=owner.api.ingress(owner.session,OwnerIngressRequest(spoken,"realtime","auto",turns.dropLast(1).map{OwnerIngressTurn(it.role,it.text)},temporary,freeOnly=true));if(routed.kind=="command"){taskAccepted(routed);ownerTaskRefresh++};routed.text
    }else if(voiceOpen)Voice619Dialog(activity,{voiceOpen=false;voiceAutoStart=false},autoStart=voiceAutoStart,showFreeLabel=owner!=null){turns->
        check(sessionActive());val free=providers.firstOrNull{it.configured&&(if(owner!=null)it.free else it.id=="groq")}?:error("Ücretsiz model yok")
        if(owner!=null){
            val spoken=turns.lastOrNull{it.role=="user"}?.text.orEmpty().take(4000)
            check(spoken.isNotBlank())
            val routed=owner.api.ingress(owner.session,OwnerIngressRequest(spoken,"realtime","auto",
                turns.dropLast(1).map{OwnerIngressTurn(it.role,it.text)},temporary,freeOnly=true))
            if(routed.kind=="command"){taskAccepted(routed);ownerTaskRefresh++}
            routed.text
        }
        else {var context=turns
            fun encoded():JSONArray { return JSONArray(context.map{JSONObject().put("role",it.role).put("content",it.text)}) }
            while(context.size>1&&encoded().toString().toByteArray(Charsets.UTF_8).size>8000)context=context.drop(minOf(2,context.size-1))
            PlayAccountApi.chat(checkNotNull(session),free.id,encoded()).text
        }
    }
    if(owner!=null)OwnerWakeKeeper(activity,owner.api,owner.session,realtimeOpen||voiceOpen||autoDictation)
    ownerDispatches.firstOrNull{it.status=="approval"}?.let{pending->AlertDialog(
        onDismissRequest={concludeLocal(pending,"Ücretli istek için onay verilmedi.")},title={Text("Ücretli model kullanımı")},
        text={Text(pending.approvalText)},
        confirmButton={TextButton(enabled=ownerSending==null,onClick={dispatchOwner(pending,true)}){Text("Bu isteği onayla")}},
        dismissButton={TextButton(onClick={concludeLocal(pending,"Ücretli istek için onay verilmedi.")}){Text("Vazgeç")}})}
    if(ownerRepositoryPicker&&owner!=null&&!temporary)OwnerRepositoryPicker(owner.api,owner.session,{ownerRepositoryPicker=false}){target->
        ownerRepository=target;ownerTaskMode=target!=null;chosen="auto";ownerRepositoryPicker=false
    }
    if(owner!=null&&ownerTaskScreen)OwnerTasksDialog(activity,owner.api,owner.session,ownerTaskRows,ownerTaskNextCursor,ownerTasksLoading,ownerTaskError,
        {ownerTaskScreen=false},{ownerTaskRefresh++},{updated->ownerTaskRows=ownerTaskRows.map{if(it.id==updated.id)updated else it}.let{rows->if(rows.any{it.id==updated.id}||updated.status in setOf("completed","failed","cancelled"))rows else listOf(updated)+rows}})

    if(owner!=null)OwnerWorkspaceExtras(activity,owner.api,owner.session,ownerCreative,{ownerCreative=false},ownerMediaReady,ownerSocial,{ownerSocial=false})
    if(ownerAg!=null&&ownerAg.open&&!temporary)OwnerAntigravityScreen(ownerAg)
    if (chooseModel) AlertDialog(onDismissRequest = { chooseModel = false }, modifier=Modifier.fillMaxWidth(.92f), properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false), title = { Text("Model seç",fontWeight=FontWeight.SemiBold,fontSize=21.sp) }, text = {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Apex619ModelCard("Otomatik",if(owner!=null)"APEX uygun modeli seçer"else "Kullanılabilir ücretsiz model",chosen=="auto",active!=null) {
                chosen = "auto"; ownerTaskMode=false; chooseModel = false
            }
            listedProviders.forEach { provider ->
                HorizontalDivider(color=Color.White.copy(alpha=.07f),thickness=.5.dp)
                Apex619ModelCard(provider.label,if(provider.configured)provider.defaultModel else "Bağlantı gerekli",chosen==provider.id,provider.configured) {
                    if (provider.configured) { chosen = provider.id; ownerTaskMode=false; chooseModel = false }
                    else { chooseModel = false; configure = true }
                }
            }
            if(owner!=null)TextButton(onClick={chooseModel=false;openAntigravity()},modifier=Modifier.fillMaxWidth()){Text("Google Antigravity · Ajan çalışma alanı")}
            TextButton(onClick = { chooseModel = false; configure = true },modifier=Modifier.fillMaxWidth().height(38.dp)) { Text("Sağlayıcıları yönet",fontSize=12.sp) }
        }
    }, confirmButton = { TextButton(onClick = { chooseModel = false }) { Text("Kapat") } })
    if (configure) AlertDialog(onDismissRequest = { configure = false }, title = { Text("Yapay zekâ sağlayıcıları") },
        text = { Column(Modifier.heightIn(max = 470.dp).verticalScroll(rememberScrollState())) {
            Text(if(owner!=null)"Kişisel hesabına bağlı modeller. Hazır olmayan sağlayıcıya istek gönderilmez." else "Groq ile ücretsiz sohbet edebilirsin. Abonelik veya API anahtarı gerekmez. Kullanım sınırlıdır.")
            if(owner!=null)Text("Ücretli istekler yalnız açık onayla gönderilir.",color=TextMuted,modifier=Modifier.padding(vertical=8.dp))
            if (providers.isEmpty()) TextButton(enabled = !busy, onClick = { request("Sağlayıcılar alınamadı.") { refresh() } }) { Text("Yenile") }
            listedProviders.forEach{provider->Apex619ModelCard(provider.label,provider.defaultModel.ifBlank{"Bağlantı gerekli"},chosen==provider.id,provider.configured){if(provider.configured){chosen=provider.id;ownerTaskMode=false;configure=false}};Spacer(Modifier.height(8.dp))}
            notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton(onClick = { configure = false }) { Text("Kapat") } })
}

