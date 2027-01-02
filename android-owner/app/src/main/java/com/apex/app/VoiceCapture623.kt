package com.apex.app
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioRecord
import android.media.AudioFormat
import android.media.MediaRecorder
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.*
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/** Bounded in-memory utterance collector, never uploads or writes audio. Silence
 * frames at both ends are discarded, and a continuous (>10s) utterance is rejected.
 * This is speech activity selection, not speaker identification. */
internal class UtteranceCollector623(private val maxSamples:Int=SPEAKER_623_MAX_SAMPLES,private val brief:Boolean=false){
    private val buf=ByteArray(maxSamples*2)
    private var pos=0;private var lastActive=0;private var activeFrames=0;private var silentMs=0
    private var started=false;private var floor=8.0;private var overlong=false
    var waiting=true;private set
    fun feed(bytes:ByteArray):ByteArray?{
        require(bytes.size<=6400&&bytes.size%2==0)
        if(bytes.isEmpty())return null
        var q=0.0;var peak=0
        for(i in bytes.indices step 2){val v=((bytes[i].toInt()and 255)or(bytes[i+1].toInt() shl 8)).toShort().toInt();q+=v.toDouble()*v;peak=maxOf(peak,abs(v))}
        val rms=sqrt(q/(bytes.size/2));val ms=maxOf(1,bytes.size/32)
        val speech=rms>maxOf(18.0,floor*2.1)&&peak>maxOf(55.0,floor*5)
        if(!started){
            if(!speech){floor=(floor*.98+rms*.02).coerceIn(4.0,120.0);return null}
            started=true;waiting=false
        }
        if(pos+bytes.size>buf.size)overlong=true
        if(!overlong){bytes.copyInto(buf,pos);pos+=bytes.size}
        if(speech){activeFrames+=ms;lastActive=pos;silentMs=0}else silentMs+=ms
        if(silentMs<1000)return null
        return finish()
    }
    fun finish():ByteArray {
        val result=if(!overlong&&activeFrames>=(if(brief)120 else 1000)&&lastActive/2>=(if(brief)1920 else SPEAKER_623_MIN_SAMPLES))buf.copyOfRange(0,lastActive)else ByteArray(0)
        clear();return result
    }
    fun clear(){buf.fill(0);pos=0;lastActive=0;activeFrames=0;silentMs=0;started=false;overlong=false;waiting=true;floor=8.0}
}
/** 706: true when a phone or voice call holds the microphone; Android then gives other apps only silence. */
internal fun micHeldByCall706(context:Context):Boolean=runCatching{
    val am=context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    am.mode==android.media.AudioManager.MODE_IN_CALL||am.mode==android.media.AudioManager.MODE_IN_COMMUNICATION
}.getOrDefault(false)
internal const val MIC_BUSY_706="Mikrofonu şu an bir telefon veya sesli görüşme kullanıyor, APEX'e yalnız sessizlik geliyor. Görüşmeyi kapatıp yeniden dene."
/** [brief] also hands over a single short word such as "çek"; the caller decides what it may be used for. */
internal class VoiceCapture623(private val context:Context,private val brief:Boolean=false,private val maxSamples:Int=SPEAKER_623_MAX_SAMPLES,private val maxDurationMs:Long=22000,private val communication:Boolean=false,private val requireEchoCancellation:Boolean=false,private val onVoiceActivity:(()->Unit)?=null,private val onLevel:((Float)->Unit)?=null):AutoCloseable{
    init { require(maxSamples in SPEAKER_623_MAX_SAMPLES..960000 && maxDurationMs in 22000..68000) }
    private val stopped=AtomicBoolean(false)
    private val finishRequested=AtomicBoolean(false)
    fun finish(){finishRequested.set(true)}
    @Volatile private var record:AudioRecord?=null
    /** 706: set when capture ended without speech because the system silenced this app (call) or every sample was zero. */
    @Volatile var silencedByOther=false;private set
    @SuppressLint("MissingPermission")
    fun capture():ByteArray? {
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
        val minimum=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);check(minimum>0)
        val r=AudioRecord(if(communication)MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,maxOf(minimum*2,6400))
        record=r;val effects=mutableListOf<AudioEffect>();val collector=UtteranceCollector623(maxSamples=maxSamples,brief=brief);val samples=ShortArray(320);val gain=Realtime621Gain()
        var hardwareGain=false
        fun fx(make:()->AudioEffect?):Boolean=runCatching{val e=make()?:return@runCatching false;effects+=e;e.setEnabled(true)==AudioEffect.SUCCESS&&e.enabled}.getOrDefault(false)
        try {
            check(r.state==AudioRecord.STATE_INITIALIZED&&!stopped.get())
            val echo=communication&&fx{if(AcousticEchoCanceler.isAvailable())AcousticEchoCanceler.create(r.audioSessionId)else null}
            if(requireEchoCancellation&&!echo)throw IllegalStateException("echo_cancellation_unavailable")
            fx{if(NoiseSuppressor.isAvailable())NoiseSuppressor.create(r.audioSessionId)else null}
            hardwareGain=fx{if(AutomaticGainControl.isAvailable())AutomaticGainControl.create(r.audioSessionId)else null}
            r.startRecording();check(r.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            val began=android.os.SystemClock.elapsedRealtime();var lastLevel=began;var anySound=false
            while(!stopped.get()&&android.os.SystemClock.elapsedRealtime()-began<maxDurationMs){
                val n=r.read(samples,0,samples.size,AudioRecord.READ_BLOCKING);if(n<=0){if(stopped.get())return null;error("mic")}
                if(!anySound){for(i in 0 until n)if(samples[i].toInt()!=0){anySound=true;break}}
                if(!hardwareGain)gain.process(samples,n)
                val now=android.os.SystemClock.elapsedRealtime()
                if(onLevel!=null&&now-lastLevel>=80){lastLevel=now;var q=0.0;repeat(n){q+=samples[it].toDouble()*samples[it]};val rms=sqrt(q/n);runCatching{onLevel?.invoke((ln(1.0+rms)/9.0).toFloat().coerceIn(0f,1f))}}
                val pcm=ByteArray(n*2);repeat(n){val v=samples[it].toInt();pcm[it*2]=v.toByte();pcm[it*2+1]=(v shr 8).toByte()}
                val wasWaiting=collector.waiting;val out=try{collector.feed(pcm)}finally{pcm.fill(0)}
                if(wasWaiting&&!collector.waiting)runCatching{onVoiceActivity?.invoke()}
                if(out!=null)return if(stopped.get()){out.fill(0);null}else out
                if(finishRequested.get()){val done=collector.finish();return if(stopped.get()){done.fill(0);null}else done}
                if(collector.waiting&&android.os.SystemClock.elapsedRealtime()-began>=8000){
                    val silenced=android.os.Build.VERSION.SDK_INT>=29&&runCatching{r.activeRecordingConfiguration?.isClientSilenced==true}.getOrDefault(false)
                    silencedByOther=silenced||!anySound||micHeldByCall706(context)
                    return null
                }
            }
            return null
        }finally{samples.fill(0);collector.clear();runCatching{r.stop()};effects.forEach{runCatching{it.release()}};runCatching{r.release()};record=null}
    }
    override fun close(){stopped.set(true);runCatching{record?.stop()}}
}
internal class OwnerVerifiedRelay623(private val verifier:OwnerSpeakerVerifier623,private val send:(ByteArray)->Boolean,
    private val onAccepted:()->Unit,private val onRejected:(Speaker623Decision)->Unit,private val onError:()->Unit):AutoCloseable{
    private val collector=UtteranceCollector623();private val worker=Executors.newSingleThreadExecutor()
    private val closed=AtomicBoolean(false);private val busy=AtomicBoolean(false)
    @Volatile private var capturePaused=false
    private val captureEpoch=java.util.concurrent.atomic.AtomicLong(0)
    @Volatile private var pending:ByteArray?=null
    @Synchronized fun feed(pcm:ByteArray):Boolean{
        if(closed.get())return false
        if(capturePaused){pcm.fill(0);return true}
        if(busy.get()){pcm.fill(0);return true}
        val turn=try{collector.feed(pcm)}finally{pcm.fill(0)}
        if(turn!=null){
            if(turn.isEmpty()){onRejected(Speaker623Decision.TOO_SHORT);return true}
            busy.set(true);pending=turn
            val ticket=captureEpoch.get()
            fun current()=!closed.get()&&!capturePaused&&captureEpoch.get()==ticket
            fun sendCurrent(part:ByteArray)=synchronized(this@OwnerVerifiedRelay623){if(current())send(part)else true}
            try{worker.execute{
                try{
                    val result=verifier.verify(turn)
                    if(!current())return@execute
                    if(result!=Speaker623Decision.ACCEPT){onRejected(result);return@execute}
                    onAccepted()
                    // The authenticated relay enforces realtime-rate pacing. Only a
                    // fully verified utterance goes through, followed by generated silence.
                    var i=0
                    while(i<turn.size&&current()){
                        val part=turn.copyOfRange(i,minOf(i+640,turn.size))
                        try{if(!sendCurrent(part)){if(current())onError();return@execute}}finally{part.fill(0)}
                        i+=640;Thread.sleep(20)
                    }
                    if(current())repeat(60){if(!current())return@execute;val z=ByteArray(640);if(!sendCurrent(z)){if(current())onError();return@execute};Thread.sleep(20)}
                }catch(_:InterruptedException){}catch(_:Throwable){if(current())onError()}finally{turn.fill(0);pending=null;busy.set(false)}
            }}catch(_:RejectedExecutionException){turn.fill(0);busy.set(false);return false}
        }
        return true
    }
    @Synchronized fun setCapturePaused(value:Boolean){
        if(closed.get()||capturePaused==value)return
        capturePaused=value;captureEpoch.incrementAndGet();collector.clear()
        // An in-progress verification may finish locally but its old epoch cannot relay.
    }
    @Synchronized override fun close(){
        if(!closed.compareAndSet(false,true))return
        collector.clear();worker.shutdownNow();pending?.fill(0);pending=null
        // Wait in a separate cleanup worker rather than block UI while model finishes.
        Thread({runCatching{worker.awaitTermination(10,java.util.concurrent.TimeUnit.SECONDS)};runCatching{verifier.close()}},"apex-speaker-cleanup").start()
    }
}
internal object TurkishOffline623 {
    private const val ARCHIVE="vosk-model-small-tr-0.3.zip"
    private const val FOLDER="vosk-model-small-tr-0.3"
    private val required=setOf("final.mdl","mfcc.conf","HCLr.fst","Gr.fst","disambig_tid.int","word_boundary.int","ivector/final.ie","ivector/final.dubm","ivector/final.mat","ivector/global_cmvn.stats","ivector/online_cmvn.conf","ivector/splice.conf")
    @Synchronized private fun modelDir(c:Context):File{
        val target=File(c.noBackupFilesDir,"apex_tr_voice_model_623")
        if(File(target,".verified").isFile&&required.all{File(target,it).isFile})return target
        val stage=File(c.noBackupFilesDir,"apex_tr_voice_stage_623");stage.deleteRecursively();check(stage.mkdirs())
        try{
            // Build-time pinned ZIP is inside APK. Runtime extracts only model data, never raw microphone audio.
            WakeModelArchive.unpack(c.assets.open(ARCHIVE),stage,FOLDER,required,200_000_000,{true}){}
            check(File(stage,".verified").createNewFile());target.deleteRecursively();check(stage.renameTo(target));return target
        }finally{stage.deleteRecursively()}
    }
    private const val COMMANDS="[\"çek\", \"ekranı çek\", \"dur\", \"iptal\", \"vazgeç\", \"[unk]\"]"
    /** One short utterance against the fixed command words only; null when it is none of them. */
    fun command(c:Context,pcm:ByteArray):String?{
        if(pcm.isEmpty())return null
        val model=Model(modelDir(c).absolutePath)
        val rec=Recognizer(model,16000f,COMMANDS)
        try{
            // The recognizer needs a little silence around a single syllable.
            val quiet=ByteArray(9600);rec.acceptWaveForm(quiet,quiet.size);rec.acceptWaveForm(pcm,pcm.size);rec.acceptWaveForm(quiet,quiet.size)
            return JSONObject(rec.finalResult).optString("text").replace("[unk]","").trim().takeIf{it.isNotBlank()}
        }finally{rec.close();model.close()}
    }
    fun transcribe(c:Context,pcm:ByteArray):String{
        // Exact verified buffer only, offline; no second microphone/recognition service.
        val model=Model(modelDir(c).absolutePath)
        val rec=Recognizer(model,16000f)
        try{
            var offset=0;val parts=ArrayList<String>()
            while(offset<pcm.size){
                val chunk=pcm.copyOfRange(offset,minOf(offset+6400,pcm.size))
                try{if(rec.acceptWaveForm(chunk,chunk.size))JSONObject(rec.result).optString("text").takeIf{it.isNotBlank()}?.let{parts.add(it)}}finally{chunk.fill(0)}
                offset+=6400
            }
            JSONObject(rec.finalResult).optString("text").takeIf{it.isNotBlank()}?.let{parts.add(it)}
            return parts.joinToString(" ").trim().take(4000)
        }finally{rec.close();model.close()}
    }
}
