package com.apex.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

internal const val WHISPER_677_MODEL="@cf/openai/whisper-large-v3-turbo"
internal fun whisperWav677(pcm:ByteArray):ByteArray{
    require(pcm.size in 3840..320000&&pcm.size%2==0)
    return ByteBuffer.allocate(44+pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply{
        put("RIFF".toByteArray(Charsets.US_ASCII));putInt(36+pcm.size);put("WAVEfmt ".toByteArray(Charsets.US_ASCII));putInt(16);putShort(1);putShort(1);putInt(16000);putInt(32000);putShort(2);putShort(16);put("data".toByteArray(Charsets.US_ASCII));putInt(pcm.size);put(pcm)
    }.array()
}
internal fun whisperReady677(j:JSONObject):Boolean=j.optBoolean("available")&&j.optString("state")=="ready"&&j.optString("model")==WHISPER_677_MODEL
internal suspend fun OwnerTestApi.whisper677(session:OwnerTestSession,pcm:ByteArray,verified:Boolean):String{
    val wav=whisperWav677(pcm)
    try{
        val json=call("POST","/owner-test/whisper/transcribe",session,JSONObject().put("approved",true).put("capture",if(verified)"locally_verified_speaker" else "push_to_talk").put("requestId",UUID.randomUUID().toString()).put("audio",Base64.encodeToString(wav,Base64.NO_WRAP)))
        require(json.optBoolean("free")&&json.optString("model")==WHISPER_677_MODEL)
        return json.getString("text").trim().also{require(it.isNotBlank()&&it.length<=4000)}
    }finally{wav.fill(0)}
}

/** Cloud STT for explicitly started bound turns, or locally verified enrolled turns.
 * On any error do not retry the cloud request, use local Turkish Vosk once.
 * TTS never chooses a network-required voice. No server voiceprint or recordings. */
internal fun voiceCloudAllowed691(explicitConsent:Boolean,statusChecked:Boolean,ready:Boolean)=explicitConsent&&statusChecked&&ready
@Composable internal fun OwnerWhisperVoice677Dialog(activity:ComponentActivity,api:OwnerTestApi,session:OwnerTestSession,speakerProtected:Boolean,onClose:()->Unit,fixtureStatus:(suspend ()->JSONObject)?=null,fixtureCapture:(suspend ()->ByteArray?)?=null,fixtureTranscribe:((ByteArray)->String)?=null,fixtureWhisper:(suspend (ByteArray)->String)?=null,reply:suspend(List<Voice619Turn>)->String){
    val scope=rememberCoroutineScope();val latestReply by rememberUpdatedState(reply);val latestClose by rememberUpdatedState(onClose);val main=remember{Handler(Looper.getMainLooper())}
    var checked by remember{mutableStateOf(false)};var whisperReady by remember{mutableStateOf(false)}
    var phase by remember{mutableStateOf(Voice627Phase.READY)};var detail by remember{mutableStateOf("Konuşabilirsin. Ücretsiz bağlantı arka planda denetleniyor…")}
    var heard by remember{mutableStateOf("")};var answer by remember{mutableStateOf("")};var capture by remember{mutableStateOf<VoiceCapture623?>(null)}
    var job by remember{mutableStateOf<Job?>(null)};var tts by remember{mutableStateOf<TextToSpeech?>(null)};var ttsReady by remember{mutableStateOf(false)}
    var ttsInitialized by remember{mutableStateOf(false)};var playbackId by remember{mutableStateOf<String?>(null)}
    var overlap by remember{mutableStateOf<BargeInCapture702?>(null)};var overlapJob by remember{mutableStateOf<Job?>(null)};var overlapTried by remember{mutableStateOf(false)};var effect by remember{mutableStateOf("")}
    var closed by remember{mutableStateOf(false)};var active by remember{mutableStateOf(false)};var autoNext by remember{mutableStateOf(false)}
    var pendingPermission by remember{mutableStateOf(false)};var pendingCloud by remember{mutableStateOf(false)};var needsSettings by remember{mutableStateOf(false)}
    var hasStarted by remember{mutableStateOf(false)};var turnCloud by remember{mutableStateOf(false)};var sessionCloudAllowed by remember{mutableStateOf(false)}
    var level by remember{mutableStateOf(0f)}
    val turns=remember{mutableListOf<Voice619Turn>()}
    fun stop(message:String){autoNext=false;overlap?.close();overlapJob?.cancel();capture?.close();job?.cancel();playbackId=null;runCatching{tts?.stop()};active=false;level=0f;phase=Voice627Phase.READY;detail=message}
    fun close(){if(closed)return;closed=true;pendingPermission=false;stop("Oturum kapandı.");runCatching{tts?.shutdown()};turns.clear();latestClose()}
    fun start(preCaptured:ByteArray?=null,cloudConsent:Boolean=false){
        if(closed||job!=null||!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){preCaptured?.fill(0);return}
        if(!session.usable()){preCaptured?.fill(0);stop("Kişisel oturum sona erdi. Google ile yeniden giriş yap.");return}
        if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){preCaptured?.fill(0);stop("Mikrofon izni kapalı; yeniden izin ver.");return}
        if(preCaptured==null&&micHeldByCall706(activity)){stop(MIC_BUSY_706);return}
        // Freeze transport choice at explicit start. A slow status result must not turn a local-only utterance into an upload.
        val useWhisper=voiceCloudAllowed691(cloudConsent,checked,whisperReady)
        sessionCloudAllowed=cloudConsent;turnCloud=useWhisper;hasStarted=true;needsSettings=false
        active=true;autoNext=false;playbackId=null;runCatching{tts?.stop()};heard="";answer="";level=0f;phase=Voice627Phase.LISTENING
        detail=if(speakerProtected)"Kayıtlı ses dinleniyor…" else "Konuş; 1 saniye sessizlikte gönderilir."
        val rec=VoiceCapture623(activity,brief=!speakerProtected,communication=speakerProtected,onLevel={v->main.post{if(!closed&&active&&phase==Voice627Phase.LISTENING)level=v}})
        capture=rec
        job=scope.launch{
            var pcm:ByteArray?=null;var stage="capture"
            try{
                val raw=preCaptured?:if(BuildConfig.DEBUG&&fixtureCapture!=null)fixtureCapture.invoke()else withContext(Dispatchers.IO){rec.capture()}
                pcm=raw;level=0f
                if(raw==null||raw.isEmpty()){stop(if(rec.silencedByOther)MIC_BUSY_706 else "Konuşma algılanmadı. Yeniden konuş.");return@launch}
                if(speakerProtected){
                    stage="speaker"
                    val profile=OwnerVoiceProfileStore623.load(activity,session)
                    if(profile==null){stop("Kayıtlı ses profili açılmadı; hiçbir ses gönderilmedi.");return@launch}
                    val passed=try{withContext(Dispatchers.IO){Speaker623Engine(activity).use{e->OwnerSpeakerVerifier623(profile,e).use{it.verify(raw)==Speaker623Decision.ACCEPT}}}}finally{profile.zero()}
                    if(!passed){stop("Ses sahibine ait olarak doğrulanmadı; hiçbir ses gönderilmedi.");return@launch}
                }
                if(closed||!active||!session.usable())return@launch
                stage="recognition";phase=Voice627Phase.THINKING;detail=if(useWhisper)"Whisper Türkçe çözümlüyor…" else "Çevrimdışı Türkçe çözümleniyor…"
                val cloud=if(useWhisper)try{if(BuildConfig.DEBUG&&fixtureWhisper!=null)fixtureWhisper.invoke(raw)else api.whisper677(session,raw,speakerProtected)}catch(e:CancellationException){throw e}catch(_:Exception){whisperReady=false;turnCloud=false;null}else null
                val text=cloud?:withContext(Dispatchers.IO){if(BuildConfig.DEBUG&&fixtureTranscribe!=null)fixtureTranscribe.invoke(raw)else TurkishOffline623.transcribe(activity,raw)}
                if(closed||!active||!session.usable())return@launch
                if(text.isBlank()){stop("Konuşma çözümlenemedi; mesaj gönderilmedi.");return@launch}
                heard=text;detail=if(cloud!=null)"Whisper · Yanıt hazırlanıyor…" else "Cihazda çözüldü · Yanıt hazırlanıyor…"
                stage="response"
                val current=(turns+Voice619Turn("user",text)).takeLast(9);val result=latestReply(current)
                if(closed||!active)return@launch
                answer=result;turns.clear();turns.addAll(current);if(answer.isNotBlank())turns.add(Voice619Turn("assistant",answer))
                stage="tts"
                // Device TTS initializes asynchronously; allow a small local-only grace period.
                repeat(12){if(!ttsInitialized&&!closed&&active)delay(100)}
                if(closed||!active)return@launch
                if(ttsReady&&answer.isNotBlank()){
                    overlapTried=false;phase=Voice627Phase.SPEAKING;detail=if(cloud!=null)"Whisper · Türkçe yanıt" else "Cihazda çözüldü · Türkçe yanıt"
                    val id="apex_voice_691_"+UUID.randomUUID().toString();playbackId=id
                    if(tts?.speak(answer.take(2400),TextToSpeech.QUEUE_FLUSH,Bundle(),id)!=TextToSpeech.SUCCESS)stop("Çevrimdışı ses yanıtı okunamadı. Metni okuyabilirsin.")
                }else stop("Çevrimdışı Türkçe cihaz sesi bulunamadı. Metin hazır; Android metin okuma ayarlarından Türkçe sesi etkinleştir.")
            }catch(e:CancellationException){throw e}catch(e:Exception){if(!closed)stop(when(stage){
                "capture"->"Mikrofon başlatılamadı. Mikrofon iznini ve başka uygulamanın kullanmadığını kontrol et."
                "speaker"->"Cihazda ses doğrulaması başarısız; hiçbir ses gönderilmedi."
                "recognition"->"Cihazdaki Türkçe ses tanıma başlatılamadı. Mesaj gönderilmedi."
                "response"->ownerFailureText(e)+" Ücretli modele geçilmedi."
                else->"Türkçe ses okunamadı. Yanıt metni hazır."
            })}
            finally{pcm?.fill(0);rec.close();if(capture===rec){capture=null;job=null;level=0f}}
        }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->
        val requested=pendingPermission;val approved=pendingCloud;pendingPermission=false;pendingCloud=false
        if(!closed&&requested){if(ok)start(cloudConsent=approved)else{needsSettings=micAction648(activity)==MicAction648.SETTINGS;stop(if(needsSettings)"Mikrofon kapalı. Android ayarlarından izin ver."else"Mikrofon izni verilmedi; tekrar deneyebilirsin.")}}
    }
    fun ask(automatic:Boolean=false){
        if(closed||pendingPermission||job!=null)return
        hasStarted=true
        // Explicit action is required before using cloud speech. Enrolled automatic continuation retains only the chosen transport.
        val approved=if(automatic)sessionCloudAllowed else checked&&whisperReady
        when(micAction648(activity)){
            MicAction648.START->{needsSettings=false;start(cloudConsent=approved)}
            MicAction648.REQUEST->{pendingPermission=true;pendingCloud=approved;needsSettings=false;OwnerVoiceConsent648.markRequested(activity);runCatching{permission.launch(Manifest.permission.RECORD_AUDIO)}.onFailure{pendingPermission=false;pendingCloud=false;stop("Mikrofon izni açılamadı.")}}
            MicAction648.SETTINGS->{needsSettings=true;stop("Mikrofon kapalı. Android ayarlarından izin ver.");if(!automatic)openMicSettings648(activity)}
        }
    }
    // Status may complete after an explicit local turn; it affects only a future explicit action, never the active audio.
    LaunchedEffect(session.identityKey){
        val ready=try{whisperReady677(fixtureStatus?.invoke()?:api.call("GET","/owner-test/whisper/status",session))}catch(e:CancellationException){throw e}catch(_:Exception){false}
        if(closed)return@LaunchedEffect
        whisperReady=ready;checked=true
        if(!hasStarted&&!active)detail=if(ready)"Whisper ücretsiz yolu hazır; konuşarak başlat." else "Whisper doğrulanmadı; cihazda Türkçe ses tanıma kullanılacak."
    }
    // TTS initialization is separate from remote status and may not delay local capture.
    LaunchedEffect(session.identityKey,"tts691"){
        runCatching{tts=TextToSpeech(activity.applicationContext){status->main.post{
            if(closed){tts?.shutdown();return@post}
            if(status==TextToSpeech.SUCCESS){
                val voice=tts?.voices?.firstOrNull{it.locale.language=="tr"&&!it.isNetworkConnectionRequired}
                if(voice!=null&&tts?.setVoice(voice)==TextToSpeech.SUCCESS){tts?.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(if(speakerProtected)android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION else android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());ttsReady=true;tts?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                    override fun onStart(id:String?){}
                    override fun onDone(id:String?){main.post{if(!closed&&active&&phase==Voice627Phase.SPEAKING&&id!=null&&id==playbackId){playbackId=null;overlap?.close();overlapJob?.cancel();active=false;phase=Voice627Phase.READY;detail="Yeniden konuş.";autoNext=speakerProtected}}}
                    @Deprecated("Android callback") override fun onError(id:String?){main.post{if(!closed&&id!=null&&id==playbackId)stop("Türkçe ses okunamadı.")}}
                })}
            }
            ttsInitialized=true
        }}}.onFailure{ttsInitialized=true}
    }
    // The answer stops when the owner starts to talk, with or without an enrolled voice (2026-12-31). An enrolled voice is still
    // verified before anything is sent; the echo of the answer itself is told apart in BargeInDetector702.
    LaunchedEffect(phase,job){
        if(active&&phase==Voice627Phase.SPEAKING&&job==null&&overlapJob==null&&!overlapTried&&!closed){
            overlapTried=true
            var interrupted=false
            val rec=BargeInCapture702(activity,brief=!speakerProtected,onBarge={main.post{
                if(!closed&&active&&phase==Voice627Phase.SPEAKING){interrupted=true;playbackId=null;phase=Voice627Phase.LISTENING;detail="Seni dinliyorum…";runCatching{tts?.stop()}}
            }})
            overlap=rec
            overlapJob=scope.launch{
                var pcm:ByteArray?=null
                try{pcm=withContext(Dispatchers.IO){rec.capture()}
                    if(interrupted&&active&&!closed&&pcm!=null&&pcm!!.isNotEmpty()){
                        val raw=pcm!!;pcm=null;start(raw,sessionCloudAllowed)
                    }else if(interrupted&&!closed){stop("Seni dinliyorum…");autoNext=true}
                }catch(e:CancellationException){throw e}catch(_:Exception){if(!closed)effect="Mikrofon yanıt sırasında açılamadı; yanıtı kes düğmesiyle konuş."}
                finally{pcm?.fill(0);rec.close();if(overlap===rec){overlap=null;overlapJob=null}}
            }
        }
    }
    LaunchedEffect(autoNext,job,overlapJob){if(autoNext&&job==null&&overlapJob==null&&!closed){autoNext=false;ask(true)}}
    DisposableEffect(session.identityKey){val observer=LifecycleEventObserver{_,event->
        if(event==Lifecycle.Event.ON_STOP){pendingPermission=false;pendingCloud=false;stop("Oturum duraklatıldı. Yeniden konuş.")}
        else if(event==Lifecycle.Event.ON_PAUSE&&!pendingPermission)stop("Oturum duraklatıldı. Yeniden konuş.")
    };activity.lifecycle.addObserver(observer);onDispose{closed=true;pendingPermission=false;activity.lifecycle.removeObserver(observer);stop("Oturum kapandı.");runCatching{tts?.shutdown()};turns.clear()}}
    val displayCloud=if(active)turnCloud else checked&&whisperReady
    Dialog(onDismissRequest={close()},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Voice627Shell(mode=if(displayCloud)"Whisper · Ücretsiz · Türkçe" else "Cihazda Türkçe · Ücretsiz",phase=phase,status=detail,active=active,onClose={close()},onStart={ask()},startLabel=if(needsSettings)"Mikrofon ayarları"else if(speakerProtected)"Sesli sohbeti başlat"else"Konuş",canStart=job==null&&!pendingPermission,onMute=if(active){{stop("Mikrofon durduruldu.")}}else null,onInterrupt=if(active&&phase==Voice627Phase.SPEAKING){{stop("Yanıt kesildi.");autoNext=true}}else null,heard=heard,answer=answer,effect=effect,level=level,
            consentSummary=if(displayCloud){if(speakerProtected)"Kayıtlı ses cihazda doğrulanır. Yalnız doğrulanmış ses ücretsiz Whisper'a gider."else"Konuş düğmesiyle ve yanıtı bölerek konuştuğunda en fazla 10 saniye ses ücretsiz Whisper'a gönderilir."}else if(speakerProtected)"Ses cihazda doğrulanır ve Türkçe çözümlenir. Ham ses gönderilmez."else"Konuşman bu modda cihazda Türkçe çözümlenir. Yalnız metin, ücretsiz yanıt için APEX'e iletilir.",
            disclosure="Mikrofon yalnız açık oturumda ve açık izinde kullanılır. Whisper hazırken ve açık konuşma düğmesi seçildiğinde ses Cloudflare Workers AI'a aktarılabilir. Yerel mod sırasında ham ses aktarılmaz; sonradan gelen hazır durumu aktif konuşmanın yolunu değiştirmez. APEX ham ses veya ses profilini sunucuda saklamaz. Kayıtlı ses profili varsa cihazda doğrulanır. Hata veya ücretsiz güvenlik sınırında ses cihazda çözümlenir; ücretli model yok. Türkçe çevrimdışı cihaz sesi kullanılır. Yanıt okunurken mikrofon açık kalır; konuşmaya başladığında yanıt susar. Sen konuşana kadar duyulan ses telefondan çıkmaz ve saklanmaz. Kusursuz ses ayrımı garanti değildir. Bu Gemini Live veya tam çift yönlü ses değildir.")
    }
}
