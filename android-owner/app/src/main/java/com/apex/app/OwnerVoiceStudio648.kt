package com.apex.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.AtomicFile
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
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal const val VOICE648_MAX_BYTES=12_000_000
internal data class PcmVoice648(val pcm:ByteArray,val rate:Int,val channels:Int) {
    init{require(rate in 8000..48000&&channels in 1..2&&pcm.isNotEmpty()&&pcm.size<=VOICE648_MAX_BYTES&&pcm.size%(channels*2)==0)}
    val frames:Int get()=pcm.size/(channels*2)
    val durationMs:Long get()=frames*1000L/rate
    fun zero(){pcm.fill(0)}
    fun trimmed(startMs:Long,endMs:Long):PcmVoice648 {
        require(startMs>=0&&endMs>startMs&&endMs<=durationMs+1)
        val first=(startMs*rate/1000).toInt().coerceIn(0,frames)
        val last=(endMs*rate/1000).toInt().coerceIn(first,frames)
        require(last>first)
        return PcmVoice648(pcm.copyOfRange(first*channels*2,last*channels*2),rate,channels)
    }
}
internal fun wav648(value:PcmVoice648):ByteArray=ByteBuffer.allocate(44+value.pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply{
    put("RIFF".toByteArray());putInt(36+value.pcm.size);put("WAVEfmt ".toByteArray());putInt(16)
    putShort(1);putShort(value.channels.toShort());putInt(value.rate);putInt(value.rate*value.channels*2)
    putShort((value.channels*2).toShort());putShort(16);put("data".toByteArray());putInt(value.pcm.size);put(value.pcm)
}.array()
internal fun decodeWav648(bytes:ByteArray):PcmVoice648?=runCatching{
    require(bytes.size in 44..(VOICE648_MAX_BYTES+4096))
    val b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    fun tag():String=String(ByteArray(4).also{b.get(it)},Charsets.US_ASCII)
    require(tag()=="RIFF");val end=8L+(b.int.toLong() and 0xffffffffL);require(end in 12L..bytes.size.toLong());require(tag()=="WAVE")
    var rate=0;var channels=0;var dataStart=-1;var dataLength=0
    while(b.position()+8<=end){val name=tag();val n=b.int.toLong() and 0xffffffffL;val pos=b.position();require(pos+n<=end)
        if(name=="fmt "){require(n>=16);require(b.short.toInt()==1);channels=b.short.toInt();rate=b.int;val byterate=b.int;val align=b.short.toInt();val bits=b.short.toInt();require(channels in 1..2&&rate in 8000..48000&&bits==16&&align==channels*2&&byterate==rate*align)}
        if(name=="data"){require(dataStart<0&&n in 1L..VOICE648_MAX_BYTES.toLong());dataStart=pos;dataLength=n.toInt()}
        val next=pos+n+(n and 1L);require(next<=end);b.position(next.toInt())
    }
    require(dataStart>=0&&rate>0&&channels>0)
    PcmVoice648(bytes.copyOfRange(dataStart,dataStart+dataLength),rate,channels)
}.getOrNull()
private fun readBounded648(input:InputStream):ByteArray {val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
    try {while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=VOICE648_MAX_BYTES+4096);out.write(buffer,0,n)};return out.toByteArray()}finally{buffer.fill(0)}}
internal class OwnerSampleRecorder648(private val context:Context):AutoCloseable{
    private val cancelled=AtomicBoolean(false);private val finished=AtomicBoolean(false)
    @Volatile private var record:AudioRecord?=null
    fun finish(){finished.set(true)}
    @SuppressLint("MissingPermission") fun record():PcmVoice648? {
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
        val minimum=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);check(minimum>0)
        val rec=AudioRecord(MediaRecorder.AudioSource.MIC,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,maxOf(minimum*2,6400))
        record=rec;val buf=ByteArray(16000*2*60);val block=ByteArray(6400);var pos=0
        try{check(rec.state==AudioRecord.STATE_INITIALIZED&&!cancelled.get());rec.startRecording();check(rec.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            while(pos<buf.size&&!cancelled.get()&&!finished.get()){
                val n=rec.read(block,0,minOf(block.size,buf.size-pos),AudioRecord.READ_BLOCKING)
                if(n<=0){if(cancelled.get()||finished.get())break;error("record")}
                block.copyInto(buf,pos,0,n);pos+=n
            }
            if(cancelled.get()||pos<8000||pos%2!=0)return null
            return PcmVoice648(buf.copyOf(pos),16000,1)
        }finally{buf.fill(0);block.fill(0);runCatching{rec.stop()};rec.release();record=null}
    }
    override fun close(){cancelled.set(true);runCatching{record?.stop()}}
}
/** Encrypted sample is separate from optional speaker-verification embeddings.
 * The app never treats this audio as a synthesized voice or a login credential. */
internal object OwnerVoiceSampleStore648 {
    private const val ALIAS="apex.owner.voice.sample.648"
    private fun file(c:Context)=AtomicFile(File(c.noBackupFilesDir,"owner-voice-sample-v1.enc"))
    private fun key(create:Boolean):SecretKey? {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        if(!create)return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    private fun aad(c:Context,s:OwnerTestSession)=OwnerVoiceConsent648.subject(c,s)?.let{"apex-local-owner-sample-v1:$it".toByteArray()}
    @Synchronized fun exists(c:Context,s:OwnerTestSession)=aad(c,s)!=null&&file(c).baseFile.isFile
    @Synchronized fun save(c:Context,s:OwnerTestSession,v:PcmVoice648):Boolean{
        val a=aad(c,s)?:return false
        if(!OwnerVoiceConsent648.sampleAllowed(c,s)||v.rate!=16000||v.channels!=1||v.durationMs>60000)return false
        val raw=wav648(v)
        var encrypted:ByteArray?=null
        return try {val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,checkNotNull(key(true)));cipher.updateAAD(a);check(cipher.iv.size==12);val data=cipher.iv+cipher.doFinal(raw);encrypted=data
            val f=file(c);val out=f.startWrite();try{out.write(data);f.finishWrite(out);true}catch(e:Throwable){f.failWrite(out);false}
        }catch(_:Throwable){false}finally{raw.fill(0);encrypted?.fill(0)}
    }
    @Synchronized fun load(c:Context,s:OwnerTestSession):PcmVoice648? {
        val a=aad(c,s)?:return null
        if(!OwnerVoiceConsent648.sampleAllowed(c,s))return null
        val f=file(c);if(!f.baseFile.isFile||f.baseFile.length() !in 72L..(2_000_100L))return null
        val raw=runCatching{f.readFully()}.getOrNull()?:return null
        var plain:ByteArray?=null
        return try{val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,checkNotNull(key(false)),GCMParameterSpec(128,raw,0,12));cipher.updateAAD(a);val decoded=cipher.doFinal(raw,12,raw.size-12);plain=decoded;decodeWav648(decoded)}catch(_:Throwable){null}finally{raw.fill(0);plain?.fill(0)}
    }
    @Synchronized fun remove(c:Context,s:OwnerTestSession):Boolean {
        if(aad(c,s)==null)return false
        return runCatching{file(c).delete();check(!file(c).baseFile.exists());KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(ALIAS)};OwnerVoiceConsent648.revokeSample(c,s);true}.getOrDefault(false)
    }
}
private class VoicePlayer648(v:PcmVoice648):AutoCloseable {
    private val track=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(v.rate).setChannelMask(if(v.channels==1)AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(v.pcm.size).build()
    private val frames=v.frames
    init{try{check(track.state==AudioTrack.STATE_INITIALIZED||track.state==AudioTrack.STATE_NO_STATIC_DATA);check(track.write(v.pcm,0,v.pcm.size)==v.pcm.size)}catch(e:Throwable){track.release();throw e}}
    fun play(){if(done()){track.stop();track.reloadStaticData()};track.play()}
    fun pause(){track.pause()}
    fun done()=track.playbackHeadPosition>=frames
    override fun close(){runCatching{track.stop()};track.release()}
}

@Composable internal fun OwnerVoiceStudio648Dialog(activity:ComponentActivity,session:OwnerTestSession,onClose:()->Unit,onVerification:()->Unit){
    val scope=rememberCoroutineScope();val latestClose by rememberUpdatedState(onClose)
    var valid by remember(session.identityKey){mutableStateOf(true)}
    var preview by remember(session.identityKey){mutableStateOf<PcmVoice648?>(null)}
    var source by remember{mutableStateOf("")};var text by remember{mutableStateOf("")}
    var status by remember{mutableStateOf("Ses kaydını oluştur veya kendi yetkili WAV dosyanı seç.")}
    var stored by remember(session.identityKey){mutableStateOf(OwnerVoiceSampleStore648.exists(activity,session))}
    var dictate by remember(session.identityKey){mutableStateOf(OwnerVoiceConsent648.dictationAllowed(activity,session))}
    var savingSample by remember{mutableStateOf(false)};var deleting by remember{mutableStateOf(false)}
    var recording by remember{mutableStateOf<OwnerSampleRecorder648?>(null)}
    var job by remember{mutableStateOf<Job?>(null)};var player by remember{mutableStateOf<VoicePlayer648?>(null)}
    var playing by remember{mutableStateOf(false)};var awaitingPicker by remember{mutableStateOf(false)}
    var micSettings by remember{mutableStateOf(false)}
    var tts by remember{mutableStateOf<TextToSpeech?>(null)};var ttsReady by remember{mutableStateOf(false)};var ttsFile by remember{mutableStateOf<File?>(null)}
    var trimStart by remember{mutableStateOf(0f)};var trimEnd by remember{mutableStateOf(0f)}
    fun stopPlayer(){playing=false;runCatching{player?.close()};player=null}
    fun replace(v:PcmVoice648?,origin:String){stopPlayer();preview?.zero();preview=v;source=origin;trimStart=0f;trimEnd=(v?.durationMs?:0)/1000f}
    fun close(){if(!valid)return;valid=false;recording?.close();job?.cancel();stopPlayer();preview?.zero();preview=null;runCatching{tts?.stop()};ttsFile?.delete();latestClose()}
    fun startRecord(){
        if(!valid||!session.usable()||job!=null||recording!=null||ttsFile!=null||!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))return
        stopPlayer();val rec=OwnerSampleRecorder648(activity);recording=rec;status="Kayıt sürüyor · en çok 60 saniye. Bitir'e dokun."
        job=scope.launch{try{val result=withContext(Dispatchers.IO){rec.record()}
            if(!valid||!session.usable()){result?.zero();return@launch}
            if(result==null){status="Kayıt çok kısa veya iptal edildi.";return@launch}
            replace(result,"Kendi mikrofon kaydım");status="Kayıt hazır. Dinle, kaydet veya vazgeç."
        }catch(e:CancellationException){throw e}catch(_:Throwable){if(valid)status="Mikrofon kaydı başlatılamadı."}finally{rec.close();recording=null;job=null}}
    }
    val mic=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->awaitingPicker=false;if(valid){if(ok)startRecord()else{micSettings=micAction648(activity)==MicAction648.SETTINGS;status="Mikrofon izni verilmedi."}}}
    fun askRecord(){when(micAction648(activity)){
        MicAction648.START->startRecord()
        MicAction648.REQUEST->{awaitingPicker=true;OwnerVoiceConsent648.markRequested(activity);runCatching{mic.launch(Manifest.permission.RECORD_AUDIO)}.onFailure{awaitingPicker=false;status="Mikrofon izni açılamadı."}}
        MicAction648.SETTINGS->{micSettings=true;status="Mikrofon için Android ayarlarını aç."}
    }}
    val importFile=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        awaitingPicker=false
        if(uri!=null&&valid&&session.usable())job=scope.launch{
            try {val result=withContext(Dispatchers.IO){activity.contentResolver.openInputStream(uri)?.use{val raw=readBounded648(it);try{decodeWav648(raw)}finally{raw.fill(0)}}}
                if(!valid){result?.zero();return@launch}
                if(result==null)status="Yalnız 16-bit PCM WAV (mono/stereo, 8–48 kHz, en çok 12 MB) desteklenir."
                else{replace(result,"Kendi seçtiğim yetkili WAV");status="Dosya yerel olarak açıldı. Dinle veya kırp."}
            }catch(e:CancellationException){throw e}catch(_:Throwable){status="Ses dosyası açılamadı veya sınırı aşıyor."}finally{job=null}
        }
    }
    val exportFile=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")){uri->
        awaitingPicker=false
        if(uri!=null&&valid&&session.usable()){val v=preview;if(v!=null){val encoded=wav648(v);job=scope.launch{
            try {try{withContext(Dispatchers.IO){checkNotNull(activity.contentResolver.openOutputStream(uri)).use{it.write(encoded)}}}finally{encoded.fill(0)};status="WAV dosyası seçtiğin konuma kaydedildi."}
            catch(e:CancellationException){throw e}catch(_:Throwable){status="WAV kaydedilemedi."}finally{job=null}
        }}} else if(valid)status="Kaydetme iptal edildi."
    }
    LaunchedEffect(Unit){
        withContext(Dispatchers.IO){activity.noBackupFilesDir.listFiles{f->f.name.startsWith("owner-tts-")&&f.name.endsWith(".wav")}?.forEach{runCatching{it.delete()}}}
        runCatching{tts=TextToSpeech(activity.applicationContext){code->activity.runOnUiThread{
            if(!valid){tts?.shutdown();return@runOnUiThread}
            if(code==TextToSpeech.SUCCESS){val voice=tts?.voices?.firstOrNull{it.locale.language=="tr"&&!it.isNetworkConnectionRequired};ttsReady=voice!=null&&tts?.setVoice(voice)==TextToSpeech.SUCCESS}
            if(ttsReady)tts?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                override fun onStart(id:String?){}
                @Deprecated("Android callback") override fun onError(id:String?){activity.runOnUiThread{ttsFile?.delete();ttsFile=null;if(valid)status="Çevrimdışı cihaz sesi oluşturulamadı."}}
                override fun onDone(id:String?){activity.runOnUiThread{
                    val f=ttsFile?:return@runOnUiThread;ttsFile=null
                    if(!valid){f.delete();return@runOnUiThread}
                    job=scope.launch{
                        val result=try{withContext(Dispatchers.IO){f.inputStream().use{val bytes=readBounded648(it);try{decodeWav648(bytes)}finally{bytes.fill(0)}}}}catch(_:Exception){null}finally{f.delete()}
                        if(valid&&session.usable()&&result!=null){replace(result,"Cihazın çevrimdışı Türkçe sesi");status="Cihaz sesi hazır. Bu senin sesin değildir."}else{result?.zero();if(valid)status="Cihaz sesi dosyası açılamadı."};job=null
                    }
                }}
            })
        }}}
    }
    LaunchedEffect(playing){while(playing){delay(150);if(player?.done()!=false){playing=false;stopPlayer()}}}
    DisposableEffect(session.identityKey){
        val observer=LifecycleEventObserver{_,e->if(e==Lifecycle.Event.ON_STOP){
            stopPlayer();recording?.close();if(!awaitingPicker)close()
        }}
        activity.lifecycle.addObserver(observer)
        onDispose{valid=false;activity.lifecycle.removeObserver(observer);recording?.close();job?.cancel();stopPlayer();preview?.zero();runCatching{tts?.stop()};runCatching{tts?.shutdown()};ttsFile?.delete()}
    }
    val busy=job!=null||recording!=null||ttsFile!=null||awaitingPicker
    AlertDialog(onDismissRequest={close()},title={Text("Sesim")},text={
        Column(Modifier.heightIn(max=570.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text("Ses örneğin yalnız bu sahibin cihazında şifreli saklanır. Kayıt ya da metin üçüncü taraflara gönderilmez. Bu sürümde kendi sesinle otomatik sentez yoktur.")
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("Küçük mikrofonu doğrudan başlat",modifier=Modifier.weight(1f));Switch(checked=dictate,onCheckedChange={v->if(!v){OwnerVoiceConsent648.revokeDictation(activity,session);dictate=false}else{status="Küçük mikrofonu açıp tek seferlik gönderim onayını ver."}})}
            OutlinedButton(enabled=!busy,onClick={close();onVerification()},modifier=Modifier.fillMaxWidth()){Text("Yalnızca benim sesim · ses doğrulaması")}
            Text(if(stored)"Şifreli ses örneği kayıtlı."else"Şifreli ses örneği yok.")
            if(stored){Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedButton(enabled=!busy,onClick={job=scope.launch{val v=withContext(Dispatchers.IO){OwnerVoiceSampleStore648.load(activity,session)};if(valid){if(v!=null){replace(v,"Kendi mikrofon kaydım");status="Şifreli örnek açıldı."}else status="Ses örneği açılamadı."}else v?.zero();job=null}}){Text("Örneği dinle")};TextButton(enabled=!busy,onClick={deleting=true}){Text("Örneği sil")}}}
            OutlinedTextField(value=text,onValueChange={text=it.take(1600)},label={Text("Okumak istediğin kendi/izinli metin (isteğe bağlı)")},enabled=!busy,modifier=Modifier.fillMaxWidth(),minLines=2,maxLines=4)
            if(recording!=null)Button(onClick={recording?.finish()},modifier=Modifier.fillMaxWidth()){Text("Kaydı bitir")}
            else Button(enabled=!busy,onClick={askRecord()},modifier=Modifier.fillMaxWidth()){Text("Kendi sesimle kaydet")}
            if(micSettings)TextButton(onClick={close();openMicSettings648(activity)}){Text("Mikrofon ayarları")}
            OutlinedButton(enabled=!busy,onClick={awaitingPicker=true;runCatching{importFile.launch(arrayOf("audio/wav","audio/x-wav","audio/vnd.wave","audio/*"))}.onFailure{awaitingPicker=false;status="Dosya seçici açılamadı."}},modifier=Modifier.fillMaxWidth()){Text("Yetkili WAV dosyası seç")}
            OutlinedButton(enabled=!busy&&ttsReady&&text.isNotBlank(),onClick={
                val f=runCatching{File.createTempFile("owner-tts-",".wav",activity.noBackupFilesDir)}.getOrNull();if(f==null){status="Önizleme hazırlanamadı.";return@OutlinedButton};ttsFile=f;status="Çevrimdışı cihaz sesi oluşturuluyor…"
                val result=runCatching{tts?.synthesizeToFile(text,Bundle(),f,"voice648")}.getOrNull();if(result!=TextToSpeech.SUCCESS){f.delete();ttsFile=null;status="Cihazın çevrimdışı sesi kullanılamıyor."}
            },modifier=Modifier.fillMaxWidth()){Text("Cihaz sesiyle oku (benim sesim değil)")}
            if(!ttsReady)Text("Çevrimdışı Türkçe Android sesi bulunamadıysa bu seçenek kapalıdır.")
            preview?.let{v->
                Text("Önizleme · "+source+" · "+(v.durationMs/1000f).toString().take(6)+" sn")
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){Button(enabled=!busy,onClick={
                    runCatching{if(playing){player?.pause();playing=false}else{if(player==null)player=VoicePlayer648(v);player?.play();playing=true}}.onFailure{stopPlayer();status="Ses oynatılamadı."}
                }){Text(if(playing)"Duraklat"else"Oynat")};TextButton(enabled=!busy,onClick={replace(null,"");status="Önizleme silindi."}){Text("Vazgeç")}}
                if(v.durationMs>1000){Text("Kırp: başlangıç ve bitiş")
                    Slider(value=trimStart,onValueChange={trimStart=it.coerceAtMost((trimEnd-.25f).coerceAtLeast(0f))},valueRange=0f..(v.durationMs/1000f))
                    Slider(value=trimEnd,onValueChange={trimEnd=it.coerceAtLeast((trimStart+.25f).coerceAtMost(v.durationMs/1000f))},valueRange=0f..(v.durationMs/1000f))
                    TextButton(enabled=!busy,onClick={runCatching{v.trimmed((trimStart*1000).toLong(),(trimEnd*1000).toLong())}.onSuccess{replace(it,source);status="Kırpılan ses hazır."}.onFailure{status="Geçerli aralık seç."}}){Text("Kırpmayı uygula")}}
                if(source=="Kendi mikrofon kaydım")OutlinedButton(enabled=!busy,onClick={savingSample=true},modifier=Modifier.fillMaxWidth()){Text("Özel ses örneği olarak sakla")}
                Button(enabled=!busy,onClick={stopPlayer();awaitingPicker=true;runCatching{exportFile.launch("APEX-ses-${System.currentTimeMillis()}.wav")}.onFailure{awaitingPicker=false;status="Kaydetme seçici açılamadı."}},modifier=Modifier.fillMaxWidth()){Text("Kaydet (WAV)")}
            }
            Text(status)
        }
    },confirmButton={TextButton(onClick={close()}){Text("Kapat")}})
    if(savingSample)AlertDialog(onDismissRequest={savingSample=false},title={Text("Kendi ses örneğin saklansın mı?")},text={Text("Kendi sesin olduğunu doğrula. Bu ham örnek Android Keystore ile şifrelenerek yalnız bu cihazda saklanır; buluta gönderilmez. Dilediğinde silebilirsin. Ses sentezini etkinleştirmez.")},confirmButton={TextButton(onClick={savingSample=false;val v=preview;if(v!=null&&source=="Kendi mikrofon kaydım"&&OwnerVoiceConsent648.allowSample(activity,session)){val copy=v.copy(pcm=v.pcm.copyOf());job=scope.launch{try{val ok=withContext(Dispatchers.IO){try{OwnerVoiceSampleStore648.save(activity,session,copy)}finally{copy.zero()}};if(valid){stored=OwnerVoiceSampleStore648.exists(activity,session);status=if(ok)"Şifreli ses örneğin kaydedildi."else"Ses örneği saklanamadı."}}finally{copy.zero();job=null}}}else status="Sahip oturumu doğrulanamadı."}){Text("Onayla ve sakla")}},dismissButton={TextButton(onClick={savingSample=false}){Text("Vazgeç")}})
    if(deleting)AlertDialog(onDismissRequest={deleting=false},title={Text("Özel ses örneğini sil?")},text={Text("Şifreli ham ses örneği ve anahtarı silinir. Ayrı ses doğrulama profilin değişmez.")},confirmButton={TextButton(onClick={deleting=false;job=scope.launch{val ok=withContext(Dispatchers.IO){OwnerVoiceSampleStore648.remove(activity,session)};stored=OwnerVoiceSampleStore648.exists(activity,session);if(ok&&source=="Kendi mikrofon kaydım")replace(null,"");status=if(ok)"Ses örneği silindi."else"Ses örneği silinemedi.";job=null}}){Text("Sil")}},dismissButton={TextButton(onClick={deleting=false}){Text("Vazgeç")}})
}
