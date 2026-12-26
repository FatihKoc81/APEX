package com.apex.app

import android.content.Intent
import android.os.Bundle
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

internal fun remoteFixtureJob657(state:String="owner_remote_session_required")=JSONObject()
    .put("id","runner_"+"a".repeat(64)).put("repo",OWNER_REMOTE_REPO657)
    .put("sourceRef",JSONObject().put("sourceBranch","candidate/example").put("sourceSha","1".repeat(40)))
    .put("files",JSONArray(listOf("README.md"))).put("state",state).put("expiresAt",2000000000000L)
    .put("remoteExecutionVerified",false).put("independentReviewRequired",true).put("testsPassed",false).put("apkVerified",false)
internal fun remoteFixturePacket657(q:JSONObject,job:JSONObject=remoteFixtureJob657())=JSONObject()
    .put("id",job.getString("id")).put("lease","z".repeat(43)).put("engine","antigravity_remote").put("role","writer")
    .put("repo",OWNER_REMOTE_REPO657).put("sourceRef",job.getJSONObject("sourceRef"))
    .put("approvedScope",JSONObject().put("mode","proposal_only").put("files",job.getJSONArray("files")))
    .put("files",JSONArray().put(JSONObject().put("path","README.md").put("content","old sample")))
    .put("prompt",q.getString("prompt")).put("instruction",q.getString("instruction")).put("evidence",JSONObject.NULL)
    .put("timeoutMs",600000).put("subscriptionOnly",true).put("noApiFallback",true)
internal fun remoteFixtureStatus657(enabled:Boolean,job:JSONObject?=null)=JSONObject()
    .put("enabled",enabled).put("mode","manual_official_remote").put("officialWeb","https://antigravity.google.com/")
    .put("permissionPreset","Request review").put("automaticDispatch",false).put("remoteExecutionVerified",false)
    .put("paidFallback",false).put("repo",if(enabled)OWNER_REMOTE_REPO657 else JSONObject.NULL)
    .put("jobs",JSONArray().apply{job?.let{put(it)}})
internal fun remoteFixturePipeline657()=JSONObject().put("profile","kimi-subscription-v1").put("noPaidFallback",true)
    .put("noOpenRouter",true).put("apk","verified_ci_artifact_required")
    .put("kimi",JSONObject().put("model","kimi-k3.1-pro").put("configured",false).put("liveInferenceVerified",false).put("monthlyCapTry",250))
    .put("runner",JSONObject().put("enabled",false).put("engines",JSONObject()))
    .put("antigravity",JSONObject().put("remoteAgent",JSONObject().put("automaticDispatch",false).put("manualOfficialSessionRequired",true).put("remoteExecutionVerified",false)))
internal fun remoteFixtureProposal657()=JSONObject().put("patch",JSONArray().put(JSONObject().put("path","README.md")
    .put("old","old sample").put("new","new sample"))).put("summary","Synthetic proposed improvement").toString()


/** Actual Android visible workflow; isolated mock server, no network, no provider or account. */
@RunWith(AndroidJUnit4::class)
class OwnerRemote657InstrumentedTest{
    private val inst=InstrumentationRegistry.getInstrumentation();private val c=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun label(n:AccessibilityNodeInfo)=(n.text?:n.contentDescription)?.toString().orEmpty()
    private fun find(s:String,timeout:Long=10000,exact:Boolean=false):AccessibilityNodeInfo?{val end=SystemClock.elapsedRealtime()+timeout;do{all().firstOrNull{if(exact)label(it)==s else label(it).contains(s)}?.let{return it};SystemClock.sleep(120)}while(SystemClock.elapsedRealtime()<end);return null}
    private fun shell(cmd:String)=inst.uiAutomation.executeShellCommand(cmd).use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes().toString(Charsets.UTF_8)}
    private fun scrollTo(s:String,back:Boolean=false){repeat(12){if(find(s,250)!=null)return;val n=all().firstOrNull{it.isScrollable};if(n!=null)n.performAction(if(back)AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)else shell(if(back)"input swipe 320 300 320 1100 350" else "input swipe 320 1100 320 300 350");SystemClock.sleep(250)};assertNotNull("scroll target "+s,find(s))}
    private fun click(s:String,exact:Boolean=true){scrollTo(s);val end=SystemClock.elapsedRealtime()+10000;do{var n=all().firstOrNull{it.isEnabled&&(if(exact)label(it)==s else label(it).contains(s))};repeat(7){val x=n?:return@repeat;if(x.isEnabled&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=x.parent};SystemClock.sleep(120)}while(SystemClock.elapsedRealtime()<end);error("Not clickable: "+s)}
    private fun edit(s:String,v:String){scrollTo(s);var n=find(s)?:error("edit label not present");val candidates=mutableListOf<AccessibilityNodeInfo>();repeat(4){candidates.addAll(nodes(n));n=n.parent?:n};val e=candidates.firstOrNull{it.isEditable&&it.isEnabled}?:error("No editable field: "+s);assertTrue(e.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,v)}));SystemClock.sleep(150)}
    private fun checkbox(){val e=all().firstOrNull{it.isCheckable&&it.isEnabled&&!it.isChecked}?:error("No explicit consent checkbox");assertTrue(e.performAction(AccessibilityNodeInfo.ACTION_CLICK));SystemClock.sleep(200)}
    private fun shot(name:String){inst.uiAutomation.takeScreenshot().let{image->java.io.File(c.filesDir,"apex657-"+name+".png").outputStream().use{image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};image.recycle()}}
    @Test fun realNativeManualFlow(){
        assertEquals(657,BuildConfig.VERSION_CODE);assertEquals("com.fatihkoc.apexassistant.test",c.packageName)
        shell("input keyevent KEYCODE_WAKEUP");shell("wm dismiss-keyguard");shell("input keyevent 82")
        val enabled=AtomicBoolean(false);val prepareCalls=AtomicInteger();val intakeCalls=AtomicInteger()
        val opened=AtomicInteger();val copied=AtomicReference("");val cache=AtomicReference<RemoteCache657?>(null);val job=AtomicReference<JSONObject?>(null)
        val req:RemoteRequest657={method,path,body->when(path){
            "$OWNER_REMOTE_AG657/status"->remoteFixtureStatus657(enabled.get(),job.get())
            OWNER_MANAGER657->remoteFixturePipeline657()
            "$OWNER_REMOTE_AG657/prepare"->{assertEquals("POST",method);val q=checkNotNull(body);assertTrue(q.getBoolean("approved")&&q.getBoolean("ownerWillStart")&&q.getBoolean("noPaidFallback"));assertEquals("candidate/example",q.getString("sourceBranch"));assertEquals("README.md",q.getJSONArray("files").getString(0));prepareCalls.incrementAndGet();val j=remoteFixtureJob657();job.set(j);JSONObject().put("job",j).put("packet",remoteFixturePacket657(q,j))}
            "$OWNER_REMOTE_AG657/intake"->{val b=checkNotNull(body);assertTrue(b.getBoolean("approved"));assertEquals("z".repeat(43),b.getJSONObject("proposal").getString("lease"));intakeCalls.incrementAndGet();val j=remoteFixtureJob657("proposal_scope_verified");job.set(j);JSONObject().put("accepted",true).put("next","independent_review_required").put("job",j)}
            else->error("Unexpected route")
        }}
        val activity=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try{
            inst.runOnMainSync{activity.setContent{ApexTheme{OwnerRemoteManualScreen657(req,true,{cache.get()},{cache.set(it);true},{opened.incrementAndGet();true},{copied.set(it);true},{})}}}
            assertNotNull(find("Öneri köprüsü henüz doğrulanmadı"));assertEquals(0,prepareCalls.get());assertNull(find("Öneri emrini hazırla",400));shot("disabled")
            enabled.set(true);click("Durumu yenile");assertNotNull(find("Öneri köprüsü hazır"))
            scrollTo("Kaynak dalı");edit("Kaynak dalı","candidate/example");edit("Onaylı dosyalar","README.md");edit("Emir","Improve sample");shell("input keyevent 4")
            scrollTo("Yalnız bu dosyaların");checkbox();scrollTo("Öneri emrini hazırla");click("Öneri emrini hazırla");assertEquals(1,prepareCalls.get())
            scrollTo("Emri kopyala",back=true);click("Emri kopyala");assertTrue(copied.get().contains("old sample"));assertFalse(copied.get().contains("z".repeat(43)));shot("prepared")
            click("Resmî Antigravity'yi aç");assertEquals(1,opened.get());assertEquals(0,intakeCalls.get())
            edit("Dönen JSON önerisi",remoteFixtureProposal657());shell("input keyevent 4")
            scrollTo("Bu öneriyi APEX");checkbox();scrollTo("Öneri kapsamını doğrula");click("Öneri kapsamını doğrula")
            scrollTo("Önerinin kapsamı doğrulandı");assertNotNull(find("bağımsız inceleme"));assertEquals(1,intakeCalls.get());assertNull(cache.get());shot("verified")
            assertTrue(all().none{label(it).contains("z".repeat(43))})
        }finally{inst.runOnMainSync{activity.finish()}}
    }
}
