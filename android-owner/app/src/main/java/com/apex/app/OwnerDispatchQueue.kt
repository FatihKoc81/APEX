package com.apex.app

import org.json.JSONArray
import org.json.JSONObject

/** A local, encrypted outbox. Work is never shown as accepted until the server returns a receipt. */
internal const val OWNER_OUTBOX_LIMIT=8
internal const val OWNER_OUTBOX_ATTEMPTS=3
// Failed requests do not consume the active transport slots. Keep a bounded, separate retry record.
internal const val OWNER_OUTBOX_RETAINED=24
internal const val OWNER_OUTBOX_STORAGE=OWNER_OUTBOX_LIMIT+OWNER_OUTBOX_RETAINED
// Worker 679 only deduplicates a chat request for 180s; leave a safety margin for transport.
internal const val OWNER_CHAT_RETRY_MS=90_000L
internal const val OWNER_DUPLICATE_NOTE="Sunucu bu isteği daha önce işledi. Yanıt bu cihaza ulaşmadı; yeniden gönderilmedi. Görevleri kontrol edebilirsin."
private const val OWNER_UNCERTAIN_NOTE="Önceki gönderimin sonucu doğrulanamadı. Yeniden gönderilmedi; sunucuda başlamış olabilecek işi Görevler’den kontrol edebilirsin."
private const val OWNER_NOT_SENT_NOTE="Yerel gönderim tamamlanmadı. Sunucuya yeniden gönderilmedi."

internal data class OwnerDispatchEntry(
    val chatId:String,val request:OwnerIngressRequest,val status:String="queued",val attempts:Int=0,
    val approvalText:String="",val error:String="",val firstAttemptAt:Long=0
){
    val id get()=request.requestId
    fun recover()=if(status=="sending")copy(status="retry",error="Son gönderimin sonucu doğrulanamadı. Yalnızca güvenli süre içinde aynı istek denetlenebilir.") else this
    fun retryable(now:Long=System.currentTimeMillis())=status=="retry"&&attempts<OWNER_OUTBOX_ATTEMPTS&&
        (attempts==0||request.forceCommand||firstAttemptAt>0&&now>=firstAttemptAt&&now-firstAttemptAt<OWNER_CHAT_RETRY_MS)

}
internal fun ownerDispatchReplace(items:List<OwnerDispatchEntry>,value:OwnerDispatchEntry)=items.map{if(it.id==value.id)value else it}
internal fun ownerDispatchAppend(turns:List<MemberTurn>,entry:OwnerDispatchEntry):List<MemberTurn> {
    if(turns.any{it.requestId==entry.id&&it.role=="user"})return turns
    return (turns+MemberTurn("user",entry.request.text,requestId=entry.id)).takeLast(SAVED_TURNS)
}
internal fun ownerDispatchComplete(turns:List<MemberTurn>,id:String,text:String,provider:String?=null):List<MemberTurn>{
    if(turns.any{it.requestId==id&&it.role=="assistant"})return turns
    val i=turns.indexOfFirst{it.requestId==id&&it.role=="user"}
    if(i<0)return turns
    return (turns.take(i)+turns[i].copy(deliveryNote=null)+MemberTurn("assistant",text,requestId=id,responseProvider=provider)+turns.drop(i+1)).takeLast(SAVED_TURNS)
}
// Delivery status belongs to the original user turn, never a fabricated assistant response.
internal fun ownerDispatchNote(turns:List<MemberTurn>,entry:OwnerDispatchEntry,note:String):List<MemberTurn>{
    if(turns.any{it.role=="assistant"&&it.requestId==entry.id})return turns
    return ownerDispatchAppend(turns,entry).map{if(it.role=="user"&&it.requestId==entry.id)it.copy(deliveryNote=note.take(1000))else it}
}
internal fun ownerTerminalHttpNote(e:OwnerHttpError):String?=when {
    e.code=="request_already_processed"->OWNER_DUPLICATE_NOTE
    e.code=="local_retry_window_expired"->OWNER_UNCERTAIN_NOTE
    e.code.startsWith("provider_")||e.code in setOf("free_provider_unavailable","negan_model_unavailable","daily_or_concurrency_limit","budget_exceeded","daily_budget_exceeded","task_budget_exceeded","invalid_request")->
        ownerMultiFailureText(e)+" Bu gönderim kapatıldı."
    else->null
}
internal fun ownerActiveDispatchCount(entries:List<OwnerDispatchEntry>)=entries.count{it.status in setOf("queued","sending","approval")}
internal data class OwnerQueueRecovery(val chats:List<MemberChat>,val dispatches:List<OwnerDispatchEntry>)
internal fun ownerRecoverQueue(chats:List<MemberChat>,entries:List<OwnerDispatchEntry>,now:Long=System.currentTimeMillis()):OwnerQueueRecovery{
    var restored=chats
    val retained=mutableListOf<OwnerDispatchEntry>()
    fun note(e:OwnerDispatchEntry,t:String){restored=restored.map{c->if(c.id==e.chatId)c.copy(turns=ownerDispatchNote(c.turns,e,t))else c}}
    for(e in entries){
        val chat=chats.firstOrNull{it.id==e.chatId}
        // A durable reply is already present: the queue record may have survived a crash after result persistence.
        if(chat?.turns?.any{it.role=="assistant"&&it.requestId==e.id}==true)continue
        if(e.status!="retry"){retained+=e;continue}
        val terminal=when {
            e.error.startsWith("Bu istek daha önce işlendi.")||e.error==OWNER_DUPLICATE_NOTE->OWNER_DUPLICATE_NOTE
            e.error.startsWith("Model şu anda kullanılamıyor.")||e.error.startsWith("Model sağlayıcısı bağlantıyı reddetti.")||
                e.error.startsWith("Sağlayıcı kredi/limit engeli")||e.error.startsWith("Ücretsiz model şu anda kullanılamıyor.")->
                e.error+" Bu gönderim kapatıldı."
            !e.retryable(now)->if(e.attempts==0)OWNER_NOT_SENT_NOTE else if(e.error.startsWith("Önceki sunucuya ait"))e.error else OWNER_UNCERTAIN_NOTE
            else->null
        }
        if(terminal!=null&&chat!=null)note(e,terminal) else retained+=e
    }
    val failures=retained.filter{it.status=="retry"&&!it.request.temporary}
    val overflow=failures.dropLast(OWNER_OUTBOX_RETAINED).map{it.id}.toSet()
    for(e in failures.filter{it.id in overflow})note(e,if(e.attempts==0)OWNER_NOT_SENT_NOTE else OWNER_UNCERTAIN_NOTE)
    return OwnerQueueRecovery(restored,retained.filterNot{it.id in overflow})
}
internal fun ownerReplyProvider(reply:OwnerIngressReply):String?=if(reply.kind=="chat")reply.provider?.takeIf{it.matches(Regex("[a-z][a-z0-9_]{1,63}"))}else null
internal fun ownerReplyProviderLabel(id:String):String=when(id){"apex_local"->"APEX · Yerel yanıt";"openai"->"OpenAI / ChatGPT";else->ownerFreeModelNames[id]?:id}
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
internal fun encodeOwnerDispatches(entries:List<OwnerDispatchEntry>):JSONArray=JSONArray(entries.filterNot{it.request.temporary}.take(OWNER_OUTBOX_STORAGE).map{e->
    val r=e.request
    JSONObject().put("chat",e.chatId).put("id",r.requestId).put("text",r.text).put("source",r.source).put("provider",r.provider)
        .put("history",JSONArray(boundedOwnerHistory(r.history).map{JSONObject().put("role",it.role).put("content",it.content)}))
        .put("force",r.forceCommand).put("free",r.freeOnly).put("state",e.status).put("attempts",e.attempts)
        .put("approval",e.approvalText.take(12000)).put("error",e.error.take(1000)).put("firstAttemptAt",e.firstAttemptAt)
        .put("repository",r.repository).put("branch",r.sourceBranch).put("dynamicProviderVerified",r.dynamicProviderVerified).put("pipelineProfile",r.pipelineProfile)
})
internal fun decodeOwnerDispatches(rows:JSONArray?):List<OwnerDispatchEntry> = (0 until minOf(rows?.length()?:0,OWNER_OUTBOX_STORAGE)).mapNotNull{i->
    runCatching{
        val o=checkNotNull(rows?.optJSONObject(i));val h=o.optJSONArray("history")?:JSONArray()
        val r=OwnerIngressRequest(o.getString("text"),o.getString("source"),o.getString("provider"),
            boundedOwnerHistory((0 until minOf(h.length(),12)).map{j->h.getJSONObject(j).let{OwnerIngressTurn(it.getString("role"),it.getString("content"))}}),
            requestId=o.getString("id"),forceCommand=o.optBoolean("force"),freeOnly=o.optBoolean("free"),
            repository=o.optString("repository").takeIf{it.isNotBlank()&&it!="null"},sourceBranch=o.optString("branch").takeIf{it.isNotBlank()&&it!="null"},dynamicProviderVerified=o.optBoolean("dynamicProviderVerified"),pipelineProfile=o.optString("pipelineProfile").takeIf{it.isNotBlank()&&it!="null"})
        val chat=o.getString("chat");val state=o.getString("state");require(chat.matches(Regex("[A-Za-z0-9-]{8,64}"))&&r.valid()&&state in setOf("queued","sending","retry","approval"))
        OwnerDispatchEntry(chat,r,state,o.optInt("attempts").coerceIn(0,OWNER_OUTBOX_ATTEMPTS),o.optString("approval").take(12000),o.optString("error").take(1000),o.optLong("firstAttemptAt").coerceAtLeast(0)).recover()
    }.getOrNull()
}.distinctBy{it.id}

/** Never replay old-host queued commands into an independent newly paired gateway. The local message and receipt remain available. */
internal fun ownerDispatchesForIndependentPairing(entries:List<OwnerDispatchEntry>):List<OwnerDispatchEntry> = entries.map {
    it.copy(status="retry",attempts=OWNER_OUTBOX_ATTEMPTS,approvalText="",error="Önceki sunucuya ait istek; yeni Test hesabında otomatik gönderilmeyecek.")
}
