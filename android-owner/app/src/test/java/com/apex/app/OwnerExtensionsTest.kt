package com.apex.app
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class OwnerExtensionsTest {
 @Test fun catalogCannotClaimConnectionOrEnableUnsupportedConnector(){
    val rows=JSONArray(ownerExtensionCatalog.map{JSONObject().put("id",it.id).put("installed",true).put("enabled",true).put("implemented",true).put("available",true).put("connected",true)})
    rows.getJSONObject(0).put("connected",false).put("partial",true)
    rows.getJSONObject(1).put("enabled",false)
    val state=parseOwnerExtensions(JSONObject().put("revision",7).put("extensions",rows))
    val github=state.items.first();assertEquals("partial",github.status);assertFalse(github.connected)
    val gmail=state.items.first{it.id=="gmail"};assertFalse(gmail.connected);assertEquals("disabled",gmail.status);assertTrue(ownerExtensionControl(gmail,"enable"))
    val web=state.items.first{it.id=="web"};assertFalse(web.connected);assertFalse(web.enabled);assertEquals("integration_required",web.status);assertFalse(ownerExtensionControl(web,"enable"));assertTrue(ownerExtensionControl(web,"remove"))
    assertEquals(7,state.revision)
 }
 @Test fun unknownOrDuplicateCatalogCannotSilentlyReplaceExpectedRegistry(){
    assertTrue(runCatching{parseOwnerExtensions(JSONObject().put("revision",0).put("extensions",JSONArray()))}.isFailure)
    assertFalse(ownerExtensionControl(ownerExtensionCatalog.first(),"enable"))
 }
 @Test fun filePreviewAcceptsOnlyExactGoogleTypeAndId(){
    val id="abc123456789"
    assertEquals(id,ownerFilePreviewId("https://docs.google.com/document/d/"+id+"/edit","docs"))
    assertEquals(id,ownerFilePreviewId(id,"slides"))
    assertNull(ownerFilePreviewId("https://evil.invalid/document/d/"+id,"docs"))
    assertNull(ownerFilePreviewId("https://docs.google.com/spreadsheets/d/"+id,"docs"))
 }
}
