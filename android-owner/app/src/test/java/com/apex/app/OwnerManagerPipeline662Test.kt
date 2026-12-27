package com.apex.app
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal fun pipelineFixture662(ready:Boolean=false):JSONObject {
    val models=mapOf("kimi" to "kimi-k3.1-pro","amazon_ergo" to "global.amazon.ergo-1.0","deepseek_v41" to "deepseek-flash","muse_ember" to "muse-ember-1.1","openai" to "gpt-5")
    val roles=mapOf("kimi" to listOf("manager","final"),"amazon_ergo" to listOf("writer"),"deepseek_v41" to listOf("test","test_writer"),"muse_ember" to listOf("research","review","analysis"),"openai" to listOf("chat","security"))
    return JSONObject().put("profile",OWNER_PIPELINE_PROFILE662).put("requested",true).put("enabled",ready).put("configured",ready)
        .put("status",if(ready)"ready" else "disabled").put("noPaidFallback",true).put("noOpenRouter",true).put("actualInvoicesVerified",false)
        .put("costBasis","verified_token_usage_conservative_rate_or_reserved_unknown").put("apk","verified_ci_artifact_required")
        .put("monthlyKimiCapTry",250).put("monthlyBudgetUsd",if(ready)10 else JSONObject.NULL)
        .put("providers",JSONArray(models.map{(id,model)->JSONObject().put("id",id).put("model",model).put("roles",JSONArray(roles[id]!!))
            .put("status",if(ready)"configured_unverified" else "disabled").put("configured",ready).put("liveInferenceVerified",false).put("taskOnly",id!="openai").put("free",false)}))
        .put("stages",JSONArray(pipeStages662.map{JSONObject().put("id",it.id).put("role",it.role).put("provider",it.provider)}))
}
class OwnerManagerPipeline662Test {
    @Test fun exactRoleAndStageContract() {
        val disabled=parseManagerPipeline662(pipelineFixture662());assertFalse(disabled.canStart);assertNull(pipelineTaskGate662(disabled));assertNull(pipelineProfile655(disabled))
        val ready=parseManagerPipeline662(pipelineFixture662(true));assertTrue(ready.canStart);assertNull(pipelineTaskGate662(ready));assertEquals(OWNER_PIPELINE_PROFILE662,pipelineProfile655(ready));assertNotNull(pipelineTaskGate662(ready.copy(configured=false,status="setup_required")))
        assertEquals(listOf("kimi","amazon_ergo","deepseek_v41","muse_ember","openai"),ready.providers.keys.toList())
        assertTrue(pipelineProviderText662(ready.providers["kimi"]).contains("canlı çalışma doğrulanmadı"))
        assertNull(pipelineTaskGate662(null))
    }
    @Test fun mismatchedOrUnverifiedPolicyFailsClosed(){
        val mutations=listOf<(JSONObject)->Unit>(
            {it.put("profile","kimi-subscription-v1")},{it.put("noOpenRouter",false)},{it.put("noPaidFallback",false)},
            {it.put("actualInvoicesVerified",true)},{it.put("costBasis","invoice")},
            {it.getJSONArray("providers").getJSONObject(0).put("liveInferenceVerified",true)},
            {it.getJSONArray("providers").getJSONObject(1).put("model","alternate")},
            {it.getJSONArray("providers").getJSONObject(2).put("roles",JSONArray(listOf("writer")))},
            {it.getJSONArray("stages").getJSONObject(0).put("provider","openai")},
            {it.put("monthlyKimiCapTry",500)}
        )
        mutations.forEach{change->val j=pipelineFixture662(true);change(j);assertTrue(runCatching{parseManagerPipeline662(j)}.isFailure)}
    }
    @Test fun explicitProfilePinnedInPersistentOutbox(){
        val req=OwnerIngressRequest("Example","text","auto",forceCommand=true,pipelineProfile=OWNER_PIPELINE_PROFILE662)
        assertTrue(req.valid());assertFalse(req.copy(forceCommand=false).valid());assertFalse(req.copy(temporary=true).valid())
        assertFalse(req.copy(pipelineProfile="old").valid())
        val original=OwnerDispatchEntry("synthetic-chat",req)
        assertEquals(req,decodeOwnerDispatches(encodeOwnerDispatches(listOf(original))).single().request)
        val old=original.copy(request=req.copy(pipelineProfile=null))
        val restored=decodeOwnerDispatches(encodeOwnerDispatches(listOf(old))).single()
        assertNull(restored.request.pipelineProfile);assertEquals(old.id,restored.id)
        assertTrue(req.copy(forceCommand=false,pipelineProfile=null).valid())
    }
    @Test fun architecture664ReportsOptionalProvidersWithoutFalseConnection(){
        val j=pipelineFixture662(true);val rows=j.getJSONArray("providers")
        rows.getJSONObject(3).put("configured",false).put("status","missing_key")
        rows.getJSONObject(1).put("roles",JSONArray(listOf("writer","repair_test")))
        rows.getJSONObject(2).put("roles",JSONArray(listOf("test","test_writer","repair")))
        listOf(Triple("claude_opus","claude-opus-5-6","writer"),Triple("nano_banana","gemini-nano-banana-3","image"),Triple("tripo","v3.5-20261108","model3d")).forEach{(id,model,role)->
            rows.put(JSONObject().put("id",id).put("model",model).put("roles",JSONArray(listOf(role))).put("status","missing_key").put("configured",false).put("liveInferenceVerified",false).put("taskOnly",true).put("free",false))
        }
        val parsed=parseManagerPipeline662(j)
        assertTrue(parsed.canStart);assertFalse(parsed.providers.getValue("nano_banana").configured);assertFalse(parsed.providers.getValue("tripo").configured)
        assertTrue(pipelineProviderText662(parsed.providers["claude_opus"]).contains("Bağlı değil"))
        rows.getJSONObject(7).put("model","wrong");assertTrue(runCatching{parseManagerPipeline662(j)}.isFailure)
    }
    @Test fun exactArtifactReceiptOnly(){
        val id="a".repeat(64);val meta=JSONObject().put("id",id).put("sha256","b".repeat(64)).put("size",1).put("chunks",1).put("mime","image/png").put("name","nano-banana.png").put("verified",true).put("downloadPath","/owner-test/creative-artifacts/$id")
        val task=JSONObject().put("id","multi_"+"x".repeat(32)).put("status","completed").put("artifacts",JSONArray().put(meta))
        assertEquals("nano-banana.png",parseOwnerTaskView(task).creativeArtifacts.single().name)
        meta.put("downloadPath","https://unsafe.invalid");assertTrue(parseOwnerTaskView(task).creativeArtifacts.isEmpty())
    }
    @Test fun costDoesNotPretendInvoice(){
        assertEquals("Maliyet: doğrulanmadı",pipelineCostText662(null,true))
        assertTrue(pipelineCostText662(.000003,true).startsWith("Tahmini maliyet:"))
        assertTrue(pipelineCostText662(.000003,false).startsWith("Kaydedilen kullanım maliyeti:"))
    }
}
