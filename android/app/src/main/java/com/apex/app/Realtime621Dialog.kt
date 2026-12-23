package com.apex.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

internal val realtime621Voices=listOf(
    "marin" to "Marin","cedar" to "Cedar","alloy" to "Alloy","coral" to "Coral",
    "echo" to "Echo","sage" to "Sage","shimmer" to "Shimmer","verse" to "Verse"
)
private val realtime621Item=Regex("[A-Za-z0-9_-]{1,120}")
private data class Realtime621Status(val model:String,val seconds:Int,val responses:Int,val daily:Int,val total:Int,val voices:Set<String>)
private fun parseStatus621(j:JSONObject):Realtime621Status?{
    if(!j.optBoolean("enabled")||j.optString("model")!="gpt-realtime-2.1-mini")return null
    val n=j.optInt("maxSeconds");val r=j.optInt("maxResponses");val d=j.optInt("dailySessions");val t=j.optInt("totalSessions")
    if(n !in 1..120||r !in 1..4||d!=1||t!=1)return null
    val rows=j.optJSONArray("voices")?:return null
    val voices=(0 until rows.length()).map{rows.optString(it)}.filter{v->realtime621Voices.any{it.first==v}}.toSet()
    if(voices.isEmpty())return null
    return Realtime621Status("gpt-realtime-2.1-mini",n,r,d,t,voices)
}
private class Realtime621Controller(private val activity:ComponentActivity,private val api:OwnerTestApi,private val session:OwnerTestSession){
    val main=Handler(Looper.getMainLooper())
    var detail by mutableStateOf("Hazır");private set
    var effectText by mutableStateOf("");private set
    var active by mutableStateOf(false);private set
    var handover by mutableStateOf(false);private set
    private val closed=AtomicBoolean(false)
    private val gate=Any()
    private var sequence=0L
    private var socket:WebSocket?=null
    private var audio:Realtime621Audio?=null
    private var connected=false
    private var currentVoice=""
    private fun valid(id:Long)=synchronized(gate){!closed.get()&&sequence==id}
    private fun ui(id:Long,block:()->Unit){main.post{if(valid(id))block()}}
    private fun stop(id:Long?,reason:String,final:Boolean=false,freeAfter:Boolean=false){
        val stoppedPair=synchronized(gate){
            if(id!=null&&id!=sequence)return
            if(final)closed.set(true)
            sequence++;connected=false
            val pair=socket to audio;socket=null;audio=null;pair
        }
        // Stop mic and output before sending the server termination; no continued capture.
        stoppedPair.second?.close()
        stoppedPair.first?.let{ws->runCatching{ws.send("""{"type":"stop"}""")};runCatching{ws.close(1000,"ended")};main.postDelayed({runCatching{ws.cancel()}},700)}
        main.post{active=false;detail=reason;effectText="";if(freeAfter&&!closed.get()&&activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))handover=true}
    }
    fun end(reason:String="Sesli oturum kapatıldı.")=stop(null,reason)
    fun destroy()=stop(null,"Kapalı",true)
    fun start(voice:String){
        if(closed.get()||active||!session.active()||activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED||!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))return
        val id=synchronized(gate){if(socket!=null)return;sequence++;currentVoice=voice;sequence}
        handover=false;active=true;detail="OpenAI bağlantısı kuruluyor…";effectText=""
        val listener=object:WebSocketListener(){
            override fun onOpen(ws:WebSocket,response:Response){if(!valid(id))ws.cancel()}
            override fun onMessage(ws:WebSocket,text:String){
                if(!valid(id)||text.length>260000)return
                try{
                    val e=JSONObject(text)
                    when(e.optString("type")){
                        "ready"->{
                            if(e.optString("voice")!=voice||e.optInt("seconds") !in 1..120)throw IllegalStateException("invalid ready")
                            val device=Realtime621Audio(activity,{pcm->
                                valid(id)&&session.active()&&ws.queueSize()<128000&&ws.send(pcm.toByteString())
                            },{ stop(id,"Mikrofon veya ses bağlantısı kesildi.") },{ effects->ui(id){effectText=effects.display()} })
                            synchronized(gate){if(!valid(id)||connected){device.close();return};connected=true;audio=device}
                            // No mic or audio sent until consent, owner verification and effective server VAD acknowledgement.
                            device.start()
                            ui(id){detail="Seni dinliyorum"}
                            main.postDelayed({if(valid(id))stop(id,"İki dakikalık oturum sınırı doldu.",freeAfter=true)},e.optInt("seconds")*1000L)
                        }
                        "speech_started"->{
                            val item=e.optString("item_id").takeIf{realtime621Item.matches(it)}
                            val part=e.optInt("content_index",0)
                            val device=synchronized(gate){audio}
                            val cut=device?.interrupt(item,part)
                            if(cut!=null)ws.send(JSONObject().put("type","truncate").put("item_id",cut.item).put("content_index",cut.index).put("audio_end_ms",cut.elapsedMs).toString())
                            ui(id){detail="Seni dinliyorum"}
                        }
                        "speech_stopped"->ui(id){detail="Yanıt hazırlanıyor…"}
                        "thinking"->ui(id){detail="Yanıt hazırlanıyor…"}
                        "audio"->{
                            val item=e.optString("item_id");val part=e.optInt("content_index",-1);check(item.matches(realtime621Item)&&part in 0..9)
                            val pcm=android.util.Base64.decode(e.getString("delta"),android.util.Base64.NO_WRAP)
                            check(pcm.size in 2..200000&&pcm.size%2==0)
                            val device=synchronized(gate){audio};if(device==null||!device.enqueue(item,part,pcm)){stop(id,"Ses bağlantısı yavaşladı; oturum güvenli şekilde kapatıldı.");return}
                            ui(id){detail="APEX konuşuyor"}
                        }
                        "response_done"->ui(id){detail="Konuşabilirsin; başladığında APEX susar"}
                        "closed"->stop(id,when(e.optString("reason")){
                            "session_limit"->"Sesli oturumun süre/kullanım sınırı doldu."
                            "disabled"->"Ücretli Realtime etkin değil."
                            "provider_unavailable","configuration_failed"->"OpenAI Realtime bağlantısı kurulamadı."
                            else->"Sesli oturum kapatıldı."
                        },freeAfter=e.optString("reason")=="session_limit")
                    }
                }catch(_:Exception){stop(id,"Sesli oturum başlatılamadı veya bağlantı kesildi.")}
            }
            override fun onFailure(ws:WebSocket,t:Throwable,response:Response?){
                stop(id,if(response?.code in listOf(401,403,429))"OpenAI Realtime erişimi veya kullanım izni yok."else"OpenAI Realtime bağlantısı kurulamadı.")
            }
            override fun onClosed(ws:WebSocket,code:Int,reason:String){stop(id,"Sesli oturum kapatıldı.")}
        }
        try{
            val ws=api.realtimeSocket(session,voice,listener)
            synchronized(gate){if(valid(id))socket=ws else ws.cancel()}
            main.postDelayed({if(valid(id)&&synchronized(gate){!connected})stop(id,"Bağlantı süresi doldu.")},17000)
        }catch(_:Exception){stop(id,"Kişisel oturum sona erdi veya bağlantı hazır değil.")}
    }
}
@Composable internal fun Realtime621Dialog(activity:ComponentActivity,api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onUseFree:(Boolean)->Unit){
    val controller=remember(activity,session.token){Realtime621Controller(activity,api,session)}
    var status by remember(session.token){mutableStateOf<Realtime621Status?>(null)}
    var checked by remember{mutableStateOf(false)}
    var voice by remember{mutableStateOf("marin")}
    var selecting by remember{mutableStateOf(false)}
    var denied by remember{mutableStateOf(false)}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(ok&&status!=null)controller.start(voice)else denied=true}
    LaunchedEffect(session.token){
        val response=runCatching{api.realtimeStatus(session)}.getOrNull()
        if(response?.optBoolean("spent")==true){controller.destroy();onUseFree(true);return@LaunchedEffect}
        status=response?.let{parseStatus621(it)}
        status?.let{if(voice !in it.voices)voice=it.voices.first()}
        checked=true
    }
    LaunchedEffect(controller.handover){if(controller.handover){controller.destroy();onUseFree(true)}}
    fun end(){controller.destroy();onClose()}
    DisposableEffect(controller,activity){val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP)controller.end("Uygulama arka plana geçti; sesli oturum kapatıldı.")};activity.lifecycle.addObserver(observer);onDispose{activity.lifecycle.removeObserver(observer);controller.destroy()}}
    Dialog(onDismissRequest={end()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Color(0xFF101114)).statusBarsPadding().navigationBarsPadding().padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Spacer(Modifier.width(48.dp));Text("OpenAI Realtime",color=Color.White,fontSize=21.sp,modifier=Modifier.weight(1f),textAlign=TextAlign.Center)
                IconButton(onClick={end()}){Icon(Icons.Default.Close,"Sesli oturumu kapat",tint=Color.White)}
            }
            Spacer(Modifier.weight(.6f))
            Box(Modifier.size(152.dp).background(if(controller.active)Color(0xFF276EF1)else Color(0xFF293547),CircleShape),contentAlignment=Alignment.Center){Icon(Icons.Default.GraphicEq,"Canlı sesli sohbet",tint=Color.White,modifier=Modifier.size(68.dp))}
            Spacer(Modifier.height(24.dp))
            Text(if(!checked)"Erişim kontrol ediliyor…"else if(status==null)"OpenAI Realtime henüz etkin değil"else controller.detail,color=Color.White,fontSize=21.sp,textAlign=TextAlign.Center)
            if(controller.effectText.isNotBlank())Text(controller.effectText,color=Color(0xFFADB4C1),fontSize=12.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=8.dp))
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top=16.dp),horizontalAlignment=Alignment.CenterHorizontally){
                OutlinedButton(enabled=!controller.active,onClick={selecting=true},modifier=Modifier.fillMaxWidth()){Text("Ses: "+(realtime621Voices.firstOrNull{it.first==voice}?.second?:voice),color=Color.White)}
                if(!controller.active){
                    Text("Konuşmanın tamamlanmasını sunucu algılar. Sen tekrar konuşmaya başlayınca APEX sesi keser. Mikrofon yalnız oturum boyunca dinler; ses OpenAI'ye gönderilir. APEX ses kaydı saklamaz; sağlayıcı veri politikaları geçerlidir.",color=Color(0xFFADB4C1),fontSize=13.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=8.dp))
                    Text("Bu ücretli API'dir. Ses giriş/çıkış: 1 milyon token için 10/20 USD. Tek seferlik deneme en fazla "+(status?.seconds?:120)+" saniye ve "+(status?.responses?:4)+" yanıt; tahsilat gerçek kullanıma göre değişir. Süre dolunca ücretsiz moda geçilir; elle bitirirsen mikrofon kapanır.",color=Color(0xFFFFC66D),fontSize=13.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=8.dp))
                    if(denied)Text("Mikrofon izni verilmedi.",color=Color(0xFFFF9999),fontSize=13.sp)
                }
            }
            if(controller.active)Button(onClick={controller.end()},modifier=Modifier.fillMaxWidth()){Text("Oturumu bitir")}
            else{
                Button(enabled=status!=null&&checked,onClick={denied=false;if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)controller.start(voice)else permission.launch(Manifest.permission.RECORD_AUDIO)},modifier=Modifier.fillMaxWidth()){Text("Ücretli oturumu başlat")}
                TextButton(onClick={controller.destroy();onUseFree(false)},modifier=Modifier.fillMaxWidth()){Text("Ücretsiz Android sesli sohbet")}
            }
            TextButton(onClick={end()}){Text("Kapat",color=Color.White)}
        }
    }
    if(selecting)AlertDialog(onDismissRequest={selecting=false},title={Text("Ses seç")},text={Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())){
        val allowed=status?.voices?:realtime621Voices.map{it.first}.toSet()
        realtime621Voices.filter{it.first in allowed}.forEach{(id,label)->TextButton(onClick={voice=id;selecting=false},modifier=Modifier.fillMaxWidth()){Text(label+(if(voice==id)"  ✓"else""))}}
    }},confirmButton={TextButton(onClick={selecting=false}){Text("Kapat")}})
}
