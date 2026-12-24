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

internal enum class OwnerRestoreStatus { ABSENT, VALID, RENEWABLE, EXPIRED, UNREADABLE }
internal data class OwnerRestoreRecord(val status:OwnerRestoreStatus,val session:OwnerTestSession?=null)

internal fun ownerRestoreStatus(value:OwnerTestSession?,now:Long=System.currentTimeMillis()):OwnerRestoreStatus=when{
    value==null->OwnerRestoreStatus.UNREADABLE
    !value.token.matches(Regex("apxownertest1\\.[A-Za-z0-9_-]{43}"))->OwnerRestoreStatus.UNREADABLE
    value.deviceId!=null&&!value.renewable(now)->OwnerRestoreStatus.EXPIRED
    !value.active(now)&&value.renewable(now)->OwnerRestoreStatus.RENEWABLE
    !value.active(now)->OwnerRestoreStatus.EXPIRED
    else->OwnerRestoreStatus.VALID
}
internal fun ownerRestoreRejected(error:Throwable):Boolean =
    error is OwnerHttpError && error.status in setOf(401,403)
internal fun ownerWorkspaceAuthRejected(error:OwnerHttpError)=error.code=="owner_auth_required"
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
        require(context.packageName=="com.fatihkoc.apexassistant.test" && s.active())
        val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,checkNotNull(key(true)));require(c.iv.size==12)
        val raw=JSONObject().put("token",s.token).put("expiresAt",s.expiresAt).put("displayName",s.displayName).put("deviceId",s.deviceId).put("deviceExpiresAt",s.deviceExpiresAt).put("deviceAlias",s.deviceAlias).toString().toByteArray(Charsets.UTF_8)
        context.getSharedPreferences(prefs,Context.MODE_PRIVATE).edit().putString("v1",Base64.encodeToString(c.iv+c.doFinal(raw),Base64.NO_WRAP)).commit()
    }.getOrDefault(false)
    @Synchronized fun restore(context:Context):OwnerRestoreRecord {
        if(context.packageName!="com.fatihkoc.apexassistant.test")return OwnerRestoreRecord(OwnerRestoreStatus.ABSENT)
        val saved=context.getSharedPreferences(prefs,Context.MODE_PRIVATE).getString("v1",null)
            ?:return OwnerRestoreRecord(OwnerRestoreStatus.ABSENT)
        val session=runCatching {
            val b=Base64.decode(saved,Base64.NO_WRAP);require(b.size>28)
            val c=Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE,checkNotNull(key(false)),GCMParameterSpec(128,b,0,12))
            val j=JSONObject(String(c.doFinal(b,12,b.size-12),Charsets.UTF_8))
            OwnerTestSession(j.getString("token"),j.getLong("expiresAt"),
                j.optString("displayName").takeIf{it.isNotBlank()&&it!="null"}?.take(80),
                j.optString("deviceId").takeIf{it.matches(Regex("dev_[A-Za-z0-9_-]{43}"))},j.optLong("deviceExpiresAt",0),j.optString("deviceAlias").takeIf{OwnerDeviceProof.validAlias(it)})
        }.getOrNull()
        val status=if(session?.deviceId!=null&&!OwnerDeviceProof.exists(session.deviceAlias))OwnerRestoreStatus.UNREADABLE else ownerRestoreStatus(session)
        val usable=status in setOf(OwnerRestoreStatus.VALID,OwnerRestoreStatus.RENEWABLE)
        if(!usable){session?.deviceAlias?.let{OwnerDeviceProof.clear(it)};clear(context)}
        return OwnerRestoreRecord(status,session.takeIf{usable})
    }
    @Synchronized fun load(context:Context):OwnerTestSession? = restore(context).session
    @Synchronized fun replaceRenewed(context:Context,old:OwnerTestSession,fresh:OwnerTestSession):Boolean{
        val current=restore(context).session?:return false
        if(current.identityKey!=old.identityKey||current.deviceAlias!=old.deviceAlias||current.token!=old.token)return false
        return save(context,fresh)
    }
    @Synchronized fun clear(context:Context) {
        runCatching{KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias)}}
        context.getSharedPreferences(prefs,Context.MODE_PRIVATE).edit().clear().commit()
    }
}
