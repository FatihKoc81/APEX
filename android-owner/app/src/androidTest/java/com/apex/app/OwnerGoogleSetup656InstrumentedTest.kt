package com.apex.app

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Actual system file picker and Compose UI with synthetic-only OAuth exports. */
@RunWith(AndroidJUnit4::class)
class OwnerGoogleSetup656InstrumentedTest{
    private val inst=InstrumentationRegistry.getInstrumentation();private val c=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun label(n:AccessibilityNodeInfo)=(n.text?:n.contentDescription)?.toString().orEmpty()
    private fun find(s:String,timeout:Long=12000,exact:Boolean=false):AccessibilityNodeInfo?{val end=SystemClock.elapsedRealtime()+timeout;do{all().firstOrNull{if(exact)label(it)==s else label(it).contains(s)}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<end);return null}
    private fun click(s:String,exact:Boolean=false){val end=SystemClock.elapsedRealtime()+16000;do{var n=all().firstOrNull{it.isEnabled&&(if(exact)label(it)==s else label(it).contains(s))};repeat(8){val x=n?:return@repeat;if(x.isEnabled&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=x.parent};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<end);error("Not clickable: "+s+" visible "+all().map(::label).filter{it.isNotBlank()}.take(35))}
    private fun scrollTo(s:String,back:Boolean=false){repeat(12){if(find(s,400)!=null)return;val n=all().firstOrNull{it.isScrollable};if(n!=null)n.performAction(if(back)AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) else shell(if(back)"input swipe 270 250 270 700 350" else "input swipe 270 700 270 250 350");SystemClock.sleep(350)};assertNotNull("scroll target",find(s))}
    private fun shell(cmd:String):String=inst.uiAutomation.executeShellCommand(cmd).use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes().toString(Charsets.UTF_8)}
    private fun file(name:String,data:String):Uri{val u=checkNotNull(c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply{put(MediaStore.MediaColumns.DISPLAY_NAME,name);put(MediaStore.MediaColumns.MIME_TYPE,"application/json");put(MediaStore.MediaColumns.RELATIVE_PATH,"Download")}));checkNotNull(c.contentResolver.openOutputStream(u)).use{it.write(data.toByteArray())};return u}
    private fun export(kind:String,secret:String)=JSONObject().put("web",JSONObject().put("client_id","12345-$kind-fixture-123456.apps.googleusercontent.com").put("client_secret",secret).put("project_id","test-personal-fixture").put("auth_uri","https://accounts.google.com/o/oauth2/auth").put("token_uri","https://oauth2.googleapis.com/token").put("redirect_uris",JSONArray(listOf(googleSetupRedirects656.getValue(kind)))))
    private fun pick(name:String){if(find(name,4000)==null){val menu=find("Show roots",2500)?:find("Open navigation drawer",2500);menu?.performAction(AccessibilityNodeInfo.ACTION_CLICK);if(find("Downloads",2500,true)!=null)click("Downloads",true)};click(name);SystemClock.sleep(500);if(find("OPEN",1000,true)!=null)click("OPEN",true)}
    @Test fun actualSecurePickerImportAndNoFakeConnection(){
        assertEquals(656,BuildConfig.VERSION_CODE);assertEquals("com.fatihkoc.apexassistant.test",c.packageName)
        shell("input keyevent KEYCODE_WAKEUP");shell("wm dismiss-keyguard");shell("input keyevent 82")
        val ps="synthetic_personal_secret_fixture_656";val fs="synthetic_files_secret_fixture_656";val p=export("personal",ps);val f=export("files",fs)
        val uris=listOf(file("apex656-personal.json",p.toString()),file("apex656-files.json",f.toString()),file("apex656-invalid.json","{\"installed\":{}}"))
        val configured=AtomicBoolean(false);val calls=AtomicInteger(0);val returned=AtomicInteger(0);val official=CopyOnWriteArrayList<String>();val enabled=AtomicBoolean(false)
        val request:ExtensionRequest655={method,path,body->when(path){googleSetupStatus656->JSONObject().put("enabled",enabled.get()).put("configured",configured.get()).put("redirects",JSONObject(googleSetupRedirects656)).put("mode","personal").put("scope","read_only").put("operation","one_time_import");googleSetupImport656->{assertEquals("POST",method);assertTrue(body!!.getBoolean("approved")&&body.getBoolean("personalModeConfirmed"));assertEquals(ps,body.getJSONObject("personal").getJSONObject("web").getString("client_secret"));assertEquals(fs,body.getJSONObject("files").getJSONObject("web").getString("client_secret"));calls.incrementAndGet();configured.set(true);JSONObject().put("configured",true).put("connected",false).put("next","google_consent_required")};else->error("Unexpected route")}}
        val activity=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try{
            inst.runOnMainSync{activity.setContent{ApexTheme{OwnerGoogleWorkspaceSetup656(request,{returned.incrementAndGet()},{returned.incrementAndGet()},{official.add(it.toString())})}}}
            assertNotNull(find("Google bağlantısı henüz hazır değil"));assertNull(find("Gmail/Takvim JSON seç",500));assertEquals(0,calls.get());enabled.set(true);click("Kurulum durumunu yenile",true)
            assertNotNull(find("Bir kez kur, sonra Bağla"));click("Google kurulumunu aç",true);assertEquals(listOf(googleSetupOfficial656),official.toList())
            scrollTo("Gmail/Takvim JSON seç");click("Gmail/Takvim JSON seç",true);pick("apex656-invalid.json");scrollTo("Dosya doğrulanamadı");assertNotNull(find("Dosya doğrulanamadı"));assertEquals(0,calls.get())
            scrollTo("Gmail/Takvim JSON seç",back=true);click("Gmail/Takvim JSON seç",true);pick("apex656-personal.json");assertNotNull(find("Gmail/Takvim dosyası seçildi"));scrollTo("Dosyalar JSON seç");click("Dosyalar JSON seç",true);pick("apex656-files.json");assertNotNull(find("Dosyalar dosyası seçildi"));assertTrue(all().none{label(it).contains(ps)||label(it).contains(fs)})
            scrollTo("Güvenli kurulumu tamamla");assertEquals(0,calls.get());assertTrue(all().filter{label(it)=="Güvenli kurulumu tamamla"}.none{it.isEnabled&&it.isClickable});
            // Checkbox-label association is tested through actual visible checkbox controls.
            scrollTo("Kişisel mod ve aynı Google projesini doğruladım.",back=true);click("Kişisel mod ve aynı Google projesini doğruladım.");scrollTo("İki JSON dosyasını APEX Test'e güvenli aktarmayı onaylıyorum.");click("İki JSON dosyasını APEX Test'e güvenli aktarmayı onaylıyorum.");scrollTo("Güvenli kurulumu tamamla");SystemClock.sleep(300)
            click("Güvenli kurulumu tamamla",true);assertNotNull(find("Hesabın henüz bağlı sayılmaz"));assertEquals(1,calls.get());assertTrue(all().none{label(it).contains(ps)||label(it).contains(fs)});click("Eklentilere dön",true);assertEquals(1,returned.get());
        }finally{inst.runOnMainSync{activity.finish()};uris.forEach{c.contentResolver.delete(it,null,null)}}
    }
    @Test fun strictLocalValidation(){val p=export("personal","synthetic_personal_secret_fixture_656");val f=export("files","synthetic_files_secret_fixture_656");assertNotNull(parseGoogleClient656(p.toString().toByteArray(),"personal"));assertNotNull(googleSetupImportBody656(p,f,true,true));for(bad in listOf(JSONObject().put("installed",p.getJSONObject("web")),export("files","synthetic_secret_fixture_656"),JSONObject(p.toString()).apply{getJSONObject("web").put("token_uri","https://bad.invalid")},JSONObject(p.toString()).apply{getJSONObject("web").put("redirect_uris",JSONArray(listOf("https://bad.invalid")))})){assertTrue(runCatching{parseGoogleClient656(bad.toString().toByteArray(),"personal")}.isFailure)};assertTrue(runCatching{googleSetupImportBody656(p,f,false,true)}.isFailure);assertTrue(runCatching{parseGoogleClient656(ByteArray(6501),"personal")}.isFailure)}
}
