package com.apex.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID

internal object OwnerDeviceProof {
    data class Enrollment(val alias:String,val publicKey:String)
    private const val prefix="apex.owner.device."
    fun validAlias(value:String?)=value?.matches(Regex("apex\\.owner\\.device\\.[a-f0-9-]{36}"))==true
    private fun store()=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
    fun exists(alias:String?):Boolean=validAlias(alias)&&runCatching{store().containsAlias(alias)}.getOrDefault(false)
    private fun encode(bytes:ByteArray)=Base64.encodeToString(bytes,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    fun create():Enrollment {
        val alias=prefix+UUID.randomUUID().toString()
        val pair=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").apply{
            initialize(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build())
        }.generateKeyPair()
        return Enrollment(alias,encode(pair.public.encoded))
    }
    fun sign(alias:String,action:String,id:String,nonce:String):String{
        require(validAlias(alias)&&action in setOf("renew","logout")&&id.matches(Regex("dev_[A-Za-z0-9_-]{43}"))&&nonce.matches(Regex("[A-Za-z0-9_-]{43}")))
        val key=store().getKey(alias,null) as? java.security.PrivateKey?:error("Device credential unavailable")
        val signer=Signature.getInstance("SHA256withECDSA");signer.initSign(key)
        signer.update(("apex-owner-device-v1\n"+action+"\n"+id+"\n"+nonce).toByteArray(Charsets.UTF_8))
        return encode(signer.sign())
    }
    fun publicKey(alias:String):String {
        require(validAlias(alias));return encode(checkNotNull(store().getCertificate(alias)).publicKey.encoded)
    }
    fun pairSign(alias:String,action:String,nonce:String,sessionKey:String?=null):String {
        require(validAlias(alias)&&action in setOf("enroll","login")&&nonce.matches(Regex("[A-Za-z0-9_-]{43}"))&&(action=="login")== (sessionKey!=null))
        val signer=Signature.getInstance("SHA256withECDSA");signer.initSign(store().getKey(alias,null) as? java.security.PrivateKey?:error("Device credential unavailable"))
        signer.update(ownerPairingPayload(action,nonce,publicKey(alias),sessionKey))
        return encode(signer.sign())
    }
    /** Explicit Test-device approval, domain-separated from device login and renewal. */
    fun signPlayOwnerApproval(alias:String,payload:String):String{
        require(validAlias(alias)&&payload.startsWith("apex-play-owner-approval-v1\n")&&payload.length<512)
        val signer=Signature.getInstance("SHA256withECDSA")
        signer.initSign(store().getKey(alias,null) as? java.security.PrivateKey?:error("Device credential unavailable"))
        signer.update(payload.toByteArray(Charsets.UTF_8));return encode(signer.sign())
    }
    fun clear(alias:String){if(validAlias(alias))runCatching{store().deleteEntry(alias)}}
}

/** Persistent owner pairing key is deliberately separate from short session device keys. */
internal object OwnerPairingStore {
    private const val prefs="apex_isolated_pairing_v1"
    private data class Pending(val code:String,val fingerprint:String,val expires:Long)
    private var pending:Pending?=null
    private fun hash(v:String)=java.security.MessageDigest.getInstance("SHA-256").digest(v.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    @Synchronized fun prepare(context:android.content.Context):String {
        val now=android.os.SystemClock.elapsedRealtime()
        pending?.takeIf{it.expires>now}?.let{return it.fingerprint}
        val alias=getOrCreate(context)
        val code=android.util.Base64.encodeToString(ByteArray(32).also{java.security.SecureRandom().nextBytes(it)},android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        val fingerprint="v1:"+hash(code)+":"+hash(OwnerDeviceProof.publicKey(alias))
        pending=Pending(code,fingerprint,now+45*60*1000L);return fingerprint
    }
    @Synchronized fun pendingCode():String=checkNotNull(pending?.takeIf{it.expires>android.os.SystemClock.elapsedRealtime()}).code
    @Synchronized fun completed(){pending=null}
    fun alias(context:android.content.Context):String?=context.getSharedPreferences(prefs,android.content.Context.MODE_PRIVATE).getString("keyAlias",null)?.takeIf{OwnerDeviceProof.exists(it)}
    @Synchronized fun getOrCreate(context:android.content.Context):String {
        alias(context)?.let{return it}
        val key=OwnerDeviceProof.create()
        if(!context.getSharedPreferences(prefs,android.content.Context.MODE_PRIVATE).edit().putString("keyAlias",key.alias).commit()){OwnerDeviceProof.clear(key.alias);error("Pairing credential could not be stored")}
        return key.alias
    }
}

internal fun ownerPairingPayload(action:String,nonce:String,publicKey:String,sessionKey:String?):ByteArray {
    require(action in setOf("enroll","login")&&nonce.matches(Regex("[A-Za-z0-9_-]{43}"))&&(action=="login")== (sessionKey!=null)&&publicKey!=sessionKey)
    fun hash(v:String)=java.security.MessageDigest.getInstance("SHA-256").digest(v.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    return ("apex-isolated-device-pair-v1\n"+action+"\n"+nonce+"\n"+hash(publicKey)+(sessionKey?.let{"\n"+hash(it)}?:"")).toByteArray(Charsets.UTF_8)
}
