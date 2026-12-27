package com.apex.app
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

private fun nativePipelineFixture662(ready:Boolean=false):JSONObject {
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

@RunWith(AndroidJUnit4::class)
class OwnerPipeline662InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun find(s:String):Boolean{val end=SystemClock.elapsedRealtime()+10000;do{if(nodes(inst.uiAutomation.rootInActiveWindow).any{it.text?.toString()?.contains(s)==true})return true;SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<end);return false}
    @Test fun actualNativeRolesAndTruthfulStatus(){
        val c=inst.targetContext;val state=mutableStateOf(parseManagerPipeline662(nativePipelineFixture662()))
        val a=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try{
            inst.runOnMainSync{a.setContent{ApexTheme{Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)){ManagerPipelineCard662(state.value)}}}}
            assertTrue(find("Kimi uzman akışı"));assertTrue(find("Akış seçildi; henüz etkin değil."))
            assertTrue(find("Amazon Ergo"));assertTrue(find("DeepSeek V4.1 Flash"));assertTrue(find("Muse Ember 1.1"))
            inst.runOnMainSync{state.value=parseManagerPipeline662(nativePipelineFixture662(true))}
            assertTrue(find("Yapılandırma hazır · canlı çalışma henüz doğrulanmadı."))
        }finally{inst.runOnMainSync{a.finish()}}
    }
}