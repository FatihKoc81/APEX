package com.apex.app
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class OwnerMedia650Test{
 @Test fun requestIdentityAndExplicitRouteRemainStable(){
   val route=MediaRoute650("google/gemma-4-26b-a4b-it:free","google-ai-studio","Google AI Studio",false)
   val record=MediaRecord650("synthetic-chat",listOf(MediaPart650("text/plain","aGVsbG8=","Metin dosyası",5)),"",route=route)
   assertTrue(record.valid());assertEquals(record,decodeMediaRecord650(JSONObject(record.encode().toString())))
   assertFalse(record.copy(parts=emptyList()).valid());assertFalse(record.copy(route=route.copy(model="paid/model")).valid())
   assertFalse(record.copy(parts=listOf(record.parts[0].copy(bytes=2_000_001))).valid())
 }
}
