package com.apex.app
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class DirectSpecialists679Test{
 @Test fun exactProfileNoLegacyCredentialAndHonestStatus(){
  fun row(id:String,state:String,configured:Boolean=false)=JSONObject().put("id",id).put("title",id).put("model","fixture").put("status",state).put("configured",configured)
  val p=JSONObject().put("profile","kimi-specialists-v2").put("providers",JSONArray(listOf(row("kimi","missing_key"),row("amazon_ergo","budget_unverified"),row("deepseek_v41","configured_unverified",true),row("openrouter","ready",true))))
  val result=checkNotNull(parseDirectSpecialists679(p));assertEquals(listOf("kimi","amazon_ergo","deepseek_v41"),result.map{it.id});assertEquals("Test anahtarı eksik",result[0].label);assertTrue(result[1].label.contains("doğrulanmadı"));assertTrue(result[2].label.contains("canlı yanıt doğrulanmadı"));assertTrue(result[0].official.startsWith("https://platform.kimi.ai/"))
  assertNull(parseDirectSpecialists679(JSONObject().put("profile","kimi-subscription-v1")));assertEquals(emptyList<DirectSpecialist679>(),parseDirectSpecialists679(JSONObject()))
 }
 @Test fun olderRegistryNotMisrepresented(){
  fun rows(includeConnection:Boolean=false,raw:Any=false,partial:Boolean=false):Map<String,Ext671>{
   val j=JSONObject().put("revision",0).put("extensions",JSONArray(ownerExtensionCatalog.filter{it.id!="search_console"}.map{
    JSONObject().put("id",it.id).put("implemented",it.implemented).put("installed",true).put("enabled",true).put("available",partial&&it.id=="github").also{row->
     if(includeConnection)row.put("connected",if(it.id=="github"&&partial)true else raw)
     if(it.id=="github"&&partial)row.put("partial",true)
    }
   }))
   return extRows671(parseOwnerExtensions(j),null,false,false,false).associateBy{it.id}
  }
  val unknown=rows()
  assertEquals("Yenile",unknown.getValue("gmail").action);assertFalse(unknown.getValue("gmail").connected)
  val valid=rows(true)
  assertEquals("Kurulum",valid.getValue("gmail").action);assertFalse(valid.getValue("gmail").connected)
  assertEquals("Sunucu güncellemesi",valid.getValue("search_console").action);assertFalse(valid.getValue("search_console").enabled)
  assertEquals("Yenile",rows(true,"false").getValue("gmail").action)
  assertEquals("Yenile",rows(true,partial=true).getValue("github").action)
  assertFalse(rows(true,partial=true).getValue("github").connected)
 }
}
