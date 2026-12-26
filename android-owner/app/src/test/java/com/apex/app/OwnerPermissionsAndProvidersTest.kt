package com.apex.app
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class OwnerPermissionsAndProvidersTest{
    @Test fun unimplementedCapabilitiesNeverClaimReadyAndScopesStayExact(){
        val ids=listOf("github_read","github_candidate_write","test_apk_build","test_apk_sign","play_release","ftv_nightly")
        val rows=JSONArray(ids.map{id->JSONObject().put("id",id).put("title",id).put("description","fixture").put("mode","standing").put("implemented",true).put("scopes",JSONArray(if(id=="github_candidate_write") listOf("fatihkoc81/f_tv","evil/repo","fatihkoc81/*")else if(id=="github_read")listOf("catalog_metadata")else listOf("fatihkoc81/f_tv"))).put("grants",JSONArray())})
        val state=parseOwnerPermissions(JSONObject().put("revision",1).put("capabilities",rows).put("audit",JSONArray()))
        assertEquals(2,state.capabilities.count{it.implemented})
        assertEquals(listOf("fatihkoc81/f_tv"),state.capabilities.first{it.id=="github_candidate_write"}.scopes.map{it.scope})
        assertTrue(state.capabilities.filterNot{it.implemented}.all{it.scopes.isEmpty()})
    }
    @Test fun providerReadinessIsDistinctFromLegacyConnectionsAndIgnoresAnyKey(){
        val ids=listOf("kimi","openai","deepseek_v41","amazon_ergo","muse_ember","openrouter_free","codex","antigravity")
        val rows=JSONArray(ids.map{id->JSONObject().put("id",id).put("title",id).put("model",id).put("setup","fixture").put("status","missing_key").put("key","never-display-fixture")})
        val state=parseOwnerProviderReadiness(JSONObject().put("readiness",rows))
        assertEquals(8,state.size);assertTrue(state.all{it.status=="missing_key"})
        assertFalse(state.toString().contains("never-display-fixture"))
        rows.getJSONObject(1).put("id","kimi")
        assertTrue(runCatching{parseOwnerProviderReadiness(JSONObject().put("readiness",rows))}.isFailure)
    }
}
