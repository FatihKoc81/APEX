package com.apex.app

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/** Actual native screen interaction, synthetic offline fixture account only. No external OAuth is opened. */
@RunWith(AndroidJUnit4::class)
class OwnerExtensions651InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> =
        if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun match(n:AccessibilityNodeInfo,s:String)=n.text?.toString()==s||n.contentDescription?.toString()?.split(", ")?.contains(s)==true
    private fun find(label:String,timeout:Long=45000):AccessibilityNodeInfo? {
        val end=SystemClock.elapsedRealtime()+timeout
        do{all().firstOrNull{match(it,label)}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<end)
        return null
    }
    private fun click(label:String){
        val end=SystemClock.elapsedRealtime()+45000
        do{
            var n=all().firstOrNull{match(it,label)&&it.isEnabled}
            repeat(6){val x=n?:return@repeat;if(x.isEnabled&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=x.parent}
            SystemClock.sleep(200)
        }while(SystemClock.elapsedRealtime()<end)
        error("Not clickable: $label")
    }
    private fun waitAbsent(label:String,timeout:Long=6000){
        val end=SystemClock.elapsedRealtime()+timeout
        do{if(all().none{match(it,label)&&it.isVisibleToUser})return;SystemClock.sleep(120)}while(SystemClock.elapsedRealtime()<end)
        error("Still visible after transition: $label")
    }
    private fun setSearch(value:String){
        assertNotNull("Catalog search not visible after dialog transition",find("Eklenti ara"))
        val end=SystemClock.elapsedRealtime()+12000
        do{
            val list=all()
            val n=list.firstOrNull{it.isEditable&&match(it,"Eklenti ara")}
                ?:list.firstOrNull{it.isEditable||it.actionList.any{a->a.id==AccessibilityNodeInfo.ACTION_SET_TEXT}}
            if(n!=null&&n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)
            })){SystemClock.sleep(400);return}
            SystemClock.sleep(200)
        }while(SystemClock.elapsedRealtime()<end)
        error("Search input not editable")
    }
    private fun capture(label:String){
        val f=java.io.File(context.filesDir,"apex651-$label.png")
        val b=checkNotNull(inst.uiAutomation.takeScreenshot())
        f.outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};b.recycle()
    }
    private fun fixtureSession():OwnerTestSession{
        OwnerWorkspaceStore.clear(context)
        val s=OwnerTestSession("apxownertest1."+"A".repeat(43),System.currentTimeMillis()+1800000,null)
        assertTrue(OwnerSessionStore.save(context,s))
        OwnerWorkspaceStore.saveConfig(context,JSONObject("""{"providers":[],"creative":[]}"""));return s
    }
    @Test fun actualOwnerNavigationAndManagementOffline(){
        assertEquals("com.fatihkoc.apexassistant.test",context.packageName)
        assertEquals(651,BuildConfig.VERSION_CODE);assertTrue(BuildConfig.PAIRED_OWNER_TEST)
        val s=fixtureSession()
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try{
            click("Menüyü aç");click("Eklentiler")
            assertNotNull(find("Eklentiler"));assertNotNull(find("Eklenti ara"));assertNotNull(find("Tümü"))
            assertNotNull(find("Bağlı: doğrulanamadı"));assertNotNull(find("GitHub hızlı ayrıntılar"))
            assertNotNull(find("Gmail hızlı ayrıntılar"));assertNotNull(find("Google Takvim hızlı ayrıntılar"))
            assertNotNull(find("Buradan başlayın"));capture("catalog-offline")
            click("Eklenti yönetimi")
            assertNotNull(find("Yetkiler ve izinler"));assertNotNull(find("Yapay zekâ bağlantıları"));capture("management")
            click("Yetkiler ve izinler")
            assertNotNull(find("Bu Test sunucusunda yetki ekranı henüz hazır değil."));capture("permissions")
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            click("Eklenti yönetimi");click("Yapay zekâ bağlantıları")
            assertNotNull(find("Model bağlantı ekranı bu sunucuda henüz hazır değil."))
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            click("GitHub ayrıntıları");assertNotNull(find("Durum doğrulanmadı"));capture("detail")
            click("Kapat");assertNotNull(find("Eklenti ara"));SystemClock.sleep(350)
            setSearch("Slack");assertNotNull(find("Slack Planlanıyor"));click("Slack Planlanıyor")
            assertNotNull(find("Planlanıyor"));capture("planned")
            assertEquals(s.token,OwnerSessionStore.restore(context).session?.token)
        }finally{inst.runOnMainSync{activity.finish()}}
    }
    @Test fun actualCatalogSurfaceCallbacksAndSearchUseOnlyVerifiedState(){
        fixtureSession()
        val a=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val event=AtomicReference("")
        val rows=ownerExtensionCatalog.map{r->when(r.id){
            "github"->r.copy(installed=true,enabled=true,available=true,status="authorization_required")
            "gmail"->r.copy(installed=true,enabled=true,available=true,connected=true,status="connected")
            "calendar"->r.copy(installed=true,enabled=true,status="configuration_required")
            "drive"->r.copy(installed=false,available=false,status="catalog")
            else->r
        }}
        try{
            inst.runOnMainSync {
                a.setContent{ApexTheme{Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){
                    OwnerExtensionsCatalogScreen(OwnerExtensionsState(7,rows),false,false,null,
                        onClose={event.set("close")},onRefresh={event.set("refresh")},onManage={event.set("manage")},
                        onPrimary={event.set("primary:"+it.id+":"+ownerExtensionPrimaryLabel(it,false))},
                        onDetail={event.set("detail:"+it.id)},onPlanned={event.set("planned:"+it.id)})
                }}}
            }
            assertNotNull(find("1 bağlı hizmet"));capture("verified-fixture")
            click("GitHub Bağla");assertEquals("primary:github:Bağla",event.get())
            click("Gmail Yönet");assertEquals("primary:gmail:Yönet",event.get())
            click("GitHub hızlı ayrıntılar");assertEquals("detail:github",event.get())
            click("Eklenti yönetimi");assertEquals("manage",event.get())
            click("Yenile");assertEquals("refresh",event.get())
            click("1 bağlı hizmet");assertNotNull(find("Gmail Yönet"));waitAbsent("GitHub Bağla")
            click("Tümü");assertNotNull(find("Buradan başlayın"));setSearch("Google Drive");assertNotNull(find("Google Drive Ekle"));click("Google Drive Ekle");assertEquals("primary:drive:Ekle",event.get())
            setSearch("Slack");assertNotNull(find("Slack Planlanıyor"));waitAbsent("Slack Bağla");click("Slack Planlanıyor");assertEquals("planned:slack",event.get())
            setSearch("xyz olmayan eklenti");assertNotNull(find("Uygun eklenti bulunamadı"))
            click("Aramayı temizle");assertNotNull(find("Buradan başlayın"))
            click("Kapat");assertEquals("close",event.get())
        }finally{inst.runOnMainSync{a.finish()}}
    }
}
