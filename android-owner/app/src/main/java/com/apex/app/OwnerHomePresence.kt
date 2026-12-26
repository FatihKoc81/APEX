package com.apex.app

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONObject

internal const val OWNER_AWAY_BLANK_MS=15*60*1000L
internal data class OwnerAwayStamp(val wall:Long,val elapsed:Long,val boot:Int)
internal fun readOwnerClock(context:Context)=OwnerAwayStamp(System.currentTimeMillis(),SystemClock.elapsedRealtime(),
    runCatching{Settings.Global.getInt(context.contentResolver,Settings.Global.BOOT_COUNT,-1)}.getOrDefault(-1))
internal fun ownerShouldOpenBlank(previous:OwnerAwayStamp,now:OwnerAwayStamp):Boolean{
    if(previous.wall<=0L||now.wall<=0L)return false
    val sameBoot=previous.boot>=0&&now.boot==previous.boot&&previous.elapsed>=0L&&now.elapsed>=previous.elapsed
    val away=if(sameBoot)now.elapsed-previous.elapsed else (now.wall-previous.wall).coerceAtLeast(0L)
    return away>=OWNER_AWAY_BLANK_MS
}
internal fun ownerDraftsWith(current:Map<String,String>,chatId:String,text:String):Map<String,String>{
    if(!chatId.matches(Regex("[A-Za-z0-9-]{8,64}")))return current
    if(text.isBlank())return current-chatId
    return (current-chatId+mapOf(chatId to text.take(4000))).entries.toList().takeLast(SAVED_CHATS).associate{it.toPair()}
}
internal fun encodeOwnerDrafts(drafts:Map<String,String>):JSONObject=JSONObject().also{json->
    drafts.entries.filter{it.key.matches(Regex("[A-Za-z0-9-]{8,64}"))&&it.value.isNotBlank()}.takeLast(SAVED_CHATS).forEach{json.put(it.key,it.value.take(4000))}
}
internal fun decodeOwnerDrafts(json:JSONObject?):Map<String,String>{
    if(json==null)return emptyMap()
    return json.keys().asSequence().take(SAVED_CHATS).filter{it.matches(Regex("[A-Za-z0-9-]{8,64}"))}.map{it to json.optString(it).take(4000)}.filter{it.second.isNotBlank()}.toMap()
}
internal fun ownerBlankChat(chats:List<MemberChat>,drafts:Map<String,String>):MemberChat=
    chats.firstOrNull{it.turns.isEmpty()&&drafts[it.id].isNullOrBlank()}?:MemberChat()
internal fun ownerHistoryTitle(chat:MemberChat,drafts:Map<String,String>)=if(chat.turns.isEmpty()&&!drafts[chat.id].isNullOrBlank())"Taslak · "+drafts.getValue(chat.id).replace("\n"," ").take(48) else chat.title
