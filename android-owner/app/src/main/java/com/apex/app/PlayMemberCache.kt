package com.apex.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class PlayAwayStamp(val wall:Long,val elapsed:Long,val boot:Int)
internal fun playClock(context:Context)=PlayAwayStamp(System.currentTimeMillis(),SystemClock.elapsedRealtime(),
    runCatching{Settings.Global.getInt(context.contentResolver,Settings.Global.BOOT_COUNT)}.getOrDefault(-1))
internal fun playShouldOpenBlank(previous:PlayAwayStamp?,now:PlayAwayStamp):Boolean {
    if(previous==null)return false
    val delta=if(previous.boot>=0&&previous.boot==now.boot&&now.elapsed>=previous.elapsed) now.elapsed-previous.elapsed else now.wall-previous.wall
    return delta>=900_000
}
internal fun playDraftsWith(current:Map<String,String>,id:String,input:String):Map<String,String> =
    if(input.isBlank())current-id else (current+(id to input.take(4000)))
internal fun playBlankChat(chats:List<MemberChat>,drafts:Map<String,String>):MemberChat =
    chats.firstOrNull{it.turns.isEmpty()&&drafts[it.id].isNullOrBlank()}?:MemberChat()
internal fun playHistoryTitle(chat:MemberChat,drafts:Map<String,String>)=if(chat.turns.isEmpty()&&!drafts[chat.id].isNullOrBlank())"Taslak · "+drafts.getValue(chat.id).replace("\n"," ").take(48) else chat.title
internal data class PlayMemberSnapshot(val chats:List<MemberChat> = listOf(MemberChat()),val selected:String?=null,val drafts:Map<String,String> = emptyMap(), val away:PlayAwayStamp?=null,val revision:Long=0)

/**
 * Public member cache only. The encrypted record is bound to the exact active server-issued
 * session, not a display name or an unverified Google claim. It survives process death for
 * the same session, but a new login/expired/revoked token cannot recover the prior history.
 * Temporary/private chat is never passed to this store. No export, network or owner authority.
 */
internal object PlayMemberCache {
    private const val PREFS="apex_play_member_cache"
    private const val VALUE="v1"
    private const val ALIAS="apex.play.member.cache.v1"
    private const val MAX_BYTES=2_000_000
    private const val MODE="AES/GCM/NoPadding"
    private var boundTokenHash:ByteArray?=null
    private var lastWritten=Long.MIN_VALUE
    private fun valid(session:PlaySession)=session.active()&&session.access==PlayAccess.MEMBER&&session.token.matches(Regex("apx(?:play|review)1\\.[A-Za-z0-9_-]{43}"))
    private fun aad(session:PlaySession)=MessageDigest.getInstance("SHA-256").digest(("APEX-PLAY-MEMBER-CACHE-V1\u0000"+session.token).toByteArray(Charsets.UTF_8))
    private fun key(create:Boolean):SecretKey? {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        if(!create)return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    @Synchronized fun bind(context:Context,session:PlaySession) {
        if(!valid(session)){clear(context);return}
        val hash=aad(session)
        if(boundTokenHash!=null&&!checkNotNull(boundTokenHash).contentEquals(hash))clear(context)
        boundTokenHash=hash
    }
    private fun bound(session:PlaySession)=boundTokenHash?.contentEquals(aad(session))==true
    @Synchronized fun load(context:Context,session:PlaySession):PlayMemberSnapshot? {
        if(!valid(session)||!bound(session))return null
        val raw=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getString(VALUE,null)?:return null
        return runCatching{
            val bytes=Base64.decode(raw,Base64.NO_WRAP)
            require(bytes.size in 29..(MAX_BYTES+28))
            val cipher=Cipher.getInstance(MODE)
            cipher.init(Cipher.DECRYPT_MODE,checkNotNull(key(false)),GCMParameterSpec(128,bytes,0,12))
            cipher.updateAAD(aad(session))
            val json=JSONObject(String(cipher.doFinal(bytes,12,bytes.size-12),Charsets.UTF_8))
            val array=json.getJSONArray("chats")
            require(array.length() in 1..300)
            val chats=(0 until array.length()).map{i->
                val c=array.getJSONObject(i);val id=c.getString("id")
                require(id.matches(Regex("[0-9a-fA-F-]{36}")))
                val turns=c.getJSONArray("turns")
                require(turns.length()<=2000)
                MemberChat(id,(0 until turns.length()).map{j->
                    val t=turns.getJSONObject(j);val role=t.getString("role");require(role=="user"||role=="assistant")
                    MemberTurn(role,t.getString("text"),t.optString("reportId").takeIf{it.isNotBlank()})
                })
            }
            require(chats.map{it.id}.toSet().size==chats.size)
            val d=json.optJSONObject("drafts")?:JSONObject()
            val drafts=chats.mapNotNull{c->d.optString(c.id).takeIf{it.isNotBlank()}?.let{c.id to it.take(4000)}}.toMap()
            val clock=json.optJSONObject("away")?.let{PlayAwayStamp(it.getLong("wall"),it.getLong("elapsed"),it.getInt("boot"))}
            PlayMemberSnapshot(chats,json.optString("selected").takeIf{id->chats.any{it.id==id}},drafts,clock)
        }.getOrNull()
    }
    @Synchronized fun save(context:Context,session:PlaySession,snapshot:PlayMemberSnapshot):Boolean=runCatching{
        require(valid(session)&&bound(session))
        require(snapshot.revision>=lastWritten)
        val chats=snapshot.chats;require(chats.size in 1..300)
        val array=JSONArray()
        for(c in chats){require(c.turns.size<=2000);val turns=JSONArray();for(t in c.turns){
            require(t.role=="user"||t.role=="assistant")
            turns.put(JSONObject().put("role",t.role).put("text",t.text).put("reportId",t.reportId.orEmpty()))
        };array.put(JSONObject().put("id",c.id).put("turns",turns))}
        val drafts=JSONObject();for(c in chats)snapshot.drafts[c.id]?.takeIf{it.isNotBlank()}?.let{drafts.put(c.id,it.take(4000))}
        val json=JSONObject().put("chats",array).put("selected",snapshot.selected.orEmpty()).put("drafts",drafts)
        snapshot.away?.let{json.put("away",JSONObject().put("wall",it.wall).put("elapsed",it.elapsed).put("boot",it.boot))}
        val payload=json.toString().toByteArray(Charsets.UTF_8);require(payload.size<=MAX_BYTES)
        val cipher=Cipher.getInstance(MODE);cipher.init(Cipher.ENCRYPT_MODE,checkNotNull(key(true)))
        require(cipher.iv.size==12);cipher.updateAAD(aad(session))
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString(VALUE,Base64.encodeToString(cipher.iv+cipher.doFinal(payload),Base64.NO_WRAP)).commit().also{if(it)lastWritten=snapshot.revision}
    }.getOrDefault(false)

    @Synchronized fun clear(context:Context) {
        boundTokenHash=null;lastWritten=Long.MIN_VALUE
        runCatching{KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(ALIAS)}}
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().remove(VALUE).commit()
    }
}
