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

/** Synthetic local-only chats on the disposable offline emulator; no live account or delete route. */
@RunWith(AndroidJUnit4::class)
class OwnerChatDelete658InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun find(label:String,timeout:Long=20000,exact:Boolean=false):AccessibilityNodeInfo?{
        val stop=SystemClock.elapsedRealtime()+timeout
        do{
            all().firstOrNull{n->listOfNotNull(n.text?.toString(),n.contentDescription?.toString()).any{if(exact)it==label else it.contains(label)}}?.let{return it}
            SystemClock.sleep(150)
        }while(SystemClock.elapsedRealtime()<stop)
        return null
    }
    private fun click(label:String,exact:Boolean=false){
        val stop=SystemClock.elapsedRealtime()+20000
        do{
            var n=find(label,1000,exact)
            repeat(8){val x=n?:return@repeat;if(x.isEnabled&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=x.parent}
            SystemClock.sleep(150)
        }while(SystemClock.elapsedRealtime()<stop)
        error("Cannot click "+label)
    }
    private fun shell(cmd:String){inst.uiAutomation.executeShellCommand(cmd).use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()}}
    private fun shot(name:String){inst.uiAutomation.takeScreenshot()?.let{b->java.io.File(c.filesDir,"apex658-"+name+".png").outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
    private fun longPress(label:String){
        val n=checkNotNull(find(label)){ "History row not visible $label" }
        val r=Rect();n.getBoundsInScreen(r);assertTrue(r.width()>0&&r.height()>0)
        // Physical Android touch, not direct invocation of the deletion callback.
        shell("input swipe ${r.centerX()} ${r.centerY()} ${r.centerX()} ${r.centerY()} 900")
        if(find("Sil",2500,true)==null){
            var target:AccessibilityNodeInfo?=find(label,2000)
            for(i in 0..6){val x=target?:break;if(x.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))break;target=x.parent}
        }
        assertNotNull("Long press must show the selected row context menu",find("Sil",10000,true))
        click("Sil",true)
        assertNotNull("Selected delete action must show actual confirmation",find("Sohbet silinsin mi?",10000,true))
        assertNotNull("Confirmation must identify the selected history title",find(label,10000))
    }
    private fun launch()=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
    private fun close(a:MainActivity){inst.runOnMainSync{a.finish()};SystemClock.sleep(500)}
    private fun waitStored(predicate:(OwnerWorkspaceSnapshot)->Boolean):OwnerWorkspaceSnapshot{
        val stop=SystemClock.elapsedRealtime()+15000
        do{val s=OwnerWorkspaceStore.load(c);if(predicate(s))return s;SystemClock.sleep(200)}while(SystemClock.elapsedRealtime()<stop)
        error("Encrypted local history was not updated")
    }
    @Test fun longPressCancelDeleteInactiveDraftAndActiveChatPersistAcrossRestart(){
        assertEquals(700,BuildConfig.VERSION_CODE)
        assertEquals("com.fatihkoc.apexassistant.test",c.packageName)
        assertTrue(BuildConfig.PAIRED_OWNER_TEST)
        shell("input keyevent KEYCODE_WAKEUP");shell("wm dismiss-keyguard");shell("input keyevent 82")
        OwnerWorkspaceStore.clear(c)
        val session=OwnerTestSession("apxownertest1."+"A".repeat(43),System.currentTimeMillis()+1800000,null)
        assertTrue(OwnerRoutingMarkerStore.save(c,"a".repeat(64)));assertTrue(OwnerSessionStore.save(c,session))
        OwnerMediaStore650.clear(c,session)
        val a=MemberChat("fixture-chat-658-a",listOf(MemberTurn("user","Birinci korunacak sohbet"),MemberTurn("assistant","Birinci yanıt")))
        val b=MemberChat("fixture-chat-658-b")
        val q=MemberChat("fixture-chat-658-c",listOf(MemberTurn("user","Üçüncü kalan sohbet"),MemberTurn("assistant","Üçüncü yanıt")))
        val rows=listOf(a,b,q);val drafts=mapOf(b.id to "Silinecek ayrı taslak",a.id to "Birinci özel taslak")
        assertTrue(OwnerWorkspaceStore.saveChats(c,rows,a.id));assertTrue(OwnerWorkspaceStore.saveDrafts(c,drafts))
        OwnerWorkspaceStore.saveConfig(c,JSONObject("""{"providers":[],"creative":[],"manager":"Negan"}"""))
        var activity=launch()
        try{
            assertNotNull("Active chat must be visible before deletion",find("Birinci korunacak sohbet"))
            click("Menüyü aç",true);assertNotNull(find("Taslak · Silinecek ayrı taslak"))
            longPress("Taslak · Silinecek ayrı taslak");shot("confirm-cancel")
            click("Vazgeç",true)
            val dismissDeadline=SystemClock.elapsedRealtime()+5000
            while(SystemClock.elapsedRealtime()<dismissDeadline&&find("Sohbet silinsin mi?",250,true)!=null)SystemClock.sleep(120)
            assertNull(find("Sohbet silinsin mi?",500,true));assertNotNull(find("Taslak · Silinecek ayrı taslak"))
            assertTrue(OwnerWorkspaceStore.load(c).drafts.containsKey(b.id))
            longPress("Taslak · Silinecek ayrı taslak");click("Sil",true)
            val afterDraft=waitStored{b.id !in it.drafts&&it.chats.none{row->row.id==b.id}}
            assertEquals(setOf(a.id,q.id),afterDraft.chats.map{it.id}.toSet());assertEquals(a.id,afterDraft.chatId)
            assertEquals("Birinci özel taslak",afterDraft.drafts[a.id]);assertNull(find("Taslak · Silinecek ayrı taslak",1200))
            assertNotNull(find("Birinci korunacak sohbet"));assertNotNull(find("Üçüncü kalan sohbet"));shot("inactive-deleted")
            // Simulate an older delayed autosave arriving after explicit deletion. It must not revive the row.
            assertTrue(OwnerWorkspaceStore.saveChats(c,rows,a.id));assertTrue(OwnerWorkspaceStore.saveDrafts(c,drafts))
            assertTrue(OwnerWorkspaceStore.load(c).chats.none{it.id==b.id});assertFalse(OwnerWorkspaceStore.load(c).drafts.containsKey(b.id))
            close(activity);activity=launch()
            assertNotNull(find("Birinci korunacak sohbet"));click("Menüyü aç",true)
            assertNotNull(find("Üçüncü kalan sohbet"));assertNull(find("Taslak · Silinecek ayrı taslak",1000));shot("restart-preserved")
            longPress("Birinci korunacak sohbet");shot("active-confirm");click("Sil",true)
            val activeDeleted=waitStored{it.chats.none{row->row.id==a.id}&&it.chatId==q.id}
            assertEquals(listOf(q.id),activeDeleted.chats.map{it.id});assertFalse(activeDeleted.drafts.containsKey(a.id))
            assertNull(find("Birinci korunacak sohbet",1200));assertNotNull(find("Üçüncü kalan sohbet"));shot("active-deleted")
            close(activity);activity=launch()
            assertNotNull("Remaining chat becomes safe active chat after restart",find("Üçüncü kalan sohbet"))
            assertNotNull(find("Üçüncü yanıt"));click("Menüyü aç",true)
            assertNotNull(find("Üçüncü kalan sohbet"));assertNull(find("Birinci korunacak sohbet",800));assertNull(find("Silinecek ayrı taslak",800));shot("final-restart")
            assertEquals(listOf(q.id),OwnerWorkspaceStore.load(c).chats.map{it.id})
        }finally{runCatching{close(activity)};OwnerWorkspaceStore.clear(c)}
    }
    @Test fun selectedPendingDispatchCannotBeDeletedAndUnrelatedRowSurvives(){
        OwnerWorkspaceStore.clear(c)
        val a=MemberChat("fixture-pending-658-a",listOf(MemberTurn("user","Bekleyen sohbet")))
        val b=MemberChat("fixture-pending-658-b",listOf(MemberTurn("user","Ayrı sohbet")))
        val req=OwnerDispatchEntry(a.id,OwnerIngressRequest("Bekleyen görev","text","auto",requestId="00000000-0000-4000-a000-000000000658"),status="retry",attempts=1,firstAttemptAt=System.currentTimeMillis())
        val rows=listOf(a,b);val d=mapOf(a.id to "Bekleyen taslak",b.id to "Diğer taslak")
        assertTrue(OwnerWorkspaceStore.saveChats(c,rows,a.id,listOf(req)));assertTrue(OwnerWorkspaceStore.saveDrafts(c,d))
        assertFalse(OwnerWorkspaceStore.deleteChat(c,a.id,rows,b.id,listOf(req),d))
        assertEquals(setOf(a.id,b.id),OwnerWorkspaceStore.load(c).chats.map{it.id}.toSet())
        assertTrue(OwnerWorkspaceStore.deleteChat(c,b.id,rows,a.id,listOf(req),d))
        val saved=OwnerWorkspaceStore.load(c);assertEquals(listOf(a.id),saved.chats.map{it.id});assertEquals(req.id,saved.dispatches.single().id);assertEquals(mapOf(a.id to "Bekleyen taslak"),saved.drafts)
        OwnerWorkspaceStore.clear(c)
    }
}
