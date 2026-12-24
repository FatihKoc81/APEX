package com.apex.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.*

internal const val SPEAKER_623_MODEL="wespeaker_en_voxceleb_resnet34_LM.onnx"
internal const val SPEAKER_623_MIN_SAMPLES=25600 // 1.6 s; short speech cannot safely be verified.
internal const val SPEAKER_623_MAX_SAMPLES=160000 // 10 s bound; longer/mixed speech rejected.

internal fun speaker623Normalize(x:FloatArray):FloatArray {
    require(x.size in 32..1024&&x.all{it.isFinite()})
    val norm=sqrt(x.sumOf{(it*it).toDouble()});require(norm>1e-8)
    return FloatArray(x.size){(x[it]/norm).toFloat()}
}
internal fun speaker623Cos(a:FloatArray,b:FloatArray):Double {
    if(a.size!=b.size||a.isEmpty())return -1.0
    return a.indices.sumOf{(a[it]*b[it]).toDouble()}.coerceIn(-1.0,1.0)
}
internal fun speaker623Digest(pcm:ByteArray):ByteArray=MessageDigest.getInstance("SHA-256").digest(pcm)
internal data class OwnerVoiceProfile623(val vectors:List<FloatArray>,val threshold:Double,val hashes:List<ByteArray>){
    init{require(vectors.size==4&&vectors.all{it.size==256}&&threshold in .50.. .75&&hashes.size==4&&hashes.all{it.size==32})}
    fun zero(){vectors.forEach{it.fill(0f)};hashes.forEach{it.fill(0)}}
}
internal fun createOwnerVoiceProfile623(vectors:List<FloatArray>,hashes:List<ByteArray>):OwnerVoiceProfile623?=runCatching{
    require(vectors.size==4&&hashes.size==4&&vectors.all{it.size==256})
    require(hashes.indices.all{i->(0 until i).none{j->MessageDigest.isEqual(hashes[i],hashes[j])}})
    val norm=vectors.map(::speaker623Normalize)
    val weakest=norm.indices.flatMap{i->(0 until i).map{j->speaker623Cos(norm[i],norm[j])}}.minOrNull()?:-1.0
    require(weakest>=.48) // inconsistent enrollment: no profile created
    OwnerVoiceProfile623(norm,(weakest-.10).coerceIn(.52,.68),hashes.map{it.copyOf()})
}.getOrNull()
internal class Speaker623Engine(context:Context):AutoCloseable{
    private val extractor=SpeakerEmbeddingExtractor(context.assets,SpeakerEmbeddingExtractorConfig(model=SPEAKER_623_MODEL,numThreads=2,debug=false,provider="cpu"))
    private var closed=false
    init { check(extractor.dim()==256) }
    @Synchronized fun embedding(pcm:ByteArray):FloatArray{
        check(!closed);require(pcm.size%2==0&&pcm.size/2 in SPEAKER_623_MIN_SAMPLES..SPEAKER_623_MAX_SAMPLES)
        val arr=FloatArray(pcm.size/2){i->(((pcm[i*2].toInt() and 255) or (pcm[i*2+1].toInt() shl 8)).toShort()/32768f)}
        val stream=extractor.createStream()
        return try{stream.acceptWaveform(arr,16000);stream.inputFinished();check(extractor.isReady(stream));speaker623Normalize(extractor.compute(stream))}
        finally{arr.fill(0f);stream.release()}
    }
    @Synchronized override fun close(){if(!closed){closed=true;extractor.release()}}
}
internal enum class Speaker623Decision{ACCEPT,REJECT,TOO_SHORT,REPLAY,UNAVAILABLE}
internal class OwnerSpeakerVerifier623(private val profile:OwnerVoiceProfile623,private val engine:Speaker623Engine):AutoCloseable{
    private var lastHash:ByteArray?=null
    @Synchronized fun verify(pcm:ByteArray):Speaker623Decision{
        if(pcm.size%2!=0||pcm.size/2 !in SPEAKER_623_MIN_SAMPLES..SPEAKER_623_MAX_SAMPLES)return Speaker623Decision.TOO_SHORT
        val hash=speaker623Digest(pcm)
        if(profile.hashes.any{MessageDigest.isEqual(it,hash)}||lastHash?.let{MessageDigest.isEqual(it,hash)}==true){hash.fill(0);return Speaker623Decision.REPLAY}
        return try{
            if(!quality623(pcm))return Speaker623Decision.REJECT
            fun matches(v:FloatArray,threshold:Double):Boolean{
                val scores=profile.vectors.map{speaker623Cos(it,v)}.sortedDescending()
                return scores.take(2).average()>=threshold&&scores.average()>=threshold-.08
            }
            val full=engine.embedding(pcm)
            try {
                if(!matches(full,profile.threshold))return Speaker623Decision.REJECT
                val length=pcm.size/2
                if(length>=48000){
                    // Overlapping 1.6–2-second windows make speaker changes/mixed speech harder to pass.
                    val width=32000;val offsets=(0..(length-width)).step(16000).toMutableList()
                    if(offsets.lastOrNull()!=length-width)offsets.add(length-width)
                    for(start in offsets){
                        val part=pcm.copyOfRange(start*2,(start+width)*2)
                        try{
                            val segment=engine.embedding(part)
                            try{if(!matches(segment,maxOf(.45,profile.threshold-.10))||speaker623Cos(full,segment)<.47)return Speaker623Decision.REJECT}
                            finally{segment.fill(0f)}
                        }finally{part.fill(0)}
                    }
                }
                lastHash?.fill(0);lastHash=hash.copyOf();Speaker623Decision.ACCEPT
            }finally{full.fill(0f)}
        }catch(_:Throwable){Speaker623Decision.UNAVAILABLE}finally{hash.fill(0)}
    }
    fun closeProfile(){profile.zero()}
    @Synchronized override fun close(){lastHash?.fill(0);lastHash=null;profile.zero();engine.close()}
}
internal fun quality623(pcm:ByteArray):Boolean {
    if(pcm.size<2||pcm.size%2!=0)return false
    var clipped=0;var active=0;var total=0;var energy=0.0
    var block=0;var q=0.0
    for(i in pcm.indices step 2){
        val s=((pcm[i].toInt() and 255) or (pcm[i+1].toInt() shl 8)).toShort().toInt()
        if(abs(s)>=32000)clipped++
        q+=s.toDouble()*s;block++
        if(block>=320){total++;val rms=sqrt(q/block);if(rms>=22)active++;energy+=rms;block=0;q=0.0}
    }
    return total>0&&active>=50&&clipped<pcm.size/2*.025&&energy/total>=15
}
internal object OwnerVoiceProfileStore623 {
    private const val ALIAS="apex.owner.voice.profile.v1"
    private const val FILE="owner-voice-profile-v1.enc"
    private const val REQUIRED="owner-voice-filter-v1.enabled"
    private fun file(c:Context)=File(c.noBackupFilesDir,FILE)
    private fun enabled(c:Context)=File(c.noBackupFilesDir,REQUIRED)
    private fun marker(c:Context):String?=OwnerTestBuild.SUBJECT_MARKER.takeIf{it.matches(Regex("[a-f0-9]{64}"))}?:OwnerRoutingMarkerStore.load(c)
    private fun allowed(c:Context,s:OwnerTestSession)=c.packageName=="com.fatihkoc.apexassistant.test"&&s.usable()&&marker(c)!=null
    @Synchronized fun required(c:Context,s:OwnerTestSession):Boolean = c.packageName=="com.fatihkoc.apexassistant.test"&&s.usable()&&(file(c).exists()||enabled(c).exists())
    private fun key(create:Boolean):SecretKey?{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null)as? SecretKey)?.let{return it}
        if(!create)return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    private fun aad(c:Context)=("apex-speaker623:"+checkNotNull(marker(c))+":"+SPEAKER_623_MODEL).toByteArray()
    @Synchronized fun save(c:Context,s:OwnerTestSession,profile:OwnerVoiceProfile623):Boolean{
        if(!allowed(c,s))return false
        val raw=ByteBuffer.allocate(8+4*(256*4+32)).order(ByteOrder.LITTLE_ENDIAN).apply{
            putInt(1);putFloat(profile.threshold.toFloat());profile.vectors.forEachIndexed{i,v->v.forEach{putFloat(it)};put(profile.hashes[i])}
        }.array()
        return try{
            val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,checkNotNull(key(true)));cipher.updateAAD(aad(c));require(cipher.iv.size==12)
            val encoded=cipher.iv+cipher.doFinal(raw)
            // The sentinel must exist before any encrypted profile write. If a later
            // write fails, keep the sentinel so capture remains fail-closed until explicit retry/removal.
            check(enabled(c).isFile || (!enabled(c).exists() && enabled(c).createNewFile()))
            val atomic=AtomicFile(file(c));val out=atomic.startWrite()
            try{out.write(encoded);atomic.finishWrite(out);true}catch(e:Throwable){atomic.failWrite(out);false}
            finally{encoded.fill(0)}
        }catch(_:Throwable){false}finally{raw.fill(0)}
    }
    @Synchronized fun load(c:Context,s:OwnerTestSession):OwnerVoiceProfile623?{
        if(!allowed(c,s)||!file(c).exists())return null
        val encoded=runCatching{AtomicFile(file(c)).readFully()}.getOrNull()?:return null
        var raw:ByteArray?=null
        return try{
            require(encoded.size==12+8+4*(256*4+32)+16)
            val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,checkNotNull(key(false)),GCMParameterSpec(128,encoded,0,12));cipher.updateAAD(aad(c));raw=cipher.doFinal(encoded,12,encoded.size-12)
            val b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);require(b.int==1)
            val threshold=b.float.toDouble();val vec=ArrayList<FloatArray>();val hashes=ArrayList<ByteArray>()
            repeat(4){vec.add(speaker623Normalize(FloatArray(256){b.float}));hashes.add(ByteArray(32).also{b.get(it)})}
            OwnerVoiceProfile623(vec,threshold,hashes)
        }catch(_:Throwable){null}finally{encoded.fill(0);raw?.fill(0)}
    }
    @Synchronized fun remove(c:Context,s:OwnerTestSession):Boolean{
        if(!allowed(c,s))return false
        return runCatching{AtomicFile(file(c)).delete();check(!file(c).exists());if(enabled(c).exists())check(enabled(c).delete());KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(ALIAS)};!file(c).exists()&&!enabled(c).exists()}.getOrDefault(false)
    }
}
