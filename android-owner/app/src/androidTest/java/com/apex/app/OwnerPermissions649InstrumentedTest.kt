package com.apex.app

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual Android navigation, synthetic local owner session, offline only. */
@RunWith(AndroidJUnit4::class)
class OwnerPermissions649InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> =
        if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun match(n:AccessibilityNodeInfo,s:String)=n.text?.toString()?.contains(s)==true||n.contentDescription?.toString()?.contains(s)==true
    private fun find(label:String,timeout:Long=45000):AccessibilityNodeInfo? {
        val end=SystemClock.elapsedRealtime()+timeout
        do{all().firstOrNull{match(it,label)}?.let{return it};SystemClock.sleep(250)}while(SystemClock.elapsedRealtime()<end)
        return null
    }
    private fun click(label:String){
        val end=SystemClock.elapsedRealtime()+45000
        do{
            var n=all().firstOrNull{match(it,label)&&it.isEnabled}
            repeat(6){ val x=n ?: return@repeat; if(x.isEnabled&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK))return; n=x.parent }
            SystemClock.sleep(250)
        }while(SystemClock.elapsedRealtime()<end)
        error("Not clickable: "+label)
    }
    private fun capture(label:String){val f=java.io.File(context.filesDir,"apex649-"+label+".png");inst.uiAutomation.takeScreenshot()?.let{b->f.outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
    @Test fun permissionAndProviderScreensOpenOfflineWithoutPretendingConnection(){
        assertEquals("com.fatihkoc.apexassistant.test",context.packageName);assertEquals(649,BuildConfig.VERSION_CODE);assertTrue(BuildConfig.PAIRED_OWNER_TEST)
        OwnerWorkspaceStore.clear(context)
        val session=OwnerTestSession("apxownertest1."+"A".repeat(43),System.currentTimeMillis()+1800000,null)
        assertTrue(OwnerSessionStore.save(context,session))
        OwnerWorkspaceStore.saveConfig(context,JSONObject("""{"providers":[],"creative":[]}"""))
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try{
            click("Menüyü aç");click("Eklentiler")
            assertNotNull(find("Eklenti ara"));assertNotNull(find("Tümü"));assertNotNull(find("Bağlı: doğrulanamadı"));assertNotNull(find("Yetkiler ve izinler"));assertNotNull(find("Yapay zekâ bağlantıları"))
            click("Yetkiler ve izinler")
            assertNotNull(find("Bu Test sunucusunda yetki ekranı henüz hazır değil."))
            assertNull(find("Yetkili işlem tamamlandı",500));capture("permissions-offline")
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            click("Yapay zekâ bağlantıları")
            assertNotNull(find("Model bağlantı ekranı bu sunucuda henüz hazır değil."))
            assertNull(find("Anahtar ve sınır doğrulandı",500));capture("providers-offline")
            assertEquals(session.token,OwnerSessionStore.restore(context).session?.token)
        }finally{inst.runOnMainSync{activity.finish()}}
    }
}
