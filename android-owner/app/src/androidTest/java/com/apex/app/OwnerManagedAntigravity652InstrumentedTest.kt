package com.apex.app

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/** Native secure setup only, entirely synthetic account/key, no network or real credential. */
@RunWith(AndroidJUnit4::class)
class OwnerManagedAntigravity652InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun find(f:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo{val until=SystemClock.elapsedRealtime()+30000;while(SystemClock.elapsedRealtime()<until){all().firstOrNull(f)?.let{return it};SystemClock.sleep(150)};error("missing native node")}
    @Test fun secureSetupMasksTransientKeyAndRequiresExplicitConsent(){
        assertEquals(652,BuildConfig.VERSION_CODE);assertTrue(BuildConfig.PAIRED_OWNER_TEST)
        val captured=AtomicReference<JSONObject?>();val submitted=AtomicReference<Boolean>(false)
        val s=OwnerTestSession("apxownertest1."+"A".repeat(43),System.currentTimeMillis()+1800000,null)
        val api=checkNotNull(OwnerTestApi.create(context.packageName,"https://apex-owner-test-isolated.fatihkoc7.workers.dev","apex-owner-test-isolated.fatihkoc7.workers.dev",context))
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val fake="synthetic_fixture_key_1234567890123456789"
        try{
            inst.runOnMainSync{activity.setContent{Surface{OwnerManagedAntigravitySetup(api,s,onClose={},request={method,path,body->
                if(method=="GET")JSONObject().put("provider",MANAGED_AG_ID).put("state","needs_key").put("setupAvailable",true)
                else{assertEquals("$MANAGED_AG_ROOT/setup",path);captured.set(JSONObject(body!!.toString()));submitted.set(true);JSONObject().put("provider",MANAGED_AG_ID).put("state","pending_verification")}
            })}}}
            val input=find{it.isEditable&&it.isEnabled};inst.runOnMainSync{assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0)}
            assertTrue(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,fake)}))
            SystemClock.sleep(400);assertFalse(all().any{it.text?.toString()?.contains(fake)==true});assertFalse(submitted.get())
            val checkboxes=all().filter{it.isCheckable&&it.isEnabled};assertTrue(checkboxes.size>=2)
            for(n in checkboxes.take(2))assertTrue(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val button=find{(it.text?.toString()=="Güvenli bağlantıyı kaydet"||it.contentDescription?.toString()=="Güvenli bağlantıyı kaydet")&&it.isEnabled};var n:AccessibilityNodeInfo?=button;var clicked=false;repeat(6){if(!clicked){clicked=n?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true;n=n?.parent}};assertTrue(clicked)
            val until=SystemClock.elapsedRealtime()+10000;while(!submitted.get()&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(100);assertTrue(submitted.get());val b=captured.get()!!;assertEquals(fake,b.getString("key"));assertTrue(b.getBoolean("approved"));assertTrue(b.getBoolean("acknowledgeGoogleData"));assertEquals(MANAGED_AG_PROJECT,b.getString("projectId"));assertFalse(all().any{it.text?.toString()?.contains(fake)==true})
        }finally{captured.set(null);inst.runOnMainSync{activity.finish()}}
    }
}
