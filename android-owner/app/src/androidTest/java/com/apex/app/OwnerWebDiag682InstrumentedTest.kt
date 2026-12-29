package com.apex.app
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

/** Actual native Web connection row, synthetic Worker681 responses. No network search or credentials. */
@RunWith(AndroidJUnit4::class)
class OwnerWebDiag682InstrumentedTest{
 private val inst=InstrumentationRegistry.getInstrumentation()
 private val c=inst.targetContext
 private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
 private fun find(s:String,timeout:Long=10000,exact:Boolean=false):AccessibilityNodeInfo?{
  val until=SystemClock.elapsedRealtime()+timeout
  do{nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull{n->listOfNotNull(n.text?.toString(),n.contentDescription?.toString()).any{if(exact)it==s else it.contains(s)}}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<until)
  return null
 }
 private fun click(s:String){
  val until=SystemClock.elapsedRealtime()+15000
  do{var n=find(s,500,true);repeat(8){val x=n?:return@repeat;if(x.isClickable&&x.isEnabled&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK)){SystemClock.sleep(250);return};n=x.parent};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<until)
  error("Not clickable: "+s)
 }
 @Test fun webRowShowsProviderReasonAndDoesNotClaimConnectionWithoutReadback(){
  assertEquals(682,BuildConfig.VERSION_CODE)
  val api=checkNotNull(OwnerTestApi.create(c.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,c))
  val session=OwnerTestSession("apxownertest1."+"Q".repeat(43),System.currentTimeMillis()+1800000)
  val calls=CopyOnWriteArrayList<String>();val attempts=AtomicInteger();val actual=AtomicBoolean(false)
  val request:ExtensionRequest655={method,path,json->calls.add("$method $path");when(path){
   "/owner-test/extensions"->JSONObject("""{"revision":0,"extensions":[{"id":"github","installed":true,"enabled":true,"implemented":true,"available":true,"connected":true,"status":"connected"}]}""")
   "/owner-test/connectors"->JSONObject().put("web",JSONObject().put("connected",actual.get())).put("services",org.json.JSONArray()).put("preparing",false)
   "/owner-test/connectors/web"->{assertEquals("POST",method);assertTrue(json!!.getBoolean("approved")&&json.getBoolean("on"));when(attempts.incrementAndGet()){
    1->throw OwnerHttpError(409,"connector_upstream_forbidden")
    2->throw OwnerHttpError(429,"connector_upstream_rate_limited")
    3->throw OwnerHttpError(409,"connector_protocol_unsupported")
    4->JSONObject().put("connected",true) // stale/contradictory GET: must not say opened
    5->{actual.set(true);JSONObject().put("connected",true)}
    else->error("unexpected retry")
   }}
   else->error("Unexpected route "+path)}}
  val activity=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
  try{
   inst.runOnMainSync{activity.setContent{ApexTheme{OwnerExtensionsHost655(api,session,{},{},fixtureRequest=request)}}}
   click("Web araştırması Bağla")
   assertNotNull(find("sağlayıcı HTTP 403"));assertNotNull(find("connector_upstream_forbidden"));assertNotNull(find("GitHub"))
   click("Web araştırması Bağla");assertNotNull(find("ücretsiz kullanım sınırı"));assertNotNull(find("APEX HTTP 429"));assertNotNull(find("connector_upstream_rate_limited"))
   click("Web araştırması Bağla");assertNotNull(find("protokolü uyuşmadı"));assertNotNull(find("APEX HTTP 409 · connector_protocol_unsupported"))
   click("Web araştırması Bağla");assertNotNull(find("açık olduğu onaylanmadı"));assertNotNull(find("Web araştırması Bağla",exact=true))
   click("Web araştırması Bağla");assertNotNull(find("Web araştırması açıldı."));assertNotNull(find("Web araştırması Yönet",exact=true))
   assertEquals(5,attempts.get());assertEquals(setOf("GET /owner-test/extensions","GET /owner-test/connectors","POST /owner-test/connectors/web"),calls.toSet())
  }finally{inst.runOnMainSync{activity.finish()}}
 }
}
