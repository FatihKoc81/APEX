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
    val turn=remember{Dictation621Turn()};val closeLatest by rememberUpdatedState(onClose);val submitLatest by rememberUpdatedState(onSubmit)
    fun clean(){val r=recognizer;recognizer=null;started=false;runCatching{r?.cancel()};runCatching{r?.destroy()}}
    fun cancel(){turn.cancel();clean();closeLatest()}
    fun fail(message:String){turn.cancel();clean();detail=message;preview=""}
    fun finalResult(text:String){
        if(!started)return
        val final=turn.finish(text);clean()
        if(final!=null){closeLatest();submitLatest(final)}else{detail="Konuşma algılanmadı; mesaj gönderilmedi.";preview=""}
    }
    fun start(){
        if(started)return
        if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){fail("Mikrofon izni gerekli.");return}
        if(!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){fail("Uygulamaya dönüp yeniden dene.");return}
        try{
            val local=Build.VERSION.SDK_INT>=31&&SpeechRecognizer.isOnDeviceRecognitionAvailable(activity)
            if(!local&&!SpeechRecognizer.isRecognitionAvailable(activity)){fail("Android ses tanıma bulunamadı.");return}
            val r=if(local&&Build.VERSION.SDK_INT>=31)SpeechRecognizer.createOnDeviceSpeechRecognizer(activity)else SpeechRecognizer.createSpeechRecognizer(activity)
            recognizer=r;started=true
            r.setRecognitionListener(object:RecognitionListener{
                override fun onReadyForSpeech(params:Bundle?){if(started)detail="Dinliyorum…"}
                override fun onBeginningOfSpeech(){if(started){turn.beginSpeech();detail="Dinliyorum…"}}
                override fun onRmsChanged(rmsdB:Float){if(started&&turn.rms(rmsdB,SystemClock.elapsedRealtime())){detail="Gönderiliyor…";runCatching{r.stopListening()}.onFailure{fail("Ses tanıma tamamlanamadı.")}}}
                override fun onBufferReceived(buffer:ByteArray?){}
                override fun onEndOfSpeech(){if(started)detail="Sözlerin çözümleniyor…"}
                override fun onError(error:Int){if(started)fail("Ses tanıma tamamlanamadı; mesaj gönderilmedi.")}
                override fun onResults(results:Bundle?){
                    if(!started)return
                    val text=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    finalResult(text)
                }
                override fun onPartialResults(partialResults:Bundle?){if(started){val text=partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty();if(text.isNotBlank()){turn.partial(text);preview=text.take(4000)}}}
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
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(ok)start()else fail("Mikrofon izni verilmedi.")}
    LaunchedEffect(Unit){if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)start()else permission.launch(Manifest.permission.RECORD_AUDIO)}
    DisposableEffect(activity){val o=LifecycleEventObserver{_,e->if(e==Lifecycle.Event.ON_STOP&&started)cancel()};activity.lifecycle.addObserver(o);onDispose{activity.lifecycle.removeObserver(o);turn.cancel();clean()}}
    AlertDialog(onDismissRequest={cancel()},title={Text("Dikte et")},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)){Text(detail);if(preview.isNotBlank())Text(preview);Text("Yaklaşık bir saniye sustuğunda tanıma sonlanır. Sonuç boşsa veya iptal edersen mesaj gönderilmez.",style=MaterialTheme.typography.bodySmall)}},confirmButton={TextButton(onClick={cancel()}){Text("Vazgeç")}})
}
