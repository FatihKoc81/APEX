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

 @Test fun legacyRejectionUsesExistingRepairOnceAndOpensOfficial(){
   val old=OwnerTestSession("apxownertest1."+"L".repeat(43),System.currentTimeMillis()+1800000)
   val fresh=OwnerTestSession("apxownertest1."+"N".repeat(43),System.currentTimeMillis()+1800000,deviceId="dev_"+"d".repeat(43))
   val oldCalls=CopyOnWriteArrayList<String>();val freshCalls=CopyOnWriteArrayList<String>();val opened=CopyOnWriteArrayList<Uri>();val adopted=CopyOnWriteArrayList<OwnerTestSession>();val repairs=java.util.concurrent.atomic.AtomicInteger()
   fun status()=JSONObject().put("catalog",JSONObject().put("available",true).put("directAvailable",true).put("connected",false).put("authorizationPending",false))
   val oldRequest:ExtensionRequest655={_,path,_->oldCalls.add(path);if(path.endsWith("/status"))status()else throw OwnerHttpError(409,"github_device_consent_required")}
   val newRequest:ExtensionRequest655={_,path,json->freshCalls.add(path);if(path.endsWith("/status"))status()else {assertTrue(json!!.getBoolean("approved"));body()}}
   val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
   try{inst.runOnMainSync{activity.setContent{ApexTheme{
     OwnerGithubConsent655Dialog(old,oldRequest,{},openWebOfficial={opened.add(it)},repairLegacySession={repairs.incrementAndGet();GithubRecoveredRequest663(fresh,newRequest)},onRecovered={newSession,_->adopted.add(newSession)})
   }}}
   assertTrue(waitFor("GitHub hesabında resmî izni onayla"));assertEquals(1,repairs.get());assertEquals(1,opened.size);assertEquals(listOf(fresh),adopted.toList())
   assertEquals(1,oldCalls.count{it.endsWith("/begin")});assertEquals(1,freshCalls.count{it.endsWith("/begin")});assertEquals("github.com",opened[0].host)
   }finally{inst.runOnMainSync{activity.finish()}}
 }
 @Test fun absentLocalPairKeepsLegacyAndNoOfficialConsent(){
   val old=OwnerTestSession("apxownertest1."+"L".repeat(43),System.currentTimeMillis()+1800000)
   val repairs=java.util.concurrent.atomic.AtomicInteger();val opened=AtomicBoolean(false);val adopted=AtomicBoolean(false)
   val request:ExtensionRequest655={_,path,_->if(path.endsWith("/status"))JSONObject().put("catalog",JSONObject().put("available",true).put("directAvailable",true))else throw OwnerHttpError(409,"github_device_consent_required")}
   val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
   try{inst.runOnMainSync{activity.setContent{ApexTheme{OwnerGithubConsent655Dialog(old,request,{},openWebOfficial={opened.set(true)},repairLegacySession={repairs.incrementAndGet();null},onRecovered={_,_->adopted.set(true)})}}}
   assertTrue(waitFor("güvenli oturumu doğrulanmalı"));assertEquals(1,repairs.get());assertFalse(opened.get());assertFalse(adopted.get())
   }finally{inst.runOnMainSync{activity.finish()}}
 }
 @Test fun boundAndOtherErrorsNeverRepairAndDisplayHttpCode(){
   val old=OwnerTestSession("apxownertest1."+"B".repeat(43),System.currentTimeMillis()+1800000,deviceId="dev_"+"d".repeat(43))
   assertFalse(githubLegacyRepairEligible663(old,OwnerHttpError(409,"github_device_consent_required")))
   assertFalse(githubLegacyRepairEligible663(old.copy(deviceId=null),OwnerHttpError(409,"isolated_test_unavailable")))
   assertTrue(ownerConnectorFailureText(OwnerHttpError(409,"isolated_test_unavailable")).contains("HTTP 409"))
   val repairs=java.util.concurrent.atomic.AtomicInteger();val opened=AtomicBoolean(false)
   val request:ExtensionRequest655={_,path,_->if(path.endsWith("/status"))JSONObject().put("catalog",JSONObject().put("available",true).put("directAvailable",true))else throw OwnerHttpError(409,"github_device_consent_required")}
   val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
   try{inst.runOnMainSync{activity.setContent{ApexTheme{OwnerGithubConsent655Dialog(old,request,{},openWebOfficial={opened.set(true)},repairLegacySession={repairs.incrementAndGet();null},onRecovered={_,_->error("must not adopt")})}}}
   assertTrue(waitFor("güvenli oturumu doğrulanmalı"));assertEquals(0,repairs.get());assertFalse(opened.get())
   }finally{inst.runOnMainSync{activity.finish()}}
 }
 @Test fun repairedButRetryRejectedDoesNotLoop(){
   val old=OwnerTestSession("apxownertest1."+"L".repeat(43),System.currentTimeMillis()+1800000)
   val fresh=OwnerTestSession("apxownertest1."+"N".repeat(43),System.currentTimeMillis()+1800000,deviceId="dev_"+"d".repeat(43))
   val count=java.util.concurrent.atomic.AtomicInteger();val repairs=java.util.concurrent.atomic.AtomicInteger();val adopted=AtomicBoolean(false);val opened=AtomicBoolean(false)
   val request:ExtensionRequest655={_,path,_->if(path.endsWith("/status"))JSONObject().put("catalog",JSONObject().put("available",true).put("directAvailable",true))else{count.incrementAndGet();throw OwnerHttpError(409,"github_device_consent_required")}}
   val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
   try{inst.runOnMainSync{activity.setContent{ApexTheme{OwnerGithubConsent655Dialog(old,request,{},openWebOfficial={opened.set(true)},repairLegacySession={repairs.incrementAndGet();GithubRecoveredRequest663(fresh,request)},onRecovered={_,_->adopted.set(true)})}}}
   assertTrue(waitFor("güvenli oturumu doğrulanmalı"));assertEquals(2,count.get());assertEquals(1,repairs.get());assertTrue(adopted.get());assertFalse(opened.get())
   }finally{inst.runOnMainSync{activity.finish()}}
 }
 @Test fun encryptedSessionCompareAndSaveDoesNotReplaceWrongOldToken(){
   val old=OwnerTestSession("apxownertest1."+"O".repeat(43),System.currentTimeMillis()+1200000)
   val key=OwnerDeviceProof.create()
   val fresh=OwnerTestSession("apxownertest1."+"T".repeat(43),System.currentTimeMillis()+1200000,deviceId="dev_"+"x".repeat(43),deviceExpiresAt=System.currentTimeMillis()+3600000,deviceAlias=key.alias)
   try{
     assertTrue(OwnerSessionStore.save(context,old))
     assertFalse(OwnerSessionStore.replaceRenewed(context,old.copy(token="apxownertest1."+"Q".repeat(43)),fresh))
     assertEquals(old.token,OwnerSessionStore.load(context)?.token)
     assertTrue(OwnerSessionStore.replaceRenewed(context,old,fresh))
     assertEquals(fresh.deviceId,OwnerSessionStore.load(context)?.deviceId)
   }finally{OwnerSessionStore.clear(context);OwnerDeviceProof.clear(key.alias)}
 }
 @Test fun generic409ShowsSafeStageAndCodeWithoutLegacyRepairOrBrowser(){
  val old=OwnerTestSession("apxownertest1."+"Z".repeat(43),System.currentTimeMillis()+1800000,deviceId="dev_"+"d".repeat(43))
  val calls=CopyOnWriteArrayList<String>();val opened=AtomicBoolean(false);val repairs=java.util.concurrent.atomic.AtomicInteger()
  val request:ExtensionRequest655={_,path,_->calls.add(path);if(path.endsWith("/status"))JSONObject().put("catalog",JSONObject().put("available",true).put("directAvailable",true))else throw OwnerHttpError(409,"unexpected_safe_code")}
  val a=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
  try{inst.runOnMainSync{a.setContent{ApexTheme{OwnerGithubConsent655Dialog(old,request,{},openWebOfficial={opened.set(true)},repairLegacySession={repairs.incrementAndGet();null},onRecovered={_,_->error("must not adopt")})}}}
   assertTrue(waitFor("GitHub resmî giriş izni"));assertTrue(waitFor("HTTP 409 · unexpected_safe_code"));assertFalse(opened.get());assertEquals(0,repairs.get());assertEquals(1,calls.count{it.endsWith("/begin")})
  }finally{inst.runOnMainSync{a.finish()}}
 }
 @Test fun connector503DoesNotHideIndependentGitHubStatusOrLocalCalendar(){
  val session=OwnerTestSession("apxownertest1."+"Z".repeat(43),System.currentTimeMillis()+1800000)
  val calls=CopyOnWriteArrayList<String>()
  val request:ExtensionRequest655={_,path,_->calls.add(path);when(path){
    "/owner-test/extensions"->JSONObject("""{"revision":0,"extensions":[{"id":"github","installed":true,"enabled":true,"implemented":true,"available":true,"connected":false,"status":"authorization_required"}]}""")
    "/owner-test/connectors"->throw OwnerHttpError(503,"connector_state_unavailable")
    else->error("Unexpected route "+path)}}
  val api=checkNotNull(OwnerTestApi.create(context.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,context))
  val a=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
  try{inst.runOnMainSync{a.setContent{ApexTheme{OwnerExtensionsHost655(api,session,{},{},fixtureRequest=request)}}}
   assertTrue(waitFor("Web ve diğer eklentiler"));assertTrue(waitFor("Web ve diğer servislerin bağlantı kaydı okunamadı"));assertTrue(waitFor("GitHub"));assertTrue(waitFor("Takvim"));assertEquals(setOf("/owner-test/extensions","/owner-test/connectors"),calls.toSet())
  }finally{inst.runOnMainSync{a.finish()}}
 }
}
