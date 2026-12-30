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
class OwnerPartialAndWeb685InstrumentedTest {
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
    private fun launchFixture(request:ExtensionRequest655,official:((GithubDeviceFlow655)->Unit)?=null):MainActivity {
        assertEquals(685,BuildConfig.VERSION_CODE)
        val api=checkNotNull(OwnerTestApi.create(c.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,c))
        val session=OwnerTestSession("apxownertest1."+"Q".repeat(43),System.currentTimeMillis()+1800000)
        val a=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        inst.runOnMainSync{a.setContent{ApexTheme{OwnerExtensionsHost655(api,session,{},{},fixtureRequest=request,fixtureGithubOpen=official)}}}
        return a
    }
    @Test fun partialGithubKeepsCatalogAndRequestsWriterOnlyAfterExplicitConfirmation(){
        val writerGranted=java.util.concurrent.atomic.AtomicBoolean(false)
        val begin=AtomicInteger();val polls=AtomicInteger();val opened=AtomicInteger();val routes=CopyOnWriteArrayList<String>()
        val statusUnavailable=java.util.concurrent.atomic.AtomicBoolean(false)
        val request:ExtensionRequest655={method,path,body->
            routes.add("$method $path")
            when(path){
                "/owner-test/extensions"->fixtureExtensions(mapOf("github" to if(writerGranted.get())"connected" else "partial"))
                "/owner-test/connectors"->fixtureConnectors(false)
                "/owner-test/github/device/status"->{if(statusUnavailable.get())throw OwnerHttpError(503,"connector_state_unavailable");JSONObject().put("catalog",JSONObject().put("available",true).put("connected",true).put("directAvailable",true)).put("writer",JSONObject().put("available",true).put("connected",writerGranted.get()))}
                "/owner-test/github/device/writer/begin"->{
                    assertEquals("POST",method);assertTrue(body!!.getBoolean("approved"));begin.incrementAndGet()
                    val now=System.currentTimeMillis()
                    JSONObject().put("status","authorization_pending").put("verificationUri",GITHUB_DEVICE_URI_655).put("userCode","ABCD-EFGH").put("flowId","f".repeat(32)).put("expiresAt",now+60000).put("nextPollAt",now+1000)
                }
                "/owner-test/github/device/writer/poll"->{assertEquals("f".repeat(32),body!!.getString("flowId"));polls.incrementAndGet();writerGranted.set(true);JSONObject().put("status","connected")}
                else->error("Unexpected route "+path)
            }
        }
        val a=launchFixture(request){f->assertEquals("writer",f.kind);opened.incrementAndGet()}
        try{
            expect("Eklentiler");filter("GitHub");click("GitHub Yönet");expect("Kısmi izin",true)
            expect("Yazma iznini tamamla",true);expect("Depolarımı aç",true);assertEquals(0,begin.get())
            click("Yazma iznini tamamla");expect("GitHub depo bilgisi izni doğrulandı.");expect("Seçili depolar için ayrı izin",true)
            assertEquals(0,begin.get());assertEquals(0,opened.get());assertTrue(routes.none{it.startsWith("POST ")})
            statusUnavailable.set(true);click("Yenile");expect("GitHub izin durumu");assertNull(find("Seçili depolar için ayrı izin",500,true));assertNull(find("Eklentilere dön",300,true))
            statusUnavailable.set(false);click("Yenile");expect("Seçili depolar için ayrı izin",true);assertEquals(0,begin.get())
            click("Seçili depolar için ayrı izin");expect("GitHub kaynak erişimi",true);expect("Resmî izin ekranını aç",true)
            assertEquals(0,begin.get());click("Vazgeç");assertEquals(0,begin.get());assertEquals(0,opened.get())
            click("Seçili depolar için ayrı izin");click("Resmî izin ekranını aç");awaitCount(begin,1);awaitCount(opened,1);awaitCount(polls,1)
            expect("GitHub yetkisi doğrulandı.");click("Eklentilere dön");expect("Eklentiler");filter("GitHub")
            expect("GitHub Yönet",true);click("GitHub Yönet");expect("Bağlı",true);assertNull(find("Kısmi izin",300,true))
            assertEquals(1,begin.get());assertEquals(1,polls.get())
            assertEquals(setOf("GET /owner-test/extensions","GET /owner-test/connectors","GET /owner-test/github/device/status","POST /owner-test/github/device/writer/begin","POST /owner-test/github/device/writer/poll"),routes.toSet())
        }finally{inst.runOnMainSync{a.finish()}}
    }
    @Test fun web503RetainsUnknownRowAllowsReadOnlyRecoveryAndTyped409NeverClaimsSuccess(){
        val gets=AtomicInteger();val posts=AtomicInteger();val routes=CopyOnWriteArrayList<String>()
        val connected=java.util.concurrent.atomic.AtomicBoolean(true)
        val request:ExtensionRequest655={method,path,body->
            routes.add("$method $path")
            when(path){
                "/owner-test/extensions"->fixtureExtensions(emptyMap())
                "/owner-test/connectors"->{if(gets.incrementAndGet()==2){connected.set(false);throw OwnerHttpError(503,"connector_state_unavailable")};fixtureConnectors(connected.get())}
                "/owner-test/connectors/web"->{assertEquals("POST",method);assertTrue(body!!.getBoolean("approved"));assertTrue(body.getBoolean("on"));if(posts.incrementAndGet()==1)throw OwnerHttpError(409,"connector_upstream_forbidden");connected.set(true);JSONObject().put("connected",true)}
                else->error("Unexpected route "+path)
            }
        }
        val a=launchFixture(request)
        try{
            expect("Eklentiler");filter("Web araştırması");expect("Web araştırması Yönet",true);click("Yenile");awaitCount(gets,2)
            expect("Web araştırması Yenile",true);assertNull(find("Web araştırması Bağla",300,true));assertEquals(0,posts.get())
            click("Web araştırması ayrıntıları");expect("Durum doğrulanmadı",true);click("Geri")
            click("Web araştırması Yenile");awaitCount(gets,3);expect("Web araştırması Bağla",true);assertEquals(0,posts.get())
            click("Web araştırması Bağla");awaitCount(posts,1);expect("sağlayıcı HTTP 403");expect("APEX HTTP 409 · connector_upstream_forbidden");assertNull(find("Web araştırması açıldı.",300,true))
            expect("Web araştırması Bağla",true);click("Web araştırması Bağla");awaitCount(posts,2);awaitCount(gets,4)
            expect("Web araştırması açıldı.",true);expect("Web araştırması Yönet",true);assertEquals(setOf("GET /owner-test/extensions","GET /owner-test/connectors","POST /owner-test/connectors/web"),routes.toSet())
        }finally{inst.runOnMainSync{a.finish()}}
    }
}
