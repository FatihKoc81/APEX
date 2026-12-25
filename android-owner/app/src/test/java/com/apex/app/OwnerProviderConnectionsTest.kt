package com.apex.app
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
class OwnerProviderConnectionsTest {
    @Test fun strictlyParsesNeganStatusWithoutReadingKeys(){
        val rows="""{"manager":"Negan","connections":[{"id":"kimi","status":"ready","key":"do-not-display"},{"id":"codex","status":"budget_required"}]}"""
        val parsed=parseOwnerProviderConnections(JSONObject(rows))
        assertEquals(listOf("ready","budget_required"),parsed.map{it.status})
        assertFalse(parsed.toString().contains("do-not-display"))
        assertTrue(parseOwnerProviderConnections(JSONObject(rows.replace("Negan","Kimi"))).isEmpty())
        assertTrue(parseOwnerProviderConnections(JSONObject(rows.replace("budget_required","unknown"))).isEmpty())
        assertTrue(parseOwnerProviderConnections(JSONObject(rows.replace("codex","kimi"))).isEmpty())
    }
}
