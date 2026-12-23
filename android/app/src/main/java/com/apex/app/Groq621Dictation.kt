package com.apex.app
import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioRecord
import android.media.AudioFormat
import android.media.MediaRecorder
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import android.media.audiofx.AutomaticGainControl
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.*

internal fun dictationWav621(pcm:ByteArray):ByteArray {
    require(pcm.size in 3200..960000&&pcm.size%2==0)
    return ByteBuffer.allocate(44+pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply{
        put("RIFF".toByteArray());putInt(36+pcm.size);put("WAVEfmt ".toByteArray());putInt(16);putShort(1);putShort(1);putInt(16000);putInt(32000);putShort(2);putShort(16);put("data".toByteArray());putInt(pcm.size);put(pcm)
    }.array()
}
// Adaptive microphone threshold with quiet speech support; requires repeated
// speech frames, waits exactly 1000ms quiet once established; no silence send.
internal class GroqSpeechGate621 {
    private var floor=8.0;private var speechMs=0;private var silenceMs=0
    var heard=false;private set
    fun feed(rms:Double,peak:Int,ms:Int=20):Boolean{
        val threshold=maxOf(18.0,floor*2.0)
        val active=rms>threshold&&peak>maxOf(55.0,threshold*2.0)
        if(!heard&&!active)floor=(floor*.95+rms*.05).coerceIn(4.0,200.0)
        if(active){speechMs+=ms;silenceMs=0;if(speechMs>=100)heard=true}
        else if(heard)silenceMs+=ms else speechMs=0
        return heard&&silenceMs>=1000
    }
}
private class GroqCapture621:AutoCloseable{
    private val closed=AtomicBoolean(false)
    @Volatile private var record:AudioRecord?=null
    @Suppress("MissingPermission")
    fun capture():ByteArray?{
        val min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);check(min>0)
        val r=AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,maxOf(min*2,6400))
        record=r;check(r.state==AudioRecord.STATE_INITIALIZED)
        val effects=mutableListOf<AudioEffect>()
        fun fx(make:()->AudioEffect?){runCatching{make()?.let{effects+=it;it.enabled=true}}}
        fx{if(NoiseSuppressor.isAvailable())NoiseSuppressor.create(r.audioSessionId)else null};fx{if(AutomaticGainControl.isAvailable())AutomaticGainControl.create(r.audioSessionId)else null}
        val out=ByteArrayOutputStream();val gate=GroqSpeechGate621();val samples=ShortArray(320);var duration=0
        try{
            check(!closed.get());r.startRecording();check(r.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            while(!closed.get()&&duration<30000&&out.size()<960000){
                val n=r.read(samples,0,samples.size,AudioRecord.READ_BLOCKING);check(n>0)
                var q=0.0;var peak=0;val bytes=ByteArray(n*2)
                repeat(n){val v=samples[it].toInt();q+=v.toDouble()*v;peak=maxOf(peak,abs(v));bytes[it*2]=v.toByte();bytes[it*2+1]=(v shr 8).toByte()}
                out.write(bytes,0,minOf(bytes.size,960000-out.size()));val ms=maxOf(1,n*1000/16000);duration+=ms
                if(gate.feed(sqrt(q/n),peak,ms))break
                if(!gate.heard&&duration>=8000)return null
            }
            return if(!closed.get()&&gate.heard&&out.size()>=3200)dictationWav621(out.toByteArray())else null
        }finally{runCatching{r.stop()};effects.forEach{runCatching{it.release()}};runCatching{r.release()};record=null}
    }
    override fun close(){closed.set(true);runCatching{record?.stop()}}
}
@Composable internal fun OwnerDictation621(activity:ComponentActivity,api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onSubmit:(String)->Unit){
    var route by remember(session.token){mutableStateOf("checking")}
    LaunchedEffect(session.token){
        val status=runCatching{api.whisperStatus(session)}.getOrNull()
        route=if(status?.optBoolean("enabled")==true&&status.optBoolean("freeVerified")&&status.optString("model")=="whisper-large-v3-turbo")"groq"else"native"
    }
    when(route){
        "checking"->AlertDialog(onDismissRequest=onClose,title={Text("Ses tanıma")},text={Text("Ücretsiz Groq Whisper bağlantısı kontrol ediliyor…")},confirmButton={TextButton(onClick=onClose){Text("Vazgeç")}})
        "groq"->GroqDictationDialog621(activity,api,session,onClose,onSubmit){Toast.makeText(activity,"Groq kullanılamıyor; ücretsiz Android ses tanımada tekrar konuş.",Toast.LENGTH_LONG).show();route="native"}
        else->Dictation621Dialog(activity,onClose,onSubmit)
    }
}
@Composable private fun GroqDictationDialog621(activity:ComponentActivity,api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onSubmit:(String)->Unit,onFallback:()->Unit){
    val scope=rememberCoroutineScope();var detail by remember{mutableStateOf("Mikrofon hazırlanıyor…")};var job by remember{mutableStateOf<Job?>(null)}
    val latestClose by rememberUpdatedState(onClose);val latestSubmit by rememberUpdatedState(onSubmit);val latestFallback by rememberUpdatedState(onFallback)
    val capture=remember{GroqCapture621()};var ended by remember{mutableStateOf(false)}
    fun cancel(){ended=true;capture.close();job?.cancel();latestClose()}
    fun start(){
        if(ended||job!=null||!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))return
        detail="Groq Whisper dinliyor…"
        job=scope.launch{
            try{
                val wav=withContext(Dispatchers.IO){capture.capture()}
                if(ended)return@launch
                if(wav==null){detail="Konuşma algılanmadı; mesaj gönderilmedi.";return@launch}
                detail="Konuşma çözümleniyor…"
                val text=api.whisperTranscribe(session,wav)
                if(!ended){if(text.isBlank()){detail="Konuşma algılanmadı; mesaj gönderilmedi."}else{ended=true;latestClose();latestSubmit(text)}}
            }catch(e:CancellationException){throw e}catch(_:Exception){if(!ended){ended=true;capture.close();latestFallback()}}
        }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->if(granted)start()else{detail="Mikrofon izni verilmedi.";ended=true}}
    LaunchedEffect(Unit){if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)start()else permission.launch(Manifest.permission.RECORD_AUDIO)}
    DisposableEffect(activity){val o=LifecycleEventObserver{_,e->if(e==Lifecycle.Event.ON_STOP&&!ended)cancel()};activity.lifecycle.addObserver(o);onDispose{activity.lifecycle.removeObserver(o);ended=true;capture.close();job?.cancel()}}
    AlertDialog(onDismissRequest={cancel()},title={Text("Ücretsiz Groq Whisper")},text={Text(detail+"\nYaklaşık bir saniye susunca yazı gönderilir. Groq ücretsiz kota dolarsa Android ses tanımaya geçilir.")},confirmButton={TextButton(onClick={cancel()}){Text("Vazgeç")}})
}
