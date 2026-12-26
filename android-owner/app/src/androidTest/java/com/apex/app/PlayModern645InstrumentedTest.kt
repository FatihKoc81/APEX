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
import android.graphics.Rect
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises actual public member composable in offline instrumentation; fake responses exist ONLY here. */
@RunWith(AndroidJUnit4::class)
class PlayModern645InstrumentedTest {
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
        var n=checkNotNull(all().firstOrNull{it.text?.toString()==label||it.contentDescription?.toString()==label}){"Exact UI missing: $label"}
        repeat(8){if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=n.parent?:error("Not clickable: $label")}
        error("Not clickable: $label")
    }
    private fun text(value: String) {
        val end = SystemClock.elapsedRealtime() + 10000
        var n:AccessibilityNodeInfo?=null
        do { n=all().firstOrNull{it.isEditable}; if(n!=null)break; SystemClock.sleep(200) } while(SystemClock.elapsedRealtime()<end)
        assertTrue(checkNotNull(n).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)
        }))
    }
    private fun bounds(label:String):Rect=Rect().also{checkNotNull(find(label)) { "UI missing: $label" }.getBoundsInScreen(it)}
    private fun exactBounds(label:String):Rect=Rect().also{r->checkNotNull(all().firstOrNull{it.text?.toString()==label||it.contentDescription?.toString()==label}){"Exact UI missing: $label"}.getBoundsInScreen(r)}
    private fun assertChromeGeometry() {
        val menu=bounds("Menüyü aç");val ghost=bounds("Gizli sohbet")
        assertTrue("Header icons vertical alignment",kotlin.math.abs(menu.centerY()-ghost.centerY())<=8)
        val header=bounds("Sohbet üst çubuğu");val viewport=bounds("Sohbet mesajları");val composer=bounds("Sohbet yazma alanı")
        assertTrue("Messages overlap header",viewport.top>=header.bottom)
        assertTrue("Messages overlap composer",viewport.bottom<=composer.top)
        assertTrue("Message viewport collapsed",viewport.height()>200)
        val visible=all().filter{it.text?.toString()?.startsWith("GEOMETRİ") == true}
        assertTrue("Fixture messages absent",visible.isNotEmpty())
        visible.forEach{node->val r=Rect().also{node.getBoundsInScreen(it)};if(r.height()>0){assertTrue("Message outside viewport top",r.top>=viewport.top);assertTrue("Message outside viewport bottom",r.bottom<=viewport.bottom)}}
    }
    private fun scrollHistoryToStart(){
        val viewport=bounds("Sohbet mesajları")
        SystemClock.sleep(500)
        repeat(24){
            if(find("GEOMETRİ İLK MESAJ",350)!=null)return
            fun visibleMessages()=all().mapNotNull{it.text?.toString()?.takeIf{s->s.startsWith("GEOMETRİ")}}.joinToString("/")
            val before=visibleMessages()
            val scroll=all().firstOrNull{it.isScrollable&&it.actionList.any{a->a.id==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD}&&Rect().also{r->it.getBoundsInScreen(r)}.let{r->r.top>=viewport.top&&r.bottom<=viewport.bottom}}
            scroll?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            SystemClock.sleep(500)
            if(visibleMessages()==before){
                val x=viewport.centerX();val y1=(viewport.top+viewport.height()*.20f).toInt();val y2=(viewport.top+viewport.height()*.82f).toInt()
                android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("input swipe $x $y1 $x $y2 450")).use{it.readBytes()}
                SystemClock.sleep(500)
            }
        }
        assertNotNull("Could not scroll to first message",find("GEOMETRİ İLK MESAJ"))
    }
    private fun screenshot(name:String) {
        SystemClock.sleep(350)
        val image=checkNotNull(inst.uiAutomation.takeScreenshot())
        val folder=File(context.filesDir,"play645-screens").apply{mkdirs()}
        File(folder,name+".png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
        image.recycle()
    }
    @Test fun actualPublicWorkspaceMirrorsModernMenusAndShowsSentMessageBeforeReply() {
        assertEquals("com.fatihkoc.apexassistant",context.packageName)
        assertEquals(645,BuildConfig.VERSION_CODE)
        assertEquals("https://apex-play-api.onrender.com",BuildConfig.PLAY_ACCOUNT_API_ORIGIN)
        assertEquals("",OwnerTestBuild.ORIGIN)
        assertEquals("",OwnerTestBuild.HOST)
        assertEquals("",OwnerTestBuild.SUBJECT_MARKER)
        assertNull(OwnerTestApi.create(context.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,context))
        PlaySessionStore.clear(context)
        val session=PlaySession("apxplay1."+"A".repeat(43),System.currentTimeMillis()+1800000,PlayAccess.MEMBER,"Fatih KOÇ")
        // Seed only this synthetic verified local account before launching the real Activity.
        assertTrue(PlaySessionStore.save(context,session))
        // Existing encrypted Play member session format remains readable; no real account data.
        val restored=checkNotNull(PlaySessionStore.load(context))
        assertEquals(PlayAccess.MEMBER,restored.access)
        assertEquals(session.displayName,restored.displayName)
        assertEquals(session.token,restored.token)
        val oldChat=MemberChat(turns=listOf(MemberTurn("user","Önceki sohbet"),MemberTurn("assistant","GEOMETRİ İLK MESAJ"))+(1..16).map{n->MemberTurn(if(n%2==0)"assistant" else "user","GEOMETRİ $n · "+"Sohbet satırı, kaydırma sınırı ve sabit alan kontrolü. ".repeat(3))}+MemberTurn("assistant","GEOMETRİ SON MESAJ"))
        val draftChat=MemberChat()
        val previous=playClock(context).let{it.copy(wall=it.wall-900_001,boot=-1)}
        assertTrue(PlayMemberCache.save(context,restored,PlayMemberSnapshot(listOf(oldChat,draftChat),oldChat.id,mapOf(draftChat.id to "Kaydedilmiş taslak"),previous)))
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val release=CompletableDeferred<Unit>()
        try {
            inst.runOnMainSync {
                activity.setContent {
                    ApexTheme {
                        PlayMemberHome(activity,restored,{ error("Unexpected logout") },{ error("Unexpected deletion") },
                            memberProviders={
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
            screenshot("00-startup");assertNotNull("Menu absent; see synthetic diagnostic",find("Menüyü aç",30000))
            assertNotNull(find("Otomatik"))
            assertNotNull(find("Gizli sohbet"))
            assertNull(find("Önceki sohbet",700));assertNull(find("Nasıl yardımcı olabilirim",700))
            screenshot("01-modern-chat")
            click("Ekle");assertNotNull(find("Sohbete ekle"));assertNotNull(find("Kamera"));assertNotNull(find("Fotoğraflar"));assertNotNull(find("Dosyalar"));assertNull(find("Diğer araçlar",700));screenshot("07-three-tiles");inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            click("Model seç")
            assertNotNull(find("Model seç"))
            assertNotNull(find("Otomatik"))
            assertNotNull(find("Groq"))
            assertNull(find("OWNER_ONLY_FIXTURE",700))
            screenshot("02-model-picker")
            click("Kapat")
            click("Menüyü aç")
            assertNotNull(find("Özelleştir"))
            assertNotNull(find("Yapay zekâ sağlayıcıları"))
            assertNotNull(find("Hesap ve güvenlik"))
            assertNull(find("GitHub çalışma alanı",700))
            assertNull(find("Kimi yönetici",700))
            assertNull(find("Google Antigravity",700))
            assertNotNull(find("Fatih KOÇ"));assertNotNull(find("FK"));assertNotNull(find("Önceki sohbet"));assertNotNull(find("Taslak · Kaydedilmiş taslak"))
            screenshot("03-drawer-profile");val name=exactBounds("Fatih KOÇ");val pill=exactBounds("Sohbet");val density=context.resources.displayMetrics.density
            assertTrue("Footer name wraps",name.height()<=46*density)
            assertTrue("Footer baseline displaced",kotlin.math.abs(name.centerY()-pill.centerY())<=9*density)
            click("Önceki sohbet");assertNotNull(find("GEOMETRİ SON MESAJ"));SystemClock.sleep(500);assertChromeGeometry();screenshot("08-populated-bottom")
            scrollHistoryToStart();assertChromeGeometry();screenshot("09-populated-top")
            click("Menüyü aç");assertNotNull(find("Sohbetlerde ara"));clickExact("Sohbet");assertNull(find("GEOMETRİ",700));click("Menüyü aç")
            click("Ayarlar")
            assertNotNull(find("Ayar ara"))
            assertNotNull(find("Ayarlar hakkında"))
            assertNotNull(find("Fatih KOÇ"))
            screenshot("04-modern-settings")
            text("Güncellemeleri denetle"); assertNotNull(find("645"))
            text("Veri kontrolleri"); assertNotNull(find("Gizlilik ve hesap verileri"))
            text("APEX Test cihazını eşleştir"); assertNotNull(find("Eşleşen ayar bulunamadı"))
            text("GitHub çalışma alanı"); assertNotNull(find("Eşleşen ayar bulunamadı"))
            click("Geri")
            assertNotNull(find("Mesaj"))
            text("Merhaba APEX")
            click("Gönder")
            assertNotNull(find("Merhaba APEX"))
            assertNull(find("Merhaba! Bu yerel test yanıtıdır.",700))
            screenshot("05-message-visible-before-response")
            release.complete(Unit)
            assertNotNull(find("Merhaba! Bu yerel test yanıtıdır."))
            screenshot("06-response")
        } catch(e:Throwable){
            runCatching{screenshot("99-fixture-failure")};System.err.println("Synthetic fixture UI: "+all().map{it.text?.toString().orEmpty()+"|"+it.contentDescription?.toString().orEmpty()}.joinToString(" / ").take(4000));throw e
        } finally {
            release.complete(Unit)
            inst.runOnMainSync { activity.finish() }
            PlaySessionStore.clear(context)
        }
    }
    @Test fun encryptedCacheRestoresOnlySameSessionAndClearsOnLogout(){
        PlaySessionStore.clear(context)
        val session=PlaySession("apxplay1."+"B".repeat(43),System.currentTimeMillis()+1800000,PlayAccess.MEMBER,"İpek Işık")
        val chat=MemberChat(turns=listOf(MemberTurn("user","Yerel test geçmişi")))
        val snapshot=PlayMemberSnapshot(listOf(chat),chat.id,mapOf(chat.id to "Yerel taslak"),PlayAwayStamp(1000,500,1),1)
        assertTrue(PlaySessionStore.save(context,session))
        assertTrue(PlayMemberCache.save(context,session,snapshot))
        assertEquals(snapshot.chats,PlayMemberCache.load(context,checkNotNull(PlaySessionStore.load(context)))?.chats)
        assertEquals(snapshot.drafts,PlayMemberCache.load(context,session)?.drafts)
        assertTrue(playShouldOpenBlank(snapshot.away,PlayAwayStamp(901000,900500,1)))
        assertFalse(playShouldOpenBlank(snapshot.away,PlayAwayStamp(900999,900499,1)))
        assertEquals("İpek IŞIK",formatProfileDisplayName("İpek Işık"));assertEquals("İI",profileInitials("İpek Işık"))
        val other=session.copy(token="apxplay1."+"C".repeat(43),displayName="İpek Işık")
        assertNull(PlayMemberCache.load(context,other))
        assertTrue(PlaySessionStore.save(context,other))
        assertNull(PlayMemberCache.load(context,other));assertFalse(PlayMemberCache.save(context,session,snapshot))
        assertTrue(PlayMemberCache.save(context,other,snapshot));PlaySessionStore.clear(context)
        assertNull(PlayMemberCache.load(context,other));assertFalse(PlayMemberCache.save(context,other,snapshot))
    }
}
