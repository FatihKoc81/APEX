package com.apex.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.util.Locale

internal const val OWNER_PIPELINE_STATUS662="/owner-test/manager-pipeline/status"
internal const val OWNER_PIPELINE_PROFILE662="kimi-specialists-v2"
internal data class PipelineProvider662(val id:String,val model:String,val roles:Set<String>,val status:String,val configured:Boolean,val taskOnly:Boolean)
internal data class PipelineStage662(val id:String,val provider:String,val role:String,val label:String)
internal data class ManagerPipeline662(val requested:Boolean,val enabled:Boolean,val configured:Boolean,val status:String,
    val providers:Map<String,PipelineProvider662>,val monthlyBudgetUsd:Double?,val monthlyKimiCapTry:Int){
    val canStart get()=requested&&enabled&&configured&&status=="ready"
}
private val pipeModels662=linkedMapOf("kimi" to "kimi-k3.1-pro","amazon_ergo" to "global.amazon.ergo-1.0","deepseek_v41" to "deepseek-flash","muse_ember" to "muse-ember-1.1")
internal val pipeStages662=listOf(
    PipelineStage662("plan","kimi","manager","Kimi K3.1 Pro · yönetim ve plan"),
    PipelineStage662("code","amazon_ergo","writer","Amazon Ergo · kodlama"),
    PipelineStage662("test","deepseek_v41","test","DeepSeek V4.1 Flash · test"),
    PipelineStage662("research","muse_ember","research","Muse Ember 1.1 · yalnız gerekli araştırma"),
    PipelineStage662("review","kimi","final","Kimi K3.1 Pro · son inceleme / gerekirse tekrar")
)
internal fun parseManagerPipeline662(j:JSONObject):ManagerPipeline662{
    require(j.getString("profile")==OWNER_PIPELINE_PROFILE662&&j.getBoolean("requested"))
    require(j.getBoolean("noPaidFallback")&&j.getBoolean("noOpenRouter")&&!j.getBoolean("actualInvoicesVerified"))
    require(j.getString("costBasis")=="verified_token_usage_conservative_rate_or_reserved_unknown"&&j.getString("apk")=="verified_ci_artifact_required")
    val enabled=j.getBoolean("enabled");val configured=j.getBoolean("configured");val status=j.getString("status")
    require(status in setOf("ready","disabled","setup_required"))
    require((status=="ready")==(enabled&&configured))
    require(j.getInt("monthlyKimiCapTry")==250)
    require(j.has("monthlyBudgetUsd"))
    val budget=if(j.isNull("monthlyBudgetUsd"))null else j.getDouble("monthlyBudgetUsd").also{require(it.isFinite()&&it>=0)}
    val baseRows=j.getJSONArray("providers");require(baseRows.length() in 4..8)
    val rows=org.json.JSONArray()
    for(index in 0 until baseRows.length())rows.put(baseRows.getJSONObject(index))
    j.optJSONObject("fluxProvider")?.let{require(it.getString("id")=="flux_pro");rows.put(it)}
    val optionalModels=mapOf("flux_pro" to "flux-pro-1.1","claude_opus" to "claude-opus-5-6","nano_banana" to "gemini-nano-banana-3","tripo" to "v3.5-20261108")
    val expectedRoles=mapOf("flux_pro" to setOf("image"),"claude_opus" to setOf("writer"),"nano_banana" to setOf("image"),"tripo" to setOf("model3d"),"kimi" to setOf("manager","final"),"amazon_ergo" to setOf("writer"),"deepseek_v41" to setOf("test","test_writer"),"muse_ember" to setOf("research","review","analysis"),"openai" to setOf("chat","security"))
    val providers=(0 until rows.length()).map{i->
        val row=rows.getJSONObject(i);val id=row.getString("id");require(id in pipeModels662||id in optionalModels||id=="openai")
        val model=row.getString("model");require(if(id in pipeModels662)model==pipeModels662[id] else if(id in optionalModels)model==optionalModels[id] else model.matches(Regex("[A-Za-z0-9._:/-]{1,150}")))
        val ra=row.getJSONArray("roles");require(ra.length() in 1..8)
        val roles=(0 until ra.length()).map{ra.getString(it)};require(roles.distinct().size==roles.size&&(roles.toSet()==expectedRoles[id]||(id=="amazon_ergo"&&roles.toSet()==expectedRoles[id]!!+setOf("repair_test"))||(id=="deepseek_v41"&&roles.toSet()==expectedRoles[id]!!+setOf("repair"))))
        val state=row.getString("status");require(state in setOf("configured_unverified","missing_key","budget_unverified","disabled"))
        val ready=row.getBoolean("configured");require(!row.getBoolean("liveInferenceVerified")&&!row.getBoolean("free"))
        require(ready==(state=="configured_unverified"))
        PipelineProvider662(id,model,roles.toSet(),state,ready,row.getBoolean("taskOnly"))
    }
    require(providers.map{it.id}.distinct().size==providers.size&&providers.map{it.id}.toSet().containsAll(pipeModels662.keys))
    val mapped=providers.associateBy{it.id}
    require(!configured||mapped["kimi"]?.configured==true)
    val stages=j.getJSONArray("stages");require(stages.length()==pipeStages662.size)
    pipeStages662.forEachIndexed{i,expected->
        val stage=stages.getJSONObject(i)
        require(stage.getString("id")==expected.id&&stage.getString("provider")==expected.provider&&stage.getString("role")==expected.role)
        require(expected.role in checkNotNull(mapped[expected.provider]).roles)
    }
    
    return ManagerPipeline662(true,enabled,configured,status,mapped,budget,250)
}
internal fun pipelineProviderText662(provider:PipelineProvider662?):String=when(provider?.status){
    "configured_unverified"->"Yapılandırıldı · canlı çalışma doğrulanmadı"
    "missing_key"->"Bağlı değil · ayrı sağlayıcı kurulumu gerekli"
    "budget_unverified"->"Bütçe / yetki doğrulanmadı"
    "disabled"->"Kapalı"
    else->"Durum doğrulanmadı"
}
internal fun pipelineSummary662(value:ManagerPipeline662?):String=when{
    value==null->"Uzman akışı henüz doğrulanmadı."
    value.canStart->"Yapılandırma hazır · canlı çalışma henüz doğrulanmadı."
    !value.enabled->"Akış seçildi; henüz etkin değil."
    else->"Sağlayıcı veya bütçe kurulumu eksik."
}
internal fun pipelineTaskGate662(value:ManagerPipeline662?):String?=if(value?.canStart==true)null else
    "Kimi uzman akışı henüz çalışmaya hazır değil. Emrin cihazda kalır; eski akışa, OpenRouter'a veya başka ücretli modele geçilmez."
internal fun pipelineCostText662(value:Double?,estimated:Boolean):String=when{
    value==null->"Maliyet: doğrulanmadı"
    estimated->"Tahmini maliyet: "+ownerTaskDollars(value)
    else->"Kaydedilen kullanım maliyeti: "+ownerTaskDollars(value)
}
internal suspend fun OwnerTestApi.managerPipeline662(session:OwnerTestSession):ManagerPipeline662=
    parseManagerPipeline662(call("GET",OWNER_PIPELINE_STATUS662,session))

@Composable internal fun ManagerPipelineCard662(value:ManagerPipeline662?,compact:Boolean=false){
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(5.dp)){
        Text("Kimi uzman akışı",fontWeight=FontWeight.SemiBold)
        Text(pipelineSummary662(value),fontSize=12.sp,color=if(value?.canStart==true)MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
        if(compact){
            Text("Kimi planlar ve sonucu denetler. Ergo kodu yazar. Doğrulanmış hatalarda DeepSeek, ardından Opus devralır. Kodu farklı bir model inceler.",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }else{
            pipeStages662.forEachIndexed{i,stage->
                Text("${i+1}. ${stage.label}",fontWeight=FontWeight.Medium,fontSize=13.sp)
                Text(pipelineProviderText662(value?.providers?.get(stage.provider)),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            listOf("flux_pro" to "FLUX 1.1 Pro · açıkça istendiğinde","claude_opus" to "Claude Opus 5.6 · Ergo ve DeepSeek başarısız olursa","nano_banana" to "Nano Banana 3 · istenen görsel","tripo" to "Tripo H3.5 · istenen GLB").forEach{(id,label)->
                Text(label,fontWeight=FontWeight.Medium,fontSize=13.sp)
                Text(pipelineProviderText662(value?.providers?.get(id)),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            value?.providers?.get("openai")?.let{
                Text("OpenAI · sohbet / güvenlik",fontWeight=FontWeight.Medium,fontSize=13.sp)
                Text(pipelineProviderText662(it),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Model maliyeti gerçek kullanım verileri ve tarife ile hesaplanır; sağlayıcı faturası doğrulanmadı. Tahmin ve ayrılan sınır ayrı gösterilir.",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(value!=null){
                Text("Kimi aylık sınır: ${value.monthlyKimiCapTry} TL · ortak model sınırı: ${ownerTaskDollars(value.monthlyBudgetUsd)}",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("OpenRouter veya otomatik ücretli model geçişi yok. Eski uzman akışı kullanılmaz.",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
