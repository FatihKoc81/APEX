package com.apex.app
import android.Manifest
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*

private val phrases623=listOf("Hey APEX, bugün sana yeni bir görev vereceğim.","Benim konuştuğumu dikkatle dinle ve sözüm bitince cevap ver.","Yalnızca benim sesimle çalışmanı istiyorum.","Bugün güzel bir gün, birlikte işlerimizi tamamlayacağız.")
private fun rejection623(d:Speaker623Decision)=when(d){
    Speaker623Decision.TOO_SHORT->"Ses çok kısa. Birkaç kelimeyle tekrar konuş."
    Speaker623Decision.REPLAY->"Tekrarlanan ses kaydı algılandı. Canlı olarak tekrar söyle."
    Speaker623Decision.UNAVAILABLE->"Ses profili doğrulanamadı. Ayarlardan yeniden kaydet."
    else->"Ses sahibi doğrulanamadı veya ortam karışık. Sessizce tekrar konuş."
}
@Composable internal fun OwnerVoiceEnrollment623Dialog(activity:ComponentActivity,session:OwnerTestSession,onClose:()->Unit,onChanged:()->Unit){
    val scope=rememberCoroutineScope()
    var enrolled by remember(session.identityKey){mutableStateOf(OwnerVoiceProfileStore623.required(activity,session))}
    fun hasUsableProfile()=OwnerVoiceProfileStore623.load(activity,session)?.let{it.zero();true}?:false
    var usable by remember(session.identityKey){mutableStateOf(hasUsableProfile())}
    var replacing by remember{mutableStateOf(false)}
    var removeConfirm by remember{mutableStateOf(false)}
    var index by remember{mutableIntStateOf(0)}
    var detail by remember{mutableStateOf("Hazır")}
    var job by remember{mutableStateOf<Job?>(null)}
    var capture by remember{mutableStateOf<VoiceCapture623?>(null)}
    val vectors=remember{mutableListOf<FloatArray>()};val hashes=remember{mutableListOf<ByteArray>()}
    var valid by remember{mutableStateOf(true)}
    val latestClose by rememberUpdatedState(onClose);val latestChanged by rememberUpdatedState(onChanged)
    fun wipe(){vectors.forEach{it.fill(0f)};hashes.forEach{it.fill(0)};vectors.clear();hashes.clear()}
    fun cancel(){valid=false;capture?.close();job?.cancel();wipe();latestClose()}
    fun start(){
        if(!valid||job!=null||!session.usable()||index !in phrases623.indices||!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))return
        val rec=VoiceCapture623(activity);capture=rec;detail="Dinliyorum…"
        job=scope.launch{
            try{
                val result=withContext(Dispatchers.IO){
                    val pcm=rec.capture()?:return@withContext null
                    try{
                        if(pcm.size/2<40000||!quality623(pcm))return@withContext null
                        Speaker623Engine(activity).use{engine->engine.embedding(pcm) to speaker623Digest(pcm)}
                    }finally{pcm.fill(0)}
                }
                if(!valid){result?.first?.fill(0f);result?.second?.fill(0);return@launch}
                if(result==null){detail="Ses kısa veya ortam gürültülü. Cümleyi tekrar söyle.";return@launch}
                val (vector,hash)=result
                if(vectors.any{speaker623Cos(it,vector)<.48}||hashes.any{java.security.MessageDigest.isEqual(it,hash)}){
                    vector.fill(0f);hash.fill(0);detail="Ses önceki kayıtlarla uyuşmadı. Tekrar konuş.";return@launch
                }
                vectors.add(vector);hashes.add(hash);index++;detail=if(index==phrases623.size)"Dört örnek hazır. Etkinleştirmek için kaydet."else"Örnek alındı."
            }catch(e:CancellationException){throw e}catch(_:Throwable){detail="Cihazda ses doğrulama modeli başlatılamadı."}
            finally{rec.close();capture=null;job=null}
        }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(ok)start()else detail="Mikrofon izni verilmedi."}
    fun askMic(){if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)start()else permission.launch(Manifest.permission.RECORD_AUDIO)}
    DisposableEffect(session.identityKey){val observer=LifecycleEventObserver{_,e->if(e==Lifecycle.Event.ON_STOP)cancel()};activity.lifecycle.addObserver(observer);onDispose{valid=false;activity.lifecycle.removeObserver(observer);capture?.close();job?.cancel();wipe()}}
    AlertDialog(onDismissRequest={cancel()},title={Text("Yalnızca benim sesim")},text={
        Column(Modifier.heightIn(max=520.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(11.dp)){
            Text("Bu telefonda ses sahibini doğrulama. İsteğe bağlıdır; başka cihazlarda yeniden kayıt gerekir.")
            Text("Ham mikrofon kayıtları bellekte işlenir ve silinir. Yalnızca sayısal ses profili Android Keystore ile şifrelenir. Buluta biyometrik profil gönderilmez.")
            Text("Bu özellik başka konuşanları ve TV sesini azaltmaya çalışır; gürültü, benzer ses, taklit ve karışan konuşmalarda kusursuz değildir. Yaklaşık 1,6 saniyeden kısa, 10 saniyeden uzun veya belirsiz cümleleri tekrar ister. Gizli oturumda ve ücretsiz yedekte de geçerlidir.")
            if(enrolled&&!replacing){
                Text(if(usable)"Ses doğrulaması açık."else"Ses doğrulaması zorunlu; kayıtlı profil açılamadı. Yeniden kaydet veya filtreyi açıkça kapat.")
                OutlinedButton(onClick={replacing=true;index=0;detail="Hazır";wipe()},modifier=Modifier.fillMaxWidth()){Text("Sesimi yeniden kaydet")}
                TextButton(onClick={removeConfirm=true}){Text("Ses profilini sil ve filtreyi kapat")}
            }else if(index<phrases623.size){
                Text("Örnek ${index+1} / ${phrases623.size}",style=MaterialTheme.typography.titleMedium)
                Text(phrases623[index])
                Text(detail)
                Button(enabled=job==null,onClick={askMic()},modifier=Modifier.fillMaxWidth()){Text("Cümleyi kaydet")}
            }else{
                Text(detail)
                Button(enabled=job==null,onClick={
                    val profile=createOwnerVoiceProfile623(vectors,hashes)
                    if(profile==null){detail="Ses örnekleri tutarlı değil. Yeniden kaydet.";index=0;wipe()}
                    else{val ok=OwnerVoiceProfileStore623.save(activity,session,profile);profile.zero();if(ok){enrolled=true;usable=true;replacing=false;wipe();latestChanged()}else{enrolled=OwnerVoiceProfileStore623.required(activity,session);usable=hasUsableProfile();detail="Profil şifrelenemedi. Ses doğrulaması güvenli biçimde engellendi; yeniden dene.";latestChanged()}}
                },modifier=Modifier.fillMaxWidth()){Text("Ses doğrulamasını etkinleştir")}
            }
        }
    },confirmButton={TextButton(onClick={cancel()}){Text("Kapat")}})
    if(removeConfirm)AlertDialog(onDismissRequest={removeConfirm=false},title={Text("Ses profilini sil?")},text={Text("Şifreli profil silinir; mikrofon yeniden normal çalışır.")},confirmButton={TextButton(onClick={removeConfirm=false;if(OwnerVoiceProfileStore623.remove(activity,session)){enrolled=false;usable=false;replacing=false;index=0;wipe();latestChanged()}else detail="Profil silinemedi; filtre açık kalır."}){Text("Sil")}},dismissButton={TextButton(onClick={removeConfirm=false}){Text("Vazgeç")}})
}
internal suspend fun verifiedTurkish623(activity:android.content.Context,session:OwnerTestSession,capture:VoiceCapture623,shortWords:((ByteArray)->String?)?=null,onCaptured:()->Unit={}):Pair<String?,String?> = withContext(Dispatchers.IO){
    val profile=OwnerVoiceProfileStore623.load(activity,session)?:return@withContext null to "Ses profilini açamadım. Ayarlardan yeniden kaydet."
    val pcm=try{capture.capture()}catch(e:CancellationException){profile.zero();capture.close();throw e}catch(_:Throwable){profile.zero();capture.close();return@withContext null to "Mikrofon başlatılamadı. Mesaj gönderilmedi."}
    if(pcm==null){profile.zero();capture.close();return@withContext null to "Konuşma algılanmadı; mesaj gönderilmedi."}
    try{
        onCaptured()
        // Too short to verify whose voice it is: only the fixed command words are accepted, never a question.
        if(shortWords!=null&&pcm.size/2<SPEAKER_623_MIN_SAMPLES){
            val word=shortWords(pcm)
            return@withContext if(word!=null)word to null else null to rejection623(Speaker623Decision.TOO_SHORT)
        }
        val result=Speaker623Engine(activity).use{e->OwnerSpeakerVerifier623(profile,e).use{v->v.verify(pcm)}}
        if(result!=Speaker623Decision.ACCEPT)return@withContext null to rejection623(result)
        if(!session.usable())return@withContext null to "Oturum sona erdi."
        val text=TurkishOffline623.transcribe(activity,pcm)
        if(text.isBlank())null to "Konuşma çözümlenemedi; mesaj gönderilmedi." else text to null
    }catch(_:Throwable){null to "Çevrimdışı doğrulama veya Türkçe ses tanıma kullanılamıyor. Mesaj gönderilmedi."}
    finally{pcm.fill(0);profile.zero();capture.close()}
}
@Composable internal fun OwnerVerifiedDictation623Dialog(activity:ComponentActivity,session:OwnerTestSession,onClose:()->Unit,onSubmit:(String)->Unit){
    val scope=rememberCoroutineScope();var detail by remember{mutableStateOf("Mikrofon hazırlanıyor…")};var job by remember{mutableStateOf<Job?>(null)}
    var capture by remember{mutableStateOf<VoiceCapture623?>(null)};var closed by remember{mutableStateOf(false)}
    var level by remember{mutableStateOf(0f)};var processing by remember{mutableStateOf(false)};var failed by remember{mutableStateOf(false)};var needsSettings by remember{mutableStateOf(false)};var requesting by remember{mutableStateOf(false)}
    val latestClose by rememberUpdatedState(onClose);val latestSubmit by rememberUpdatedState(onSubmit)
    fun cancel(){if(closed)return;closed=true;capture?.close();job?.cancel();latestClose()}
    fun finish(){if(closed||processing||capture==null)return;processing=true;level=0f;detail="Kayıtlı ses doğrulanıyor…";capture?.finish()}
    fun start(){
        if(closed||job!=null||requesting)return
        if(!session.usable()||!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){failed=true;detail="Oturumu kontrol edip yeniden dene.";return}
        failed=false;processing=false;level=0f
        val rec=VoiceCapture623(activity){value->activity.runOnUiThread{if(!closed&&!processing&&capture!=null)level=value}}
        capture=rec;detail="Dinliyorum…"
        job=scope.launch{
            try{
                val (text,error)=verifiedTurkish623(activity,session,rec){activity.runOnUiThread{if(!closed&&capture===rec){processing=true;level=0f;detail="Kayıtlı ses doğrulanıyor…"}}}
                if(closed)return@launch
                if(text!=null&&session.usable()){closed=true;latestClose();latestSubmit(text)}
                else{failed=true;detail=error?:"Ses doğrulanamadı."}
            }catch(e:CancellationException){throw e}catch(_:Throwable){failed=true;detail="Ses doğrulama tamamlanamadı. Mesaj gönderilmedi."}
            finally{rec.close();capture=null;job=null;processing=false;level=0f}
        }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->requesting=false;if(!closed){if(ok)start()else{needsSettings=micAction648(activity)==MicAction648.SETTINGS;failed=true;detail=if(needsSettings)"Mikrofon kapalı. Android ayarlarından izin ver."else"Mikrofon izni verilmedi."}}}
    fun ask(){if(closed||requesting||job!=null)return;failed=false;when(micAction648(activity)){MicAction648.START->start();MicAction648.REQUEST->{requesting=true;OwnerVoiceConsent648.markRequested(activity);runCatching{permission.launch(Manifest.permission.RECORD_AUDIO)}.onFailure{requesting=false;failed=true;detail="Mikrofon izni açılamadı."}};MicAction648.SETTINGS->{needsSettings=true;failed=true;detail="Mikrofon kapalı. Android ayarlarından izin ver."}}}
    LaunchedEffect(Unit){ask()}
    DisposableEffect(session.identityKey){val o=LifecycleEventObserver{_,e->if(e==Lifecycle.Event.ON_STOP&&!requesting)cancel()};activity.lifecycle.addObserver(o);onDispose{closed=true;activity.lifecycle.removeObserver(o);capture?.close();job?.cancel()}}
    Dictation627Panel(detail,"",level,job!=null&&!processing,processing,failed&&job==null,true,{cancel()},{finish()},{if(needsSettings){cancel();openMicSettings648(activity)}else ask()},retryLabel=if(needsSettings)"Mikrofon ayarları"else"Tekrar konuş")
}
@Composable internal fun OwnerVerifiedVoice623Dialog(activity:ComponentActivity,session:OwnerTestSession,autoStart:Boolean,onClose:()->Unit,reply:suspend(List<Voice619Turn>)->String){
    val scope=rememberCoroutineScope();var detail by remember{mutableStateOf("Sadece kayıtlı ses dinlenir.")}
    var heard by remember{mutableStateOf("")};var answer by remember{mutableStateOf("")}
    var job by remember{mutableStateOf<Job?>(null)};var capture by remember{mutableStateOf<VoiceCapture623?>(null)};var closed by remember{mutableStateOf(false)};var speaking by remember{mutableStateOf(false)}
    var started by remember{mutableStateOf(false)};var muted by remember{mutableStateOf(false)}
    var resumeWhenIdle by remember{mutableStateOf(false)};var phase by remember{mutableStateOf(Voice627Phase.READY)}
    var tts by remember{mutableStateOf<TextToSpeech?>(null)};var ttsReady by remember{mutableStateOf(false)}
    val latestClose by rememberUpdatedState(onClose);val latestReply by rememberUpdatedState(reply);val main=remember{Handler(Looper.getMainLooper())}
    val turns=remember{mutableListOf<Voice619Turn>()}
    fun cancel(){if(closed)return;closed=true;resumeWhenIdle=false;capture?.close();job?.cancel();runCatching{tts?.stop()};runCatching{tts?.shutdown()};turns.clear();latestClose()}
    fun paused(message:String){
        started=true;muted=true;resumeWhenIdle=false;phase=Voice627Phase.PAUSED;detail=message
        capture?.close();job?.cancel();runCatching{tts?.stop()};speaking=false
    }
    fun start(){
        if(closed||muted||job!=null||!session.usable()||!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))return
        started=true;runCatching{tts?.stop()};speaking=false
        val rec=VoiceCapture623(activity);capture=rec;detail="Kayıtlı ses dinleniyor…";phase=Voice627Phase.LISTENING
        job=scope.launch{
            try{
                val (text,error)=verifiedTurkish623(activity,session,rec)
                if(closed||muted)return@launch
                if(text==null){muted=true;phase=Voice627Phase.PAUSED;detail=error?:"Tekrar konuş.";return@launch}
                if(!session.usable())return@launch;heard=text;detail="Yanıt hazırlanıyor…";phase=Voice627Phase.THINKING
                val current=(turns+Voice619Turn("user",text)).takeLast(9)
                val result=latestReply(current)
                if(closed||muted)return@launch
                answer=result;turns.clear();turns.addAll(current)
                if(answer.isNotBlank())turns.add(Voice619Turn("assistant",answer))
                if(ttsReady&&answer.isNotBlank()){
                    speaking=true;phase=Voice627Phase.SPEAKING;detail="APEX konuşuyor"
                    val rc=runCatching{tts?.speak(answer.take(2400),TextToSpeech.QUEUE_FLUSH,android.os.Bundle(),"owner_voice_623")}.getOrNull()
                    if(rc!=TextToSpeech.SUCCESS){speaking=false;muted=true;phase=Voice627Phase.PAUSED;detail="Yanıt hazır; metni okuyabilirsin."}
                }else{muted=true;phase=Voice627Phase.PAUSED;detail="Yanıt hazır; çevrimdışı Türkçe ses yoksa metni oku."}
            }catch(e:CancellationException){throw e}catch(_:Throwable){if(!closed&&!muted){muted=true;phase=Voice627Phase.PAUSED;detail="Ücretsiz yanıt alınamadı."}}
            finally{rec.close();if(capture===rec){capture=null;job=null}}
        }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(ok&&!muted&&!closed)start()else if(!closed)paused("Mikrofon izni verilmedi.")}
    fun ask(){if(closed||muted)return;started=true;if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)start()else permission.launch(Manifest.permission.RECORD_AUDIO)}
    fun toggle(){if(muted){muted=false;resumeWhenIdle=true;phase=Voice627Phase.CONNECTING;detail="Dinlemeye hazırlanıyor…"}else paused("Mikrofon kapalı")}
    fun interrupt(){runCatching{tts?.stop()};speaking=false;resumeWhenIdle=true}
    LaunchedEffect(resumeWhenIdle,job){if(resumeWhenIdle&&job==null&&!closed&&!muted){resumeWhenIdle=false;ask()}}
    LaunchedEffect(Unit){
        runCatching{tts=TextToSpeech(activity.applicationContext){status->main.post{
            if(closed){tts?.shutdown();return@post}
            if(status==TextToSpeech.SUCCESS){val voice=tts?.voices?.firstOrNull{it.locale.language=="tr"&&!it.isNetworkConnectionRequired}
                if(voice!=null&&tts?.setVoice(voice)==TextToSpeech.SUCCESS){ttsReady=true;tts?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                    override fun onStart(id:String?){};override fun onDone(id:String?){main.post{if(!closed&&!muted&&speaking){speaking=false;detail="Tekrar konuşabilirsin.";resumeWhenIdle=true}}}
                    @Deprecated("Android callback") override fun onError(id:String?){main.post{if(!closed&&!muted){speaking=false;muted=true;phase=Voice627Phase.PAUSED;detail="Ses okunamadı."}}}
                })}
            }
        }}}
        if(autoStart)ask()
    }
    DisposableEffect(session.identityKey){val observer=LifecycleEventObserver{_,e->if(e==Lifecycle.Event.ON_STOP)cancel()};activity.lifecycle.addObserver(observer);onDispose{closed=true;resumeWhenIdle=false;activity.lifecycle.removeObserver(observer);capture?.close();job?.cancel();runCatching{tts?.stop()};runCatching{tts?.shutdown()};turns.clear()}}
    androidx.compose.ui.window.Dialog(onDismissRequest={cancel()},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Voice627Shell(mode="Android · Kayıtlı ses · Ücretsiz",phase=phase,status=detail,active=started,muted=muted,
            onClose={cancel()},onStart={ask()},startLabel="Başlat",
            onMute=if(started){{toggle()}}else null,onInterrupt=if(speaking&&!muted){{interrupt()}}else null,
            heard=heard,answer=answer,
            consentSummary="Yalnız kayıtlı ses çevrimdışı doğrulanır; doğrulanmış metin ücretsiz APEX'e gönderilir.",
            disclosure="Çevrimdışı ses doğrulama ve Türkçe dikte kullanılır; doğrulanmış metin ücretsiz APEX yönlendiricisine gider. Başka sesler gönderilmez. Kısa/karışık cümlelerde tekrar gerekebilir. Mikrofonu kapatmak bu modu duraklatır; ücretli modele geçilmez.")
    }
}
