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

/** Offline synthetic old-session fixture; no real account, token, network or source writes. */
@RunWith(AndroidJUnit4::class)
class OwnerSettings638InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private fun nodes(node:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> =
        if(node==null)emptyList() else listOf(node)+(0 until node.childCount).flatMap{nodes(node.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun match(node:AccessibilityNodeInfo,label:String)=node.text?.toString()?.contains(label)==true||node.contentDescription?.toString()?.contains(label)==true
    private fun find(label:String,timeout:Long=45000):AccessibilityNodeInfo?{
        val end=SystemClock.elapsedRealtime()+timeout
        do{all().firstOrNull{match(it,label)}?.let{return it};SystemClock.sleep(250)}while(SystemClock.elapsedRealtime()<end)
        if(timeout>=45000){android.util.Log.e("Apex646Fixture","Missing expected "+label+"; visible fixture nodes: "+all().mapNotNull{(it.text?:it.contentDescription)?.toString()?.take(80)}.take(28));capture("missing-"+label.replace(Regex("[^A-Za-z0-9]"),"").take(30))}
        return null
    }
    private fun click(label:String){var n=checkNotNull(find(label)){"UI not found: "+label}
        repeat(6){if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=n.parent?:error("Not clickable: "+label)}
        error("Not clickable: "+label)
    }
    private fun capture(label:String){
        val out=java.io.File(context.filesDir,"apex646-"+label+".png")
        inst.uiAutomation.takeScreenshot()?.let{bitmap->out.outputStream().use{bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()}
    }
    private fun scrollTo(label:String):AccessibilityNodeInfo? {
        repeat(10){
            find(label,800)?.let{return it}
            val list=all().firstOrNull{it.isScrollable&&it.actionList.any{action->action.id==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD}}
            if(list?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)!=true){
                val dm=context.resources.displayMetrics
                val start=SystemClock.uptimeMillis()
                val x=dm.widthPixels*.53f;val y1=dm.heightPixels*.73f;val y2=dm.heightPixels*.32f
                fun motion(action:Int,y:Float,offset:Long){val event=android.view.MotionEvent.obtain(start,start+offset,action,x,y,0);inst.uiAutomation.injectInputEvent(event,true);event.recycle()}
                motion(android.view.MotionEvent.ACTION_DOWN,y1,0)
                for(i in 1..8){motion(android.view.MotionEvent.ACTION_MOVE,y1+(y2-y1)*i/8f,i*40L);SystemClock.sleep(40)}
                motion(android.view.MotionEvent.ACTION_UP,y2,360)
            }
            SystemClock.sleep(450)
        }
        return find(label,1000)
    }
    @Test fun restoredOwnerWorkspaceMovesDrawerItemsAndOpensPairingWithoutLogout(){
        assertEquals("com.fatihkoc.apexassistant.test",context.packageName)
        assertEquals(646,BuildConfig.VERSION_CODE)
        assertTrue(BuildConfig.PAIRED_OWNER_TEST)
        OwnerWorkspaceStore.clear(context)
        val session=OwnerTestSession("apxownertest1."+"A".repeat(43),System.currentTimeMillis()+1800000,null)
        assertTrue(OwnerSessionStore.save(context,session))
        val chat=MemberChat("fixture-chat-638",listOf(MemberTurn("user","Korunan sohbet")))
        assertTrue(OwnerWorkspaceStore.saveChats(context,listOf(chat),chat.id))
        OwnerWorkspaceStore.saveConfig(context,JSONObject("""{"providers":[],"creative":[]}"""))
        assertTrue(OwnerWorkspaceStore.saveManagerAlias(context,""))
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try{
            assertNull("Idle owner should not show a task strip",find("çalışan/sırada",750))
            click("Ekle")
            assertNotNull(find("Sohbete ekle"));assertNotNull(find("Kamera"));assertNotNull(find("Fotoğraflar"));assertNotNull(find("Dosyalar"));assertNotNull(find("en fazla 20"));assertNull(find("Diğer araçlar",400));capture("sheet")
            val bounds=android.graphics.Rect();checkNotNull(find("Kamera")).getBoundsInScreen(bounds)
            assertTrue("Attachment sheet must be lower portion of display",bounds.top>context.resources.displayMetrics.heightPixels*.5)
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            click("Menüyü aç")
            assertNotNull(find("FK"));assertNotNull(find("Fatih KOÇ"));assertNotNull(find("Sohbet"));assertNotNull(find("Özelleştir"));capture("drawer")
            click("Özelleştir")
            assertNotNull(find("Yönetici adı"));val field=checkNotNull(all().lastOrNull{it.isEditable});assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"Yönetici Test")}))
            click("Kaydet")
            assertEquals("Yönetici Test",OwnerWorkspaceStore.managerAlias(context))
            click("Menüyü aç")
            assertNotNull(find("Özelleştir"))

            assertNull(find("GitHub çalışma alanı",750))
            assertNull(find("Görevler · Kimi yönetici",750))
            click("Ayarlar")
            assertNotNull("FK must open the settings page",find("Hesap değiştir"));assertNotNull(find("Fatih KOÇ"));assertNotNull(find("FK"));capture("settings")
            assertNotNull("Tasks row must move to bottom settings",scrollTo("Görevleri ve emirleri takip et"));assertNotNull(find("Görevler · Yönetici Test yönetici"))
            assertNotNull("GitHub row must move to bottom settings",scrollTo("Depolar ve dallar"))
            assertNotNull("Independent pairing must be visible",scrollTo("APEX Test cihazını eşleştir"))
            click("APEX Test cihazını eşleştir")
            assertNotNull(find("Kurulum isteği oluştur"))
            assertNotNull(find("İstek parmak izini kopyala"))
            click("Vazgeç")
            assertEquals(session.token,OwnerSessionStore.restore(context).session?.token)
            assertEquals("Korunan sohbet",OwnerWorkspaceStore.load(context).chats.single().turns.single().text)
            click("Menüyü aç")
            assertNotNull(find("Eklentiler"));val nodes=all()
            val customize=nodes.indexOfFirst{match(it,"Özelleştir")};val extensions=nodes.indexOfFirst{match(it,"Eklentiler")}
            val wake=nodes.indexOfFirst{match(it,"Hey APEX")}
            assertTrue(customize>=0&&extensions>customize&&(wake<0||extensions<wake))
            click("Eklentiler")
            assertNotNull(find("Katalog"));assertNotNull(find("GitHub"))
            assertNotNull(scrollTo("Google Drive"))
            assertEquals(session.token,OwnerSessionStore.restore(context).session?.token)

        }finally{inst.runOnMainSync{activity.finish()}}
    }
    @Test fun longAbsenceNewBlankAndOldHistoryDraftRemain(){
        OwnerWorkspaceStore.clear(context)
        val session=OwnerTestSession("apxownertest1."+"B".repeat(43),System.currentTimeMillis()+1800000,null)
        assertTrue(OwnerSessionStore.save(context,session))
        val chat=MemberChat("fixture-old-642",listOf(MemberTurn("user","Eski sohbet korunuyor")))
        val draft=MemberChat("fixture-draft-642")
        val queued=OwnerDispatchEntry(chat.id,OwnerIngressRequest("Korunan görev taslağı","text","auto",requestId="00000000-0000-4000-a000-000000000642"),status="retry",attempts=1,error="Beklemede",firstAttemptAt=System.currentTimeMillis())
        assertTrue(OwnerWorkspaceStore.saveChats(context,listOf(chat,draft),chat.id,listOf(queued)))
        assertTrue(OwnerWorkspaceStore.saveDrafts(context,mapOf(chat.id to "Eski taslak korunuyor",draft.id to "Ayrı taslak korunuyor")))
        OwnerWorkspaceStore.saveConfig(context,JSONObject("""{"providers":[],"creative":[],"manager":"Negan"}"""))
        val now=readOwnerClock(context)
        assertTrue(OwnerWorkspaceStore.markOwnerAway(context,chat.id,OwnerAwayStamp(now.wall-900100,0,if(now.boot>=0)now.boot+1 else -1)))
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try{
            assertNotNull("blank home composer after 15 minutes",find("Mesaj"));assertNotNull(find("Nasıl yardımcı olabilirim?",5000));assertNotNull(find("APEX Yapay Zekâ Üssü",5000))
            assertNull(find("Eski sohbet korunuyor",800));assertNull(find("Eski taslak korunuyor",800));assertTrue("no prior draft visible in composer",all().filter{it.isEditable}.all{it.text.isNullOrEmpty()||it.text.toString()=="Emret..."})
            capture("home")
            SystemClock.sleep(500);assertNotEquals("selected conversation must reset, not clear history",chat.id,OwnerWorkspaceStore.load(context).chatId)
            click("Menüyü aç")
            assertNotNull(find("Eski sohbet korunuyor"));assertNotNull(find("Taslak · Ayrı taslak korunuyor"))
            click("Eski sohbet korunuyor")
            assertNotNull(find("Eski sohbet korunuyor"));assertNotNull(find("Eski taslak korunuyor"))
            assertEquals("Ayrı taslak korunuyor",OwnerWorkspaceStore.load(context).drafts[draft.id]);assertEquals(queued.id,OwnerWorkspaceStore.load(context).dispatches.single().id);assertEquals("retry",OwnerWorkspaceStore.load(context).dispatches.single().status)
            assertEquals(session.token,OwnerSessionStore.restore(context).session?.token)
        }finally{inst.runOnMainSync{activity.finish()}}
    }
    @Test fun populatedChatChromeNeverOverlapsAtLargeFont(){
        OwnerWorkspaceStore.clear(context)
        val session=OwnerTestSession("apxownertest1."+"C".repeat(43),System.currentTimeMillis()+1800000,null)
        assertTrue(OwnerSessionStore.save(context,session))
        val turns=(0..18).map{n->MemberTurn(if(n%2==0)"user" else "assistant","Fixture mesaj $n: "+"Bu örnek sohbet uzun mesajları ve kenar boşluklarını doğrular. ".repeat(2))}+MemberTurn("assistant","SON BALON TAM GÖRÜNÜR")
        val chat=MemberChat("fixture-chrome-644",turns)
        assertTrue(OwnerWorkspaceStore.saveChats(context,listOf(chat),chat.id))
        OwnerWorkspaceStore.saveConfig(context,JSONObject("""{"providers":[],"creative":[]}"""))
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun bounds(label:String)=android.graphics.Rect().also{checkNotNull(find(label)).getBoundsInScreen(it)}
        try{
            val header=bounds("Sohbet üst çubuğu")
            val viewport=bounds("Sohbet mesajları")
            val composer=bounds("Sohbet yazma alanı")
            val menu=bounds("Menüyü aç")
            val ghost=bounds("Gizli sohbet")
            val tail=bounds("SON BALON TAM GÖRÜNÜR")
            assertTrue("header must finish before viewport starts",header.bottom<=viewport.top)
            assertTrue("viewport must finish before composer starts",viewport.bottom<=composer.top)
            assertTrue("real menu and privacy buttons aligned",kotlin.math.abs(menu.centerY()-ghost.centerY())<=context.resources.displayMetrics.density*2)
            assertTrue("last message fully above composer",tail.top>=viewport.top&&tail.bottom<=viewport.bottom)
            capture("populated-chat")
            // Real Android input, before opening the drawer. The scrollable chronological
            // list must move towards the oldest message; fallback accessibility backward.
            val x=viewport.centerX()
            val y1=viewport.top+viewport.height()/5
            val y2=viewport.bottom-viewport.height()/5
            repeat(20){
                if(find("Fixture mesaj 0:",250)!=null)return@repeat
                android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("input swipe $x $y1 $x $y2 450")).use{it.readBytes()}
                SystemClock.sleep(300)
                if(find("Fixture mesaj 0:",250)==null){
                    all().firstOrNull{node->node.isScrollable&&node.actionList.any{a->a.id==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD}}?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                    SystemClock.sleep(350)
                }
            }
            val first=bounds("Fixture mesaj 0:")
            assertTrue("oldest bubble can scroll clear of fixed header",first.top>=header.bottom)
            capture("oldest-chat")
            click("Menüyü aç");assertNotNull(find("Fatih KOÇ"));SystemClock.sleep(350);capture("drawer-populated")
            fun exactBounds(label:String)=android.graphics.Rect().also{rect->checkNotNull(all().firstOrNull{it.text?.toString()==label||it.contentDescription?.toString()==label}){"Exact footer node unavailable: "+label}.getBoundsInScreen(rect)}
            val name=exactBounds("Fatih KOÇ");val sohbet=exactBounds("Sohbet")
            assertTrue("footer full name is on one line",name.height()<=context.resources.displayMetrics.density*49)
            assertTrue("name and Sohbet baseline: $name / $sohbet",kotlin.math.abs(name.centerY()-sohbet.centerY())<=context.resources.displayMetrics.density*8)
            capture("drawer-populated")
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            SystemClock.sleep(750);assertNotNull(find("Sohbet mesajları"));assertNull(find("Özelleştir",600))
            assertEquals(session.token,OwnerSessionStore.restore(context).session?.token)
        }finally{inst.runOnMainSync{activity.finish()}}
    }

    @Test fun exactDrawerUsesRealEmptyStateAndCompactReferenceGeometry(){
        OwnerWorkspaceStore.clear(context)
        val session=OwnerTestSession("apxownertest1."+"D".repeat(43),System.currentTimeMillis()+1800000,null)
        assertTrue(OwnerSessionStore.save(context,session))
        OwnerWorkspaceStore.saveConfig(context,JSONObject("""{"providers":[],"creative":[]}"""))
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun exactBounds(label:String)=android.graphics.Rect().also{rect->
            checkNotNull(all().firstOrNull{it.text?.toString()==label||it.contentDescription?.toString()==label}){"Exact drawer element missing: "+label}.getBoundsInScreen(rect)
        }
        try{
            click("Menüyü aç")
            assertNotNull(find("Henüz kayıtlı sohbet yok."));assertNull(find("Korunan sohbet",600));assertNull(find("Eski sohbet korunuyor",600))
            assertNotNull(find("Fatih KOÇ"));assertNotNull(find("FK"));SystemClock.sleep(500)
            capture("drawer-empty")
            val order=listOf("Özelleştir","Eklentiler","Hey APEX","Yapay zekâ bağlantıları","Hesap ve güvenlik").map{exactBounds(it)}
            order.zipWithNext().forEach{(a,b)->assertTrue("Drawer rows in prescribed order",a.centerY()<b.centerY())}
            val name=exactBounds("Fatih KOÇ");val pill=exactBounds("Sohbet");val search=exactBounds("Sohbetlerde ara")
            val metrics=context.resources.displayMetrics
            assertTrue("Footer name and chat button must be on one baseline",kotlin.math.abs(name.centerY()-pill.centerY())<=metrics.density*8)
            assertTrue("Fatih KOÇ must remain on one line",name.height()<=metrics.density*42)
            // Android expands click accessibility bounds to at least 48dp. Preserve that safe target; actual visible oval is verified from real PNG pixels in CI.
            assertTrue("Compact search accessibility target: $search",search.width()<metrics.widthPixels*.17&&search.height()<=metrics.density*50)
            assertTrue("Compact five-row menu",order.last().bottom-order.first().top<metrics.heightPixels*.35)
            assertTrue("Footer in lower part of drawer",name.centerY()>metrics.heightPixels*.80)
            assertEquals(session.token,OwnerSessionStore.restore(context).session?.token)
        }finally{inst.runOnMainSync{activity.finish()}}
    }

}
