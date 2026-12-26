package com.apex.app

import android.content.Intent
import android.net.Uri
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
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicIntegerArray

@RunWith(AndroidJUnit4::class)
class OwnerExtensions655InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun label(n:AccessibilityNodeInfo)=(n.text?:n.contentDescription)?.toString().orEmpty()
    private fun find(s:String,timeout:Long=20000,exact:Boolean=false):AccessibilityNodeInfo?{val end=SystemClock.elapsedRealtime()+timeout;do{all().firstOrNull{if(exact)it.text?.toString()==s||it.contentDescription?.toString()==s else it.text?.toString()?.contains(s)==true||it.contentDescription?.toString()?.contains(s)==true}?.let{return it};SystemClock.sleep(100)}while(SystemClock.elapsedRealtime()<end);return null}
    private fun click(s:String,exact:Boolean=false){
        val end=SystemClock.elapsedRealtime()+20000
        do{
            var n=all().firstOrNull{it.isEnabled&&(if(exact)it.text?.toString()==s||it.contentDescription?.toString()==s else it.text?.toString()?.contains(s)==true||it.contentDescription?.toString()?.contains(s)==true)}
            repeat(8){val x=n?:return@repeat;if(x.isEnabled&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=x.parent}
            SystemClock.sleep(150)
        }while(SystemClock.elapsedRealtime()<end)
        error("Not clickable "+s+" nodes "+all().map(::label).filter{it.isNotBlank()}.take(50))
    }
    private fun search(value:String){val deadline=SystemClock.elapsedRealtime()+20000;var field:AccessibilityNodeInfo?=null;do{field=all().firstOrNull{it.className=="android.widget.EditText"};if(field!=null)break;SystemClock.sleep(100)}while(SystemClock.elapsedRealtime()<deadline);val input=field?:error("search missing: "+all().map(::label).filter{it.isNotBlank()}.take(40))
        assertTrue(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)}));SystemClock.sleep(250)}
    private fun shot(name:String){inst.uiAutomation.takeScreenshot()?.let{b->File(c.filesDir,"apex655-$name.png").outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
    private fun shell(cmd:String){inst.uiAutomation.executeShellCommand(cmd).use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()}}
    @Test fun actualExtensionGithubOfficialRouteGoogleRouteAndTruthfulCarousel(){
        assertEquals(656,BuildConfig.VERSION_CODE)
        shell("input keyevent KEYCODE_WAKEUP");shell("wm dismiss-keyguard");shell("input keyevent 82");shell("settings put global animator_duration_scale 1")
        val api=checkNotNull(OwnerTestApi.create(c.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,c))
        val session=OwnerTestSession("apxownertest1."+"M".repeat(43),System.currentTimeMillis()+1800000,null)
        val calls=CopyOnWriteArrayList<String>()
        val opened=CopyOnWriteArrayList<GithubDeviceFlow655>()
        val external=CopyOnWriteArrayList<String>()
        val motion=AtomicIntegerArray(6)
        val workspace=java.util.concurrent.atomic.AtomicInteger()
        val ghConnected=java.util.concurrent.atomic.AtomicBoolean(false)
        val gmailConnected=java.util.concurrent.atomic.AtomicBoolean(false)
        val pollCount=java.util.concurrent.atomic.AtomicInteger(0)
        val request:ExtensionRequest655={method,path,body->
            calls.add("$method $path")
            when(path){
                "/owner-test/extensions"->JSONObject().put("revision",1).put("extensions",JSONArray(ownerExtensionCatalog.map{r->val active=when(r.id){"github"->ghConnected.get();"gmail"->gmailConnected.get();else->false};JSONObject().put("id",r.id).put("implemented",r.implemented).put("installed",true).put("enabled",r.implemented).put("available",r.id in setOf("github","gmail")).put("connected",active)}))
                "/owner-test/github/device/status"->JSONObject().put("catalog",JSONObject().put("available",true).put("connected",ghConnected.get())).put("writer",JSONObject().put("available",false).put("connected",false))
                "/owner-test/github/device/catalog/begin"->{assertTrue(body!!.getBoolean("approved"));JSONObject().put("status","authorization_pending").put("flowId","F".repeat(32)).put("userCode","AB12-CD34").put("verificationUri",GITHUB_DEVICE_URI_655).put("expiresAt",System.currentTimeMillis()+60000).put("nextPollAt",System.currentTimeMillis()+1500)}
                "/owner-test/github/device/catalog/poll"->{assertEquals("F".repeat(32),body!!.getString("flowId"));if(pollCount.incrementAndGet()<2)JSONObject().put("status","authorization_pending").put("nextPollAt",System.currentTimeMillis()+1500) else{ghConnected.set(true);JSONObject().put("status","connected")}}
                "/owner-test/personal/oauth/begin"->{assertTrue(body!!.getBoolean("approved"));assertTrue(body.getBoolean("gmail"));assertFalse(body.getBoolean("calendar"));JSONObject().put("url",Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon().appendQueryParameter("redirect_uri","https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/personal/oauth/callback").appendQueryParameter("code_challenge_method","S256").appendQueryParameter("scope","openid email https://www.googleapis.com/auth/gmail.metadata").build().toString())}
                else->error("Unexpected fixture route $path")
            }
        }
        val activity=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try{
            inst.runOnMainSync{activity.setContent{ApexTheme{OwnerExtensionsHost655(api,session,{}, {workspace.incrementAndGet()},request,{f->opened.add(f)},{u->external.add(u.toString())},{row,index,offset->motion.set(row*2,index);motion.set(row*2+1,offset)})}}}
            SystemClock.sleep(1200);shot("initial-before-assert")
            assertNotNull("Visible catalog title: "+all().map(::label).filter{it.isNotBlank()}.take(30),find("Eklentiler",25000))
            assertNotNull("Initial unverified connected count must be zero: "+all().map(::label).filter{it.isNotBlank()}.take(30),find("0 bağlı",15000))
            assertNotNull("Carousel motion action available",find("Önerileri duraklat"))
            fun position(row:Int)=motion.get(row*2)*100000L+motion.get(row*2+1)
            SystemClock.sleep(500);val before=(0..2).map(::position);shot("initial")
            SystemClock.sleep(2600);val after=(0..2).map(::position);shot("moving")
            assertTrue("first moves left",after[0]>before[0]);assertTrue("middle moves right",after[1]<before[1]);assertTrue("third moves left",after[2]>before[2])
            click("Önerileri duraklat",true);SystemClock.sleep(300);val paused=(0..2).map(::position);SystemClock.sleep(900);assertEquals(paused,(0..2).map(::position));click("Önerileri oynat",true)
            search("Google Takvim");click("Google Takvim Kurulum");assertNotNull("Google setup must be truthful",find("Google bağlantısı henüz hazır değil"));assertNotNull("No false linked status",find("Hesabın bağlı değil"));shot("missing-google");click("Kapat",true)
            search("GitHub");assertNotNull(find("GitHub",10000,true));click("GitHub Bağla")
            assertNotNull(find("GitHub'a bağlan",10000,true));assertNotNull(find("AB12-CD34",10000));shot("github-code")
            assertEquals(1,opened.size);assertEquals("catalog",opened[0].kind);val intent=githubDeviceIntent655(opened[0]);assertEquals(Intent.ACTION_VIEW,intent.action);assertEquals("https://github.com/login/device",intent.dataString)
            assertNull(find("Depo ara",500));assertEquals(0,workspace.get());assertFalse(calls.any{it.contains("/repositories")})
            assertNotNull(find("GitHub yetkisi doğrulandı",12000));click("Eklentilere dön",true)
            assertNotNull(find("1 bağlı",10000));click("Bağlı",true);assertNotNull(find("GitHub",10000,true));assertNull(find("Gmail Bağla",700));assertNotNull(find("Bağlı hizmetler • 1",1000,true));shot("bound")
            assertEquals(0,workspace.get());click("GitHub Yönet");assertNotNull(find("Çalışma alanını aç"));assertEquals(0,workspace.get());click("Çalışma alanını aç",true);assertEquals(1,workspace.get());click("Geri",true)
            click("Tümü",true);search("Gmail");click("Gmail Bağla")
            val end=SystemClock.elapsedRealtime()+10000;while(external.isEmpty()&&SystemClock.elapsedRealtime()<end)SystemClock.sleep(100)
            assertEquals(1,external.size);assertEquals("accounts.google.com",Uri.parse(external[0]).host)
            assertNotNull("Actual unverified pending status must remain visible",find("Resmî izin onayı bekleniyor",10000));assertNotNull("Unverified Google grant must not increase linked count",find("1 bağlı",10000));shot("google-pending");gmailConnected.set(true);click("Yenile",true)
            assertNotNull("Google linked count after actual verified reload",find("2 bağlı",12000))
            click("Aramayı temizle",true);click("Bağlı",true)
            assertNotNull("Verified-only two-service heading",find("Bağlı hizmetler • 2",10000,true))
            assertNotNull("Verified GitHub management row",find("GitHub Yönet",10000))
            shot("bound-two-before-filter");click("2 bağlı hizmet");SystemClock.sleep(400)
            // Verify the actual second bound row in the list, rather than racing a text-field/IME update.
            var gmailRow=find("Gmail Yönet",1500)
            repeat(4){if(gmailRow==null){all().filter{it.isScrollable&&it.actionList.any{a->a.id==AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id}}.firstOrNull()?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id);SystemClock.sleep(400);gmailRow=find("Gmail Yönet",1200)}}
            assertNotNull("Verified Gmail management row in bound-only list",gmailRow)
            search("Google Takvim");assertNotNull("Bound tab excludes unverified Calendar",find("Bu bölümde uygun eklenti yok.",500)?:find("Doğrulanmış bağlantı yok.",5000));assertNull("Unbound Calendar action must not appear",find("Google Takvim Kurulum",500));search("")
            shot("verified-google");assertFalse(calls.any{it.contains("/repositories")})
            click("Tümü",true);search("WhatsApp");assertNotNull(find("WhatsApp",10000,true));assertNotNull(find("Kişisel: yalnız aç/paylaş"));click("WhatsApp Aç");assertEquals("www.whatsapp.com",Uri.parse(external.last()).host);assertNotNull(find("2 bağlı",10000));shot("whatsapp")
        }finally{inst.runOnMainSync{activity.finish()};shell("settings put global animator_duration_scale 0")}
    }
    @Test fun invalidGithubUriAndUnverifiedStatusRejected(){
        val now=System.currentTimeMillis()
        val body=JSONObject().put("status","authorization_pending").put("flowId","F".repeat(32)).put("userCode","AB12-CD34").put("verificationUri","https://github.com.evil.example/login/device").put("expiresAt",now+60000).put("nextPollAt",now+1000)
        try{parseGithubDeviceFlow655("catalog",body,now);fail("foreign URI accepted")}catch(_:IllegalArgumentException){}
        assertFalse(githubVerified655(JSONObject().put("catalog",JSONObject().put("connected",true).put("available",true).put("checkFailed",true)),"catalog"))
        assertFalse(githubVerified655(JSONObject().put("catalog",JSONObject().put("connected",true).put("available",false)),"catalog"))
    }
}

