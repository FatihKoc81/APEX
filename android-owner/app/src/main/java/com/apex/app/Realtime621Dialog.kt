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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean

internal val realtime621Voices=listOf(
    "Kore" to "Kore","Zephyr" to "Zephyr","Puck" to "Puck","Charon" to "Charon",
    "Aoede" to "Aoede","Fenrir" to "Fenrir","Leda" to "Leda","Orus" to "Orus"
)
private val realtime621Item=Regex("[A-Za-z0-9_-]{1,120}")
private data class Realtime621Status(val model:String,val seconds:Int,val responses:Int,val daily:Int,val voices:Set<String>)
private fun parseStatus621(j:JSONObject):Realtime621Status?{
    if(!j.optBoolean("enabled")||!j.optBoolean("freeVerified")||j.optString("provider")!="gemini"||j.optString("model")!="gemini-live-1")return null
    val n=j.optInt("maxSeconds");val r=j.optInt("maxResponses");val d=j.optInt("dailySessions");
    if(n !in 1..300||r !in 1..32||d !in 1..6)return null
    val rows=j.optJSONArray("voices")?:return null
    val voices=(0 until rows.length()).map{rows.optString(it)}.filter{v->realtime621Voices.any{it.first==v}}.toSet()
    if(voices.isEmpty())return null
    return Realtime621Status("gemini-live-1",n,r,d,voices)
}
private class Realtime621Controller(private val activity:ComponentActivity,private val api:OwnerTestApi,private val session:OwnerTestSession,private val taskAccepted:(OwnerIngressReply)->Unit){
    val main=Handler(Looper.getMainLooper())
    var detail by mutableStateOf("Hazır");private set
    var effectText by mutableStateOf("");private set
    var active by mutableStateOf(false);private set
    var phase by mutableStateOf(Voice627Phase.READY);private set
    var ready by mutableStateOf(false);private set
    var muted by mutableStateOf(false);private set
    var handover by mutableStateOf(false);private set
    private val closed=AtomicBoolean(false)
    private val gate=Any()
    private val micSendLock=Any()
    private val captureMuteFlag=AtomicBoolean(false)
    private var sequence=0L
    private var socket:WebSocket?=null
    private var audio:Realtime621Audio?=null
    private var verifiedRelay:OwnerVerifiedRelay623?=null
    private val verifiedSuppress=AtomicBoolean(false)
    private val verificationRequired=OwnerVoiceProfileStore623.required(activity,session)
    private var connected=false
    private var currentVoice=""
    private var speechTts:android.speech.tts.TextToSpeech?=null
    private var speechReady=false
    private var pendingSpeech:Pair<Long,String>?=null
    private fun stopLocalSpeech(){ pendingSpeech=null; runCatching{speechTts?.stop()} }
    private fun speakLocal(id:Long,text:String){
        if(!valid(id))return
        stopLocalSpeech(); detail=text;phase=Voice627Phase.SPEAKING
        pendingSpeech=id to text
        fun deliver(){val p=pendingSpeech?:return;if(!valid(p.first)||!speechReady)return;pendingSpeech=null;runCatching{speechTts?.speak(p.second,android.speech.tts.TextToSpeech.QUEUE_FLUSH,android.os.Bundle(),"apex_gemini_ack_"+p.first)}}
        if(speechTts==null){
            speechTts=android.speech.tts.TextToSpeech(activity.applicationContext){result->main.post{
                val t=speechTts ?: return@post
                if(closed.get()){t.shutdown();speechTts=null;return@post}
                if(result!=android.speech.tts.TextToSpeech.SUCCESS){pendingSpeech=null;return@post}
                val v=t.voices?.firstOrNull{!it.isNetworkConnectionRequired&&it.locale.language=="tr"}
                if(v!=null&&t.setVoice(v)==android.speech.tts.TextToSpeech.SUCCESS){
                    t.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    speechReady=true;deliver()
                }else pendingSpeech=null // Do not select a network TTS voice.
            }}
        }else deliver()
    }
    private fun valid(id:Long)=synchronized(gate){!closed.get()&&sequence==id}
    private fun ui(id:Long,block:()->Unit){main.post{if(valid(id))block()}}
    private fun stop(id:Long?,reason:String,final:Boolean=false,freeAfter:Boolean=false){
        val stoppedPair=synchronized(gate){
            if(id!=null&&id!=sequence)return
            if(final)closed.set(true)
            sequence++;connected=false
            val pair=Triple(socket,audio,verifiedRelay);socket=null;audio=null;verifiedRelay=null;verifiedSuppress.set(false);pair
        }
        // Stop mic and output before sending the server termination; no continued capture.
        stoppedPair.third?.close();stoppedPair.second?.close()
        stoppedPair.first?.let{ws->runCatching{ws.send("""{"type":"stop"}""")};runCatching{ws.close(1000,"ended")};main.postDelayed({runCatching{ws.cancel()}},700)}
        main.post{stopLocalSpeech();if(final){runCatching{speechTts?.shutdown()};speechTts=null;speechReady=false};active=false;ready=false;muted=false;phase=Voice627Phase.READY;detail=reason;effectText="";if(freeAfter&&!closed.get()&&activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))handover=true}
    }
    fun end(reason:String="Sesli oturum kapatıldı.")=stop(null,reason)
    fun destroy()=stop(null,"Kapalı",true)
    fun toggleMute(){
        if(!active||!ready)return
        val pair=synchronized(gate){audio to verifiedRelay}
        val device=pair.first?:return
        if(!muted){
            synchronized(micSendLock){captureMuteFlag.set(true)}
            pair.second?.setCapturePaused(true)
            if(!device.setCaptureMuted(true)){stop(null,"Mikrofon güvenli biçimde kapatılamadı; oturum sonlandırıldı.");return}
            muted=true
        }else{
            pair.second?.setCapturePaused(false)
            if(!device.setCaptureMuted(false)){stop(null,"Mikrofon yeniden açılamadı; oturum sonlandırıldı.");return}
            synchronized(micSendLock){captureMuteFlag.set(false)}
            muted=false
        }
    }
    fun start(voice:String){
        if(closed.get()||active||!session.active()||activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED||!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))return
        if(verificationRequired){val p=OwnerVoiceProfileStore623.load(activity,session);if(p==null){detail="Kayıtlı ses profili açılamadı; yeniden kaydet.";return};p.zero()}
        val id=synchronized(gate){if(socket!=null)return;sequence++;currentVoice=voice;sequence}
        handover=false;active=true;ready=false;muted=false;phase=Voice627Phase.CONNECTING;captureMuteFlag.set(false);detail="Bağlantı kuruluyor…";effectText=""
        val listener=object:WebSocketListener(){
            override fun onOpen(ws:WebSocket,response:Response){if(!valid(id))ws.cancel()}
            override fun onMessage(ws:WebSocket,text:String){
                if(!valid(id)||text.length>260000)return
                try{
                    val e=JSONObject(text)
                    when(e.optString("type")){
                        "ready"->{
                            if(e.optString("voice")!=voice||e.optInt("seconds") !in 1..300)throw IllegalStateException("invalid ready")
                            fun sendVerified(pcm:ByteArray)=synchronized(micSendLock){if(captureMuteFlag.get())true else valid(id)&&session.active()&&ws.queueSize()<128000&&ws.send(pcm.toByteString())}
                            val gate623=if(verificationRequired){
                                val profile=OwnerVoiceProfileStore623.load(activity,session)
                                if(profile==null){stop(id,"Kayıtlı ses profili açılmadı; Ayarlar'dan yeniden kaydet.");return}
                                val engine=try{Speaker623Engine(activity)}catch(_:Throwable){profile.zero();stop(id,"Çevrimdışı ses doğrulama başlatılamadı.");return}
                                OwnerVerifiedRelay623(OwnerSpeakerVerifier623(profile,engine),{pcm->sendVerified(pcm)},{
                                    if(valid(id)){
                                        verifiedSuppress.set(true)
                                        synchronized(gate){audio}?.interrupt(null,0)
                                        ui(id){if(!muted){stopLocalSpeech();detail="Sesin doğrulandı, iletiliyor…";phase=Voice627Phase.THINKING}}
                                    }
                                },{decision->ui(id){detail=when(decision){Speaker623Decision.TOO_SHORT->"Ses çok kısa, tekrar konuş.";Speaker623Decision.UNAVAILABLE->"Ses doğrulaması yapılamadı.";else->"Ses sahibi doğrulanamadı, başka sesler gönderilmedi."}}},{
                                    stop(id,"Doğrulanmış ses bağlantısı kesildi.")
                                })
                            }else null
                            val device=Realtime621Audio(activity,{pcm->
                                if(verificationRequired)gate623?.feed(pcm)==true else sendVerified(pcm)
                            },{ stop(id,"Mikrofon veya ses bağlantısı kesildi.") },{ effects->ui(id){effectText=effects.display()+(if(verificationRequired)" • Yalnızca kayıtlı ses"else"")} })
                            synchronized(gate){if(!valid(id)||connected){gate623?.close();device.close();return};connected=true;audio=device;verifiedRelay=gate623}
                            // No mic or audio sent until consent, owner verification and effective server VAD acknowledgement.
                            device.start()
                            ui(id){ready=true;detail="Seni dinliyorum";phase=Voice627Phase.LISTENING}
                            main.postDelayed({if(valid(id))stop(id,"Gemini Live oturum sınırı doldu.",freeAfter=true)},e.optInt("seconds")*1000L)
                        }
                        "speech_started"->{
                            verifiedSuppress.set(false)
                            val item=e.optString("item_id").takeIf{realtime621Item.matches(it)}
                            val part=e.optInt("content_index",0)
                            val device=synchronized(gate){audio}
                            device?.interrupt(item,part) // Gemini server already cancels the interrupted model turn.
                            ui(id){stopLocalSpeech();detail="Seni dinliyorum";phase=Voice627Phase.LISTENING}
                        }
                        "speech_stopped"->ui(id){detail="Yanıt hazırlanıyor…";phase=Voice627Phase.THINKING}
                        "thinking"->{verifiedSuppress.set(false);ui(id){detail="Yanıt hazırlanıyor…";phase=Voice627Phase.THINKING}}
                        "audio"->{
                            if(verificationRequired&&verifiedSuppress.get())return
                            val item=e.optString("item_id");val part=e.optInt("content_index",-1);check(item.matches(realtime621Item)&&part in 0..9)
                            val pcm=android.util.Base64.decode(e.getString("delta"),android.util.Base64.NO_WRAP)
                            check(pcm.size in 2..200000&&pcm.size%2==0)
                            val device=synchronized(gate){audio};if(device==null||!device.enqueue(item,part,pcm)){stop(id,"Ses bağlantısı yavaşladı; oturum güvenli şekilde kapatıldı.");return}
                            ui(id){detail="APEX konuşuyor";phase=Voice627Phase.SPEAKING}
                        }
                        "task_accepted"->{
                            val taskId=e.optString("id");val receipt=e.optString("receipt")
                            val status=e.optString("status")
                            check(taskId.matches(Regex("multi_[A-Za-z0-9_-]{32}"))&&receipt.matches(Regex("[A-Za-z0-9_-]{43}"))&&status in setOf("queued","running","waiting_approval","completed","failed","cancelled","paused"))
                            ui(id){taskAccepted(OwnerIngressReply("command","Aldım, başlıyorum",taskId,status,receipt=receipt));if(e.optBoolean("ack"))speakLocal(id,"Aldım, başlıyorum")}
                        }
                        "local_speech"->{val text=e.optString("text");check(text.length in 1..240);ui(id){speakLocal(id,text)}}
                        "response_done"->ui(id){if(pendingSpeech==null){detail="Konuşabilirsin";phase=Voice627Phase.LISTENING}}
                        "closed"->stop(id,when(e.optString("reason")){
                            "session_limit"->"Sesli oturumun süre/kullanım sınırı doldu."
                            "disabled"->"Gemini ücretsiz erişimi etkin değil."
                            "provider_unavailable","configuration_failed"->"Gemini Live bağlantısı kurulamadı."
                            else->"Sesli oturum kapatıldı."
                        },freeAfter=e.optString("reason") in setOf("session_limit","provider_unavailable","connection_failed","disabled"))
                    }
                }catch(_:Throwable){stop(id,"Sesli oturum başlatılamadı veya bağlantı kesildi.")}
            }
            override fun onFailure(ws:WebSocket,t:Throwable,response:Response?){
                stop(id,if(response?.code in listOf(401,403,429))"Gemini Live ücretsiz kota veya erişim sınırı."else"Gemini Live bağlantısı kurulamadı.",freeAfter=true)
            }
            override fun onClosed(ws:WebSocket,code:Int,reason:String){stop(id,"Sesli oturum kapatıldı.")}
        }
        try{
            val ws=api.realtimeSocket(session,voice,listener)
            synchronized(gate){if(valid(id))socket=ws else ws.cancel()}
            main.postDelayed({if(valid(id)&&synchronized(gate){!connected})stop(id,"Bağlantı süresi doldu.",freeAfter=true)},17000)
        }catch(_:Exception){stop(id,"Kişisel oturum sona erdi veya bağlantı hazır değil.")}
    }
}
@Composable internal fun Realtime621Dialog(activity:ComponentActivity,api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onUseFree:(Boolean)->Unit,fixtureStatus:(suspend ()->JSONObject)?=null,onCommandAccepted:(OwnerIngressReply)->Unit){
    val latestAccepted by rememberUpdatedState(onCommandAccepted)
    val controller=remember(activity,session.identityKey){Realtime621Controller(activity,api,session){latestAccepted(it)}}
    var status by remember(session.identityKey){mutableStateOf<Realtime621Status?>(null)}
    var checked by remember{mutableStateOf(false)}
    var voice by remember{mutableStateOf("Kore")}
    var selecting by remember{mutableStateOf(false)}
    var denied by remember{mutableStateOf(false)}
    var handedOff by remember(session.identityKey){mutableStateOf(false)}
    fun routeLocal(){if(!handedOff){handedOff=true;controller.destroy();onUseFree(false)}}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(ok&&status!=null)controller.start(voice)else denied=true}
    LaunchedEffect(session.identityKey){
        val response=try{if(BuildConfig.DEBUG&&fixtureStatus!=null)fixtureStatus.invoke()else api.realtimeStatus(session)}catch(e:CancellationException){throw e}catch(_:Exception){null}
        if(handedOff)return@LaunchedEffect
        status=response?.let{parseStatus621(it)}
        status?.let{if(voice !in it.voices)voice=it.voices.first()}
        checked=true
        // No Gemini Live on this server: open the working free voice chat at once instead of a screen that cannot start.
        if(status==null)routeLocal()
    }
    // The UI must hand off even if device authentication renewal or DNS is slow.
    // No microphone starts on fallback; the owner chooses a local turn explicitly.
    LaunchedEffect(session.identityKey){delay(3500);if(!checked&&!controller.active)routeLocal()}
    LaunchedEffect(controller.handover){if(controller.handover)routeLocal()}
    fun end(){controller.destroy();onClose()}
    DisposableEffect(controller,activity){val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP)controller.end("Uygulama arka plana geçti; sesli oturum kapatıldı.")};activity.lifecycle.addObserver(observer);onDispose{activity.lifecycle.removeObserver(observer);controller.destroy()}}
    val summary="Mikrofon yalnız oturum boyunca dinler. Ses Google Gemini'ye iletilir; ücretsiz planda içerikler geliştirme ve inceleme için kullanılabilir. Ücretli modele geçilmez."
    val disclosure="Konuşmanın tamamlanmasını sunucu algılar. Ses doğrulaması açıksa yalnızca tamamlanmış, sahibine ait doğrulanmış konuşma iletilir; bu nedenle yanıt ve söz kesme biraz gecikir. Mikrofon yalnız oturum boyunca dinler; ses Google Gemini'ye gönderilir. APEX ses kaydı saklamaz; Google ücretsiz planda içerikleri geliştirme ve inceleme için kullanabilir. Yalnız doğrulanmış Google ücretsiz planı. Oturum en fazla "+(status?.seconds?:300)+" saniye. Ücretsiz kota veya oturum sınırında Android ücretsiz sesli moduna geçilir. Ücretli modele geçilmez. Emirler aynı görev yönlendiricisinden geçer; kabul edilen emir için cihazda varsa çevrimdışı Türkçe ses kullanılır. Mikrofonu kapatmak yeni ses girişini durdurur, gelen yanıt sesini kapatmaz."
    Dialog(onDismissRequest={end()},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Voice627Shell(mode="Gemini Live · Ücretsiz",phase=controller.phase,
            status=if(!checked)"Erişim kontrol ediliyor…"else if(status==null)"Gemini Live henüz etkin değil"else if(controller.muted)"Mikrofon kapalı"else controller.detail,
            active=controller.active,muted=controller.muted,onClose={end()},
            onStart={denied=false;if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)controller.start(voice)else permission.launch(Manifest.permission.RECORD_AUDIO)},
            startLabel="Ücretsiz Gemini Live başlat",canStart=status!=null&&checked,
            onMute=if(controller.ready){{controller.toggleMute()}}else null,
            choice=realtime621Voices.firstOrNull{it.first==voice}?.second?:voice,onChoice={selecting=true},
            secondaryLabel="Ücretsiz Android sesli sohbet",onSecondary={routeLocal()},
            effect=controller.effectText,consentSummary=summary,disclosure=disclosure,denied=denied)
    }
    if(selecting)AlertDialog(onDismissRequest={selecting=false},title={Text("Ses seç")},text={Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())){
        val allowed=status?.voices?:realtime621Voices.map{it.first}.toSet()
        realtime621Voices.filter{it.first in allowed}.forEach{(id,label)->TextButton(onClick={voice=id;selecting=false},modifier=Modifier.fillMaxWidth()){Text(label+(if(voice==id)"  ✓"else""))}}
    }},confirmButton={TextButton(onClick={selecting=false}){Text("Kapat")}})
}
