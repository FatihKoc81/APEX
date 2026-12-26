package com.apex.app

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.view.MotionEvent
import android.graphics.Rect
import android.view.WindowInsets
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
    private fun clickText(label:String){
        val until=SystemClock.elapsedRealtime()+30000
        while(SystemClock.elapsedRealtime()<until){
            val match=all().firstOrNull{it.isVisibleToUser&&it.isEnabled&&(it.text?.toString()==label||it.contentDescription?.toString()?.split(", ")?.contains(label)==true)}
            var n:AccessibilityNodeInfo?=match
            repeat(8){val x=n;if(x!=null&&x.isVisibleToUser&&x.isEnabled&&x.isClickable&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=x?.parent}
            if(match!=null){val b=Rect();match.getBoundsInScreen(b);if(b.width()>4&&b.height()>4){val now=SystemClock.uptimeMillis();val down=MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,b.exactCenterX(),b.exactCenterY(),0);val up=MotionEvent.obtain(now,now+80,MotionEvent.ACTION_UP,b.exactCenterX(),b.exactCenterY(),0);val a=inst.uiAutomation.injectInputEvent(down,true);val z=inst.uiAutomation.injectInputEvent(up,true);down.recycle();up.recycle();if(a&&z)return}}
            all().firstOrNull{it.isScrollable}?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            SystemClock.sleep(250)
        }
        error("Enabled visible save button could not be activated")
    }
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
            inst.runOnMainSync{activity.window.decorView.windowInsetsController?.hide(WindowInsets.Type.ime())};SystemClock.sleep(500);clickText("Güvenli bağlantıyı kaydet")
            val until=SystemClock.elapsedRealtime()+10000;while(!submitted.get()&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(100);assertTrue(submitted.get());val b=captured.get()!!;assertEquals(fake,b.getString("key"));assertTrue(b.getBoolean("approved"));assertTrue(b.getBoolean("acknowledgeGoogleData"));assertEquals(MANAGED_AG_PROJECT,b.getString("projectId"));assertFalse(all().any{it.text?.toString()?.contains(fake)==true})
        }finally{captured.set(null);inst.runOnMainSync{activity.finish()}}
    }
    @Test fun directGoogleMediaShowsOneTimePermissionAndExplicitSend(){
        val a=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val route=MediaRoute650("gemini-3.8-flash","google-ai-studio-direct","Google AI Studio",false)
        val captured=AtomicReference<MediaRoute650?>();val part=MediaPart650("text/plain",android.util.Base64.encodeToString("Fixture".toByteArray(),android.util.Base64.NO_WRAP),"Fixture",7);val rec=MediaRecord650("fixture-chat-652",listOf(part))
        try{
            inst.runOnMainSync{a.setContent{Surface{OwnerMediaRouteDialog650(MediaReadiness650(true,true,listOf(route),"ready",false,true),false,rec,{}, {captured.set(it)}, {})}}}
            find{it.text?.toString()?.contains("Google Gemini 3.8 Flash")==true};assertNull(captured.get());assertFalse(all().any{it.text?.toString()?.contains("OpenRouter")==true});clickText("Google medya iznini ver ve gönder");val end=SystemClock.elapsedRealtime()+5000;while(captured.get()==null&&SystemClock.elapsedRealtime()<end)SystemClock.sleep(100);assertEquals(route,captured.get())
            captured.set(null);inst.runOnMainSync{a.setContent{Surface{OwnerMediaRouteDialog650(MediaReadiness650(true,true,listOf(route),"ready",true,true),false,rec,{}, {captured.set(it)}, {})}}}
            find{it.text?.toString()=="Google Gemini ile gönder"||it.contentDescription?.toString()=="Google Gemini ile gönder"};assertNull(captured.get());assertFalse(all().any{it.text?.toString()?.contains("Google medya iznini ver")==true})
            clickText("Google Gemini ile gönder");val end2=SystemClock.elapsedRealtime()+5000;while(captured.get()==null&&SystemClock.elapsedRealtime()<end2)SystemClock.sleep(100);assertEquals(route,captured.get())
        }finally{inst.runOnMainSync{a.finish()}}
    }
}
