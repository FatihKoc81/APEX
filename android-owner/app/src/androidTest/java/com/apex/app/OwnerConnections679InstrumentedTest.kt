package com.apex.app
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
@RunWith(AndroidJUnit4::class)
class OwnerConnections679InstrumentedTest{
 private val inst=InstrumentationRegistry.getInstrumentation()
 private val c=inst.targetContext
 private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
 private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
 private fun find(s:String):AccessibilityNodeInfo?{val end=SystemClock.elapsedRealtime()+8000;do{all().firstOrNull{it.text?.toString()?.contains(s)==true||it.contentDescription?.toString()?.contains(s)==true}?.let{return it};SystemClock.sleep(100)}while(SystemClock.elapsedRealtime()<end);return null}
 @Test fun directStatusAndSetupActionDoesNotSubmitLegacyKey(){
  assertEquals(679,BuildConfig.VERSION_CODE)
  val direct=checkNotNull(parseDirectSpecialists679(JSONObject().put("profile","kimi-specialists-v2").put("providers",JSONArray(listOf(JSONObject().put("id","kimi").put("title","Kimi K3.1 Pro").put("model","kimi-k3.1-pro").put("status","missing_key").put("configured",false))))))
  val opened=CopyOnWriteArrayList<String>()
  val a=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
  try{
   inst.runOnMainSync{a.setContent{ApexTheme{OwnerConnectionsBody(null,false,null,null,false,{error("legacy all")},{error("legacy connect")},{error("legacy key")},{error("legacy test")},{},{},{},direct,{opened.add(it)})}}}
   assertNotNull(find("Negan · doğrudan"));assertNotNull(find("Kimi K3.1 Pro"));assertNotNull(find("Test anahtarı eksik"))
   var n=find("Resmî kurulum");assertNotNull(n)
   repeat(8){val node=n?:return@repeat;if(node.isClickable&&node.isEnabled&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK)){n=null;return@repeat};n=node.parent}
   val until=SystemClock.elapsedRealtime()+3000;while(opened.isEmpty()&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(100)
   assertEquals(listOf("https://platform.kimi.ai/docs/get-your-api-key"),opened.toList())
  }finally{inst.runOnMainSync{a.finish()}}
 }
}
