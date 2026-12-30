package com.apex.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

internal const val GITHUB_DEVICE_URI_655="https://github.com/login/device"
internal const val GITHUB_WEB_CALLBACK_662="https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/github/oauth/callback"
internal data class GithubWebFlow662(val uri:Uri,val expires:Long)
internal fun parseGithubWebFlow662(r:JSONObject,now:Long=System.currentTimeMillis()):GithubWebFlow662 {
    require(r.getString("status")=="authorization_pending")
    val u=Uri.parse(r.getString("url"));val expires=r.getLong("expiresAt")
    require(u.scheme=="https"&&u.host=="github.com"&&u.path=="/login/oauth/authorize"&&u.port in setOf(-1,443)&&u.userInfo.isNullOrEmpty()&&u.fragment==null)
    val names=setOf("client_id","redirect_uri","state","code_challenge","code_challenge_method","login","allow_signup")
    require(u.queryParameterNames==names&&names.all{u.getQueryParameters(it).size==1})
    require(u.getQueryParameter("redirect_uri")==GITHUB_WEB_CALLBACK_662&&u.getQueryParameter("login")=="FatihKoc81"&&u.getQueryParameter("allow_signup")=="false"&&u.getQueryParameter("code_challenge_method")=="S256")
    require(u.getQueryParameter("client_id").orEmpty().matches(Regex("[A-Za-z0-9_-]{8,128}"))&&listOf("state","code_challenge").all{u.getQueryParameter(it).orEmpty().matches(Regex("[A-Za-z0-9_-]{43}"))})
    require(expires in now+1..now+301_000L);return GithubWebFlow662(u,expires)
}
internal data class GithubDeviceFlow655(val kind:String,val id:String,val code:String,val expires:Long,val next:Long)
internal typealias ExtensionRequest655=suspend (String,String,JSONObject?)->JSONObject
/** A locally paired replacement only; never transfers a credential outside the APK. */
internal data class GithubRecoveredRequest663(val session:OwnerTestSession,val request:ExtensionRequest655)
internal fun githubLegacyRepairEligible663(session:OwnerTestSession,error:Throwable)=session.deviceId==null&&error is OwnerHttpError&&error.status==409&&error.code=="github_device_consent_required"

internal fun parseGithubDeviceFlow655(kind:String,r:JSONObject,now:Long=System.currentTimeMillis()):GithubDeviceFlow655 {
    require(kind in setOf("catalog","writer")&&r.getString("status")=="authorization_pending"&&r.getString("verificationUri")==GITHUB_DEVICE_URI_655)
    val code=r.getString("userCode");val id=r.getString("flowId");val expires=r.getLong("expiresAt");val next=r.getLong("nextPollAt")
    require(code.matches(Regex("[A-Z0-9]{4}-[A-Z0-9]{4}"))&&id.matches(Regex("[A-Za-z0-9_-]{32}"))&&expires>now&&expires<=now+901_000L&&next>=now-120_000L&&next<=now+180_000L)
    return GithubDeviceFlow655(kind,id,code,expires,next)
}
internal fun githubVerified655(status:JSONObject,kind:String):Boolean{
    val s=status.optJSONObject(kind)?:return false
    return s.optBoolean("available")&&s.optBoolean("connected")&&!s.optBoolean("checkFailed")&&!s.optBoolean("requiresReauthorization")
}
internal fun githubDeviceIntent655(flow:GithubDeviceFlow655):Intent {
    require(flow.code.matches(Regex("[A-Z0-9]{4}-[A-Z0-9]{4}"))&&System.currentTimeMillis()<flow.expires)
    return Intent(Intent.ACTION_VIEW,Uri.parse(GITHUB_DEVICE_URI_655))
}
internal fun openGithubDevice655(c:Context,flow:GithubDeviceFlow655){
    val intent=githubDeviceIntent655(flow)
    val cm=c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("GitHub cihaz kodu",flow.code))
    c.startActivity(intent)
}
private fun clearGithubCode655(c:Context,code:String){
    runCatching{
        val cm=c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        if(android.os.Build.VERSION.SDK_INT>=28&&cm.primaryClipDescription?.label=="GitHub cihaz kodu"&&cm.primaryClip?.getItemAt(0)?.text?.toString()==code)cm.clearPrimaryClip()
    }
}
/** A dedicated consent route. Never lists repositories, never opens the workspace. */
@Composable internal fun OwnerGithubConsent655Dialog(session:OwnerTestSession,request:ExtensionRequest655,onClose:()->Unit,openOfficial:((GithubDeviceFlow655)->Unit)?=null,openWebOfficial:((Uri)->Unit)?=null,repairLegacySession:(suspend ()->GithubRecoveredRequest663?)?=null,onRecovered:(suspend (OwnerTestSession,String)->Unit)?=null){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var state by remember(session.identityKey){mutableStateOf<JSONObject?>(null)}
    var flow by remember(session.identityKey){mutableStateOf<GithubDeviceFlow655?>(null)}
    var web by remember(session.identityKey){mutableStateOf<GithubWebFlow662?>(null)}
    var webAwaiting by remember(session.identityKey){mutableStateOf(false)}
    var verified by remember(session.identityKey){mutableStateOf(false)}
    var busy by remember(session.identityKey){mutableStateOf(true)}
    var notice by remember(session.identityKey){mutableStateOf("Resmî GitHub yetkilendirmesi hazırlanıyor…")}
    var writerApproval by remember(session.identityKey){mutableStateOf(false)}
    var pollEnabled by remember(session.identityKey){mutableStateOf(true)}
    var activeRequest by remember(session.identityKey){mutableStateOf(request)}
    var repairAttempted by remember(session.identityKey){mutableStateOf(false)}
    var stage by remember(session.identityKey){mutableStateOf("GitHub izin durumu")}
    fun browser(f:GithubDeviceFlow655){
        if(openOfficial!=null)openOfficial(f)else openGithubDevice655(context,f)
    }
    fun openWeb(f:GithubWebFlow662){
        require(System.currentTimeMillis()<f.expires)
        if(openWebOfficial!=null)openWebOfficial(f.uri) else openConsent671(context,f.uri)
    }
    suspend fun status():JSONObject{
        stage="GitHub izin durumu"
        return try{activeRequest("GET","/owner-test/github/device/status",null).also{state=it}}
        catch(e:CancellationException){throw e}catch(e:Exception){state=null;verified=false;throw e}
    }
    suspend fun begin(kind:String){
        stage="GitHub resmî cihaz izni"
        val r=activeRequest("POST","/owner-test/github/device/$kind/begin",JSONObject().put("approved",true))
        val f=parseGithubDeviceFlow655(kind,r)
        flow=f;pollEnabled=true;verified=false
        notice="Doğrudan bağlantı henüz açık değil. GitHub'ın resmî cihaz kodunu kullan; izin otomatik doğrulanacak."
        try{browser(f)}catch(_:Exception){notice="Resmî tarayıcı açılamadı. Kodu kopyalayıp tekrar açabilirsin."}
    }
    suspend fun beginWeb(){
        stage="GitHub resmî giriş izni"
        var recovered:GithubRecoveredRequest663?=null
        try {
            val r=try{activeRequest("POST","/owner-test/github/oauth/catalog/begin",JSONObject().put("approved",true))}
            catch(e:OwnerHttpError){
                if(repairAttempted||!githubLegacyRepairEligible663(session,e)||repairLegacySession==null||onRecovered==null)throw e
                repairAttempted=true;notice="Mevcut Test cihazı güvenli biçimde yeniden doğrulanıyor…"
                val fresh=repairLegacySession()?:throw e
                recovered=fresh;activeRequest=fresh.request
                val cat=status().optJSONObject("catalog")
                require(cat?.optBoolean("available")==true&&cat.optBoolean("directAvailable")&&!cat.optBoolean("checkFailed")&&!cat.optBoolean("authorizationPending"))
                stage="GitHub resmî giriş izni";activeRequest("POST","/owner-test/github/oauth/catalog/begin",JSONObject().put("approved",true))
            }
            val f=parseGithubWebFlow662(r);web=f;webAwaiting=true;verified=false;notice="GitHub hesabında resmî izni onayla. APEX şifre veya cihaz kodu istemez."
            try{openWeb(f)}catch(_:Exception){notice="Resmî GitHub sayfası açılamadı. Tekrar açabilirsin."}
        } catch(e:CancellationException){throw e}
        catch(e:Exception){notice="GitHub resmî izin başlangıcı: "+ownerConnectorFailureText(e);throw e}
        finally {
            // A successfully installed replacement is adopted exactly once even if the bounded retry fails.
            recovered?.let{onRecovered?.invoke(it.session,notice)}
        }
    }
    suspend fun pollWeb(){
        val f=web
        val actual=status();val cat=actual.optJSONObject("catalog")
        if(githubVerified655(actual,"catalog")){web=null;webAwaiting=false;verified=true;notice=if(githubVerified655(actual,"writer"))"GitHub depo bilgisi ve seçili kaynak yetkileri doğrulandı. Eklentilere dön; depoları yalnız Yönet ile aç." else "GitHub depo bilgisi izni doğrulandı. Eklentilere dön; depoları yalnız Yönet ile aç.";return}
        if((f!=null&&System.currentTimeMillis()>=f.expires)||cat?.optBoolean("requiresReauthorization")==true||cat?.optBoolean("authorizationPending")!=true){web=null;webAwaiting=false;notice="GitHub izni tamamlanmadı. Yeni resmî izin ekranını açabilirsin.";return}
        notice="GitHub resmî izin onayı bekleniyor."
    }
    suspend fun verifyAfter(kind:String):Boolean{
        val actual=status()
        return githubVerified655(actual,kind)
    }
    suspend fun prepare(auto:Boolean){
        // Re-evaluate from the fresh response, never retain a previous verification across a failed or changed readback.
        verified=false
        val actual=status()
        val cat=actual.optJSONObject("catalog")
        val writer=actual.optJSONObject("writer")
        if(githubVerified655(actual,"catalog")){
            verified=true
            notice=when{
                githubVerified655(actual,"writer")->"GitHub depo bilgisi ve seçili kaynak yetkileri doğrulandı. Eklentilere dön; depoları yalnız Yönet ile aç."
                writer?.optBoolean("available")==true&&!writer.optBoolean("checkFailed")->"GitHub depo bilgisi izni doğrulandı. Yazma yetkisi ayrı; mevcut depo iznini silmeden seçili depolar için izin isteyebilirsin."
                else->"GitHub depo metadata yetkisi doğrulandı. Yazma yetkisi doğrulanmadı. Eklentilere dön; depoları yalnız Yönet ile aç."
            }
        }else if(cat?.optBoolean("available")==true&&!cat.optBoolean("checkFailed")){
            if(cat.optBoolean("directAvailable")){
                if(cat.optBoolean("authorizationPending")){webAwaiting=true;notice="Önceki resmî GitHub izni bekleniyor. İzni kontrol et; mevcut izin süresi dolunca yeniden bağlanabilirsin."}
                else if(auto)beginWeb() else notice="GitHub hesabınla resmî giriş yap."
            }else if(auto)begin("catalog")else notice="Doğrudan giriş henüz hazır değil; güvenli GitHub cihaz iznini kullanabilirsin."
        }else if(githubVerified655(actual,"writer")){
            verified=true;notice="Yalnız seçili kaynak depoları için GitHub yetkisi doğrulandı. Tüm depo kataloğu bağlı değil."
        }else if(writer?.optBoolean("available")==true&&!writer.optBoolean("checkFailed")){
            notice="Tüm depoların bağlantısı henüz hazır değil. İstersen yalnız seçili depolar için ayrı GitHub izni verebilirsin."
        }else{
            notice=if(cat?.optBoolean("checkFailed")==true||writer?.optBoolean("checkFailed")==true)"GitHub bağlantısı doğrulanamadı. Yenile ve tekrar dene." else "GitHub bağlantısı henüz hazır değil. Kurulum tamamlanınca resmî izin ekranı açılır. Hesabın bağlı değil."
        }
    }
    fun action(block:suspend ()->Unit){
        if(busy)return
        busy=true
        scope.launch{try{block()}catch(e:CancellationException){throw e}catch(e:Exception){notice=stage+": "+ownerConnectorFailureText(e)}finally{busy=false}}
    }
    LaunchedEffect(session.identityKey){
        try{prepare(true)}catch(e:CancellationException){throw e}catch(e:Exception){notice=stage+": "+ownerConnectorFailureText(e)}finally{busy=false}
    }
    suspend fun poll(){
        val f=flow?:return
        if(System.currentTimeMillis()>=f.expires){flow=null;pollEnabled=false;notice="GitHub cihaz kodunun süresi doldu. Yeni izin isteği oluştur.";return}
        if(System.currentTimeMillis()<f.next){notice="GitHub izin onayı bekleniyor.";return}
        val r=activeRequest("POST","/owner-test/github/device/${f.kind}/poll",JSONObject().put("flowId",f.id))
        when(r.optString("status")){
            "authorization_pending"->{val now=System.currentTimeMillis();val next=r.getLong("nextPollAt");require(next in now-120_000L..now+180_000L);flow=f.copy(next=maxOf(next,now+1000L));notice="GitHub izin onayı bekleniyor."}
            "connected"->{
                flow=null;pollEnabled=false;clearGithubCode655(context,f.code)
                verified=verifyAfter(f.kind)
                notice=if(verified)"GitHub yetkisi doğrulandı. Eklentilere dön; depoları yalnız Yönet ile aç." else "GitHub yanıt verdi ancak güncel yetki doğrulanamadı. Yenile'ye dokun."
            }
            else->throw IllegalStateException("github_status_invalid")
        }
    }
    LaunchedEffect(flow?.id,pollEnabled){
        while(flow!=null&&pollEnabled){
            val f=flow?:break
            delay((minOf(f.next,f.expires)-System.currentTimeMillis()).coerceIn(1000L,30000L))
            if(busy)continue
            busy=true
            try{poll()}catch(e:CancellationException){throw e}catch(e:Exception){
                notice=stage+": "+ownerConnectorFailureText(e);pollEnabled=false
                if(e is OwnerHttpError&&e.code in setOf("github_device_expired","github_device_authorization_rejected","github_device_uncertain_reauthorize")){clearGithubCode655(context,f.code);flow=null}
            }finally{busy=false}
        }
    }
    LaunchedEffect(webAwaiting){
        while(webAwaiting){delay(3500);if(busy)continue;busy=true;try{pollWeb()}catch(e:CancellationException){throw e}catch(e:Exception){notice=stage+": "+ownerConnectorFailureText(e);if(web!=null&&System.currentTimeMillis()>=(web?.expires?:Long.MAX_VALUE)){web=null;webAwaiting=false}}finally{busy=false}}
    }
    AlertDialog(onDismissRequest={if(!busy)onClose()},title={Text("GitHub'a bağlan")},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text(notice)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        flow?.let{f->
            Text("Cihaz kodu: "+f.code,style=MaterialTheme.typography.titleLarge)
            Text("Bu tek kullanımlık kod sadece github.com/login/device adresine girilir. APEX şifre veya token istemez.",style=MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled=!busy&&System.currentTimeMillis()<f.expires,onClick={try{browser(f)}catch(_:Exception){notice="Resmî tarayıcı açılamadı."}},modifier=Modifier.fillMaxWidth()){Text("Resmî GitHub ekranını aç")}
            TextButton(enabled=!busy,onClick={action{pollEnabled=true;poll()}}){Text("İzni kontrol et")}
        }
        web?.let{f->
            Text("GitHub hesabında resmî yetkilendirme yap. APEX anahtar, şifre veya cihaz kodu istemez.",style=MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled=!busy&&System.currentTimeMillis()<f.expires,onClick={try{openWeb(f)}catch(_:Exception){notice="Resmî tarayıcı açılamadı."}},modifier=Modifier.fillMaxWidth()){Text("GitHub girişini tekrar aç")}
            TextButton(enabled=!busy,onClick={action{pollWeb()}}){Text("İzni kontrol et")}
        }
        if(flow==null&&web==null){
            val actual=state?:JSONObject();val cat=actual.optJSONObject("catalog");val wr=actual.optJSONObject("writer")
            val catalogVerified=githubVerified655(actual,"catalog")
            val writerEligible=wr?.optBoolean("available")==true&&!wr.optBoolean("checkFailed")&&!githubVerified655(actual,"writer")
            // If the catalog already works, its successful verification does not hide the distinct writer approval.
            // Do not request writer automatically, on opening, or on a status read. The existing confirmation is mandatory.
            if(webAwaiting){TextButton(enabled=!busy,onClick={action{pollWeb()}}){Text("İzni kontrol et")}}
            else if(!verified&&cat?.optBoolean("available")==true&&!cat.optBoolean("checkFailed")){
                OutlinedButton(enabled=!busy,onClick={action{prepare(true)}},modifier=Modifier.fillMaxWidth()){Text(if(cat.optBoolean("directAvailable"))"GitHub hesabınla giriş yap" else "GitHub cihaz koduyla bağlan")}
            }else if(writerEligible&&(catalogVerified||!verified)){
                OutlinedButton(enabled=!busy,onClick={writerApproval=true},modifier=Modifier.fillMaxWidth()){Text("Seçili depolar için ayrı izin")}
            }
            if(!verified||catalogVerified&&!githubVerified655(actual,"writer"))TextButton(enabled=!busy,onClick={action{prepare(false)}}){Text("Yenile")}
        }
    }},confirmButton={TextButton(enabled=!busy,onClick=onClose){Text(if(verified)"Eklentilere dön" else "Kapat")}})
    if(writerApproval)AlertDialog(onDismissRequest={writerApproval=false},title={Text("GitHub kaynak erişimi")},text={Text("Bu izin yalnız önceden seçilmiş normal kaynak depolarında ayrı aday dalında kod ve taslak görev işlemlerini yapmaya izin verir. Tüm depo kataloğu, imza depoları, ana dal, Play ve güvenlik ayarları değişmez. Resmî GitHub ekranında onaylayabilirsin.")},confirmButton={TextButton(onClick={writerApproval=false;action{begin("writer")}}){Text("Resmî izin ekranını aç")}},dismissButton={TextButton(onClick={writerApproval=false}){Text("Vazgeç")}})
}

@Composable internal fun OwnerExtensionsHost655(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onOpenWorkspace:()->Unit,fixtureRequest:ExtensionRequest655?=null,fixtureGithubOpen:((GithubDeviceFlow655)->Unit)?=null,fixtureExternalOpen:((Uri)->Unit)?=null,fixtureMotion:((Int,Int,Int)->Unit)?=null,repairLegacySession:(suspend ()->OwnerTestSession?)?=null,onRecovered:(suspend (OwnerTestSession,String)->Unit)?=null,chat:ExtensionChat671=ExtensionChat671()){
    var github by remember(session.identityKey){mutableStateOf(false)}
    val request:ExtensionRequest655=fixtureRequest?:{method,path,body->api.call(method,path,session,body)}
    if(github)OwnerGithubConsent655Dialog(session,request,{github=false},fixtureGithubOpen,fixtureExternalOpen,
        repairLegacySession=if(repairLegacySession==null)null else suspend { repairLegacySession.invoke()?.let{fresh->GithubRecoveredRequest663(fresh){method,path,body->api.call(method,path,fresh,body)}} },
        onRecovered=onRecovered)
    else OwnerExtensionsDialog671(api,session,onClose,{direct->if(direct)github=true else onOpenWorkspace()},request,chat,fixtureExternalOpen,fixtureMotion)
}

