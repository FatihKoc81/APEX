package com.apex.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.content.Context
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

internal class OwnerHttpError(val status:Int,val code:String):IOException("Kişisel istek tamamlanamadı ($status).")
internal fun ownerFailureText(e:Throwable):String=when(e){is OwnerHttpError->when(e.code){ "owner_auth_required"->"Kişisel oturum sona erdi. Google ile yeniden giriş yap."; "provider_auth"->"Model sağlayıcısı bağlantıyı reddetti. Sağlayıcı ayarını kontrol et."; "provider_balance"->"Sağlayıcı kredi/limit engeli bildirdi."; "provider_rate_limit","daily_or_concurrency_limit"->"Kullanım sınırına ulaşıldı. Biraz sonra tekrar dene."; "provider_model_unavailable","provider_not_configured"->"Model şu anda kullanılamıyor. Başka hazır model seç."; "provider_empty_response"->"Model boş yanıt verdi. Tekrar dene.";"provider_free_plan_unverified"->"Cloudflare ücretsiz planı doğrulanmadı. Harcama yapmadan durduruldu."; "provider_cf_quota_exhausted"->"Günlük ücretsiz kota doğrulanmış olarak doldu. Ücretli ChatGPT bağlantısı veya harcama sınırı hazır değil; ücretli çağrı yapılmadı."; "provider_free_admission_blocked"->"Ücretsiz güvenlik payı bu isteği karşılamıyor. Kullanımın kesin dolduğu doğrulanmadı; ücretli modele geçilmedi. Biraz sonra dene."; "provider_free_quota_unavailable"->"Ücretsiz modelin yerel kullanım sınırı doldu veya bağlantısı kapalı."; "provider_free_ledger_unavailable"->"Ücretsiz kullanım kaydı doğrulanamadı. Harcama yapmadan durduruldu."; "provider_usage_unverified"->"Model kullanım kaydı doğrulanamadı. Ücretsiz istek sınırı güvenlik için kapatıldı."; "negan_model_unavailable"->"Seçilen modelin bağlantısı değişti. Modeli yeniden seç."; "owner_chat_state_unavailable"->"Sohbet isteğinin güvenli kaydı doğrulanamadı (HTTP 503 · owner_chat_state_unavailable). Sonucu doğrulamadan tekrar ücretli işlem başlatma."; "owner_service_connections_unavailable"->"APEX bağlantı kayıtları açılamadı (HTTP 503 · owner_service_connections_unavailable)."; "provider_or_tool_failed"->"Model isteği sunucuda tamamlanamadı (provider_or_tool_failed). Tekrar dene."; "provider_price_unknown"->"Model fiyatı doğrulanamadı. Harcama yapmadan durduruldu."; "free_provider_unavailable"->"Ücretsiz model şu anda kullanılamıyor. Biraz sonra tekrar dene."; "provider_request_rejected","provider_rejected"->"Model sağlayıcısı isteği reddetti. Tekrar dene veya başka model seç."; "provider_model_mismatch"->"Sağlayıcı istenen modeli doğrulayamadı. Başka hazır model seç."; "provider_price_mismatch"->"Sağlayıcının kullanım fiyatı doğrulanamadı. İstek durduruldu."; "request_already_processed"->"Bu istek daha önce işlendi. Sohbeti veya görev listesini kontrol et."; "owner_multi_unavailable"->"Kişisel sohbet ve görev bağlantısı geçici olarak kullanılamıyor. Tekrar dene."; "provider_network","provider_upstream"->"Model sağlayıcısına ulaşılamadı. Tekrar dene."; else->when(e.status){401,403->"Kişisel oturum doğrulanamadı. Google ile yeniden giriş yap.";429->"Kullanım sınırı dolmuş olabilir. Biraz sonra tekrar dene.";else->"Kişisel model bağlantısı hazır değil (HTTP ${e.status}${e.code.takeIf{it.matches(Regex("[a-z_]{1,60}"))}?.let{" · "+it}.orEmpty()}). Tekrar dene."}};else->"Kişisel model bağlantısı tamamlanamadı. İnternetini kontrol edip tekrar dene."}
internal fun voiceStatusRead691(method:String,path:String)=method=="GET"&&path in setOf("/owner-test/realtime/status","/owner-test/whisper/status")
internal data class OwnerChatReply(val text:String,val model:String?,val fallback:Boolean)

/** A separately reviewed origin must be pinned at build time. Never accepts the Play or personal URL from UI. */
internal fun ownerTestOrigin(packageName: String, raw: String, pinnedHost: String): HttpUrl? =
    if (packageName != "com.fatihkoc.apexassistant.test" || pinnedHost.isBlank()) null else
        raw.toHttpUrlOrNull()?.takeIf { it.isHttps && it.host == pinnedHost && it.port == 443 &&
            it.username.isEmpty() && it.password.isEmpty() && it.encodedPath == "/" && it.query == null && it.fragment == null }

internal data class OwnerTestSession(@Volatile var token:String,@Volatile var expiresAt:Long,val displayName:String?=null,val deviceId:String?=null,val deviceExpiresAt:Long=0,val deviceAlias:String?=null) {
    fun active(now: Long = System.currentTimeMillis()) = token.matches(Regex("apxownertest1\\.[A-Za-z0-9_-]{43}")) && expiresAt > now
    fun renewable(now:Long=System.currentTimeMillis())=deviceId?.matches(Regex("dev_[A-Za-z0-9_-]{43}"))==true&&OwnerDeviceProof.validAlias(deviceAlias)&&deviceExpiresAt>now
    /** The stored grant still belongs to the owner; a server call renews the short access token first. */
    fun usable(now:Long=System.currentTimeMillis())=active(now)||renewable(now)
    val identityKey:String get()=deviceId?:token
}
internal fun ownerTestTaskPath(id: String, cancel: Boolean = false): String {
    require(id.matches(Regex("task_[A-Za-z0-9_-]{43}")))
    return "/owner-test/tasks/$id" + if (cancel) "/cancel" else ""
}
internal val ownerTestModelIds = setOf("kimi", "amazon_ergo", "openai", "deepseek_v41", "muse_ember")
internal data class OwnerGatewayChallenge(val nonce:String,val routingMarker:String)
internal data class OwnerNativeEnrollment(val routingMarker:String,val session:OwnerTestSession?)
internal data class OwnerMediaOutput(val mime:String,val bytes:ByteArray)
internal class OwnerTestApi private constructor(private val origin: HttpUrl,private val context:Context?) {
    companion object {
        private val renewalMutex=Mutex()
        fun create(packageName: String, pinnedOrigin: String, pinnedHost: String, context:Context?=null): OwnerTestApi? =
            ownerTestOrigin(packageName,pinnedOrigin,pinnedHost)?.let { OwnerTestApi(it,context?.applicationContext) }
    }
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(145, TimeUnit.SECONDS).callTimeout(160, TimeUnit.SECONDS).build()
    // Cold-start verification has a bounded deadline; ordinary task calls retain their existing timeouts.
    // These two never repeat a request by themselves, so they also never start on an idle connection that the network has
    // already dropped: that showed "internetini kontrol et" on a healthy phone (found with 653 on the emulator, 2026-12-26).
    private val ownPool=okhttp3.ConnectionPool(0,1,TimeUnit.SECONDS)
    private val ingressHttp=http.newBuilder().retryOnConnectionFailure(false).connectionPool(ownPool).build()
    private val whisperHttp=http.newBuilder().retryOnConnectionFailure(false).connectionPool(ownPool).readTimeout(38,TimeUnit.SECONDS).callTimeout(45,TimeUnit.SECONDS).build()
    // Status-only checks must never hold the local microphone UI behind a 160-second task timeout.
    private val voiceStatusHttp=http.newBuilder().retryOnConnectionFailure(false).connectionPool(okhttp3.ConnectionPool(0,1,TimeUnit.SECONDS)).connectTimeout(4,TimeUnit.SECONDS).readTimeout(6,TimeUnit.SECONDS).callTimeout(8,TimeUnit.SECONDS).build()
    private val freshPool=okhttp3.ConnectionPool(0,1,TimeUnit.SECONDS)
    private val restoreHttp = http.newBuilder().retryOnConnectionFailure(false).connectionPool(freshPool).connectTimeout(5,TimeUnit.SECONDS)
        .readTimeout(14,TimeUnit.SECONDS).callTimeout(15,TimeUnit.SECONDS).build()
    private val connectorHttp = http.newBuilder().retryOnConnectionFailure(false).connectionPool(freshPool).connectTimeout(5,TimeUnit.SECONDS).readTimeout(22,TimeUnit.SECONDS).callTimeout(25,TimeUnit.SECONDS).build()
    private val jsonType = "application/json".toMediaType()
    private suspend fun deviceCall(path:String,body:JSONObject):JSONObject=withContext(Dispatchers.IO){
        val url=checkNotNull(origin.resolve(path));require(url.isHttps&&url.host==origin.host&&url.port==origin.port)
        val req=Request.Builder().url(url).post(body.toString().toRequestBody(jsonType)).build()
        restoreHttp.newCall(req).execute().use{r->
            if(!r.isSuccessful){val code=runCatching{JSONObject(r.peekBody(2048).string()).optString("error")}.getOrDefault("");throw OwnerHttpError(r.code,code.takeIf{it.matches(Regex("[a-z_]{1,60}"))}.orEmpty())}
            JSONObject(r.body?.string().orEmpty())
        }
    }
    private suspend fun proof(session:OwnerTestSession,action:String):JSONObject{
        val id=session.deviceId?:throw OwnerHttpError(401,"owner_auth_required")
        val alias=session.deviceAlias?:throw OwnerHttpError(401,"owner_auth_required")
        val challenge=deviceCall("/owner-test/device/challenge",JSONObject().put("deviceId",id))
        val nonce=challenge.getString("nonce");require(nonce.matches(Regex("[A-Za-z0-9_-]{43}")))
        val signature=try{OwnerDeviceProof.sign(alias,action,id,nonce)}catch(_:Exception){throw OwnerHttpError(401,"owner_auth_required")}
        return JSONObject().put("deviceId",id).put("nonce",nonce).put("signature",signature)
    }
    suspend fun ensureFresh(session:OwnerTestSession,minMs:Long=360000){
        if(session.active()&&(session.expiresAt-System.currentTimeMillis()>minMs||session.deviceId!=null&&session.expiresAt>=session.deviceExpiresAt-1200))return
        if(!session.renewable()){
            if(session.active())return
            throw OwnerHttpError(401,"owner_auth_required")
        }
        val ctx=context?:throw OwnerHttpError(401,"owner_auth_required")
        renewalMutex.withLock{
            if(session.active()&&(session.expiresAt-System.currentTimeMillis()>minMs||session.deviceId!=null&&session.expiresAt>=session.deviceExpiresAt-1200))return@withLock
            val saved=withContext(Dispatchers.IO){OwnerSessionStore.load(ctx)}
                ?:throw OwnerHttpError(401,"owner_auth_required")
            if(saved.identityKey!=session.identityKey||saved.deviceAlias!=session.deviceAlias)throw OwnerHttpError(401,"owner_auth_required")
            if(saved.active()&&saved.expiresAt-System.currentTimeMillis()>minMs){
                session.token=saved.token;session.expiresAt=saved.expiresAt;return@withLock
            }
            session.token=saved.token;session.expiresAt=saved.expiresAt
            val response=deviceCall("/owner-test/device/renew",proof(session,"renew"))
            val ttl=response.getLong("expiresIn");require(ttl in 1..1800&&response.getString("deviceId")==session.deviceId)
            val token=response.getString("token");val renewed=session.copy(token=token,expiresAt=System.currentTimeMillis()+ttl*1000)
            require(renewed.active())
            // Compare-and-save within synchronized store; logout or account switch cannot resurrect a grant.
            if(!withContext(Dispatchers.IO){OwnerSessionStore.replaceRenewed(ctx,session,renewed)})throw OwnerHttpError(401,"owner_auth_required")
            session.token=renewed.token;session.expiresAt=renewed.expiresAt
        }
    }
    internal suspend fun call(method: String, path: String, session: OwnerTestSession? = null, body: JSONObject? = null, retryNotAfter:Long? = null): JSONObject = withContext(Dispatchers.IO) {
        if(session!=null)ensureFresh(session)
        if(retryNotAfter!=null&&System.currentTimeMillis()>=retryNotAfter)throw OwnerHttpError(409,"local_retry_window_expired")
        check(session == null || session.active())
        val url = checkNotNull(origin.resolve(path)); check(url.host == origin.host && url.scheme == "https" && url.port == origin.port)
        val request = Request.Builder().url(url).apply { if (session != null) header("Authorization", "Bearer ${session.token}") }
            .method(method, body?.toString()?.toRequestBody(jsonType)).build()
        val quickConnector=path.startsWith("/owner-test/google-workspace/setup/")||path=="/owner-test/extensions"||path=="/owner-test/github/device/status"||path.startsWith("/owner-test/github/device/")||path.startsWith("/owner-test/personal/oauth/")||path.startsWith("/owner-test/providers/")||path=="/owner-test/permissions"||path.startsWith("/owner-test/permissions/")||path.startsWith("/owner-test/extensions/")&&!path.endsWith("/preview")
        (if(voiceStatusRead691(method,path))voiceStatusHttp else if(path=="/owner-test/ingress")ingressHttp else if(path.startsWith("/owner-test/whisper/"))whisperHttp else if(quickConnector)connectorHttp else http).newCall(request).execute().use { response ->
            if(!response.isSuccessful){val code=runCatching{JSONObject(response.peekBody(2048).string()).optString("error")}.getOrDefault("");throw OwnerHttpError(response.code,code.takeIf{it.matches(Regex("[a-z_]{1,60}"))}.orEmpty())}
            JSONObject(response.body?.string().orEmpty())
        }
    }
    suspend fun downloadTaskApk(context:android.content.Context,session:OwnerTestSession,id:String,artifact:OwnerTaskArtifact):android.net.Uri = withContext(Dispatchers.IO){
        ensureFresh(session)
        check(session.active()&&context.packageName=="com.fatihkoc.apexassistant.test"&&ownerPrivateApk(id,artifact.url))
        val sha=artifact.sha256?.lowercase(java.util.Locale.ROOT)?:error("APK doğrulama bilgisi eksik.")
        require(sha.matches(Regex("[a-f0-9]{64}")))
        val url=checkNotNull(origin.resolve(artifact.url))
        require(url.host==origin.host&&url.scheme=="https"&&url.port==origin.port)
        val dir=java.io.File(context.filesDir,"apex-files/owner-apks").apply{mkdirs()}
        val file=java.io.File(dir,"$sha.apk")
        val temp=java.io.File.createTempFile("download-", ".partial",dir)
        try{
            val req=Request.Builder().url(url).header("Authorization","Bearer "+session.token).get().build()
            http.newCall(req).execute().use{response->
                if(!response.isSuccessful)throw OwnerHttpError(response.code,"")
                val body=checkNotNull(response.body)
                require(body.contentLength()<=256L*1024*1024)
                val digest=java.security.MessageDigest.getInstance("SHA-256")
                var total=0L
                body.byteStream().use{input->temp.outputStream().use{output->
                    val buffer=ByteArray(64*1024)
                    while(true){
                        val n=input.read(buffer);if(n<0)break
                        total+=n;require(total<=256L*1024*1024)
                        digest.update(buffer,0,n);output.write(buffer,0,n)
                    }
                }}
                require(total>0&&digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==sha)
                require(session.active())
                if(file.exists())require(file.delete())
                require(temp.renameTo(file))
                androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".paylas",file)
            }
        }finally{if(temp.exists())temp.delete()}
    }
    /** Explicit managed Google AI Studio artifact, exact owner route and independently compared transport SHA. */
    suspend fun downloadManagedAntigravityZip(context:android.content.Context,session:OwnerTestSession,operation:String):OutFile = withContext(Dispatchers.IO){
        require(operation.matches(Regex("[A-Za-z0-9_-]{16,90}(:[A-Za-z0-9_-]{1,40})?")));ensureFresh(session);check(session.active())
        val url=checkNotNull(origin.resolve("$MANAGED_AG_ROOT/artifact"));require(url.host==origin.host&&url.isHttps&&url.port==origin.port)
        val dir=java.io.File(context.filesDir,"apex-files/antigravity").apply{mkdirs()}
        val temp=java.io.File.createTempFile("managed-",".partial",dir)
        try{
            val request=JSONObject().put("provider",MANAGED_AG_ID).put("operation",operation).put("approved",true)
            http.newCall(Request.Builder().url(url).header("Authorization","Bearer "+session.token).post(request.toString().toRequestBody(jsonType)).build()).execute().use{response->
                require(response.isSuccessful&&response.header("Content-Type")?.startsWith("application/zip")==true)
                val sha=response.header("X-Content-SHA256").orEmpty();require(sha.matches(Regex("[a-f0-9]{64}")))
                val digest=java.security.MessageDigest.getInstance("SHA-256");var total=0L
                checkNotNull(response.body).byteStream().use{input->temp.outputStream().use{output->val buf=ByteArray(65536);while(true){val n=input.read(buf);if(n<0)break;total+=n;require(total<=20L*1024*1024);digest.update(buf,0,n);output.write(buf,0,n)}}}
                require(total>=22&&digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==sha)
                java.io.FileInputStream(temp).use{require(it.read()==80&&it.read()==75&&it.read()==3&&it.read()==4)}
                require(session.active())
            }
            val name="APEX-Antigravity-"+operation.replace(":","-").take(36)+".zip";val file=java.io.File(dir,name)
            if(file.exists())require(file.delete());require(temp.renameTo(file));OutFile(name,"application/zip",file.absolutePath,file.length())
        }finally{if(temp.exists())temp.delete()}
    }
    /** The zip an Antigravity job left in Google's sandbox, relayed by the owner server (max 20 MB). */
    suspend fun downloadAntigravityZip(context:android.content.Context,session:OwnerTestSession,id:String,name:String):OutFile = withContext(Dispatchers.IO){
        ensureFresh(session);check(session.active())
        val url=checkNotNull(origin.resolve(ownerAgJobPath(id)+"/file"));require(url.host==origin.host&&url.isHttps&&url.port==origin.port)
        val dir=java.io.File(context.filesDir,"apex-files/antigravity").apply{mkdirs()}
        require(name.matches(Regex("[\\p{L}\\p{N}-]{1,80}\\.zip")))
        val temp=java.io.File.createTempFile("download-",".partial",dir)
        try{
            http.newCall(Request.Builder().url(url).header("Authorization","Bearer "+session.token).get().build()).execute().use{response->
                if(!response.isSuccessful){val code=runCatching{JSONObject(response.peekBody(2048).string()).optString("error")}.getOrDefault("");throw OwnerHttpError(response.code,code.takeIf{it.matches(Regex("[a-z_]{1,60}"))}.orEmpty())}
                val limit=20L*1024*1024;var total=0L
                checkNotNull(response.body).byteStream().use{input->temp.outputStream().use{output->
                    val buffer=ByteArray(64*1024)
                    while(true){val n=input.read(buffer);if(n<0)break;total+=n;require(total<=limit);output.write(buffer,0,n)}
                }}
                require(total>0)
            }
            dir.listFiles()?.filter{it.extension=="zip"}?.forEach{it.delete()}
            val file=java.io.File(dir,name);require(temp.renameTo(file))
            OutFile(name,"application/zip",file.absolutePath,file.length())
        }finally{if(temp.exists())temp.delete()}
    }
    suspend fun realtimeStatus(session:OwnerTestSession)=call("GET","/owner-test/realtime/status",session)
    fun realtimeSocket(session:OwnerTestSession,voice:String,listener:okhttp3.WebSocketListener):okhttp3.WebSocket {
        require(session.active()&&voice in realtime621Voices.map{it.first})
        val url=checkNotNull(origin.resolve("/owner-test/realtime/socket"));check(url.host==origin.host&&url.isHttps&&url.port==origin.port)
        val request=Request.Builder().url(url).header("Authorization","Bearer ${session.token}").header("X-Apex-Voice",voice)
            .header("X-Apex-Realtime-Consent","yes").build()
        return http.newWebSocket(request,listener)
    }
    val supportsIsolatedPairing:Boolean get()=origin.host=="apex-owner-test-isolated.fatihkoc7.workers.dev"&&context!=null
    suspend fun pairOwner():OwnerTestSession {
        require(supportsIsolatedPairing);val code=OwnerPairingStore.pendingCode()
        val app=checkNotNull(context);val alias=withContext(Dispatchers.IO){OwnerPairingStore.getOrCreate(app)}
        val publicKey=withContext(Dispatchers.IO){OwnerDeviceProof.publicKey(alias)}
        val begin=deviceCall("/owner-test/pair/begin",JSONObject().put("setupCode",code).put("publicKey",publicKey))
        val nonce=begin.getString("nonce");require(nonce.matches(Regex("[A-Za-z0-9_-]{43}")))
        val signature=withContext(Dispatchers.IO){OwnerDeviceProof.pairSign(alias,"enroll",nonce)}
        require(deviceCall("/owner-test/pair/finish",JSONObject().put("nonce",nonce).put("signature",signature)).getBoolean("ok"))
        OwnerPairingStore.completed();return loginPairedOwner()
    }
    suspend fun loginPairedOwner():OwnerTestSession {
        require(supportsIsolatedPairing)
        val app=checkNotNull(context);val pairAlias=withContext(Dispatchers.IO){checkNotNull(OwnerPairingStore.alias(app))}
        val nonce=deviceCall("/owner-test/pair/challenge",JSONObject()).getString("nonce");require(nonce.matches(Regex("[A-Za-z0-9_-]{43}")))
        val key=withContext(Dispatchers.IO){OwnerDeviceProof.create()}
        try {
            val signature=withContext(Dispatchers.IO){OwnerDeviceProof.pairSign(pairAlias,"login",nonce,key.publicKey)}
            val reply=deviceCall("/owner-test/pair/login",JSONObject().put("nonce",nonce).put("signature",signature).put("sessionKey",key.publicKey))
            val ttl=reply.getLong("expiresIn");val deviceId=reply.getString("deviceId");val deviceTtl=reply.getLong("deviceExpiresIn")
            require(ttl in 1..1800&&deviceId.matches(Regex("dev_[A-Za-z0-9_-]{43}"))&&deviceTtl in 1..2592000)
            return OwnerTestSession(reply.getString("token"),System.currentTimeMillis()+ttl*1000,deviceId=deviceId,deviceExpiresAt=System.currentTimeMillis()+deviceTtl*1000,deviceAlias=key.alias).also{require(it.active())}
        }catch(e:Exception){withContext(Dispatchers.IO){OwnerDeviceProof.clear(key.alias)};throw e}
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
    suspend fun exchangeGoogleToken(token:String):OwnerTestSession{
        val key=if(context!=null)withContext(Dispatchers.IO){OwnerDeviceProof.create()}else null
        try{
            val body=JSONObject().put("idToken",token);if(key!=null)body.put("deviceKey",key.publicKey)
            val reply=call("POST","/owner-test/login",body=body);val ttl=reply.getLong("expiresIn");require(ttl in 1..1800)
            val id=reply.optString("deviceId").takeIf{it.matches(Regex("dev_[A-Za-z0-9_-]{43}"))}
            val deviceTtl=reply.optLong("deviceExpiresIn",0).takeIf{it in 1..2592000}
            if(id==null||deviceTtl==null){key?.let{OwnerDeviceProof.clear(it.alias)}}
            return OwnerTestSession(reply.getString("token"),System.currentTimeMillis()+ttl*1000,
                deviceId=id?.takeIf{deviceTtl!=null&&key!=null},deviceExpiresAt=if(deviceTtl!=null&&key!=null)System.currentTimeMillis()+deviceTtl*1000 else 0,
                deviceAlias=key?.alias?.takeIf{id!=null&&deviceTtl!=null}).also{require(it.active())}
        }catch(e:Exception){key?.let{OwnerDeviceProof.clear(it.alias)};throw e}
    }
    suspend fun configuration(session:OwnerTestSession)=call("GET","/owner-test/models",session)
    suspend fun startupConfiguration(session:OwnerTestSession):JSONObject {ensureFresh(session,60000);return initialConfiguration(session)}
    suspend fun initialConfiguration(session:OwnerTestSession):JSONObject=withContext(Dispatchers.IO){
        check(session.active())
        val url=checkNotNull(origin.resolve("/owner-test/models"))
        check(url.host==origin.host&&url.scheme=="https"&&url.port==origin.port)
        val req=Request.Builder().url(url).header("Authorization","Bearer "+session.token).get().build()
        restoreHttp.newCall(req).execute().use{response->
            if(!response.isSuccessful){
                val code=runCatching{JSONObject(response.peekBody(2048).string()).optString("error")}.getOrDefault("")
                throw OwnerHttpError(response.code,code.takeIf{it.matches(Regex("[a-z_]{1,60}"))}.orEmpty())
            }
            check(session.active())
            JSONObject(response.body?.string().orEmpty()).also{it.getJSONArray("providers")}
        }
    }
    suspend fun models(session: OwnerTestSession) = configuration(session).getJSONArray("providers")
    suspend fun media(session:OwnerTestSession,kind:String,prompt:String,approvedPaid:Boolean):OwnerMediaOutput {
        require(approvedPaid&&kind=="image"&&prompt.isNotBlank()&&prompt.length<=1500)
        val reply=call("POST","/owner-test/media",session,JSONObject().put("kind",kind).put("prompt",prompt).put("approvePaid",true)); val mime=reply.getString("mime");val encoded=reply.getString("data");require(encoded.length<=2_800_000)
        val bytes=Base64.getDecoder().decode(encoded);require(bytes.size in 16..2_097_152)
        require(mime=="image/jpeg"&&bytes[0].toInt() and 255==255&&bytes[1].toInt() and 255==216)
        return OwnerMediaOutput(mime,bytes)
    }
    suspend fun chatDetailed(session:OwnerTestSession,provider:String,prompt:String,approvedPaid:Boolean,automatic:Boolean=false):OwnerChatReply {
        require(provider in ownerTestModelIds && prompt.isNotBlank() && prompt.length<=4000)
        val r=call("POST","/owner-test/chat",session,JSONObject().put("provider",provider).put("prompt",prompt).put("approvePaid",approvedPaid).put("automatic",automatic))
        return OwnerChatReply(r.getString("text"),r.optString("model").takeIf{it.matches(Regex("[A-Za-z0-9._:/-]{1,150}"))},r.optBoolean("fallback"))
    }
    suspend fun chat(session:OwnerTestSession,provider:String,prompt:String,approvedPaid:Boolean):String=chatDetailed(session,provider,prompt,approvedPaid).text
    suspend fun balances(session:OwnerTestSession):Map<String,String>{
        val a=call("GET","/owner-test/balances",session).optJSONArray("balances")?:return emptyMap()
        return (0 until a.length()).mapNotNull{i->val row=a.optJSONObject(i)?:return@mapNotNull null;val id=row.optString("id");val c=row.optJSONObject("credit")?:return@mapNotNull null;val amount=c.optString("amount");val currency=c.optString("currency");val kind=c.optString("kind");if(id !in ownerTestModelIds||!amount.matches(Regex("[0-9]{1,12}\\.[0-9]{2}"))||currency !in setOf("USD","CNY")||kind !in setOf("key_limit","account_balance"))null else id to (if(kind=="key_limit")"Anahtar limiti: $amount $currency"else "$amount $currency")}.toMap()
    }
    suspend fun startTask(session: OwnerTestSession,prompt:String,approvedPaid:Boolean): String {
        require(approvedPaid && prompt.isNotBlank() && prompt.length<=4000)
        return call("POST","/owner-test/tasks",session,JSONObject().put("prompt",prompt).put("approvePaid",true)).getString("id").also { ownerTestTaskPath(it) }
    }
    suspend fun socialStatus(session:OwnerTestSession)=call("GET","/owner-test/social/status",session)
    suspend fun socialConfigure(session:OwnerTestSession,body:JSONObject)=call("POST","/owner-test/social/configure",session,body)
    suspend fun socialPreview(session:OwnerTestSession)=call("POST","/owner-test/social/preview",session,JSONObject())
    suspend fun downloadSocialPreview(session:OwnerTestSession,id:String,destination:java.io.File):Boolean {
        require(id.matches(Regex("preview-\\d{4}-\\d{2}-\\d{2}T\\d{2}")))
        return downloadOwnerFile(session,"/owner-test/social/preview/$id",destination,28L*1024*1024,"ftyp")
    }
    private suspend fun downloadOwnerFile(session:OwnerTestSession,path:String,destination:java.io.File,max:Long,magic:String):Boolean=withContext(Dispatchers.IO){
        ensureFresh(session);require(session.active());val url=checkNotNull(origin.resolve(path));require(url.host==origin.host&&url.isHttps)
        val request=Request.Builder().url(url).header("Authorization","Bearer ${session.token}").get().build()
        val result=try{http.newCall(request).execute().use{response->if(!response.isSuccessful)return@use false;val body=response.body?:return@use false;if(body.contentLength()>max)return@use false;var total=0L;body.byteStream().use{src->destination.outputStream().use{out->val b=ByteArray(32768);while(true){val n=src.read(b);if(n<0)break;total+=n;require(total<=max);out.write(b,0,n)}}};if(total<16)return@use false;destination.inputStream().use{val b=ByteArray(8);require(it.read(b)==8);require(String(b,if(magic=="ftyp")4 else 0,4,Charsets.US_ASCII)==magic)};true}}catch(_:Exception){false}
        if(!result)destination.delete();result
    }
    suspend fun task(session:OwnerTestSession,id:String)=call("GET",ownerTestTaskPath(id),session)
    suspend fun cancelTask(session:OwnerTestSession,id:String){call("POST",ownerTestTaskPath(id,true),session,JSONObject())}
    suspend fun logout(session:OwnerTestSession){try{
        renewalMutex.withLock{
            if(session.deviceId!=null&&session.deviceAlias!=null){
                for(attempt in 0..1){
                    try{deviceCall("/owner-test/device/logout",proof(session,"logout"));break}
                    catch(e:OwnerHttpError){if(e.status !in setOf(401,409)||attempt==1)throw e}
                }
            }else if(session.active())call("POST","/owner-test/logout",session,JSONObject())
        }
    }finally{session.deviceAlias?.let{OwnerDeviceProof.clear(it)};http.dispatcher.cancelAll()}}
}
