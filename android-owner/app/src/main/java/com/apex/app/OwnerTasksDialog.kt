package com.apex.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val TasksCanvas=Color(0xff101114)
private val TasksCard=Color(0xff1d1f25)
private val TasksBorder=Color(0xff383b45)
private val TasksMuted=Color(0xffb2b7c4)
private val TasksAccent=Color(0xff80aaff)
internal fun ownerTaskStateTitle(status:String)=when(status){
    "queued"->"Sırada";"running"->"Çalışıyor";"paused"->"Duraklatıldı"
    "waiting_approval"->"Onay bekliyor";"completed"->"Tamamlandı";"failed"->"Başarısız"
    "cancelled"->"İptal edildi";"planned"->"Planlandı";"blocked"->"Bağımlılık bekliyor"
    "pending"->"Bekliyor";"retrying"->"Tekrar deneniyor";"reviewing"->"İnceleniyor"
    else->status.take(60).ifBlank{"Bilinmiyor"}
}
private fun ownerTaskProviderTitle(id:String)=when(id){
    "antigravity"->"Google Antigravity · Free";"kimi"->"Kimi";"openai"->"OpenAI";"codex"->"Codex (OpenAI Agents API)";"amazon_ergo"->"Amazon Ergo"
    "deepseek_v41"->"DeepSeek V4.1 Flash";"muse_ember"->"Muse Ember 1.1";"cf_gemma","cf_gptoss"->ownerModelTitle(id);"claude_opus"->"Claude Opus 5.6";"nano_banana"->"Nano Banana 3";"tripo"->"Tripo P2"
    else->id.ifBlank{"Henüz atanmadı"}
}
private fun ownerTaskRoleTitle(role:String)=when(role.lowercase(Locale.ROOT)){
    "image"->"Görsel";"model3d"->"3D model";"repair"->"Sınırlı onarım";"repair_test"->"Bağımsız onarım testi";
    "plan","planner","manager","lead","ceo"->"Yönetici / plan"
    "code","coder","writer","executor","coding"->"Kodlama"
    "test","tester","testing","test_writer"->"Test"
    "review","reviewer","validation","verify"->"Bağımsız denetim"
    "final","final_review"->"Son inceleme / tekrar kararı"
    "research","researcher"->"Araştırma"
    "analysis"->"Fikir ve yazı"
    "security","security_review"->"Güvenlik"
    "fix","fixer"->"Hata düzeltme"
    "merge","integration"->"Birleştirme"
    "delivery","deliver"->"Teslim"
    else->role.ifBlank{"Görev adımı"}
}
internal fun ownerFileSize690(bytes:Int)=if(bytes>=1048576)String.format(Locale("tr"),"%.1f MB",bytes/1048576.0)else "${(bytes/1024).coerceAtLeast(1)} KB"
internal fun ownerTaskDollars(value:Double?)=value?.let{String.format(Locale.US,if(it>0&&it<0.0001)"$%.8f" else "$%.4f",it)}?:"Doğrulanmadı"

@Composable
internal fun OwnerTasksDialog(
    activity:ComponentActivity,api:OwnerTestApi,session:OwnerTestSession,
    initialTasks:List<OwnerTaskView>,initialNextCursor:String?,loading:Boolean,error:String?,onClose:()->Unit,onRefresh:()->Unit,
    managerName:String="Negan",onTaskUpdated:(OwnerTaskView)->Unit
){
    val scope=rememberCoroutineScope()
    var selectedId by remember(session.identityKey){mutableStateOf<String?>(null)}
    var detail by remember(session.identityKey){mutableStateOf<OwnerTaskView?>(null)}
    var localError by remember(session.identityKey){mutableStateOf<String?>(null)}
    var controlBusy by remember(session.identityKey){mutableStateOf(false)}
    // One tap puts the file into Download under its own name; no folder question. A picture is shown right away.
    var creativeBusy by remember(session.identityKey){mutableStateOf<String?>(null)}
    val creativeSaved=remember(session.identityKey){mutableStateMapOf<String,String>()}
    val creativeShown=remember(session.identityKey){mutableStateMapOf<String,ImageBitmap>()}
    fun saveCreative(prompt:String,artifact:OwnerCreativeArtifact664){
        if(creativeBusy!=null)return;creativeBusy=artifact.id;localError=null
        scope.launch{try{
            val bytes=api.downloadCreative664(session,artifact);val name=ownerCreativeName(prompt,artifact)
            withContext(Dispatchers.IO){val f=File.createTempFile("apex",null,activity.cacheDir);try{f.writeBytes(bytes);OwnerAgFiles.toDownloads(activity,f,name,artifact.mime)}finally{f.delete()}}
            if(artifact.mime.startsWith("image/"))withContext(Dispatchers.Default){BitmapFactory.decodeByteArray(bytes,0,bytes.size)}?.let{creativeShown[artifact.id]=it.asImageBitmap()}
            creativeSaved[artifact.id]=name
        }catch(e:CancellationException){throw e}catch(_:Exception){localError="Dosya indirilemedi. İnternetini kontrol edip yeniden dokun."}finally{creativeBusy=null}}
    }
    var archiveRows by remember(session.identityKey){mutableStateOf(emptyList<OwnerTaskView>())}
    var archiveStarted by remember(session.identityKey){mutableStateOf(false)}
    var archiveNext by remember(session.identityKey){mutableStateOf<String?>(null)}
    var archiveBusy by remember(session.identityKey){mutableStateOf(false)}
    var archiveError by remember(session.identityKey){mutableStateOf<String?>(null)}
    var detailRefresh by remember(session.identityKey){mutableIntStateOf(0)}
    var pipelineRefresh by remember(session.identityKey){mutableIntStateOf(0)}
    var managerPipeline by remember(session.identityKey){mutableStateOf<ManagerPipeline662?>(null)}
    LaunchedEffect(session.identityKey,pipelineRefresh){
        managerPipeline=try{api.managerPipeline662(session)}catch(e:CancellationException){throw e}catch(_:Exception){null}
    }
    val archiveCursor=if(archiveStarted)archiveNext else initialNextCursor
    fun updateTask(value:OwnerTaskView){
        archiveRows=archiveRows.map{if(it.id==value.id)value else it}
        onTaskUpdated(value)
    }
    fun loadArchive(){
        val cursor=archiveCursor?:return
        if(archiveBusy||controlBusy||!session.usable())return
        archiveBusy=true;archiveError=null
        scope.launch{
            try{
                val page=api.multiTaskPage(session,cursor)
                if(!session.usable())return@launch
                archiveRows=mergeOwnerArchivedTasks(archiveRows,page.tasks)
                archiveStarted=true;archiveNext=page.nextCursor?.takeIf{it!=cursor}
                if(page.nextCursor==cursor)archiveError="Arşiv sayfası ilerlemedi. Görevlerin silinmedi."
            }catch(e:CancellationException){throw e}catch(e:Exception){archiveError=ownerMultiFailureText(e)}
            finally{archiveBusy=false}
        }
    }
    var approvalDialog by remember(session.identityKey){mutableStateOf<OwnerTaskView?>(null)}
    var cancelDialog by remember(session.identityKey){mutableStateOf<OwnerTaskView?>(null)}
    var settingsDialog by remember(session.identityKey){mutableStateOf(false)}
    var standingDialog by remember(session.identityKey){mutableStateOf(false)}
    var notify by remember(session.identityKey){mutableStateOf(OwnerTaskNotifications.enabled(activity))}
    val askNotifications=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        if(granted){OwnerTaskNotifications.enable(activity);notify=true;onRefresh()}
        else localError="Bildirim izni verilmedi."
    }
    fun enableNotifications(){
        if(Build.VERSION.SDK_INT>=33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        else {OwnerTaskNotifications.enable(activity);notify=true;onRefresh()}
    }
    fun control(task:OwnerTaskView,action:String,approvalId:String?=null,budget:Double?=null,priority:Int?=null){
        if(controlBusy||!session.usable())return
        controlBusy=true;localError=null
        scope.launch{
            try{
                val latest=api.multiTask(session,task.id)
                if(action !in ownerTaskAllowedControls(latest.status)){
                    detail=latest;updateTask(latest);localError="Görev durumu değişti. Yeniden seç.";return@launch
                }
                if(action=="approve"&&(latest.approval?.id!=approvalId||latest.approval?.description!=task.approval?.description||latest.approval?.action!=task.approval?.action)){
                    detail=latest;updateTask(latest);localError="Onay isteği değişti. Yeni isteği incele.";return@launch
                }
                val updated=api.multiTaskControl(session,task.id,action,approvalId,budget,priority)
                detail=updated;updateTask(updated);updated.receipt?.let{OwnerTaskNotifications.recordReceipt(activity,OwnerIngressReply("command","",updated.id,receipt=it))}
                approvalDialog=null;onRefresh()
            }catch(e:CancellationException){throw e}catch(e:Exception){localError=ownerMultiFailureText(e)}
            finally{controlBusy=false}
        }
    }
    val selected=selectedId
    val currentSelected=initialTasks.firstOrNull{it.id==selected}
    LaunchedEffect(selected,currentSelected,detailRefresh){
        if(selected==null){detail=null;return@LaunchedEffect}
        if(controlBusy)return@LaunchedEffect
        val row=currentSelected?:archiveRows.firstOrNull{it.id==selected}
        if(row!=null)detail=row
        if(session.usable())try{
            val value=api.multiTask(session,selected);detail=value;localError=null
            if(currentSelected==null)archiveRows=archiveRows.map{if(it.id==selected)value else it}
        }catch(e:CancellationException){throw e}catch(e:Exception){localError=ownerMultiFailureText(e)}
    }
    Dialog(onDismissRequest={if(!controlBusy)onClose()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(TasksCanvas).statusBarsPadding().navigationBarsPadding().padding(horizontal=16.dp,vertical=10.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick={if(selectedId!=null){selectedId=null;detail=null}else onClose()},enabled=!controlBusy){
                    Icon(Icons.Default.ArrowBack,if(selectedId!=null)"Görevlere dön"else"Kapat",tint=Color.White)
                }
                Column(Modifier.weight(1f)){
                    Text(if(selectedId==null)"Görevler"else"Görev ayrıntıları",color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=21.sp)
                    Text(if(selectedId==null)"Yönetici ve uzman ekibi"else"Sunucudaki gerçek görev durumu",color=TasksMuted,fontSize=12.sp)
                }
                IconButton(onClick={if(selectedId!=null)detailRefresh++;pipelineRefresh++;onRefresh()},enabled=!loading&&!controlBusy){Icon(Icons.Default.Refresh,"Görevleri yenile",tint=Color.White)}
                IconButton(onClick={settingsDialog=true},enabled=!controlBusy){Icon(Icons.Default.Settings,"Görev ayarları",tint=Color.White)}
            }
            if(selectedId==null)TextButton(onClick={standingDialog=true},enabled=!controlBusy){Text("Kalıcı emirler · $managerName",color=TasksAccent)}
            if(loading||controlBusy||archiveBusy)LinearProgressIndicator(modifier=Modifier.fillMaxWidth().padding(vertical=4.dp),color=TasksAccent)
            (localError?:error)?.let{Text(it,color=Color(0xffffb4a9),fontSize=13.sp,modifier=Modifier.padding(vertical=8.dp))}
            if(selectedId==null){
                if(managerPipeline?.enabled==true)ManagerPipelineCard662(managerPipeline,compact=true)
                Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        val running=initialTasks.count{it.status=="running"}
                        val queued=initialTasks.count{it.status=="queued"}
                        Text("$running çalışan · $queued sırada",color=Color.White,fontWeight=FontWeight.Medium)
                        Text("Liste otomatik yenilenir.",color=TasksMuted,fontSize=12.sp)
                    }
                    TextButton(onClick={if(notify){OwnerTaskNotifications.disable(activity);notify=false}else enableNotifications()}){
                        Text(if(notify)"Bildirimleri kapat"else "Bildirimleri aç")
                    }
                }
                if(notify)Text("Arka planda Android’in izin verdiği aralıklarla denetlenir; sonuçları açmak için oturum gerekir.",fontSize=11.sp,color=TasksMuted)
                // Keep archive pagination reachable even with many recent task rows.
                if(archiveCursor!=null)OutlinedButton(
                    onClick={loadArchive()},enabled=!archiveBusy&&!controlBusy,
                    modifier=Modifier.fillMaxWidth().heightIn(min=40.dp).padding(top=4.dp)
                ){Text(if(archiveStarted)"Daha fazla"else"Eski görevler")}
                if(archiveError!=null)Text(archiveError.orEmpty(),color=Color(0xffffb4a9),fontSize=13.sp,modifier=Modifier.padding(vertical=4.dp))
                if(initialTasks.isEmpty()&&!loading&&archiveRows.isEmpty()&&archiveCursor==null&&!archiveStarted)Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
                    Text(if(error==null)"Henüz görev yok. Sohbete emrini yaz veya söyle."else"Liste alınamadı.",color=TasksMuted,modifier=Modifier.padding(18.dp))
                }else LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(vertical=12.dp)){
                    items(initialTasks,key={it.id}){task->
                        OwnerTaskListCard(task){selectedId=task.id;detail=task}
                    }
                    if(archiveStarted){
                        item("archive-heading"){
                            Text("Eski görevler",fontWeight=FontWeight.SemiBold,fontSize=18.sp,color=Color.White,modifier=Modifier.padding(top=12.dp))
                        }
                        val currentIds=initialTasks.mapTo(hashSetOf()){it.id}
                        items(archiveRows.filter{it.id !in currentIds},key={it.id}){task->
                            OwnerTaskListCard(task){selectedId=task.id;detail=task}
                        }
                    }
                    if(archiveCursor==null&&archiveStarted)item("archive-end"){
                        Text("Görev geçmişinin sonu.",fontSize=12.sp,color=TasksMuted,modifier=Modifier.padding(vertical=8.dp))
                    }
                }
            }else{
                val task=detail
                if(task==null){Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Text("Görev ayrıntıları yükleniyor",color=TasksMuted)}}
                else LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(vertical=12.dp)){
                    item("summary"){TaskBox{
                        Text(task.prompt.ifBlank{"Görev"},color=Color.White,fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                        task.manager?.let{Text(if(task.pipelineProfile==OWNER_PIPELINE_PROFILE662)"Yönetim: $managerName · Kimi K3.1 Pro" else "Yönetim: $managerName · gerçek uzman durumu aşağıda",color=TasksMuted,fontSize=12.sp)}
    task.repository?.let{Text(it+(task.sourceBranch?.let{" · "+it}?:""),color=TasksMuted,fontSize=12.sp)}
                        Text(ownerTaskStateTitle(task.status),color=TasksAccent,fontWeight=FontWeight.Medium)
                        TaskProgress(task)
                        Text(pipelineCostText662(task.spentUsd,task.estimatedSpend),color=Color.White)
                        if(task.pipelineProfile==OWNER_PIPELINE_PROFILE662)Text("Kullanım ölçümü/tarife; sağlayıcı faturası doğrulanmadı.",color=TasksMuted,fontSize=12.sp)
                        Text("Ayrılan üst sınır: ${ownerTaskDollars(task.reservedUsd)}",color=TasksMuted)
                        Text("Görev bütçesi: ${ownerTaskDollars(task.budgetUsd)}",color=TasksMuted)
                        task.events.map(::teamEventText).filter{it.isNotBlank()}.distinct().takeLast(5).forEach{Text(it,color=TasksAccent,fontSize=13.sp)}
                        val active=task.steps.filter{it.status=="running"}
                        if(active.isNotEmpty())Text("Şu anda: "+active.joinToString(" · "){ownerTaskProviderTitle(it.provider)},color=Color.White,fontSize=13.sp)
                    }}
                    item("controls"){TaskBox{
                        val allowed=ownerTaskAllowedControls(task.status)
                        Text("Görev kontrolü",fontWeight=FontWeight.SemiBold,color=Color.White)
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            if("pause" in allowed)OutlinedButton(onClick={control(task,"pause")},enabled=!controlBusy,modifier=Modifier.weight(1f)){Text("Durdur")}
                            if("resume" in allowed)Button(onClick={control(task,"resume")},enabled=!controlBusy,modifier=Modifier.weight(1f)){Text("Devam et")}
                            if("retry" in allowed)Button(onClick={control(task,"retry")},enabled=!controlBusy,modifier=Modifier.weight(1f)){Text("Yeniden dene")}
                            if("approve" in allowed&&task.approval!=null&&task.approval.action in ownerApprovalActions)Button(onClick={approvalDialog=task},enabled=!controlBusy,modifier=Modifier.weight(1f)){Text("Onayı incele")}
                        }
                        if("cancel" in allowed)OutlinedButton(onClick={cancelDialog=task},enabled=!controlBusy,modifier=Modifier.fillMaxWidth()){Text("Görevi iptal et",color=Color(0xffffb4a9))}
                        if("priority" in allowed){
                            Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth()){
                                Text("Öncelik: ${task.priority}",color=Color.White,modifier=Modifier.weight(1f))
                                TextButton(onClick={control(task,"priority",priority=(task.priority-1).coerceAtLeast(0))},enabled=!controlBusy&&task.priority>0){Text("Azalt")}
                                TextButton(onClick={control(task,"priority",priority=(task.priority+1).coerceAtMost(9))},enabled=!controlBusy&&task.priority<9){Text("Artır")}
                            }
                        }else Text("Öncelik: ${task.priority}",color=TasksMuted)
                        if(task.approval!=null)Text("Onay bekleyen işlem: ${task.approval.description}",color=Color(0xffffcb79),fontSize=13.sp)
                    }}
                    item("agenttitle"){Text("Ajanlar ve adımlar",fontWeight=FontWeight.SemiBold,fontSize=18.sp,color=Color.White)}
                    if(task.steps.isEmpty())item("nosteps"){Text("Henüz ajan adımı bildirilmedi.",color=TasksMuted)}
                    items(task.steps,key={it.id}){step->TaskBox{
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text(ownerTaskRoleTitle(step.role),color=Color.White,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                            Text(ownerTaskStateTitle(step.status),color=TasksAccent,fontSize=12.sp)
                        }
                        Text(ownerTaskProviderTitle(step.provider)+" · ${step.attempts} deneme",color=TasksMuted,fontSize=13.sp)
                        step.model?.let{Text("Model: $it",color=TasksMuted,fontSize=12.sp)}
                        step.usage?.let{u->
                            val counts=listOfNotNull(u.inputTokens?.let{"Girdi: $it token"},u.outputTokens?.let{"Çıktı: $it token"})
                            if(counts.isNotEmpty())Text(counts.joinToString(" · "),color=TasksMuted,fontSize=12.sp)
                            Text(pipelineCostText662(u.costUsd,u.estimated),color=TasksMuted,fontSize=12.sp)
                        }
                        if(step.dependsOn.isNotEmpty())Text("Bağımlılıklar: "+step.dependsOn.joinToString(", "),color=TasksMuted,fontSize=12.sp)
                        step.branch?.let{Text("Git dalı: $it",color=TasksMuted,fontSize=12.sp)}
                        step.error?.let{Text(it,color=Color(0xffffb4a9),fontSize=13.sp)}
                        step.text?.let{Text(it,color=Color.White,fontSize=14.sp)}
                    }}
                    task.error?.let{message->item("err"){TaskBox{Text("Durma nedeni",color=Color(0xffffb4a9),fontWeight=FontWeight.SemiBold);Text(message,color=Color.White)}}}
                    task.result?.let{summary->item("result"){TaskBox{Text(if(task.status=="completed")"Sonuç"else"Şu ana kadarki sonuç",color=Color.White,fontWeight=FontWeight.SemiBold);Text(summary,color=Color.White)}}}
                    if(task.creativeArtifacts.isNotEmpty())item("creative-artifacts"){TaskBox{
                        Text(if(task.creativeArtifacts.size>1)"Dosyaların hazır" else "Dosyan hazır",color=Color.White,fontWeight=FontWeight.SemiBold)
                        task.creativeArtifacts.forEach{artifact->
                            val picture=artifact.mime.startsWith("image/");val saved=creativeSaved[artifact.id]
                            creativeShown[artifact.id]?.let{Image(it,"Üretilen görsel",Modifier.fillMaxWidth().heightIn(max=320.dp).clip(RoundedCornerShape(16.dp)),contentScale=ContentScale.Fit)}
                            Button(enabled=creativeBusy==null,onClick={saveCreative(task.prompt,artifact)},shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth()){Text(if(creativeBusy==artifact.id)"İniyor…" else (if(picture)"Görseli indir" else "3D modeli indir")+" · "+ownerFileSize690(artifact.size))}
                            if(saved!=null)Text("İndirilenler klasöründe: $saved",fontSize=13.sp,color=TasksMuted)
                        }
                    }}
                    if(task.apks.isNotEmpty())item("apks"){TaskBox{
                        Text("Doğrulanmış APK çıktıları",color=Color.White,fontWeight=FontWeight.SemiBold)
                        task.apks.forEach{apk->
                            TextButton(enabled=!controlBusy,onClick={
                                if(ownerVerifiedApk(apk.url))runCatching{activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(apk.url)))}.onFailure{localError="APK bağlantısı açılamadı."}
                                else{
                                    controlBusy=true;localError=null
                                    scope.launch{try{
                                        val uri=api.downloadTaskApk(activity,session,task.id,apk)
                                        activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                                    }catch(e:CancellationException){throw e}catch(_:Exception){localError="APK indirilemedi veya SHA-256 doğrulaması başarısız."}finally{controlBusy=false}}
                                }
                            }){Text(apk.name+" · İndir")}
                            apk.sha256?.let{Text("SHA-256: $it",fontSize=11.sp,color=TasksMuted)}
                        }
                    }}
                }
            }
        }
    }
    if(standingDialog)OwnerStandingOrdersDialog(api,session,{standingDialog=false},managerName)
    if(settingsDialog)OwnerTaskSettingsDialog(api,session,{settingsDialog=false},onRefresh,managerName)
    cancelDialog?.let{task->
        AlertDialog(onDismissRequest={if(!controlBusy)cancelDialog=null},title={Text("Görev iptal edilsin mi?")},
            text={Text("Yalnız seçili görevi iptal etme isteği sunucuya gönderilir. Sağlayıcıda devam eden çağrının anlık durumu ancak sunucu yanıtıyla doğrulanır.")},
            confirmButton={TextButton(enabled=!controlBusy,onClick={cancelDialog=null;control(task,"cancel")}){Text("Bu görevi iptal et")}},
            dismissButton={TextButton(enabled=!controlBusy,onClick={cancelDialog=null}){Text("Vazgeç")}})
    }
    approvalDialog?.let{task->
        val approval=task.approval
        if(approval==null){LaunchedEffect(task.id){approvalDialog=null}}
        else{
            var value by remember(approval.id){mutableStateOf(task.budgetUsd?.toString().orEmpty())}
            val newBudget=value.replace(',','.').toDoubleOrNull()?.takeIf{it.isFinite()&&it>=0&&it<=10000}
            val budgetApproval=approval.action=="budget"
            AlertDialog(onDismissRequest={if(!controlBusy)approvalDialog=null},title={Text("Bu işleme onay verilsin mi?")},
                text={Column(Modifier.verticalScroll(rememberScrollState())){
                    Text(approval.description)
                    Text("Onay yalnızca bu görevdeki bu işlem için geçerlidir.",fontSize=12.sp,color=TasksMuted,modifier=Modifier.padding(top=8.dp))
                    if(budgetApproval)OutlinedTextField(value,{value=it.take(12)},label={Text("Yeni görev bütçesi (USD)")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                }},confirmButton={TextButton(enabled=!controlBusy&&(!budgetApproval||newBudget!=null),onClick={control(task,"approve",approval.id,if(budgetApproval)newBudget else null)}){Text("Bu işlemi onayla")}},
                dismissButton={TextButton(enabled=!controlBusy,onClick={approvalDialog=null}){Text("Vazgeç")}})
        }
    }
}
@Composable private fun OwnerTaskListCard(task:OwnerTaskView,onClick:()->Unit){
    Surface(onClick=onClick,color=TasksCard,shape=RoundedCornerShape(16.dp),border=BorderStroke(1.dp,TasksBorder),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Text(task.prompt.ifBlank{"Görev"},color=Color.White,fontSize=16.sp,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
                Spacer(Modifier.width(8.dp));Text(ownerTaskStateTitle(task.status),color=TasksAccent,fontSize=12.sp)
            }
            TaskProgress(task)
            Text("Öncelik: ${task.priority} · ${task.steps.size} adım",color=TasksMuted,fontSize=12.sp)
            Text(pipelineCostText662(task.spentUsd,task.estimatedSpend)+"  ·  Ayrılan: ${ownerTaskDollars(task.reservedUsd)}",fontSize=12.sp,color=TasksMuted)
            if(task.approval!=null)Text("Onay gereken işlem var.",color=Color(0xffffcb79),fontSize=13.sp)
        }
    }
}
@Composable private fun TaskBox(content:@Composable ColumnScope.()->Unit){
    Surface(color=TasksCard,shape=RoundedCornerShape(16.dp),border=BorderStroke(1.dp,TasksBorder),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(9.dp),content=content)
    }
}
@Composable private fun TaskProgress(task:OwnerTaskView){
    val progress=task.progress
    if(progress!=null){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            LinearProgressIndicator(progress={progress/100f},modifier=Modifier.weight(1f),color=TasksAccent)
            Spacer(Modifier.width(9.dp));Text("%$progress",color=TasksMuted,fontSize=12.sp)
        }
    }else Text("İlerleme yüzdesi henüz bildirilmedi.",fontSize=12.sp,color=TasksMuted)
}
@Composable
private fun OwnerTaskSettingsDialog(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onSaved:()->Unit,managerName:String){
    val scope=rememberCoroutineScope()
    var loaded by remember(session.identityKey){mutableStateOf<OwnerTaskSettings?>(null)}
    var taskBudget by remember{mutableStateOf("")}
    var dayBudget by remember{mutableStateOf("")}
    var maxTasks by remember{mutableStateOf(1)}
    var maxAgents by remember{mutableStateOf(1)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    fun load(value:OwnerTaskSettings){loaded=value;taskBudget=value.taskBudgetUsd.toString();dayBudget=value.dailyBudgetUsd.toString();maxTasks=value.maxTasks;maxAgents=value.maxAgents}
    LaunchedEffect(session.identityKey){try{load(api.multiSettings(session))}catch(e:CancellationException){throw e}catch(e:Exception){error=ownerMultiFailureText(e)}finally{busy=false}}
    val tb=taskBudget.replace(',','.').toDoubleOrNull()
    val db=dayBudget.replace(',','.').toDoubleOrNull()
    val candidate=if(tb!=null&&db!=null)OwnerTaskSettings(tb,db,maxTasks,maxAgents).takeIf{it.valid()}else null
    AlertDialog(onDismissRequest={if(!busy)onClose()},title={Text("Görev ayarları")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            Text("Model bağlantıları ve aylık sınır menüdeki Yapay zekâ bağlantıları ekranında.",fontSize=13.sp)
            if(loaded!=null){
                OutlinedTextField(taskBudget,{taskBudget=it.take(12)},label={Text("Görev başına en fazla (USD)")},singleLine=true,enabled=!busy,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                OutlinedTextField(dayBudget,{dayBudget=it.take(12)},label={Text("Günlük en fazla (USD)")},singleLine=true,enabled=!busy,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                Text("Bugünkü model harcaması: ${ownerTaskDollars(loaded?.dailySpentUsd)}")
                if(loaded?.monthlyBudgetUsd!=null){
                    Text("Aylık model sınırı: ${ownerTaskDollars(loaded?.monthlyBudgetUsd)}")
                    Text("Bu ay: ${ownerTaskDollars(loaded?.monthlySpentUsd)} · ayrılan: ${ownerTaskDollars(loaded?.monthlyReservedUsd)}")
                    if(loaded?.monthlyLedgerComplete==false)Text("Eski harcama kaydı eksik; ücretli modeller yeni aya kadar durduruldu.",fontSize=12.sp,color=MaterialTheme.colorScheme.error)
                    Text("Aylık tavan sunucuda sabittir. Barındırma ve başka servis faturaları buna dahil değildir.",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Sınırlar ücretli işlem için otomatik onay değildir. 0 USD seçersen ücretli çağrılar durur.",color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=13.sp)
                SettingCounter("Eşzamanlı görev sayısı",maxTasks,1,4,!busy){maxTasks=it}
                SettingCounter("Eşzamanlı ajan sayısı",maxAgents,1,6,!busy){maxAgents=it}
                if(candidate==null)Text("Geçerli sınırlar gir. Görev bütçesi günlük bütçeyi geçemez.",color=MaterialTheme.colorScheme.error,fontSize=12.sp)
            }
        }},confirmButton={TextButton(enabled=!busy&&loaded!=null&&candidate!=null,onClick={
            val valToSave=candidate?:return@TextButton
            busy=true;error=null
            scope.launch{try{load(api.saveMultiSettings(session,valToSave));onSaved();onClose()}catch(e:CancellationException){throw e}catch(e:Exception){error=ownerMultiFailureText(e)}finally{busy=false}}
        }){Text("Kaydet")}},dismissButton={TextButton(enabled=!busy,onClick=onClose){Text("Kapat")}})
}
@Composable private fun SettingCounter(title:String,value:Int,min:Int,max:Int,enabled:Boolean,onChange:(Int)->Unit){
    Column{
        Text(title,style=MaterialTheme.typography.titleSmall)
        Row(verticalAlignment=Alignment.CenterVertically){
            OutlinedButton(onClick={onChange(value-1)},enabled=enabled&&value>min){Text("−")}
            Text(value.toString(),modifier=Modifier.weight(1f),textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            OutlinedButton(onClick={onChange(value+1)},enabled=enabled&&value<max){Text("+")}
        }
    }
}
