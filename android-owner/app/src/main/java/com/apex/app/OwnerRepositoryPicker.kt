package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal fun ownerRepoName(name:String)=name.matches(Regex("(?i)FatihKoc81/[A-Za-z0-9._-]{1,90}"))
internal fun ownerRepoBranch(branch:String)=branch.length in 1..150 &&
    branch.matches(Regex("[A-Za-z0-9._/-]+"))&&!branch.contains("..")&&!branch.contains("//")&&
    branch.split('/').all{it.isNotBlank()&&!it.startsWith(".")&&!it.endsWith(".lock")}
internal data class OwnerRepository(val fullName:String,val defaultBranch:String,val isPrivate:Boolean,val canWrite:Boolean?=null,val branchAccess:Boolean?=null)
internal data class OwnerRepositoryTarget(val repository:OwnerRepository,val branch:String?=null) {
    val name get()=repository.fullName
}
internal fun parseOwnerRepoCatalog(j:JSONObject):List<OwnerRepository>{
    val rows=j.getJSONArray("repositories")
    require(rows.length()<=1000)
    return (0 until rows.length()).mapNotNull{i->
        val r=rows.optJSONObject(i)?:return@mapNotNull null
        val name=r.optString("fullName");val branch=r.optString("defaultBranch")
        if(ownerRepoName(name)&&ownerRepoBranch(branch))OwnerRepository(name,branch,r.optBoolean("private"),r.optBoolean("canWrite").takeIf{r.has("canWrite")},r.optBoolean("branchAccess").takeIf{r.has("branchAccess")})else null
    }.distinctBy{it.fullName.lowercase()}
}
internal suspend fun OwnerTestApi.ownerRepoCatalog(session:OwnerTestSession)=parseOwnerRepoCatalog(call("GET","/owner-test/repositories",session))
internal suspend fun OwnerTestApi.ownerRepoBranches(session:OwnerTestSession,repo:OwnerRepository):List<String>{
    require(ownerRepoName(repo.fullName));val j=call("GET","/owner-test/repositories/"+repo.fullName.substringAfter('/')+"/branches",session)
    val rows=j.getJSONArray("branches");require(rows.length()<=1000)
    return (0 until rows.length()).map{rows.optString(it)}.filter(::ownerRepoBranch).distinct()
}
@Composable internal fun OwnerRepositoryPicker(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onChoose:(OwnerRepositoryTarget?)->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var connectionStatus by remember(session.identityKey){mutableStateOf<JSONObject?>(null)}
    var deviceKind by remember(session.identityKey){mutableStateOf<String?>(null)}
    var deviceCode by remember(session.identityKey){mutableStateOf<String?>(null)}
    var deviceFlowId by remember(session.identityKey){mutableStateOf<String?>(null)}
    var deviceNextPoll by remember(session.identityKey){mutableStateOf(0L)}
    var deviceBusy by remember{mutableStateOf(false)}
    var deviceNotice by remember{mutableStateOf<String?>(null)}
    var approvedConnection by remember{mutableStateOf<String?>(null)}
    var disconnectConnection by remember{mutableStateOf<String?>(null)}
    var error by remember{mutableStateOf<String?>(null)}
    var catalog by remember{mutableStateOf<List<OwnerRepository>?>(null)}
    var catalogComplete by remember{mutableStateOf<Boolean?>(null)}
    var selected by remember{mutableStateOf<OwnerRepository?>(null)}
    var branches by remember{mutableStateOf<List<String>?>(null)}
    var query by remember{mutableStateOf("")}
    var refresh by remember{mutableIntStateOf(0)}
    fun normalize(s:String)=s.lowercase(java.util.Locale("tr")).replace('ı','i')
    suspend fun loadConnectionStatus(){
        connectionStatus=try{api.call("GET","/owner-test/github/device/status",session)}catch(e:CancellationException){throw e}catch(_:Exception){null}
    }
    fun deviceAction(block:suspend ()->Unit){
        if(deviceBusy)return
        deviceBusy=true;deviceNotice=null
        scope.launch{try{block()}catch(e:CancellationException){throw e}catch(_:Exception){deviceNotice="GitHub yetkisi doğrulanamadı. Durumu yenile veya güvenli bağlantıyı yeniden başlat."}finally{deviceBusy=false}}
    }
    LaunchedEffect(refresh){
        error=null;catalog=null
        loadConnectionStatus()
        try{val result=api.call("GET","/owner-test/repositories",session);catalog=parseOwnerRepoCatalog(result);catalogComplete=result.optBoolean("catalogComplete").takeIf{result.has("catalogComplete")}}catch(e:CancellationException){throw e}catch(_:Exception){error="GitHub depo envanteri alınamadı. Yetkili Test bağlantısı veya sunucu sürümü gerekiyor."}
    }
    LaunchedEffect(selected){
        branches=null;query=""
        selected?.let{repo->if(repo.branchAccess==false){branches=emptyList();error="Bu depo yalnız metadata erişimine açık; dal ve kaynak içeriği paylaşılmaz.";return@let};try{branches=api.ownerRepoBranches(session,repo)}catch(e:CancellationException){throw e}catch(_:Exception){error="Dallar doğrulanamadı. Yalnız depo seçebilir veya yeniden deneyebilirsin."}}
    }
    AlertDialog(onDismissRequest=onClose,title={Text(if(selected==null)"GitHub çalışma alanı"else selected!!.fullName.substringAfter('/'))},text={
        Column(Modifier.fillMaxWidth().heightIn(max=460.dp)){
            if(selected==null){
                connectionStatus?.let{status->
                    for(kind in listOf("catalog","writer")){
                        val row=status.optJSONObject(kind)
                        if(row?.optBoolean("available")==true){
                            val connected=row.optBoolean("connected")
                            val label=if(kind=="catalog")"Depo metadata bağlantısı" else "Seçili kaynak depoları bağlantısı"
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                                Text(label+if(connected)" · bağlı"else" · kapalı",modifier=Modifier.weight(1f))
                                TextButton(enabled=!deviceBusy,onClick={if(connected)disconnectConnection=kind else approvedConnection=kind}){Text(if(connected)"Ayır"else"Bağla")}
                            }
                        }
                    }
                }
                deviceCode?.let{code->
                    Text("GitHub doğrulama kodu: "+code)
                    Text("Kod yalnız GitHub'ın resmi cihaz giriş ekranına yazılır. APEX anahtar veya şifre istemez.")
                    TextButton(enabled=!deviceBusy,onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/login/device")))}){Text("GitHub izin ekranını aç")}
                    TextButton(enabled=!deviceBusy,onClick={deviceAction{
                        if(System.currentTimeMillis()<deviceNextPoll){deviceNotice="Birkaç saniye sonra yeniden kontrol et.";return@deviceAction}
                        val kind=deviceKind?:return@deviceAction;val flow=deviceFlowId?:return@deviceAction
                        val r=api.call("POST","/owner-test/github/device/"+kind+"/poll",session,JSONObject().put("flowId",flow))
                        if(r.optString("status")=="connected"){deviceCode=null;deviceKind=null;deviceFlowId=null;deviceNotice="GitHub yetkisi doğrulandı.";refresh++}
                        else{deviceNextPoll=r.optLong("nextPollAt",0);deviceNotice="GitHub izin onayı bekleniyor."}
                    }}){Text("İzni kontrol et")}
                }
                deviceNotice?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
            }
            if(catalogComplete==false)Text("Şu an yalnız seçili kaynak depoları doğrulandı. Tüm depo metadata kataloğu bağlı değil.",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
            Text("Kod emirleri yalnız yetkili kaynak depolarında ve ayrı aday görev dalında yürür. Sadece metadata erişimi olan depolarda dal veya kod açılmaz.")
            OutlinedTextField(query,{query=it.take(80)},label={Text(if(selected==null)"Depo ara"else"Dalda ara")},singleLine=true,modifier=Modifier.fillMaxWidth())
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            if(selected==null){
                val rows=catalog
                if(rows==null&&error==null)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(rows!=null)LazyColumn(Modifier.heightIn(max=320.dp)){items(rows.filter{normalize(it.fullName).contains(normalize(query))},key={it.fullName}){repo->
                    TextButton(onClick={selected=repo;error=null},modifier=Modifier.fillMaxWidth()){Text(repo.fullName+(if(repo.isPrivate)" · özel"else"")+(if(repo.branchAccess==false)" · metadata"else if(repo.canWrite==false)" · yazma doğrulanmadı"else""))}
                }}
                if(error!=null)TextButton(onClick={refresh++}){Text("Yenile")}
            }else{
                val r=selected!!
                TextButton(enabled=r.canWrite!=false&&r.branchAccess!=false,onClick={onChoose(OwnerRepositoryTarget(r))}){Text("Depoyu seç · "+r.defaultBranch+" (varsayılan kaynak)")}
                if(branches==null&&error==null)LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max=280.dp)){items(branches.orEmpty().filter{normalize(it).contains(normalize(query))},key={it}){branch->
                    TextButton(enabled=r.canWrite!=false&&r.branchAccess!=false,onClick={onChoose(OwnerRepositoryTarget(r,branch))},modifier=Modifier.fillMaxWidth()){Text(branch+" · ayrı görev dalı aç")}
                }}
                TextButton(onClick={selected=null;error=null}){Text("Depolara dön")}
            }
        }
    },confirmButton={TextButton(onClick=onClose){Text("Kapat")}},dismissButton={TextButton(onClick={onChoose(null)}){Text("Seçimi kaldır")}})
    approvedConnection?.let{kind->
        AlertDialog(onDismissRequest={approvedConnection=null},title={Text("GitHub erişimine izin ver")},
            text={Text(if(kind=="catalog")"Yalnız hesabındaki depo metadata bilgileri okunacak. Kod ve özel imza depolarının içeriği okunmayacak."
            else "Yalnız önceden seçilmiş normal kaynak depolarında, açık emrinle ayrı aday dalına kod ekleme ve taslak PR/test doğrulama yapılabilir. İmza depoları, ana dal, Play ve güvenlik ayarları değiştirilemez. GitHub işlemleri hesabın adına kaydedilebilir.")},
            confirmButton={TextButton(onClick={approvedConnection=null;deviceAction{
                val r=api.call("POST","/owner-test/github/device/"+kind+"/begin",session,JSONObject().put("approved",true))
                require(r.optString("verificationUri")=="https://github.com/login/device")
                val code=r.getString("userCode");val flow=r.getString("flowId");require(code.matches(Regex("[A-Z0-9]{4}-[A-Z0-9]{4}"))&&flow.matches(Regex("[A-Za-z0-9_-]{32}")))
                deviceKind=kind;deviceFlowId=flow;deviceCode=code;deviceNextPoll=r.optLong("nextPollAt",0)
            }}){Text("İzin ekranını hazırla")}},dismissButton={TextButton(onClick={approvedConnection=null}){Text("Vazgeç")}})
    }
    disconnectConnection?.let{kind->
        AlertDialog(onDismissRequest={disconnectConnection=null},title={Text("GitHub bağlantısını ayır")},
            text={Text("APEX Test sunucusundaki yerel erişim ve yenileme bilgileri kaldırılır. GitHub hesabındaki OAuth iznini ayrıca Ayarlar → Applications bölümünden iptal edebilirsin.")},
            confirmButton={TextButton(onClick={disconnectConnection=null;deviceAction{api.call("POST","/owner-test/github/device/"+kind+"/disconnect",session,JSONObject().put("approved",true));refresh++}}){Text("Ayır")}},dismissButton={TextButton(onClick={disconnectConnection=null}){Text("Vazgeç")}})
    }

}
