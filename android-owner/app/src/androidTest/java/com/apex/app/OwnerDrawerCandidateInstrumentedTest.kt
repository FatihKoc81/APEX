package com.apex.app

import android.content.Intent
import android.os.SystemClock
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual Test package and owner composable, synthetic owner session and offline fixture origin. */
@RunWith(AndroidJUnit4::class)
class OwnerDrawerCandidateInstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun find(label:String,exact:Boolean=false,timeout:Long=12000):AccessibilityNodeInfo?{
        val end=SystemClock.elapsedRealtime()+timeout
        do{nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull{node->listOfNotNull(node.text?.toString(),node.contentDescription?.toString()).any{if(exact)it==label else it.contains(label)}}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<end)
        return null
    }
    private fun click(label:String){var n=checkNotNull(find(label));repeat(8){if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=n.parent?:error("not clickable")};error("not clickable")}
    private fun screenshot(name:String){SystemClock.sleep(350);val shot=checkNotNull(inst.uiAutomation.takeScreenshot());java.io.File(context.filesDir,name+".png").outputStream().use{shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};shot.recycle()}
    @Test fun actualTestOwnerDrawerHasReferenceOrderAndSeparatePairingInSettings(){
        assertEquals("com.fatihkoc.apexassistant.test",context.packageName);assertTrue(BuildConfig.PAIRED_OWNER_TEST)
        assertEquals("fixture-binding.invalid",BuildConfig.PLAY_OWNER_BINDING_CANDIDATE_HOST)
        val api=checkNotNull(OwnerTestApi.create(context.packageName,"https://fixture-owner.invalid","fixture-owner.invalid",context))
        val key=OwnerDeviceProof.create()
        val session=OwnerTestSession("apxownertest1."+"F".repeat(43),System.currentTimeMillis()+1800000,"Fixture Owner","dev_"+"D".repeat(43),System.currentTimeMillis()+7200000,key.alias)
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try{
            inst.runOnMainSync{activity.setContent{ApexTheme{PlayMemberHome(activity,null,{error("unexpected logout")},{error("unexpected deletion")},owner=OwnerWorkspace(api,session,JSONObject("""{"providers":[],"creative":[],"manager":"Negan"}""")))}}}
            click("Menüyü aç")
            val menu=listOf("Ekibim","Özelleştir","Eklentiler","Hey APEX","Yapay zekâ bağlantıları","Hesap ve güvenlik")
            val positions=menu.map{label->val node=checkNotNull(find(label,true)){"Missing "+label};android.graphics.Rect().also{node.getBoundsInScreen(it)}.top}
            assertTrue("Expected exact owner row order: "+positions,positions.zipWithNext().all{(a,b)->a<b})
            assertNull(find("Veri kontrolleri",true,700));assertNull(find("Güncellemeleri denetle",true,700))
            screenshot("apex-owner-drawer-reference")
            click("Hesap ve güvenlik")
            assertNotNull("Owner settings did not open",find("Ayarlar hakkında",true))
            val until=SystemClock.elapsedRealtime()+12000
            var filled=false
            do{
                val field=nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull{it.isEditable&&it.isVisibleToUser&&it.isEnabled}
                if(field!=null){
                    field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    filled=field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"APEX Play")})
                    if(filled)break
                }
                SystemClock.sleep(200)
            }while(SystemClock.elapsedRealtime()<until)
            assertTrue("Could not fill actual settings search field",filled)
            val foundUntil=SystemClock.elapsedRealtime()+12000
            var result:AccessibilityNodeInfo?=null
            do{result=nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull{!it.isEditable&&it.text?.toString()=="APEX Play hesabını eşleştir"};if(result!=null)break;SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<foundUntil)
            var row=checkNotNull(result){"Eşleştirme ayar satırı yok"}
            var clicked=false;repeat(8){if(!clicked){if(row.performAction(AccessibilityNodeInfo.ACTION_CLICK))clicked=true else row=row.parent?:error("Pairing row not clickable")}};assertTrue(clicked)
            assertNotNull(find("Sadece kendi Play ekranındaki kodu"))
            screenshot("apex-owner-pairing-entry")
        }finally{inst.runOnMainSync{activity.finish()};OwnerDeviceProof.clear(key.alias)}
    }
}
