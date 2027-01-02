package com.apex.app
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

internal data class Voice619Turn(val role:String,val text:String)
private enum class Voice619Phase{IDLE,PREPARING,LISTENING,TRANSCRIBING,THINKING,SPEAKING,PAUSED}
private class Voice619Controller(private val activity:ComponentActivity,private val scope:CoroutineScope,private val reply:suspend(List<Voice619Turn>)->String){
 var phase by mutableStateOf(Voice619Phase.IDLE);private set
 var detail by mutableStateOf("Hazır");private set
 var heard by mutableStateOf("");private set
 var answer by mutableStateOf("");private set
 var level by mutableStateOf(0f);private set
 private val main=Handler(Looper.getMainLooper());private var recognizer:SpeechRecognizer?=null;private var tts:TextToSpeech?=null
 private var ttsReady=false;private var ttsFailed=false;private var closed=false;private var epoch=0L;private var request:Job?=null;private var silenceRetries=0;private val turns=mutableListOf<Voice619Turn>()
 private var barge:BargeInCapture702?=null
 private fun valid(id:Long)=!closed&&id==epoch
 private fun dropBarge(){val old=barge;barge=null;old?.close()}
 /** The answer stops as soon as the person starts to talk. This only notices a voice: nothing is kept, sent or recognised here. */
 private fun watchVoice(id:Long){
  dropBarge();val watch=BargeInCapture702(activity,brief=true,onBarge={main.post{if(valid(id)&&phase==Voice619Phase.SPEAKING)interrupt()}},detectOnly=true);barge=watch
  scope.launch{try{withContext(Dispatchers.IO){watch.capture()?.fill(0)}}catch(e:CancellationException){throw e}catch(_:Exception){}finally{watch.close();if(barge===watch)barge=null}}
 }
 private fun dropRecognizer(){val old=recognizer;recognizer=null;runCatching{old?.cancel()};runCatching{old?.destroy()}}
 private fun invalidate(){++epoch;dropBarge();request?.cancel();request=null;dropRecognizer();runCatching{tts?.stop()};level=0f}
 fun pause(message:String="Duraklatıldı"){if(closed)return;invalidate();phase=Voice619Phase.PAUSED;detail=message}
 fun stop(){if(closed)return;closed=true;invalidate();turns.clear();heard="";answer="";runCatching{tts?.shutdown()};tts=null;ttsReady=false;main.removeCallbacksAndMessages(null)}
 fun begin(){
  if(closed||phase !in setOf(Voice619Phase.IDLE,Voice619Phase.PAUSED))return
  if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){pause("Mikrofon izni gerekli.");return}
  if(!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){pause("Uygulamaya dön ve devam et.");return}
  silenceRetries=0;if(ttsFailed){runCatching{tts?.shutdown()};tts=null;ttsFailed=false};if(ttsReady){listen();return}
  phase=Voice619Phase.PREPARING;detail="Türkçe ses hazırlanıyor…"
  if(tts==null)try{tts=TextToSpeech(activity.applicationContext){status->main.post{
   if(closed)return@post;val engine=tts
   if(status!=TextToSpeech.SUCCESS||engine==null){ttsFailed=true;ttsReady=false;pause("Android seslendirme motoru bulunamadı.");return@post}
   val language=runCatching{engine.setLanguage(Locale.forLanguageTag("tr-TR"))}.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
   if(language==TextToSpeech.LANG_NOT_SUPPORTED||language==TextToSpeech.LANG_MISSING_DATA){ttsFailed=true;ttsReady=false;pause("Türkçe ses verisini Android ayarlarından yükle.");return@post}
   runCatching{engine.voices?.firstOrNull{it.locale.language=="tr"&&!it.isNetworkConnectionRequired}?.let{engine.setVoice(it)}}
   engine.setOnUtteranceProgressListener(object:UtteranceProgressListener(){override fun onStart(utteranceId:String?){};override fun onDone(utteranceId:String?){main.post{if(utteranceId=="voice619:$epoch:last"&&!closed&&phase==Voice619Phase.SPEAKING)rearm()}};@Deprecated("Android callback") override fun onError(utteranceId:String?){main.post{if(utteranceId?.startsWith("voice619:$epoch:")==true&&!closed)pause("Yanıt okunamadı. Devam ederek yeniden deneyebilirsin.")}}})
   ttsReady=true;if(phase==Voice619Phase.PREPARING)listen()
  }}}catch(_:Exception){ttsFailed=true;pause("Android seslendirme başlatılamadı.")}
 }
 fun interrupt(){if(closed)return;invalidate();phase=Voice619Phase.PREPARING;detail="Seni dinlemeye hazırlanıyor…";silenceRetries=0;rearm()}
 private fun rearm(){if(closed)return;dropBarge();val id=epoch;phase=Voice619Phase.PREPARING;detail="Seni dinlemeye hazırlanıyor…";main.postDelayed({if(valid(id)&&phase==Voice619Phase.PREPARING)listen()},350)}
 private fun listen(){
  if(closed)return;if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){pause("Mikrofon izni gerekli.");return}
  if(!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){pause("Uygulamaya dön ve devam et.");return}
  if(!ttsReady){pause("Türkçe seslendirme hazır değil.");return}
  val id=++epoch;dropRecognizer();heard="";level=0f
  try{
   val onDevice=Build.VERSION.SDK_INT>=31&&SpeechRecognizer.isOnDeviceRecognitionAvailable(activity)
   if(!onDevice&&!SpeechRecognizer.isRecognitionAvailable(activity)){pause("Android ses tanıma hizmeti bulunamadı.");return}
   val rec=if(onDevice&&Build.VERSION.SDK_INT>=31)SpeechRecognizer.createOnDeviceSpeechRecognizer(activity)else SpeechRecognizer.createSpeechRecognizer(activity);recognizer=rec
   rec.setRecognitionListener(object:RecognitionListener{
    override fun onReadyForSpeech(params:Bundle?){if(valid(id)){phase=Voice619Phase.LISTENING;detail="Dinliyorum"}}
    override fun onBeginningOfSpeech(){if(valid(id)){phase=Voice619Phase.LISTENING;detail="Dinliyorum"}}
    override fun onRmsChanged(rmsdB:Float){if(valid(id))level=(rmsdB/10f).coerceIn(0f,1f)}
    override fun onBufferReceived(buffer:ByteArray?){}
    override fun onEndOfSpeech(){if(valid(id)){phase=Voice619Phase.TRANSCRIBING;detail="Sözlerin çözümleniyor…";level=0f}}
    override fun onError(error:Int){if(!valid(id))return;if(error==SpeechRecognizer.ERROR_NO_MATCH||error==SpeechRecognizer.ERROR_SPEECH_TIMEOUT){++epoch;dropRecognizer();if(micHeldByCall706(activity))pause(MIC_BUSY_706) else if(silenceRetries++<2)rearm()else pause("Seni duyamadım. Devam'a dokun.")}else pause(when(error){SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS->"Mikrofon izni gerekli.";SpeechRecognizer.ERROR_NETWORK,SpeechRecognizer.ERROR_NETWORK_TIMEOUT->"Android ses tanıma bağlantısı kesildi.";else->"Ses tanınamadı. Türkçe ses tanıma hizmetini kontrol et."})}
    override fun onResults(results:Bundle?){if(!valid(id))return;val text=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.take(1500).orEmpty();++epoch;dropRecognizer();level=0f;if(text.isBlank()){if(micHeldByCall706(activity))pause(MIC_BUSY_706) else if(silenceRetries++<2)rearm()else pause("Seni duyamadım. Devam'a dokun.");return};silenceRetries=0;heard=text;ask(text)}
    override fun onPartialResults(partialResults:Bundle?){if(valid(id))heard=partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.take(1500).orEmpty()}
    override fun onEvent(eventType:Int,params:Bundle?){}
   })
   phase=Voice619Phase.LISTENING;detail="Dinliyorum";rec.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);putExtra(RecognizerIntent.EXTRA_LANGUAGE,"tr-TR");putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true);putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1);putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)})
   main.postDelayed({if(valid(id)&&phase in setOf(Voice619Phase.LISTENING,Voice619Phase.TRANSCRIBING))pause("Dinleme süresi doldu. Devam'a dokun.")},35000)
  }catch(_:Exception){pause("Android ses tanıma başlatılamadı.")}
 }
 private fun ask(text:String){val id=epoch;phase=Voice619Phase.THINKING;detail="APEX yanıt hazırlıyor…";answer="";val user=Voice619Turn("user",text);var context=(turns+user).takeLast(9)
  while(context.size>1&&context.sumOf{it.text.toByteArray(Charsets.UTF_8).size+40}>6000)context=context.drop(minOf(2,context.size-1))
  request=scope.launch{try{val result=reply(context).trim().take(6000);if(!valid(id))return@launch;if(result.isBlank()){pause("Yanıt boş geldi. Yeniden deneyebilirsin.");return@launch};turns.add(user);turns.add(Voice619Turn("assistant",result));while(turns.size>10)turns.removeAt(0);answer=result;speak(result,id)}catch(e:CancellationException){throw e}catch(e:Exception){if(valid(id))pause(if(e is OwnerHttpError)ownerFailureText(e)else"Ücretsiz model yanıt veremedi. Devam ederek yeniden deneyebilirsin.")}}
 }
 private fun speak(text:String,id:Long){if(!valid(id))return;val engine=tts;if(engine==null||!ttsReady){pause("Seslendirme kullanılamıyor; yanıt ekranda.");return};phase=Voice619Phase.SPEAKING;detail="APEX konuşuyor"
  val maxChars=minOf(3000,TextToSpeech.getMaxSpeechInputLength()-64).coerceAtLeast(500);val short=if(text.length>maxChars)text.take(maxChars-48)+". Yanıtın devamı ekranda."else text
  val ok=runCatching{engine.speak(short,TextToSpeech.QUEUE_FLUSH,Bundle(),"voice619:$id:last")}.getOrDefault(TextToSpeech.ERROR);if(ok!=TextToSpeech.SUCCESS)pause("Yanıt okunamadı; yanıt ekranda.")else{watchVoice(id);main.postDelayed({if(valid(id)&&phase==Voice619Phase.SPEAKING)pause("Seslendirme duraklatıldı.")},180000)}
 }
}
@Composable internal fun Voice619Dialog(activity:ComponentActivity,onClose:()->Unit,autoStart:Boolean=false,showFreeLabel:Boolean=false,reply:suspend(List<Voice619Turn>)->String){
 val scope=rememberCoroutineScope();val latestReply by rememberUpdatedState(reply);val controller=remember(activity){Voice619Controller(activity,scope){latestReply(it)}}
 val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->if(granted)controller.begin()else controller.pause("Mikrofon izni verilmedi.")}
 fun start(){if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)controller.begin()else permission.launch(Manifest.permission.RECORD_AUDIO)}
 LaunchedEffect(autoStart){if(autoStart&&activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED&&activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))controller.begin()}
 fun close(){controller.stop();onClose()}
 DisposableEffect(controller,activity){val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_PAUSE||event==Lifecycle.Event.ON_STOP)controller.pause("Uygulamaya dön ve devam et.")};activity.lifecycle.addObserver(observer);onDispose{activity.lifecycle.removeObserver(observer);controller.stop()}}
 val phase=controller.phase
 // The new full screen is scoped to owner Test. Member/reviewer retains its existing voice UI.
 if(showFreeLabel){
  val stage=when(phase){Voice619Phase.IDLE->Voice627Phase.READY;Voice619Phase.PREPARING->Voice627Phase.CONNECTING;Voice619Phase.LISTENING->Voice627Phase.LISTENING;Voice619Phase.TRANSCRIBING,Voice619Phase.THINKING->Voice627Phase.THINKING;Voice619Phase.SPEAKING->Voice627Phase.SPEAKING;Voice619Phase.PAUSED->Voice627Phase.PAUSED}
  Dialog(onDismissRequest={close()},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
   Voice627Shell(mode="Android · Ücretsiz",phase=stage,status=controller.detail,active=phase!=Voice619Phase.IDLE,muted=phase==Voice619Phase.PAUSED,
     onClose={close()},onStart={start()},startLabel="Başlat",
     onMute=if(phase!=Voice619Phase.IDLE){{if(phase==Voice619Phase.PAUSED)start()else controller.pause("Mikrofon kapalı")}}else null,
     onInterrupt=if(phase in setOf(Voice619Phase.THINKING,Voice619Phase.SPEAKING)){{controller.interrupt()}}else null,
     heard=controller.heard,answer=controller.answer,level=controller.level,
     consentSummary="Android ses tanıma ve Türkçe seslendirme kullanılır. Çözümlenen metin yalnız ücretsiz modele gönderilir; cihazın ses hizmeti ağ bağlantısı kullanabilir.",
     disclosure="Mikrofon yalnız bu oturumda dinler. Android ses tanıma ve Türkçe seslendirme motoru kullanılır; cihazın ses hizmeti ağ bağlantısı kullanabilir. Çözümlenen metin hazır ücretsiz modele gönderilir. Sağlayıcının veri politikaları geçerlidir. Bu, Gemini Live bağlantısı değildir. Mikrofonu kapatmak bu modu duraklatır; ücretli modele geçilmez.")
  }
  return
 }
 val animated=rememberInfiniteTransition(label="voice619").animateFloat(0f,6.283f,infiniteRepeatable(tween(950),RepeatMode.Restart),label="wave").value
 val amplitude=when(phase){Voice619Phase.LISTENING->(.22f+controller.level*.78f).coerceIn(.22f,1f);Voice619Phase.SPEAKING->.85f;Voice619Phase.THINKING->.35f;else->.12f}
 Dialog(onDismissRequest={close()},properties=DialogProperties(usePlatformDefaultWidth=false)){Column(Modifier.fillMaxSize().background(Color(0xFF101114)).statusBarsPadding().navigationBarsPadding().padding(horizontal=24.dp,vertical=14.dp),horizontalAlignment=Alignment.CenterHorizontally){
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Spacer(Modifier.width(48.dp));Text(if(showFreeLabel)"Ücretsiz Android sesli iletişim"else "Sesli iletişim",color=Color.White,fontSize=21.sp,modifier=Modifier.weight(1f),textAlign=TextAlign.Center);IconButton(onClick={close()}){Icon(Icons.Default.Close,"Sesli oturumu kapat",tint=Color.White)}}
  Spacer(Modifier.weight(.65f));Box(Modifier.size(190.dp).background(Color(0xFF276EF1),CircleShape).semantics{contentDescription="Ses durumu: "+controller.detail},contentAlignment=Alignment.Center){Canvas(Modifier.width(116.dp).height(84.dp)){val n=9;val dx=size.width/n;repeat(n){i->val a=abs(sin(animated+i*.63f));val h=size.height*(.1f+amplitude*(.22f+.65f*a));val x=(i+.5f)*dx;drawLine(Color.White,Offset(x,size.height/2-h/2),Offset(x,size.height/2+h/2),strokeWidth=6.dp.toPx(),cap=StrokeCap.Round)}}}
  Spacer(Modifier.height(20.dp));Text(controller.detail,color=Color.White,fontSize=21.sp,textAlign=TextAlign.Center)
  Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top=16.dp),horizontalAlignment=Alignment.CenterHorizontally){if(controller.heard.isNotBlank())Text(controller.heard,color=Color(0xFFADB4C1),fontSize=15.sp,textAlign=TextAlign.Center);if(controller.answer.isNotBlank()){Spacer(Modifier.height(9.dp));Text(controller.answer,color=Color.White,fontSize=17.sp,textAlign=TextAlign.Center)};if(phase==Voice619Phase.IDLE)Text("Mikrofon yalnız bu oturumda dinler. Android ses tanıma ve Türkçe seslendirme motoru kullanılır; cihazın ses hizmeti ağ bağlantısı kullanabilir. Çözümlenen metin hazır ücretsiz modele gönderilir. Sağlayıcının veri politikaları geçerlidir. Bu, Gemini Live bağlantısı değildir.",color=Color(0xFFADB4C1),fontSize=14.sp,textAlign=TextAlign.Center)}
  when(phase){Voice619Phase.IDLE,Voice619Phase.PAUSED->Button(onClick={start()},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.Mic,null);Spacer(Modifier.width(8.dp));Text(if(phase==Voice619Phase.IDLE)"Başlat"else"Devam")};Voice619Phase.THINKING,Voice619Phase.SPEAKING->Button(onClick={controller.interrupt()},modifier=Modifier.fillMaxWidth()){Text("Yanıtı kes ve konuş")};else->Button(onClick={controller.pause()},modifier=Modifier.fillMaxWidth()){Text("Duraklat")}}
  TextButton(onClick={close()},modifier=Modifier.fillMaxWidth()){Text("Sesli oturumu bitir",color=Color.White)}
 }}
}
