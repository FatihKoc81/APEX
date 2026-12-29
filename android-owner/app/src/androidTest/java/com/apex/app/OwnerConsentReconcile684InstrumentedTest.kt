package com.apex.app

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Actual native extension rows. All requests are fixtures; no provider account, network or paid test. */
@RunWith(AndroidJUnit4::class)
class OwnerConsentReconcile684InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun find(s:String,timeout:Long=10000,exact:Boolean=false):AccessibilityNodeInfo?{
        val until=SystemClock.elapsedRealtime()+timeout
        do{nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull{n->listOfNotNull(n.text?.toString(),n.contentDescription?.toString()).any{if(exact)it==s else it.contains(s)}}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<until)
        return null
    }
    private fun labels()=nodes(inst.uiAutomation.rootInActiveWindow).mapNotNull{it.text?.toString()?:it.contentDescription?.toString()}.take(80)
    private fun expect(s:String,exact:Boolean=false){if(find(s,exact=exact)==null)error("Missing visible fixture label: "+s+"; labels="+labels())}
    private fun awaitCount(counter:AtomicInteger,n:Int){val until=SystemClock.elapsedRealtime()+7000;while(counter.get()<n&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(100);assertEquals("Fixture request count; labels="+labels(),n,counter.get())}
    private fun filter(s:String){
        val field=nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull{it.isEditable}?:error("Missing search field: "+labels())
        val args=android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,s)}
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args))
        SystemClock.sleep(350)
    }
    private fun click(s:String){
        val until=SystemClock.elapsedRealtime()+15000
        do{
            for(item in nodes(inst.uiAutomation.rootInActiveWindow).filter{it.text?.toString()==s||it.contentDescription?.toString()==s}){
                var n:AccessibilityNodeInfo?=item
                repeat(8){val x=n?:return@repeat;if(x.isVisibleToUser&&x.isClickable&&x.isEnabled&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK)){SystemClock.sleep(350);return};n=x.parent}
            }
            SystemClock.sleep(150)
        }while(SystemClock.elapsedRealtime()<until)
        error("Not clickable: "+s+"; labels="+labels())
    }
    private fun fixtureExtensions(states:Map<String,String>):JSONObject {
        val rows=JSONArray()
        ownerExtensionCatalog.forEach { spec->
            val state=states[spec.id]?:"configuration_required"
            rows.put(JSONObject().put("id",spec.id).put("installed",true).put("implemented",spec.implemented).put("enabled",spec.implemented)
                .put("available",state!="configuration_required"&&state!="connection_check_failed").put("connected",state=="connected").put("partial",state=="partial").put("status",state))
        }
        return JSONObject().put("revision",0).put("extensions",rows)
    }
    private fun fixtureConnectors(web:Boolean?):JSONObject=JSONObject().put("services",JSONArray()).put("preparing",false).also {
        if(web!=null)it.put("web",JSONObject().put("connected",web))
    }
    private fun launchFixture(request:ExtensionRequest655,opened:(android.net.Uri)->Unit,timing:ConsentTiming684):MainActivity {
        assertEquals(684,BuildConfig.VERSION_CODE)
        val api=checkNotNull(OwnerTestApi.create(c.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,c))
        val session=OwnerTestSession("apxownertest1."+"Q".repeat(43),System.currentTimeMillis()+1800000)
        val a=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        inst.runOnMainSync{a.setContent{ApexTheme{OwnerExtensionsDialog684(api,session,{},{},request,ExtensionChat671(),opened,null,timing)}}}
        return a
    }

    private fun consentUrl():String=android.net.Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon()
        .appendQueryParameter("client_id","123456789012-fixture684example.apps.googleusercontent.com")
        .appendQueryParameter("redirect_uri",googleSetupRedirects656.getValue("personal"))
        .appendQueryParameter("response_type","code")
        .appendQueryParameter("scope","openid email https://www.googleapis.com/auth/gmail.metadata")
        .appendQueryParameter("access_type","offline").appendQueryParameter("prompt","consent")
        .appendQueryParameter("state","s".repeat(43)).appendQueryParameter("nonce","n".repeat(43))
        .appendQueryParameter("code_challenge","c".repeat(43)).appendQueryParameter("code_challenge_method","S256").build().toString()

    @Test fun repeatedGoogleClickDoesNotStartAnotherConsentAndExplicitRetryUsesFreshReadback(){
        val states=ConcurrentHashMap<String,String>().apply{put("gmail","authorization_required")}
        val opens=AtomicInteger();val begins=AtomicInteger();val routes=CopyOnWriteArrayList<String>()
        val request:ExtensionRequest655={method,path,body->
            routes.add("$method $path")
            when(path){
                "/owner-test/extensions"->fixtureExtensions(states)
                "/owner-test/connectors"->fixtureConnectors(false)
                "/owner-test/personal/oauth/begin"->{
                    assertEquals("POST",method);assertTrue(body!!.getBoolean("approved"));assertTrue(body.getBoolean("gmail"));assertFalse(body.getBoolean("calendar"));begins.incrementAndGet()
                    JSONObject().put("url",consentUrl())
                }
                else->error("Unexpected fixture route "+path)
            }
        }
        val a=launchFixture(request,{uri->
            assertEquals("accounts.google.com",uri.host)
            assertEquals(googleSetupRedirects656.getValue("personal"),uri.getQueryParameter("redirect_uri"))
            if(opens.incrementAndGet()==2)states["gmail"]="connected"
        },ConsentTiming684(waitingAttempts=20,waitingDelayMs=500,returnedAttempts=12,returnedDelayMs=500))
        try{
            expect("Eklentiler");filter("Gmail");click("Gmail Bağla");awaitCount(begins,1);awaitCount(opens,1)
            expect("Gmail izin sayfasında onayını bekliyor.");expect("Beklemeyi bitir",true)
            click("Gmail Bağla");expect("Önce mevcut izin beklemesini bitir");assertEquals(1,begins.get());assertEquals(1,opens.get())
            click("Beklemeyi bitir");expect("Gmail son denetimde bağlı değildi.");assertNull(find("Gmail izin sayfasında onayını bekliyor.",600,true));assertNull(find("Gmail bağlandı.",300,true))
            click("Gmail Bağla");awaitCount(begins,2);awaitCount(opens,2)
            expect("Gmail bağlandı.",true);expect("Gmail Yönet",true);assertNull(find("Beklemeyi bitir",300,true))
            assertEquals(setOf("GET /owner-test/extensions","GET /owner-test/connectors","POST /owner-test/personal/oauth/begin"),routes.toSet())
        }finally{inst.runOnMainSync{a.finish()}}
    }
    @Test fun missingReadbackKeepsKnownPendingTitleThenTimesOutWithoutFalseConnectedOrDisconnected(){
        val states=ConcurrentHashMap<String,String>().apply{put("gmail","authorization_required")}
        val opens=AtomicInteger();val begins=AtomicInteger();val failed=AtomicInteger()
        val unavailable=java.util.concurrent.atomic.AtomicBoolean(false)
        val request:ExtensionRequest655={method,path,body->
            when(path){
                "/owner-test/extensions"->{if(unavailable.get()){failed.incrementAndGet();throw OwnerHttpError(503,"fixture_unavailable")};fixtureExtensions(states)}
                "/owner-test/connectors"->fixtureConnectors(false)
                "/owner-test/personal/oauth/begin"->{assertEquals("POST",method);assertTrue(body!!.getBoolean("approved"));begins.incrementAndGet();JSONObject().put("url",consentUrl())}
                else->error("Unexpected fixture route "+path)
            }
        }
        val a=launchFixture(request,{_->opens.incrementAndGet();unavailable.set(true)},ConsentTiming684(waitingAttempts=5,waitingDelayMs=700,returnedAttempts=5,returnedDelayMs=700))
        try{
            expect("Eklentiler");filter("Gmail");click("Gmail Bağla");awaitCount(opens,1)
            expect("Gmail izin sayfasında onayını bekliyor.")
            val deadline=SystemClock.elapsedRealtime()+3000;while(failed.get()<1&&SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(80)
            assertTrue(failed.get()>0)
            expect("Gmail izin sayfasında onayını bekliyor.");assertNull(find("Gmail Bağla",300,true))
            expect("Gmail bağlantısı doğrulanamadı.");assertNull(find("Gmail izin sayfasında onayını bekliyor.",300,true))
            assertNull(find("Gmail bağlandı.",300,true));assertNull(find("Gmail son denetimde bağlı değildi.",300,true))
            unavailable.set(false);click("Yenile");expect("Gmail Bağla",true);assertEquals(1,begins.get())
        }finally{inst.runOnMainSync{a.finish()}}
    }
}
