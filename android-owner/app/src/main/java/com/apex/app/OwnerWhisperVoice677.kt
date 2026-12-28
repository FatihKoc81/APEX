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
@Composable internal fun OwnerWhisperVoice677Dialog(activity:ComponentActivity,api:OwnerTestApi,session:OwnerTestSession,speakerProtected:Boolean,onClose:()->Unit,fixtureStatus:(suspend ()->JSONObject)?=null,reply:suspend(List<Voice619Turn>)->String){
    val scope=rememberCoroutineScope();val latestReply by rememberUpdatedState(reply);val latestClose by rememberUpdatedState(onClose);val main=remember{Handler(Looper.getMainLooper())}
    var checked by remember{mutableStateOf(false)};var whisperReady by remember{mutableStateOf(false)}
    var phase by remember{mutableStateOf(Voice627Phase.READY)};var detail by remember{mutableStateOf("Ücretsiz bağlantı denetleniyor…")}
    var heard by remember{mutableStateOf("")};var answer by remember{mutableStateOf("")};var capture by remember{mutableStateOf<VoiceCapture623?>(null)}
    var job by remember{mutableStateOf<Job?>(null)};var tts by remember{mutableStateOf<TextToSpeech?>(null)};var ttsReady by remember{mutableStateOf(false)}
    var overlap by remember{mutableStateOf<VoiceCapture623?>(null)};var overlapJob by remember{mutableStateOf<Job?>(null)};var overlapTried by remember{mutableStateOf(false)};var effect by remember{mutableStateOf("")}
    var closed by remember{mutableStateOf(false)};var active by remember{mutableStateOf(false)};var autoNext by remember{mutableStateOf(false)}
    val turns=remember{mutableListOf<Voice619Turn>()}
    fun stop(message:String){autoNext=false;overlap?.close();overlapJob?.cancel();capture?.close();job?.cancel();runCatching{tts?.stop()};active=false;phase=Voice627Phase.READY;detail=message}
    fun close(){if(closed)return;closed=true;stop("Oturum kapandı.");runCatching{tts?.shutdown()};turns.clear();latestClose()}
    fun start(preCaptured:ByteArray?=null){
        if(closed||!checked||job!=null||!session.usable()||!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){preCaptured?.fill(0);return}
        if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){preCaptured?.fill(0);return}
        active=true;autoNext=false;runCatching{tts?.stop()};phase=Voice627Phase.LISTENING;detail=if(speakerProtected)"Kayıtlı ses dinleniyor…" else "Konuş; sessizlikte gönderilir."
        val rec=VoiceCapture623(activity,brief=!speakerProtected,communication=true);capture=rec
        job=scope.launch{
            var pcm:ByteArray?=null
            try{
                val raw=preCaptured?:withContext(Dispatchers.IO){rec.capture()}
                pcm=raw
                if(raw==null||raw.isEmpty()){stop("Konuşma algılanmadı. Yeniden konuş.");return@launch}
                if(speakerProtected){
                    val profile=OwnerVoiceProfileStore623.load(activity,session)
                    if(profile==null){stop("Kayıtlı ses profili açılmadı; hiçbir ses gönderilmedi.");return@launch}
                    val passed=try{withContext(Dispatchers.IO){Speaker623Engine(activity).use{e->OwnerSpeakerVerifier623(profile,e).use{it.verify(raw)==Speaker623Decision.ACCEPT}}}}finally{profile.zero()}
                    if(!passed){stop("Ses sahibine ait olarak doğrulanmadı; hiçbir ses gönderilmedi.");return@launch}
                }
                if(closed||!active||!session.usable())return@launch
                phase=Voice627Phase.THINKING;detail=if(whisperReady)"Whisper Türkçe çözümlüyor…" else "Çevrimdışı Türkçe çözümleniyor…"
                val cloud=if(whisperReady)try{api.whisper677(session,raw,speakerProtected)}catch(e:CancellationException){throw e}catch(_:Exception){whisperReady=false;null}else null
                val text=cloud?:withContext(Dispatchers.IO){TurkishOffline623.transcribe(activity,raw)}
                if(closed||!active||!session.usable())return@launch
                if(text.isBlank()){stop("Konuşma çözümlenemedi; mesaj gönderilmedi.");return@launch}
                heard=text;detail=if(cloud!=null)"Whisper · Yanıt hazırlanıyor…" else "Cihazda çözüldü · Yanıt hazırlanıyor…"
                val current=(turns+Voice619Turn("user",text)).takeLast(9);val result=latestReply(current)
                if(closed||!active)return@launch
                answer=result;turns.clear();turns.addAll(current);if(answer.isNotBlank())turns.add(Voice619Turn("assistant",answer))
                if(ttsReady&&answer.isNotBlank()){
                    overlapTried=false;phase=Voice627Phase.SPEAKING;detail=if(cloud!=null)"Whisper · Türkçe yanıt" else "Cihazda çözüldü · Türkçe yanıt"
                    if(tts?.speak(answer.take(2400),TextToSpeech.QUEUE_FLUSH,Bundle(),"apex_whisper_677")!=TextToSpeech.SUCCESS)stop("Çevrimdışı ses yanıtı okunamadı. Metni okuyabilirsin.")
                }else stop("Çevrimdışı Türkçe ses bulunamadı. Metin hazır.")
            }catch(e:CancellationException){throw e}catch(_:Exception){if(!closed)stop("Ücretsiz sesli yanıt alınamadı. Ücretli modele geçilmedi.")}
            finally{pcm?.fill(0);rec.close();if(capture===rec){capture=null;job=null}}
        }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(ok)start()else stop("Mikrofon izni verilmedi.")}
    fun ask(){if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)start()else permission.launch(Manifest.permission.RECORD_AUDIO)}
    LaunchedEffect(session.identityKey){
        whisperReady=runCatching{whisperReady677(fixtureStatus?.invoke()?:api.call("GET","/owner-test/whisper/status",session))}.getOrDefault(false);checked=true
        detail=if(whisperReady)"Whisper ücretsiz yolu hazır; konuşarak başlat." else "Whisper doğrulanmadı; cihazda Türkçe ses tanıma kullanılacak."
        tts=TextToSpeech(activity.applicationContext){status->main.post{
            if(closed){tts?.shutdown();return@post}
            if(status==TextToSpeech.SUCCESS){
                val voice=tts?.voices?.firstOrNull{it.locale.language=="tr"&&!it.isNetworkConnectionRequired}
                if(voice!=null&&tts?.setVoice(voice)==TextToSpeech.SUCCESS){tts?.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());ttsReady=true;tts?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                    override fun onStart(id:String?){}
                    override fun onDone(id:String?){main.post{if(!closed&&active&&phase==Voice627Phase.SPEAKING){overlap?.close();overlapJob?.cancel();active=false;phase=Voice627Phase.READY;detail="Yeniden konuş.";autoNext=speakerProtected}}}
                    @Deprecated("Android callback") override fun onError(id:String?){main.post{if(!closed)stop("Türkçe ses okunamadı.")}}
                })}
            }
        }}
    }
    // Barge-in only during an explicitly started, enrolled session and only if the
    // actual AudioRecord session enabled hardware AEC. VAD stops playback promptly;
    // speaker identity still requires the entire utterance to pass local verification.
    LaunchedEffect(phase,job){
        if(speakerProtected&&active&&phase==Voice627Phase.SPEAKING&&job==null&&overlapJob==null&&!overlapTried&&!closed){
            overlapTried=true
            var interrupted=false
            val rec=VoiceCapture623(activity,communication=true,requireEchoCancellation=true,onVoiceActivity={main.post{
                if(!closed&&active&&phase==Voice627Phase.SPEAKING){interrupted=true;phase=Voice627Phase.LISTENING;detail="Yanıt kesildi; kayıtlı ses dinleniyor…";runCatching{tts?.stop()}}
            }})
            overlap=rec
            overlapJob=scope.launch{
                var pcm:ByteArray?=null
                try{pcm=withContext(Dispatchers.IO){rec.capture()}
                    if(interrupted&&active&&!closed&&pcm!=null&&pcm!!.isNotEmpty()){
                        val raw=pcm!!;pcm=null;start(raw)
                    }else if(interrupted&&!closed)stop("Konuşma doğrulanmadı. Yeniden konuş.")
                }catch(e:CancellationException){throw e}catch(_:Exception){if(!closed)effect="Eko önleme kullanılamıyor; yanıtı kes düğmesiyle konuş."}
                finally{pcm?.fill(0);rec.close();if(overlap===rec){overlap=null;overlapJob=null}}
            }
        }
    }
    LaunchedEffect(autoNext,job,overlapJob){if(autoNext&&job==null&&overlapJob==null&&!closed){autoNext=false;ask()}}
    DisposableEffect(session.identityKey){val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_PAUSE||event==Lifecycle.Event.ON_STOP)stop("Oturum duraklatıldı. Yeniden konuş.")};activity.lifecycle.addObserver(observer);onDispose{closed=true;activity.lifecycle.removeObserver(observer);stop("Oturum kapandı.");runCatching{tts?.shutdown()};turns.clear()}}
    Dialog(onDismissRequest={close()},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Voice627Shell(mode=if(whisperReady)"Whisper · Ücretsiz · Türkçe" else "Cihazda Türkçe · Ücretsiz",phase=phase,status=detail,active=active,onClose={close()},onStart={ask()},startLabel=if(speakerProtected)"Sesli sohbeti başlat"else"Konuş",canStart=checked&&job==null,onMute=if(active){{stop("Mikrofon durduruldu.")}}else null,onInterrupt=if(active&&phase==Voice627Phase.SPEAKING){{stop("Yanıt kesildi.");autoNext=true}}else null,heard=heard,answer=answer,effect=effect,
            consentSummary=if(speakerProtected)"Kayıtlı ses cihazda doğrulanır. Yalnız doğrulanmış ses ücretsiz Whisper'a gider; yanıt çevrimdışı Türkçe okunur." else "Konuş düğmesiyle en fazla 10 saniye ses ücretsiz Whisper'a gönderilir; çevrimdışı Türkçe yedek hazırdır.",
            disclosure="Mikrofon yalnız açık oturumda ve açık izinde kullanılır. Whisper için ses Cloudflare Workers AI'a aktarılır. APEX ham ses, ses profili veya Whisper transkripsiyonu sunucuda saklamaz. Kayıtlı ses profili varsa cihazda doğrulanır. Hata veya ücretsiz güvenlik sınırında ses cihazda çözümlenir; ücretli model yok. Türkçe çevrimdışı cihaz sesi kullanılır. Kayıtlı ses oturumunda donanım eko engellemesi çalışıyorsa konuşma algılanınca yanıt sesi kesilir. Kusursuz ses ayrımı garanti değildir. Bu Gemini Live veya tam çift yönlü ses değildir.")
    }
}
