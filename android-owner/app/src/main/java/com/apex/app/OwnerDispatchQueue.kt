package com.apex.app

import org.json.JSONArray
import org.json.JSONObject

/** A local, encrypted outbox. Work is never shown as accepted until the server returns a receipt. */
internal const val OWNER_OUTBOX_LIMIT=8
internal const val OWNER_OUTBOX_ATTEMPTS=3
internal data class OwnerDispatchEntry(
    val chatId:String,val request:OwnerIngressRequest,val status:String="queued",val attempts:Int=0,
    val approvalText:String="",val error:String=""
){
    val id get()=request.requestId
    fun recover()=if(status=="sending")copy(status="retry",error="Son gönderimin sonucu doğrulanmadı. Aynı istekle yeniden denetleyebilirsin.") else this
    fun retryable()=status=="retry"&&attempts<OWNER_OUTBOX_ATTEMPTS
}
internal fun ownerDispatchReplace(items:List<OwnerDispatchEntry>,value:OwnerDispatchEntry)=items.map{if(it.id==value.id)value else it}
internal fun ownerDispatchAppend(turns:List<MemberTurn>,entry:OwnerDispatchEntry):List<MemberTurn> {
    if(turns.any{it.requestId==entry.id&&it.role=="user"})return turns
    return (turns+MemberTurn("user",entry.request.text,requestId=entry.id)).takeLast(SAVED_TURNS)
}
internal fun ownerDispatchComplete(turns:List<MemberTurn>,id:String,text:String):List<MemberTurn>{
    if(turns.any{it.requestId==id&&it.role=="assistant"})return turns
    val i=turns.indexOfFirst{it.requestId==id&&it.role=="user"}
    if(i<0)return turns
    return (turns.take(i+1)+MemberTurn("assistant",text,requestId=id)+turns.drop(i+1)).takeLast(SAVED_TURNS)
}
internal fun ownerDispatchHistory(turns:List<MemberTurn>,id:String):List<OwnerIngressTurn>{
    val i=turns.indexOfFirst{it.role=="user"&&it.requestId==id}
    return boundedOwnerHistory(turns.take(if(i<0)turns.size else i).map{OwnerIngressTurn(it.role,it.text)})
}
internal fun ownerKnownPublicProject(text:String):String{
    // Compatibility with the already deployed owner's older resolver. Only this known public repo
    // alias is shipped; all actual repository and branch discovery belongs to the verified owner API.
    val n=text.lowercase(java.util.Locale("tr")).replace('ı','i')
    if(Regex("""(?<![\p{L}\p{N}_])fatihkoc81/""").containsMatchIn(n))return text
    if(Regex("""(?<![\p{L}\p{N}_])hiz(?![\p{L}\p{N}_])""").containsMatchIn(n)&&
        Regex("""(?<![\p{L}\p{N}_])hiz\s+(?:uygulama|depo|apk|proje)""").containsMatchIn(n)&&
        Regex("""geliştir|duzelt|düzelt|güncelle|guncelle|uygula|incele|test et""").containsMatchIn(n))
        return "GitHub deposu: FatihKoc81/Hiz\n"+text
    return text
}
internal fun encodeOwnerDispatches(entries:List<OwnerDispatchEntry>):JSONArray=JSONArray(entries.filterNot{it.request.temporary}.take(OWNER_OUTBOX_LIMIT).map{e->
    val r=e.request
    JSONObject().put("chat",e.chatId).put("id",r.requestId).put("text",r.text).put("source",r.source).put("provider",r.provider)
        .put("history",JSONArray(boundedOwnerHistory(r.history).map{JSONObject().put("role",it.role).put("content",it.content)}))
        .put("force",r.forceCommand).put("free",r.freeOnly).put("state",e.status).put("attempts",e.attempts)
        .put("approval",e.approvalText.take(12000)).put("error",e.error.take(1000))
        .put("repository",r.repository).put("branch",r.sourceBranch).put("dynamicProviderVerified",r.dynamicProviderVerified).put("pipelineProfile",r.pipelineProfile)
})
internal fun decodeOwnerDispatches(rows:JSONArray?):List<OwnerDispatchEntry> = (0 until minOf(rows?.length()?:0,OWNER_OUTBOX_LIMIT)).mapNotNull{i->
    runCatching{
        val o=checkNotNull(rows?.optJSONObject(i));val h=o.optJSONArray("history")?:JSONArray()
        val r=OwnerIngressRequest(o.getString("text"),o.getString("source"),o.getString("provider"),
            boundedOwnerHistory((0 until minOf(h.length(),12)).map{j->h.getJSONObject(j).let{OwnerIngressTurn(it.getString("role"),it.getString("content"))}}),
            requestId=o.getString("id"),forceCommand=o.optBoolean("force"),freeOnly=o.optBoolean("free"),
            repository=o.optString("repository").takeIf{it.isNotBlank()&&it!="null"},sourceBranch=o.optString("branch").takeIf{it.isNotBlank()&&it!="null"},dynamicProviderVerified=o.optBoolean("dynamicProviderVerified"),pipelineProfile=o.optString("pipelineProfile").takeIf{it.isNotBlank()&&it!="null"})
        val chat=o.getString("chat");val state=o.getString("state");require(chat.matches(Regex("[A-Za-z0-9-]{8,64}"))&&r.valid()&&state in setOf("queued","sending","retry","approval"))
        OwnerDispatchEntry(chat,r,state,o.optInt("attempts").coerceIn(0,OWNER_OUTBOX_ATTEMPTS),o.optString("approval").take(12000),o.optString("error").take(1000)).recover().let{entry->
            // Retain the old local receipt/message, but never replay a previous manager architecture.
            if(r.forceCommand&&r.pipelineProfile!=OWNER_PIPELINE_PROFILE662)entry.copy(status="retry",attempts=OWNER_OUTBOX_ATTEMPTS,approvalText="",error="Eski uzman akışına ait istek. Geçmiş korunur; yeni Kimi akışında otomatik gönderilmez.") else entry
        }
    }.getOrNull()
}.distinctBy{it.id}

/** Never replay old-host queued commands into an independent newly paired gateway. The local message and receipt remain available. */
internal fun ownerDispatchesForIndependentPairing(entries:List<OwnerDispatchEntry>):List<OwnerDispatchEntry> = entries.map {
    it.copy(status="retry",attempts=OWNER_OUTBOX_ATTEMPTS,approvalText="",error="Önceki sunucuya ait istek; yeni Test hesabında otomatik gönderilmeyecek.")
}
