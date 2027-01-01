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

/** Native anchored context actions on synthetic histories. No external task cancellation or user data. */
@RunWith(AndroidJUnit4::class)
class OwnerChatMenu659InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun find(label:String,timeout:Long=20000,exact:Boolean=true):AccessibilityNodeInfo?{
        val stop=SystemClock.elapsedRealtime()+timeout
        do{all().firstOrNull{n->listOfNotNull(n.text?.toString(),n.contentDescription?.toString()).any{if(exact)it==label else it.contains(label)}}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<stop)
        return null
    }
    private fun click(label:String,exact:Boolean=true){
        val stop=SystemClock.elapsedRealtime()+20000
        do{var n=find(label,1000,exact);repeat(8){val x=n?:return@repeat;if(x.isEnabled&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=x.parent};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<stop)
        error("Not clickable: "+label)
    }
    private fun bounds(label:String)=Rect().also{checkNotNull(find(label)).getBoundsInScreen(it)}
    private fun shell(cmd:String){inst.uiAutomation.executeShellCommand(cmd).use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()}}
    private fun shot(name:String){inst.uiAutomation.takeScreenshot()?.let{b->java.io.File(c.filesDir,"apex659-menu-"+name+".png").outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
    private fun openMenu(title:String,pinned:Boolean=false){
        val r=bounds(title);shell("input swipe ${r.centerX()} ${r.centerY()} ${r.centerX()} ${r.centerY()} 900")
        if(find("Sil",2500)==null){
            var target:AccessibilityNodeInfo?=find(title,2000)
            for(i in 0..6){val x=target?:break;if(x.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))break;target=x.parent}
        }
        val pin=if(pinned)"Sabitlemeyi kaldır" else "Sabitle"
        assertNotNull("Exact selected row context menu",find("Sil",10000));assertNotNull(find(pin,5000));assertNotNull(find("Yeniden adlandır",5000))
        assertTrue("Menu order must be Sil, Sabitle, Yeniden adlandır",bounds("Sil").centerY()<bounds(pin).centerY()&&bounds(pin).centerY()<bounds("Yeniden adlandır").centerY())
        assertNull(find("Arşivle",400));assertNull(find("Bölüme taşı",400));assertNull(find("Sohbet silinsin mi?",400))
    }
    private fun waitStored(pred:(OwnerWorkspaceSnapshot)->Boolean):OwnerWorkspaceSnapshot{
        val stop=SystemClock.elapsedRealtime()+15000
        do{val s=OwnerWorkspaceStore.load(c);if(pred(s))return s;SystemClock.sleep(200)}while(SystemClock.elapsedRealtime()<stop)
        error("Encrypted chat metadata/queue did not persist")
    }
    private fun launch()=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
    private fun close(a:MainActivity){inst.runOnMainSync{a.finish()};SystemClock.sleep(500)}
    @Test fun anchoredMenuPinRenameUnpinAndSelectedLocalRetryDeletePersist(){
        assertEquals(704,BuildConfig.VERSION_CODE);assertEquals("com.fatihkoc.apexassistant.test",c.packageName)
        shell("input keyevent KEYCODE_WAKEUP");shell("wm dismiss-keyguard");shell("input keyevent 82")
        OwnerWorkspaceStore.clear(c)
        val session=OwnerTestSession("apxownertest1."+"M".repeat(43),System.currentTimeMillis()+1800000,"Deniz Örnek")
        assertTrue(OwnerRoutingMarkerStore.save(c,"a".repeat(64)));assertTrue(OwnerSessionStore.save(c,session));OwnerMediaStore650.clear(c,session)
        val a=MemberChat("fixture-menu-659-a",listOf(MemberTurn("user","Birinci aktif sohbet")))
        val b=MemberChat("fixture-menu-659-b",listOf(MemberTurn("user","İkinci sabitlenecek")))
        val local=MemberChat("fixture-menu-659-local",listOf(MemberTurn("user","Yerel bekleyen istek")))
        val unknown=MemberChat("fixture-menu-659-unknown",listOf(MemberTurn("user","Sonucu bilinmeyen istek")))
        val safe=OwnerDispatchEntry(local.id,OwnerIngressRequest("Yerel bekleyen istek","text","auto",requestId="00000000-0000-4000-a000-000000000659"),status="retry",attempts=0,error="Yerel kayıt alınamadığı için gönderilmedi.")
        val unsafe=OwnerDispatchEntry(unknown.id,OwnerIngressRequest("Sonucu bilinmeyen istek","text","auto",requestId="00000000-0000-4000-a000-000000000660",forceCommand=true),status="retry",attempts=1,firstAttemptAt=System.currentTimeMillis(),error="Gönderim sonucu doğrulanmadı")
        assertTrue(OwnerWorkspaceStore.saveChats(c,listOf(a,b,local,unknown),a.id,listOf(safe,unsafe)))
        OwnerWorkspaceStore.saveConfig(c,JSONObject("""{"providers":[],"creative":[],"manager":"Negan"}"""))
        var activity=launch()
        try{
            click("Menüyü aç");openMenu("İkinci sabitlenecek");shot("ordered")
            click("Sabitle");waitStored{it.chatMetadata[b.id]?.pinned==true}
            val pinDeadline=SystemClock.elapsedRealtime()+5000
            while(SystemClock.elapsedRealtime()<pinDeadline&&bounds("İkinci sabitlenecek").centerY()>=bounds("Birinci aktif sohbet").centerY())SystemClock.sleep(150)
            assertTrue("Pinned row must sort above current active chat",bounds("İkinci sabitlenecek").centerY()<bounds("Birinci aktif sohbet").centerY());shot("pinned")
            openMenu("İkinci sabitlenecek",true);click("Yeniden adlandır")
            assertNotNull(find("Sohbeti yeniden adlandır"));val field=checkNotNull(all().firstOrNull{it.isEditable})
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"Yeni özel sohbet adı")}))
            click("Kaydet")
            val renamed=waitStored{it.chatMetadata[b.id]?.title=="Yeni özel sohbet adı"}
            assertTrue(renamed.chatMetadata[b.id]?.pinned==true);assertTrue(renamed.chats.any{it.id==a.id&&it.title=="Birinci aktif sohbet"})
            assertNotNull(find("Yeni özel sohbet adı"));assertNull(find("İkinci sabitlenecek",700));shot("renamed")
            close(activity);activity=launch();click("Menüyü aç")
            assertNotNull(find("Yeni özel sohbet adı"));assertTrue(bounds("Yeni özel sohbet adı").centerY()<bounds("Birinci aktif sohbet").centerY())
            openMenu("Yeni özel sohbet adı",true);click("Sabitlemeyi kaldır")
            waitStored{it.chatMetadata[b.id]?.pinned==false&&it.chatMetadata[b.id]?.title=="Yeni özel sohbet adı"}
            val unpinDeadline=SystemClock.elapsedRealtime()+5000
            while(SystemClock.elapsedRealtime()<unpinDeadline&&bounds("Birinci aktif sohbet").centerY()>=bounds("Yeni özel sohbet adı").centerY())SystemClock.sleep(150)
            assertTrue("Unpin restores the active-first order",bounds("Birinci aktif sohbet").centerY()<bounds("Yeni özel sohbet adı").centerY());shot("unpin")
            openMenu("Yerel bekleyen istek");click("Sil");assertNotNull(find("Sohbet silinsin mi?"))
            assertNotNull(find("gönderilmemiş yerel istek de kaldırılacak",5000,false));shot("local-confirm")
            click("Vazgeç")
            val dismissDeadline=SystemClock.elapsedRealtime()+5000
            while(SystemClock.elapsedRealtime()<dismissDeadline&&find("Sohbet silinsin mi?",250)!=null)SystemClock.sleep(120)
            assertNull(find("Sohbet silinsin mi?",500));assertTrue(OwnerWorkspaceStore.load(c).dispatches.any{it.id==safe.id})
            openMenu("Yerel bekleyen istek");click("Sil");assertNotNull(find("Sohbet silinsin mi?"));click("Sil")
            val after=waitStored{it.chats.none{row->row.id==local.id}&&it.dispatches.none{e->e.id==safe.id}}
            assertTrue(after.chats.any{it.id==a.id});assertTrue(after.chats.any{it.id==b.id});assertTrue(after.dispatches.any{it.id==unsafe.id})
            // Persistence is verified above; Compose's accessibility tree updates asynchronously.
            val deletedUiDeadline=SystemClock.elapsedRealtime()+10000
            while(SystemClock.elapsedRealtime()<deletedUiDeadline&&find("Yerel bekleyen istek",250)!=null)SystemClock.sleep(120)
            assertNull("Confirmed deleted row must leave the drawer",find("Yerel bekleyen istek",500))
            openMenu("Sonucu bilinmeyen istek");click("Sil");assertNotNull(find("Gönderim sonucu doğrulanmadı.",5000,false))
            assertNull("Unknown remote outcome may not be deleted silently",find("Sil",800,true));assertNotNull(find("Kapat"));shot("unknown-protected")
            click("Kapat");assertTrue(OwnerWorkspaceStore.load(c).dispatches.any{it.id==unsafe.id})
            close(activity);activity=launch();click("Menüyü aç")
            assertNotNull(find("Yeni özel sohbet adı"));assertNull(find("Yerel bekleyen istek",800));assertNotNull(find("Sonucu bilinmeyen istek"));shot("restart")
        }finally{runCatching{close(activity)};OwnerWorkspaceStore.clear(c)}
    }
}
