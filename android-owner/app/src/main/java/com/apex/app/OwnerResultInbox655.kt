package com.apex.app

import android.content.Context

/** An order's result comes back to the chat it was written in, once, also when the app was closed meanwhile. */
internal object OwnerResultInbox {
    private const val prefs="apex_task_results_v1";private const val limit=40
    private fun store(context:Context)=context.getSharedPreferences(prefs,Context.MODE_PRIVATE)
    fun waiting(context:Context):Map<String,String> =store(context).all.mapNotNull{(k,v)->(v as? String)?.let{k to it.substringBefore('|')}}.toMap()
    fun expect(context:Context,task:String,chat:String){
        if(!task.matches(Regex("multi_[A-Za-z0-9_-]{32}"))||!chat.matches(Regex("[A-Za-z0-9-]{8,64}")))return
        val p=store(context);val e=p.edit().putString(task,chat+"|"+System.currentTimeMillis())
        p.all.entries.sortedBy{(it.value as? String)?.substringAfter('|')?.toLongOrNull()?:0}.take((p.all.size-limit+1).coerceAtLeast(0)).forEach{e.remove(it.key)};e.apply()
    }
    fun done(context:Context,task:String)=store(context).edit().remove(task).apply()
}
/** The last line of every result: what this order really cost. Silent only when the server did not say it. */
internal fun ownerSpentText(spent:Double?)=if(spent==null||!spent.isFinite()||spent<0)"" else if(spent==0.0)"\n\nHarcanan: 0 $ (ücretsiz modeller)" else "\n\nHarcanan: ${ownerDollar(spent)}"
/** Null while the order is still open, empty when there is nothing to say (the person stopped it). */
internal fun ownerResultText(t:OwnerTaskView):String?=when(t.status){
    "completed"->(t.result?.trim()?.takeIf{it.isNotEmpty()}?:"İş bitti.")+(if(t.apks.isNotEmpty())"\n\nAPK hazır, Görevler ekranından indirebilirsin." else "")+ownerSpentText(t.spentUsd)
    "failed"->"Bu iş tamamlanamadı."+(t.error?.trim()?.takeIf{it.isNotEmpty()}?.let{" "+it.take(600)}?:"")+"\n\nGörevler ekranından yeniden deneyebilirsin."+(t.spentUsd?.takeIf{it>0}?.let(::ownerSpentText)?:"")
    "cancelled"->"";else->null
}
/** The finished orders written into their chats; the second value lists the orders that need no more waiting. */
internal fun ownerDeliverResults(chats:List<MemberChat>,rows:List<OwnerTaskView>,waiting:Map<String,String>):Pair<List<MemberChat>,List<String>>{
    var out=chats;val done=mutableListOf<String>()
    for(t in rows){val chat=waiting[t.id]?:continue;val text=ownerResultText(t)?:continue;done+=t.id
        if(text.isNotEmpty())out=out.map{c->if(c.id!=chat||c.turns.any{it.requestId==t.id})c else c.copy(turns=(c.turns+MemberTurn("assistant",text,requestId=t.id)).takeLast(SAVED_TURNS))}}
    return out to done
}
