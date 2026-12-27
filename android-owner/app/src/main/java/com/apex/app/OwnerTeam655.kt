package com.apex.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** "Ekibim": who works on the owner's order right now, what it has cost, and the bots that work by themselves (server: team-bots.mjs). */
internal data class TeamBot(val id:String,val title:String,val job:String,val money:Boolean,val ready:Boolean,val on:Boolean,val blocked:Boolean,val lastText:String?,val lastAt:Long?,val alarm:Boolean)
internal data class TeamStep(val id:String,val role:String,val provider:String,val status:String)
internal data class TeamEvent(val type:String,val role:String,val from:String,val to:String,val by:String,val reason:String)
internal data class TeamWork(val id:String,val prompt:String,val status:String,val progress:Int,val spentUsd:Double,val steps:List<TeamStep>,val events:List<TeamEvent>,val result:String?=null){
    val live get()=status in setOf("queued","running","waiting_approval")
}
internal data class TeamView(val bots:List<TeamBot>,val lanes:Map<String,String?>,val work:List<TeamWork>)
private fun JSONArray?.rows(max:Int)=(0 until minOf(this?.length()?:0,max)).mapNotNull{this!!.optJSONObject(it)}
internal fun parseTeamEvents(a:JSONArray?)=a.rows(20).map{TeamEvent(it.optString("type"),it.optString("role"),it.optString("from"),it.optString("to"),it.optString("by"),it.optString("reason"))}
internal fun parseTeam(j:JSONObject):TeamView{
    val lanes=j.optJSONObject("lanes")
    return TeamView(j.optJSONArray("bots").rows(10).map{b->val last=b.optJSONObject("last");TeamBot(b.getString("id").take(30),b.getString("title").take(60),b.optString("job").take(200),b.optBoolean("money"),b.optBoolean("ready"),b.optBoolean("on"),b.optString("state")=="blocked",last?.optString("text")?.take(700)?.takeIf{it.isNotBlank()},last?.optLong("at",0)?.takeIf{it>0},last!=null&&(!last.optBoolean("ok",true)||last.optInt("count")>0))},
        listOf("manager","writer","test_writer","review","research").associateWith{lanes?.optString(it)?.takeIf{v->v.isNotBlank()&&v!="null"}},
        j.optJSONArray("work").rows(4).map{w->TeamWork(w.getString("id"),w.optString("prompt").take(160),w.optString("status"),w.optInt("progress").coerceIn(0,100),w.optDouble("spentUsd",0.0).takeIf{it.isFinite()&&it>=0}?:0.0,
            w.optJSONArray("steps").rows(14).map{TeamStep(it.optString("id"),it.optString("role"),it.optString("provider"),it.optString("status"))},
            parseTeamEvents(w.optJSONArray("events")),w.optString("result").takeIf{it.isNotBlank()&&it!="null"}?.take(700))})
}
internal val ownerFreeModelNames=mapOf("cf_gemma" to "Gemma 4","cf_gptoss" to "GPT-OSS 120B")
internal fun ownerModelJob(id:String)=when(id){"kimi"->"Bağlı · yönetir ve denetler";"amazon_ergo"->"Bağlı · kod yazar";"deepseek_v41"->"Bağlı · test yazar ve dener";"muse_ember"->"Bağlı · araştırır ve inceler";"openai"->"Bağlı · yedek";"cf_gemma","cf_gptoss","openrouter_free"->"Ücretsiz";else->null}
internal fun ownerModelTitle(id:String?)=when(id){"kimi"->"Kimi";"amazon_ergo"->"Ergo";"deepseek_v41"->"DeepSeek";"muse_ember"->"Muse";"openai"->"OpenAI";"cf_gptoss"->"GPT-OSS (ücretsiz)";"cf_gemma"->"Gemma (ücretsiz)";"antigravity"->"Antigravity";"codex"->"Codex";"openrouter_free"->"OpenRouter (ücretsiz)";null,"","null"->"Bağlı değil";else->id.take(30)}
internal fun teamEventText(e:TeamEvent):String{
    val why=when(e.reason){"provider_balance"->"kredisi bitti";"provider_auth"->"anahtarı geçmedi";"provider_rate_limit"->"yoğundu";"invalid_plan"->"planı tutmadı";"invalid_patch"->"yazdığı kod oturmadı";else->"cevap vermedi"}
    return when(e.type){"takeover"->"${ownerModelTitle(e.from)} $why, ${ownerModelTitle(e.to)} devraldı.";"limit"->"Aylık sınır dolduğu için ${ownerModelTitle(e.to)} çalışıyor.";"sent_back"->"${ownerModelTitle(e.by)} eksik buldu, işi geri gönderdi.";else->""}
}
/** One box of the drawing. The state comes only from the steps the server reports, never from a guess. */
internal data class TeamNode(val title:String,val job:String,val state:String)
internal fun teamNodes(v:TeamView):List<TeamNode>{
    val steps=v.work.firstOrNull{it.status=="running"}?.steps?:v.work.firstOrNull()?.steps.orEmpty()
    fun node(job:String,lane:String?,vararg roles:String):TeamNode{val s=steps.filter{it.role in roles};val who=s.firstOrNull{it.status=="running"}?:s.lastOrNull{it.provider.isNotBlank()&&it.provider!="null"}
        return TeamNode(ownerModelTitle(who?.provider?.takeIf{it.isNotBlank()&&it!="null"}?:lane),job,when{s.any{it.status=="running"}->"running";s.isNotEmpty()&&s.all{it.status=="completed"}->"done";s.isNotEmpty()->"waiting";else->"idle"})}
    return listOf(node("işi böler ve dağıtır",v.lanes["manager"],"manager"),node("kodu yazar",v.lanes["writer"],"writer"),node("test eder",v.lanes["test_writer"],"test_writer","test"),node(if(steps.any{it.role=="review"}&&steps.none{it.role=="research"})"inceler" else "araştırır",v.lanes["review"],"review","research","analysis","security"),node("denetler, eksiği geri gönderir",v.lanes["manager"],"final"))
}
private fun nodeText(state:String)=when(state){"running"->"Çalışıyor";"done"->"Bitti";"waiting"->"Sırada";else->""}
/** Colors of the drawing the owner approved: Kimi purple, the three specialists green, the owner and the result grey. */
private enum class NodeTone(val fill:Color,val edge:Color){BOSS(Color(0xFF3B3483),Color(0xFF7E78D8)),SPECIALIST(Color(0xFF0B4F40),Color(0xFF2FA37F)),PLAIN(Color(0xFF34363C),Color(0xFF6B6E78))}
@Composable private fun NodeBox(n:TeamNode,modifier:Modifier=Modifier,tone:NodeTone=NodeTone.PLAIN){
    val pulse by rememberInfiniteTransition(label="ekip").animateFloat(.45f,1f,infiniteRepeatable(tween(900),RepeatMode.Reverse),label="ışık")
    val line=when(n.state){"running"->Glow655.copy(alpha=pulse);"done"->Good655.copy(alpha=.7f);else->tone.edge.copy(alpha=.75f)}
    Surface(color=tone.fill,shape=RoundedCornerShape(18.dp),border=BorderStroke(if(n.state=="running")1.8.dp else 1.dp,line),modifier=modifier.semantics{contentDescription="${n.title}, ${n.job}. ${nodeText(n.state)}"}){
        Column(Modifier.padding(horizontal=8.dp,vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Text(n.title,color=if(n.title=="Bağlı değil")TextMuted else TextMain,fontSize=15.sp,fontWeight=FontWeight.SemiBold,textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(n.job,color=Color(0xFFD5D8E4),fontSize=12.sp,textAlign=TextAlign.Center,lineHeight=15.sp)
            if(n.state!="idle")Text(nodeText(n.state),color=when(n.state){"running"->Color(0xFFC9D2FF);"done"->Good655;else->Color(0xFFB4B8C6)},fontSize=12.sp,fontWeight=FontWeight.Medium)
        }
    }
}
/** Lines between the rows: one into three, three into one, or a single straight line. */
@Composable private fun Links(from:Int,to:Int,live:Boolean)=Canvas(Modifier.fillMaxWidth().height(24.dp)){
    val c=if(live)Glow655 else Color(0xFF3A4157);val w=1.6.dp.toPx();fun x(i:Int,n:Int)=size.width*(i+.5f)/n
    for(a in 0 until from)for(b in 0 until to){val s=x(a,from);val e=x(b,to);val mid=size.height/2;drawLine(c,Offset(s,0f),Offset(s,mid),w,StrokeCap.Round);drawLine(c,Offset(s,mid),Offset(e,mid),w,StrokeCap.Round);drawLine(c,Offset(e,mid),Offset(e,size.height),w,StrokeCap.Round);val h=4.dp.toPx();drawLine(c,Offset(e-h,size.height-h),Offset(e,size.height),w,StrokeCap.Round);drawLine(c,Offset(e+h,size.height-h),Offset(e,size.height),w,StrokeCap.Round)}
}
@Composable internal fun TeamScheme(v:TeamView){
    val n=teamNodes(v);val first=v.work.firstOrNull{it.status=="running"}?:v.work.firstOrNull();val working=first!=null
    Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.fillMaxWidth()){
        NodeBox(TeamNode("Sen","tek cümleyle emir verirsin",if(working)"done" else "idle"),Modifier.widthIn(min=150.dp).fillMaxWidth(.62f));Links(1,1,n[0].state=="running")
        NodeBox(n[0],Modifier.fillMaxWidth(.62f),NodeTone.BOSS);Links(1,3,n.subList(1,4).any{it.state=="running"})
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.fillMaxWidth().height(IntrinsicSize.Max)){n.subList(1,4).forEach{NodeBox(it,Modifier.weight(1f).fillMaxHeight(),NodeTone.SPECIALIST)}}
        Links(3,1,n[4].state=="running");NodeBox(n[4],Modifier.fillMaxWidth(.62f),NodeTone.BOSS);Links(1,1,false)
        NodeBox(TeamNode("Sonuç sana gelir","kısa cevap ve harcanan para",if(first?.status=="completed")"done" else "idle"),Modifier.fillMaxWidth(.62f))
    }
}
internal fun teamAgo(at:Long,now:Long=System.currentTimeMillis()):String{val m=((now-at)/60000).coerceAtLeast(0);return when{m<2->"az önce";m<60->"$m dakika önce";m<48*60->"${m/60} saat önce";else->"${m/1440} gün önce"}}

@Composable internal fun OwnerTeamScreen(api:OwnerTestApi,session:OwnerTestSession,onConnections:()->Unit,onTasks:()->Unit,onClose:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var view by remember(session.identityKey){mutableStateOf<TeamView?>(null)};var busy by remember{mutableStateOf(true)};var error by remember{mutableStateOf<String?>(null)}
    var turningOn by remember{mutableStateOf<TeamBot?>(null)}
    val lifecycle=remember(context){generateSequence(context){(it as? android.content.ContextWrapper)?.baseContext}.filterIsInstance<LifecycleOwner>().firstOrNull()?.lifecycle}
    suspend fun load(){try{view=parseTeam(api.call("GET","/owner-test/team",session));error=null}catch(e:CancellationException){throw e}catch(e:Exception){error=ownerConnectionFailure(e)}}
    fun set(bot:TeamBot,on:Boolean){if(busy)return;busy=true;scope.launch{try{view=parseTeam(api.call("POST","/owner-test/team",session,JSONObject().put("id",bot.id).put("on",on).put("approved",true)));error=null}catch(e:CancellationException){throw e}catch(e:Exception){error=ownerConnectionFailure(e)}finally{busy=false}}}
    // Small answers, and only while this screen is in front: every four seconds during work, otherwise twice a minute.
    LaunchedEffect(session.identityKey){while(true){if(lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED)!=false){load();busy=false};delay(if(view?.work?.any{it.status=="running"}==true)4000 else 30000)}}
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=14.dp)){
            Head655("Ekibim",busy,onClose){if(!busy){busy=true;scope.launch{load();busy=false}}}
            if(busy&&view==null)LinearProgressIndicator(Modifier.fillMaxWidth(),color=Glow655,trackColor=Line655)
            OwnerTeamBody(view,error,busy,onConnections,onTasks){bot,on->if(on&&bot.money)turningOn=bot else set(bot,on)}
        }}
    }
    turningOn?.let{b->AlertDialog(onDismissRequest={turningOn=null},title={Text("${b.title} açılsın mı?")},text={Text(b.job+" Aylık sınırın aşılmaz.")},confirmButton={TextButton(onClick={turningOn=null;set(b,true)}){Text("Aç")}},dismissButton={TextButton(onClick={turningOn=null}){Text("Vazgeç")}})}
}
@Composable internal fun OwnerTeamBody(view:TeamView?,error:String?,busy:Boolean,onConnections:()->Unit,onTasks:()->Unit,onBot:(TeamBot,Boolean)->Unit){
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=12.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        error?.let{Panel{Text(it,color=Warn655,fontSize=14.sp)}}
        val v=view?:return@Column
        TeamScheme(v)
        if(v.lanes["manager"]!="kimi")Panel(accent=true){Text(if(v.lanes["manager"]==null)"Yönetecek model bağlı değil." else "Kimi bağlı değil; işleri şimdilik ${ownerModelTitle(v.lanes["manager"])} yönetiyor.",color=TextMain,fontSize=14.sp,lineHeight=20.sp);Main655("Modelleri bağla",modifier=Modifier.fillMaxWidth(),onClick=onConnections)}
        if(v.work.none{it.live})Text("Şu an süren iş yok. Sohbete bir iş yazınca burada kimin ne yaptığını görürsün.",color=TextMuted,fontSize=14.sp,lineHeight=20.sp,modifier=Modifier.padding(horizontal=6.dp))
        v.work.forEach{w->Panel(accent=w.status=="running"){
            Text(w.prompt,color=TextMain,fontSize=15.sp,maxLines=3,overflow=TextOverflow.Ellipsis,lineHeight=20.sp)
            LinearProgressIndicator(progress={w.progress/100f},modifier=Modifier.fillMaxWidth().height(5.dp),color=Glow655,trackColor=Line655)
            Text("${ownerTaskStateTitle(w.status)} · şu ana kadar ${ownerDollar(w.spentUsd)}",color=if(w.status=="waiting_approval")Warn655 else TextMuted,fontSize=13.sp)
            w.events.map(::teamEventText).filter{it.isNotBlank()}.distinct().takeLast(3).forEach{Text(it,color=Glow655,fontSize=13.sp,lineHeight=18.sp)}
            w.result?.let{ApexAnswer(it)}
            Quiet655(if(w.status=="waiting_approval")"Onayla ya da durdur" else "Ayrıntı",modifier=Modifier.fillMaxWidth(),onClick=onTasks)
        }}
        Text("Kendi başına çalışanlar",color=TextMain,fontSize=18.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(start=6.dp,top=4.dp))
        v.bots.forEach{b->Panel{
            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(b.title,color=TextMain,fontSize=16.sp,fontWeight=FontWeight.SemiBold);Text(b.job,color=TextMuted,fontSize=13.sp,lineHeight=18.sp)};Spacer(Modifier.width(8.dp));Switch(b.on,{onBot(b,it)},enabled=!busy&&(b.ready||b.on),modifier=Modifier.semantics{contentDescription=b.title})}
            if(b.blocked)Text("Üç kez bakamadı ve durdu. Yeniden açabilirsin.",color=Warn655,fontSize=13.sp)
            else if(!b.ready&&!b.on)Text(if(b.id=="credit_watch")"Önce bir model bağla." else "Şu an çalışamıyor.",color=TextMuted,fontSize=13.sp)
            b.lastText?.let{Text((b.lastAt?.let{t->teamAgo(t).replaceFirstChar{c->c.titlecase(java.util.Locale("tr"))}+": "}?:"")+it,color=if(b.alarm)Warn655 else TextMain,fontSize=13.sp,lineHeight=19.sp)}
        }}
    }
}
