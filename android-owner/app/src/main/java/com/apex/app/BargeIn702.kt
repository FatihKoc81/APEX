package com.apex.app
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Tells the owner's voice from APEX's own voice coming back out of the speaker. It learns how loud that echo is and
 * fires only when something clearly louder lasts; a click or a louder syllable of the answer does not stop the answer.
 */
internal class BargeInDetector702(echoCancelled:Boolean){
    private val factor=if(echoCancelled)1.9 else 2.6
    private var echo=0.0;private var learnedMs=0;private var waitedMs=0;private var hotMs=0
    fun feed(rms:Double,ms:Int):Boolean{
        waitedMs+=ms
        // The first part of the answer only teaches. A silent start (perfect echo cancellation) is learned as silence.
        if(learnedMs<LEARN_MS){if(rms>FLOOR/2||waitedMs>1200)learnedMs+=ms;echo=max(echo*DECAY,rms);return false}
        if(rms>max(FLOOR,echo*factor)){hotMs+=ms;return hotMs>=HOLD_MS}
        hotMs=max(0,hotMs-ms);echo=max(echo*DECAY,rms);return false
    }
    companion object{const val FLOOR=60.0;const val LEARN_MS=700;const val HOLD_MS=240;const val DECAY=.997}
}

/** Listens while the answer is read aloud. Nothing leaves this object before [onBarge]; then it returns that one utterance. */
internal class BargeInCapture702(private val context:Context,private val brief:Boolean,private val onBarge:()->Unit,private val detectOnly:Boolean=false):AutoCloseable{
    private val stopped=AtomicBoolean(false)
    @Volatile private var record:AudioRecord?=null
    @SuppressLint("MissingPermission")
    fun capture():ByteArray?{
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
        val minimum=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);check(minimum>0)
        val r=AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,max(minimum*2,6400))
        record=r;val effects=mutableListOf<AudioEffect>();val frame=ShortArray(320);val before=ArrayDeque<ShortArray>();val collector=UtteranceCollector623(brief=brief);val gain=Realtime621Gain()
        fun fx(make:()->AudioEffect?):Boolean=runCatching{val e=make()?:return@runCatching false;effects+=e;e.setEnabled(true)==AudioEffect.SUCCESS&&e.enabled}.getOrDefault(false)
        // No automatic gain here: it would lift the quiet echo to the level of a voice.
        fun collect(samples:ShortArray,n:Int):ByteArray?{gain.process(samples,n);val pcm=ByteArray(n*2);repeat(n){val v=samples[it].toInt();pcm[it*2]=v.toByte();pcm[it*2+1]=(v shr 8).toByte()};return try{collector.feed(pcm)}finally{pcm.fill(0)}}
        try{
            check(r.state==AudioRecord.STATE_INITIALIZED&&!stopped.get())
            val detector=BargeInDetector702(fx{if(AcousticEchoCanceler.isAvailable())AcousticEchoCanceler.create(r.audioSessionId)else null})
            fx{if(NoiseSuppressor.isAvailable())NoiseSuppressor.create(r.audioSessionId)else null}
            r.startRecording();check(r.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            var heardAt=0L
            while(!stopped.get()){
                val n=r.read(frame,0,frame.size,AudioRecord.READ_BLOCKING);if(n<=0){if(stopped.get())return null;error("mic")}
                if(heardAt==0L){
                    before.addLast(frame.copyOf(n));if(before.size>25)before.removeFirst().fill(0)
                    var q=0.0;repeat(n){q+=frame[it].toDouble()*frame[it]}
                    if(!detector.feed(sqrt(q/n),max(1,n/16)))continue
                    heardAt=android.os.SystemClock.elapsedRealtime();onBarge();if(detectOnly)return null
                    while(before.isNotEmpty()){val old=before.removeFirst();val done=try{collect(old,old.size)}finally{old.fill(0)};if(done!=null)return done}
                }else{
                    val done=collect(frame,n);if(done!=null)return if(stopped.get()){done.fill(0);null}else done
                    if(android.os.SystemClock.elapsedRealtime()-heardAt>15000)return collector.finish()
                }
            }
            return null
        }finally{frame.fill(0);before.forEach{it.fill(0)};before.clear();collector.clear();runCatching{r.stop()};effects.forEach{runCatching{it.release()}};runCatching{r.release()};record=null}
    }
    override fun close(){stopped.set(true);runCatching{record?.stop()}}
}
