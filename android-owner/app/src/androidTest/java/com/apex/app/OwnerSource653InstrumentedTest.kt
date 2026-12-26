package com.apex.app

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.*
import java.util.zip.*

@RunWith(AndroidJUnit4::class)
class OwnerSource653InstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private fun all(n:AccessibilityNodeInfo?=inst.uiAutomation.rootInActiveWindow):List<AccessibilityNodeInfo> = if(n==null)emptyList() else listOf(n)+(0 until n.childCount).flatMap{all(n.getChild(it))}
    private fun label(n:AccessibilityNodeInfo)=(n.text?:n.contentDescription)?.toString().orEmpty()
    private fun find(s:String,timeout:Long=20000,exact:Boolean=false):AccessibilityNodeInfo?{val end=SystemClock.elapsedRealtime()+timeout;do{all().firstOrNull{if(exact)label(it)==s else label(it).contains(s)}?.let{return it};SystemClock.sleep(180)}while(SystemClock.elapsedRealtime()<end);return null}
    private fun click(s:String,exact:Boolean=false){var n=checkNotNull(find(s,20000,exact)){"Missing "+s+" nodes "+all().map(::label).filter{it.isNotBlank()}.take(40)};repeat(8){if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;n=n.parent?:error("not clickable "+s)};error("not clickable "+s)}
    private fun insert(name:String,mime:String,write:(OutputStream)->Unit):Uri{
        val uri=checkNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply{put(MediaStore.MediaColumns.DISPLAY_NAME,name);put(MediaStore.MediaColumns.MIME_TYPE,mime);put(MediaStore.MediaColumns.RELATIVE_PATH,"Download")}))
        checkNotNull(context.contentResolver.openOutputStream(uri)).use(write);return uri
    }
    private fun session():OwnerTestSession{
        val s=OwnerTestSession("apxownertest1."+"M".repeat(43),System.currentTimeMillis()+1800000,null)
        OwnerWorkspaceStore.clear(context);assertTrue(OwnerRoutingMarkerStore.save(context,"a".repeat(64)));assertTrue(OwnerSessionStore.save(context,s))
        OwnerSource653.load(context,s)?.let{assertTrue(OwnerSource653.clear(context,s,it))}
        OwnerMediaStore650.clear(context,s)
        val chat=MemberChat("fixture-chat-653",listOf(MemberTurn("user","Korunan sohbet")));assertTrue(OwnerWorkspaceStore.saveChats(context,listOf(chat),chat.id));OwnerWorkspaceStore.saveConfig(context,JSONObject("""{"providers":[],"creative":[]}"""))
        return s
    }
    private fun zipSmall(o:OutputStream){ZipOutputStream(o).use{z->z.putNextEntry(ZipEntry("source.txt"));z.write("synthetic safe text".toByteArray());z.closeEntry();z.putNextEntry(ZipEntry("nested.zip"));z.write(byteArrayOf(1,2,3));z.closeEntry()}}
    private fun screenshot(name:String){inst.uiAutomation.takeScreenshot()?.let{b->File(context.filesDir,"apex653-$name.png").outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
    @Test fun actualPickerListsSelectiveArchiveAndRestoresEncryptedDraft(){
        assertEquals(653,BuildConfig.VERSION_CODE);assertEquals("com.fatihkoc.apexassistant.test",context.packageName)
        val session=session();val uri=insert("apex653-fixture.zip","application/zip",::zipSmall)
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try{
            click("Ekle");assertNotNull(find("Dosya / ZIP: 50 MB"));click("Dosyalar",true)
            if(find("apex653-fixture.zip",4000)==null){val menu=find("Show roots",2000)?:find("Open navigation drawer",2000);menu?.performAction(AccessibilityNodeInfo.ACTION_CLICK);if(find("Downloads",3000,true)!=null)click("Downloads",true)}
            click("apex653-fixture.zip");SystemClock.sleep(400);if(find("OPEN",1000,true)!=null)click("OPEN",true)
            assertNotNull(find("ZIP içeriğini seç",30000));assertNotNull(find("source.txt"));assertNotNull(find("İç içe arşiv açılmaz"));screenshot("archive")
            val checkbox=all().firstOrNull{it.isCheckable&&it.isEnabled}?:error("missing selectable archive row")
            assertTrue(checkbox.performAction(AccessibilityNodeInfo.ACTION_CLICK));click("Seçilenleri ekle")
            assertNotNull(find("1 ek",30000));click("Önizle",true);assertNotNull(find("synthetic safe text"));screenshot("preview");click("Tamam",true)
            val source=checkNotNull(OwnerSource653.load(context,session));assertEquals(2,source.rows.size);assertEquals("zip",source.kind)
            val record=checkNotNull(OwnerMediaStore650.load(context,session));assertEquals("synthetic safe text",String(android.util.Base64.decode(record.parts.single().data,android.util.Base64.NO_WRAP)))
            assertTrue(File(context.noBackupFilesDir,"owner-source-653/${source.id}.enc").isFile)
            assertFalse(File(context.noBackupFilesDir,"owner-source-653/${source.id}.enc").readBytes().toString(Charsets.ISO_8859_1).contains("synthetic safe text"))
            inst.runOnMainSync{activity.finish()};SystemClock.sleep(500)
            val restored=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            try{assertNotNull(find("ZIP · 2 öğe",30000));click("İçeriği seç");assertNotNull(find("ZIP içeriğini seç"));click("Cihazdaki kaynak dosyayı sil");assertTrue(OwnerSource653.load(context,session)==null||find("Kaynak silindi",12000)!=null);screenshot("restored")}finally{inst.runOnMainSync{restored.finish()}}
        }finally{runCatching{inst.runOnMainSync{activity.finish()}};OwnerSource653.load(context,session)?.let{OwnerSource653.clear(context,session,it)};OwnerMediaStore650.clear(context,session);context.contentResolver.delete(uri,null,null)}
    }
    private fun writeText(out:OutputStream,n:Int){val b=ByteArray(65536){'a'.code.toByte()};var remain=n;while(remain>0){val k=minOf(remain,b.size);out.write(b,0,k);remain-=k}}
    @Test fun fullNormal50MiBPreservedAndOversizedRejected(){
        val s=session();val ok=insert("apex653-full.txt","text/plain"){writeText(it,SOURCE653_NORMAL)};val tooBig=insert("apex653-over.txt","text/plain"){writeText(it,SOURCE653_NORMAL+1)}
        try{
            assertEquals("text",sourceKind653(context,ok))
            val d=OwnerSource653.stage(context,s,ok,"fixture-chat-653","text");assertEquals(SOURCE653_NORMAL.toLong(),d.size);assertEquals(d.size,d.rows.sumOf{it.bytes});assertTrue(d.rows.size>20)
            val last=OwnerSource653.extract(context,s,d,setOf(d.rows.lastIndex)).single();assertEquals(d.rows.last().bytes,last.bytes.toLong())
            assertEquals(d.size,OwnerSource653.load(context,s)?.size);assertTrue(OwnerSource653.clear(context,s,d))
            try{OwnerSource653.stage(context,s,tooBig,"fixture-chat-653","text");fail("over cap accepted")}catch(e:Media650Error){assertEquals("source_size",e.reason)}
        }finally{OwnerSource653.load(context,s)?.let{OwnerSource653.clear(context,s,it)};context.contentResolver.delete(ok,null,null);context.contentResolver.delete(tooBig,null,null)}
    }
}

