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

/** Actual offline home, synthetic profile and disposable local chats; no real provider requests. */
@RunWith(AndroidJUnit4::class)
class OwnerWelcome659InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun labels()=all().flatMap{listOfNotNull(it.text?.toString(),it.contentDescription?.toString())}
    private fun find(s:String,timeout:Long=20000,exact:Boolean=false):AccessibilityNodeInfo?{
        val stop=SystemClock.elapsedRealtime()+timeout
        do{all().firstOrNull{n->listOfNotNull(n.text?.toString(),n.contentDescription?.toString()).any{if(exact)it==s else it.contains(s)}}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<stop)
        return null
    }
    private fun click(s:String,exact:Boolean=false){
        val stop=SystemClock.elapsedRealtime()+20000
        do{var n=find(s,1000,exact);repeat(8){val x=n?:return@repeat;if(x.isEnabled&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=x.parent};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<stop)
        error("Not clickable: "+s+" "+labels().take(25))
    }
    private fun shell(cmd:String){inst.uiAutomation.executeShellCommand(cmd).use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()}}
    private fun shot(s:String){inst.uiAutomation.takeScreenshot()?.let{b->java.io.File(c.filesDir,"apex661-"+s+".png").outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
    private fun session(name:String?) {
        OwnerWorkspaceStore.clear(c)
        val s=OwnerTestSession("apxownertest1."+"W".repeat(43),System.currentTimeMillis()+1800000,name)
        assertTrue(OwnerRoutingMarkerStore.save(c,"a".repeat(64)));assertTrue(OwnerSessionStore.save(c,s));OwnerMediaStore650.clear(c,s)
        OwnerWorkspaceStore.saveConfig(c,JSONObject("""{"providers":[],"creative":[],"manager":"Negan"}"""))
    }
    private fun launch()=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
    private fun close(a:MainActivity){inst.runOnMainSync{a.finish()};SystemClock.sleep(500)}
    private fun welcome(expected:String,shotName:String){
        assertNotNull("Actual full welcome must render",find(expected,20000,true))
        assertNotNull("Original APEX mark remains visible",find("APEX Yapay Zekâ Üssü",10000,true))
        assertNotNull("Existing composer remains visible",find("Mesaj",10000))
        assertFalse("No terminal period next to name",labels().any{it.contains("ÖRNEK.\nNasıl")||it.contains("KOÇ.\nNasıl")})
        shot(shotName)
    }
    private fun newChat(){
        click("Menüyü aç",true);click("Sohbet",true)
    }
    private fun send(text:String){
        val field=checkNotNull(find("Mesaj",20000,true))
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text)}))
        click("Gönder",true)
        // The same text can briefly still be in the composer. Wait for the actual persisted local turn.
        stored{it.chats.any{row->row.turns.any{turn->turn.role=="user"&&turn.text==text}}}
        val until=SystemClock.elapsedRealtime()+10000
        while(SystemClock.elapsedRealtime()<until&&(find("Nasıl yardımcı olabilirim?",200)!=null||find("APEX Yapay Zekâ Üssü",200,true)!=null))SystemClock.sleep(150)
        assertNotNull("Actual first submitted local user bubble",find(text,10000,true))
        assertNull("Welcome must disappear after first message",find("Nasıl yardımcı olabilirim?",500))
        assertNull(find("APEX Yapay Zekâ Üssü",500,true))
    }
    private fun stored(predicate:(OwnerWorkspaceSnapshot)->Boolean):OwnerWorkspaceSnapshot{
        val stop=SystemClock.elapsedRealtime()+15000
        do{val r=OwnerWorkspaceStore.load(c);if(predicate(r))return r;SystemClock.sleep(200)}while(SystemClock.elapsedRealtime()<stop)
        error("Local chat history missing from encrypted store")
    }
    @Test fun repeatedNewChatSameWelcomeProfileNoPeriodAndHistoryRetained(){
        assertEquals(671,BuildConfig.VERSION_CODE);assertEquals("com.fatihkoc.apexassistant.test",c.packageName);assertTrue(BuildConfig.PAIRED_OWNER_TEST)
        shell("input keyevent KEYCODE_WAKEUP");shell("wm dismiss-keyguard");shell("input keyevent 82")
        session("Deniz Örnek.")
        val original=MemberChat("fixture-welcome-659-old",listOf(MemberTurn("user","Eski korunan konuşma"),MemberTurn("assistant","Önceki yanıt")))
        val draft=MemberChat("fixture-welcome-659-draft")
        assertTrue(OwnerWorkspaceStore.saveChats(c,listOf(original,draft),original.id))
        assertTrue(OwnerWorkspaceStore.saveDrafts(c,mapOf(draft.id to "Önceki kayıtlı taslak")))
        var a=launch()
        try{
            assertNotNull(find("Eski korunan konuşma"));assertNull(find("Nasıl yardımcı olabilirim?",1000))
            newChat();welcome("Deniz ÖRNEK\nNasıl yardımcı olabilirim?","new-first")
            send("Birinci yeni mesaj")
            val first=stored{it.chats.any{row->row.turns.any{t->t.text=="Birinci yeni mesaj"}}}
            assertTrue(first.chats.any{it.id==original.id&&it.turns==original.turns})
            newChat();welcome("Deniz ÖRNEK\nNasıl yardımcı olabilirim?","new-second")
            send("İkinci yeni mesaj");shot("after-send")
            val second=stored{it.chats.any{row->row.turns.any{t->t.text=="İkinci yeni mesaj"}}}
            assertTrue(second.chats.any{it.id==original.id&&it.turns==original.turns})
            assertTrue(second.chats.any{it.turns.any{t->t.text=="Birinci yeni mesaj"}})
            assertEquals("Önceki kayıtlı taslak",second.drafts[draft.id])
            click("Menüyü aç",true);click("Taslak · Önceki kayıtlı taslak",true)
            assertNull("Selecting a prior unsent draft should not replace it with a welcome",find("Nasıl yardımcı olabilirim?",1000))
            assertNotNull(find("Önceki kayıtlı taslak"))
            click("Menüyü aç",true);click("Eski korunan konuşma",true)
            assertNotNull(find("Önceki yanıt"));assertNull(find("Nasıl yardımcı olabilirim?",1000));shot("history")
            close(a);a=launch()
            assertNotNull(find("Önceki yanıt"));newChat();welcome("Deniz ÖRNEK\nNasıl yardımcı olabilirim?","restart-new")
            val restored=OwnerWorkspaceStore.load(c)
            assertTrue(restored.chats.any{it.id==original.id&&it.turns==original.turns})
            assertTrue(restored.chats.any{it.turns.any{t->t.text=="Birinci yeni mesaj"}})
            assertTrue(restored.chats.any{it.turns.any{t->t.text=="İkinci yeni mesaj"}})
        }finally{runCatching{close(a)};OwnerWorkspaceStore.clear(c)}
    }
    @Test fun initialEmptyChatUsesActualProfileAndNoPeriod(){
        session("Fatih KOÇ.")
        val a=launch()
        try{welcome("Fatih KOÇ\nNasıl yardımcı olabilirim?","initial-profile")
            assertNull(find("Fatih KOÇ.\nNasıl yardımcı olabilirim?",500,true))
        }finally{close(a);OwnerWorkspaceStore.clear(c)}
    }
    @Test fun restoredPairedOwnerWithoutRawNameUsesSameVerifiedDrawerProfileAndKeepsOldHistory(){
        // Mirrors the real paired login return shape: renewable device, no raw displayName.
        OwnerWorkspaceStore.clear(c)
        val proof=OwnerDeviceProof.create()
        val now=System.currentTimeMillis()
        val paired=OwnerTestSession("apxownertest1."+"P".repeat(43),now+1800000,null,"dev_"+"D".repeat(43),now+86400000,proof.alias)
        try{
            assertTrue(OwnerRoutingMarkerStore.save(c,"a".repeat(64)));assertTrue(OwnerSessionStore.save(c,paired));OwnerMediaStore650.clear(c,paired)
            val restored=checkNotNull(OwnerSessionStore.restore(c).session)
            assertNull("Real paired owner may have no raw profile name",restored.displayName)
            assertEquals(paired.deviceId,restored.deviceId);assertTrue(restored.renewable());assertTrue(OwnerDeviceProof.exists(proof.alias))
            val existing=MemberChat("fixture-paired-661-old",listOf(MemberTurn("user","Eski eşleşmiş cihaz sohbeti"),MemberTurn("assistant","Saklanan yanıt")))
            assertTrue(OwnerWorkspaceStore.saveChats(c,listOf(existing),existing.id))
            assertTrue(OwnerWorkspaceStore.saveChatMeta659(c,existing.id,OwnerChatMeta659("Önceki özel başlık",true)))
            OwnerWorkspaceStore.saveConfig(c,JSONObject("""{"providers":[],"creative":[],"manager":"Negan"}"""))
            val expected=checkNotNull(formatProfileDisplayName(ownerDisplayName(restored.displayName,true)))
            val expectedWelcome=apexWelcomeText659(expected)
            assertTrue("Verified drawer profile resolves a name rather than an email",expected.isNotBlank()&&!expected.contains("@"))
            var a=launch()
            try{
                assertNotNull(find("Saklanan yanıt"))
                click("Menüyü aç",true);assertNotNull("Actual drawer profile must be present",find(expected,10000,true))
                assertNotNull(find("Önceki özel başlık",5000,true));shot("paired-drawer")
                click("Sohbet",true);welcome(expectedWelcome,"paired-first")
                newChat();welcome(expectedWelcome,"paired-repeat")
                assertTrue(OwnerWorkspaceStore.load(c).chats.any{it.id==existing.id&&it.turns==existing.turns})
                assertEquals(OwnerChatMeta659("Önceki özel başlık",true),OwnerWorkspaceStore.load(c).chatMetadata[existing.id])
                close(a);a=launch()
                click("Menüyü aç",true);assertNotNull(find(expected,10000,true));click("Sohbet",true)
                welcome(expectedWelcome,"paired-after-restart")
                assertTrue(OwnerWorkspaceStore.load(c).chats.any{it.id==existing.id})
            }finally{runCatching{close(a)}}
        }finally{OwnerWorkspaceStore.clear(c);OwnerSessionStore.clear(c);OwnerDeviceProof.clear(proof.alias)}
    }

    @Test fun teamOrderStaysOnThePhoneWithoutAServer(){
        session("Deniz Örnek")
        val a=launch()
        try{
            click("Model seç",true);click("Ekibe iş ver",true)
            assertNotNull(find("İşi yaz ve gönder",10000))
            val field=checkNotNull(find("Mesaj",10000,true))
            val draft="Uzman akışı kontrollü test"
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,draft)}))
            click("Gönder",true)
            assertNotNull(find("Yeniden dene",20000))
            assertNotNull(find(draft,5000));assertNull(find("ekip başladı",750))
            val snapshot=OwnerWorkspaceStore.load(c)
            assertTrue(snapshot.chats.any{row->row.turns.any{turn->turn.text==draft&&turn.role=="user"}});assertFalse(snapshot.chats.any{row->row.turns.any{turn->turn.text.contains("ekip başladı")}})
        }finally{runCatching{close(a)};OwnerWorkspaceStore.clear(c)}
    }
}