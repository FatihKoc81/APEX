package com.apex.app

import android.app.Activity
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal enum class PlayAccess { OWNER, MEMBER, DENIED }

/** Consume only trusted session claims returned by the backend, never Google email/role claims from the client. */
internal fun playAccess(role: String, legacyOwner: Boolean, memberChat: Boolean): PlayAccess = when {
    role == "owner" && legacyOwner -> PlayAccess.OWNER
    role == "member" && !legacyOwner && memberChat -> PlayAccess.MEMBER
    else -> PlayAccess.DENIED
}

internal data class PlaySession(val token: String, val expiresAt: Long, val access: PlayAccess, val displayName: String? = null, val review: Boolean = false, val reviewVision: Boolean = false, val verifiedGoogleSubject:String?=null, val ownerLinkEligible:Boolean=false) {
    fun active(now: Long = System.currentTimeMillis()): Boolean = expiresAt > now
    fun scopedVoice(now: Long = System.currentTimeMillis()): Boolean =
        access == PlayAccess.MEMBER && reviewVision && active(now) &&
            token.matches(Regex(if (review) "apxreview1\\.[A-Za-z0-9_-]{43}" else "apxplay1\\.[A-Za-z0-9_-]{43}"))
}

/** Fail closed: Play account credentials must never reach a legacy Render or Workers fallback. */
internal object PlayOrigin {
    internal fun parse(raw: String): HttpUrl? = raw.toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
            it.encodedPath == "/" && it.query == null && it.fragment == null &&
            it.host != "apex-oknl.onrender.com" && it.host != "apex-yedek.fatihkoc7.workers.dev"
    }

    val configured = parse(BuildConfig.PLAY_ACCOUNT_API_ORIGIN)
    fun owns(url: HttpUrl): Boolean = configured?.let { it.scheme == url.scheme && it.host == url.host && it.port == url.port } == true
    fun url(path: String): String = checkNotNull(configured) { "Play oturum sunucusu ayarlanmadı." }
        .resolve(path)?.takeIf(::owns)?.toString() ?: throw IllegalArgumentException("Geçersiz Play sunucu yolu.")
}

// An isolated reviewer does not authenticate via Google, so its availability
// depends only on the validated dedicated HTTPS origin and server capability.
internal fun playReviewConfigured(origin: HttpUrl?) = origin != null
internal fun playGoogleConfigured(origin: HttpUrl?, clientId: String) = playReviewConfigured(origin) && clientId.isNotBlank()

/** AES/GCM key lives in Android Keystore; storage contains only ciphertext and a fresh nonce. */
internal object PlaySessionStore {
    private const val PREFS = "apex_play_session"
    private const val VALUE = "v1"
    private const val ALIAS = "apex.play.session.v1"
    private const val IV_BYTES = 12
    private const val MODE = "AES/GCM/NoPadding"

    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    @Synchronized fun load(context: Context): PlaySession? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = p.getString(VALUE, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            require(bytes.size > IV_BYTES + 16)
            val cipher = Cipher.getInstance(MODE)
            cipher.init(Cipher.DECRYPT_MODE, checkNotNull(key(false)), GCMParameterSpec(128, bytes, 0, IV_BYTES))
            val json = JSONObject(String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8))
            PlaySession(json.getString("token"), json.getLong("expiresAt"), PlayAccess.valueOf(json.getString("access")), json.optString("displayName").takeIf { it.isNotBlank() }, json.optBoolean("review"), json.optBoolean("reviewVision"))
                .takeIf { it.token.isNotBlank() && it.active() && it.access != PlayAccess.DENIED }
        }.getOrNull().also { if (it == null) clear(context) else PlayMemberCache.bind(context,it) }
    }

    @Synchronized fun save(context: Context, session: PlaySession): Boolean = runCatching {
        val cipher = Cipher.getInstance(MODE)
        cipher.init(Cipher.ENCRYPT_MODE, checkNotNull(key(true)))
        require(cipher.iv.size == IV_BYTES)
        val json = JSONObject().put("token", session.token).put("expiresAt", session.expiresAt).put("access", session.access.name).put("displayName", session.displayName.orEmpty()).put("review", session.review).put("reviewVision", session.reviewVision)
        val value = Base64.encodeToString(cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(VALUE, value).commit().also{if(it)PlayMemberCache.bind(context,session)}
    }.getOrDefault(false)

    @Synchronized fun clear(context: Context) {
        PlayMemberCache.clear(context)
        // Remove the key as well as the ciphertext. A failed preference write cannot make the old credential usable.
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(ALIAS) } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(VALUE).commit()
    }

    fun ownerToken(context: Context): String = "" // No legacy owner bridge in the Play APK.
}

internal data class PlayChatReply(val text: String, val reportId: String?)

internal class PlayHttpError(val status: Int) : IOException("Play sunucusu isteği kabul etmedi.")

internal object PlayAccountApi {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).callTimeout(75, TimeUnit.SECONDS).build()

    val reviewConfigured: Boolean get() = playReviewConfigured(PlayOrigin.configured)
    val configured: Boolean get() = playGoogleConfigured(PlayOrigin.configured, BuildConfig.PLAY_GOOGLE_CLIENT_ID)

    private suspend fun call(method: String, path: String, token: String? = null, body: JSONObject? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val req = Request.Builder().url(PlayOrigin.url(path)).apply {
                if (token != null) header("Authorization", "Bearer ${token}")
                header("Accept", "application/json")
            }.method(method, body?.toString()?.toRequestBody(JSON_TYPE)).build()
            http.newCall(req).execute().use {
                if (!it.isSuccessful) throw PlayHttpError(it.code)
                JSONObject(it.body?.string().orEmpty().ifBlank { "{}" })
            }
        }

    private fun access(response: JSONObject): PlayAccess {
        val account = response.getJSONObject("account")
        val capabilities = response.getJSONObject("capabilities")
        return playAccess(account.getString("role"), capabilities.optBoolean("legacyOwner"), capabilities.optBoolean("groqText") || capabilities.optBoolean("byokText"))
    }

    private fun displayName(response: JSONObject): String? = response.getJSONObject("account")
        .optString("displayName").trim().take(80).takeIf { it.isNotBlank() && it != "null" }

    private suspend fun googleIdToken(activity: Activity, purpose: String? = null, session: PlaySession? = null): String {
        check(configured)
        val challenge = JSONObject()
        if (purpose != null) challenge.put("purpose", purpose)
        val nonce = call("POST", "/play/auth/challenge", session?.token, challenge).getString("nonce")
        return googleTokenForNonce(activity, nonce)
    }

    suspend fun signInChallenge(): String = call("POST", "/play/auth/challenge", body=JSONObject()).getString("nonce")
    suspend fun googleTokenForNonce(activity: Activity, nonce: String): String {
        require(nonce.matches(Regex("[A-Za-z0-9_-]{43}")))
        val option = GetSignInWithGoogleOption.Builder(BuildConfig.PLAY_GOOGLE_CLIENT_ID).setNonce(nonce).build()
        val credential = CredentialManager.create(activity).getCredential(
            context = activity, request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        ).credential
        if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            throw IOException("Google kimliği alınamadı.")
        }
        return GoogleIdTokenCredential.createFrom(credential.data).idToken
    }

    suspend fun signIn(activity: Activity): PlaySession {
        return signInWithGoogleToken(googleIdToken(activity))
    }
    suspend fun signInWithGoogleToken(idToken:String):PlaySession {
        val data = call("POST", "/play/auth/google", body = JSONObject().put("idToken", idToken))
        return parseSession(data, expectReview = false)
    }

    suspend fun reviewAvailable(): Boolean = reviewConfigured && call("GET", "/play/auth/options").optBoolean("reviewAccess")

    suspend fun signInForReview(code: String): PlaySession {
        check(reviewConfigured)
        require(Regex("^[A-Za-z0-9_-]{43,96}$").matches(code))
        val data = call("POST", "/play/auth/review", body = JSONObject().put("code", code))
        return parseSession(data, expectReview = true)
    }

    private fun verifiedSubject(response:JSONObject):String? = response.getJSONObject("account").optString("googleSubject").takeIf{response.getJSONObject("capabilities").optBoolean("ownerLinkEligible")&&playPairSubject.matches(it)}
    private fun parseSession(data: JSONObject, expectReview: Boolean): PlaySession {
        val expires = data.getLong("expiresIn")
        require(expires in 1..2_592_000)
        val session = PlaySession(data.getString("token"), System.currentTimeMillis() + expires * 1_000L, access(data), displayName(data), data.getJSONObject("account").optBoolean("review"), data.getJSONObject("capabilities").optBoolean("reviewVision"), if(expectReview)null else verifiedSubject(data),!expectReview&&verifiedSubject(data)!=null)
        require(!session.reviewVision || session.scopedVoice())
        require(session.token.isNotBlank() && session.access == PlayAccess.MEMBER)
        require(session.review == expectReview && (!session.review || session.access == PlayAccess.MEMBER))
        return session
    }

    suspend fun resume(session: PlaySession): PlaySession {
        val data = call("GET", "/play/auth/me", session.token)
        val validated = session.copy(access = access(data), displayName = displayName(data), review = data.getJSONObject("account").optBoolean("review"), reviewVision = data.getJSONObject("capabilities").optBoolean("reviewVision"), verifiedGoogleSubject = if(session.review)null else verifiedSubject(data), ownerLinkEligible = !session.review&&verifiedSubject(data)!=null)
        require(!validated.reviewVision || validated.scopedVoice())
        require(validated.active() && validated.access == PlayAccess.MEMBER)
        require(!validated.review || validated.access == PlayAccess.MEMBER)
        return validated
    }
    /** Recheck current verified owner MEMBER admission only at the existing Play origin.
     * The Play access token never leaves this host for the private binding candidate. */
    suspend fun ownerBindingAdmission(session:PlaySession):String {
        require(session.active()&&session.access==PlayAccess.MEMBER&&!session.review&&session.ownerLinkEligible)
        val data=call("GET","/play/owner-link/eligibility",session.token)
        val subject=data.optString("googleSubject")
        if(!data.optBoolean("eligible")||!data.optBoolean("privatePairingRequiresTestConsent")||!playPairSubject.matches(subject)||subject!=session.verifiedGoogleSubject)throw PlayOwnerCandidateDenied()
        return subject
    }
    suspend fun revoke(session: PlaySession) {
        call("POST", "/play/auth/logout", session.token, JSONObject())
    }

    suspend fun deleteAccount(activity: Activity, session: PlaySession): Boolean {
        require(session.active() && session.access != PlayAccess.DENIED && !session.review)
        val idToken = googleIdToken(activity, purpose = "delete", session = session)
        val response = call("POST", "/play/auth/delete-account", session.token,
            JSONObject().put("confirm", true).put("idToken", idToken))
        if (response.opt("ok") != true) throw IOException("Sunucu hesap silme işlemini doğrulamadı.")
        return !response.optBoolean("deletionPending")
    }

    suspend fun deleteReviewAccount(session: PlaySession, code: String) {
        require(session.active() && session.review && session.access == PlayAccess.MEMBER)
        require(Regex("^[A-Za-z0-9_-]{43,96}$").matches(code))
        val response = call("POST", "/play/auth/review/delete-account", session.token,
            JSONObject().put("confirm", true).put("code", code))
        if (response.opt("ok") != true) throw IOException("İnceleme hesabı silinemedi.")
    }

    suspend fun clearGoogleState(context: Context) {
        CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
    }

    suspend fun providers(session: PlaySession) = call("GET", "/play/providers", session.token).getJSONArray("providers")
    suspend fun saveProvider(session: PlaySession, id: String, apiKey: String) {
        call("PUT", "/play/providers/${requireOwnerProvider(session, id)}", session.token, JSONObject().put("apiKey", apiKey))
    }
    suspend fun removeProvider(session: PlaySession, id: String) {
        call("DELETE", "/play/providers/${requireOwnerProvider(session, id)}", session.token)
    }
    suspend fun chat(session: PlaySession, id: String, messages: org.json.JSONArray): PlayChatReply {
        val response = call("POST", "/play/chat", session.token, JSONObject().put("provider", if (id == "groq") id else requireOwnerProvider(session, id)).put("messages", messages))
        return PlayChatReply(response.getString("text"), response.optString("reportId").takeIf { it.matches(Regex("[A-Za-z0-9_-]{43}")) })
    }

    suspend fun report(session: PlaySession, reportId: String) {
        require(reportId.matches(Regex("[A-Za-z0-9_-]{43}")))
        check(call("POST", "/play/report", session.token, JSONObject().put("reportId", reportId).put("confirm", true)).optBoolean("ok"))
    }

    private fun requireOwnerProvider(session: PlaySession, id: String): String {
        require(session.access == PlayAccess.OWNER && !session.review && id in setOf("deepseek", "kimi"))
        return id
    }
}
