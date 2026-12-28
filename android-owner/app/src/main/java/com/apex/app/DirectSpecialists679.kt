package com.apex.app
import org.json.JSONObject
internal data class DirectSpecialist679(val id:String,val title:String,val model:String,val label:String,val official:String)
private val directOfficial679=linkedMapOf(
  "kimi" to "https://platform.kimi.ai/docs/get-your-api-key",
  "amazon_ergo" to "https://docs.aws.amazon.com/bedrock/latest/userguide/api-keys.html",
  "deepseek_v41" to "https://api-docs.deepseek.com/",
  "muse_ember" to "https://dev.meta.ai/docs/overview",
  "claude_opus" to "https://platform.claude.com/docs/en/api/overview",
  "openai" to "https://platform.openai.com/api-keys",
  "nano_banana" to "https://ai.google.dev/gemini-api/docs/api-key",
  "tripo" to "https://platform.tripo3d.ai/"
)
internal fun parseDirectSpecialists679(r:JSONObject):List<DirectSpecialist679>?{
  if(r.optString("profile")=="kimi-subscription-v1")return null
  if(r.optString("profile")!="kimi-specialists-v2")return emptyList()
  val providers=r.getJSONArray("providers");require(providers.length()<=16)
  val rows=(0 until providers.length()).map{providers.getJSONObject(it)}
  require(rows.map{it.optString("id")}.distinct().size==rows.size)
  return directOfficial679.mapNotNull{(id,url)->
    val p=rows.firstOrNull{it.optString("id")==id}?:return@mapNotNull null
    val status=p.optString("status")
    val label=when{
      p.optBoolean("configured")&&status=="configured_unverified"->"Kurulum hazır · canlı yanıt doğrulanmadı"
      status=="missing_key"||p.has("keyPresent")&&!p.optBoolean("keyPresent")->"Test anahtarı eksik"
      status=="disabled"->"Uzman sistemi açık değil"
      status=="budget_unverified"->"Güvenli limit veya sağlayıcı izni doğrulanmadı"
      else->"Durum doğrulanmadı"
    }
    DirectSpecialist679(id,p.getString("title").take(80),p.getString("model").take(70),label,url)
  }
}
