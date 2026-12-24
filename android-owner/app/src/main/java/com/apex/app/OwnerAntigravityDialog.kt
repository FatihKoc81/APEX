package com.apex.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

// Separate managed-agent surface. Never routes through ordinary chat/provider fallback.
internal const val OWNER_AG_ROOT="/owner-test/antigravity"
internal data class OwnerAgStatus(val available:Boolean,val reason:String,val remainingToday:Int)
internal data class OwnerAgJob(val id:String,val state:String,val result:String,val tokens:Long?,val cancelRequested:Boolean,val error:String?)

internal fun ownerAgJobPath(id:String):String{
    require(id.matches(Regex("ag_[A-Za-z0-9_-]{32}")))
    return "$OWNER_AG_ROOT/jobs/$id"
}
internal fun ownerAgStatus(j:JSONObject):OwnerAgStatus{
    require(j.getString("provider")=="antigravity"&&j.getBoolean("freeOnly"))
    require(j.getString("agent")=="antigravity-preview-09-2026"&&j.getString("model")=="gemini-4-hydrogen")
    return OwnerAgStatus(j.getBoolean("available"),j.getString("reason"),j.getInt("remainingToday").coerceIn(0,2))
}
internal fun ownerAgJob(j:JSONObject):OwnerAgJob{
    val id=j.getString("id");ownerAgJobPath(id)
    require(j.getString("provider")=="antigravity")
    val state=j.getString("state")
    require(state in setOf("starting","unknown_start","in_progress","requires_action","requires_continuation","completed","failed","cancelled","incomplete"))
    return OwnerAgJob(id,state,j.optString("result").take(3000),if(j.isNull("totalTokens"))null else j.optLong("totalTokens").takeIf{it>=0},j.optBoolean("cancelRequested"),if(j.isNull("error"))null else j.optString("error").take(80))
}
internal fun ownerAgRequest(prompt:String,id:String,consent:Boolean):JSONObject{
    require(prompt.isNotBlank()&&prompt.length<=3000&&id.matches(Regex("[A-Za-z0-9_-]{16,90}"))&&consent)
    return JSONObject().put("provider","antigravity").put("prompt",prompt).put("requestId",id).put("acknowledgeGoogleStorage",true)
}
internal suspend fun OwnerTestApi.agStatus(session:OwnerTestSession)=ownerAgStatus(call("GET","$OWNER_AG_ROOT/status",session))
internal suspend fun OwnerTestApi.agJobs(session:OwnerTestSession):List<OwnerAgJob>{
    val a=call("GET","$OWNER_AG_ROOT/jobs",session).getJSONArray("jobs")
    require(a.length()<=10)
    return (0 until a.length()).map{ownerAgJob(a.getJSONObject(it))}
}
internal suspend fun OwnerTestApi.agStart(session:OwnerTestSession,prompt:String,id:String,consent:Boolean)=ownerAgJob(call("POST","$OWNER_AG_ROOT/jobs",session,ownerAgRequest(prompt,id,consent)))
internal suspend fun OwnerTestApi.agDetail(session:OwnerTestSession,id:String)=ownerAgJob(call("GET",ownerAgJobPath(id),session)).also{require(it.id==id)}
internal suspend fun OwnerTestApi.agCancel(session:OwnerTestSession,id:String)=ownerAgJob(call("POST",ownerAgJobPath(id)+"/cancel",session,JSONObject())).also{require(it.id==id)}
private fun agState(j:OwnerAgJob)=when(j.state){
    "starting"->"Başlangıç bekleniyor"
    "unknown_start"->"Başlatma doğrulanamadı; otomatik tekrar yok"
    "in_progress"->if(j.cancelRequested)"Durdurma istendi; Google onayı bekleniyor" else "Çalışıyor"
    "requires_action","requires_continuation"->"Ajan ek işlem istiyor; otomatik yürütülmedi"
    "completed"->"Tamamlandı"
    "cancelled"->"Google durdurmayı doğruladı"
    "incomplete"->"Token sınırı; sonuç eksik"
    else->"Başarısız"
}
private fun agError(e:Throwable):String=if(e is OwnerHttpError)when(e.code){
    "owner_auth_required"->"Kişisel oturum sona erdi."
    "antigravity_free_not_verified"->"Ücretsiz proje doğrulanmadı; istek gönderilmedi."
    "antigravity_privacy_required"->"Google veri işleme uyarısını onaylayın."
    "antigravity_sensitive_or_external_task"->"Özel veri/anahtar ya da dış işlem bu bağlantıda kullanılamaz."
    "antigravity_active_job"->"Önceki görev çalışıyor veya sonucu doğrulanmadı."
    "antigravity_quota"->"Ücretsiz kota doldu. Ücretli modele geçilmedi."
    "antigravity_request_conflict"->"Önceki gönderimin durumunu yenileyin."
    else->if(e.status==404)"Antigravity bağlantısı henüz bu sunucuda yok." else "Bağlantı doğrulanamadı; otomatik tekrar yapılmadı."
}else "Bağlantı doğrulanamadı; otomatik tekrar yapılmadı."

@Composable
internal fun OwnerAntigravityDialog(api:OwnerTestApi,session:OwnerTestSession,onDismiss:()->Unit,onAuthError:()->Unit){
    val scope=rememberCoroutineScope()
    var status by remember{mutableStateOf<OwnerAgStatus?>(null)}
    var jobs by remember{mutableStateOf<List<OwnerAgJob>>(emptyList())}
    var prompt by remember{mutableStateOf("")}
    var consent by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    var refresh by remember{mutableIntStateOf(0)}
    var pending by remember{mutableStateOf<Pair<String,String>?>(null)}
    fun upsert(job:OwnerAgJob){jobs=(listOf(job)+jobs.filterNot{it.id==job.id}).take(10)}
    fun failed(e:Throwable){if(e is OwnerHttpError&&e.code=="owner_auth_required")onAuthError() else error=agError(e)}
    LaunchedEffect(session.identityKey,refresh){
        try{
            status=api.agStatus(session);jobs=api.agJobs(session);error=null
            while(true){
                val active=jobs.filter{it.state in setOf("starting","in_progress","requires_action","requires_continuation")}
                if(active.isEmpty())break
                delay(15000);for(j in active)upsert(api.agDetail(session,j.id))
            }
        }catch(e:CancellationException){throw e}catch(e:Exception){failed(e)}
    }
    AlertDialog(
        modifier=Modifier.fillMaxWidth(.94f),properties=DialogProperties(usePlatformDefaultWidth=false),
        onDismissRequest={if(!busy)onDismiss()},title={Text("Google Antigravity")},
        text={Column(Modifier.heightIn(max=570.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Google'un ayrı kod çalışma alanı • Gemini Hydrogen • ücretsiz kota.")
            Text(if(status?.available==true)"Ücretsiz proje denetimi geçerli. Bugünkü APEX hakkı: ${status?.remainingToday}/2." else when(status?.reason){
                "key_missing"->"Sunucuda ayrı Gemini API anahtarı gerekli."
                "key_project_unverified","free_project_unverified"->"Faturalandırması kapalı ayrı proje doğrulanmalı."
                "disabled"->"Bağlantı henüz etkin değil."
                else->"Bağlantı kontrol ediliyor veya hazır değil."
            })
            Text("Mobil Antigravity oturumunla ortak çalışma alanı değildir. Özel depo, dosya, anahtar ve kişisel bilgi göndermeyin. Ücretsiz API içeriğini Google ürün geliştirmede kullanabilir ve inceleyebilir; etkileşim kaydı bir gün tutulur. Bu bağlantı dışarıya mesaj, yayın ve satın alma yapmaz.")
            OutlinedTextField(value=prompt,onValueChange={if(it.length<=3000){if(it!=prompt)pending=null;prompt=it;consent=false}},enabled=!busy&&status?.available==true,label={Text("Hassas olmayan kod görevi")},modifier=Modifier.fillMaxWidth(),minLines=3,maxLines=6)
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                Checkbox(checked=consent,onCheckedChange={consent=it},enabled=!busy&&status?.available==true)
                Text("Bu görev metninin Google'a gönderilmesini ve veri işleme koşullarını anladım.")
            }
            Button(onClick={
                val text=prompt.trim();val id=pending?.takeIf{it.first==text}?.second?:UUID.randomUUID().toString().also{pending=text to it}
                busy=true;error=null;scope.launch{try{val job=api.agStart(session,text,id,consent);upsert(job);pending=null;prompt="";consent=false;refresh++}
                    catch(e:CancellationException){throw e}catch(e:Exception){failed(e)}finally{busy=false}}
            },enabled=!busy&&status?.available==true&&(status?.remainingToday?:0)>0&&prompt.isNotBlank()&&consent&&jobs.none{it.state in setOf("starting","unknown_start","in_progress","requires_action","requires_continuation")},modifier=Modifier.fillMaxWidth()){Text("Antigravity görevi başlat")}
            OutlinedButton(onClick={refresh++},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Durumu yenile")}
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            jobs.forEach{j->
                HorizontalDivider()
                Text(agState(j),style=MaterialTheme.typography.titleSmall)
                j.tokens?.let{Text("Google bildirdi: $it token (hedef 12.000; bir adım aşabilir).")}
                if(j.error=="antigravity_quota")Text("Ücretsiz kota sınırı. Ücretli devam yok.")
                if(j.error=="antigravity_key_changed")Text("Sunucu anahtarı değişti; mevcut uzak görev durumu doğrulanamadı.")
                if(j.result.isNotBlank())Text(j.result)
                if(j.state in setOf("in_progress","requires_action","requires_continuation")){
                    OutlinedButton(enabled=!busy&&!j.cancelRequested,onClick={busy=true;scope.launch{
                        try{upsert(api.agCancel(session,j.id));refresh++}
                        catch(e:CancellationException){throw e}catch(e:Exception){failed(e)}finally{busy=false}
                    }}){Text(if(j.cancelRequested)"Durdurma bekleniyor" else "Durdur")}
                }
            }
        }},
        confirmButton={TextButton(enabled=!busy,onClick=onDismiss){Text("Kapat")}}
    )
}
