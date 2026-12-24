package com.apex.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Separate managed-agent surface. Never routes through ordinary chat/provider fallback.
internal const val OWNER_AG_ROOT="/owner-test/antigravity"
internal const val OWNER_AG_MAX_PROMPT=6000
private const val ANTIGRAVITY_PACKAGE="com.google.android.apps.antigravity"
private val AG_POLLED=setOf("starting","in_progress")
internal val AG_OPEN=AG_POLLED+setOf("requires_action","requires_continuation")
internal data class OwnerAgStatus(val available:Boolean,val reason:String,val remainingToday:Int,val dailyLimit:Int)
internal data class OwnerAgJob(val id:String,val state:String,val title:String,val repo:String?,val result:String,val tokens:Long?,val cancelRequested:Boolean,val continuable:Boolean,val error:String?,val createdAt:Long=0,val updatedAt:Long=0,val round:Int=1)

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
    return OwnerAgJob(id,state,j.optString("title").take(80),if(j.isNull("repo"))null else ownerAgRepo(j.optString("repo")),j.optString("result").take(12000),if(j.isNull("totalTokens"))null else j.optLong("totalTokens").takeIf{it>=0},j.optBoolean("cancelRequested"),j.optBoolean("continuable"),if(j.isNull("error"))null else j.optString("error").take(80),j.optLong("createdAt").coerceAtLeast(0),j.optLong("updatedAt").coerceAtLeast(0),j.optInt("round",1).coerceIn(1,9))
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
internal val OwnerAgJob.open get()=state in AG_OPEN
internal val OwnerAgJob.polled get()=state in AG_POLLED
/** What the owner needs to know about a job, in plain words and nothing in between. */
internal enum class OwnerAgLook(val label:String){RUNNING("Çalışıyor"),DONE("Bitti"),HALF("Yarım kaldı"),FAILED("Olmadı"),STOPPED("Durduruldu")}
internal val OwnerAgJob.look get()=when(state){
    "starting","in_progress"->OwnerAgLook.RUNNING
    "completed"->OwnerAgLook.DONE
    "incomplete"->OwnerAgLook.HALF
    "cancelled"->OwnerAgLook.STOPPED
    else->OwnerAgLook.FAILED
}
/** A large order goes on by itself in further rounds; it stays one job. */
internal val OwnerAgJob.label get()=if(look==OwnerAgLook.RUNNING&&round>1)"Devam ediyor, $round. tur" else look.label
internal const val OWNER_AG_GO_ON="Kaldığın yerden devam et ve işi bitir."
internal val OwnerAgJob.hasFile get()=state=="completed"||state=="incomplete"
/** Why a job shows "Olmadı"; null for the other states. */
internal fun ownerAgReason(j:OwnerAgJob):String?=when{
    j.look!=OwnerAgLook.FAILED->null
    j.state=="unknown_start"->"Google'dan cevap gelmedi, işin başlayıp başlamadığı bilinmiyor. Kendiliğinden tekrar gönderilmedi."
    j.state=="requires_action"||j.state=="requires_continuation"->"Antigravity ek bir işlem istiyor; bunu buradan veremiyorum. Durdurup emri yeniden yazabilirsin."
    else->ownerAgErrorText(j.error)?:"İş tamamlanamadı."
}
/** The repository's name when there is one, otherwise the start of the order itself. */
internal fun ownerAgName(j:OwnerAgJob):String{
    j.repo?.substringAfter('/')?.let{return if(it=="DERBI")"DERBİ" else it}
    val first=j.title.trim().replaceFirstChar{it.titlecase(Locale.forLanguageTag("tr"))}
    if(first.isBlank())return "Antigravity işi"
    if(first.length<=34)return first
    return first.take(34).let{it.substring(0,it.lastIndexOf(' ').takeIf{at->at>12}?:it.length)}.trimEnd(',','.',';',':',' ')+"…"
}
/** "DERBİ-antigravity-2026-12-25-0041.zip": the job's own name and sending time, so two results cannot be mixed up. */
internal fun ownerAgFileName(j:OwnerAgJob):String{
    val name=ownerAgName(j).replace(Regex("[^\\p{L}\\p{N}]+"),"-").trim('-').take(40).trimEnd('-').ifBlank{"iş"}
    return name+"-antigravity"+(if(j.createdAt>0)"-"+SimpleDateFormat("yyyy-MM-dd-HHmm",Locale.ROOT).format(Date(j.createdAt)) else "")+".zip"
}
internal fun ownerAgWhen(at:Long,now:Long=System.currentTimeMillis()):String{
    if(at<=0)return ""
    val tr=Locale.forLanguageTag("tr");val clock=SimpleDateFormat("HH:mm",tr).format(Date(at))
    fun day(t:Long)=Calendar.getInstance().apply{timeInMillis=t}.let{it.get(Calendar.YEAR)*1000+it.get(Calendar.DAY_OF_YEAR)}
    return when(day(at)){
        day(now)->"Bugün $clock"
        day(now-86_400_000L)->"Dün $clock"
        else->SimpleDateFormat("d MMM",tr).format(Date(at))+" "+clock
    }
}
internal fun ownerAgElapsed(from:Long,now:Long=System.currentTimeMillis()):String{
    val s=((now-from)/1000).coerceAtLeast(0)
    return if(s<60)"$s sn" else if(s<3600)"${s/60} dk ${s%60} sn" else "${s/3600} sa ${s%3600/60} dk"
}
/** Two or three plain sentences from the start of the result; headings and lists stay in "Ayrıntı". */
internal fun ownerAgSummary(plain:String):String{
    val lines=plain.lines().map{it.trim().removePrefix("• ")}.filter{it.isNotBlank()}
    val prose=lines.filter{it.length>25&&(it.endsWith('.')||it.endsWith('!'))}.ifEmpty{lines}
    val picked=StringBuilder()
    var sentences=0
    for(sentence in prose.joinToString(" ").split(Regex("(?<=[.!?])\\s+"))){
        if(sentences==3||(sentences>0&&picked.length+sentence.length>230))break
        if(picked.isNotEmpty())picked.append(' ')
        picked.append(sentence);sentences++
    }
    return if(picked.length>260)picked.take(259).toString().substringBeforeLast(' ')+"…" else picked.toString()
}
/** One line on the chat screen: a job that runs, or one that ended and was not opened yet. */
internal fun ownerAgStripJob(jobs:List<OwnerAgJob>,seen:Set<String>):OwnerAgJob?=jobs.firstOrNull{it.look==OwnerAgLook.RUNNING}?:jobs.firstOrNull{it.id !in seen}
internal fun ownerAgStrip(jobs:List<OwnerAgJob>,seen:Set<String>):String?=ownerAgStripJob(jobs,seen)?.let{"Antigravity · "+ownerAgName(it)+": "+it.label}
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
internal fun ownerAgFailure(e:Throwable):String=when{
    e is OwnerHttpError&&e.code=="owner_auth_required"->"Oturum yenileniyor. Birkaç saniye sonra yeniden dene."
    e is OwnerHttpError&&e.code.startsWith("antigravity_")&&e.code!="antigravity_unavailable"&&e.code!="antigravity_not_found"->ownerAgErrorText(e.code).orEmpty()
    e is OwnerHttpError&&e.status==404->"Antigravity bağlantısı bu sunucuda henüz yok."
    else->"Bağlantı kurulamadı. Yeniden deniyorum."
}
internal fun openAntigravityApp(context:Context,text:String){
    if(text.isNotBlank())runCatching{(context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Antigravity emri",text))}
    val installed=context.packageManager.getLaunchIntentForPackage(ANTIGRAVITY_PACKAGE)
    val target=installed?:Intent(Intent.ACTION_VIEW,Uri.parse("https://play.google.com/store/apps/details?id=$ANTIGRAVITY_PACKAGE"))
    val note=if(installed==null)"Antigravity yüklü değil, Play Store açılıyor." else if(text.isNotBlank())"Emir kopyalandı. Antigravity'de yapıştır." else null
    note?.let{Toast.makeText(context,it,Toast.LENGTH_LONG).show()}
    runCatching{context.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}.onFailure{Toast.makeText(context,"Antigravity açılamadı.",Toast.LENGTH_LONG).show()}
}
