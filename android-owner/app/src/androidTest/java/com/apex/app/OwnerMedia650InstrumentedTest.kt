package com.apex.app

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Disposable synthetic owner, actual Android DocumentsUI, no actual provider access. */
@RunWith(AndroidJUnit4::class)
class OwnerMedia650InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{nodes(n.getChild(it))}
    private fun all()=nodes(inst.uiAutomation.rootInActiveWindow)
    private fun label(n:AccessibilityNodeInfo)=(n.text?:n.contentDescription)?.toString().orEmpty()
    private fun find(s:String,timeout:Long=15000,exact:Boolean=false):AccessibilityNodeInfo?{val end=SystemClock.elapsedRealtime()+timeout;do{all().firstOrNull{if(exact)label(it)==s else label(it).contains(s)}?.let{return it};SystemClock.sleep(180)}while(SystemClock.elapsedRealtime()<end);return null}
    private fun click(s:String,exact:Boolean=false){var n=checkNotNull(find(s,15000,exact)){"Missing "+s+" nodes "+all().map(::label).filter{it.isNotBlank()}.take(35)};repeat(7){if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=n.parent?:error("not clickable "+s)};error("not clickable "+s)}
    private fun gone(s:String,timeout:Long=10000):Boolean{val end=SystemClock.elapsedRealtime()+timeout;do{if(all().none{label(it).contains(s)})return true;SystemClock.sleep(200)}while(SystemClock.elapsedRealtime()<end);return false}
    private fun shot(s:String){inst.uiAutomation.takeScreenshot()?.let{b->java.io.File(context.filesDir,"apex650-$s.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
    private fun insert(name:String,mime:String,bytes:ByteArray):android.net.Uri{
        val u=checkNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply{put(MediaStore.MediaColumns.DISPLAY_NAME,name);put(MediaStore.MediaColumns.MIME_TYPE,mime);put(MediaStore.MediaColumns.RELATIVE_PATH,"Download")}));checkNotNull(context.contentResolver.openOutputStream(u)).use{it.write(bytes)};return u
    }
    private fun pick(name:String){click("Ekle");click("Dosyalar",true);if(find(name,4000)==null){
        val menu=find("Show roots",2000)?:find("Open navigation drawer",2000)?:find("Open navigation drawer",2000)
        if(menu!=null)menu.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if(find("Downloads",3000,true)!=null)click("Downloads",true)
    };shot("picker");click(name);SystemClock.sleep(500);if(find("OPEN",1000,true)!=null)click("OPEN",true)}
    @Test fun openRealAttachmentPreviewAndRetryOfflineKeepsEncryptedBytes(){
        assertEquals(650,BuildConfig.VERSION_CODE);assertEquals("com.fatihkoc.apexassistant.test",context.packageName)
        val bitmap=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888);bitmap.eraseColor(Color.CYAN);val out=java.io.ByteArrayOutputStream();bitmap.compress(Bitmap.CompressFormat.PNG,100,out);bitmap.recycle()
        val image=insert("apex650-fixture.png","image/png",out.toByteArray());val text=insert("apex650-fixture.txt","text/plain","Synthetic document only".toByteArray());val pdfBytes=java.io.ByteArrayOutputStream();PdfDocument().let{doc->try{repeat(2){val page=doc.startPage(PdfDocument.PageInfo.Builder(200,300,it+1).create());page.canvas.drawColor(Color.WHITE);doc.finishPage(page)};doc.writeTo(pdfBytes)}finally{doc.close()}};val pdf=insert("apex650-fixture.pdf","application/pdf",pdfBytes.toByteArray())
        val session=OwnerTestSession("apxownertest1."+"M".repeat(43),System.currentTimeMillis()+1800000,null)
        OwnerWorkspaceStore.clear(context);assertTrue(OwnerRoutingMarkerStore.save(context,"a".repeat(64)));assertTrue(OwnerSessionStore.save(context,session));OwnerMediaStore650.clear(context,session)
        val chat=MemberChat("fixture-chat-650",listOf(MemberTurn("user","Korunan sohbet")));assertTrue(OwnerWorkspaceStore.saveChats(context,listOf(chat),chat.id));OwnerWorkspaceStore.saveConfig(context,JSONObject("""{"providers":[],"creative":[]}"""))
        val rendered=readMediaSelection650(context,listOf(pdf));assertEquals(2,rendered.size);assertTrue(rendered.all{it.mime=="image/jpeg"});assertEquals("text/plain",readMediaSelection650(context,listOf(text)).single().mime)
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try{
            pick("apex650-fixture.png");assertNotNull("actual selection banner",find("1 ek",20000));click("Önizle",true);assertNotNull(find("Fotoğraf 1"));shot("preview");click("Tamam",true)
            val r=checkNotNull(OwnerMediaStore650.load(context,session));assertEquals(chat.id,r.chatId);assertEquals("image/jpeg",r.parts.single().mime);assertEquals("",r.text)
            val enc=java.io.File(context.noBackupFilesDir,"owner-media-draft-650.enc");assertTrue(enc.isFile);assertFalse(String(enc.readBytes(),Charsets.ISO_8859_1).contains(r.parts[0].data.take(30)))
            java.io.File(context.filesDir,"apex650-fixture-normalized.jpg").writeBytes(android.util.Base64.decode(r.parts.single().data,android.util.Base64.NO_WRAP))
            click("Gönder",true);assertNotNull(find("Ekleri gönder"));assertNotNull(find("Ekler cihazda bekliyor",40000));shot("offline");click("Vazgeç",true)
            val after=checkNotNull(OwnerMediaStore650.load(context,session));assertEquals(r.requestId,after.requestId);assertEquals(r.parts,after.parts);assertEquals(r.text,after.text)
            assertTrue(OwnerWorkspaceStore.load(context).chats.single().turns.none{it.requestId==r.requestId})
            inst.runOnMainSync{activity.finish()};SystemClock.sleep(800)
            val restored=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            try{assertNotNull(find("1 ek",20000));assertEquals(r.requestId,OwnerMediaStore650.load(context,session)?.requestId);click("Kaldır",true);assertTrue("attachment must disappear after asynchronous encrypted removal",gone("1 ek"));assertNull(OwnerMediaStore650.load(context,session));assertFalse(enc.exists());shot("removed")}finally{inst.runOnMainSync{restored.finish()}}
        }finally{runCatching{inst.runOnMainSync{activity.finish()}};OwnerMediaStore650.clear(context,session);for(u in listOf(image,text,pdf))context.contentResolver.delete(u,null,null)}
    }
}
