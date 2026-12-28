package com.apex.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

internal const val SAVED_CHATS = 40
internal const val SAVED_TURNS = 100
private const val SAVED_TEXT = 12_000

/** What the app shows at once on start: the chats, the open chat and the last known model list. */
internal data class OwnerWorkspaceSnapshot(val chats: List<MemberChat> = emptyList(), val chatId: String? = null, val config: JSONObject? = null, val dispatches:List<OwnerDispatchEntry> = emptyList(), val drafts:Map<String,String> = emptyMap(), val chatMetadata:Map<String,OwnerChatMeta659> = emptyMap())

internal fun encodeOwnerChats(chats: List<MemberChat>, chatId: String?, dispatches:List<OwnerDispatchEntry> = emptyList(),pinned:Set<String> = emptySet()): JSONObject {
    val used = chats.filter { it.turns.isNotEmpty() }; val pending=dispatches.filterNot{it.request.temporary}.map{it.chatId}.toSet()
    val pendingRows=used.filter{it.id in pending}
    val important = pendingRows+used.filter{it.id !in pending&&it.id in pinned}.takeLast((SAVED_CHATS-pendingRows.size).coerceAtLeast(0))
    val importantIds=important.map{it.id}.toSet()
    val last = (important+used.filterNot{it.id in importantIds}.takeLast((SAVED_CHATS-important.size).coerceAtLeast(0))).distinctBy{it.id}
    val open = used.firstOrNull { it.id == chatId }
    val kept = if (open == null || open in last) last else listOf(open) + last.filterNot{it.id==open.id}.dropLast(1)
    return JSONObject().put("chatId", chatId ?: JSONObject.NULL).put("dispatches",encodeOwnerDispatches(dispatches)).put("chats", JSONArray(kept.map { c ->
        JSONObject().put("id", c.id).put("turns", JSONArray(c.turns.takeLast(SAVED_TURNS).map { JSONObject().put("role", it.role).put("text", it.text.take(SAVED_TEXT)).put("requestId",it.requestId).put("deliveryNote",it.deliveryNote).put("responseProvider",it.responseProvider) }))
    }))
}

internal fun decodeOwnerChats(json: JSONObject): Pair<List<MemberChat>, String?> {
    val rows = json.getJSONArray("chats")
    val chats = (0 until minOf(rows.length(), SAVED_CHATS)).map { rows.getJSONObject(it) }.mapNotNull { c ->
        val turns = c.getJSONArray("turns")
        val list = (0 until minOf(turns.length(), SAVED_TURNS)).map { turns.getJSONObject(it) }
            .filter { it.optString("role") in setOf("user", "assistant") }.map { MemberTurn(it.getString("role"), it.getString("text"),requestId=it.optString("requestId").takeIf(::ownerMultiUuid),deliveryNote=it.optString("deliveryNote").takeIf{v->v.isNotBlank()&&v!="null"}?.take(1000),responseProvider=it.optString("responseProvider").takeIf{v->v.matches(Regex("[a-z][a-z0-9_]{1,63}"))}) }
        c.optString("id").takeIf { it.matches(Regex("[A-Za-z0-9-]{8,64}")) && list.isNotEmpty() }?.let { MemberChat(it, list) }
    }.distinctBy { it.id }
    return chats to json.optString("chatId").takeIf { id -> chats.any { it.id == id } }
}

/** Only the fields the home screen draws: no balance, key or account detail is kept from the server answer. */
internal fun ownerConfigForCache(config: JSONObject): JSONObject {
    fun pick(name: String, keys: List<String>) = JSONArray().also { out ->
        config.optJSONArray(name)?.let { rows -> for (i in 0 until minOf(rows.length(), 40)) { val r = rows.optJSONObject(i) ?: continue
            out.put(JSONObject().also { o -> keys.forEach { k -> if (r.has(k)) o.put(k, r.get(k)) } }) } }
    }
    return JSONObject().put("providers", pick("providers", listOf("id", "configured", "model", "free", "taskOnly"))).put("creative", pick("creative", listOf("id", "ready"))).also{if(config.optString("manager")=="Negan")it.put("manager","Negan")}
}

/** Encrypted with a device-bound key and outside backups; removed when the owner signs out. */
internal object OwnerWorkspaceStore {
    private const val ALIAS = "apex.owner.workspace.v1"
    private const val MODE = "AES/GCM/NoPadding"
    private fun file(context: Context, name: String) = File(context.noBackupFilesDir, "owner-$name.bin")
    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    private fun write(context: Context, name: String, json: JSONObject) {
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, checkNotNull(key(true))) }
        require(cipher.iv.size == 12)
        val target = file(context, name); val part = File(target.path + ".part")
        part.writeBytes(cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8)))
        check(part.renameTo(target))
    }
    private fun read(context: Context, name: String): JSONObject? = runCatching {
        val bytes = file(context, name).takeIf { it.isFile && it.length() in 29..40_000_000 }?.readBytes() ?: return null
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.DECRYPT_MODE, checkNotNull(key(false)), GCMParameterSpec(128, bytes, 0, 12)) }
        JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
    }.getOrNull()

    /** A durable encrypted tombstone prevents a queued draft/chat write from resurrecting a deleted row. */
    private fun deletedChatIds(context:Context):Set<String> {
        val saved=read(context,"deleted-chats")?.optJSONArray("ids")?:return emptySet()
        return (0 until minOf(saved.length(),50000)).mapNotNull{saved.optString(it).takeIf{v->v.matches(Regex("[A-Za-z0-9-]{8,64}"))}}.toSet()
    }
    @Synchronized fun deleteChat(context:Context,id:String,chats:List<MemberChat>,chatId:String?,dispatches:List<OwnerDispatchEntry>,drafts:Map<String,String>,clearLocalUnsent:Boolean=false):Boolean=runCatching {
        val selected=dispatches.filter{it.chatId==id}
        require(id.matches(Regex("[A-Za-z0-9-]{8,64}"))&&(selected.isEmpty()||clearLocalUnsent&&selected.all(::localChatDeleteSafe659)))
        val ids=deletedChatIds(context)+id
        require(ids.size<=50000)
        // This atomic encrypted commit is the deletion point; old async snapshots are filtered below.
        write(context,"deleted-chats",JSONObject().put("ids",JSONArray(ids.toList())))
        // Even if a later compaction fails, load/save always respect the already durable tombstone.
        saveChats(context,chats.filterNot{it.id==id},chatId?.takeUnless{it==id},dispatches.filterNot{it.chatId==id})
        saveDrafts(context,drafts-id)
        runCatching{write(context,"chat-meta",encodeChatMetadata659(decodeChatMetadata659(read(context,"chat-meta"))-id))}
        true
    }.getOrDefault(false)

    @Synchronized fun saveChatMeta659(context:Context,id:String,meta:OwnerChatMeta659):Boolean=runCatching {
        require(id.matches(Regex("[A-Za-z0-9-]{8,64}")))
        val deleted=deletedChatIds(context);require(id !in deleted)
        val storedChats=read(context,"chats")?.let{runCatching{decodeOwnerChats(it).first.map{row->row.id}.toSet()}.getOrNull()}.orEmpty()
        val storedDrafts=decodeOwnerDrafts(read(context,"drafts")).keys
        val retained=storedChats+storedDrafts+id
        val current=decodeChatMetadata659(read(context,"chat-meta")).filterKeys{it !in deleted&&it in retained}
        val next=OwnerChatMeta659(normalizeChatTitle659(meta.title),meta.pinned)
        val records=if(next.title==null&&!next.pinned)current-id else current-id+(id to next)
        require(records.size<=128)
        write(context,"chat-meta",encodeChatMetadata659(records));true
    }.getOrDefault(false)
    @Synchronized fun load(context: Context): OwnerWorkspaceSnapshot {
        val saved=read(context,"chats")
        val (decoded,id)=saved?.let{runCatching{decodeOwnerChats(it)}.getOrNull()}?:(emptyList<MemberChat>() to null)
        val deleted=deletedChatIds(context)
        val chats=decoded.filterNot{it.id in deleted}
        val dispatches=decodeOwnerDispatches(saved?.optJSONArray("dispatches")).filter{e->chats.any{c->c.id==e.chatId}}
        val drafts=decodeOwnerDrafts(read(context,"drafts")).filterKeys{it !in deleted}
        val restored=chats.map{c->c.copy(turns=dispatches.filter{it.chatId==c.id}.fold(c.turns){turns,e->ownerDispatchAppend(turns,e)})}.let{rows->rows+drafts.keys.filterNot{key->rows.any{it.id==key}}.map{MemberChat(it)}}
        val recovered=ownerRecoverQueue(restored,dispatches)
        val selected=read(context,"presence")?.optString("chatId")?.takeIf{v->restored.any{it.id==v}}?:id?.takeIf{v->restored.any{it.id==v}}?:saved?.optString("chatId")?.takeIf{v->restored.any{it.id==v}}
        return OwnerWorkspaceSnapshot(recovered.chats,selected,read(context,"config")?.takeIf{it.optJSONArray("providers")!=null},recovered.dispatches,drafts,
            decodeChatMetadata659(read(context,"chat-meta")).filterKeys{key->key !in deleted&&restored.any{it.id==key}})
    }
    @Synchronized fun saveChats(context: Context,chats:List<MemberChat>,chatId:String?,dispatches:List<OwnerDispatchEntry> = emptyList()):Boolean = runCatching{
        val deleted=deletedChatIds(context)
        val pinned=decodeChatMetadata659(read(context,"chat-meta")).filterValues{it.pinned}.keys-deleted
        write(context,"chats",encodeOwnerChats(chats.filterNot{it.id in deleted},chatId?.takeUnless{it in deleted},dispatches.filterNot{it.chatId in deleted},pinned));true
    }.getOrDefault(false)
    @Synchronized fun saveConfig(context: Context, config: JSONObject) { runCatching { write(context, "config", ownerConfigForCache(config)) } }
    @Synchronized fun managerAlias(context:Context):String=normalizeManagerAlias(read(context,"appearance")?.optString("managerAlias").orEmpty())
    @Synchronized fun saveManagerAlias(context:Context,name:String):Boolean=runCatching{write(context,"appearance",JSONObject().put("managerAlias",normalizeManagerAlias(name)));true}.getOrDefault(false)
    @Synchronized fun saveDrafts(context:Context,drafts:Map<String,String>):Boolean=runCatching{val deleted=deletedChatIds(context);write(context,"drafts",encodeOwnerDrafts(drafts.filterKeys{it !in deleted}));true}.getOrDefault(false)
    @Synchronized fun markOwnerAway(context:Context,chatId:String,stamp:OwnerAwayStamp=readOwnerClock(context)):Boolean=runCatching{
        write(context,"presence",JSONObject().put("chatId",chatId).put("wall",stamp.wall).put("elapsed",stamp.elapsed).put("boot",stamp.boot));true
    }.getOrDefault(false)
    /** Atomic consume. A later configuration recreation cannot reuse the same away interval. */
    @Synchronized fun consumeOwnerAway(context:Context,now:OwnerAwayStamp=readOwnerClock(context)):Boolean{
        val saved=read(context,"presence")?:return false
        if(!file(context,"presence").delete())return false
        val previous=OwnerAwayStamp(saved.optLong("wall",0),saved.optLong("elapsed",-1),saved.optInt("boot",-1))
        return ownerShouldOpenBlank(previous,now)
    }
    /** Manual Remote Agent packet never leaves encrypted local storage; bind to paired device. */
    @Synchronized fun loadRemoteManual657(context:Context,device:String):JSONObject?{
        if(context.packageName!="com.fatihkoc.apexassistant.test"||!device.matches(Regex("dev_[A-Za-z0-9_-]{43}")))return null
        val saved=read(context,"remote-manual")?:return null
        return saved.optJSONObject("cache").takeIf{saved.optString("device")==device}
    }
    @Synchronized fun saveRemoteManual657(context:Context,device:String,value:JSONObject?):Boolean=runCatching{
        require(context.packageName=="com.fatihkoc.apexassistant.test"&&device.matches(Regex("dev_[A-Za-z0-9_-]{43}")))
        if(value==null){
            val target=file(context,"remote-manual")
            val part=File(target.path+".part")
            require(!target.exists()||target.delete())
            require(!part.exists()||part.delete())
        }else{
            require(value.toString().toByteArray(Charsets.UTF_8).size<=180000)
            write(context,"remote-manual",JSONObject().put("device",device).put("cache",value))
        }
        true
    }.getOrDefault(false)
    @Synchronized fun clear(context: Context) {
        listOf("chats", "config", "appearance", "drafts", "presence", "remote-manual", "deleted-chats", "chat-meta").forEach { runCatching { file(context, it).delete(); File(file(context, it).path + ".part").delete() } }
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(ALIAS) } }
    }
}
