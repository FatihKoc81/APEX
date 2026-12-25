package com.apex.app
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class OwnerStandingOrderTest {
    @Test fun onlyValidReadOrderStatusIsParsed(){
        val j=JSONObject().put("id","order_"+"a".repeat(24)).put("kind","repository_catalog").put("title","Depolar").put("status","active").put("revision",1).put("everyMinutes",60).put("last",JSONObject().put("status","completed").put("summary","Tamam"))
        assertEquals("Tamam",parseStandingOrder(j)?.last)
        assertNull(parseStandingOrder(JSONObject(j.toString()).put("kind","delete_mail")))
        assertNull(parseStandingOrder(JSONObject(j.toString()).put("id","../orders")))
        assertNull(parseStandingOrder(JSONObject(j.toString()).put("everyMinutes",0)))
    }
}
