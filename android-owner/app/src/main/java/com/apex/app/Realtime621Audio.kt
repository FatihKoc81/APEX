package com.apex.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.media.audiofx.AudioEffect
import android.os.Build
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.roundToInt

// Software fallback only if hardware AGC is unavailable. Never drops quiet PCM or
// performs local speech detection; full server-side semantic VAD receives every frame.
internal class Realtime621Gain {
    private var gain=1f
    fun process(samples:ShortArray,n:Int){
        if(n<=0)return
        var peak=0;var energy=0.0
        repeat(n){val v=samples[it].toInt();peak=maxOf(peak,abs(v));energy+=v.toDouble()*v}
        val rms=sqrt(energy/n).toFloat()
        val target=if(rms>=48f&&peak>=160&&rms<2600f)(2600f/rms).coerceIn(1f,3f)else 1f
        gain+=(target-gain)*.15f
        val safe=minOf(gain,if(peak==0)1f else 30000f/peak).coerceAtLeast(0f)
        repeat(n){samples[it]=(samples[it].toFloat()*safe).roundToInt().coerceIn(-32768,32767).toShort()}
    }
}

internal data class Realtime621Effects(val echo:Boolean,val noise:Boolean,val agc:Boolean){
    fun display()="Gürültü azaltma: "+(if(noise)"cihaz açık"else"cihaz desteği yok")+
        " • Kazanç: "+(if(agc)"otomatik cihaz"else"dengeli yazılım")+
        (if(echo)" • Yankı önleme açık"else" • Cihaz yankı önleme yok")
}
internal data class Realtime621Truncate(val item:String,val index:Int,val elapsedMs:Int)
internal fun realtime621HeardMs(written:Long,head:Long,base:Long):Int=
    minOf(written,((head-base) and 0xffffffffL)).coerceAtLeast(0L).div(24).coerceAtMost(120000).toInt()

/** This class is only created after the authenticated relay confirms the effective
 * semantic VAD setup. Nothing is captured before mic consent and server readiness. */
internal class Realtime621Audio(
    context:Context,
    private val send:(ByteArray)->Boolean,
    private val onProblem:()->Unit,
    private val onEffects:(Realtime621Effects)->Unit
):AutoCloseable{
    private val manager=context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val app=context.applicationContext
    private val stopped=AtomicBoolean(false)
    private val captureLock=java.lang.Object()
    private var captureMuted=false
    private var captureEpoch=0L
    private val lock=Any()
    private val queue=LinkedBlockingQueue<Segment>(900) // < 0.9 MB PCM, never unbounded.
    private data class Segment(val epoch:Long,val bytes:ByteArray)
    private var epoch=0L
    private var item:String?=null
    private var index=0
    private var written=0L
    private var baseHead=0L
    private val effects=mutableListOf<AudioEffect>()
    private val oldMode=manager.mode
    private val oldSpeaker=manager.isSpeakerphoneOn
    private val oldDevice=if(Build.VERSION.SDK_INT>=31)manager.communicationDevice else null
    private var modeChanged=false
    private var audioFocus:AudioFocusRequest?=null
    private var record:AudioRecord?=null
    private var track:AudioTrack?=null
    private var reader:Thread?=null
    private var player:Thread?=null
    private val gain=Realtime621Gain()
    private var useSoftwareGain=true
    private fun effect(factory:()->AudioEffect?):Boolean=try{
        val e=factory()
        if(e==null)false else {
            effects.add(e)
            e.setEnabled(true)==AudioEffect.SUCCESS&&e.enabled
        }
    }catch(_:Exception){false}

    @SuppressLint("MissingPermission")
    @Synchronized fun start(){
        check(!stopped.get())
        check(app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
        try{
            manager.mode=AudioManager.MODE_IN_COMMUNICATION;modeChanged=true
            if(Build.VERSION.SDK_INT>=31){
                val current=manager.communicationDevice
                if(current==null||current.type==AudioDeviceInfo.TYPE_BUILTIN_EARPIECE){
                    manager.availableCommunicationDevices.firstOrNull{it.type==AudioDeviceInfo.TYPE_BUILTIN_SPEAKER}?.let{manager.setCommunicationDevice(it)}
                }
            }else manager.isSpeakerphoneOn=true
            val attrs=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            val focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs).setOnAudioFocusChangeListener { if(it==AudioManager.AUDIOFOCUS_LOSS||it==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onProblem() }.build()
            audioFocus=focus
            check(manager.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            val inputFormat=AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
            val outputFormat=AudioFormat.Builder().setSampleRate(24000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            val minIn=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
            val minOut=AudioTrack.getMinBufferSize(24000,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT)
            check(minIn>0&&minOut>0)
            val rec=AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION).setAudioFormat(inputFormat).setBufferSizeInBytes(maxOf(minIn*2,9600)).build()
            record=rec;check(rec.state==AudioRecord.STATE_INITIALIZED)
            val audio=AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(outputFormat).setBufferSizeInBytes(maxOf(minOut*2,4800)).setTransferMode(AudioTrack.MODE_STREAM).build()
            track=audio;check(audio.state==AudioTrack.STATE_INITIALIZED)
            val id=rec.audioSessionId
            val aec=effect{if(AcousticEchoCanceler.isAvailable())AcousticEchoCanceler.create(id)else null}
            val ns=effect{if(NoiseSuppressor.isAvailable())NoiseSuppressor.create(id)else null}
            val agc=effect{if(AutomaticGainControl.isAvailable())AutomaticGainControl.create(id)else null}
            useSoftwareGain=!agc;onEffects(Realtime621Effects(aec,ns,agc))
            rec.startRecording();check(rec.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            reader=Thread({
                val samples=ShortArray(320)
                try{
                    while(!stopped.get()){
                        val ticket=synchronized(captureLock){
                            while(captureMuted&&!stopped.get())captureLock.wait()
                            captureEpoch
                        }
                        if(stopped.get())break
                        val n=rec.read(samples,0,samples.size,AudioRecord.READ_BLOCKING)
                        // AudioRecord.stop() can unblock an in-flight read. Discard that old
                        // epoch even if the user quickly resumed; never send after mute returns.
                        val failed=synchronized(captureLock){
                            if(stopped.get()||captureMuted||ticket!=captureEpoch){samples.fill(0);false}
                            else if(n<0)true
                            else if(n==0)false
                            else{
                                if(useSoftwareGain)gain.process(samples,n)
                                val pcm=ByteArray(n*2)
                                repeat(n){val v=samples[it].toInt();pcm[it*2]=v.toByte();pcm[it*2+1]=(v shr 8).toByte()}
                                try{!send(pcm)}finally{pcm.fill(0)}
                            }
                        }
                        if(failed){if(!stopped.get())onProblem();break}
                    }
                }catch(_:Exception){if(!stopped.get())onProblem()}finally{samples.fill(0)}
            },"apex-realtime-capture").also{it.start()}
            player=Thread({
                try{
                    while(!stopped.get()){
                        val segment=queue.take();var at=0
                        while(at<segment.bytes.size&&!stopped.get()){
                            var obsolete=false
                            val n=synchronized(lock){
                                if(segment.epoch!=epoch){obsolete=true;0}
                                else{
                                    if(audio.playState!=AudioTrack.PLAYSTATE_PLAYING)audio.play()
                                    val k=audio.write(segment.bytes,at,segment.bytes.size-at,AudioTrack.WRITE_NON_BLOCKING)
                                    if(k>0)written+=k/2
                                    k
                                }
                            }
                            if(obsolete)break
                            if(n<0){if(!stopped.get())onProblem();break}
                            if(n==0)Thread.sleep(8)else at+=n
                        }
                    }
                }catch(_:InterruptedException){}catch(_:Exception){if(!stopped.get())onProblem()}
            },"apex-realtime-playback").also{it.start()}
        }catch(e:Exception){close();throw e}
    }
    // Suspend the actual hardware microphone without closing the speaker or WebSocket.
    // Mute/unmute epochs invalidate any blocked AudioRecord read. If either transition
    // fails, the controller closes the whole session rather than implying privacy.
    @SuppressLint("MissingPermission")
    @Synchronized fun setCaptureMuted(value:Boolean):Boolean{
        if(stopped.get())return false
        val rec=record?:return false
        return synchronized(captureLock){
            if(captureMuted==value)return@synchronized true
            captureEpoch++
            try{
                if(value){
                    captureMuted=true;rec.stop()
                    check(rec.recordingState!=AudioRecord.RECORDSTATE_RECORDING)
                }else{
                    check(app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
                    rec.startRecording();check(rec.recordingState==AudioRecord.RECORDSTATE_RECORDING)
                    captureMuted=false
                }
                captureLock.notifyAll();true
            }catch(_:Exception){captureMuted=true;captureLock.notifyAll();false}
        }
    }
    private fun head()=track?.playbackHeadPosition?.toLong()?.and(0xffffffffL)?:0L
    private fun flush(){
        epoch++;queue.clear()
        runCatching{track?.pause()};runCatching{track?.flush()}
        item=null;written=0L;baseHead=head()
    }
    fun enqueue(id:String,part:Int,pcm:ByteArray):Boolean=synchronized(lock){
        if(stopped.get()||pcm.isEmpty()||pcm.size%2!=0)return@synchronized false
        if(item!=id||index!=part){flush();item=id;index=part;baseHead=head()}
        var offset=0
        while(offset<pcm.size){
            val end=minOf(pcm.size,offset+960)
            if(!queue.offer(Segment(epoch,pcm.copyOfRange(offset,end))))return@synchronized false
            offset=end
        }
        true
    }
    // Must run immediately in the websocket callback, not after a UI animation.
    // AudioTrack head measures played samples, not decoded/queued samples.
    fun interrupt(expected:String?,part:Int):Realtime621Truncate?=synchronized(lock){
        val played=if(expected!=null&&item==expected&&index==part)realtime621HeardMs(written,head(),baseHead)else 0
        flush()
        if(expected==null)null else Realtime621Truncate(expected,part,played)
    }
    @Synchronized override fun close(){
        if(!stopped.compareAndSet(false,true))return
        synchronized(captureLock){captureMuted=true;captureEpoch++;runCatching{record?.stop()};captureLock.notifyAll()};reader?.interrupt();player?.interrupt()
        synchronized(lock){flush();runCatching{track?.stop()};runCatching{track?.release()};track=null}
        effects.forEach{runCatching{it.release()}};effects.clear()
        runCatching{record?.release()};record=null
        audioFocus?.let{runCatching{manager.abandonAudioFocusRequest(it)}};audioFocus=null
        if(modeChanged){
            if(Build.VERSION.SDK_INT>=31){runCatching{if(oldDevice!=null)manager.setCommunicationDevice(oldDevice)else manager.clearCommunicationDevice()}}
            else runCatching{manager.isSpeakerphoneOn=oldSpeaker}
            runCatching{manager.mode=oldMode};modeChanged=false
        }
    }
}
