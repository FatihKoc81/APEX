package com.apex.app

import android.app.Activity
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import java.util.concurrent.TimeUnit

internal val playPairNonce=Regex("[A-Za-z0-9_-]{43}")
internal val playPairSubject=Regex("[A-Za-z0-9_-]{1,255}")
internal val playPairFingerprint=Regex("[a-f0-9]{64}")
internal fun playPairHash(value:String)=MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
internal fun playOwnerPairPayload(phase:String,nonce:String,subject:String,key:String):String {
    require(phase in setOf("claim","consume")&&playPairNonce.matches(nonce)&&playPairSubject.matches(subject))
    return listOf("apex-play-owner-pair-v1",phase,nonce,subject,playPairHash(key)).joinToString("\n")
}
internal fun playOwnerReadPayload(binding:String,nonce:String,scope:String):String {
    require(playPairNonce.matches(binding)&&playPairNonce.matches(nonce)&&scope in playOwnerReadScopes)
    return listOf("apex-play-owner-access-v1",binding,nonce,scope).joinToString("\n")
}
internal fun playOwnerApprovalPayload(action:String,id:String,subject:String="",fingerprint:String=""):String {
    require(action in setOf("inspect","approve","revoke")&&playPairNonce.matches(id))
    require(if(action=="approve")playPairSubject.matches(subject)&&playPairFingerprint.matches(fingerprint) else subject.isEmpty()&&fingerprint.isEmpty())
    return listOf("apex-play-owner-approval-v1",action,id,subject,fingerprint).joinToString("\n")
}
internal val playOwnerReadScopes=setOf("team.read","connections.status.read","profile.read")
internal interface PlayOwnerProof {
    val publicKey:String
    fun sign(payload:String):String
    fun destroy()
}
/** Separate non-exportable Android proof key; never an APK signing key or existing Test key. */
internal class AndroidPlayOwnerProof:PlayOwnerProof {
    private val alias="apex.play.owner.candidate."+UUID.randomUUID()
    private fun store()=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
    private fun enc(b:ByteArray)=Base64.encodeToString(b,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    override val publicKey:String
    init {
        val pair=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").apply{
            initialize(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build())
        }.generateKeyPair()
        publicKey=enc(pair.public.encoded)
    }
    override fun sign(payload:String):String {
        val s=Signature.getInstance("SHA256withECDSA")
        s.initSign(store().getKey(alias,null) as java.security.PrivateKey)
        s.update(payload.toByteArray(Charsets.UTF_8));return enc(s.sign())
    }
    override fun destroy(){runCatching{store().deleteEntry(alias)}}
}
internal fun interface PlayOwnerCandidateTransport {
    suspend fun post(route:String,body:JSONObject,ownerToken:String?):JSONObject
}
internal class PlayOwnerCandidateDenied:Exception("Eşleştirme yetkisi doğrulanamadı veya süresi doldu.")
internal fun playOwnerCandidateOrigin(raw:String,host:String):HttpUrl? =
    raw.toHttpUrlOrNull()?.takeIf{host.isNotBlank()&&it.isHttps&&it.port==443&&it.host==host&&it.username.isEmpty()&&it.password.isEmpty()&&it.encodedPath=="/"&&it.query==null&&it.fragment==null}
/** Explicit build-time approved exact origin only; defaults are disabled. No redirect or fallback. */
internal class PlayOwnerCandidateHttp private constructor(private val origin:HttpUrl):PlayOwnerCandidateTransport {
    private val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(10,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS).callTimeout(20,TimeUnit.SECONDS).build()
    override suspend fun post(route:String,body:JSONObject,ownerToken:String?):JSONObject=withContext(Dispatchers.IO){
        require(route in setOf("begin","claim","inspect","approve","consume","challenge","read","revoke"))
        require(ownerToken==null||route in setOf("inspect","approve","revoke")&&ownerToken.matches(Regex("apxownertest1\\.[A-Za-z0-9_-]{43}")))
        val url=checkNotNull(origin.resolve("/play-owner-candidate/v1/"+route))
        require(url.host==origin.host&&url.isHttps&&url.port==443)
        val req=Request.Builder().url(url).header("Accept","application/json").apply{ownerToken?.let{header("Authorization","Bearer "+it)}}.post(body.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use{r->
            if(!r.isSuccessful)throw PlayOwnerCandidateDenied()
            val raw=r.body?.source()?.let{source->source.request(32_769);if(source.buffer.size>32_768)throw PlayOwnerCandidateDenied();source.readUtf8()}?:throw PlayOwnerCandidateDenied()
            val j=JSONObject(raw);if(!j.optBoolean("ok"))throw PlayOwnerCandidateDenied()
            // approve/revoke have boolean true result, other routes always object.
            j.optJSONObject("result")?:if(j.opt("result")==true)JSONObject().put("approved",true) else throw PlayOwnerCandidateDenied()
        }
    }
    companion object{
        fun configured():PlayOwnerCandidateHttp?=playOwnerCandidateOrigin(BuildConfig.PLAY_OWNER_BINDING_CANDIDATE_ORIGIN,BuildConfig.PLAY_OWNER_BINDING_CANDIDATE_HOST)?.let(::PlayOwnerCandidateHttp)
    }
}
internal data class PlayOwnerPending(val nonce:String,val subject:String,val fingerprint:String,val expiresAt:Long)
internal data class PlayOwnerBinding(val id:String,val expiresAt:Long)
internal data class PlayOwnerPairInspection(val subject:String,val fingerprint:String,val expiresAt:Long)
/** A JWT claim is used only to ensure selected account equals the already verified member subject,
 * and construct a device proof. Only server cryptographic response can grant this candidate access. */
internal fun playOwnerJwtSubject(token:String):String {
    val parts=token.split('.');require(parts.size==3&&token.length<=8192)
    val body=JSONObject(String(Base64.decode(parts[1],Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),Charsets.UTF_8))
    return body.getString("sub").also{require(playPairSubject.matches(it))}
}
internal class PlayOwnerCandidateClient(
    private val member:PlaySession,
    private val transport:PlayOwnerCandidateTransport,
    private val tokens:suspend (String)->String,
    private val proofFactory:()->PlayOwnerProof,
    private val admission:suspend ()->String,
    private val now:()->Long=System::currentTimeMillis
) {
    private var proof:PlayOwnerProof?=null
    private var epoch=0L
    var pending:PlayOwnerPending?=null; private set
    var binding:PlayOwnerBinding?=null; private set
    private val subject=checkNotNull(member.verifiedGoogleSubject).also{require(playPairSubject.matches(it))}
    private fun active(){require(member.access==PlayAccess.MEMBER&&!member.review&&member.ownerLinkEligible&&member.active(now()))}
    private suspend fun admitted(){active();if(admission()!=subject)throw PlayOwnerCandidateDenied()}
    private fun nonce(v:String)=v.also{require(playPairNonce.matches(it))}
    private suspend fun token(n:String):String=tokens(n).also{require(playOwnerJwtSubject(it)==subject){"Seçilen Google hesabı bu Play oturumundan farklı."}}
    fun disconnect(){epoch++;pending=null;binding=null;proof?.destroy();proof=null}
    fun expire(){if(!member.active(now())||binding?.expiresAt?.let{it<=now()}==true||pending?.expiresAt?.let{it<=now()}==true)disconnect()}
    private fun current(generation:Long){require(epoch==generation&&member.active(now())){"Oturum değişti."}}
    fun ready():Boolean{expire();return binding!=null&&proof!=null}
    suspend fun begin():PlayOwnerPending{
        active();disconnect();val generation=epoch;admitted();current(generation);val key=proofFactory();proof=key
        try{
            val challenge=transport.post("begin",JSONObject().put("publicKey",key.publicKey),null)
            val n=nonce(challenge.getString("nonce"));val exp=challenge.getLong("expiresAt")
            require(exp>now()&&exp<=now()+300_000)
            val result=transport.post("claim",JSONObject().put("nonce",n).put("idToken",token(n))
                .put("deviceSignature",key.sign(playOwnerPairPayload("claim",n,subject,key.publicKey))),null)
            admitted();current(generation)
            require(result.getString("subject")==subject&&result.getString("keyFingerprint")==playPairHash(key.publicKey)&&result.getLong("expiresAt")==exp)
            return PlayOwnerPending(n,subject,result.getString("keyFingerprint"),exp).also{pending=it}
        }catch(e:Throwable){if(epoch==generation)disconnect();throw e}
    }
    suspend fun finish():PlayOwnerBinding{
        active();expire();val generation=epoch;val p=checkNotNull(pending);val key=checkNotNull(proof);require(p.expiresAt>now())
        try{admitted()}catch(e:Throwable){if(epoch==generation)disconnect();throw e}
        val result=transport.post("consume",JSONObject().put("nonce",p.nonce).put("idToken",token(p.nonce))
            .put("deviceSignature",key.sign(playOwnerPairPayload("consume",p.nonce,subject,key.publicKey))),null)
        try{admitted();current(generation)}catch(e:Throwable){if(epoch==generation)disconnect();throw e}
        val id=nonce(result.getString("bindingId"));val exp=result.getLong("expiresAt")
        require(exp>now()&&exp<=now()+86_400_000)
        val scopes=result.getJSONArray("scopes");require((0 until scopes.length()).map{scopes.getString(it)}.toSet()==playOwnerReadScopes)
        pending=null;return PlayOwnerBinding(id,exp).also{binding=it}
    }
    suspend fun read(scope:String):JSONObject{
        active();require(scope in playOwnerReadScopes&&ready());val generation=epoch;val b=checkNotNull(binding);val key=checkNotNull(proof)
        try {
            admitted();current(generation)
            val j=transport.post("challenge",JSONObject().put("bindingId",b.id).put("scope",scope),null)
            val n=nonce(j.getString("nonce"));require(j.getLong("expiresAt") in (now()+1)..(now()+30_000))
            val result=transport.post("read",JSONObject().put("bindingId",b.id).put("nonce",n).put("scope",scope).put("idToken",token(n))
                .put("deviceSignature",key.sign(playOwnerReadPayload(b.id,n,scope))),null)
            admitted();current(generation);require(ready());return result
        }catch(e:Throwable){if(epoch==generation)disconnect();throw e}
    }
}
/** Private Test signed approval. Token transmitted only to the explicitly approved candidate origin. */
internal class TestPlayOwnerApprovalClient(private val session:OwnerTestSession,private val transport:PlayOwnerCandidateTransport,
    private val signer:(String)->String,private val now:()->Long=System::currentTimeMillis){
    private fun active(){require(session.active()&&session.deviceAlias!=null)}
    suspend fun inspect(n:String):PlayOwnerPairInspection{
        active();require(playPairNonce.matches(n))
        val r=transport.post("inspect",JSONObject().put("nonce",n).put("ownerSignature",signer(playOwnerApprovalPayload("inspect",n))),session.token)
        val subject=r.getString("subject");val fp=r.getString("keyFingerprint");val exp=r.getLong("expiresAt")
        require(playPairSubject.matches(subject)&&playPairFingerprint.matches(fp)&&exp>now()&&exp<=now()+300_000)
        return PlayOwnerPairInspection(subject,fp,exp)
    }
    suspend fun approve(n:String,p:PlayOwnerPairInspection){
        active();require(p.expiresAt>now())
        val r=transport.post("approve",JSONObject().put("nonce",n).put("subject",p.subject).put("keyFingerprint",p.fingerprint).put("approved",true)
            .put("ownerSignature",signer(playOwnerApprovalPayload("approve",n,p.subject,p.fingerprint))),session.token)
        require(r.optBoolean("approved"))
    }
    suspend fun revoke(id:String){
        active();require(playPairNonce.matches(id))
        val r=transport.post("revoke",JSONObject().put("bindingId",id).put("ownerSignature",signer(playOwnerApprovalPayload("revoke",id))),session.token)
        require(r.optBoolean("approved"))
    }
}
