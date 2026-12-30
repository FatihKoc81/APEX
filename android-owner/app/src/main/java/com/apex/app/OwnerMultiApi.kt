package com.apex.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

/**
 * Scoped multi-agent APIs. This is deliberately additive: legacy owner task methods,
 * ordinary member routes and the pinned owner origin remain unchanged.
 */
internal data class OwnerIngressTurn(val role:String,val content:String)
internal data class OwnerIngressRequest(
    val text:String,val source:String,val provider:String,
    val history:List<OwnerIngressTurn> = emptyList(),val temporary:Boolean = false,
    val requestId:String = UUID.randomUUID().toString(),val forceCommand:Boolean = false,
    val classifyOnly:Boolean = false,val freeOnly:Boolean = false,
    val repository:String?=null,val sourceBranch:String?=null,val dynamicProviderVerified:Boolean=false,val pipelineProfile:String?=null
) {
    fun valid() = text.isNotBlank() && text.length<=4000 &&
        source in setOf("text","microphone","realtime") &&
        (provider=="auto"||provider in ownerTestModelIds||provider in ownerFreeModelNames||(dynamicProviderVerified&&provider.matches(Regex("[a-z][a-z0-9_]{1,31}")))) &&
        ownerMultiUuid(requestId) && history.size<=20 &&
        (repository==null||ownerRepoName(repository)) && (sourceBranch==null||repository!=null&&ownerRepoBranch(sourceBranch)) &&
        (pipelineProfile==null||pipelineProfile==OWNER_PIPELINE_PROFILE662&&forceCommand&&!temporary) &&
        history.all{it.role in setOf("user","assistant")}
    fun sameSubmission(other:OwnerIngressRequest)=copy(requestId=other.requestId)==other
}
internal data class OwnerIngressReply(
    val kind:String,val text:String,val id:String?=null,val status:String?=null,
    val provider:String?=null,val requestId:String?=null,val action:String?=null,val receipt:String?=null,val quotaPaidFallback:Boolean=false
)
internal data class OwnerTaskApproval(val id:String,val action:String,val description:String)
internal data class OwnerTaskUsage662(val inputTokens:Long?,val outputTokens:Long?,val costUsd:Double?,val estimated:Boolean)
internal data class OwnerTaskStep(
    val id:String,val role:String,val provider:String,val status:String,val attempts:Int,
    val text:String?,val branch:String?,val error:String?,val dependsOn:List<String>,
    val model:String?=null,val usage:OwnerTaskUsage662?=null
)
internal data class OwnerTaskArtifact(val name:String,val url:String,val sha256:String?)
internal data class OwnerCreativeArtifact664(val id:String,val name:String,val mime:String,val sha256:String,val size:Int,val chunks:Int)
internal data class OwnerTaskView(
    val id:String,val prompt:String,val status:String,val priority:Int,
    val progress:Int?,val spentUsd:Double?,val reservedUsd:Double?,val budgetUsd:Double?,val estimatedSpend:Boolean,
    val steps:List<OwnerTaskStep>,val result:String?,val error:String?,val approval:OwnerTaskApproval?,
    val created:String,val updated:String,val apks:List<OwnerTaskArtifact>,val receipt:String?=null,val repository:String?=null,val sourceBranch:String?=null,val manager:String?=null,val pipelineProfile:String?=null,val events:List<TeamEvent> =emptyList(),val creativeArtifacts:List<OwnerCreativeArtifact664> = emptyList()
)
internal data class OwnerTaskSettings(
    val taskBudgetUsd:Double,val dailyBudgetUsd:Double,val maxTasks:Int,val maxAgents:Int,
    val dailySpentUsd:Double?=null,val monthlyBudgetUsd:Double?=null,
    val monthlySpentUsd:Double?=null,val monthlyReservedUsd:Double?=null,val monthlyLedgerComplete:Boolean?=null
){
    fun valid() = taskBudgetUsd.isFinite()&&dailyBudgetUsd.isFinite()&&taskBudgetUsd>=0&&dailyBudgetUsd>=0&&
        taskBudgetUsd<=dailyBudgetUsd&&dailyBudgetUsd<=10000&&maxTasks in 1..4&&maxAgents in 1..6
}
internal fun ownerMultiUuid(value:String)=value.matches(Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
internal fun ownerMultiTaskPath(id:String):String{
    require(ownerMultiUuid(id)||id.matches(Regex("task_[A-Za-z0-9_-]{43}"))||id.matches(Regex("multi_[A-Za-z0-9_-]{32}")))
    return "/owner-test/tasks/$id"
}
internal fun ownerTaskPollDelay(screenOpen:Boolean,active:Boolean,error:Boolean):Long = when {
    error -> 60000L
    active -> 3000L
    screenOpen -> 30000L
    else -> 60000L
}
internal val ownerTaskStates=setOf("queued","running","paused","waiting_approval","completed","failed","cancelled")
internal val ownerApprovalActions=setOf("budget","paid_task","paid_chat","spend","delete","external_message","external_share","purchase")
internal fun ownerTaskAllowedControls(status:String):Set<String> = when(status){
    "queued","running"->setOf("pause","cancel","priority")
    "paused"->setOf("resume","cancel","priority")
    "waiting_approval"->setOf("approve","cancel","priority")
    "failed","cancelled"->setOf("retry")
    else->emptySet()
}
internal fun ownerPrivateApk(id:String,url:String):Boolean=runCatching{
    val path=ownerMultiTaskPath(id)
    url.startsWith(path+"/apk/")&&url.removePrefix(path+"/apk/").matches(Regex("[0-9]{1,3}"))
}.getOrDefault(false)
internal fun ownerVerifiedApk(url:String):Boolean=runCatching{
    val u=URI(url)
    u.scheme=="https"&&u.host=="github.com"&&u.port==-1&&u.userInfo==null&&
        u.query==null&&u.fragment==null&&
        u.rawPath.matches(Regex("/FatihKoc81/[A-Za-z0-9._-]+/releases/download/[A-Za-z0-9._-]+/[A-Za-z0-9._-]+\\.apk"))
}.getOrDefault(false)
internal fun boundedOwnerHistory(history:List<OwnerIngressTurn>):List<OwnerIngressTurn>{
    var bounded=history.filter{it.role in setOf("user","assistant")}.takeLast(12).map{it.copy(content=it.content.takeLast(1500))}
    while(bounded.isNotEmpty()&&bounded.sumOf{it.content.toByteArray(Charsets.UTF_8).size+40}>5000)bounded=bounded.drop(1)
    return bounded
}
private fun JSONObject.textOrNull(key:String,max:Int=4000):String? =
    if(isNull(key)||!has(key))null else optString(key).trim().takeIf{it.isNotEmpty()}?.take(max)
private fun JSONObject.cost(key:String):Double? =
    if(isNull(key)||!has(key))null else optDouble(key,Double.NaN).takeIf{it.isFinite()&&it>=0}
private fun JSONArray.objects(limit:Int):List<JSONObject> =(0 until minOf(length(),limit)).mapNotNull{optJSONObject(it)}
private fun JSONArray.strings(limit:Int):List<String> =(0 until minOf(length(),limit)).mapNotNull{optString(it).takeIf{x->x.isNotBlank()}?.take(100)}
internal fun parseOwnerTaskView(j:JSONObject):OwnerTaskView{
    val id=j.getString("id");ownerMultiTaskPath(id)
    val status=j.getString("status");require(status in ownerTaskStates)
    val steps=j.optJSONArray("steps")?.objects(100).orEmpty().map{s->
        OwnerTaskStep(s.getString("id").take(100),s.optString("role").take(100),s.optString("provider").take(80),
            s.optString("status").take(60),s.optInt("attempts",0).coerceAtLeast(0),
            s.textOrNull("text",8000),s.textOrNull("branch",300),s.textOrNull("error",1000),
            s.optJSONArray("dependsOn")?.strings(50).orEmpty(),
            s.textOrNull("model",150)?.takeIf{it.matches(Regex("[A-Za-z0-9._:/-]{1,150}"))},
            s.optJSONObject("usage")?.let{u->
                fun tokens(key:String):Long?=if(u.has(key)&&!u.isNull(key))u.optLong(key,-1).takeIf{it in 0..100000000L}else null
                val i=tokens("inputTokens");val o=tokens("outputTokens");val cost=u.cost("costUsd")
                if(i==null&&o==null&&cost==null)null else OwnerTaskUsage662(i,o,cost,u.optBoolean("estimated",true))
            })
    }
    val approval=j.optJSONObject("approval")?.let{
        val aid=it.textOrNull("id",200);val action=it.textOrNull("action",60)
        val desc=it.textOrNull("description",12000)
        if(aid!=null&&action!=null&&desc!=null)OwnerTaskApproval(aid,action,desc)else null
    }
    val apks=j.optJSONArray("apks")?.objects(20).orEmpty().mapNotNull{
        val url=it.optString("url")
        val sha=it.textOrNull("sha256",64)?.takeIf{s->s.matches(Regex("[a-fA-F0-9]{64}"))}
        if(it.optBoolean("verified",false)&&(ownerVerifiedApk(url)||(sha!=null&&ownerPrivateApk(id,url))))
            OwnerTaskArtifact(it.optString("name","APK").take(150),url,sha)
        else null
    }
    val creative=j.optJSONArray("artifacts")?.objects(8).orEmpty().mapNotNull{a->
        val aid=a.optString("id");val name=a.optString("name");val mime=a.optString("mime");val digest=a.optString("sha256");val size=a.optInt("size");val chunks=a.optInt("chunks")
        if(a.optBoolean("verified")&&aid.matches(Regex("[a-f0-9]{64}"))&&digest.matches(Regex("[a-f0-9]{64}"))&&size in 1..33554432&&chunks==(size+327679)/327680&&((name=="nano-banana.png"&&mime=="image/png")||(name=="nano-banana.jpg"&&mime=="image/jpeg")||(name=="tripo.glb"&&mime=="model/gltf-binary"))&&a.optString("downloadPath")=="/owner-test/creative-artifacts/$aid")
            OwnerCreativeArtifact664(aid,name,mime,digest,size,chunks) else null
    }
    val progress=j.optDouble("progress",Double.NaN).takeIf{it.isFinite()&&it in 0.0..100.0}?.toInt()
    return OwnerTaskView(id,j.optString("prompt").take(4000),status,j.optInt("priority",0).coerceIn(0,9),
        progress,j.cost("spentUsd"),j.cost("reservedUsd"),j.cost("budgetUsd"),j.optBoolean("estimatedSpend",true),steps,
        j.textOrNull("result",16000),j.textOrNull("error",3000),approval,
        j.optString("created").take(40),j.optString("updated").take(40),apks,j.textOrNull("receipt",128)?.takeIf{it.matches(Regex("[A-Za-z0-9_-]{43,128}"))},j.textOrNull("repository",120)?.takeIf(::ownerRepoName),j.textOrNull("sourceBranch",150)?.takeIf(::ownerRepoBranch),j.textOrNull("manager",32)?.takeIf{it=="Negan"},j.textOrNull("pipelineProfile",64)?.takeIf{it==OWNER_PIPELINE_PROFILE662},events=parseTeamEvents(j.optJSONArray("events")),creativeArtifacts=creative)
}
internal fun parseOwnerTaskSettings(j:JSONObject):OwnerTaskSettings =
    OwnerTaskSettings(j.getDouble("taskBudgetUsd"),j.getDouble("dailyBudgetUsd"),j.getInt("maxTasks"),
        j.getInt("maxAgents"),j.cost("dailySpentUsd"),j.cost("monthlyBudgetUsd"),
        j.cost("monthlySpentUsd"),j.cost("monthlyReservedUsd"),
        if(j.has("monthlyLedgerComplete")&&!j.isNull("monthlyLedgerComplete"))j.optBoolean("monthlyLedgerComplete")else null).also{require(it.valid())}

internal suspend fun OwnerTestApi.ingress(
    session:OwnerTestSession,request:OwnerIngressRequest,approvePaid:Boolean=false,retryNotAfter:Long?=null
):OwnerIngressReply{
    require(request.valid())
    val history=boundedOwnerHistory(request.history)
    val transformed=if(request.repository!=null) "GitHub deposu: "+request.repository+"\n"+request.text else ownerKnownPublicProject(request.text)
    require(transformed.length<=4000)
    val payload=JSONObject().put("text",transformed).put("source",request.source)
        .put("provider",request.provider).put("requestId",request.requestId)
        .put("temporary",request.temporary).put("approvePaid",approvePaid)
        .put("forceCommand",request.forceCommand).put("classifyOnly",request.classifyOnly).put("freeOnly",request.freeOnly)
        .put("history",JSONArray(history.map{JSONObject().put("role",it.role).put("content",it.content)}))
    request.repository?.let{payload.put("repository",it)}
    request.sourceBranch?.let{payload.put("sourceBranch",it)}
    request.pipelineProfile?.let{payload.put("pipelineProfile",it)}
    val j=call("POST","/owner-test/ingress",session,payload,retryNotAfter)
    val kind=j.getString("kind");require(kind in setOf("chat","command","clarify","approval"))
    val id=j.textOrNull("id",100)
    if(kind=="command"){require(id!=null);ownerMultiTaskPath(id)}
    if(kind=="approval")require(j.optString("requestId")==request.requestId)
    val text=j.textOrNull("text",12000).orEmpty()
    require(text.isNotBlank()||(kind=="chat"&&request.classifyOnly))
    return OwnerIngressReply(kind,text,id,j.textOrNull("status",60),
        j.textOrNull("provider",80),j.textOrNull("requestId",100),j.textOrNull("action",60),j.textOrNull("receipt",128)?.takeIf{it.matches(Regex("[A-Za-z0-9_-]{43,128}"))},j.optString("provider")=="openai"&&j.optBoolean("fallback")&&j.optString("fallbackReason")=="verified_free_quota_exhausted")
}
internal data class OwnerTaskPage(val tasks:List<OwnerTaskView>,val nextCursor:String?)
internal fun ownerTaskArchiveCursor(value:String?):String?{
    if(value==null)return null
    require(value.matches(Regex("multi_[A-Za-z0-9_-]{32}")))
    return value
}
internal fun ownerTaskListPath(cursor:String?=null):String =
    "/owner-test/tasks"+(ownerTaskArchiveCursor(cursor)?.let{"?cursor=$it"}?:"")
internal fun mergeOwnerArchivedTasks(existing:List<OwnerTaskView>,page:List<OwnerTaskView>):List<OwnerTaskView>{
    // Retain display order of earlier pages, taking current details for repeated IDs.
    val rows=linkedMapOf<String,OwnerTaskView>()
    existing.forEach{rows[it.id]=it};page.forEach{rows[it.id]=it}
    return rows.values.toList()
}
internal fun parseOwnerTaskPage(j:JSONObject):OwnerTaskPage =
    OwnerTaskPage(j.getJSONArray("tasks").objects(150).map(::parseOwnerTaskView).distinctBy{it.id},
        ownerTaskArchiveCursor(j.textOrNull("nextCursor",100)))
internal suspend fun OwnerTestApi.multiTaskPage(session:OwnerTestSession,cursor:String?=null):OwnerTaskPage =
    parseOwnerTaskPage(call("GET",ownerTaskListPath(cursor),session))
internal suspend fun OwnerTestApi.multiTasks(session:OwnerTestSession):List<OwnerTaskView> =
    multiTaskPage(session).tasks
internal suspend fun OwnerTestApi.multiTask(session:OwnerTestSession,id:String):OwnerTaskView =
    parseOwnerTaskView(call("GET",ownerMultiTaskPath(id),session))
internal suspend fun OwnerTestApi.multiTaskControl(session:OwnerTestSession,id:String,action:String,
    approvalId:String?=null,budgetUsd:Double?=null,priority:Int?=null):OwnerTaskView{
    require(action in setOf("pause","resume","retry","cancel","approve","priority"))
    require(action!="approve"||!approvalId.isNullOrBlank())
    require(action!="priority"||(priority!=null&&priority in 0..9))
    require(budgetUsd==null||(budgetUsd.isFinite()&&budgetUsd>=0&&budgetUsd<=10000))
    val body=JSONObject().put("action",action)
    if(approvalId!=null)body.put("approvalId",approvalId)
    if(budgetUsd!=null)body.put("budgetUsd",budgetUsd)
    if(priority!=null)body.put("priority",priority)
    return parseOwnerTaskView(call("POST",ownerMultiTaskPath(id)+"/control",session,body)).also{require(it.id==id)}
}
internal suspend fun OwnerTestApi.multiSettings(session:OwnerTestSession):OwnerTaskSettings =
    parseOwnerTaskSettings(call("GET","/owner-test/task-settings",session))
internal suspend fun OwnerTestApi.saveMultiSettings(session:OwnerTestSession,value:OwnerTaskSettings):OwnerTaskSettings{
    require(value.valid())
    return parseOwnerTaskSettings(call("PUT","/owner-test/task-settings",session,
        JSONObject().put("taskBudgetUsd",value.taskBudgetUsd).put("dailyBudgetUsd",value.dailyBudgetUsd)
            .put("maxTasks",value.maxTasks).put("maxAgents",value.maxAgents)))
}
internal fun ownerMultiFailureText(e:Throwable):String=when(e){
    is OwnerHttpError->when(e.code){
        "owner_auth_required"->"Kişisel oturum sona erdi. Yeniden giriş yap."
        "budget_exceeded","daily_budget_exceeded","task_budget_exceeded"->"Harcama sınırına ulaşıldı. Görev ayarlarını ve gerekli onayı kontrol et."
        "antigravity_not_ready"->"Antigravity bağlantısı hazır değil. Resmî kişisel Free oturumu ve çalışan doğrulanmış Antigravity sunucusu gerekiyor. İstek başka modele gönderilmedi; bağlantı hazır olduğunda aynı isteği yeniden denetle."
        "antigravity_scope_unsupported"->"Antigravity bağlantısı şu anda yalnızca salt okunur araştırma/analiz yapabilir. Ayrı oyun üretme/yazma görevi için yetkili uzak çalışma ortamı gerekir. İstek çalıştırılmadı."
        "antigravity_temporary_forbidden"->"Antigravity uzak görevi için gizli oturumu kapatıp yeniden gönder."
        "approval_required"->"Bu işlem için açık onay gerekli."
        "task_conflict","invalid_state"->"Görev durumu değişti; yeniden denetle."
        "manager_pipeline_profile_mismatch","manager_pipeline_disabled","manager_pipeline_unavailable"->"Kimi uzman akışı doğrulanmadı. Eski akışa veya ücretli başka modele geçilmedi."
        else->if(e.status==404&&!e.code.orEmpty().startsWith("provider_")&&e.code!="free_provider_unavailable"&&e.code!="owner_multi_unavailable")"Yeni görev bağlantısı henüz yayında değil. İstek düşürüldü; eski ücretli bağlantıya geçilmedi."else ownerFailureText(e)
    }
    else->"Görev bağlantısı doğrulanamadı. Bağlantını kontrol edip tekrar dene."
}

internal suspend fun OwnerTestApi.completionReceipt(id:String,receipt:String):String{
    ownerMultiTaskPath(id);require(receipt.matches(Regex("[A-Za-z0-9_-]{43,128}")))
    val status=call("POST","/owner-test/task-notification",body=JSONObject().put("id",id).put("receipt",receipt)).getString("status")
    require(status in setOf("pending","completed","failed","cancelled"));return status
}

/** The picture the owner took with "çek" and the spoken question; the answer is meant to be read aloud. */
internal suspend fun OwnerTestApi.screenGuide(session:OwnerTestSession,jpegBase64:String,question:String,history:List<OwnerIngressTurn>):String{
    require(jpegBase64.length in 200..900_000&&question.isNotBlank()&&question.length<=1200)
    val body=JSONObject().put("consent",true).put("image",jpegBase64).put("question",question)
        .put("history",JSONArray(boundedOwnerHistory(history).map{JSONObject().put("role",it.role).put("content",it.content.take(600))}))
    return call("POST","/owner-test/screen",session,body).getString("text").trim().take(1200).also{require(it.isNotEmpty())}
}

/** A picture or 3D model carries the order's own words as its name: "kirmizi-kale-gorseli.png". */
internal fun ownerCreativeName(prompt:String,a:OwnerCreativeArtifact664):String{
    val words=prompt.lowercase(java.util.Locale("tr")).map{when(it){'ı','î'->'i';'ş'->'s';'ğ'->'g';'ü','û'->'u';'ö'->'o';'ç'->'c';'â'->'a';in 'a'..'z',in '0'..'9'->it;else->' '}}.joinToString("").split(' ').filter{it.length>1&&it !in setOf("bir","bana","icin","ve","ile","yap","uret","olustur","hazirla","ciz","tasarla","3d","3b","glb")&&!it.startsWith("gorsel")&&!it.startsWith("model")}.distinct()
    val base=words.take(4).joinToString("-").take(40).trim('-').ifBlank{"apex"}
    return base+if(a.mime=="model/gltf-binary")"-3d.glb" else if(a.mime=="image/jpeg")"-gorsel.jpg" else "-gorsel.png"
}
// Retrieve only the exact authenticated chunks and verify the complete digest before anything reaches the owner's Download folder.
internal suspend fun OwnerTestApi.downloadCreative664(session:OwnerTestSession,a:OwnerCreativeArtifact664):ByteArray{
    val data=java.io.ByteArrayOutputStream(a.size)
    for(i in 0 until a.chunks){
        val chunk=call("GET","/owner-test/creative-artifacts/${a.id}/$i",session)
        require(chunk.optBoolean("verified")&&chunk.optString("id")==a.id&&chunk.optString("sha256")==a.sha256&&chunk.optInt("index")==i&&chunk.optInt("size")==a.size&&chunk.optInt("chunks")==a.chunks&&chunk.optString("mime")==a.mime&&chunk.optString("name")==a.name)
        val encoded=chunk.getString("data");require(encoded.length<=440000)
        val bytes=android.util.Base64.decode(encoded,android.util.Base64.DEFAULT)
        require(bytes.size==minOf(327680,a.size-data.size()))
        data.write(bytes)
    }
    val bytes=data.toByteArray();require(bytes.size==a.size)
    val digest=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    require(digest==a.sha256);return bytes
}
