package com.apex.app

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

private val managedOpenStates=setOf("submitting","in_progress","timed_out")
private fun managedBody(operation:String?=null)=JSONObject().put("provider",MANAGED_AG_ID).apply{operation?.let{put("operation",it)}}
private fun managedStateText(s:String)=when(s){"ready"->"Ücretsiz proje doğrulandı";"pending_verification"->"Proje doğrulaması bekleniyor";"needs_key"->"Bağlı değil";"blocked"->"Kota veya yetki nedeniyle durduruldu";"submitting"->"Gönderiliyor";"in_progress"->"Google ortamında çalışıyor";"timed_out"->"Süre aşıldı; uzak iş henüz doğrulanmadı";"completed"->"Google tamamladı";"incomplete"->"Yarım kaldı";"cancelled"->"Durduruldu";"submission_unknown"->"Gönderim belirsiz; tekrar gönderilmedi";"requires_action","requires_continuation"->"Ek işlem gerekli; otomatik devam yok";else->"Doğrulanamadı"}

/** Explicit managed-agent desk, separate from local/personal Antigravity and general assistant. */
@Composable internal fun OwnerManagedAntigravityScreen(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit){
    val scope=rememberCoroutineScope(); val context=LocalContext.current
    var status by remember { mutableStateOf<JSONObject?>(null) }
    var jobs by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var setup by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<String?>(null) }
    suspend fun reload(){
        val s=api.call("GET","$MANAGED_AG_ROOT/status",session);require(s.getString("provider")==MANAGED_AG_ID);status=s
        val a=api.call("GET","$MANAGED_AG_ROOT/list",session).getJSONArray("jobs");require(a.length()<=15)
        jobs=(0 until a.length()).map{a.getJSONObject(it)}.filter{it.optString("provider")==MANAGED_AG_ID}
        if(jobs.any{it.optString("operation")==pending})pending=null
    }
    fun action(task:suspend ()->Unit){if(busy)return;busy=true;scope.launch{try{task();reload()}catch(e:CancellationException){throw e}catch(_:Exception){message="İşlem doğrulanamadı; otomatik tekrar gönderilmedi."}finally{busy=false}}}
    LaunchedEffect(setup){if(!setup)try{reload()}catch(e:CancellationException){throw e}catch(_:Exception){message="Bağlantı doğrulanamadı."}}
    LaunchedEffect(setup,jobs.map{it.optString("operation")+it.optString("state")}){
        while(!setup){delay(12000);if(!busy){try{for(j in jobs.filter{it.optString("state") in managedOpenStates})api.call("POST","$MANAGED_AG_ROOT/poll",session,managedBody(j.getString("operation")));reload()}catch(e:CancellationException){throw e}catch(_:Exception){message="Durum doğrulaması bekleniyor."}}}
    }
    BackHandler { if(setup)setup=false else onClose() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().imePadding()){
        if(setup){OwnerManagedAntigravitySetup(api,session,onClose={setup=false});return@Column}
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){TextButton(onClick=onClose){Text("Geri")};Text("Antigravity (Google AI Studio)",style=MaterialTheme.typography.titleLarge)}
            Text("APEX Isolated Test · Ücretsiz")
            Text(managedStateText(status?.optString("state").orEmpty()))
            Text("Google’un ayrı çalışma ortamı. Yalnız ücretsiz kullanım; dış ağ, otomatik depo erişimi veya ücretli geçiş yok.")
            if(status?.optBoolean("available")!=true){Button(onClick={setup=true},enabled=!busy&&status?.optBoolean("setupAvailable")==true){Text("Güvenli bağlantı kur")};if(status?.optBoolean("setupAvailable")==false)Text("Sunucu kurulumu bekleniyor; henüz API anahtarı oluşturma.");OutlinedButton(enabled=!busy&&status?.optBoolean("setupAvailable")==true,onClick={action{api.call("POST","$MANAGED_AG_ROOT/verify",session,managedBody().put("approved",true))}}){Text("Projeyi doğrula")}}
            if(status?.optBoolean("available")==true){
                Text("Bugün kalan: ${status?.optInt("remainingToday",0)}/3 · en çok 100.000 token/iş")
                OutlinedTextField(value=prompt,onValueChange={if(it.length<=4000)prompt=it},label={Text("Emir")},modifier=Modifier.fillMaxWidth(),minLines=3,enabled=!busy)
                Row{Checkbox(checked=consent,onCheckedChange={consent=it},enabled=!busy);Text("Bu emri Google’a göndermeyi onaylıyorum. Ücretsiz hizmet verileri ürün geliştirmede kullanabilir; gizli veri göndermiyorum.")}
                Button(enabled=!busy&&pending==null&&consent&&prompt.isNotBlank()&&jobs.none{it.optString("state") in managedOpenStates||it.optString("state")=="submission_unknown"},onClick={
                    val op=UUID.randomUUID().toString();val p=prompt.trim();pending=op;consent=false;prompt=""
                    action{api.call("POST","$MANAGED_AG_ROOT/start",session,managedBody(op).put("prompt",p).put("role","coding").put("approved",true).put("acknowledgeGoogleData",true))}
                }){Text("Emri çalıştır")}
                if(pending!=null)Text("Önceki gönderimin durumu kontrol ediliyor. Yeniden gönderilmeyecek.")
            }
            if(!message.isBlank())Text(message)
            OutlinedButton(enabled=!busy,onClick={action{reload()}}){Text("Yenile")}
            Text("İşler",style=MaterialTheme.typography.titleMedium)
            for(j in jobs){val op=j.getString("operation");val state=j.optString("state");Card(Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(managedStateText(state),style=MaterialTheme.typography.titleMedium)
                    j.optString("result").take(6000).takeIf{it.isNotBlank()}?.let{Text(it)}
                    if(j.optBoolean("providerExecutionConfirmed"))Text("Google tamamlandığını bildirdi; bağımsız test veya GitHub yayını doğrulanmadı.")
                    if(state in managedOpenStates)OutlinedButton(enabled=!busy,onClick={action{api.call("POST","$MANAGED_AG_ROOT/cancel",session,managedBody(op).put("approved",true))}}){Text("Durdur")}
                    if(state in setOf("completed","incomplete"))OutlinedButton(enabled=!busy,onClick={action{val file=api.downloadManagedAntigravityZip(context,session,op);val uri=androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".paylas",java.io.File(file.path));context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"ZIP"))}}){Text("ZIP doğrula ve paylaş")}
                }
            }}
            OutlinedButton(enabled=!busy,onClick={action{api.googleMediaPermission650(session,false);message="Google medya gönderme izni kaldırıldı."}}){Text("Google medya iznini kaldır")}
            if(status?.optString("state") in setOf("ready","pending_verification","blocked"))OutlinedButton(enabled=!busy,onClick={action{api.call("POST","$MANAGED_AG_ROOT/disconnect",session,managedBody().put("approved",true))}}){Text("Bağlantıyı kaldır")}
        }
    }
}
