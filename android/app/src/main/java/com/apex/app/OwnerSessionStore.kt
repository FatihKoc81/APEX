package com.apex.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

internal object OwnerSessionStore {
    private const val alias="apex.owner.test.session.v1"
    private const val prefs="apex_owner_test_session"
    private fun key(create:Boolean):SecretKey? {
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias,null) as? SecretKey)?.let { return it }
        if(!create)return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    @Synchronized fun save(context:Context,s:OwnerTestSession):Boolean=runCatching {
        require(context.packageName in setOf("com.fatihkoc.apexassistant.test","com.fatihkoc.apexassistant") && s.active())
        val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,checkNotNull(key(true)));require(c.iv.size==12)
        val raw=JSONObject().put("token",s.token).put("expiresAt",s.expiresAt).put("displayName",s.displayName).toString().toByteArray(Charsets.UTF_8)
        context.getSharedPreferences(prefs,Context.MODE_PRIVATE).edit().putString("v1",Base64.encodeToString(c.iv+c.doFinal(raw),Base64.NO_WRAP)).commit()
    }.getOrDefault(false)
    @Synchronized fun load(context:Context):OwnerTestSession? {
        if(context.packageName !in setOf("com.fatihkoc.apexassistant.test","com.fatihkoc.apexassistant"))return null
        val saved=context.getSharedPreferences(prefs,Context.MODE_PRIVATE).getString("v1",null)?:return null
        return runCatching { val b=Base64.decode(saved,Base64.NO_WRAP);require(b.size>28);val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,checkNotNull(key(false)),GCMParameterSpec(128,b,0,12));val j=JSONObject(String(c.doFinal(b,12,b.size-12),Charsets.UTF_8));OwnerTestSession(j.getString("token"),j.getLong("expiresAt"),j.optString("displayName").takeIf{it.isNotBlank()&&it!="null"}?.take(80)).takeIf { it.active() } }.getOrNull().also { if(it==null)clear(context) }
    }
    @Synchronized fun clear(context:Context) {
        runCatching{KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias)}}
        context.getSharedPreferences(prefs,Context.MODE_PRIVATE).edit().clear().commit()
    }
}
