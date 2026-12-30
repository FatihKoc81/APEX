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
internal data class TeamStep(val id:String,val role:String,val provider:String,val status:String,val gap:Boolean=false)
internal data class TeamEvent(val type:String,val role:String,val from:String,val to:String,val by:String,val reason:String)
internal data class TeamWork(val id:String,val prompt:String,val status:String,val progress:Int,val spentUsd:Double,val steps:List<TeamStep>,val events:List<TeamEvent>,val result:String?=null){
    val live get()=status in setOf("queued","running","waiting_approval")
}
internal data class TeamView(val bots:List<TeamBot>,val lanes:Map<String,String?>,val work:List<TeamWork>,val linked:Set<String> =emptySet())
private fun JSONArray?.rows(max:Int)=(0 until minOf(this?.length()?:0,max)).mapNotNull{this!!.optJSONObject(it)}
internal fun parseTeamEvents(a:JSONArray?)=a.rows(20).map{TeamEvent(it.optString("type"),it.optString("role"),it.optString("from"),it.optString("to"),it.optString("by"),it.optString("reason"))}
internal fun parseTeam(j:JSONObject):TeamView{
    val lanes=j.optJSONObject("lanes")
    return TeamView(j.optJSONArray("bots").rows(10).map{b->val last=b.optJSONObject("last");TeamBot(b.getString("id").take(30),b.getString("title").take(60),b.optString("job").take(200),b.optBoolean("money"),b.optBoolean("ready"),b.optBoolean("on"),b.optString("state")=="blocked",last?.optString("text")?.take(700)?.takeIf{it.isNotBlank()},last?.optLong("at",0)?.takeIf{it>0},last!=null&&(!last.optBoolean("ok",true)||last.optInt("count")>0))},
        listOf("manager","writer","test_writer","review","research","image","model3d","hard").associateWith{lanes?.optString(it)?.takeIf{v->v.isNotBlank()&&v!="null"}},
        j.optJSONArray("work").rows(4).map{w->TeamWork(w.getString("id"),w.optString("prompt").take(160),w.optString("status"),w.optInt("progress").coerceIn(0,100),w.optDouble("spentUsd",0.0).takeIf{it.isFinite()&&it>=0}?:0.0,
            w.optJSONArray("steps").rows(14).map{TeamStep(it.optString("id"),it.optString("role"),it.optString("provider"),it.optString("status"),it.optString("gap").let{g->g.isNotBlank()&&g!="null"})},
            parseTeamEvents(w.optJSONArray("events")),w.optString("result").takeIf{it.isNotBlank()&&it!="null"}?.take(700))},
        j.optJSONArray("linked").let{a->(0 until minOf(a?.length()?:0,20)).map{i->a!!.optString(i)}.toSet()})
}
internal val ownerFreeModelNames=mapOf("cf_gemma" to "Gemma 4","cf_gptoss" to "GPT-OSS 120B")
internal fun ownerModelJob(id:String)=when(id){"kimi"->"Bağlı · yönetir ve denetler";"amazon_ergo"->"Bağlı · kod yazar";"deepseek_v41"->"Bağlı · test yazar ve dener";"muse_ember"->"Bağlı · araştırır ve inceler";"claude_opus"->"Bağlı · zor kodu çözer";"nano_banana"->"Bağlı · görsel yapar";"tripo"->"Bağlı · 3D model yapar";"openai"->"Bağlı · yedek";"cf_gemma","cf_gptoss","openrouter_free"->"Ücretsiz";else->null}
internal fun ownerModelTitle(id:String?)=when(id){"kimi"->"Kimi";"amazon_ergo"->"Ergo";"deepseek_v41"->"DeepSeek";"muse_ember"->"Muse";"claude_opus"->"Opus 5.6";"nano_banana"->"Nano Banana 3";"tripo"->"Tripo P2";"openai"->"OpenAI";"cf_gptoss"->"GPT-OSS (ücretsiz)";"cf_gemma"->"Gemma (ücretsiz)";"antigravity"->"Antigravity";"codex"->"Codex";"openrouter_free"->"OpenRouter (ücretsiz)";null,"","null"->"Bağlı değil";else->id.take(30)}
internal fun teamEventText(e:TeamEvent):String{
    val why=when(e.reason){"provider_balance"->"kredisi bitti";"provider_auth"->"anahtarı geçmedi";"provider_rate_limit"->"yoğundu";"invalid_plan"->"planı tutmadı";"invalid_patch"->"yazdığı kod oturmadı";else->"cevap vermedi"}
    return when(e.type){"takeover"->"${ownerModelTitle(e.from)} $why, ${ownerModelTitle(e.to)} devraldı.";"escalate"->"${ownerModelTitle(e.from)} iki kez çözemedi, iş ${ownerModelTitle(e.to)} modeline geçti."
        "gap"->when(e.role){"image"->"Görsel";"model3d"->"3D model";"research"->"Araştırma";"security"->"Güvenlik bakışı";"test"->"Deneme adımı";else->"Bir adım"}+" yapılamadı ("+when(e.reason){"no_provider","provider_not_configured"->"model bağlı değil ya da aylık sınır 0";"budget"->"aylık sınır yetmedi";"provider_balance"->"kredi yetmedi";"creative_timeout"->"çok uzun sürdü";"creative_refused"->"istek geri çevrildi, ücret alınmadı";else->"cevap gelmedi"}+"), öbür işler sürüyor."
        "limit"->"Aylık sınır dolduğu için ${ownerModelTitle(e.to)} çalışıyor.";"sent_back"->"${ownerModelTitle(e.by)} eksik buldu, işi geri gönderdi.";else->""}
}
/** One box of the drawing. The state comes only from the steps the server reports, never from a guess; by: who stands in for the named model. */
internal data class TeamNode(val title:String,val job:String,val state:String,val by:String?=null)
/** The owner's drawing (2026-12-29): Kimi, six specialists two by two, Kimi again. Always eight boxes, in this order. */
internal fun teamNodes(v:TeamView):List<TeamNode>{
    val steps=v.work.firstOrNull{it.status=="running"}?.steps?:v.work.firstOrNull()?.steps.orEmpty()
    fun named(id:String?)=when(id){"kimi"->"Kimi K3.1 Pro";"amazon_ergo"->"Ergo 1.0";"deepseek_v41"->"DeepSeek V4.1";else->ownerModelTitle(id)}
    fun node(job:String,lane:String,usual:String,pick:(TeamStep)->Boolean):TeamNode{
        val s=steps.filter(pick);val who=(s.firstOrNull{it.status=="running"}?:s.lastOrNull{it.provider.isNotBlank()&&it.provider!="null"})?.provider?.takeIf{it.isNotBlank()&&it!="null"};val now=v.lanes[lane]
        val state=when{s.any{it.status=="running"}->"running";s.isNotEmpty()&&s.all{it.status=="completed"}->if(s.any{it.gap})"gap" else "done";s.isNotEmpty()->"waiting";now==usual->"idle";usual in v.linked->"limit";else->"off"}
        return TeamNode(named(usual),job,state,(if(s.isNotEmpty()&&state!="gap")who else if(state=="off")now else null)?.takeIf{it!=usual}?.let(::ownerModelTitle))}
    val opus={x:TeamStep->x.role=="writer"&&x.provider=="claude_opus"}
    return listOf(node("İşi böler, uygun uzmanı seçer","manager","kimi"){it.role=="manager"},
        node("Asıl kodu yazar","writer","amazon_ergo"){it.role=="writer"&&!opus(it)}.let{n->if(steps.any(opus)&&n.state !in setOf("running","waiting"))n.copy(state="handed")else n},node("Test ve küçük düzeltme","test_writer","deepseek_v41"){it.role in setOf("test_writer","test","repair")},
        node("2D görsel üretir","image","nano_banana"){it.role=="image"},node("3D model üretir","model3d","tripo"){it.role=="model3d"},
        node(if(steps.any{it.role=="review"}&&steps.none{it.role=="research"})"Yazılanı inceler" else "Araştırır","research","muse_ember"){it.role in setOf("review","research","analysis","security")},node("Ergo takılırsa zor kodu çözer","hard","claude_opus",opus),
        node("Kontrol eder, eksikse geri gönderir","manager","kimi"){it.role=="final"})
}
private fun nodeText(n:TeamNode)=when(n.state){"running"->"Çalışıyor";"done"->"Bitti";"waiting"->"Sırada";"off"->"Bağlı değil";"limit"->"Aylık sınır seçilmeli";"handed"->"Opus’a geçti";"gap"->"Yapılamadı";else->""}+(n.by?.let{if(n.state=="off")", yerine $it" else ", $it"}?:"")
/** Colors of the owner's drawing, one per specialist. */
private enum class NodeTone(val fill:Color,val edge:Color,val title:Color){
    KIMI(Color(0xFF2B2A55),Color(0xFF6A67C8),Color(0xFFD9D5FF)),ERGO(Color(0xFF152B42),Color(0xFF3F8FD6),Color(0xFF8CC8FF)),DEEPSEEK(Color(0xFF113730),Color(0xFF2FA37F),Color(0xFF63E0B2)),
    NANO(Color(0xFF452A33),Color(0xFFC27A7F),Color(0xFFFFBCC0)),TRIPO(Color(0xFF2E323B),Color(0xFFCDAE5A),Color(0xFFF4D57E)),MUSE(Color(0xFF1F3444),Color(0xFF6FA5C6),Color(0xFFBCDDF2)),OPUS(Color(0xFF41291E),Color(0xFFD08A4C),Color(0xFFFFB777)),
    CHECK(Color(0xFF202A3F),Color(0xFF6B7690),Color(0xFFD5DDF0)),YOU(Color(0xFF1C2533),Color(0xFF56627A),Color(0xFFF1F4FA)),RESULT(Color(0xFF12362F),Color(0xFF2FA37F),Color(0xFF63E0B2))}
private val Wire690=Color(0xFF6F7A92)
@Composable private fun NodeBox(n:TeamNode,modifier:Modifier=Modifier,tone:NodeTone){
    val pulse by rememberInfiniteTransition(label="ekip").animateFloat(.45f,1f,infiniteRepeatable(tween(900),RepeatMode.Reverse),label="ışık")
    val off=n.state=="off"||n.state=="limit";val line=when(n.state){"running"->tone.title.copy(alpha=pulse);"done"->Good655;"gap"->Warn655;"off","limit"->tone.edge.copy(alpha=.35f);else->tone.edge.copy(alpha=.8f)}
    Surface(color=if(off)tone.fill.copy(alpha=.55f)else tone.fill,shape=RoundedCornerShape(16.dp),border=BorderStroke(if(n.state=="running")2.dp else 1.dp,line),modifier=modifier.semantics{contentDescription="${n.title}, ${n.job}. ${nodeText(n)}"}){
        Column(Modifier.padding(horizontal=8.dp,vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
            Text(n.title,color=if(off)tone.title.copy(alpha=.6f)else tone.title,fontSize=16.sp,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(n.job,color=if(off)TextMuted else Color(0xFFE3E7F1),fontSize=13.sp,textAlign=TextAlign.Center,lineHeight=17.sp)
            if(n.state!="idle")Text(nodeText(n),color=when(n.state){"running"->tone.title;"done"->Good655;"gap","limit"->Warn655;else->Color(0xFFB4B8C6)},fontSize=12.sp,lineHeight=15.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
        }
    }
}
/** The straight line down between two full-width boxes. */
@Composable private fun Down(live:Boolean,arrow:Boolean=true)=Canvas(Modifier.fillMaxWidth().height(20.dp)){
    val c=if(live)Glow655 else Wire690;val w=1.8.dp.toPx();val x=size.width/2;val h=4.5.dp.toPx();drawLine(c,Offset(x,0f),Offset(x,size.height),w)
    if(arrow){drawLine(c,Offset(x-h,size.height-h),Offset(x,size.height),w,StrokeCap.Round);drawLine(c,Offset(x+h,size.height-h),Offset(x,size.height),w,StrokeCap.Round)}
}
/** Two specialists with Kimi's line between them; a small arrow points to each. */
@Composable private fun Pair690(left:TeamNode,lt:NodeTone,right:TeamNode,rt:NodeTone)=Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max)){
    NodeBox(left,Modifier.weight(1f).fillMaxHeight(),lt)
    Canvas(Modifier.width(28.dp).fillMaxHeight()){
        val w=1.8.dp.toPx();val x=size.width/2;val y=size.height/2;val h=4.dp.toPx();val m=1.dp.toPx();drawLine(Wire690,Offset(x,0f),Offset(x,size.height),w)
        val l=if(left.state=="running")Glow655 else Wire690;val r=if(right.state=="running")Glow655 else Wire690
        drawLine(l,Offset(x,y),Offset(m,y),w);drawLine(l,Offset(m+h,y-h),Offset(m,y),w,StrokeCap.Round);drawLine(l,Offset(m+h,y+h),Offset(m,y),w,StrokeCap.Round)
        val e=size.width-m;drawLine(r,Offset(x,y),Offset(e,y),w);drawLine(r,Offset(e-h,y-h),Offset(e,y),w,StrokeCap.Round);drawLine(r,Offset(e-h,y+h),Offset(e,y),w,StrokeCap.Round)
    }
    NodeBox(right,Modifier.weight(1f).fillMaxHeight(),rt)
}
@Composable internal fun TeamScheme(v:TeamView){
    val n=teamNodes(v);val first=v.work.firstOrNull{it.status=="running"}?:v.work.firstOrNull();val wide=Modifier.fillMaxWidth(.78f)
    Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.fillMaxWidth()){
        NodeBox(TeamNode("Sen","Emrini ver",if(first!=null)"done" else "idle"),Modifier.fillMaxWidth(.56f),NodeTone.YOU);Down(n[0].state=="running")
        NodeBox(n[0],wide,NodeTone.KIMI);Down(n.subList(1,7).any{it.state=="running"})
        Pair690(n[1],NodeTone.ERGO,n[2],NodeTone.DEEPSEEK);Down(false,arrow=false)
        Pair690(n[3],NodeTone.NANO,n[4],NodeTone.TRIPO);Down(false,arrow=false)
        Pair690(n[5],NodeTone.MUSE,n[6],NodeTone.OPUS);Down(n[7].state=="running")
        NodeBox(n[7],wide,NodeTone.CHECK);Down(false)
        NodeBox(TeamNode("Sonuç","APK, 3D model, görsel ya da cevap; harcanan parayla",if(first?.status=="completed")"done" else "idle"),wide,NodeTone.RESULT)
        Text("Gereken modele görev verilir, her işte hepsine para ödenmez.",color=TextMuted,fontSize=13.sp,lineHeight=18.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=10.dp))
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
        if(v.lanes["manager"]!="kimi")Panel(accent=true){Text(if("kimi" in v.linked)"Kimi bağlı. Aylık sınırı seçince işleri o yönetir." else if(v.lanes["manager"]==null)"Yönetecek model bağlı değil." else "Kimi bağlı değil; işleri şimdilik ${ownerModelTitle(v.lanes["manager"])} yönetiyor.",color=TextMain,fontSize=14.sp,lineHeight=20.sp);Main655(if("kimi" in v.linked)"Aylık sınır seç" else "Modelleri bağla",modifier=Modifier.fillMaxWidth(),onClick=onConnections)}
        if(v.work.none{it.live})Text("Şu an süren iş yok. Sohbete bir iş yazınca burada kimin ne yaptığını görürsün.",color=TextMuted,fontSize=14.sp,lineHeight=20.sp,modifier=Modifier.padding(horizontal=6.dp))
        v.work.forEach{w->Panel(accent=w.status=="running"){
            Text(w.prompt,color=TextMain,fontSize=15.sp,maxLines=3,overflow=TextOverflow.Ellipsis,lineHeight=20.sp)
            LinearProgressIndicator(progress={w.progress/100f},modifier=Modifier.fillMaxWidth().height(5.dp),color=Glow655,trackColor=Line655)
            Text("${ownerTaskStateTitle(w.status)} · ${if(w.live)"şu ana kadar" else "harcanan"} ${ownerDollar(w.spentUsd)}",color=if(w.status=="waiting_approval")Warn655 else TextMuted,fontSize=13.sp)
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
