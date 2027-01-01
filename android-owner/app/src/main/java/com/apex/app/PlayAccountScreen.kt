package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.Density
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
    var pairDialog by remember { mutableStateOf(false) }
    var pairFingerprint by remember { mutableStateOf("") }
    var enrollCode by remember { mutableStateOf("") }
    fun openPairing(){if(ownerApi?.supportsIsolatedPairing==true){pairDialog=true;pairFingerprint="";error=null}}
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
    suspend fun acceptOwner(value:OwnerTestSession,independentPairing:Boolean=false) {
        val api=checkNotNull(ownerApi)
        val data=api.initialConfiguration(value)
        data.getJSONArray("providers")
        check(value.active())
        if(!withContext(Dispatchers.IO){OwnerSessionStore.save(activity,value)}){runCatching{api.logout(value)};throw IllegalStateException("Özel oturum kaydedilemedi.")}
        withContext(Dispatchers.IO){PlaySessionStore.clear(activity)}
        withContext(Dispatchers.IO){
            val migration=activity.getSharedPreferences("apex_isolated_pairing_v1",android.content.Context.MODE_PRIVATE)
            if(independentPairing&&!migration.getBoolean("workspaceMigrated",false)){
                val old=OwnerWorkspaceStore.load(activity)
                val paused=ownerDispatchesForIndependentPairing(old.dispatches)
                check(OwnerWorkspaceStore.saveChats(activity,old.chats,old.chatId,paused))
                check(migration.edit().putBoolean("workspaceMigrated",true).commit())
            }
            OwnerWorkspaceStore.saveConfig(activity,data)
        }
        ownerSnapshot=withContext(Dispatchers.IO){OwnerWorkspaceStore.load(activity)}
        ReviewVoiceScope.clear();session=null;ownerInitialConfig=data;ownerVerified=true;ownerSession=value
    }
    /** Recover only an explicitly rejected legacy token using this phone's existing enrolled key. */
    suspend fun repairGithubLegacySession(old:OwnerTestSession):OwnerTestSession? {
        val api=ownerApi?:return null
        if(ownerSession!==old||old.deviceId!=null||!api.supportsIsolatedPairing||
            withContext(Dispatchers.IO){OwnerPairingStore.alias(activity)}==null)return null
        val fresh=api.loginPairedOwner().copy(displayName=old.displayName)
        var saved=false
        try{
            api.initialConfiguration(fresh).getJSONArray("providers")
            if(!fresh.active()||!fresh.renewable()||ownerSession!==old)return null
            saved=withContext(Dispatchers.IO){OwnerSessionStore.replaceRenewed(activity,old,fresh)}
            return fresh.takeIf{saved}
        }finally{
            if(!saved)withContext(kotlinx.coroutines.NonCancellable){
                // Separate transport: revoking this newly created unused device must not cancel existing task requests.
                runCatching{OwnerTestApi.create(activity.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,activity)?.logout(fresh)}
                fresh.deviceAlias?.let{OwnerDeviceProof.clear(it)}
            }
        }
    }
    suspend fun adoptGithubLegacySession(old:OwnerTestSession,fresh:OwnerTestSession,resultNotice:String){
        if(ownerSession!==old)return
        val snapshot=withContext(Dispatchers.IO){OwnerWorkspaceStore.load(activity)}
        if(ownerSession!==old)return
        ownerSnapshot=snapshot;ownerVerified=true;ownerSession=fresh
        android.widget.Toast.makeText(activity,"Test oturumu yenilendi. "+resultNotice.take(180),android.widget.Toast.LENGTH_LONG).show()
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
        if(pairDialog&&ownerApi?.supportsIsolatedPairing==true)AlertDialog(onDismissRequest={if(!busy){pairDialog=false;pairFingerprint=""}},title={Text("APEX Test cihazını eşleştir")},text={Column{
                Text("Cihazın oluşturduğu yalnızca istek parmak izini kopyala ve hesap sahibinin kurulum kanalına gönder. Özel tek kullanımlık kod ve anahtar bu telefondan çıkmaz. Sunucu hazır olduğunda eşleştir.")
                if(pairFingerprint.isNotBlank())Text(pairFingerprint,fontSize=12.sp)
                TextButton(enabled=!busy,onClick={scope.launch{try{pairFingerprint=withContext(Dispatchers.IO){OwnerPairingStore.prepare(activity)}}catch(_:Exception){error="Cihaz isteği oluşturulamadı."}}}){Text("Kurulum isteği oluştur")}
                TextButton(enabled=!busy&&pairFingerprint.isNotBlank(),onClick={val cm=activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager;cm.setPrimaryClip(android.content.ClipData.newPlainText("APEX Test istek parmak izi",pairFingerprint))}){Text("İstek parmak izini kopyala")}
                error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            }},confirmButton={TextButton(enabled=!busy&&pairFingerprint.isNotBlank(),onClick={busy=true;error=null;scope.launch{
                try{acceptOwner(checkNotNull(ownerApi).pairOwner(),independentPairing=true);pairDialog=false;pairFingerprint=""}
                catch(e:CancellationException){throw e}catch(_:Exception){error="Cihaz eşleşmesi doğrulanamadı. Sunucunun hazır olduğunu kontrol et veya eşleşmiş cihazla giriş yap."}finally{busy=false}
            }}){Text("Sunucu hazır, eşleştir")}},dismissButton={TextButton(enabled=!busy,onClick={pairDialog=false;pairFingerprint=""}){Text("Vazgeç")}})
        if(currentOwner!=null&&ownerApi!=null)key(currentOwner.identityKey){PlayMemberHome(activity,null,{revoke->closeOwnerSession(revoke)},{},owner=OwnerWorkspace(ownerApi,currentOwner,ownerInitialConfig,ownerSnapshot),onPairDevice=if(ownerApi.supportsIsolatedPairing)::openPairing else null,
            repairGithubLegacy={repairGithubLegacySession(currentOwner)},adoptGithubLegacy={fresh,resultNotice->adoptGithubLegacySession(currentOwner,fresh,resultNotice)})}
        else if(restoring)Box(Modifier.fillMaxSize().background(ApexCanvas))
        else if (current != null && current.access == PlayAccess.MEMBER) key(current.token) { PlayMemberHome(activity, current, ::closeSession, ::closeDeletedAccount,onPairDevice=if(ownerApi?.supportsIsolatedPairing==true)::openPairing else null) }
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
                    if(ownerApi?.supportsIsolatedPairing!=true)Button(enabled = !busy && PlayAccountApi.configured, shape = RoundedCornerShape(50), modifier = Modifier.fillMaxWidth().height(54.dp), onClick = {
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
                    if(ownerApi?.supportsIsolatedPairing==true){
                        TextButton(enabled=!busy,onClick={pairDialog=true;pairFingerprint="";error=null}){Text("APEX Test cihazını eşleştir")}
                        TextButton(enabled=!busy,onClick={busy=true;error=null;scope.launch{try{acceptOwner(checkNotNull(ownerApi).loginPairedOwner(),independentPairing=true)}catch(e:CancellationException){throw e}catch(_:Exception){error="Eşleşmiş Test cihazı doğrulanamadı."}finally{busy=false}}}){Text("Eşleşmiş Test cihazıyla giriş yap")}
                    }
                    if(ownerApi?.supportsIsolatedPairing!=true&&ownerEnabled&&ownerMarker==null&&OwnerTestBuild.SUBJECT_MARKER.isBlank())TextButton(enabled=!busy,onClick={enrollDialog=true;enrollCode="";error=null}){Text("Kişisel hesabı kur")}
                    if (reviewAvailable&&ownerApi?.supportsIsolatedPairing!=true) TextButton(enabled = !busy, onClick = { reviewCode = ""; error = null; googleHelp = false; reviewDialog = true }) { Text("Google Play inceleme girişi", color = TextMuted) }
                    if (!PlayAccountApi.configured&&ownerApi?.supportsIsolatedPairing!=true) Text("Google ile giriş ayarı hazır değil.", color = MaterialTheme.colorScheme.error)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp)) }
                    if (!testPackage && com.fk.playpresence.FkPlayPresence.available()) TextButton(onClick = { com.fk.playpresence.FkPlayPresence.showConsent(activity) }) { Text("Anonim kullanım ölçümü") }
                    if (googleHelp) TextButton(onClick = {
                        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.cloud.google.com/auth/clients?project=apex-play-c9ea6"))) }
                            .onFailure { error = "Google Cloud istemci sayfası açılamadı." }
                    }) { Text("Google giriş kaydını aç", color = AccentBlue) }
                }
            }
        }
    }
}

internal fun playInitials(name:String?)=profileInitials(name)

internal const val APEX_TEST_PACKAGE = "com.fatihkoc.apexassistant.test"
private fun testPackageName(activity: ComponentActivity) = activity.packageName == APEX_TEST_PACKAGE
internal const val APEX_TEST_CERT_SHA256 = "99c7198653692072ef9f0c3a0c3fb917bed66dc41978b2f6ceb588b19cfd6634"
internal fun testReleaseUrl(packageName: String, version: Int, signerSha256: String): String? =
    if (packageName == APEX_TEST_PACKAGE && version > 0 && signerSha256.replace(":", "").lowercase(Locale.ROOT) == APEX_TEST_CERT_SHA256)
        "https://github.com/FatihKoc81/APEX/releases/tag/apex-test-$version" else null

private val PlayDrawerColor = Color(0xFF090A0E)
internal val Apex642Lavender = Color(0xFFB5BFFF)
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
        Canvas(Modifier.size(27.dp)) {
            val stroke = 2.1.dp.toPx()
            drawLine(TextMain, Offset(size.width * .12f, size.height * .25f), Offset(size.width * .88f, size.height * .25f), stroke, StrokeCap.Round)
            drawLine(TextMain, Offset(size.width * .12f, size.height * .5f), Offset(size.width * .73f, size.height * .5f), stroke, StrokeCap.Round)
            drawLine(TextMain, Offset(size.width * .12f, size.height * .75f), Offset(size.width * .84f, size.height * .75f), stroke, StrokeCap.Round)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayHistoryRow(title: String, selected: Boolean, pinned:Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp).clip(RoundedCornerShape(10.dp)).background(if(selected)Color(0xFF171B25)else Color.Transparent)
        .combinedClickable(onClick=onClick,onLongClick=onLongClick).semantics { contentDescription="Sohbet: $title";stateDescription=if(pinned)"Sabitlenmiş sohbet"else"Sabitlenmemiş sohbet" }.padding(horizontal=12.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
        Text(title,style=apex646DrawerTextStyle(17f*apex646DrawerScale(),FontWeight.Normal),maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
        if(pinned){Spacer(Modifier.width(6.dp));Icon(Icons.Outlined.PushPin,"Sabitlendi",tint=TextMuted,modifier=Modifier.size(16.dp))}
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
            Text(formatProfileDisplayName(session.displayName) ?: "Google hesabı", style = MaterialTheme.typography.titleMedium)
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
    PlayProvider("muse_ember", "Muse Ember 1.1", false, "meta/muse-ember-1.1")
) + groq.filter { it.id == "groq" }

internal fun selectReadyProvider(providers: List<PlayProvider>, choice: String?): PlayProvider? =
    if (choice == null || choice == "auto") providers.firstOrNull { it.id == "groq" && it.configured }
    else providers.firstOrNull { it.id == choice && it.configured }

internal data class MemberTurn(val role: String, val text: String, val reportId: String? = null,val requestId:String?=null,val deliveryNote:String?=null,val responseProvider:String?=null)
internal data class MemberChat(val id: String = UUID.randomUUID().toString(), val turns: List<MemberTurn> = emptyList(), val customTitle:String?=null,val pinned:Boolean=false) {
    val title: String get() = customTitle?.takeIf{it.isNotBlank()}?:turns.firstOrNull { it.role == "user" }?.text?.replace("\n", " ")?.take(60) ?: "Yeni sohbet"
}

internal data class OwnerWorkspace(val api:OwnerTestApi,val session:OwnerTestSession,val initialConfig:JSONObject?=null,val snapshot:OwnerWorkspaceSnapshot=OwnerWorkspaceSnapshot())
private class PlaySessionPanels693 {
    var mediaPreview by mutableStateOf(false)
    var mediaDiscard by mutableStateOf(false)
    var mediaRouteDialog by mutableStateOf(false)
    var mediaReadiness by mutableStateOf<MediaReadiness650?>(null)
    var mediaLoading by mutableStateOf(false)
    var mediaSourceOpen653 by mutableStateOf(false)
    var mediaSourceLoading653 by mutableStateOf(true)
    var ownerRepositoryPicker by mutableStateOf(false)
    var ownerExtensions by mutableStateOf(false)
    var ownerVoiceEnrollment by mutableStateOf(false)
    var ownerVoiceStudio by mutableStateOf(false)
    var voiceOpen by mutableStateOf(false)
    var voiceAutoStart by mutableStateOf(false)
    var realtimeOpen by mutableStateOf(false)
    var autoDictation by mutableStateOf(false)
    var mediaBusy by mutableStateOf(false)
}
private class PlayTransientPanels693 {
    var settingsPrivacy by mutableStateOf(false)
    var legacySettings by mutableStateOf(false)
    var ownerTeam by mutableStateOf(false)
    var chooseModel by mutableStateOf(false)
    var reportTarget by mutableStateOf<MemberTurn?>(null)
    var reported by mutableStateOf(emptySet<String>())
    var searching by mutableStateOf(false)
    var showAll by mutableStateOf(false)
}
@Composable
internal fun PlayMemberHome(activity: ComponentActivity, session: PlaySession?, onSessionEnd: (Boolean) -> Unit,
    onAccountDeleted: (Boolean) -> Unit, onBack: (() -> Unit)? = null, owner:OwnerWorkspace?=null,onPairDevice:(()->Unit)?=null,
    repairGithubLegacy:(suspend ()->OwnerTestSession?)?=null,adoptGithubLegacy:(suspend (OwnerTestSession,String)->Unit)?=null,
    memberProviders:suspend (PlaySession)->JSONArray=PlayAccountApi::providers,
    memberChat:suspend (PlaySession,String,JSONArray)->PlayChatReply=PlayAccountApi::chat) {
    check((session!=null)!=(owner!=null))
    val sessionKey=session?.token?:checkNotNull(owner).session.identityKey
    val transientPanels=remember{PlayTransientPanels693()}
    val sessionPanels=remember(sessionKey){PlaySessionPanels693()}
    val actualProfileName=session?.displayName?:owner?.session?.displayName
    val displayName=formatProfileDisplayName(ownerDisplayName(actualProfileName,owner!=null&&BuildConfig.PAIRED_OWNER_TEST))
    // A renewable owner session is usable: every server call renews it first.
    fun sessionActive()=session?.active()?:owner?.session?.let{it.usable()}==true
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    // Nearly the same menu width in both orientations: with a much wider one the closed menu would read as "open" after rotating.
    val drawerWidth = minOf(LocalConfiguration.current.screenWidthDp * .815f, 346f).dp
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    var settings by remember { mutableStateOf(false) }


    var providers by remember { mutableStateOf(emptyList<PlayProvider>()) }
    var configure by remember { mutableStateOf(false) }
    var memberTeamInfo by remember(sessionKey) { mutableStateOf(false) }
    var memberWakeInfo by remember(sessionKey) { mutableStateOf(false) }
    var ownerPlayApproval by remember(sessionKey) { mutableStateOf(false) }
    val playOwnerTransport=remember{PlayOwnerCandidateHttp.configured()}
    val playOwnerClient=remember(sessionKey,session?.verifiedGoogleSubject,session?.ownerLinkEligible){
        if(playOwnerTransport!=null&&session!=null&&!session.review&&session.ownerLinkEligible&&session.verifiedGoogleSubject!=null)
            PlayOwnerCandidateClient(session,playOwnerTransport,{nonce->PlayAccountApi.googleTokenForNonce(activity,nonce)},{AndroidPlayOwnerProof()},{PlayAccountApi.ownerBindingAdmission(session)})
        else null
    }
    DisposableEffect(playOwnerClient){onDispose{playOwnerClient?.disconnect()}}
    val testApprovalClient=remember(sessionKey){
        if(playOwnerTransport!=null&&owner!=null&&owner.session.deviceAlias!=null&&OwnerDeviceProof.exists(owner.session.deviceAlias)){
            TestPlayOwnerApprovalClient(owner.session,playOwnerTransport,{payload->OwnerDeviceProof.signPlayOwnerApproval(checkNotNull(owner.session.deviceAlias),payload)})
        }else null
    }

    val testModels = owner!=null // Only independently verified scoped owner session

    var chosen by remember(sessionKey) { mutableStateOf<String?>("auto") }
    val listedProviders = providers
    val initialOpenBlank=remember(sessionKey){owner!=null&&OwnerWorkspaceStore.consumeOwnerAway(activity)}
    val publicSnapshot=remember(sessionKey){session?.let{PlayMemberCache.load(activity,it)}}
    val initialChats=remember(sessionKey){publicSnapshot?.chats?:owner?.snapshot?.chats?.takeIf{it.isNotEmpty()}?:listOf(MemberChat())}
    val initialBlank=remember(sessionKey){if(initialOpenBlank)ownerBlankChat(initialChats,owner?.snapshot?.drafts.orEmpty())else null}
    var chats by remember(sessionKey){mutableStateOf(initialChats.let{rows->if(initialBlank!=null&&rows.none{it.id==initialBlank.id})rows+initialBlank else rows})}
    var temporary by remember(sessionKey){mutableStateOf(false)}
    var tempChat by remember(sessionKey){mutableStateOf(MemberChat())}
    var temporaryInfo by remember{mutableStateOf(false)}


    var ownerVoiceFilterVersion by remember(sessionKey){mutableIntStateOf(0)}
    val ownerVoiceProtected=remember(sessionKey,ownerVoiceFilterVersion){owner!=null&&OwnerVoiceProfileStore623.required(activity,owner.session)}
    var chatId by remember(sessionKey) { mutableStateOf(initialBlank?.id?:publicSnapshot?.selected?.takeIf{id->chats.any{it.id==id}}?:owner?.snapshot?.chatId?.takeIf{id->chats.any{it.id==id}}?:chats.first().id) }
    var ownerDispatches by remember(sessionKey){mutableStateOf(owner?.snapshot?.dispatches.orEmpty())}
    var ownerSending by remember(sessionKey){mutableStateOf<String?>(null)}

    var ownerRepository by remember(sessionKey){mutableStateOf<OwnerRepositoryTarget?>(null)}
    if(owner!=null)LaunchedEffect(sessionKey,chats,chatId,ownerDispatches){
        kotlinx.coroutines.delay(150)
        val savedChats=chats; val savedId=chatId;val savedDispatches=ownerDispatches
        withContext(Dispatchers.IO){OwnerWorkspaceStore.saveChats(activity,savedChats,savedId,savedDispatches)}
    }
    var ownerDrafts by remember(sessionKey){mutableStateOf(publicSnapshot?.drafts?:owner?.snapshot?.drafts.orEmpty())}
    var input by remember(sessionKey) { mutableStateOf(ownerDrafts[chatId].orEmpty()) }
    // Show the welcome only on the current ordinary new/empty conversation, not when opening a saved draft.
    var welcomeChatId by remember(sessionKey){mutableStateOf(chatId.takeIf{id->chats.firstOrNull{it.id==id}?.turns?.isEmpty()==true&&ownerDrafts[id].isNullOrBlank()})}
    fun stashDraft(){if(!temporary)ownerDrafts=ownerDraftsWith(ownerDrafts,chatId,input)}
    fun chooseSavedChat(id:String,welcome:Boolean=false){stashDraft();temporary=false;tempChat=MemberChat();chatId=id;input=ownerDrafts[id].orEmpty();welcomeChatId=id.takeIf{welcome&&chats.firstOrNull{c->c.id==id}?.turns?.isEmpty()==true}}
    if(owner!=null)LaunchedEffect(sessionKey,input,chatId,temporary){if(!temporary)stashDraft()}
    // A non-active draft deletion changes ownerDrafts without changing the composer or selected chat.
    if(owner!=null)LaunchedEffect(sessionKey,ownerDrafts){val saved=ownerDrafts;kotlinx.coroutines.delay(200);if(sessionActive())withContext(Dispatchers.IO){OwnerWorkspaceStore.saveDrafts(activity,saved)}}
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    var query by remember { mutableStateOf("") }

    var pendingDelete by remember(sessionKey) { mutableStateOf<MemberChat?>(null) }
    var deleteSaving by remember(sessionKey){mutableStateOf(false)}
    var deleteError by remember(sessionKey){mutableStateOf<String?>(null)}
    var chatMetadata by remember(sessionKey){mutableStateOf(owner?.snapshot?.chatMetadata?:publicSnapshot?.chats.orEmpty().mapNotNull{c->if(c.customTitle!=null||c.pinned)c.id to OwnerChatMeta659(c.customTitle,c.pinned)else null}.toMap())}
    val publicRevision=remember(sessionKey){java.util.concurrent.atomic.AtomicLong(System.nanoTime())}
    fun publicSnap(rows:List<MemberChat> = chats,selected:String=chatId,drafts:Map<String,String> = ownerDrafts,meta:Map<String,OwnerChatMeta659> = chatMetadata):PlayMemberSnapshot {
        val sealedRows=rows.map{c->val m=meta[c.id];c.copy(customTitle=m?.title,pinned=m?.pinned==true)}
        return PlayMemberSnapshot(sealedRows,selected,drafts,publicRevision.incrementAndGet())
    }
    if(session!=null){
        LaunchedEffect(sessionKey,chats,chatId,input,temporary,ownerDrafts,chatMetadata){
            stashDraft();val snapshot=publicSnap();kotlinx.coroutines.delay(150)
            val ok=withContext(Dispatchers.IO){PlayMemberCache.save(activity,session,snapshot)}
            if(!ok&&session.active()&&snapshot.revision==publicRevision.get())notice="Yerel sohbet geçmişi kaydedilemedi. Depolama alanını kontrol et."
        }
        val currentSnapshot by rememberUpdatedState(newValue={stashDraft();publicSnap()})
        DisposableEffect(sessionKey){
            val observer=androidx.lifecycle.LifecycleEventObserver{_,event->
                if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP)PlayMemberCache.save(activity,session,currentSnapshot())
            }
            activity.lifecycle.addObserver(observer);onDispose{activity.lifecycle.removeObserver(observer)}
        }
    }
    var historyMenuId by remember(sessionKey){mutableStateOf<String?>(null)}
    var renameTarget by remember(sessionKey){mutableStateOf<MemberChat?>(null)}
    var renameInput by remember(sessionKey){mutableStateOf("")}
    var metaSaving by remember(sessionKey){mutableStateOf(false)}
    var renameError by remember(sessionKey){mutableStateOf<String?>(null)}
    fun applyChatMeta(id:String,meta:OwnerChatMeta659,onResult:(Boolean)->Unit={}){
        if(metaSaving||chats.none{it.id==id})return
        metaSaving=true
        val nextMeta=if(meta.title==null&&!meta.pinned)chatMetadata-id else chatMetadata-id+(id to meta)
        if(session!=null){
            // The normal member's existing encrypted persistence contract: exact mutation committed before reporting success.
            try{
                if(!session.active()||busy){onResult(false);return}
                stashDraft()
                val ok=PlayMemberCache.save(activity,session,publicSnap(meta=nextMeta))
                if(ok&&sessionActive()){chatMetadata=nextMeta;chats=chats.map{if(it.id==id)it.copy(customTitle=meta.title,pinned=meta.pinned)else it}}
                onResult(ok)
            }finally{metaSaving=false}
            return
        }
        scope.launch{
            try{
                val ok=withContext(Dispatchers.IO){OwnerWorkspaceStore.saveChatMeta659(activity,id,meta)}
                if(ok&&sessionActive()){chatMetadata=nextMeta}
                onResult(ok)
            }catch(e:CancellationException){throw e}catch(_:Exception){onResult(false)}
            finally{metaSaving=false}
        }
    }
    var nickname by remember(sessionKey) { mutableStateOf("") }
    var nicknameInput by remember { mutableStateOf("") }
    var managerAlias by remember(sessionKey){mutableStateOf(if(owner!=null)OwnerWorkspaceStore.managerAlias(activity) else "")}
    var managerInput by remember(sessionKey){mutableStateOf("")}
    // The independent owner keeps bounded media in encrypted device storage until the exact provider receipt.
    var draftAttachments by remember(sessionKey){mutableStateOf(emptyList<Uri>())} // normal account remains unchanged
    var cameraDraft by remember(sessionKey){mutableStateOf<java.io.File?>(null)}
    fun clearAttachments(){cameraDraft?.delete();cameraDraft=null;draftAttachments=emptyList()}
    DisposableEffect(sessionKey){onDispose{cameraDraft?.delete()}}
    var mediaRecord by remember(sessionKey){mutableStateOf(owner?.session?.let{OwnerMediaStore650.load(activity,it)})}
    var mediaSource653 by remember(sessionKey){mutableStateOf<SourceDraft653?>(null)}

    LaunchedEffect(sessionKey){
        try{mediaSource653=owner?.session?.let{withContext(Dispatchers.IO){OwnerSource653.load(activity,it)}}}finally{sessionPanels.mediaSourceLoading653=false}
    }


    val mediaHere=mediaRecord?.takeIf{it.chatId==chatId&&!temporary}
    LaunchedEffect(sessionKey){mediaRecord?.takeIf{it.chatId==chatId&&!temporary}?.let{if(it.route!=null||input.isBlank())input=it.text}}
    fun attach650(work:()->List<MediaPart650>){
        val o=owner?:return
        if(temporary){notice="Gizli sohbette bu sürümde dosya saklanmaz. Normal sohbet kullanabilirsin.";return}
        if(sessionPanels.mediaBusy||!sessionActive())return
        val current=mediaRecord
        if(current!=null&&(current.chatId!=chatId||current.route!=null)){notice="Önce bekleyen ekli mesajı tamamla veya vazgeç.";return}
        val id=chatId;val original=input
        sessionPanels.mediaBusy=true
        scope.launch{try{
            val result=withContext(Dispatchers.IO){work()}
            if(!sessionActive())return@launch
            val parts=current?.parts.orEmpty()+result
            if(parts.size>MEDIA650_MAX_PARTS||parts.sumOf{it.bytes}>MEDIA650_MAX_BYTES)throw Media650Error("size")
            val record=MediaRecord650(id,parts,if(chatId==id)input else original,createdAt=current?.createdAt?:System.currentTimeMillis())
            if(!withContext(Dispatchers.IO){OwnerMediaStore650.save(activity,o.session,record)})error("media_save")
            if(sessionActive()){mediaRecord=record;notice="Ekler şifreli olarak cihazda hazır. Önizleyebilir veya gönderebilirsin."}
        }catch(e:CancellationException){throw e}catch(e:Exception){if(sessionActive())notice=mediaError650(e)}finally{sessionPanels.mediaBusy=false}}
    }
    fun selectMedia653(uris:List<Uri>){
        val o=owner?:return
        if(temporary){notice="Gizli sohbette dosya saklanmaz.";return}
        if(sessionPanels.mediaBusy||sessionPanels.mediaSourceLoading653||!sessionActive())return
        val unique=uris.distinct();if(unique.isEmpty())return
        val id=chatId
        scope.launch{
            val types=try{withContext(Dispatchers.IO){unique.map{sourceKind653(activity,it)}}}catch(e:Exception){notice=mediaError650(e);return@launch}
            if(!sessionActive()||chatId!=id)return@launch
            if(types.none{it!=null}){attach650{readMediaSelection650(activity,unique)};return@launch}
            if(unique.size!=1){notice="ZIP, PDF veya büyük dosyayı önce tek başına seç. Diğer ekleri sonra ekleyebilirsin.";return@launch}
            if(mediaSource653!=null){notice="Önce cihazdaki mevcut kaynak dosyayı tamamla veya sil.";return@launch}
            if(mediaRecord?.let{it.chatId!=id||it.route!=null}==true){notice="Önce bekleyen ekli mesajı tamamla.";return@launch}
            sessionPanels.mediaBusy=true
            try{
                val d=withContext(Dispatchers.IO){OwnerSource653.stage(activity,o.session,unique.single(),id,checkNotNull(types.single()))}
                if(sessionActive()){mediaSource653=d;sessionPanels.mediaSourceOpen653=true;notice="Kaynak dosya şifreli olarak cihazda. Gönderilecek içerikleri seç."}
            }catch(e:CancellationException){throw e}catch(e:Exception){if(sessionActive())notice=mediaError650(e)}finally{sessionPanels.mediaBusy=false}
        }
    }
    fun extractSource653(indices:Set<Int>){
        val o=owner?:return;val d=mediaSource653?:return
        if(d.chatId!=chatId||temporary||sessionPanels.mediaBusy)return
        sessionPanels.mediaSourceOpen653=false
        attach650{OwnerSource653.extract(activity,o.session,d,indices)}
    }
    fun removeSource653(){
        val o=owner?:return;val d=mediaSource653?:return
        if(sessionPanels.mediaBusy)return
        sessionPanels.mediaBusy=true;scope.launch{
            try{val ok=withContext(Dispatchers.IO){OwnerSource653.clear(activity,o.session,d)}
                if(ok&&sessionActive()){mediaSource653=null;sessionPanels.mediaSourceOpen653=false;notice="Kaynak silindi. Ayrı seçilmiş ekler varsa önizlemeden kaldırabilirsin."}
                else notice="Kaynak silinemedi."
            }finally{sessionPanels.mediaBusy=false}
        }
    }
    fun removeMedia650(index:Int?=null){
        val o=owner?:return;val r=mediaRecord?:return
        if(sessionPanels.mediaBusy)return
        if(r.route!=null&&index!=null){sessionPanels.mediaDiscard=true;return}
        val next=if(index==null)null else r.copy(parts=r.parts.filterIndexed{i,_->i!=index}).takeIf{it.parts.isNotEmpty()}
        sessionPanels.mediaBusy=true
        scope.launch{try{val ok=withContext(Dispatchers.IO){if(next==null)OwnerMediaStore650.clear(activity,o.session)else OwnerMediaStore650.save(activity,o.session,next)};if(ok&&sessionActive()){mediaRecord=next;if(next==null)sessionPanels.mediaPreview=false;notice=null}else notice="Ekler silinemedi."}finally{sessionPanels.mediaBusy=false;sessionPanels.mediaDiscard=false}}
    }
    fun refreshMedia650(){
        val o=owner?:return;if(sessionPanels.mediaLoading||!sessionActive())return
        sessionPanels.mediaLoading=true;scope.launch{try{sessionPanels.mediaReadiness=o.api.mediaReadiness650(o.session)}catch(e:CancellationException){throw e}catch(e:OwnerHttpError){if(ownerWorkspaceAuthRejected(e))onSessionEnd(false);sessionPanels.mediaReadiness=null}catch(_:Exception){sessionPanels.mediaReadiness=null}finally{sessionPanels.mediaLoading=false}}
    }
    // Preserve draft text across process restart as well as the selected bytes; pending requests are immutable.
    LaunchedEffect(sessionKey,input,chatId,temporary,mediaRecord?.requestId){
        val o=owner?:return@LaunchedEffect;val r=mediaRecord?:return@LaunchedEffect
        if(r.chatId==chatId&&!temporary&&r.route==null&&r.text!=input){
            kotlinx.coroutines.delay(220);val next=r.copy(text=input)
            if(mediaRecord?.requestId==r.requestId&&mediaRecord?.route==null&&!sessionPanels.mediaBusy&&sessionActive()){
                if(withContext(Dispatchers.IO){OwnerMediaStore650.saveDraftText(activity,o.session,next)}&&mediaRecord?.requestId==r.requestId&&mediaRecord?.route==null)mediaRecord=next
            }
        }
    }
    val photos=rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)){uris->
        if(sessionActive()&&uris.isNotEmpty()){if(owner!=null)selectMedia653(uris)else{clearAttachments();draftAttachments=uris.distinct().take(20);notice="Bu hesapta medya gönderimi desteklenmiyor."}}
    }
    val documents=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->
        if(sessionActive()&&uris.isNotEmpty()){if(owner!=null)selectMedia653(uris)else scope.launch{
            clearAttachments();val distinct=uris.distinct().take(20)
            val text=if(distinct.size==1)withContext(Dispatchers.IO){runCatching{val u=distinct.single();if(activity.contentResolver.getType(u)?.startsWith("text/")!=true)return@runCatching null;activity.contentResolver.openInputStream(u)?.bufferedReader()?.use{r->val chars=CharArray(4001);var n=0;while(n<chars.size){val z=r.read(chars,n,chars.size-n);if(z<=0)break;n+=z};String(chars,0,n).take(4000)}}.getOrNull()}else null
            if(sessionActive()){if(text!=null){input=(input+if(input.isNotBlank())"\n"+text else text).take(4000);notice="Metin taslağa eklendi."}else{draftAttachments=distinct;notice="Bu hesapta dosya gönderimi desteklenmiyor."}}
        }}
    }
    val camera=rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()){bitmap->
        if(sessionActive()&&bitmap!=null){if(owner!=null)attach650{listOf(cameraMedia650(bitmap))}else{clearAttachments();runCatching{val f=java.io.File.createTempFile("apex-camera-",".jpg",activity.cacheDir);f.outputStream().use{bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,88,it)};cameraDraft=f;draftAttachments=listOf(Uri.fromFile(f));notice="Bu hesapta kamera gönderimi desteklenmiyor."}.onFailure{notice="Kamera görüntüsü saklanamadı."}}}
    }
    var customize by remember { mutableStateOf(false) }
    var additions by remember { mutableStateOf(false) }
    var attachmentTools by remember{mutableStateOf(false)}
    var playExtensions by remember{mutableStateOf(false)}
    var dictationConsent by remember { mutableStateOf(false) }
    var testUpdateDialog by remember { mutableStateOf(false) }
    val ownerTaskNotifyPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        if(granted&&owner!=null&&sessionActive())OwnerTaskNotifications.enable(activity)
    }
    fun taskAccepted(reply:OwnerIngressReply,chat:String?=null){
        if(!chat.isNullOrBlank()&&!temporary)reply.id?.let{OwnerResultInbox.expect(activity,it,chat)}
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
    LaunchedEffect(chat.id,temporary){clearAttachments()}
    val messagesScroll=rememberLazyListState()
    LaunchedEffect(chat.id,chat.turns.size){
        if(chat.turns.isNotEmpty()){
            // Standard chronological list: only initial selection/new turn anchors bottom.
            // Do not force scroll on unrelated recomposition or when the user reads older turns.
            messagesScroll.scrollToItem(chat.turns.lastIndex)
            val layout=messagesScroll.layoutInfo
            val last=layout.visibleItemsInfo.lastOrNull{it.index==chat.turns.lastIndex}
            val overflow=last?.let{it.offset+it.size-layout.viewportEndOffset}?:0
            if(overflow>0)messagesScroll.scrollBy(overflow.toFloat())
        }
    }
    val active = if(owner!=null) {
        if(chosen=="auto")providers.firstOrNull{it.configured&&it.free}
        else providers.firstOrNull{it.configured&&it.id==chosen}
    } else selectReadyProvider(providers, chosen)
    var ownerTaskMode by remember(sessionKey){mutableStateOf(false)}
    var ownerManagerIdentity by remember(sessionKey){mutableStateOf(if((owner?.initialConfig?:owner?.snapshot?.config)?.optString("manager")=="Negan")"Negan"else"Kimi")}
    val ownerManagerName=managerAlias.ifBlank{if(BuildConfig.PAIRED_OWNER_TEST)"Negan" else ownerManagerIdentity}
    var ownerPipeline by remember(sessionKey){mutableStateOf<ManagerPipeline662?>(null)}
    var ownerPipelineLoading by remember(sessionKey){mutableStateOf(false)}
    suspend fun refreshPipeline():ManagerPipeline662?{
        val o=owner?:return null
        ownerPipelineLoading=true
        return try{o.api.managerPipeline662(o.session).also{ownerPipeline=it}}
        catch(e:CancellationException){throw e}catch(_:Exception){ownerPipeline=null;null}
        finally{ownerPipelineLoading=false}
    }
    fun enterManagerPipeline(){
        if(owner==null||temporary)return
        ownerTaskMode=true;chosen="auto"
        notice=pipelineTaskGate662(ownerPipeline)?:"İşi yaz ve gönder. Kimi dağıtır, bitince sonucu buraya yazarım."
        if(!ownerPipelineLoading)scope.launch{val value=refreshPipeline();if(ownerTaskMode)notice=pipelineTaskGate662(value)?:"İşi yaz ve gönder. Kimi dağıtır, bitince sonucu buraya yazarım."}
    }
    if(owner!=null)LaunchedEffect(sessionKey){refreshPipeline()}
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
    val acceptsInput=if(owner!=null){if(chosen=="auto")true else providers.any{it.id==chosen&&it.configured}}else active!=null
    fun closeDrawer() { scope.launch { drawer.close() } }
    fun openDrawer() { keyboard?.hide(); focus.clearFocus(force = true); scope.launch { drawer.open() } }
    LaunchedEffect(drawer) {
        snapshotFlow { drawer.targetValue == DrawerValue.Open }.collect { opening ->
            if (opening) { keyboard?.hide(); focus.clearFocus(force = true) }
        }
    }
    fun openSettings(privacy:Boolean=false){closeDrawer();if(privacy){transientPanels.settingsPrivacy=true;transientPanels.legacySettings=true}else settings=true}
    fun openLegacy(privacy:Boolean){settings=false;transientPanels.settingsPrivacy=privacy;transientPanels.legacySettings=true}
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
    fun openVoice(){
        if(!sessionActive()){notice="Sesli sohbet için kişisel oturumunu doğrula.";return}
        if(busy){notice="Devam eden yanıt tamamlanınca sesli sohbeti açabilirsin.";return}
        // Owner local STT remains available even with unavailable remote providers; temporary chat never uses Gemini live.
        if(owner!=null){sessionPanels.voiceAutoStart=false;if(!temporary)sessionPanels.realtimeOpen=true else sessionPanels.voiceOpen=true}
        else if(providers.any{it.configured&&it.id=="groq"})sessionPanels.voiceOpen=true else notice="Hazır sesli model yok."
    }
    fun toggleTemporary(){if(busy||ownerDispatches.any{it.request.temporary})return
        if(!temporary){stashDraft();temporary=true;tempChat=MemberChat();input="";temporaryInfo=true}
        else{temporary=false;tempChat=MemberChat();input=ownerDrafts[chatId].orEmpty()}
        notice=null;ownerTaskMode=false
    }
    fun updateChat(id:String,turns:List<MemberTurn>){if(tempChat.id==id&&temporary)tempChat=tempChat.copy(turns=turns)else chats=chats.map{if(it.id==id)it.copy(turns=turns)else it}}
    fun newChat() {
        if (busy) return
        if(temporary){if(ownerDispatches.any{it.request.temporary})return;tempChat=MemberChat();input="";notice=null;closeDrawer();return}
        stashDraft()
        val empty=if(session==null)ownerBlankChat(chats,ownerDrafts)else chats.firstOrNull{it.turns.isEmpty()&&chatMetadata[it.id]?.pinned!=true&&chatMetadata[it.id]?.title.isNullOrBlank()&&ownerDrafts[it.id].isNullOrBlank()}?:MemberChat()
        if(chats.none{it.id==empty.id})chats=chats+empty
        chooseSavedChat(empty.id,welcome=true);notice=null;closeDrawer()
    }
    fun openBlankAfterAway(){
        if(owner==null||!sessionActive()||ownerDispatches.any{it.request.temporary})return
        stashDraft()
        val empty=ownerBlankChat(chats,ownerDrafts)
        if(chats.none{it.id==empty.id})chats=chats+empty
        chooseSavedChat(empty.id,welcome=true);notice=null;ownerTaskMode=false;ownerRepository=null;clearAttachments();closeDrawer();settings=false;transientPanels.legacySettings=false;additions=false;attachmentTools=false;customize=false;transientPanels.chooseModel=false
        keyboard?.hide();focus.clearFocus(force=true)
    }
    if(owner!=null)DisposableEffect(sessionKey){
        fun started(){if(OwnerWorkspaceStore.consumeOwnerAway(activity)){openBlankAfterAway()}}
        val watch=androidx.lifecycle.LifecycleEventObserver{_,event->when(event){
            androidx.lifecycle.Lifecycle.Event.ON_STOP->{if(sessionActive()){stashDraft();OwnerWorkspaceStore.saveDrafts(activity,ownerDrafts);OwnerWorkspaceStore.markOwnerAway(activity,chatId)}}
            androidx.lifecycle.Lifecycle.Event.ON_START->started()
            else->Unit
        }}
        activity.lifecycle.addObserver(watch)
        if(activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))started()
        onDispose{activity.lifecycle.removeObserver(watch)}
    }
    suspend fun refresh(initialConfig:JSONObject?=null) {
        if(owner!=null){
            val data=initialConfig?:owner.api.configuration(owner.session);val rows=data.getJSONArray("providers");val media=data.optJSONArray("creative");ownerMediaReady=media!=null&&(0 until media.length()).any{media.getJSONObject(it).let{r->r.optString("id")=="image"&&r.optBoolean("ready")}}
            val labels=linkedMapOf("kimi" to "Kimi K3.1 Pro","amazon_ergo" to "Amazon Ergo 1.0","openai" to "OpenAI / ChatGPT","deepseek_v41" to "DeepSeek V4.1 Flash","muse_ember" to "Muse Ember 1.1")
            val mapped=(0 until minOf(rows.length(),24)).mapNotNull{rows.optJSONObject(it)}.associateBy{it.optString("id")}
            ownerManagerIdentity=if(data.optString("manager")=="Negan")"Negan"else"Kimi"
            if(ownerManagerIdentity=="Negan")mapped.forEach{(id,r)->if(id!="codex"&&!r.optBoolean("taskOnly")&&id.matches(Regex("[a-z][a-z0-9_]{1,31}"))&&(r.optBoolean("configured")||id in ownerFreeModelNames)&&id !in labels){labels[id]=ownerFreeModelNames[id]?:r.optString("model").takeIf{it.matches(Regex("[A-Za-z0-9._:/-]{1,150}"))}?:id}}
            providers=labels.filterKeys{id->mapped[id]?.optBoolean("taskOnly")!=true}.map{(id,label)->val r=mapped[id];PlayProvider(id,label,r?.optBoolean("configured")==true,r?.optString("model").orEmpty(),r?.optBoolean("free")==true)}
            if(chosen!="auto"&&providers.none{it.id==chosen&&it.configured})ownerTaskMode=false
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
    fun concludeLocal(entry:OwnerDispatchEntry,text:String,provider:String?=null){
        updateChat(entry.chatId,ownerDispatchComplete(turnsFor(entry),entry.id,text,provider))
        ownerDispatches=ownerDispatches.filterNot{it.id==entry.id}
    }
    fun closeLocalDispatch(entry:OwnerDispatchEntry,note:String){
        updateChat(entry.chatId,ownerDispatchNote(turnsFor(entry),entry,note))
        ownerDispatches=ownerDispatches.filterNot{it.id==entry.id}
    }
    fun recoverQueue(){
        val recovered=ownerRecoverQueue(chats+listOf(tempChat),ownerDispatches)
        recovered.chats.firstOrNull{it.id==tempChat.id}?.let{tempChat=it}
        chats=recovered.chats.filterNot{it.id==tempChat.id};ownerDispatches=recovered.dispatches
    }
    fun dispatchOwner(entry:OwnerDispatchEntry,approvedPaid:Boolean=false){
        val o=owner?:return
        if(ownerSending!=null||!sessionActive())return
        val current=ownerDispatches.firstOrNull{it.id==entry.id}?:return
        if(approvedPaid&&current.status!="approval"||!approvedPaid&&current.status!="queued"&&!current.retryable()){recoverQueue();return}
        if(current.attempts>=OWNER_OUTBOX_ATTEMPTS){closeLocalDispatch(current,"Yeniden deneme sınırı doldu. Sunucuya yeniden gönderilmedi; Görevleri kontrol et.");return}
        val frozen=current.request.let{if(current.attempts==0&&!it.temporary)it.copy(history=ownerDispatchHistory(turnsFor(current),current.id))else it}
        var sending=current.copy(request=frozen,status="sending",attempts=current.attempts+1,error="",firstAttemptAt=current.firstAttemptAt.takeIf{it>0}?:System.currentTimeMillis())
        ownerDispatches=ownerDispatchReplace(ownerDispatches,sending);ownerSending=sending.id;notice=null
        scope.launch{
            try{
                // Re-check the exact manager profile immediately before every explicit task dispatch/retry.
                // Never send to an old profile after a server rollback or expired status.
                if(sending.request.forceCommand){
                    val live=refreshPipeline();val gate=pipelineTaskGate662(live)
                    // The task goes to the manager the server runs now; a changed profile never replays an accepted one.
                    val profile=pipelineProfile655(live)
                    if(current.attempts>0&&sending.request.pipelineProfile!=profile){
                        closeLocalDispatch(sending,"Yönetici profili değişti; önceki istek yeniden gönderilmedi. Görevleri kontrol et.")
                        persistOwnerDispatches();return@launch
                    }
                    sending=sending.copy(request=sending.request.copy(pipelineProfile=profile));ownerDispatches=ownerDispatchReplace(ownerDispatches,sending)
                    if(gate!=null){
                        ownerDispatches=ownerDispatchReplace(ownerDispatches,sending.copy(status="retry",attempts=current.attempts,error=gate,firstAttemptAt=current.firstAttemptAt))
                        notice=gate
                        if(!sending.request.temporary)persistOwnerDispatches()
                        return@launch
                    }
                }
                // Durable request UUID and exact history reach storage BEFORE any network side effect.
                if(!sending.request.temporary&&!persistOwnerDispatches())error("outbox_save_failed")
                val result=o.api.ingress(o.session,sending.request,approvePaid=approvedPaid,retryNotAfter=if(current.attempts>0&&!current.request.forceCommand&&!approvedPaid)current.firstAttemptAt+OWNER_CHAT_RETRY_MS else null)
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
                        else->"Aldım, ekip başladı. Bitince sonucu buraya yazacağım."
                    }else if(result.quotaPaidFallback)"ChatGPT · Ücretsiz kota doldu\n\n"+result.text else result.text
                    concludeLocal(sending,answer,ownerReplyProvider(result))
                    if(result.kind=="command"){taskAccepted(result,sending.chatId.takeIf{!sending.request.temporary});ownerTaskRefresh++}
                }
                if(!sending.request.temporary)persistOwnerDispatches()
            }catch(e:CancellationException){throw e}
            catch(e:OwnerHttpError){
                if(ownerWorkspaceAuthRejected(e))onSessionEnd(false)
                else {
                    val terminal=ownerTerminalHttpNote(e)
                    if(terminal!=null){
                        closeLocalDispatch(sending,terminal)
                        if(e.code=="request_already_processed")ownerTaskRefresh++
                        if(e.code in setOf("provider_model_unavailable","provider_not_configured","negan_model_unavailable")&&sending.request.provider!="auto"){
                            // Preserve the owner's explicit selection, but do not silently send to a different model.
                            providers=providers.map{if(it.id==sending.request.provider)it.copy(configured=false)else it}
                            notice="Seçilen model şu an kullanılamıyor. Üstten başka model seç veya bağlantıyı yenile."
                        }
                    }else ownerDispatches=ownerDispatchReplace(ownerDispatches,sending.copy(status="retry",error=ownerMultiFailureText(e)))
                    recoverQueue()
                    if(!sending.request.temporary)persistOwnerDispatches()
                }
            }catch(e:Exception){
                val failedSave=e.message=="outbox_save_failed"
                ownerDispatches=ownerDispatchReplace(ownerDispatches,sending.copy(status="retry",attempts=if(failedSave)current.attempts else sending.attempts,firstAttemptAt=if(failedSave)current.firstAttemptAt else sending.firstAttemptAt,error=if(failedSave)"Yerel kayıt alınamadığı için gönderilmedi."else ownerMultiFailureText(e)))
                recoverQueue()
                if(!sending.request.temporary)persistOwnerDispatches()
            }finally{ownerSending=null}
        }
    }
    // Serial request transport, not serial tasks: after a real task receipt, the composer and queue
    // continue whilst the encrypted server-side Kimi workers run independently.
    LaunchedEffect(sessionKey,ownerSending,ownerDispatches,pendingDelete?.id,historyMenuId){
        // A selected never-sent queue must not race the explicit local delete confirmation.
        if(ownerSending==null&&sessionActive())ownerDispatches.firstOrNull{it.status=="queued"&&it.chatId!=pendingDelete?.id&&it.chatId!=historyMenuId}?.let{dispatchOwner(it)}
    }
    LaunchedEffect(sessionKey,ownerDispatches){
        while(owner!=null&&ownerDispatches.any{it.status=="retry"}){
            kotlinx.coroutines.delay(15_000)
            recoverQueue()
        }
    }
    fun sendMedia650(route:MediaRoute650,grantGoogle:Boolean=false){
        val o=owner?:return;val r=mediaRecord?:return
        if(sessionPanels.mediaBusy||!sessionActive()||temporary||r.chatId!=chatId||ownerTaskMode){notice="Ekli mesaj normal sohbet modunda gönderilebilir.";return}
        if(r.route!=null&&System.currentTimeMillis()-r.createdAt>24*3600000L){notice="Önceki medya işleminin makbuz süresi doldu. Dosyalar silinmedi; yeniden göndermek için açıkça vazgeçip tekrar seç.";return}
        if(r.route!=null&&r.route!=route){notice="Bekleyen ekli mesaj başka modele yönlendirilemez.";return}
        val pending=if(r.route==null)r.copy(text=input.trim(),route=route,createdAt=System.currentTimeMillis())else r
        sessionPanels.mediaBusy=true;sessionPanels.mediaRouteDialog=false;keyboard?.hide();focus.clearFocus(force=true)
        scope.launch{try{
            if(grantGoogle&&route.endpoint=="google-ai-studio-direct")o.api.googleMediaPermission650(o.session,true)
            if(!withContext(Dispatchers.IO){OwnerMediaStore650.save(activity,o.session,pending)})error("media_local_save_failed")
            mediaRecord=pending;notice="Ekli mesaj işleniyor · "+route.model
            val answer=o.api.sendMedia650(o.session,pending)
            if(!sessionActive())return@launch
            val text=pending.text.ifBlank{"["+pending.parts.size+" ek]"}+if(pending.text.isBlank())"" else "\n["+pending.parts.size+" ek]"
            val rows=chats.let{if(it.none{c->c.id==pending.chatId})it+MemberChat(pending.chatId)else it}.map{c->
                if(c.id!=pending.chatId)c else{val turns=if(c.turns.any{it.requestId==pending.requestId&&it.role=="user"})c.turns else c.turns+MemberTurn("user",text,requestId=pending.requestId);c.copy(turns=ownerDispatchComplete(turns,pending.requestId,route.model+" · "+route.provider+"\n"+answer))}
            }
            if(!withContext(Dispatchers.IO){OwnerWorkspaceStore.saveChats(activity,rows,chatId,ownerDispatches)})error("media_chat_save_failed")
            if(!sessionActive())return@launch
            chats=rows;if(chatId==pending.chatId){input="";ownerDrafts=ownerDrafts-pending.chatId}
            withContext(Dispatchers.IO){OwnerWorkspaceStore.saveDrafts(activity,ownerDrafts)}
            if(withContext(Dispatchers.IO){OwnerMediaStore650.clear(activity,o.session)}){mediaRecord=null;notice=null}else{notice="Yanıt alındı. Cihazdaki şifreli ekleri temizlemek için aynı isteği denetle."}
        }catch(e:CancellationException){throw e}catch(e:OwnerHttpError){if(ownerWorkspaceAuthRejected(e))onSessionEnd(false)else notice=mediaTransportError650(e)}catch(e:Exception){notice=mediaTransportError650(e)}finally{sessionPanels.mediaBusy=false}}
    }
    fun beginMedia650(){
        val r=mediaRecord?:return
        if(sessionPanels.mediaBusy||temporary||r.chatId!=chatId)return
        if(ownerTaskMode){notice="Ekleri göndermek için normal sohbet moduna dön. Görev dosya yetkisi ayrı tutulur.";return}
        if(r.route!=null){sendMedia650(r.route);return}
        val o=owner?:return;if(sessionPanels.mediaLoading)return;val draftAtPress=input
        sessionPanels.mediaLoading=true;sessionPanels.mediaReadiness=null
        scope.launch{try{val status=o.api.mediaReadiness650(o.session);sessionPanels.mediaReadiness=status;val direct=status.routes.firstOrNull{it.endpoint=="google-ai-studio-direct"};if(mediaRecord==r&&input==draftAtPress&&chatId==r.chatId&&sessionActive()&&!temporary&&status.ready&&status.consentGranted&&direct!=null)sendMedia650(direct)else if(mediaRecord?.requestId==r.requestId&&chatId==r.chatId)sessionPanels.mediaRouteDialog=true}catch(e:CancellationException){throw e}catch(e:Exception){if(mediaRecord?.requestId==r.requestId&&chatId==r.chatId)sessionPanels.mediaRouteDialog=true}finally{sessionPanels.mediaLoading=false}}
    }
    fun sendOwner(source:String="text"){
        if(owner==null||!sessionActive()){notice="Kişisel oturum sona erdi. Google ile yeniden giriş yap.";return}
        if(mediaHere!=null){beginMedia650();return}
        if(draftAttachments.isNotEmpty()){notice="Bu hesapta dosya gönderimi desteklenmiyor. Ekleri kaldır.";return}
        val submitted=input.trim();if(submitted.isBlank())return
        if(ownerTaskMode&&!temporary){
            val gate=pipelineTaskGate662(ownerPipeline)
            if(gate!=null){notice=gate;if(!ownerPipelineLoading)scope.launch{refreshPipeline()};return}
        }
        recoverQueue()
        val outgoingChat=if(temporary)tempChat else chats.firstOrNull{it.id==chatId}?:return
        if(ownerActiveDispatchCount(ownerDispatches)>=OWNER_OUTBOX_LIMIT){notice="Etkin gönderim sırası dolu. Gönderilen veya onay bekleyen istekleri kontrol et.";return}
        if(temporary&&ownerDispatches.any{it.request.temporary}){notice="Gizli oturumun yanıtını bekle.";return}
        // The phone's own calendar answers here: no model, no quota, and the events do not leave the phone.
        if(!ownerTaskMode){
            calendarAdd(submitted)?.let{e->if(runCatching{activity.startActivity(playEventIntent(e))}.isSuccess){input="";notice=null;return}}
            phoneCalendarReply(activity,submitted)?.let{said->updateChat(outgoingChat.id,(outgoingChat.turns+MemberTurn("user",submitted)+MemberTurn("assistant",said)).takeLast(SAVED_TURNS));input="";if(!temporary)ownerDrafts=ownerDrafts-outgoingChat.id;notice=null;keyboard?.hide();focus.clearFocus(force=true);return}
        }
        val target=ownerRepository.takeIf{ownerTaskMode&&!temporary}
        val req=OwnerIngressRequest(text=submitted,source=source,provider=chosen?:"auto",
            history=if(temporary)emptyList()else boundedOwnerHistory(outgoingChat.turns.map{OwnerIngressTurn(it.role,it.text)}),
            temporary=temporary,forceCommand=ownerTaskMode&&!temporary,freeOnly=!ownerTaskMode&&ownerFreeModelNames.containsKey(chosen.orEmpty()),repository=target?.name,sourceBranch=target?.branch,dynamicProviderVerified=ownerManagerIdentity=="Negan"&&providers.any{it.id==chosen&&it.configured},
            pipelineProfile=pipelineProfile655(ownerPipeline).takeIf{ownerTaskMode&&!temporary})
        if(!req.valid()||((target?.name?.length?:0)+submitted.length>3960&&target!=null)){notice="İstek çok uzun veya depo seçimi geçersiz.";return}
        val item=OwnerDispatchEntry(outgoingChat.id,req)
        // Critical latency fix: visible bubble and empty editable composer, without network wait.
        updateChat(outgoingChat.id,ownerDispatchAppend(outgoingChat.turns,item));input="";if(!temporary){ownerDrafts=ownerDrafts-outgoingChat.id};notice=null;ownerTaskMode=false;ownerRepository=null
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
                val waiting=OwnerResultInbox.waiting(activity)
                if(waiting.isNotEmpty()){val (delivered,done)=ownerDeliverResults(chats,rows,waiting);if(done.isNotEmpty()){chats=delivered;if(persistOwnerDispatches())done.forEach{OwnerResultInbox.done(activity,it)}}}
            }catch(e:CancellationException){throw e}catch(e:OwnerHttpError){if(ownerWorkspaceAuthRejected(e)){onSessionEnd(false);break}else ownerTaskError=ownerMultiFailureText(e)}catch(e:Exception){ownerTaskError=ownerMultiFailureText(e)}
            finally{ownerTasksLoading=false}
            kotlinx.coroutines.delay(ownerTaskPollDelay(ownerTaskScreen,ownerTaskRows.any{it.status=="running"||it.status=="queued"},ownerTaskError!=null))
        }
    }
    fun send() {
        if(owner!=null&&mediaHere!=null){beginMedia650();return}
        if(draftAttachments.isNotEmpty()){notice="Bu hesapta dosya gönderimi desteklenmiyor. Ekleri kaldır.";return}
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
        updateChat(currentId,turns);input="";if(!temporary)ownerDrafts=ownerDrafts-currentId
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
        val deviceDensity=LocalDensity.current
        // Drawer is a compact reference-matched surface; very large system font scales still adapt to measured labels.
        CompositionLocalProvider(LocalDensity provides Density(deviceDensity.density,deviceDensity.fontScale.coerceIn(.9f,1.2f))) {
        val unit=apex646DrawerScale()
        ModalDrawerSheet(drawerContainerColor = PlayDrawerColor, drawerShape = RoundedCornerShape(0.dp), modifier = Modifier.width(drawerWidth)) {
            Column(Modifier.fillMaxHeight().apex646DrawerBackground().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start=28.dp*unit,end=16.dp*unit,top=14.dp*unit,bottom=13.dp*unit), verticalAlignment = Alignment.CenterVertically) {
                    if (transientPanels.searching) {
                        Surface(color = CardColor, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f).height(38.dp*unit)) {
                            Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) Text("Sohbetlerde ara",style=apex646DrawerTextStyle(16f*unit,FontWeight.Normal),color=TextMuted)
                                BasicTextField(query, { query = it }, singleLine = true, textStyle=apex646DrawerTextStyle(16f*unit,FontWeight.Normal),
                                    cursorBrush = SolidColor(TextMain), modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Sohbetlerde ara" })
                            }
                        }
                    } else Box(Modifier.weight(1f),contentAlignment=Alignment.CenterStart){Apex644Wordmark()}
                    Spacer(Modifier.width(10.dp))
                    Surface(color=Color(0xFF10131B),shape=RoundedCornerShape(50),border=BorderStroke(1.dp,Color(0xFF292E3C)),
                        onClick = { transientPanels.searching = !transientPanels.searching; if (!transientPanels.searching) query = "" }, modifier=Modifier.width(46.dp*unit).height(38.dp*unit).semantics{contentDescription="Sohbetlerde ara"}) {
                        Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) { Apex646Icon(if(transientPanels.searching)Apex646Glyph.CLOSE else Apex646Glyph.SEARCH,Modifier.size(22.dp*unit),tint=TextMain) }
                    }
                }
                val filtered = (if(temporary)emptyList()else chats).filter { (it.turns.isNotEmpty()||!ownerDrafts[it.id].isNullOrBlank()) && (query.isBlank() || ownerChatTitle659(it,ownerDrafts,chatMetadata).contains(query.trim(), ignoreCase = true)) }
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if(query.isBlank()){
                        item("menu-group"){
                            Surface(Modifier.fillMaxWidth().padding(horizontal=10.dp*unit,vertical=7.dp*unit),color=Color.Transparent,shape=RoundedCornerShape(22.dp*unit),border=BorderStroke(.85.dp,Color(0xFF202431))){
                                Column(Modifier.fillMaxWidth().apex646GroupBackground().padding(vertical=3.dp*unit)){
                                    // Same visual order in Play and paired Test; authority comes from the verified session, not the menu.
                                    if(!temporary || owner==null){
                                        Apex642DrawerRow(Apex646Glyph.TEAM,"Ekibim"){
                                            closeDrawer()
                                            if(owner!=null&&!temporary) transientPanels.ownerTeam=true else memberTeamInfo=true
                                        };Apex642MenuDivider()
                                    }
                                    Apex642DrawerRow(Apex646Glyph.PERSON,"Özelleştir"){closeDrawer();nicknameInput=nickname;managerInput=ownerManagerName;customize=true};Apex642MenuDivider()
                                    if(!temporary || owner==null){
                                        Apex642DrawerRow(Apex646Glyph.PUZZLE,"Eklentiler"){
                                            closeDrawer()
                                            if(owner!=null&&!temporary) sessionPanels.ownerExtensions=true else if(owner==null) playExtensions=true
                                        };Apex642MenuDivider()
                                    }
                                    if(session!=null&&session.scopedVoice()){ReviewVoiceControls(activity,session);Apex642MenuDivider()}
                                    else if(owner!=null){OwnerWakeRow(activity);Apex642MenuDivider()}
                                    else {HeyApexRow(HeyApexLook.OFF,0){closeDrawer();memberWakeInfo=true};Apex642MenuDivider()}
                                    Apex642DrawerRow(Apex646Glyph.TUNE,"Yapay zekâ bağlantıları"){closeDrawer();configure=true};Apex642MenuDivider()
                                    Apex642DrawerRow(Apex646Glyph.SHIELD,"Hesap ve güvenlik"){openSettings()}
                                }
                            }
                        }
                        item("div"){HorizontalDivider(color=Apex642Lavender.copy(alpha=.72f),modifier=Modifier.padding(horizontal=24.dp*unit,vertical=7.dp*unit))}
                    }
                    if (filtered.isEmpty()) item("empty") { Text(if (query.isBlank()) "Henüz kayıtlı sohbet yok." else "Eşleşen sohbet yok.", style=apex646DrawerTextStyle(16f*unit,FontWeight.Normal),color=TextMuted,modifier=Modifier.padding(horizontal=28.dp*unit,vertical=12.dp*unit)) }
                    val sorted = ownerChatSort659(filtered,chatId,chatMetadata)
                    val visible = if (transientPanels.showAll || query.isNotBlank()) sorted else sorted.take(8)
                    items(visible, key = { it.id }) { item ->
                        val meta=chatMetadata[item.id]?:OwnerChatMeta659()
                        Box(Modifier.fillMaxWidth()){
                            PlayHistoryRow(ownerChatTitle659(item,ownerDrafts,chatMetadata),item.id==chatId,meta.pinned,onClick={
                                if(!busy&&ownerDispatches.none{it.request.temporary}){chooseSavedChat(item.id);notice=null;closeDrawer()}
                            },onLongClick={if(!deleteSaving&&!metaSaving)historyMenuId=item.id})
                            ApexChatContextMenu659(historyMenuId==item.id,meta.pinned,{historyMenuId=null},{
                                historyMenuId=null;deleteError=null;pendingDelete=item
                            },{
                                historyMenuId=null
                                applyChatMeta(item.id,meta.copy(pinned=!meta.pinned)){ok->if(!ok)android.widget.Toast.makeText(activity,"Sabitleme kaydedilemedi.",android.widget.Toast.LENGTH_SHORT).show()}
                            },{
                                historyMenuId=null;renameError=null;renameInput=ownerChatTitle659(item,ownerDrafts,chatMetadata);renameTarget=item
                            })
                        }
                    }
                    if (!transientPanels.showAll && query.isBlank() && sorted.size > 8) item("all") { Text("Tümünü gör…", style=apex646DrawerTextStyle(16f*unit,FontWeight.Normal),color=TextMuted,modifier=Modifier.fillMaxWidth().clickable{transientPanels.showAll=true}.padding(horizontal=24.dp*unit,vertical=12.dp*unit)) }
                }
                Row(Modifier.fillMaxWidth().padding(start=19.dp*unit,end=8.dp*unit,top=6.dp*unit,bottom=5.dp*unit),verticalAlignment=Alignment.CenterVertically){
                    Row(Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).clickable{openSettings()}.semantics{contentDescription="Ayarlar"}.padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                        val initials=playInitials(displayName)
                        Box(Modifier.size(36.dp*unit).clip(CircleShape).background(Brush.verticalGradient(listOf(Color(0xFF46568F),Color(0xFF333C72)))),contentAlignment=Alignment.Center){
                            if(initials.isNotEmpty())Text(initials,style=apex646DrawerTextStyle(15f*unit),color=Color.White)
                            else Apex646Icon(Apex646Glyph.PERSON,Modifier.size(23.dp*unit),tint=Color.White)
                        }
                        Spacer(Modifier.width(11.dp*unit))
                        Apex644FooterName(displayName?:"Hesabım",Modifier.weight(1f))
                    }
                    Spacer(Modifier.width(5.dp*unit))
                    Surface(color=Color.Transparent,shape=RoundedCornerShape(50),border=BorderStroke(1.2.dp,Apex642Lavender.copy(alpha=.5f)),onClick={newChat()},modifier=Modifier.height(40.dp*unit).width(117.dp*unit)){
                        Row(Modifier.fillMaxSize().padding(horizontal=10.dp*unit),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
                            Apex646Icon(Apex646Glyph.PENCIL,Modifier.size(20.dp*unit));Spacer(Modifier.width(7.dp*unit));Apex644FooterName("Sohbet",Modifier.weight(1f),targetSp=18.5f)
                        }
                    }
                }
            }
        }
        }
    }) {
        Column(Modifier.fillMaxSize().background(ApexCanvas).imePadding().navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth().background(ApexCanvas)) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp).height(56.dp).semantics{contentDescription="Sohbet üst çubuğu"}, verticalAlignment = Alignment.CenterVertically) {
                    PlayMenuButton { openDrawer() }
                    Row(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { if (testModels) {transientPanels.chooseModel = true;scope.launch{try{refresh()}catch(e:CancellationException){throw e}catch(_:Exception){}}} else transientPanels.chooseModel = true }.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("APEX", color = TextMain, fontSize = 22.sp,fontWeight=FontWeight.Medium)
                        Text(" " + (if(ownerTaskMode) "Ekibe iş" else if (chosen == "auto") "Otomatik" else if(owner!=null&&chosen!="auto")providers.firstOrNull{it.id==chosen}?.label?:chosen.orEmpty() else active?.label ?: "Otomatik"), color = TextMain, fontSize = 21.sp, maxLines = 1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,fill=false))
                        Icon(Icons.Default.KeyboardArrowDown, "Model seç", tint = TextMuted, modifier = Modifier.size(21.dp))
                    }
                    Spacer(Modifier.width(5.dp))
                    Surface(onClick={toggleTemporary()},enabled=!busy&&ownerDispatches.none{it.request.temporary},color=if(temporary)AccentBlue else Color.Transparent,
                        shape=RoundedCornerShape(14.dp),border=BorderStroke(1.dp,if(temporary)AccentBlue else CardBorder),
                        modifier=Modifier.height(41.dp).width(49.dp).align(Alignment.CenterVertically).semantics{
                            contentDescription=if(temporary)"Gizli sohbeti kapat"else "Gizli sohbet"
                            stateDescription=if(temporary)"Açık"else "Kapalı"
                            selected=temporary
                        }){Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){ApexPrivateChatGlyph(Color.White,Modifier.size(28.dp).offset(y=(-1).dp))}}
                    Spacer(Modifier.width(8.dp))
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 10.dp)) {
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().semantics{contentDescription="Sohbet mesajları"}) {
                    if(chat.turns.isEmpty()){
                        if(temporary)Column(Modifier.align(Alignment.Center).padding(horizontal=24.dp),horizontalAlignment=Alignment.CenterHorizontally){
                            Text("Gizli oturum",color=TextMain,fontSize=22.sp,fontWeight=FontWeight.SemiBold)
                            Text("Geçici sohbet geçmişe eklenmez; sağlayıcının veri politikaları geçerlidir.",color=TextMuted,fontSize=13.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=12.dp))
                        } else if(welcomeChatId==chat.id){
                            // Use the same resolved profile displayed in the drawer; paired-owner sessions may omit raw name.
                            ApexWelcome659(displayName,Modifier.align(Alignment.Center).padding(horizontal=24.dp).offset(y=(-10).dp))
                        }
                    } else LazyColumn(Modifier.fillMaxSize(), state=messagesScroll, contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.Top)) {
                        items(chat.turns) { t ->
                            if (t.role == "user") Column(Modifier.fillMaxWidth().padding(start = 48.dp), horizontalAlignment = Alignment.End) {
                                Surface(color = CardColor, shape = RoundedCornerShape(20.dp)) { Text(t.text, color = TextMain, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 15.dp, vertical = 10.dp)) }
                                t.deliveryNote?.let{Text(it,color=TextMuted,fontSize=12.sp)}
                                ownerDispatches.firstOrNull{it.id==t.requestId}?.let{entry->
                                    Text(when(entry.status){"queued"->"Gönderim sırasında";"sending"->"Gönderiliyor…";"approval"->"Açık onay bekliyor";else->entry.error.ifBlank{"Gönderim doğrulanamadı"}},color=TextMuted,fontSize=12.sp)
                                    if(entry.retryable())TextButton(enabled=ownerSending==null,onClick={dispatchOwner(entry)}){Text("Yeniden dene")}
                                    if(entry.status=="queued"||entry.status=="retry")TextButton(onClick={closeLocalDispatch(entry,if(entry.attempts==0)"Yerel gönderim iptal edildi."else"Yerel yeniden deneme kaldırıldı. Sunucu görevi başladıysa Görevler ekranından durdurabilirsin.")}){Text("Vazgeç")}
                                }
                            } else Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                                t.responseProvider?.let{Text(ownerReplyProviderLabel(it),color=TextMuted,fontSize=11.sp)}
                                ApexAnswer(t.text)
                                if (t.reportId != null) {
                                    if (t.reportId in transientPanels.reported) Text("Bildirildi", color = TextMuted, fontSize = 12.sp)
                                    else TextButton(enabled = !busy, onClick = { transientPanels.reportTarget = t }) { Text("Yanıtı bildir", color = TextMuted) }
                                }
                            }
                        }
                    }
                }
                if(owner!=null&&!temporary&&ownerTaskError==null&&ownerActiveTaskCount(ownerTaskRows)>0)Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                    val activeCount=ownerActiveTaskCount(ownerTaskRows)
                    val approvalCount=ownerTaskRows.count{it.status=="waiting_approval"}
                    Text("Ekip · $activeCount iş sürüyor"+(if(approvalCount>0)" · $approvalCount onay bekliyor"else "")+(if(ownerDispatches.isNotEmpty())" · "+ownerDispatches.size+" gönderim"else ""),modifier=Modifier.weight(1f),color=TextMuted,fontSize=12.sp)
                    TextButton(onClick={transientPanels.ownerTeam=true}){Text("Kim çalışıyor?")}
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
                if(owner!=null&&mediaSource653!=null&&!temporary){
                    val source=mediaSource653!!
                    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                        if(source.chatId==chatId){
                            Text((if(source.kind=="zip")"ZIP" else "Kaynak")+" · "+source.rows.size+" öğe · cihazda şifreli",color=TextMuted,fontSize=12.sp,modifier=Modifier.weight(1f))
                            TextButton(enabled=!sessionPanels.mediaBusy,onClick={sessionPanels.mediaSourceOpen653=true}){Text("İçeriği seç")}
                            TextButton(enabled=!sessionPanels.mediaBusy,onClick={removeSource653()}){Text("Sil")}
                        }else{
                            Text("Önceki sohbette şifreli kaynak bekliyor",color=TextMuted,fontSize=12.sp,modifier=Modifier.weight(1f))
                            TextButton(onClick={if(chats.none{it.id==source.chatId})chats=chats+MemberChat(source.chatId);chooseSavedChat(source.chatId)}){Text("Kaynağa dön")}
                        }
                    }
                }
                if(owner!=null&&mediaRecord!=null&&!temporary){
                    val record=mediaRecord!!
                    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                        if(record.chatId==chatId){
                            Text(record.parts.size.toString()+" ek · "+if(sessionPanels.mediaBusy)"İşleniyor…"else if(record.route!=null)"Şifreli, sonuç bekleniyor"else "Google Gemini · ücretsiz",color=TextMuted,fontSize=12.sp,modifier=Modifier.weight(1f))
                            TextButton(enabled=!sessionPanels.mediaBusy,onClick={sessionPanels.mediaPreview=true}){Text("Önizle")}
                            TextButton(enabled=!sessionPanels.mediaBusy,onClick={if(record.route!=null)sessionPanels.mediaDiscard=true else removeMedia650()}){Text("Kaldır")}
                        }else{Text("Önceki sohbette şifreli ek bekliyor",color=TextMuted,fontSize=12.sp,modifier=Modifier.weight(1f));TextButton(onClick={if(chats.none{it.id==record.chatId})chats=chats+MemberChat(record.chatId);chooseSavedChat(record.chatId);input=record.text}){Text("Eke dön")}}
                    }
                }
                if(draftAttachments.isNotEmpty())Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){Text("${draftAttachments.size} seçili ek · gönderim desteklenmiyor",color=TextMuted,fontSize=12.sp,modifier=Modifier.weight(1f));TextButton(onClick={clearAttachments();notice=null}){Text("Ekleri kaldır")}}
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(4.dp)) }
                Surface(modifier = Modifier.fillMaxWidth().semantics{contentDescription="Sohbet yazma alanı"}, color = CardColor, shape = RoundedCornerShape(28.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { keyboard?.hide();focus.clearFocus(force=true);additions = true }, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.Add, "Ekle", tint = TextMain) }
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            if (input.isEmpty()) Text(if (busy&&owner==null) "APEX yanıtlıyor…" else "Emret...", color = TextMuted, fontSize = 16.sp)
                            BasicTextField(input, { input = it.take(4_000) }, enabled = (acceptsInput||mediaHere!=null) && (owner!=null||!busy) && mediaHere?.route==null && !sessionPanels.mediaBusy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp).semantics { contentDescription = "Mesaj" },
                                textStyle = TextStyle(color = TextMain, fontSize = 16.sp, lineHeight = 22.sp), cursorBrush = SolidColor(TextMain), maxLines = 6)
                        }
                        if (input.isBlank() && !busy && mediaHere==null) IconButton(onClick = { if(owner!=null&&OwnerVoiceConsent648.dictationAllowed(activity,owner.session))sessionPanels.autoDictation=true else dictationConsent=true }, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.Mic, "Dikte et", tint = TextMain, modifier = Modifier.size(22.dp)) }
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(38.dp).clip(CircleShape).background(if (input.isNotBlank() || busy || mediaHere!=null) Color.White else AccentBlue)
                            .clickable(enabled = !sessionPanels.mediaBusy && (owner!=null||!busy) && (input.isBlank() || acceptsInput || mediaHere!=null)) { if(input.isBlank()&&mediaHere==null)openVoice()else send() }, contentAlignment = Alignment.Center) {
                            when { sessionPanels.mediaBusy || busy&&owner==null -> CircularProgressIndicator(Modifier.size(19.dp), color = Color.Black, strokeWidth = 2.dp)
                                input.isNotBlank() || mediaHere!=null -> Icon(Icons.Default.ArrowUpward, "Gönder", tint = Color.Black, modifier = Modifier.size(21.dp))
                                else -> Icon(Icons.Default.GraphicEq, "Sesli sohbet", tint = Color.White, modifier = Modifier.size(21.dp)) }
                        }
                    }
                }
            }

        }
    }
    if(owner!=null&&sessionPanels.mediaSourceOpen653&&mediaSource653?.chatId==chatId&&!temporary)mediaSource653?.let{d->OwnerSourceDialog653(d,sessionPanels.mediaBusy,{extractSource653(it)},{removeSource653()},{sessionPanels.mediaSourceOpen653=false})}
    if(owner!=null&&sessionPanels.mediaPreview&&mediaHere!=null)OwnerMediaPreview650(mediaHere,mediaHere.route!=null,{removeMedia650(it)},{sessionPanels.mediaPreview=false})
    if(owner!=null&&sessionPanels.mediaRouteDialog&&mediaHere!=null)OwnerMediaRouteDialog650(sessionPanels.mediaReadiness,sessionPanels.mediaLoading,mediaHere,{refreshMedia650()},{sendMedia650(it,it.endpoint=="google-ai-studio-direct"&&sessionPanels.mediaReadiness?.consentGranted!=true)},{sessionPanels.mediaRouteDialog=false},{sessionPanels.mediaRouteDialog=false;ownerAg?.showManaged()})
    if(sessionPanels.mediaDiscard)AlertDialog(onDismissRequest={sessionPanels.mediaDiscard=false},title={Text("Bekleyen eklerden vazgeçilsin mi?")},text={Text("Cihazdaki şifreli dosyalar silinecek. Daha önce sağlayıcıya ulaşan bir isteği geri çekemez; aynı istek otomatik yeniden gönderilmez.")},confirmButton={TextButton(onClick={removeMedia650()}){Text("Sil")}},dismissButton={TextButton(onClick={sessionPanels.mediaDiscard=false}){Text("Vazgeç")}})
    if(playExtensions&&owner==null)PlayExtensionsScreen(chat.title.ifBlank{"APEX"},chat.turns.lastOrNull{it.role!="user"&&it.text.isNotBlank()}?.text,{playExtensions=false;importText.launch("text/plain")}){playExtensions=false}
    if(testUpdateDialog)ApexTestUpdaterDialog(activity){testUpdateDialog=false}
    if (customize) AlertDialog(onDismissRequest = { customize = false }, title = { Text("Özelleştir") }, text = { Column(verticalArrangement=Arrangement.spacedBy(8.dp)) { Text("Bu oturumda sana nasıl hitap edeyim?"); OutlinedTextField(nicknameInput, { nicknameInput = it.take(30) }, singleLine = true, label = { Text("Ad") });if(owner!=null){OutlinedTextField(managerInput,{managerInput=it.take(30)},singleLine=true,label={Text("Yönetici adı")});Text("Yalnız görünen yönetici adını değiştirir; yapay zekâ sağlayıcıları değişmez.",color=TextMuted,fontSize=12.sp)} } }, confirmButton = { TextButton(onClick = { nickname = nicknameInput.trim(); if(owner!=null){val alias=normalizeManagerAlias(managerInput);if(!OwnerWorkspaceStore.saveManagerAlias(activity,alias)){notice="Yönetici adı kaydedilemedi.";return@TextButton};managerAlias=alias};customize = false }) { Text("Kaydet") } }, dismissButton = { TextButton(onClick = { customize = false }) { Text("Vazgeç") } })

    renameTarget?.let{selected->
        AlertDialog(onDismissRequest={if(!metaSaving){renameTarget=null;renameError=null}},title={Text("Sohbeti yeniden adlandır")},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedTextField(renameInput,{renameInput=it.take(80)},singleLine=true,label={Text("Sohbet adı")},enabled=!metaSaving)
                renameError?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            }
        },confirmButton={TextButton(enabled=!metaSaving&&normalizeChatTitle659(renameInput)!=null,onClick={
            val title=normalizeChatTitle659(renameInput)?:return@TextButton
            applyChatMeta(selected.id,(chatMetadata[selected.id]?:OwnerChatMeta659()).copy(title=title)){ok->
                if(ok){renameTarget=null;renameError=null}else renameError="Sohbet adı kaydedilemedi. Tekrar dene."
            }
        }){Text("Kaydet")}},dismissButton={TextButton(enabled=!metaSaving,onClick={renameTarget=null;renameError=null}){Text("Vazgeç")}})
    }
    pendingDelete?.let { selected ->
        val selectedQueue=ownerDispatches.filter{it.chatId==selected.id}
        val clearLocalQueue=selectedQueue.isNotEmpty()&&selectedQueue.all(::localChatDeleteSafe659)
        val blocked=when {
            selectedQueue.any{it.status=="sending"||it.id==ownerSending}->"Bu sohbetin gönderimi sürüyor. Sonucunu bekle; çalışan görev iptal edilmez."
            selectedQueue.isNotEmpty()&&!clearLocalQueue->"Gönderim sonucu doğrulanmadı. Önce sohbette Kuyruktan kaldır veya Görevler ekranından isteği denetle; sonra sohbeti sil."
            owner!=null&&(mediaRecord?.chatId==selected.id||mediaSource653?.chatId==selected.id)->"Bu sohbette bekleyen ek var. Önce eki kaldır veya gönder."
            owner!=null&&sessionPanels.mediaSourceLoading653->"Ekler kontrol ediliyor. Biraz sonra tekrar dene."
            busy->"Bir işlem devam ediyor. Bitince tekrar dene."
            else->null
        }
        fun dismissDelete(){if(!deleteSaving){pendingDelete=null;deleteError=null}}
        AlertDialog(onDismissRequest={dismissDelete()}, title={Text("Sohbet silinsin mi?")},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(ownerChatTitle659(chats.firstOrNull{it.id==selected.id}?:selected,ownerDrafts,chatMetadata),fontWeight=FontWeight.SemiBold)
                Text("Yalnız seçili sohbet ve bu cihazdaki taslağı silinecek.")
                if(clearLocalQueue)Text("Bu sohbetteki gönderilmemiş yerel istek de kaldırılacak. Sunucudaki görevler iptal edilmez.")
                blocked?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                deleteError?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                if(deleteSaving)LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },confirmButton={
            if(blocked!=null)TextButton(onClick={dismissDelete()},enabled=!deleteSaving){Text("Kapat")}
            else TextButton(enabled=!deleteSaving,onClick={
                if(chats.none{it.id==selected.id}){dismissDelete();return@TextButton}
                deleteSaving=true;deleteError=null
                // Commit the exact row and its draft before reporting success. Never delete unrelated chats.
                stashDraft()
                val snapshotChats=chats
                val snapshotDrafts=ownerDrafts
                val snapshotDispatches=ownerDispatches
                val remainingRows=snapshotChats.filterNot{it.id==selected.id}
                val replacement=if(chatId==selected.id){
                    if(session!=null)remainingRows.firstOrNull{it.turns.isEmpty()&&chatMetadata[it.id]?.pinned!=true&&chatMetadata[it.id]?.title.isNullOrBlank()&&snapshotDrafts[it.id].isNullOrBlank()}?:MemberChat()
                    else remainingRows.lastOrNull()?:MemberChat()
                }else null
                val targetId=replacement?.id?:chatId
                val targetRows=if(replacement!=null&&remainingRows.none{it.id==replacement.id})remainingRows+replacement else remainingRows
                scope.launch {
                    try{
                        val ok=if(session!=null)PlayMemberCache.save(activity,session,publicSnap(targetRows,targetId,snapshotDrafts-selected.id,chatMetadata-selected.id)) else withContext(Dispatchers.IO){
                            OwnerWorkspaceStore.deleteChat(activity,selected.id,snapshotChats,targetId,snapshotDispatches,snapshotDrafts,clearLocalUnsent=clearLocalQueue)
                        }
                        if(!ok){deleteError="Sohbet silinemedi. Tekrar dene.";return@launch}
                        if(!sessionActive())return@launch
                        ownerDrafts=ownerDrafts-selected.id
                        chatMetadata=chatMetadata-selected.id
                        if(clearLocalQueue)ownerDispatches=ownerDispatches.filterNot{it.chatId==selected.id&&localChatDeleteSafe659(it)}
                        val remaining=chats.filterNot{it.id==selected.id}
                        if(chatId==selected.id){
                            val next=if(session!=null)checkNotNull(replacement)else remaining.lastOrNull()?:replacement?:MemberChat()
                            chats=if(session!=null)targetRows else remaining.ifEmpty{listOf(next)}
                            chatId=next.id;input=ownerDrafts[next.id].orEmpty()
                            welcomeChatId=next.id.takeIf{next.turns.isEmpty()&&ownerDrafts[next.id].isNullOrBlank()}
                            ownerTaskMode=false;ownerRepository=null;clearAttachments()
                        }else chats=remaining.ifEmpty{listOf(MemberChat())}
                        pendingDelete=null;notice=null
                    }catch(e:CancellationException){throw e}catch(_:Exception){deleteError="Sohbet silinemedi. Tekrar dene."}
                    finally{deleteSaving=false}
                }
            }){Text(if(deleteSaving)"Siliniyor…" else "Sil")}
        },dismissButton={TextButton(enabled=!deleteSaving,onClick={dismissDelete()}){Text("Vazgeç")}})
    }
    if(additions)OwnerAttachmentSheet(onClose={additions=false},onCamera={additions=false;runCatching{camera.launch(null)}.onFailure{notice="Kamera açılamadı."}},onPhotos={additions=false;runCatching{photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))}.onFailure{notice="Fotoğraflar açılamadı."}},onFiles={additions=false;runCatching{documents.launch(arrayOf("*/*"))}.onFailure{notice="Dosyalar açılamadı."}})

    if(attachmentTools)AlertDialog(onDismissRequest={attachmentTools=false},title={Text("Diğer araçlar")},text={Column{
        PlayDrawerIconRow(Icons.Outlined.Edit,"Yeni sohbet"){attachmentTools=false;newChat()}
        PlayDrawerIconRow(Icons.Outlined.InsertDriveFile,"Metin dosyası"){attachmentTools=false;importText.launch("text/plain")}
        PlayDrawerIconRow(Icons.Outlined.Tune,if(owner!=null)"Yapay zekâ bağlantıları" else "Yapay zekâ sağlayıcıları"){attachmentTools=false;configure=true}
        if(owner!=null&&!temporary){PlayDrawerIconRow(Icons.Default.Add,"Görsel oluştur"){attachmentTools=false;ownerCreative=true}
            PlayDrawerIconRow(Icons.Default.Tune,"Ekibe iş ver"){attachmentTools=false;enterManagerPipeline()}
            PlayDrawerIconRow(Icons.Default.Share,"Social Studio"){attachmentTools=false;ownerSocial=true}
        }
    }},confirmButton={TextButton(onClick={attachmentTools=false}){Text("Kapat")}})
    if (dictationConsent) AlertDialog(onDismissRequest = { dictationConsent = false }, title = { Text("Dikte et") }, text = { Text(if(owner!=null)"Türkçe dikte bu cihazda çevrimdışı çözümlenir; ham mikrofon sesi gönderilmez. Ses filtresi açıksa doğrulama da cihazda yapılır. Sessizlikten sonra boş olmayan metin otomatik gönderilir; ücretli istekler ayrıca onay gerektirir. Bundan sonra küçük mikrofona dokunmak dikteyi doğrudan başlatır. Bu tercihi Sesim ayarlarından değiştirebilirsin."else"Android ses tanıma özelliği konuşmanı yazıya çevirir. Android hizmeti kendi ağ bağlantısını kullanabilir. Metni APEX'e yalnız Gönder'e bastığında iletirsin.") }, confirmButton = { TextButton(onClick = { dictationConsent = false; if(owner!=null){OwnerVoiceConsent648.allowDictation(activity,owner.session);sessionPanels.autoDictation=true} else runCatching { dictation.launch(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag()).putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, true)) }.onFailure { notice = "Android ses tanıma kullanılamıyor." } }) { Text("Devam") } }, dismissButton = { TextButton(onClick = { dictationConsent = false }) { Text("Vazgeç") } })
    if(sessionPanels.autoDictation&&owner!=null){
        val submit:(String)->Unit={spoken->
            if(sessionActive()&&spoken.isNotBlank()&&!busy){val hadDraft=input.isNotBlank();input=(input+if(hadDraft)" "+spoken else spoken).take(4000);if(!hadDraft)ownerDictationSubmission=input else notice="Dikte eklendi; önceki taslak korunuyor."}
        }
        if(ownerVoiceProtected)OwnerVerifiedDictation623Dialog(activity,owner.session,{sessionPanels.autoDictation=false},submit)
        else OwnerOfflineDictation648Dialog(activity,owner.session,{sessionPanels.autoDictation=false},submit)
    }
    transientPanels.reportTarget?.let { selected ->
        AlertDialog(
            onDismissRequest = { if (!busy) transientPanels.reportTarget = null },
            title = { Text("Bu yanıtı bildir?") },
            text = { Text("Yalnızca seçtiğin APEX yanıtının ilk 1.600 karakteri incelenmek üzere geliştiriciye gönderilir. Mesajların ve diğer sohbetlerin eklenmez.") },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                val id = selected.reportId ?: return@TextButton
                transientPanels.reportTarget = null
                request("Yanıt bildirilemedi. Bildirme süresi dolmuş olabilir.") {
                    PlayAccountApi.report(checkNotNull(session), id)
                    transientPanels.reported = transientPanels.reported + id
                    notice = "Yanıt bildirildi."
                }
            }) { Text("Bildir") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { transientPanels.reportTarget = null }) { Text("Vazgeç") } },
        )
    }
    if(settings)Apex619Settings(displayName,if(owner!=null)"Kişisel Google hesabı"else if(session?.review==true)"İnceleme hesabı"else "Google hesabı",(if(testPackageName(activity))"Test " else "")+BuildConfig.VERSION_CODE,{settings=false},{settings=false;onSessionEnd(true)},{settings=false;nicknameInput=nickname;managerInput=ownerManagerName;customize=true},{settings=false;configure=true},{openLegacy(true)},{openLegacy(false)},{settings=false;startUpdate()},{settings=false;openVoice()},onVoiceProfile=if(owner!=null){{settings=false;sessionPanels.ownerVoiceStudio=true}}else null,
        ownerTasksTitle="Görevler · $ownerManagerName yönetici",
        onOwnerTasks=if(owner!=null){{settings=false;ownerTaskScreen=true;ownerTaskRefresh++}}else null,
        onGithubWorkspace=if(owner!=null&&!temporary){{settings=false;sessionPanels.ownerRepositoryPicker=true}}else null,
        onPairDevice=onPairDevice?.let{callback->{settings=false;callback()}},
        onPairPlay=if(owner!=null&&!temporary&&testApprovalClient!=null){{settings=false;ownerPlayApproval=true}}else null)
    if(sessionPanels.ownerVoiceStudio&&owner!=null)OwnerVoiceStudio648Dialog(activity,owner.session,{sessionPanels.ownerVoiceStudio=false},{sessionPanels.ownerVoiceStudio=false;sessionPanels.ownerVoiceEnrollment=true})
    if(sessionPanels.ownerVoiceEnrollment&&owner!=null)OwnerVoiceEnrollment623Dialog(activity,owner.session,{sessionPanels.ownerVoiceEnrollment=false},{ownerVoiceFilterVersion++})
    if(transientPanels.legacySettings&&session!=null)PlaySettings(activity,session,{transientPanels.legacySettings=false},{transientPanels.legacySettings=false;configure=true},{onSessionEnd(true)},onAccountDeleted,transientPanels.settingsPrivacy)
    if(transientPanels.legacySettings&&owner!=null)OwnerWorkspaceSettings(displayName,{transientPanels.legacySettings=false},{transientPanels.legacySettings=false;configure=true},{onSessionEnd(true)},transientPanels.settingsPrivacy)
    if(temporaryInfo)AlertDialog(onDismissRequest={temporaryInfo=false},title={Text("Gizli oturum")},text={Text("Bu geçici sohbet normal geçmişe eklenmez. Önceki sohbet metinleri kullanılmaz, kapatıldığında bu cihazdaki geçici konuşma silinir. Model sağlayıcısı ve sunucu kendi veri işleme ve saklama kurallarını uygulayabilir; tamamen anonim değildir. Arka plan görevleri ve medya üretimi geçici oturumda kapalıdır.")},confirmButton={TextButton(onClick={temporaryInfo=false}){Text("Anladım")}})
    if(sessionPanels.realtimeOpen&&owner!=null&&!temporary)Realtime621Dialog(activity,owner.api,owner.session,{sessionPanels.realtimeOpen=false},{automatically->sessionPanels.realtimeOpen=false;sessionPanels.voiceAutoStart=automatically;sessionPanels.voiceOpen=true}){reply->
        if(sessionActive()){taskAccepted(reply,chatId);ownerTaskRefresh++}
    }
    if(sessionPanels.voiceOpen&&owner!=null)OwnerWhisperVoice677Dialog(activity,owner.api,owner.session,ownerVoiceProtected,{sessionPanels.voiceOpen=false;sessionPanels.voiceAutoStart=false}){turns->
        check(sessionActive());val spoken=turns.lastOrNull{it.role=="user"}?.text.orEmpty();check(spoken.isNotBlank());val routed=owner.api.ingress(owner.session,OwnerIngressRequest(spoken,"realtime","auto",turns.dropLast(1).map{OwnerIngressTurn(it.role,it.text)},temporary,freeOnly=true));if(routed.kind=="command"){taskAccepted(routed,chatId);ownerTaskRefresh++};routed.text
    }else if(sessionPanels.voiceOpen)Voice619Dialog(activity,{sessionPanels.voiceOpen=false;sessionPanels.voiceAutoStart=false},autoStart=sessionPanels.voiceAutoStart,showFreeLabel=owner!=null){turns->
        check(sessionActive());val free=providers.firstOrNull{it.configured&&(if(owner!=null)it.free else it.id=="groq")}?:error("Ücretsiz model yok")
        if(owner!=null){
            val spoken=turns.lastOrNull{it.role=="user"}?.text.orEmpty().take(4000)
            check(spoken.isNotBlank())
            val routed=owner.api.ingress(owner.session,OwnerIngressRequest(spoken,"realtime","auto",
                turns.dropLast(1).map{OwnerIngressTurn(it.role,it.text)},temporary,freeOnly=true))
            if(routed.kind=="command"){taskAccepted(routed,chatId);ownerTaskRefresh++}
            routed.text
        }
        else {var context=turns
            fun encoded():JSONArray { return JSONArray(context.map{JSONObject().put("role",it.role).put("content",it.text)}) }
            while(context.size>1&&encoded().toString().toByteArray(Charsets.UTF_8).size>8000)context=context.drop(minOf(2,context.size-1))
            PlayAccountApi.chat(checkNotNull(session),free.id,encoded()).text
        }
    }
    if(owner!=null)OwnerWakeKeeper(activity,owner.api,owner.session,sessionPanels.realtimeOpen||sessionPanels.voiceOpen||sessionPanels.autoDictation||sessionPanels.ownerVoiceStudio||sessionPanels.ownerVoiceEnrollment)
    ownerDispatches.firstOrNull{it.status=="approval"}?.let{pending->AlertDialog(
        onDismissRequest={closeLocalDispatch(pending,"Ücretli istek için onay verilmedi.")},title={Text("Ücretli model kullanımı")},
        text={Text(pending.approvalText)},
        confirmButton={TextButton(enabled=ownerSending==null,onClick={dispatchOwner(pending,true)}){Text("Bu isteği onayla")}},
        dismissButton={TextButton(onClick={closeLocalDispatch(pending,"Ücretli istek için onay verilmedi.")}){Text("Vazgeç")}})}
    if(sessionPanels.ownerExtensions&&owner!=null&&!temporary)OwnerExtensionsHost655(owner.api,owner.session,{sessionPanels.ownerExtensions=false},{sessionPanels.ownerExtensions=false;sessionPanels.ownerRepositoryPicker=true},
        repairLegacySession=if(repairGithubLegacy==null)null else suspend {
            // Do not migrate an identity with an in-flight local dispatch. Preserve all history and drafts.
            if(ownerSending!=null||ownerDispatches.any{it.status in setOf("queued","sending","approval")})null
            else if(!persistOwnerDispatches())null else repairGithubLegacy.invoke()
        },onRecovered=adoptGithubLegacy,
        chat=ExtensionChat671(chat.title.ifBlank{"APEX"},chat.turns.lastOrNull{it.role!="user"&&it.text.isNotBlank()}?.text,
            onPrompt={sessionPanels.ownerExtensions=false;input=it},onAntigravity={sessionPanels.ownerExtensions=false;openAntigravity()},
            onTurns={asked,said->sessionPanels.ownerExtensions=false;updateChat(chat.id,(chat.turns+MemberTurn("user",asked)+MemberTurn("assistant",said)).takeLast(SAVED_TURNS))}))
    if(sessionPanels.ownerRepositoryPicker&&owner!=null&&!temporary)OwnerRepositoryPicker(owner.api,owner.session,{sessionPanels.ownerRepositoryPicker=false}){target->
        ownerRepository=target;ownerTaskMode=target!=null;chosen="auto";sessionPanels.ownerRepositoryPicker=false
        if(target!=null)enterManagerPipeline()
    }
    if(owner!=null&&ownerTaskScreen)OwnerTasksDialog(activity,owner.api,owner.session,ownerTaskRows,ownerTaskNextCursor,ownerTasksLoading,ownerTaskError,
        {ownerTaskScreen=false},{ownerTaskRefresh++},ownerManagerName,{updated->ownerTaskRows=ownerTaskRows.map{if(it.id==updated.id)updated else it}.let{rows->if(rows.any{it.id==updated.id}||updated.status in setOf("completed","failed","cancelled"))rows else listOf(updated)+rows}})

    if(owner!=null)OwnerWorkspaceExtras(activity,owner.api,owner.session,ownerCreative,{ownerCreative=false},ownerMediaReady,ownerSocial,{ownerSocial=false})
    if(ownerAg!=null&&ownerAg.open&&!temporary)OwnerAntigravityScreen(ownerAg)
    if(transientPanels.chooseModel) PlayHomeModelPicker693(
        ownerMode=owner!=null, publicSession=session!=null, chosen=chosen, activeAvailable=active!=null,
        listedProviders=listedProviders, detail={provider->if(!provider.configured)"Kullanılamıyor · bağlantıyı kontrol et" else if(owner!=null)ownerModelJob(provider.id)?:provider.defaultModel else provider.defaultModel},
        temporary=temporary,onAuto={chosen="auto";ownerTaskMode=false;transientPanels.chooseModel=false},
        onProvider={provider->if(provider.configured){chosen=provider.id;ownerTaskMode=false;transientPanels.chooseModel=false}else{transientPanels.chooseModel=false;configure=true}},
        onDismiss={transientPanels.chooseModel=false},onTeam={transientPanels.chooseModel=false;enterManagerPipeline()},
        onAntigravity={transientPanels.chooseModel=false;openAntigravity()},onTools={transientPanels.chooseModel=false;attachmentTools=true},
        onConnections={transientPanels.chooseModel=false;configure=true})
    if(configure&&owner!=null)OwnerConnectionsScreen(owner.api,owner.session,{scope.launch{runCatching{refresh()}}},{configure=false})
    if(transientPanels.ownerTeam&&owner!=null&&!temporary)OwnerTeamScreen(owner.api,owner.session,{transientPanels.ownerTeam=false;configure=true},{transientPanels.ownerTeam=false;ownerTaskScreen=true;ownerTaskRefresh++},{transientPanels.ownerTeam=false})
    if(ownerPlayApproval&&owner!=null&&!temporary&&testApprovalClient!=null)TestPlayOwnerApprovalCandidateDialog(testApprovalClient){ownerPlayApproval=false}
    if(memberTeamInfo&&owner==null&&playOwnerClient!=null)PlayOwnerConnectCandidateDialog(playOwnerClient){memberTeamInfo=false}
    if(memberTeamInfo&&owner==null&&playOwnerClient==null) AlertDialog(onDismissRequest={memberTeamInfo=false},title={Text("Ekibim")},
        text={Text(if(session?.ownerLinkEligible==true)"Bu Play oturumu uygulamanın doğrulanmış sahibine ait. Özel Test çalışma alanı bağlantısı henüz etkin değil." else "Özel ekip ve görev çalışma alanı, güvenli biçimde eşleştirilmiş APEX Test hesabında kullanılabilir. Play hesabının sohbetleri ve ayarları ayrıdır. Bu sürümde Play bağlantısı etkin değil.")},
        confirmButton={TextButton(onClick={memberTeamInfo=false}){Text("Kapat")}})
    if(memberWakeInfo&&owner==null) AlertDialog(onDismissRequest={memberWakeInfo=false},title={Text("Hey APEX")},
        text={Text("Bu oturumda arka planda sesle uyandırma yetkisi yok. APEX içindeki sesli sohbeti kullanabilirsin.")},
        confirmButton={TextButton(onClick={memberWakeInfo=false;openVoice()}){Text("Sesli sohbet")}},dismissButton={TextButton(onClick={memberWakeInfo=false}){Text("Kapat")}})
    if (configure&&owner==null) AlertDialog(onDismissRequest = { configure = false }, title = { Text("Yapay zekâ bağlantıları") },
        text = { Column(Modifier.heightIn(max = 470.dp).verticalScroll(rememberScrollState())) {
            Text(if(owner!=null)"Kişisel hesabına bağlı modeller. Hazır olmayan sağlayıcıya istek gönderilmez." else "Groq ile ücretsiz sohbet edebilirsin. Abonelik veya API anahtarı gerekmez. Kullanım sınırlıdır.")
            if(owner!=null)Text("Ücretli istekler yalnız açık onayla gönderilir.",color=TextMuted,modifier=Modifier.padding(vertical=8.dp))
            if (providers.isEmpty()) TextButton(enabled = !busy, onClick = { request("Sağlayıcılar alınamadı.") { refresh() } }) { Text("Yenile") }
            listedProviders.forEach{provider->Apex619ModelCard(provider.label,provider.defaultModel.ifBlank{"Bağlantı gerekli"},chosen==provider.id,provider.configured){if(provider.configured){chosen=provider.id;ownerTaskMode=false;configure=false}};Spacer(Modifier.height(8.dp))}
            if(owner==null){
                Text("Uzman akışı",fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=12.dp))
                Text("Kimi K3.1 Pro yönetim · Amazon Ergo kodlama · DeepSeek V4.1 test · Muse araştırma · Claude Opus 5.6 zorlu işler · Nano Banana 3 görsel · Tripo H3.5 3B",fontSize=12.sp,color=TextMuted)
                Text("Bu Play hesabında uzman sağlayıcıları henüz bağlı değil. Hazır olmayan modellere istek veya ücret gönderilmez.",fontSize=12.sp,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(vertical=6.dp))
                TextButton(onClick={configure=false;attachmentTools=true},modifier=Modifier.fillMaxWidth()){Text("Diğer araçlar")}
            }
            notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton(onClick = { configure = false }) { Text("Kapat") } })
}



@Composable
private fun PlayHomeModelPicker693(ownerMode:Boolean,publicSession:Boolean,chosen:String?,activeAvailable:Boolean,
    listedProviders:List<PlayProvider>,detail:(PlayProvider)->String,temporary:Boolean,onAuto:()->Unit,
    onProvider:(PlayProvider)->Unit,onDismiss:()->Unit,onTeam:()->Unit,onAntigravity:()->Unit,onTools:()->Unit,onConnections:()->Unit) {
    AlertDialog(onDismissRequest=onDismiss,modifier=Modifier.fillMaxWidth(.92f),
        properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false),
        title={Text("Model seç",fontWeight=FontWeight.SemiBold,fontSize=21.sp)},text={
        Column { Column(Modifier.weight(1f,fill=false).heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Apex619ModelCard("Otomatik",if(ownerMode)"Önce ücretsiz · ChatGPT yalnız kota dolunca" else "APEX uygun modeli seçer",chosen=="auto",activeAvailable,onAuto)
            listedProviders.forEach{provider->
                HorizontalDivider(color=Color.White.copy(alpha=.07f),thickness=.5.dp)
                Apex619ModelCard(provider.label,detail(provider),chosen==provider.id,provider.configured){onProvider(provider)}
            }
        }
        HorizontalDivider(color=Color.White.copy(alpha=.14f),modifier=Modifier.padding(top=8.dp,bottom=2.dp))
        if(ownerMode)OwnerModelActions674(teamEnabled=!temporary,onTeam=onTeam,onAntigravity=onAntigravity,onTools=onTools,onConnections=onConnections)
        else {
            if(publicSession)TextButton(onClick=onConnections,modifier=Modifier.fillMaxWidth()){Text("Uzman akışı · hazırlık durumu")}
            TextButton(onClick=onTools,modifier=Modifier.fillMaxWidth()){Text("Diğer araçlar")}
            TextButton(onClick=onConnections,modifier=Modifier.fillMaxWidth().height(38.dp)){Text("Sağlayıcıları yönet",fontSize=12.sp)}
        }
        }
    },confirmButton={TextButton(onClick=onDismiss,modifier=Modifier.heightIn(min=48.dp)){Text("Kapat")}})
}
