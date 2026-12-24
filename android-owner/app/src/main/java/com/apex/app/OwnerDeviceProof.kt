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
    fun clear(alias:String){if(validAlias(alias))runCatching{store().deleteEntry(alias)}}
}
