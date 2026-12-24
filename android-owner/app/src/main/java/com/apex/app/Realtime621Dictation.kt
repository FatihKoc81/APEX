package com.apex.app
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay

/** Final text can be submitted once, never automatically after denial/empty/error/cancel. */
internal class Dictation621Turn {
    private var ended=false
    private var heard=false
    private var partialText=""
    private var quietAt:Long?=null
    private var loudObserved=false
    private var stopped=false
    fun beginSpeech(){if(!ended){heard=true;quietAt=null}}
    fun partial(text:String){if(!ended&&text.isNotBlank()){heard=true;partialText=text;quietAt=null}}
    fun rms(db:Float,now:Long):Boolean {
        if(ended||stopped||!heard||!db.isFinite())return false
        // The Android engine gets the 1000 ms silence hint. A secondary timer is
        // only used after clear speech and a nonblank partial, so quiet/unsupported
        // microphone readings alone cannot prematurely end a dictation.
        if(db>3f){loudObserved=true;quietAt=null;return false}
        if(!loudObserved||partialText.isBlank()||db>0f){quietAt=null;return false}
        if(quietAt==null)quietAt=now
        if(now-(quietAt?:now)>=1000){stopped=true;return true}
        return false
    }
    fun finish(value:String):String? {
        if(ended)return null;ended=true
        return value.trim().take(4000).takeIf{heard&&it.isNotBlank()}
    }
    fun cancel(){ended=true;partialText=""}
}
@Composable internal fun Dictation621Dialog(activity:ComponentActivity,onClose:()->Unit,onSubmit:(String)->Unit){
    var detail by remember{mutableStateOf("Mikrofon hazırlanıyor…")}
    var preview by remember{mutableStateOf("")}
    var recognizer by remember{mutableStateOf<SpeechRecognizer?>(null)}
    var started by remember{mutableStateOf(false)}
    var processing by remember{mutableStateOf(false)}
    var failed by remember{mutableStateOf(false)}
    var closed by remember{mutableStateOf(false)}
    var level by remember{mutableStateOf(0f)}
    var turn by remember{mutableStateOf(Dictation621Turn())};val closeLatest by rememberUpdatedState(onClose);val submitLatest by rememberUpdatedState(onSubmit)
    fun clean(){val r=recognizer;recognizer=null;started=false;processing=false;level=0f;runCatching{r?.cancel()};runCatching{r?.destroy()}}
    fun cancel(){if(closed)return;closed=true;turn.cancel();clean();closeLatest()}
    fun fail(message:String){if(closed)return;turn.cancel();clean();detail=message;preview="";failed=true}
    fun finalResult(text:String){
        if(!started||closed)return
        val final=turn.finish(text);clean()
        if(final!=null){closed=true;closeLatest();submitLatest(final)}else{detail="Konuşma algılanmadı; mesaj gönderilmedi.";preview="";failed=true}
    }
    fun finish(){if(!closed&&started&&!processing){processing=true;level=0f;detail="Sözlerin çözümleniyor…";runCatching{recognizer?.stopListening()}.onFailure{fail("Ses tanıma tamamlanamadı.")}}}
    fun start(){
        if(started||closed)return
        turn=Dictation621Turn();failed=false;preview="";detail="Mikrofon hazırlanıyor…"
        if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){fail("Mikrofon izni gerekli.");return}
        if(!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){fail("Uygulamaya dönüp yeniden dene.");return}
        try{
            val local=Build.VERSION.SDK_INT>=31&&SpeechRecognizer.isOnDeviceRecognitionAvailable(activity)
            if(!local&&!SpeechRecognizer.isRecognitionAvailable(activity)){fail("Android ses tanıma bulunamadı.");return}
            val r=if(local&&Build.VERSION.SDK_INT>=31)SpeechRecognizer.createOnDeviceSpeechRecognizer(activity)else SpeechRecognizer.createSpeechRecognizer(activity)
            recognizer=r;started=true
            r.setRecognitionListener(object:RecognitionListener{
                override fun onReadyForSpeech(params:Bundle?){if(started&&recognizer===r)detail="Dinliyorum…"}
                override fun onBeginningOfSpeech(){if(started&&recognizer===r){turn.beginSpeech();detail="Dinliyorum…"}}
                override fun onRmsChanged(rmsdB:Float){if(started&&recognizer===r&&!processing){level=if(rmsdB.isFinite())((rmsdB+1f)/12f).coerceIn(0f,1f)else 0f;if(turn.rms(rmsdB,SystemClock.elapsedRealtime()))finish()}}
                override fun onBufferReceived(buffer:ByteArray?){}
                override fun onEndOfSpeech(){if(started&&recognizer===r){processing=true;level=0f;detail="Sözlerin çözümleniyor…"}}
                override fun onError(error:Int){if(started&&recognizer===r)fail("Ses tanıma tamamlanamadı; mesaj gönderilmedi.")}
                override fun onResults(results:Bundle?){
                    if(!started||recognizer!==r)return
                    val text=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    finalResult(text)
                }
                override fun onPartialResults(partialResults:Bundle?){if(started&&recognizer===r){val text=partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty();if(text.isNotBlank()){turn.partial(text);preview=text.take(4000)}}}
                override fun onEvent(eventType:Int,params:Bundle?){}
            })
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE,"tr-TR")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,1000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,1000L)
            })
        }catch(_:Exception){fail("Android ses tanıma başlatılamadı.")}
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(!closed){if(ok)start()else fail("Mikrofon izni verilmedi.")}}
    fun ask(){if(closed)return;failed=false;if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)start()else permission.launch(Manifest.permission.RECORD_AUDIO)}
    LaunchedEffect(Unit){ask()}
    LaunchedEffect(started){if(started){delay(30000);if(started)fail("Ses tanıma zaman aşımına uğradı; mesaj gönderilmedi.")}}
    LaunchedEffect(processing){if(processing){delay(10000);if(processing)fail("Ses çözümlenemedi; mesaj gönderilmedi.")}}
    DisposableEffect(activity){val o=LifecycleEventObserver{_,e->if(e==Lifecycle.Event.ON_STOP&&started)cancel()};activity.lifecycle.addObserver(o);onDispose{closed=true;activity.lifecycle.removeObserver(o);turn.cancel();clean()}}
    Dictation627Panel(detail,preview,level,started&&!processing,processing,failed,false,{cancel()},{finish()},{ask()})
}
