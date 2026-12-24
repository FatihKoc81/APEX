package com.apex.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

// Separate managed-agent surface. Never routes through ordinary chat/provider fallback.
internal const val OWNER_AG_ROOT="/owner-test/antigravity"
internal const val OWNER_AG_MAX_PROMPT=6000
private const val ANTIGRAVITY_PACKAGE="com.google.android.apps.antigravity"
private val AG_POLLED=setOf("starting","in_progress")
private val AG_OPEN=AG_POLLED+setOf("requires_action","requires_continuation")
internal data class OwnerAgStatus(val available:Boolean,val reason:String,val remainingToday:Int,val dailyLimit:Int)
internal data class OwnerAgJob(val id:String,val state:String,val title:String,val repo:String?,val result:String,val tokens:Long?,val cancelRequested:Boolean,val continuable:Boolean,val error:String?)

internal fun ownerAgJobPath(id:String):String{
    require(id.matches(Regex("ag_[A-Za-z0-9_-]{32}")))
    return "$OWNER_AG_ROOT/jobs/$id"
}
/** "https://github.com/Sahip/Depo.git", "github.com/Sahip/Depo/tree/main" or "Sahip/Depo" -> "Sahip/Depo"; null when it is not a repository. */
internal fun ownerAgRepo(raw:String):String?{
    val path=raw.trim().replace(Regex("^(https?://)?(www\\.)?github\\.com/",RegexOption.IGNORE_CASE),"").substringBefore('?').substringBefore('#').trim('/')
    val parts=path.split('/')
    if(parts.size<2||(parts.size>2&&!raw.contains("github.com",ignoreCase=true)))return null
    val value=parts[0]+"/"+parts[1].removeSuffix(".git")
    return value.takeIf{it.matches(Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9._-]{1,100}"))&&!it.matches(Regex(".*/\\.+"))}
}
internal fun ownerAgStatus(j:JSONObject):OwnerAgStatus{
    require(j.getString("provider")=="antigravity"&&j.getBoolean("freeOnly"))
    val limit=j.optInt("dailyLimit",10).coerceIn(0,100)
    return OwnerAgStatus(j.getBoolean("available"),j.getString("reason"),j.getInt("remainingToday").coerceIn(0,limit),limit)
}
internal fun ownerAgJob(j:JSONObject):OwnerAgJob{
    val id=j.getString("id");ownerAgJobPath(id)
    require(j.getString("provider")=="antigravity")
    val state=j.getString("state")
    require(state in setOf("starting","unknown_start","in_progress","requires_action","requires_continuation","completed","failed","cancelled","incomplete"))
    return OwnerAgJob(id,state,j.optString("title").take(80),if(j.isNull("repo"))null else ownerAgRepo(j.optString("repo")),j.optString("result").take(12000),if(j.isNull("totalTokens"))null else j.optLong("totalTokens").takeIf{it>=0},j.optBoolean("cancelRequested"),j.optBoolean("continuable"),if(j.isNull("error"))null else j.optString("error").take(80))
}
internal fun ownerAgRequest(prompt:String,id:String,consent:Boolean,repo:String?=null,continueId:String?=null):JSONObject{
    require(prompt.isNotBlank()&&prompt.length<=OWNER_AG_MAX_PROMPT&&id.matches(Regex("[A-Za-z0-9_-]{16,90}"))&&consent)
    require(repo==null||(continueId==null&&ownerAgRepo(repo)==repo))
    continueId?.let{ownerAgJobPath(it)}
    return JSONObject().put("provider","antigravity").put("prompt",prompt).put("requestId",id).put("acknowledgeGoogleStorage",true)
        .apply{if(repo!=null)put("repo",repo);if(continueId!=null)put("continueId",continueId)}
}
/** What is copied for Google's own Antigravity app: the order plus the repository it is about. */
internal fun ownerAgHandoff(prompt:String,repo:String?):String=listOfNotNull(prompt.trim().takeIf{it.isNotEmpty()},repo?.let{"Depo: https://github.com/$it"}).joinToString("\n\n")

internal suspend fun OwnerTestApi.agStatus(session:OwnerTestSession)=ownerAgStatus(call("GET","$OWNER_AG_ROOT/status",session))
internal suspend fun OwnerTestApi.agJobs(session:OwnerTestSession):List<OwnerAgJob>{
    val a=call("GET","$OWNER_AG_ROOT/jobs",session).getJSONArray("jobs")
    require(a.length()<=10)
    return (0 until a.length()).map{ownerAgJob(a.getJSONObject(it))}
}
internal suspend fun OwnerTestApi.agStart(session:OwnerTestSession,request:JSONObject)=ownerAgJob(call("POST","$OWNER_AG_ROOT/jobs",session,request))
internal suspend fun OwnerTestApi.agDetail(session:OwnerTestSession,id:String)=ownerAgJob(call("GET",ownerAgJobPath(id),session)).also{require(it.id==id)}
internal suspend fun OwnerTestApi.agCancel(session:OwnerTestSession,id:String)=ownerAgJob(call("POST",ownerAgJobPath(id)+"/cancel",session,JSONObject())).also{require(it.id==id)}
/** The agent answers in Markdown with sandbox paths; the phone shows plain text only. */
internal fun ownerAgPlain(raw:String):String{
    val link=Regex("\\[([^\\]\\n]+)]\\([^)\\s]*\\s*\\)")
    val lines=raw.replace("\r","").replace(link){it.groupValues[1]}.lines()
        .filterNot{it.trim().startsWith("```")||it.trim().matches(Regex("[-*_=| :]{3,}"))}
        .map{line->
            line.replace(Regex("^\\s*#{1,6}\\s+"),"").replace(Regex("^\\s*>\\s?"),"").replace(Regex("^\\s*[-*+]\\s+"),"• ")
                .replace("**","").replace("__","").replace("`","")
                .replace(Regex("(?:file://)?/workspace/(?:cikti/)?"),"").trim()
        }
    return lines.joinToString("\n").replace(Regex("\n{3,}"),"\n\n").trim()
}
/** First sentences or lines of a long result; null when all of it is short enough to show at once. */
internal fun ownerAgPreview(plain:String,limit:Int=260):String?{
    if(plain.length<=limit+60)return null
    val head=plain.take(limit);val cut=maxOf(head.lastIndexOf('\n'),head.lastIndexOf(". ")+1)
    return head.take(if(cut>=limit/3)cut else head.lastIndexOf(' ').takeIf{it>0}?:limit).trim()+"…"
}
internal val OwnerAgJob.open get()=state in AG_OPEN
internal val OwnerAgJob.polled get()=state in AG_POLLED
/** One line on the chat screen: running, or finished and not opened yet. */
internal fun ownerAgStrip(job:OwnerAgJob?,seenId:String?):String?=job?.takeIf{it.open||it.id!=seenId}?.let{"Antigravity: "+agState(it)}
private fun agState(j:OwnerAgJob)=when(j.state){
    "starting"->"Başlıyor"
    "unknown_start"->"Başladığı doğrulanamadı; kendiliğinden tekrar gönderilmedi"
    "in_progress"->if(j.cancelRequested)"Durduruluyor" else "Çalışıyor"
    "requires_action","requires_continuation"->"Antigravity ek işlem istiyor"
    "completed"->"Tamamlandı"
    "cancelled"->"Durduruldu"
    "incomplete"->"Sınıra ulaştı, sonuç eksik"
    else->"Başarısız"
}
internal fun ownerAgErrorText(code:String?):String?=when(code){
    null->null
    "antigravity_quota"->"Google'ın ücretsiz kotası doldu. Ücretli kullanıma geçilmedi."
    "antigravity_daily_limit"->"Bugünkü APEX sınırı doldu."
    "antigravity_auth"->"Google anahtarı kabul etmedi. Anahtarı kontrol et."
    "antigravity_billing_required"->"Google bu iş için ücretli hesap istiyor; ücret açılmadı."
    "antigravity_rejected"->"Google isteği kabul etmedi. Depo adının doğru ve deponun herkese açık olduğunu kontrol et."
    "antigravity_remote_not_found"->"İş ya da ajan Google tarafında bulunamadı."
    "antigravity_key_changed"->"Sunucudaki anahtar değişti; eski işin durumu görülemiyor."
    "antigravity_budget_incomplete"->"İş büyük geldi. Emri daha küçük parçalara böl."
    "antigravity_not_ready"->"Sunucuda Gemini anahtarı yok; istek gönderilmedi."
    "antigravity_privacy_required"->"Önce Google'a gönderim kutusunu işaretle."
    "antigravity_secret_in_prompt"->"Emirde şifre veya anahtar var gibi görünüyor; gönderilmedi."
    "antigravity_active_job"->"Önceki iş hâlâ sürüyor."
    "antigravity_cannot_continue"->"Bu iş artık sürdürülemiyor. Yeni iş olarak gönder."
    "antigravity_no_file"->"Bu işte indirilecek dosya yok."
    "antigravity_file_not_ready"->"Dosya henüz hazır değil."
    "antigravity_file_too_large"->"Dosya 20 MB'tan büyük, buradan indirilemiyor."
    else->"İş tamamlanamadı."
}
private fun agError(e:Throwable):String=when{
    e is OwnerHttpError&&e.code=="owner_auth_required"->"Kişisel oturum sona erdi."
    e is OwnerHttpError&&e.code.startsWith("antigravity_")&&e.code!="antigravity_unavailable"&&e.code!="antigravity_not_found"->ownerAgErrorText(e.code).orEmpty()
    e is OwnerHttpError&&e.status==404->"Antigravity bağlantısı bu sunucuda henüz yok."
    else->"Bağlantı kurulamadı. Biraz sonra yenile."
}
private fun openAntigravityApp(context:Context,text:String){
    if(text.isNotBlank())runCatching{(context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Antigravity emri",text))}
    val installed=context.packageManager.getLaunchIntentForPackage(ANTIGRAVITY_PACKAGE)
    val target=installed?:Intent(Intent.ACTION_VIEW,Uri.parse("https://play.google.com/store/apps/details?id=$ANTIGRAVITY_PACKAGE"))
    val note=if(installed==null)"Antigravity yüklü değil, Play Store açılıyor." else if(text.isNotBlank())"Emir kopyalandı. Antigravity'de yapıştır." else null
    note?.let{Toast.makeText(context,it,Toast.LENGTH_LONG).show()}
    runCatching{context.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}.onFailure{Toast.makeText(context,"Antigravity açılamadı.",Toast.LENGTH_LONG).show()}
}

@Composable
internal fun OwnerAntigravityDialog(api:OwnerTestApi,session:OwnerTestSession,onDismiss:()->Unit,onSeen:(String)->Unit={},onAuthError:()->Unit){
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    var status by remember{mutableStateOf<OwnerAgStatus?>(null)}
    var jobs by remember{mutableStateOf<List<OwnerAgJob>>(emptyList())}
    var prompt by remember{mutableStateOf("")}
    var repoText by remember{mutableStateOf("")}
    var following by remember{mutableStateOf<OwnerAgJob?>(null)}
    var consent by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    var refresh by remember{mutableIntStateOf(0)}
    var pending by remember{mutableStateOf<Pair<List<String?>,String>?>(null)}
    var expanded by remember{mutableStateOf(emptySet<String>())}
    val repo=if(repoText.isBlank())null else ownerAgRepo(repoText)
    val repoOk=repoText.isBlank()||repo!=null
    val ready=status?.available==true
    fun upsert(job:OwnerAgJob){jobs=if(jobs.any{it.id==job.id})jobs.map{if(it.id==job.id)job else it} else (listOf(job)+jobs).take(10)}
    fun failed(e:Throwable){if(e is OwnerHttpError&&e.code=="owner_auth_required")onAuthError() else error=agError(e)}
    fun act(block:suspend()->Unit){busy=true;error=null;scope.launch{try{block()}catch(e:CancellationException){throw e}catch(e:Exception){failed(e)}finally{busy=false}}}
    LaunchedEffect(session.identityKey,refresh){
        try{
            status=api.agStatus(session);jobs=api.agJobs(session)
            while(true){
                val active=jobs.filter{it.state in AG_POLLED}
                if(active.isEmpty())break
                delay(15000);for(j in active)upsert(api.agDetail(session,j.id))
            }
        }catch(e:CancellationException){throw e}catch(e:Exception){failed(e)}
    }
    val jobCard:@Composable (OwnerAgJob)->Unit={j->
        Surface(tonalElevation=4.dp,shape=MaterialTheme.shapes.medium,modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                if(j.polled)CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp)
                Text(agState(j),style=MaterialTheme.typography.titleSmall,color=if(j.state=="failed")MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
            if(j.title.isNotBlank())Text(j.title+(j.repo?.let{" · $it"}?:""),style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(j.polled)Text("Birkaç dakika sürebilir. Bu ekranı kapatabilirsin, iş sürer.",style=MaterialTheme.typography.bodySmall)
            if(j.state !in setOf("completed","cancelled"))ownerAgErrorText(j.error)?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            if(j.state in setOf("completed","incomplete"))Button(enabled=!busy,modifier=Modifier.fillMaxWidth(),onClick={act{
                val file=api.downloadAntigravityZip(context,session,j.id)
                val saved=withContext(Dispatchers.IO){saveToDownloads(context,file)}
                if(saved!=null)Toast.makeText(context,"İndirilenler/APEX: "+file.name,Toast.LENGTH_LONG).show() else error="Dosya telefona kaydedilemedi."
            }}){Text("Dosyayı indir")}
            val plain=remember(j.result){ownerAgPlain(j.result)}
            if(plain.isNotBlank()){
                val short=remember(plain){ownerAgPreview(plain)};val whole=short==null||j.id in expanded
                SelectionContainer{Text(if(whole)plain else short.orEmpty())}
                if(short!=null)TextButton(onClick={expanded=if(whole)expanded-j.id else expanded+j.id}){Text(if(whole)"Kısalt" else "Tamamını göster")}
            }
            if(j.open)OutlinedButton(enabled=!busy&&!j.cancelRequested,onClick={act{upsert(api.agCancel(session,j.id));refresh++}}){Text(if(j.cancelRequested)"Durduruluyor" else "Durdur")}
            if(j.continuable)TextButton(enabled=!busy,onClick={following=j}){Text("Devam et")}
        }}
    }
    LaunchedEffect(jobs){jobs.firstOrNull()?.takeIf{!it.open}?.let{onSeen(it.id)}}
    AlertDialog(
        modifier=Modifier.fillMaxWidth(.94f),properties=DialogProperties(usePlatformDefaultWidth=false),
        onDismissRequest={if(!busy)onDismiss()},title={Text("Google Antigravity")},
        text={Column(Modifier.heightIn(max=570.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Emri Google'ın bulut bilgisayarındaki ajan yapar, sonucu burada görürsün. Telefondaki Antigravity uygulamasının sohbetleri burada görünmez.")
            val current=status
            if(current!=null)Text(when{
                current.available->"Hazır. Bugün kalan: ${current.remainingToday}/${current.dailyLimit}."
                current.reason=="disabled"->"Bağlantı sunucuda kapalı."
                else->"Sunucuda Gemini anahtarı yok. Ücretsiz anahtarı Google AI Studio'da al, Render'da APEX servisine APEX_ANTIGRAVITY_API_KEY adıyla ekle."
            },color=if(current.available)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            if(current?.reason=="key_missing")Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                for((label,url) in listOf("Anahtar al" to "https://aistudio.google.com/api-keys","Render'ı aç" to "https://dashboard.render.com/"))
                    OutlinedButton(onClick={runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}}){Text(label)}
            }
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            jobs.firstOrNull()?.let{jobCard(it);Text("Yeni emir",style=MaterialTheme.typography.titleSmall)}
            following?.let{f->Row(verticalAlignment=Alignment.CenterVertically){Text("Devam: "+f.title,Modifier.weight(1f));TextButton(onClick={following=null}){Text("Vazgeç")}}}
            OutlinedTextField(value=prompt,onValueChange={prompt=it.take(OWNER_AG_MAX_PROMPT)},enabled=!busy,label={Text("Emir")},modifier=Modifier.fillMaxWidth(),minLines=3,maxLines=7)
            if(following==null)OutlinedTextField(value=repoText,onValueChange={repoText=it.take(200)},enabled=!busy,singleLine=true,isError=!repoOk,label={Text("GitHub deposu (isteğe bağlı)")},placeholder={Text("FatihKoc81/APEX")},supportingText={Text(if(repoOk)"Yalnız herkese açık depo. GitHub'a yazmaz, dosyayı ZIP verir." else "sahip/depo biçiminde yaz.")},modifier=Modifier.fillMaxWidth())
            Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(checked=consent,onCheckedChange={consent=it},enabled=!busy)
                Text("Emir Google'a gider. Ücretsiz kullanımda Google içeriği inceleyebilir; şifre ve özel bilgi yazma.",style=MaterialTheme.typography.bodySmall)
            }
            Button(onClick={
                val text=prompt.trim();val parent=following?.id;val target=if(parent==null)repo else null
                // The same order keeps its id, so a retry after a lost answer cannot start it twice.
                val key=listOf(text,target,parent);val id=pending?.takeIf{it.first==key}?.second?:UUID.randomUUID().toString().also{pending=key to it}
                act{val job=api.agStart(session,ownerAgRequest(text,id,consent,target,parent));upsert(job);pending=null
                    if(job.state!="failed"){prompt="";following=null}
                    refresh++}
            },enabled=!busy&&ready&&(status?.remainingToday?:0)>0&&prompt.isNotBlank()&&consent&&(repoOk||following!=null)&&jobs.none{it.state in AG_OPEN},modifier=Modifier.fillMaxWidth()){Text(if(following!=null)"Devam ettir" else "Antigravity'ye yaptır")}
            OutlinedButton(onClick={openAntigravityApp(context,ownerAgHandoff(prompt,following?.repo?:repo))},modifier=Modifier.fillMaxWidth()){Text(if(prompt.isBlank())"Antigravity uygulamasını aç" else "Emri kopyala, uygulamada aç")}
            TextButton(onClick={error=null;refresh++},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Yenile")}
            if(jobs.size>1){HorizontalDivider();Text("Önceki işler",style=MaterialTheme.typography.titleSmall);jobs.drop(1).forEach{jobCard(it)}}
        }},
        confirmButton={TextButton(enabled=!busy,onClick=onDismiss){Text("Kapat")}}
    )
}
