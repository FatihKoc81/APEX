package com.apex.app

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real native composer, offline, encrypted legacy migration. No actual providers or paid requests. */
@RunWith(AndroidJUnit4::class)
class OwnerQueue680InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun find(label:String):AccessibilityNodeInfo?{
        val until=SystemClock.elapsedRealtime()+15000
        do{nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull{it.contentDescription?.toString()==label||it.text?.toString()==label}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<until)
        return null
    }
    private fun click(label:String){
        var n=find(label)
        repeat(8){val x=n?:return@repeat;if(x.isEnabled&&x.isClickable&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK)){SystemClock.sleep(400);return};n=x.parent}
        error("Not clickable: "+label)
    }
    private fun sendSelam(){
        click("Mesaj")
        val n=checkNotNull(find("Mesaj"))
        val args=Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"Selam")}
        if(!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)){
            inst.uiAutomation.executeShellCommand("input text Selam").use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()}
        }
        click("Gönder")
    }
    private fun awaitTurns(chatId:String,count:Int):List<MemberTurn>{
        val until=SystemClock.elapsedRealtime()+20000
        do{val t=OwnerWorkspaceStore.load(c).chats.firstOrNull{it.id==chatId}?.turns.orEmpty();if(t.count{it.role=="user"}==count)return t;SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<until)
        error("Persisted user messages did not reach "+count)
    }
    @Test fun legacyEightFailuresDoNotBlockTwoIdenticalNativeSends(){
        assertEquals(683,BuildConfig.VERSION_CODE)
        OwnerWorkspaceStore.clear(c)
        val s=OwnerTestSession("apxownertest1."+"Q".repeat(43),System.currentTimeMillis()+1800000,"Fatih KOÇ")
        assertTrue(OwnerRoutingMarkerStore.save(c,"a".repeat(64)));assertTrue(OwnerSessionStore.save(c,s))
        OwnerWorkspaceStore.saveConfig(c,JSONObject("""{"manager":"Negan","creative":[],"providers":[{"id":"cf_gemma","model":"Gemma 4","free":true,"configured":true},{"id":"cf_gptoss","model":"GPT-OSS 120B","free":true,"configured":true}]}"""))
        val chatId="legacy-queue-test"
        val old=(0..7).map{i->OwnerDispatchEntry(chatId,OwnerIngressRequest("Selam","text","cf_gptoss"),"retry",1,error=if(i%2==0)"Bu istek daha önce işlendi. Sohbeti veya görev listesini kontrol et." else "Model şu anda kullanılamıyor. Başka hazır model seç.")}
        val turns=old.fold(emptyList<MemberTurn>()){t,e->ownerDispatchAppend(t,e)}
        assertTrue(OwnerWorkspaceStore.saveChats(c,listOf(MemberChat(chatId,turns)),chatId,old))
        val a=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try{
            assertNotNull(find("Mesaj"))
            val initial=awaitTurns(chatId,8)
            assertTrue(initial.all{it.deliveryNote!=null})
            assertTrue(OwnerWorkspaceStore.load(c).dispatches.isEmpty())
            sendSelam();awaitTurns(chatId,9)
            sendSelam();val both=awaitTurns(chatId,10)
            assertEquals(10,both.mapNotNull{it.requestId}.distinct().size)
            assertEquals(listOf("Selam","Selam"),both.takeLast(2).map{it.text})
            assertTrue(both.take(8).all{it.deliveryNote!=null})
            assertFalse(both.any{it.role=="assistant"})
        }finally{inst.runOnMainSync{a.finish()};SystemClock.sleep(500);OwnerWorkspaceStore.clear(c)}
    }
}
