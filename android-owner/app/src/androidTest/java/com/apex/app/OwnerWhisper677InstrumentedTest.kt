package com.apex.app
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class OwnerWhisper677InstrumentedTest {
 private val inst=InstrumentationRegistry.getInstrumentation()
 private val context=inst.targetContext
 private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
 private fun waitFor(text:String,timeout:Long=15000):Boolean{val end=SystemClock.elapsedRealtime()+timeout;do{if(nodes(inst.uiAutomation.rootInActiveWindow).any{it.text?.toString()?.contains(text)==true})return true;SystemClock.sleep(100)}while(SystemClock.elapsedRealtime()<end);return false}
 private fun runState(ready:Boolean){
  val a=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
  val api=checkNotNull(OwnerTestApi.create(context.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,context));val session=OwnerTestSession("apxownertest1."+"Z".repeat(43),System.currentTimeMillis()+1800000)
  try{inst.runOnMainSync{a.setContent{ApexTheme{OwnerWhisperVoice677Dialog(a,api,session,false,{},fixtureStatus={JSONObject().put("available",ready).put("state",if(ready)"ready"else"quota_exhausted").put("model",WHISPER_677_MODEL)}){error("mic must not start without touch")}}}}
   assertTrue(waitFor(if(ready)"Whisper ücretsiz yolu hazır"else"Whisper doğrulanmadı"));assertTrue(waitFor("Konuş"));assertFalse(waitFor("Mikrofon izni verilmedi",500));assertFalse(waitFor("Gemini Live · Ücretsiz",500))
  }finally{inst.runOnMainSync{a.finish()}}
 }
 @Test fun actualNativeVoiceDialogOnlyDisplaysReadyAfterVerifiedStatusAndNoMicAutoStart(){runState(true);runState(false)}
}
