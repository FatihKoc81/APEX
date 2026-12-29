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
class OwnerConnectionReadback683InstrumentedTest {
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
    private fun launchFixture(request:ExtensionRequest655):MainActivity {
        assertEquals(684,BuildConfig.VERSION_CODE)
        val api=checkNotNull(OwnerTestApi.create(c.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,c))
        val session=OwnerTestSession("apxownertest1."+"Q".repeat(43),System.currentTimeMillis()+1800000)
        val a=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        inst.runOnMainSync{a.setContent{ApexTheme{OwnerExtensionsHost655(api,session,{},{},fixtureRequest=request)}}}
        return a
    }
    @Test fun githubReceiptNeverClaimsConnectionOrDisconnectWithoutIndependentReadback(){
        val states=ConcurrentHashMap<String,String>().apply{put("github","authorization_required")}
        val connect=AtomicInteger();val cuts=AtomicInteger();val routes=CopyOnWriteArrayList<String>()
        val request:ExtensionRequest655={method,path,body->
            routes.add("$method $path")
            when(path){
                "/owner-test/extensions"->fixtureExtensions(states)
                "/owner-test/connectors"->fixtureConnectors(false)
                "/owner-test/extensions/github/connect"->{assertEquals("POST",method);assertTrue(body!!.getBoolean("approved"));when(connect.incrementAndGet()){
                    1->JSONObject().put("connected",true).put("partial",false)
                    2->JSONObject().put("connected",false).put("partial",true)
                    3->{states["github"]="partial";JSONObject().put("connected",false).put("partial",true)}
                    else->error("unexpected connect retry")
                }}
                "/owner-test/extensions/github/disconnect"->{assertTrue(body!!.getBoolean("approved"));when(cuts.incrementAndGet()){
                    1->JSONObject().put("connected",false) // GET still says partial
                    2->{states["github"]="authorization_required";JSONObject().put("connected",false)}
                    else->error("unexpected disconnect retry")
                }}
                else->error("Unexpected path "+path)
            }
        }
        val a=launchFixture(request)
        try {
            expect("Eklentiler");filter("GitHub");click("GitHub Bağla");awaitCount(connect,1);expect("GitHub bağlantısı yeniden doğrulanamadı");assertNull(find("GitHub bağlandı.",400,true))
            click("GitHub Bağla");expect("GitHub bağlantısı yeniden doğrulanamadı");assertEquals(2,connect.get());assertNull(find("GitHub depo izni kısmen bağlı.",400))
            click("GitHub Bağla");expect("GitHub depo izni kısmen bağlı.");expect("GitHub Yönet",true);assertEquals(3,connect.get())
            click("GitHub Yönet");click("Bağlantıyı kes");click("Ayır")
            expect("GitHub bağlantısının kesildiği doğrulanamadı");assertEquals(1,cuts.get());assertNull(find("GitHub ayrıldı.",400,true))
            click("GitHub Yönet");click("Bağlantıyı kes");click("Ayır")
            expect("GitHub ayrıldı.",true);expect("GitHub Bağla",true);assertEquals(2,cuts.get())
            assertEquals(setOf("GET /owner-test/extensions","GET /owner-test/connectors","POST /owner-test/extensions/github/connect","POST /owner-test/extensions/github/disconnect"),routes.toSet())
        }finally{inst.runOnMainSync{a.finish()}}
    }
    @Test fun webMalformedReadbackNeverMeansDisconnected(){
        val cuts=AtomicInteger();val gets=AtomicInteger();val routes=CopyOnWriteArrayList<String>()
        // Initial GET and the manually refreshed GET have a valid connected flag; first cut omits it.
        val request:ExtensionRequest655={method,path,body->
            routes.add("$method $path")
            when(path){
                "/owner-test/extensions"->fixtureExtensions(emptyMap())
                "/owner-test/connectors"->{val n=gets.incrementAndGet();fixtureConnectors(when(n){2->null;1,3->true;else->false})}
                "/owner-test/connectors/web"->{assertTrue(body!!.getBoolean("approved"));assertFalse(body.getBoolean("on"));cuts.incrementAndGet();JSONObject().put("connected",false)}
                else->error("Unexpected path "+path)
            }
        }
        val a=launchFixture(request)
        try{
            expect("Eklentiler");filter("Web araştırması");click("Web araştırması Yönet");click("Bağlantıyı kes");click("Ayır");awaitCount(cuts,1)
            expect("Web araştırması bağlantısının kesildiği doğrulanamadı");assertNull(find("Web araştırması ayrıldı.",400,true));assertEquals(1,cuts.get())
            click("Web araştırması Yenile");expect("Web araştırması Yönet",true);assertEquals(1,cuts.get())
            click("Web araştırması Yönet");click("Bağlantıyı kes");click("Ayır")
            expect("Web araştırması ayrıldı.",true);expect("Web araştırması Bağla",true);assertEquals(2,cuts.get())
            assertEquals(4,gets.get());assertEquals(setOf("GET /owner-test/extensions","GET /owner-test/connectors","POST /owner-test/connectors/web"),routes.toSet())
        }finally{inst.runOnMainSync{a.finish()}}
    }
    @Test fun unknownGoogleStatusRefreshesBeforeShowingSetup(){
        val states=ConcurrentHashMap<String,String>().apply{put("gmail","connection_check_failed")}
        val routes=CopyOnWriteArrayList<String>();val gets=AtomicInteger()
        val request:ExtensionRequest655={method,path,_->
            routes.add("$method $path")
            when(path){
                "/owner-test/extensions"->{if(gets.incrementAndGet()>1)states["gmail"]="configuration_required";fixtureExtensions(states)}
                "/owner-test/connectors"->fixtureConnectors(false)
                googleSetupStatus656->JSONObject().put("enabled",false).put("configured",false).put("redirects",JSONObject(googleSetupRedirects656)).put("mode","personal").put("scope","read_only").put("operation","one_time_import")
                else->error("Unexpected path "+path)
            }
        }
        val a=launchFixture(request)
        try{
            expect("Eklentiler");filter("Gmail");expect("Gmail Yenile",true);assertNull(find("Gmail Kurulum",400,true))
            click("Gmail Yenile");awaitCount(gets,2);expect("Gmail Kurulum",true);assertTrue(routes.none{it.startsWith("POST ")})
            click("Gmail Kurulum");expect("Google bağlantısı henüz hazır değil. Hesabın bağlı değil.");expect("APEX Test sunucusunda güvenli istemci aktarımı henüz etkin değil");expect("Google hesabının şifresini veya OAuth JSON dosyalarını sohbette paylaşma.")
            assertEquals(setOf("GET /owner-test/extensions","GET /owner-test/connectors","GET "+googleSetupStatus656),routes.toSet())
        }finally{inst.runOnMainSync{a.finish()}}
    }
}
