package com.apex.app

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import android.graphics.Bitmap
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises actual public member composable in offline instrumentation; fake responses exist ONLY here. */
@RunWith(AndroidJUnit4::class)
class PlayWelcome664InstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private fun nodes(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> =
        if(node == null) emptyList() else listOf(node) + (0 until node.childCount).flatMap { nodes(node.getChild(it)) }
    private fun all() = nodes(inst.uiAutomation.rootInActiveWindow)
    private fun match(n: AccessibilityNodeInfo, label: String) =
        n.text?.toString()?.contains(label) == true || n.contentDescription?.toString()?.contains(label) == true
    private fun find(label: String, timeout: Long = 18000): AccessibilityNodeInfo? {
        val end = SystemClock.elapsedRealtime() + timeout
        do {
            all().firstOrNull { match(it,label) }?.let { return it }
            SystemClock.sleep(200)
        } while(SystemClock.elapsedRealtime() < end)
        return null
    }
    private fun click(label: String) {
        var n = checkNotNull(find(label)) { "UI not found: " + label }
        repeat(8) {
            if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            n=n.parent ?: error("Not clickable: "+label)
        }
        error("Not clickable: "+label)
    }
    private fun clickExact(label:String){
        val end=SystemClock.elapsedRealtime()+12000
        do{
            var n=all().firstOrNull{it.text?.toString()==label||it.contentDescription?.toString()==label}
            repeat(8){val x=n?:return@repeat;if(x.isEnabled&&x.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=x.parent}
            SystemClock.sleep(150)
        }while(SystemClock.elapsedRealtime()<end)
        error("Exact control not clickable: "+label)
    }
    private fun assertWelcome(){
        assertNotNull(find("Fatih KOÇ"))
        assertNotNull(find("Nasıl yardımcı olabilirim?"))
        assertNull(find("Fatih KOÇ.",700))
        assertNotNull(find("APEX Yapay Zekâ Üssü"))
    }
    private fun findExact(label:String,timeout:Long=12000):AccessibilityNodeInfo?{
        val end=SystemClock.elapsedRealtime()+timeout
        do{all().firstOrNull{it.text?.toString()==label||it.contentDescription?.toString()==label}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<end)
        return null
    }
    private fun history(title:String,timeout:Long=12000):AccessibilityNodeInfo?{
        val key="Sohbet: "+title
        val end=SystemClock.elapsedRealtime()+timeout
        do{all().firstOrNull{it.isVisibleToUser&&it.contentDescription?.toString()==key}?.let{return it};SystemClock.sleep(150)}while(SystemClock.elapsedRealtime()<end)
        return null
    }
    private fun shell(cmd:String)=inst.uiAutomation.executeShellCommand(cmd).use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes().toString(Charsets.UTF_8)}
    private fun clickHistory(title:String){
        val n=checkNotNull(history(title)){"Missing anchored history row "+title}
        if(!n.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
            val r=android.graphics.Rect();n.getBoundsInScreen(r);shell("input tap "+r.centerX()+" "+r.centerY())
        }
    }
    private fun longClickExact(title:String){
        val n=checkNotNull(history(title)){"Missing anchored history row "+title}
        // Prefer authentic long-held touch on the visible row (not an identically titled chat bubble).
        val r=android.graphics.Rect();n.getBoundsInScreen(r)
        assertTrue(r.width()>0&&r.height()>0)
        shell("input swipe "+r.centerX()+" "+r.centerY()+" "+r.centerX()+" "+r.centerY()+" 950")
        if(findExact("Sil",2500)==null){assertTrue("No actual long-press callback",n.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))}
        assertNotNull("Anchored long-press menu not shown",findExact("Sil"))
    }
    private fun holdText(label:String){
        // 704: a real long press on the message text, as the owner does it.
        val n=checkNotNull(all().filter{it.text?.toString()==label}.maxByOrNull{top(it)}){"Missing message "+label}
        val r=android.graphics.Rect();n.getBoundsInScreen(r)
        shell("input swipe "+r.centerX()+" "+r.centerY()+" "+r.centerX()+" "+r.centerY()+" 950")
    }
    private fun top(n:AccessibilityNodeInfo)=android.graphics.Rect().also{n.getBoundsInScreen(it)}.top
    private fun text(value: String) {
        val end = SystemClock.elapsedRealtime() + 10000
        var n:AccessibilityNodeInfo?=null
        do { n=all().firstOrNull{it.isEditable}; if(n!=null)break; SystemClock.sleep(200) } while(SystemClock.elapsedRealtime()<end)
        assertTrue(checkNotNull(n).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)
        }))
    }
    private fun screenshot(name:String) {
        SystemClock.sleep(350)
        val image=checkNotNull(inst.uiAutomation.takeScreenshot())
        val folder=File(context.filesDir,"play660-screens").apply { mkdirs() }
        File(folder,name+".png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
        image.recycle()
    }
    @Test fun actualPublicWorkspaceMirrorsModernMenusAndShowsSentMessageBeforeReply() {
        assertEquals("com.fatihkoc.apexassistant",context.packageName)
        assertEquals(706,BuildConfig.VERSION_CODE)
        assertEquals("https://apex-play-api.onrender.com",BuildConfig.PLAY_ACCOUNT_API_ORIGIN)
        assertEquals("",OwnerTestBuild.ORIGIN)
        assertEquals("",OwnerTestBuild.HOST)
        assertEquals("",OwnerTestBuild.SUBJECT_MARKER)
        assertNull(OwnerTestApi.create(context.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,context))
        PlaySessionStore.clear(context)
        val session=PlaySession("apxplay1."+"A".repeat(43),System.currentTimeMillis()+1800000,PlayAccess.MEMBER,"Fatih Koç")
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val release=CompletableDeferred<Unit>()
        val providersGate=CompletableDeferred<Unit>()
        try {
            // Existing encrypted Play member session format remains readable; no real account data.
            assertTrue(PlaySessionStore.save(context,session))
            val restored=checkNotNull(PlaySessionStore.load(context))
            assertEquals(PlayAccess.MEMBER,restored.access)
            assertEquals(session.displayName,restored.displayName)
            assertEquals(session.token,restored.token)
            inst.runOnMainSync {
                activity.setContent {
                    ApexTheme {
                        PlayMemberHome(activity,restored,{ error("Unexpected logout") },{ error("Unexpected deletion") },
                            memberProviders={
                                providersGate.await() // 706: model list still loading (cold server)
                                // The exact production list filters out non-public provider ids.
                                JSONArray().put(JSONObject().put("id","groq").put("label","Groq").put("configured",true).put("defaultModel","openai/gpt-oss-20b"))
                                    .put(JSONObject().put("id","owner-only-fixture").put("label","OWNER_ONLY_FIXTURE").put("configured",true).put("defaultModel","private"))
                            }, memberChat={ _,provider,messages ->
                                assertEquals("groq",provider)
                                assertEquals("Merhaba APEX",messages.getJSONObject(messages.length()-1).getString("content"))
                                release.await()
                                PlayChatReply("Merhaba! Bu yerel test yanıtıdır.",null)
                            }
                        )
                    }
                }
            }
            assertNotNull(find("Menüyü aç"))
            assertNotNull(find("Otomatik"))
            assertNotNull(find("Gizli sohbet"))
            assertWelcome()
            // 706: one real tap on the pill (above the thin text line) opens the keyboard while the model list is still loading.
            run {
                val pill=checkNotNull(findExact("Sohbet yazma alanı")){"Missing message pill"}
                val r=android.graphics.Rect();pill.getBoundsInScreen(r)
                shell("input tap "+(r.left+r.width()/2)+" "+(r.top+r.height()/5))
                val end=SystemClock.elapsedRealtime()+5000
                var focused=false
                while(SystemClock.elapsedRealtime()<end&&!focused){focused=all().any{it.isEditable&&it.isFocused&&it.isEnabled};if(!focused)SystemClock.sleep(150)}
                assertTrue("First tap did not focus the message field",focused)
                var shown=false
                while(SystemClock.elapsedRealtime()<end+3000&&!shown){shown=shell("dumpsys input_method").contains("mInputShown=true");if(!shown)SystemClock.sleep(200)}
                assertTrue("Keyboard did not open on first tap",shown)
                screenshot("00-first-tap-keyboard")
                inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                SystemClock.sleep(400)
            }
            providersGate.complete(Unit)
            screenshot("01-modern-chat")
            click("Model seç")
            assertNotNull(find("Model seç"))
            assertNotNull(find("Otomatik"))
            assertNotNull(find("Groq"))
            assertNull(find("OWNER_ONLY_FIXTURE",700))
            screenshot("02-model-picker")
            click("Kapat")
            click("Menüyü aç")
            val menu=listOf("Ekibim","Özelleştir","Eklentiler","Hey APEX","Yapay zekâ bağlantıları","Hesap ve güvenlik")
            val positions=menu.map{label->top(checkNotNull(findExact(label)){"Menu missing: "+label})}
            assertTrue("Drawer must follow the six-row reference order: "+positions,positions.zipWithNext().all{(a,b)->a<b})
            assertNull(findExact("Veri kontrolleri",700))
            assertNull(findExact("Güncellemeleri denetle",700))
            assertNull(findExact("Yapay zekâ sağlayıcıları",700))
            clickExact("Ekibim")
            assertNotNull(find("yalnız kişisel APEX uygulamanda"))
            clickExact("Kapat")
            click("Menüyü aç")
            assertNull(find("GitHub çalışma alanı",700))
            assertNull(find("Kimi yönetici",700))
            assertNull(find("Google Antigravity",700))
            screenshot("03-drawer-profile")
            click("Ayarlar")
            assertNotNull(find("Ayarlar"))
            assertNotNull(find("Fatih KOÇ"))
            screenshot("04-modern-settings")
            text("Güncellemeleri denetle"); assertNotNull(find("706"))
            text("Veri kontrolleri"); assertNotNull(find("Gizlilik ve hesap verileri"))
            text("APEX Test cihazını eşleştir"); assertNotNull(find("Eşleşen ayar bulunamadı"))
            text("GitHub çalışma alanı"); assertNotNull(find("Eşleşen ayar bulunamadı"))
            click("Geri")
            assertNotNull(find("Mesaj"))
            text("Merhaba APEX")
            click("Gönder")
            assertNotNull(find("Merhaba APEX"))
            assertNull(find("Merhaba! Bu yerel test yanıtıdır.",700))
            assertNull(find("Nasıl yardımcı olabilirim?",700))
            screenshot("05-message-visible-before-response")
            release.complete(Unit)
            assertNotNull(find("Merhaba! Bu yerel test yanıtıdır."))
            screenshot("06-response")
            holdText("Merhaba! Bu yerel test yanıtıdır.")
            assertNotNull(findExact("Mesajı kopyala"));assertNotNull(findExact("Kopyala"));assertNotNull(findExact("Paylaş"));assertNotNull(findExact("Yanıtla"))
            screenshot("06b-message-menu")
            clickExact("Yanıtla")
            assertNotNull(find("> Merhaba! Bu yerel test yanıtıdır."))
            text("")
            holdText("Merhaba APEX");assertNotNull(findExact("Mesajı kopyala"));clickExact("Mesajı kopyala")
            assertNull(find("Nasıl yardımcı olabilirim?",700))
            click("Menüyü aç")
            assertNotNull(find("Merhaba APEX"))
            clickExact("Sohbet")
            assertWelcome()
            assertNull(find("Merhaba! Bu yerel test yanıtıdır.",700))
            screenshot("07-new-chat-welcome")
            click("Menüyü aç")
            clickHistory("Merhaba APEX")
            assertNotNull(find("Merhaba! Bu yerel test yanıtıdır."))
            assertNull(find("Nasıl yardımcı olabilirim?",700))
            click("Menüyü aç")
            clickExact("Sohbet")
            assertWelcome()
            screenshot("08-new-chat-again")
        } finally {
            release.complete(Unit)
            inst.runOnMainSync { activity.finish() }
            PlaySessionStore.clear(context)
        }
    }
    private fun waitPinned(session:PlaySession,id:String,expected:Boolean){
        val end=SystemClock.elapsedRealtime()+10000
        do{
            val row=PlayMemberCache.load(context,session)?.chats?.firstOrNull{it.id==id}
            if(row!=null&&row.pinned==expected)return
            SystemClock.sleep(150)
        }while(SystemClock.elapsedRealtime()<end)
        assertEquals("Persisted pin mutation was not committed",expected,PlayMemberCache.load(context,session)?.chats?.firstOrNull{it.id==id}?.pinned)
    }
    @Test fun actualAnchoredMenuPinRenameDeleteAndEncryptedReload(){
        assertEquals("com.fatihkoc.apexassistant",context.packageName);assertEquals(706,BuildConfig.VERSION_CODE)
        PlaySessionStore.clear(context)
        val session=PlaySession("apxplay1."+"B".repeat(43),System.currentTimeMillis()+1800000,PlayAccess.MEMBER,"Örnek Kişi")
        val first=MemberChat(turns=listOf(MemberTurn("user","Birinci sohbet"),MemberTurn("assistant","Birinci yanıt")))
        val second=MemberChat(turns=listOf(MemberTurn("user","İkinci sohbet"),MemberTurn("assistant","İkinci yanıt")))
        assertTrue(PlaySessionStore.save(context,session))
        val stale=PlayMemberSnapshot(listOf(second,first),first.id,mapOf(second.id to "korunan taslak"),System.nanoTime())
        assertTrue(PlayMemberCache.save(context,session,stale))
        fun launch():MainActivity{
            val a=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            inst.runOnMainSync{a.setContent{ApexTheme{PlayMemberHome(a,checkNotNull(PlaySessionStore.load(context)),{error("logout")},{error("account deleted")},
                memberProviders={JSONArray().put(JSONObject().put("id","groq").put("label","Groq").put("configured",true).put("defaultModel","fixture"))},
                memberChat={_,_,_->error("No provider call in history test")})}}}
            return a
        }
        var activity=launch()
        try{
            assertNotNull(find("Birinci yanıt"));click("Menüyü aç")
            longClickExact("Birinci sohbet")
            val del=checkNotNull(findExact("Sil"));val pin=checkNotNull(findExact("Sabitle"));val rename=checkNotNull(findExact("Yeniden adlandır"))
            assertTrue(top(del)<top(pin)&&top(pin)<top(rename));assertNull(findExact("Arşivle",500));screenshot("09-menu")
            clickExact("Sabitle")
            waitPinned(session,first.id,true)
            clickHistory("İkinci sohbet");assertNotNull(find("İkinci yanıt"));click("Menüyü aç")
            assertTrue(top(checkNotNull(history("Birinci sohbet")))<top(checkNotNull(history("İkinci sohbet"))))
            clickHistory("Birinci sohbet");click("Menüyü aç")
            longClickExact("Birinci sohbet");assertNotNull(findExact("Sabitlemeyi kaldır"));screenshot("10-pin")
            clickExact("Sabitlemeyi kaldır")
            waitPinned(session,first.id,false)
            longClickExact("Birinci sohbet");clickExact("Sabitle")
            longClickExact("Birinci sohbet");clickExact("Yeniden adlandır")
            assertNotNull(find("Sohbeti yeniden adlandır"));text("Değişen başlık");clickExact("Kaydet")
            assertNotNull(history("Değişen başlık"));assertNull(history("Birinci sohbet",600));screenshot("11-rename")
            val stored=checkNotNull(PlayMemberCache.load(context,session))
            assertTrue(stored.chats.first{it.id==first.id}.pinned);assertEquals("Değişen başlık",stored.chats.first{it.id==first.id}.customTitle)
            assertEquals("korunan taslak",stored.drafts[second.id]);assertEquals("İkinci yanıt",stored.chats.first{it.id==second.id}.turns.last().text)
            inst.runOnMainSync{activity.finish()};inst.waitForIdleSync();activity=launch()
            assertNotNull(find("Birinci yanıt"));click("Menüyü aç");assertNotNull(history("Değişen başlık"))
            longClickExact("Değişen başlık");assertNotNull(findExact("Sabitlemeyi kaldır"));clickExact("Sil")
            assertNotNull(find("Sohbet silinsin mi?"));screenshot("12-delete-confirm")
            clickExact("Vazgeç");assertNotNull(history("Değişen başlık"));longClickExact("Değişen başlık");clickExact("Sil");assertNotNull(find("Sohbet silinsin mi?"));clickExact("Sil")
            assertNull(history("Değişen başlık",10000));assertNotNull(history("İkinci sohbet"));screenshot("13-deleted")
            val deleted=checkNotNull(PlayMemberCache.load(context,session))
            assertTrue(deleted.chats.none{it.id==first.id});assertEquals("korunan taslak",deleted.drafts[second.id])
            assertFalse(PlayMemberCache.save(context,session,stale));assertTrue(checkNotNull(PlayMemberCache.load(context,session)).chats.none{it.id==first.id})
            inst.runOnMainSync{activity.finish()};inst.waitForIdleSync();activity=launch()
            assertNotNull(find("Nasıl yardımcı olabilirim?"));click("Menüyü aç");assertNull(history("Değişen başlık",700));assertNotNull(history("İkinci sohbet"));screenshot("14-restart")
            clickHistory("İkinci sohbet");assertNotNull(find("İkinci yanıt"))
        }finally{inst.runOnMainSync{activity.finish()};PlaySessionStore.clear(context)}
    }

}
