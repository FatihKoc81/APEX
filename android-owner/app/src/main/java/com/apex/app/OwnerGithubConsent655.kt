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
internal data class GithubDeviceFlow655(val kind:String,val id:String,val code:String,val expires:Long,val next:Long)
internal typealias ExtensionRequest655=suspend (String,String,JSONObject?)->JSONObject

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
@Composable internal fun OwnerGithubConsent655Dialog(session:OwnerTestSession,request:ExtensionRequest655,onClose:()->Unit,openOfficial:((GithubDeviceFlow655)->Unit)?=null){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var state by remember(session.identityKey){mutableStateOf<JSONObject?>(null)}
    var flow by remember(session.identityKey){mutableStateOf<GithubDeviceFlow655?>(null)}
    var verified by remember(session.identityKey){mutableStateOf(false)}
    var busy by remember(session.identityKey){mutableStateOf(true)}
    var notice by remember(session.identityKey){mutableStateOf("Resmî GitHub yetkilendirmesi hazırlanıyor…")}
    var writerApproval by remember(session.identityKey){mutableStateOf(false)}
    var pollEnabled by remember(session.identityKey){mutableStateOf(true)}
    fun browser(f:GithubDeviceFlow655){
        if(openOfficial!=null)openOfficial(f)else openGithubDevice655(context,f)
    }
    suspend fun status():JSONObject=request("GET","/owner-test/github/device/status",null).also{state=it}
    suspend fun begin(kind:String){
        val r=request("POST","/owner-test/github/device/$kind/begin",JSONObject().put("approved",true))
        val f=parseGithubDeviceFlow655(kind,r)
        flow=f;pollEnabled=true;verified=false
        notice="GitHub'ın resmî ekranında cihaz kodunu yapıştırıp izin ver. İzin otomatik doğrulanacak."
        try{browser(f)}catch(_:Exception){notice="Resmî tarayıcı açılamadı. Kodu kopyalayıp tekrar açabilirsin."}
    }
    suspend fun verifyAfter(kind:String):Boolean{
        val actual=status()
        return githubVerified655(actual,kind)
    }
    suspend fun prepare(auto:Boolean){
        val actual=status()
        val cat=actual.optJSONObject("catalog")
        val writer=actual.optJSONObject("writer")
        if(githubVerified655(actual,"catalog")){
            verified=true;notice="GitHub depo metadata yetkisi doğrulandı. Eklentilere dön; depoları yalnız Yönet ile aç."
        }else if(cat?.optBoolean("available")==true&&!cat.optBoolean("checkFailed")){
            if(auto)begin("catalog")else notice="GitHub resmî cihaz izni bekliyor. İzin ekranını aç."
        }else if(githubVerified655(actual,"writer")){
            verified=true;notice="Yalnız seçili kaynak depoları için GitHub yetkisi doğrulandı. Tüm depo kataloğu bağlı değil."
        }else if(writer?.optBoolean("available")==true&&!writer.optBoolean("checkFailed")){
            notice="Tüm depo metadata bağlantısı bu sunucuda hazır değil. Seçili normal kaynak depoları için ayrı GitHub yazma izni kurulabilir."
        }else{
            notice=if(cat?.optBoolean("checkFailed")==true||writer?.optBoolean("checkFailed")==true)"GitHub bağlantısı doğrulanamadı. Yenile ve tekrar dene." else "GitHub App sunucu kurulumu eksik. Geçerli resmî izin isteği oluşturulamadı; bağlı sayılmaz."
        }
    }
    fun action(block:suspend ()->Unit){
        if(busy)return
        busy=true
        scope.launch{try{block()}catch(e:CancellationException){throw e}catch(e:Exception){notice=ownerConnectorFailureText(e)}finally{busy=false}}
    }
    LaunchedEffect(session.identityKey){
        try{prepare(true)}catch(e:CancellationException){throw e}catch(e:Exception){notice=ownerConnectorFailureText(e)}finally{busy=false}
    }
    suspend fun poll(){
        val f=flow?:return
        if(System.currentTimeMillis()>=f.expires){flow=null;pollEnabled=false;notice="GitHub cihaz kodunun süresi doldu. Yeni izin isteği oluştur.";return}
        if(System.currentTimeMillis()<f.next){notice="GitHub izin onayı bekleniyor.";return}
        val r=request("POST","/owner-test/github/device/${f.kind}/poll",JSONObject().put("flowId",f.id))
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
                notice=ownerConnectorFailureText(e);pollEnabled=false
                if(e is OwnerHttpError&&e.code in setOf("github_device_expired","github_device_authorization_rejected","github_device_uncertain_reauthorize")){clearGithubCode655(context,f.code);flow=null}
            }finally{busy=false}
        }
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
        if(flow==null&&!verified){
            val cat=state?.optJSONObject("catalog");val wr=state?.optJSONObject("writer")
            if(cat?.optBoolean("available")==true&&!cat.optBoolean("checkFailed")){
                OutlinedButton(enabled=!busy,onClick={action{prepare(true)}},modifier=Modifier.fillMaxWidth()){Text("Resmî GitHub ekranını aç")}
            }else if(wr?.optBoolean("available")==true&&!wr.optBoolean("checkFailed")&&!githubVerified655(state?:JSONObject(),"writer")){
                OutlinedButton(enabled=!busy,onClick={writerApproval=true},modifier=Modifier.fillMaxWidth()){Text("Seçili depolar için ayrı izin")}
            }
            TextButton(enabled=!busy,onClick={action{prepare(false)}}){Text("Yenile")}
        }
    }},confirmButton={TextButton(enabled=!busy,onClick=onClose){Text(if(verified)"Eklentilere dön" else "Kapat")}})
    if(writerApproval)AlertDialog(onDismissRequest={writerApproval=false},title={Text("GitHub kaynak erişimi")},text={Text("Bu izin yalnız önceden seçilmiş normal kaynak depolarında ayrı aday dalında kod ve taslak görev işlemlerini yapmaya izin verir. Tüm depo kataloğu, imza depoları, ana dal, Play ve güvenlik ayarları değişmez. Resmî GitHub ekranında onaylayabilirsin.")},confirmButton={TextButton(onClick={writerApproval=false;action{begin("writer")}}){Text("Resmî izin ekranını aç")}},dismissButton={TextButton(onClick={writerApproval=false}){Text("Vazgeç")}})
}

@Composable internal fun OwnerExtensionsHost655(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onOpenWorkspace:()->Unit,fixtureRequest:ExtensionRequest655?=null,fixtureGithubOpen:((GithubDeviceFlow655)->Unit)?=null,fixtureExternalOpen:((Uri)->Unit)?=null,fixtureMotion:((Int,Int,Int)->Unit)?=null){
    var github by remember(session.identityKey){mutableStateOf(false)}
    val request:ExtensionRequest655=fixtureRequest?:{method,path,body->api.call(method,path,session,body)}
    if(github)OwnerGithubConsent655Dialog(session,request,{github=false},fixtureGithubOpen)
    else OwnerExtensionsDialog(api,session,onClose,{direct->if(direct)github=true else onOpenWorkspace()},request,fixtureExternalOpen,fixtureMotion)
}

