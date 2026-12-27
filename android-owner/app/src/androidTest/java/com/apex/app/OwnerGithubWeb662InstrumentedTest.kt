package com.apex.app
import android.content.Intent
import android.net.Uri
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
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class OwnerGithubWeb662InstrumentedTest {
 private val inst=InstrumentationRegistry.getInstrumentation()
 private val context=inst.targetContext
 private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
 private fun waitFor(text:String,timeout:Long=16000):Boolean{val end=SystemClock.elapsedRealtime()+timeout;do{if(nodes(inst.uiAutomation.rootInActiveWindow).any{it.text?.toString()?.contains(text)==true||it.contentDescription?.toString()?.contains(text)==true})return true;SystemClock.sleep(100)}while(SystemClock.elapsedRealtime()<end);return false}
 private fun webUrl():Uri=Uri.parse("https://github.com/login/oauth/authorize").buildUpon().appendQueryParameter("client_id","fixturecatalog662").appendQueryParameter("redirect_uri",GITHUB_WEB_CALLBACK_662).appendQueryParameter("state","s".repeat(43)).appendQueryParameter("code_challenge","c".repeat(43)).appendQueryParameter("code_challenge_method","S256").appendQueryParameter("login","FatihKoc81").appendQueryParameter("allow_signup","false").build()
 private fun body(uri:Uri=webUrl(),expires:Long=System.currentTimeMillis()+60000)=JSONObject().put("status","authorization_pending").put("url",uri.toString()).put("expiresAt",expires)
 @Test fun directUrlFailClosedAndActualConsentScreenUsesOnlyOfficialWebFlow(){
  assertEquals("github.com",parseGithubWebFlow662(body()).uri.host)
  assertTrue(runCatching{parseGithubWebFlow662(body(webUrl().buildUpon().authority("evil.example").build()))}.isFailure)
  assertTrue(runCatching{parseGithubWebFlow662(body(webUrl().buildUpon().appendQueryParameter("scope","repo").build()))}.isFailure)
  assertTrue(runCatching{parseGithubWebFlow662(body(webUrl().buildUpon().appendQueryParameter("state","x".repeat(43)).build()))}.isFailure)
  assertTrue(runCatching{parseGithubWebFlow662(body(expires=System.currentTimeMillis()-1))}.isFailure)
  val calls=CopyOnWriteArrayList<String>();val official=CopyOnWriteArrayList<Uri>();val connected=AtomicBoolean(false);val begun=AtomicBoolean(false)
  val request:ExtensionRequest655={method,path,json->calls.add("$method $path");when(path){
    "/owner-test/github/device/status"->JSONObject().put("catalog",JSONObject().put("available",true).put("directAvailable",true).put("connected",connected.get()).put("authorizationPending",begun.get()&&!connected.get())).put("writer",JSONObject().put("available",false).put("connected",false))
    "/owner-test/github/oauth/catalog/begin"->{assertTrue(json!!.getBoolean("approved"));begun.set(true);body()}
    else->error("Unexpected route $path")}}
  val session=OwnerTestSession("apxownertest1."+"W".repeat(43),System.currentTimeMillis()+1800000,null)
  val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
  try{inst.runOnMainSync{activity.setContent{ApexTheme{OwnerGithubConsent655Dialog(session,request,{},openOfficial={error("Unexpected device fallback")},openWebOfficial={official.add(it)})}}}
   assertTrue(waitFor("GitHub hesabında resmî izni onayla"));assertEquals(1,official.size);assertEquals("github.com",official[0].host);assertFalse(waitFor("Cihaz kodu:",500));assertFalse(calls.any{it.contains("/repositories")||it.contains("/device/catalog/begin")});assertFalse(waitFor("GitHub depo bilgisi izni doğrulandı",600));connected.set(true);assertTrue(waitFor("GitHub depo bilgisi izni doğrulandı"));assertTrue(waitFor("Eklentilere dön"));assertFalse(calls.any{it.contains("/repositories")});
  }finally{inst.runOnMainSync{activity.finish()}}
 }
}
