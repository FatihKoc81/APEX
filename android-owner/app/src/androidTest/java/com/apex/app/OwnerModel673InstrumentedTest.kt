package com.apex.app

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Offline actual native model chooser, synthetic owner/config. No network or paid requests. */
@RunWith(AndroidJUnit4::class)
class OwnerModel673InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun find(s:String,timeout:Long=10000,exact:Boolean=true):AccessibilityNodeInfo? {
        val end=SystemClock.elapsedRealtime()+timeout
        do{val list=all();list.firstOrNull{it.contentDescription?.toString()==s}?.let{return it};list.firstOrNull{n->listOfNotNull(n.text?.toString(),n.contentDescription?.toString()).any{if(exact)it.trim()==s else it.contains(s)}}?.let{return it};SystemClock.sleep(120)}while(SystemClock.elapsedRealtime()<end)
        return null
    }
    private fun click(s:String,exact:Boolean=true){
        val end=SystemClock.elapsedRealtime()+15000
        do {
            var n=find(s,500,exact)
            repeat(8){val node=n?:return@repeat;if(node.isEnabled&&node.isClickable&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK)){SystemClock.sleep(300);return};n=node.parent}
            SystemClock.sleep(160)
        }while(SystemClock.elapsedRealtime()<end)
        shot("failure-click-"+s.replace(Regex("[^A-Za-z0-9]"),"_"))
        error("Not clickable $s: "+all().mapNotNull{it.text?.toString()?:it.contentDescription?.toString()}.take(30))
    }
    private fun waitGone(s:String){val end=SystemClock.elapsedRealtime()+10000;do{if(find(s,200)==null)return;SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<end);shot("failure-wait");error("Still visible: $s")}
    private fun bounds(s:String):Rect=Rect().also{checkNotNull(find(s)).getBoundsInScreen(it)}
    private fun shell(cmd:String){inst.uiAutomation.executeShellCommand(cmd).use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()}}
    private fun back(){inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);SystemClock.sleep(350)}
    private fun shot(s:String){inst.uiAutomation.takeScreenshot()?.let{b->java.io.File(c.filesDir,"apex677-$s.png").outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
    private fun selector(){waitGone("Ekibe iş ver");click("Model seç");assertNotNull(find("Ekibe iş ver"))}
    private fun fixture(){
        OwnerWorkspaceStore.clear(c)
        val s=OwnerTestSession("apxownertest1."+"M".repeat(43),System.currentTimeMillis()+1800000,"Fatih KOÇ")
        assertTrue(OwnerRoutingMarkerStore.save(c,"a".repeat(64)));assertTrue(OwnerSessionStore.save(c,s))
        val providers="""{"manager":"Negan","creative":[],"providers":[{"id":"cf_gemma","model":"Gemma 4","free":true,"configured":true},{"id":"cf_gptoss","model":"GPT-OSS 120B","free":true,"configured":true}]}"""
        OwnerWorkspaceStore.saveConfig(c,JSONObject(providers))
    }
    private fun geometry(){val a=bounds("Ekibe iş ver");val b=bounds("Google Antigravity · Ajan çalışma alanı");val d=bounds("Diğer araçlar");val e=bounds("Bağlantılar ve aylık sınır");val close=bounds("Kapat")
        assertTrue(a.width()>80&&a.height()>60)
        assertTrue(kotlin.math.abs(a.width()-b.width())<=2&&kotlin.math.abs(a.width()-d.width())<=2&&kotlin.math.abs(d.width()-e.width())<=2)
        assertTrue(kotlin.math.abs(a.height()-b.height())<=2&&kotlin.math.abs(a.height()-d.height())<=2&&kotlin.math.abs(d.height()-e.height())<=2)
        assertEquals(a.top,b.top);assertEquals(d.top,e.top);assertTrue(a.right<=b.left&&d.right<=e.left&&a.bottom<=d.top&&b.bottom<=e.top&&e.bottom<=close.top)
    }
    private fun scrollModel(label:String){repeat(8){if(find(label,500)!=null)return;all().firstOrNull{it.isScrollable&&it.actionList.any{q->q.id==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD}}?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);SystemClock.sleep(300)};assertNotNull(find(label))}
    @Test fun actualSelectorGridDrawerAndFreeChoiceAt360And432(){
        assertEquals(682,BuildConfig.VERSION_CODE);assertEquals("com.fatihkoc.apexassistant.test",c.packageName)
        for(w in listOf(720,864)){
            shell("wm size ${w}x${w*20/9}");shell("wm density 320");shell("cmd uimode night yes");SystemClock.sleep(900);fixture()
            val activity=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            try{
                selector();geometry();shot("selector-${w/2}")
                scrollModel("Gemma 4");click("Gemma 4");waitGone("Ekibe iş ver");assertNotNull(find("Gemma 4"));selector()
                scrollModel("GPT-OSS 120B");click("GPT-OSS 120B");waitGone("Ekibe iş ver");assertNotNull(find("GPT-OSS 120B"));selector()
                click("Kapat");waitGone("Bağlantılar ve aylık sınır")
                selector();click("Diğer araçlar");assertNotNull(find("Yeni sohbet"));click("Kapat")
                selector();click("Bağlantılar ve aylık sınır");assertNotNull(find("Yapay zekâ bağlantıları"));back()
                selector();click("Google Antigravity · Ajan çalışma alanı");assertNotNull(find("Antigravity · APEX uzak ajan"));back()
                selector();click("Ekibe iş ver");assertNotNull(find("Ekibe iş",10000,false))
                click("Menüyü aç");val team=bounds("Ekibim");val customize=bounds("Özelleştir");val extensions=bounds("Eklentiler")
                assertTrue(team.top<customize.top&&customize.top<extensions.top);shot("drawer-${w/2}")
                click("Ekibim");assertNotNull(find("Ekibim"));waitGone("Özelleştir");back()
            }finally{inst.runOnMainSync{activity.finish()};SystemClock.sleep(500);OwnerWorkspaceStore.clear(c)}
        }
        shell("wm size reset");shell("wm density reset")
    }
}
