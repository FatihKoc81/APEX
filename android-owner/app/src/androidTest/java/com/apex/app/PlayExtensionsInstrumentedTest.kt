package com.apex.app

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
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
import java.io.File

/** Opens Eklentiler from the menu of the real member screen and really uses the calendar and the PDF. Synthetic account, no network. */
@RunWith(AndroidJUnit4::class)
class PlayExtensionsInstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation();private val context=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> =if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun match(n:AccessibilityNodeInfo,s:String)=n.text?.toString()?.contains(s)==true||n.contentDescription?.toString()?.contains(s)==true
    private fun find(s:String,t:Long=20000):AccessibilityNodeInfo?{val end=SystemClock.elapsedRealtime()+t;do{all().firstOrNull{match(it,s)}?.let{return it};SystemClock.sleep(200)}while(SystemClock.elapsedRealtime()<end);return null}
    private fun click(s:String){var n:AccessibilityNodeInfo?=checkNotNull(find(s)){"yok: $s | "+all().mapNotNull{it.text?:it.contentDescription}.take(40)};repeat(8){if(n!!.isEnabled&&n!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=n!!.parent?:error("dokunulamadı: $s")}}
    private fun shot(name:String){SystemClock.sleep(600);val f=File(context.filesDir,"eklentiler").apply{mkdirs()};inst.uiAutomation.takeScreenshot()?.let{b->File(f,"$name.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}}}
    @Test fun extensionsOpenAndReallyWork(){
        PlaySessionStore.clear(context)
        val session=PlaySession("apxplay1."+"A".repeat(43),System.currentTimeMillis()+1800000,PlayAccess.MEMBER,"Deneme Kişi");assertTrue(PlaySessionStore.save(context,session))
        val chat=MemberChat(turns=listOf(MemberTurn("user","Gezi planı yap"),MemberTurn("assistant","## Gezi planı\n* **Sabah:** Şelale\n* **Öğle:** Göl kenarı")))
        assertTrue(PlayMemberCache.save(context,checkNotNull(PlaySessionStore.load(context)),PlayMemberSnapshot(listOf(chat),chat.id,emptyMap(),playClock(context))))
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        inst.runOnMainSync{activity.setContent{ApexTheme{PlayMemberHome(activity,checkNotNull(PlaySessionStore.load(context)),{},{},memberProviders={JSONArray().put(JSONObject().put("id","groq").put("label","Groq").put("configured",true).put("defaultModel","x"))},memberChat={_,_,_->PlayChatReply("Tamam.",null)})}}}
        try{
            assertNotNull(find("Menüyü aç",30000));if(find("Şelale",2000)==null){click("Menüyü aç");click("Gezi planı yap");assertNotNull(find("Şelale"))}
            click("Menüyü aç");assertNotNull(find("Eklentiler"));shot("1-menu");click("Eklentiler");assertNotNull(find("Takvim: Etkinlik ekle"));shot("2-eklentiler")
            for(b in listOf("Haritalar: Yer ara","E-posta: Taslak aç","PDF belge: PDF yap","Paylaş: Paylaş","Metin dosyası: Dosya seç"))assertNotNull(b,find(b,3000))
            click("PDF belge: PDF yap");assertNotNull(find("İndirilenler klasöründe.",15000));shot("3-pdf")
            click("Takvim: Etkinlik ekle");val field=checkNotNull(all().firstOrNull{it.isEditable}?:run{SystemClock.sleep(1500);all().firstOrNull{it.isEditable}})
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"yarın 15:30 dişçi")}));assertNotNull(find("Dişçi · "));shot("4-takvim")
            click("Aç");SystemClock.sleep(5000);shot("5-takvim-uygulamasi")
            val top=inst.uiAutomation.rootInActiveWindow?.packageName?.toString();assertNotEquals("Takvim açılmadı",context.packageName,top)
        }catch(e:Throwable){runCatching{shot("9-hata")};throw e}finally{PlaySessionStore.clear(context)}
    }
}
