package com.apex.app

import android.Manifest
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

/** Only disposable synthetic owner identity; no real backend calls, owner audio or paid service. */
@RunWith(AndroidJUnit4::class)
class OwnerVoice648InstrumentedTest {
 private val inst=InstrumentationRegistry.getInstrumentation()
 private val context=inst.targetContext
 private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
 private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
 private fun label(n:AccessibilityNodeInfo)= (n.text?:n.contentDescription)?.toString().orEmpty()
 private fun find(s:String,timeout:Long=10000,exact:Boolean=false):AccessibilityNodeInfo? {
   val end=SystemClock.elapsedRealtime()+timeout
   do{all().firstOrNull{if(exact)label(it)==s else label(it).contains(s)}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<end)
   return null
 }
 private fun click(s:String,exact:Boolean=false){
   var n=checkNotNull(find(s,12000,exact)){"missing "+s+" "+all().map(::label).filter{it.isNotBlank()}.take(30)}
   repeat(7){if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=n.parent?:error("not clickable "+s)}
   error("not clickable "+s)
 }
 private fun scrollTo(s:String):Boolean{
   if(find(s,4000)!=null)return true
   for(action in listOf(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
     repeat(10){
       val list=all().firstOrNull{it.isScrollable&&it.actionList.any{a->a.id==action}}
       list?.performAction(action);SystemClock.sleep(350)
       if(find(s,400)!=null)return true
     }
   }
   shot("missing-"+s.replace(Regex("[^a-zA-Z0-9]"),"").take(25))
   android.util.Log.e("Apex648Fixture","Missing "+s+" nodes "+all().map(::label).filter{it.isNotBlank()}.take(35))
   return false
 }
 private fun shot(s:String){inst.uiAutomation.takeScreenshot()?.let{b->java.io.File(context.filesDir,"apex648-$s.png").outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
 private fun fixture():OwnerTestSession{
    assertEquals("com.fatihkoc.apexassistant.test",context.packageName);assertEquals(648,BuildConfig.VERSION_CODE)
    val session=OwnerTestSession("apxownertest1."+"F".repeat(43),System.currentTimeMillis()+1800000,null)
    OwnerWorkspaceStore.clear(context);assertTrue(OwnerRoutingMarkerStore.save(context,"a".repeat(64)));assertTrue(OwnerSessionStore.save(context,session))
    OwnerWorkspaceStore.saveConfig(context,JSONObject("""{"providers":[],"creative":[]}"""))
    OwnerVoiceConsent648.revokeDictation(context,session)
    OwnerVoiceSampleStore648.remove(context,session)
    return session
 }
 private fun tone()=PcmVoice648(ByteArray(16000*2*5){i->
    val a=(kotlin.math.sin((i/2)*2.0*Math.PI*440.0/16000)*1200).toInt();if(i%2==0)a.toByte()else(a shr 8).toByte()
 },16000,1)
 @Test fun ownerDictationConsentOnceAndCancellationDoesNotSend(){
   val session=fixture();inst.uiAutomation.grantRuntimePermission(context.packageName,Manifest.permission.RECORD_AUDIO)
   val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
   try{
      click("Dikte et",true);assertNotNull(find("Türkçe dikte bu cihazda çevrimdışı"));click("Devam",true)
      assertNotNull(find("Dinliyorum",15000));assertTrue(OwnerVoiceConsent648.dictationAllowed(context,session));shot("dictation-first")
      click("Vazgeç",true);assertNotNull(find("Sohbet yazma alanı"))
      click("Dikte et",true);assertNotNull(find("Dinliyorum",15000));assertNull(find("Türkçe dikte bu cihazda çevrimdışı",450));shot("dictation-second")
      click("Vazgeç",true);assertTrue(OwnerWorkspaceStore.load(context).dispatches.isEmpty())
   }finally{inst.runOnMainSync{activity.finish()};OwnerVoiceConsent648.revokeDictation(context,session)}
 }
 @Test fun encryptedOwnerSampleAndRealPreviewSaveFlow(){
   val session=fixture();val sample=tone();assertFalse(OwnerVoiceSampleStore648.save(context,session,sample))
   assertTrue(OwnerVoiceConsent648.allowSample(context,session));assertTrue(OwnerVoiceSampleStore648.save(context,session,sample))
   val f=java.io.File(context.noBackupFilesDir,"owner-voice-sample-v1.enc");assertTrue(f.isFile);assertFalse(f.readBytes().copyOfRange(0,4).contentEquals("RIFF".toByteArray()))
   val loaded=checkNotNull(OwnerVoiceSampleStore648.load(context,session));assertArrayEquals(sample.pcm,loaded.pcm);loaded.zero()
   assertNull(OwnerVoiceSampleStore648.load(context,session.copy(expiresAt=0)))
   val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
   try{
      click("Menüyü aç");assertNotNull("owner drawer disappeared",find("Ayarlar",15000));click("Ayarlar");assertNotNull("expected real settings",find("Hesap değiştir",15000));shot("settings")
      assertTrue("Sesim row unavailable in owner settings",scrollTo("Sesim"));click("Sesim");assertNotNull("Sesim dialog missing",find("Ses örneğin yalnız",10000));shot("voice-studio")
      assertTrue(scrollTo("Örneği dinle"));click("Örneği dinle",true);assertTrue(scrollTo("Önizleme"));assertTrue(scrollTo("Oynat"));click("Oynat",true);assertNotNull(find("Duraklat",3000,true));shot("preview")
      click("Duraklat",true)
      assertTrue(scrollTo("Kaydet (WAV)"));click("Kaydet (WAV)",true)
      val saveButton=listOf("SAVE","Save","Kaydet","KAYDET").firstOrNull{find(it,2500,true)!=null};shot("picker")
      assertNotNull("system SAF save button unavailable",saveButton);click(checkNotNull(saveButton),true)
      assertTrue("real SAF result must show success",scrollTo("WAV dosyası seçtiğin konuma kaydedildi."));shot("saved")
      assertTrue(scrollTo("Örneği sil"));click("Örneği sil",true);click("Sil",true);assertTrue(scrollTo("Ses örneği silindi."));assertFalse(f.exists())
   }finally{sample.zero();inst.runOnMainSync{activity.finish()};OwnerVoiceSampleStore648.remove(context,session)}
 }
}
