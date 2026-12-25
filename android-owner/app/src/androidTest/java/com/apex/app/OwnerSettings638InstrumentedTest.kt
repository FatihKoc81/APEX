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

/** Offline synthetic old-session fixture; no real account, token, network or source writes. */
@RunWith(AndroidJUnit4::class)
class OwnerSettings638InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private fun nodes(node:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> =
        if(node==null)emptyList() else listOf(node)+(0 until node.childCount).flatMap{nodes(node.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun match(node:AccessibilityNodeInfo,label:String)=node.text?.toString()?.contains(label)==true||node.contentDescription?.toString()?.contains(label)==true
    private fun find(label:String,timeout:Long=15000):AccessibilityNodeInfo?{
        val end=SystemClock.elapsedRealtime()+timeout
        do{all().firstOrNull{match(it,label)}?.let{return it};SystemClock.sleep(250)}while(SystemClock.elapsedRealtime()<end)
        return null
    }
    private fun click(label:String){var n=checkNotNull(find(label)){"UI not found: "+label}
        repeat(6){if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=n.parent?:error("Not clickable: "+label)}
        error("Not clickable: "+label)
    }
    private fun search(text:String){
        val end=SystemClock.elapsedRealtime()+10000
        var n:AccessibilityNodeInfo?=null
        do{n=all().firstOrNull{it.isEditable};if(n!=null)break;SystemClock.sleep(200)}while(SystemClock.elapsedRealtime()<end)
        assertTrue(checkNotNull(n).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text)}))
    }
    @Test fun restoredOwnerWorkspaceMovesDrawerItemsAndOpensPairingWithoutLogout(){
        assertEquals("com.fatihkoc.apexassistant.test",context.packageName)
        assertTrue(BuildConfig.PAIRED_OWNER_TEST)
        val session=OwnerTestSession("apxownertest1."+"A".repeat(43),System.currentTimeMillis()+1800000,"Fatih Fixture")
        assertTrue(OwnerSessionStore.save(context,session))
        val chat=MemberChat("fixture-chat-638",listOf(MemberTurn("user","Korunan sohbet")))
        assertTrue(OwnerWorkspaceStore.saveChats(context,listOf(chat),chat.id))
        OwnerWorkspaceStore.saveConfig(context,JSONObject("""{"providers":[],"creative":[]}"""))
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try{
            click("Menüyü aç")
            assertNotNull(find("Özelleştir"))
            assertNull(find("GitHub çalışma alanı",750))
            assertNull(find("Görevler · Kimi yönetici",750))
            click("Ayarlar")
            assertNotNull(find("Ayarlar"))
            search("GitHub çalışma alanı");assertNotNull(find("Depolar ve dallar"))
            search("Görevler");assertNotNull(find("Görevleri ve emirleri takip et"))
            search("APEX Test cihazını eşleştir");assertNotNull(find("Negan Test · mevcut verileri silmeden eşleştir"))
            click("APEX Test cihazını eşleştir")
            assertNotNull(find("Kurulum isteği oluştur"))
            assertNotNull(find("İstek parmak izini kopyala"))
            click("Vazgeç")
            assertEquals(session.token,OwnerSessionStore.restore(context).session?.token)
            assertEquals("Korunan sohbet",OwnerWorkspaceStore.load(context).chats.single().turns.single().text)
        }finally{inst.runOnMainSync{activity.finish()}}
    }
}
