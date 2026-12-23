package com.apex.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

/** A separately reviewed origin must be pinned at build time. Never accepts the Play or personal URL from UI. */
internal fun ownerTestOrigin(packageName: String, raw: String, pinnedHost: String): HttpUrl? =
    if (packageName != "com.fatihkoc.apexassistant.test" || pinnedHost.isBlank()) null else
        raw.toHttpUrlOrNull()?.takeIf { it.isHttps && it.host == pinnedHost && it.port == 443 &&
            it.username.isEmpty() && it.password.isEmpty() && it.encodedPath == "/" && it.query == null && it.fragment == null }

internal data class OwnerTestSession(val token: String, val expiresAt: Long) {
    fun active(now: Long = System.currentTimeMillis()) = token.matches(Regex("apxownertest1\\.[A-Za-z0-9_-]{43}")) && expiresAt > now
}
internal fun ownerTestTaskPath(id: String, cancel: Boolean = false): String {
    require(id.matches(Regex("task_[A-Za-z0-9_-]{43}")))
    return "/owner-test/tasks/$id" + if (cancel) "/cancel" else ""
}
internal val ownerTestModelIds = setOf("kimi", "amazon_ergo", "openai", "deepseek_v41", "muse_ember")
internal data class OwnerGatewayChallenge(val nonce:String,val routingMarker:String)
internal data class OwnerNativeEnrollment(val routingMarker:String,val session:OwnerTestSession?)
internal data class OwnerMediaOutput(val mime:String,val bytes:ByteArray)
internal class OwnerTestApi private constructor(private val origin: HttpUrl) {
    companion object {
        fun create(packageName: String, pinnedOrigin: String, pinnedHost: String): OwnerTestApi? =
            ownerTestOrigin(packageName,pinnedOrigin,pinnedHost)?.let { OwnerTestApi(it) }
    }
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(125, TimeUnit.SECONDS).callTimeout(135, TimeUnit.SECONDS).build()
    private val jsonType = "application/json".toMediaType()
    private suspend fun call(method: String, path: String, session: OwnerTestSession? = null, body: JSONObject? = null): JSONObject = withContext(Dispatchers.IO) {
        check(session == null || session.active())
        val url = checkNotNull(origin.resolve(path)); check(url.host == origin.host && url.scheme == "https" && url.port == origin.port)
        val request = Request.Builder().url(url).apply { if (session != null) header("Authorization", "Bearer ${session.token}") }
            .method(method, body?.toString()?.toRequestBody(jsonType)).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Özel Test isteği tamamlanamadı (${response.code}).")
            JSONObject(response.body?.string().orEmpty())
        }
    }
    suspend fun challenge(): OwnerGatewayChallenge {
        val reply=call("POST","/owner-test/challenge",body=JSONObject());val nonce=reply.getString("nonce");val marker=reply.getString("routingMarker")
        require(nonce.matches(Regex("[A-Za-z0-9_-]{43}"))&&marker.matches(Regex("[a-f0-9]{64}")))
        return OwnerGatewayChallenge(nonce,marker)
    }
    suspend fun enrollmentChallenge(code:String):String {
        require(code.matches(Regex("[A-Za-z0-9_-]{43}")))
        return call("POST","/owner-test/enroll/challenge",body=JSONObject().put("challenge",code)).getString("nonce").also{require(it.matches(Regex("[A-Za-z0-9_-]{43}")))}
    }
    suspend fun nativeEnrollment(idToken:String,nonce:String):OwnerNativeEnrollment {
        require(nonce.matches(Regex("[A-Za-z0-9_-]{43}")))
        val reply=call("POST","/owner-test/enroll/native-verify",body=JSONObject().put("idToken",idToken).put("nonce",nonce));require(reply.optBoolean("ok"));val marker=reply.getString("routingMarker");require(marker.matches(Regex("[a-f0-9]{64}")))
        val session=if(reply.has("token")){val expiry=reply.getLong("expiresIn");require(expiry in 1..1800);OwnerTestSession(reply.getString("token"),System.currentTimeMillis()+expiry*1000).also{require(it.active())}}else null
        return OwnerNativeEnrollment(marker,session)
    }
    suspend fun exchangeGoogleToken(token: String): OwnerTestSession {
        val reply = call("POST", "/owner-test/login", body=JSONObject().put("idToken",token))
        val ttl = reply.getLong("expiresIn"); require(ttl in 1..1800)
        return OwnerTestSession(reply.getString("token"),System.currentTimeMillis()+ttl*1000).also { require(it.active()) }
    }
    suspend fun configuration(session:OwnerTestSession)=call("GET","/owner-test/models",session)
    suspend fun models(session: OwnerTestSession) = configuration(session).getJSONArray("providers")
    suspend fun media(session:OwnerTestSession,kind:String,prompt:String,approvedPaid:Boolean):OwnerMediaOutput {
        require(approvedPaid&&kind in setOf("image","speech","music")&&prompt.isNotBlank()&&prompt.length<=if(kind=="speech")1000 else 1500)
        val reply=call("POST","/owner-test/media",session,JSONObject().put("kind",kind).put("prompt",prompt).put("approvePaid",true)); val mime=reply.getString("mime");val encoded=reply.getString("data");require(encoded.length<=2_800_000)
        val bytes=Base64.getDecoder().decode(encoded);require(bytes.size in 16..2_097_152)
        require(if(kind=="image")mime=="image/jpeg"&&bytes[0].toInt() and 255==255&&bytes[1].toInt() and 255==216 else mime=="audio/mpeg")
        return OwnerMediaOutput(mime,bytes)
    }
    suspend fun chat(session: OwnerTestSession, provider: String, prompt: String, approvedPaid: Boolean): String {
        require(provider in ownerTestModelIds && prompt.isNotBlank() && prompt.length<=4000)
        return call("POST","/owner-test/chat",session,JSONObject().put("provider",provider).put("prompt",prompt).put("approvePaid",approvedPaid)).getString("text")
    }
    suspend fun startTask(session: OwnerTestSession,prompt:String,approvedPaid:Boolean): String {
        require(approvedPaid && prompt.isNotBlank() && prompt.length<=4000)
        return call("POST","/owner-test/tasks",session,JSONObject().put("prompt",prompt).put("approvePaid",true)).getString("id").also { ownerTestTaskPath(it) }
    }
    suspend fun startVideo(session:OwnerTestSession,prompt:String):String = call("POST","/owner-test/video",session,JSONObject().put("prompt",prompt).put("approvePaid",true)).getString("id").also{require(it.matches(Regex("job_[A-Za-z0-9_-]{43}")))}
    suspend fun startDubbing(session:OwnerTestSession,bytes:ByteArray,mime:String):String=withContext(Dispatchers.IO){
        require(session.active()&&bytes.size in 32..8*1024*1024&&mime in setOf("audio/mpeg","audio/wav","audio/mp4","audio/x-wav","video/mp4"))
        val url=checkNotNull(origin.resolve("/owner-test/dubbing"));require(url.host==origin.host&&url.isHttps)
        val request=Request.Builder().url(url).header("Authorization","Bearer ${session.token}").header("x-apex-rights-consent","true").header("x-apex-cost-consent","true").post(bytes.toRequestBody(mime.toMediaType())).build()
        http.newCall(request).execute().use{response->if(!response.isSuccessful)throw IOException("Dublaj isteği tamamlanamadı (${response.code}).");JSONObject(response.body?.string().orEmpty()).getString("id").also{require(it.matches(Regex("job_[A-Za-z0-9_-]{43}")))}}
    }
    suspend fun mediaJobs(session:OwnerTestSession)=call("GET","/owner-test/media/jobs",session).getJSONArray("jobs")
    suspend fun mediaJobStatus(session:OwnerTestSession,kind:String,id:String):String {require(kind in setOf("video","dubbing")&&id.matches(Regex("job_[A-Za-z0-9_-]{43}")));return call("GET","/owner-test/$kind/$id",session).getString("status")}
    suspend fun downloadMediaJob(session:OwnerTestSession,kind:String,id:String,destination:java.io.File):Boolean {
        require(kind in setOf("video","dubbing")&&id.matches(Regex("job_[A-Za-z0-9_-]{43}")))
        return downloadOwnerFile(session,"/owner-test/$kind/$id/file",destination,if(kind=="video")28L*1024*1024 else 8L*1024*1024,if(kind=="video")"ftyp" else "fLaC")
    }
    suspend fun socialStatus(session:OwnerTestSession)=call("GET","/owner-test/social/status",session)
    suspend fun socialConfigure(session:OwnerTestSession,body:JSONObject)=call("POST","/owner-test/social/configure",session,body)
    suspend fun socialPreview(session:OwnerTestSession)=call("POST","/owner-test/social/preview",session,JSONObject())
    suspend fun downloadSocialPreview(session:OwnerTestSession,id:String,destination:java.io.File):Boolean {
        require(id.matches(Regex("preview-\\d{4}-\\d{2}-\\d{2}T\\d{2}")))
        return downloadOwnerFile(session,"/owner-test/social/preview/$id",destination,28L*1024*1024,"ftyp")
    }
    private suspend fun downloadOwnerFile(session:OwnerTestSession,path:String,destination:java.io.File,max:Long,magic:String):Boolean=withContext(Dispatchers.IO){
        require(session.active());val url=checkNotNull(origin.resolve(path));require(url.host==origin.host&&url.isHttps)
        val request=Request.Builder().url(url).header("Authorization","Bearer ${session.token}").get().build()
        val result=try{http.newCall(request).execute().use{response->if(!response.isSuccessful)return@use false;val body=response.body?:return@use false;if(body.contentLength()>max)return@use false;var total=0L;body.byteStream().use{src->destination.outputStream().use{out->val b=ByteArray(32768);while(true){val n=src.read(b);if(n<0)break;total+=n;require(total<=max);out.write(b,0,n)}}};if(total<16)return@use false;destination.inputStream().use{val b=ByteArray(8);require(it.read(b)==8);require(String(b,if(magic=="ftyp")4 else 0,4,Charsets.US_ASCII)==magic)};true}}catch(_:Exception){false}
        if(!result)destination.delete();result
    }
    suspend fun task(session:OwnerTestSession,id:String)=call("GET",ownerTestTaskPath(id),session)
    suspend fun cancelTask(session:OwnerTestSession,id:String){call("POST",ownerTestTaskPath(id,true),session,JSONObject())}
    suspend fun logout(session:OwnerTestSession){try { call("POST","/owner-test/logout",session,JSONObject()) } finally { http.dispatcher.cancelAll() }}
}
