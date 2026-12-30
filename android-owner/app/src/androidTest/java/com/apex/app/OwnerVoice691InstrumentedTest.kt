package com.apex.app

import android.Manifest
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Offline synthetic UI tests: no actual account, audio upload, model inference or money. */
@RunWith(AndroidJUnit4::class)
class OwnerVoice691InstrumentedTest {
 private val inst=InstrumentationRegistry.getInstrumentation()
 private val context=inst.targetContext
 private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
 private fun label(n:AccessibilityNodeInfo)=(n.text?:n.contentDescription)?.toString().orEmpty()
 private fun find(text:String,timeout:Long=10000,exact:Boolean=false):AccessibilityNodeInfo?{
  val end=SystemClock.elapsedRealtime()+timeout
  do{nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull{if(exact)label(it)==text else label(it).contains(text)}?.let{return it};SystemClock.sleep(100)}while(SystemClock.elapsedRealtime()<end)
  return null
 }
 private fun click(text:String,exact:Boolean=true){
  var n=checkNotNull(find(text,10000,exact)){"Missing "+text+" : "+nodes(inst.uiAutomation.rootInActiveWindow).map(::label)}
  repeat(8){if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=n.parent?:error("Not clickable "+text)}
  error("Not clickable "+text)
 }
 private fun api()=checkNotNull(OwnerTestApi.create(context.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,context))
 private fun session()=OwnerTestSession("apxownertest1."+"U".repeat(43),System.currentTimeMillis()+1800000)
 private fun launch()=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
 private fun grant(){inst.uiAutomation.grantRuntimePermission(context.packageName,Manifest.permission.RECORD_AUDIO)}
 @Test fun delayedStatusNeverBlocksLocalMicAndCannotUploadTheInFlightTurn(){
  grant();val a=launch();val route=api();val owner=session();val remote=CompletableDeferred<JSONObject>();val pcmGate=CompletableDeferred<ByteArray?>();val captured=AtomicBoolean(false);val wantsLocal=AtomicInteger(0);val replies=AtomicInteger(0);val cloudCalls=AtomicInteger(0)
  try{
   inst.runOnMainSync{a.setContent{ApexTheme{OwnerWhisperVoice677Dialog(a,route,owner,false,{},fixtureStatus={remote.await()},fixtureCapture={captured.set(true);pcmGate.await()},fixtureTranscribe={wantsLocal.incrementAndGet();"deneme gerçek metin"},fixtureWhisper={cloudCalls.incrementAndGet();error("late status must not authorize active audio")}){turns->
      assertEquals("deneme gerçek metin",turns.last().text);replies.incrementAndGet();throw OwnerHttpError(503,"free_provider_unavailable")
   }}}}
   assertNotNull("local action immediately available",find("Konuş",3000,true));assertFalse("no microphone before explicit touch",captured.get());click("Konuş")
   assertNotNull(find("1 saniye sessizlikte",3000));val capEnd=SystemClock.elapsedRealtime()+2000;while(!captured.get()&&SystemClock.elapsedRealtime()<capEnd)SystemClock.sleep(50);assertTrue(captured.get())
   remote.complete(JSONObject().put("available",true).put("state","ready").put("model",WHISPER_677_MODEL));SystemClock.sleep(350)
   assertNotNull("ongoing local mode remains local despite late true server status",find("Cihazda Türkçe · Ücretsiz",1500))
   pcmGate.complete(ByteArray(6400){if(it%2==0)100.toByte()else 5.toByte()})
   assertNotNull(find("Ücretsiz model şu anda kullanılamıyor",6000));assertEquals(1,wantsLocal.get());assertEquals(1,replies.get());assertEquals(0,cloudCalls.get())
   assertNotNull(find("deneme gerçek metin",2000));assertNotNull(find("Konuş",2000,true))
  }finally{remote.cancel();pcmGate.cancel();inst.runOnMainSync{a.finish()}}
 }
 @Test fun slowGeminiStatusHandsOffWithinBoundedTimeWithoutStartingMic(){
  val a=launch();val route=api();val owner=session();val switched=AtomicBoolean(false);val auto=AtomicBoolean(true);val commands=AtomicInteger(0)
  try{
   inst.runOnMainSync{a.setContent{ApexTheme{Realtime621Dialog(a,route,owner,{}, {value->auto.set(value);switched.set(true)},fixtureStatus={delay(60000);JSONObject()}){commands.incrementAndGet()}}}}
   assertNotNull(find("Ücretsiz Android sesli sohbet",2200,true))
   val end=SystemClock.elapsedRealtime()+6500;while(!switched.get()&&SystemClock.elapsedRealtime()<end)SystemClock.sleep(100)
   assertTrue("local fallback deadline",switched.get());assertFalse("voice fallback must never automatically start microphone",auto.get());assertEquals(0,commands.get())
  }finally{inst.runOnMainSync{a.finish()}}
 }
 @Test fun explicitLocalTurnReachesActualAudioRecordAndCanBeClosedOffline(){
  grant();val a=launch();val route=api();val owner=session();val calls=AtomicInteger(0);val closed=AtomicBoolean(false)
  try{
   inst.runOnMainSync{a.setContent{ApexTheme{OwnerWhisperVoice677Dialog(a,route,owner,false,{closed.set(true)},fixtureStatus={JSONObject().put("available",false)}){calls.incrementAndGet();error("no external calls on silence")}}}}
   assertNotNull(find("Konuş",3000,true));click("Konuş")
   assertNotNull("start enters hardware capture phase or explicit device failure",find("1 saniye sessizlikte",1800)?:find("Mikrofon başlatılamadı",1800))
   click("Sesli oturumu kapat")
   val closeEnd=SystemClock.elapsedRealtime()+2000;while(!closed.get()&&SystemClock.elapsedRealtime()<closeEnd)SystemClock.sleep(50);assertTrue(closed.get());assertEquals(0,calls.get())
  }finally{inst.runOnMainSync{a.finish()}}
 }
}
