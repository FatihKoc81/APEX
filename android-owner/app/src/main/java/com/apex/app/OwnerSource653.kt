package com.apex.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.graphics.pdf.PdfRenderer
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

internal const val SOURCE653_NORMAL=50*1024*1024
internal const val SOURCE653_ZIP=50*1024*1024
internal const val SOURCE653_TEXT=512*1024
internal data class SourceEntry653(val label:String,val bytes:Long,val mime:String?,val offset:Long=0,val zip:ZipSource653.Entry?=null,val reason:String?=null)
internal data class SourceDraft653(val id:String,val chatId:String,val name:String,val kind:String,val size:Long,val rows:List<SourceEntry653>)
internal fun sourceLabel653(c:Context,u:Uri):String=c.contentResolver.query(u,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0) else null}?.filter{it.code>=32&&it.code!=127}?.take(120)?.ifBlank{"Dosya"}?:"Dosya"
internal fun sourceSize653(c:Context,u:Uri):Long?=runCatching{c.contentResolver.query(u,arrayOf(OpenableColumns.SIZE),null,null,null)?.use{if(it.moveToFirst()&&!it.isNull(0))it.getLong(0) else null}}.getOrNull()?.takeIf{it>=0}
private val textExtensions653=setOf("txt","md","markdown","csv","tsv","json","jsonl","xml","yaml","yml","kt","kts","java","js","mjs","cjs","ts","tsx","jsx","html","htm","css","scss","py","gd","godot","cfg","ini","toml","gradle","properties","sql","sh","bat","ps1","c","cpp","h","hpp","cs","go","rs","rb","php","swift","dart","log","rst","diff","patch")
private val nestedExtensions653=setOf("zip","jar","apk","aab","aar","7z","rar","tar","gz","bz2","xz","tgz","iso","dmg")
private val confidentialExtensions653=setOf("pem","key","p12","pfx","jks","keystore","kdbx","der","crt","cer")
internal fun sourceMime653(name:String,mime:String=""):String?{
    val leaf=name.substringAfterLast('/').lowercase()
    val ext=leaf.substringAfterLast('.',"")
    if(leaf==".env"||leaf.startsWith(".env.")||ext in confidentialExtensions653||ext in nestedExtensions653)return null
    return when{
        ext in setOf("jpg","jpeg")||mime=="image/jpeg"->"image/jpeg"
        ext=="png"||mime=="image/png"->"image/png"
        ext=="webp"||mime=="image/webp"->"image/webp"
        ext=="pdf"||mime=="application/pdf"->"application/pdf"
        ext in textExtensions653||mime.startsWith("text/")->"text/plain"
        else->null
    }
}
internal fun sourceKind653(c:Context,u:Uri):String?{
    val name=sourceLabel653(c,u);val mime=c.contentResolver.getType(u)?.lowercase().orEmpty()
    if(name.endsWith(".zip",true)||mime in setOf("application/zip","application/x-zip-compressed"))return "zip"
    return when(sourceMime653(name,mime)){
        "text/plain"->if((sourceSize653(c,u)?:Long.MAX_VALUE)>SOURCE653_TEXT)"text" else null
        "application/pdf"->"pdf"
        "image/jpeg","image/png","image/webp"->if((sourceSize653(c,u)?:Long.MAX_VALUE)>8*1024*1024)"image" else null
        else->null
    }
}

internal object OwnerSource653{
    private const val ALIAS="apex.owner.media.653.source"
    private const val CHUNK=65536
    private const val OVERHEAD=28
    private fun dir(c:Context)=File(c.noBackupFilesDir,"owner-source-653").apply{mkdirs()}
    private fun metadata(c:Context)=AtomicFile(File(dir(c),"metadata.enc"))
    private fun path(c:Context,id:String):File{require(ownerMultiUuid(id));return File(dir(c),"$id.enc")}
    private fun subject(c:Context,s:OwnerTestSession)=OwnerVoiceConsent648.subject(c,s)?:throw Media650Error("source_locked")
    private fun key(create:Boolean):SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        if(!create)throw Media650Error("source_locked")
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())}.generateKey()
    }
    private fun aad(subject:String,id:String,index:Int,size:Int)="apex-source-653:$subject:$id:$index:$size".toByteArray()
    private fun encrypt(k:SecretKey,a:ByteArray,b:ByteArray,n:Int):ByteArray{
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,k);cipher.updateAAD(a)
        return cipher.iv+cipher.doFinal(b,0,n)
    }
    private fun decrypt(k:SecretKey,a:ByteArray,b:ByteArray):ByteArray{
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,k,GCMParameterSpec(128,b,0,12));cipher.updateAAD(a)
        return cipher.doFinal(b,12,b.size-12)
    }
    internal class Reader(val file:File,val subject:String,val id:String,val length:Long,val key:SecretKey):ZipSource653.Range{
        init{require(length in 1..SOURCE653_ZIP.toLong()&&file.isFile&&file.length()==length+((length+CHUNK-1)/CHUNK)*OVERHEAD)}
        override fun size()=length
        override fun read(off:Long,len:Int):ByteArray{
            require(off>=0&&len>=0&&off+len<=length)
            val result=ByteArray(len);var written=0
            RandomAccessFile(file,"r").use{f->while(written<len){
                val offset=off+written;val i=(offset/CHUNK).toInt();val start=(offset%CHUNK).toInt();val n=minOf(CHUNK.toLong(),length-i.toLong()*CHUNK).toInt()
                val sealed=ByteArray(n+OVERHEAD);f.seek(i.toLong()*(CHUNK+OVERHEAD));f.readFully(sealed)
                val raw=try{decrypt(key,aad(subject,id,i,n),sealed)}finally{sealed.fill(0)}
                try{check(raw.size==n);val take=minOf(len-written,n-start);raw.copyInto(result,written,start,start+take);written+=take}finally{raw.fill(0)}
            }}
            return result
        }
    }
    private fun writeMeta(c:Context,sub:String,k:SecretKey,d:SourceDraft653){
        val raw=JSONObject().put("id",d.id).put("chat",d.chatId).put("name",d.name).put("kind",d.kind).put("size",d.size).toString().toByteArray()
        val b=try{encrypt(k,"apex-source-meta-653:$sub".toByteArray(),raw,raw.size)}finally{raw.fill(0)}
        val f=metadata(c);val o=f.startWrite();try{o.write(b);f.finishWrite(o)}catch(e:Exception){f.failWrite(o);throw e}finally{b.fill(0)}
    }
    private fun readMeta(c:Context,sub:String,k:SecretKey):JSONObject?{
        val f=metadata(c);if(!f.baseFile.exists())return null
        if(f.baseFile.length() !in 29..4096)throw Media650Error("source_locked")
        val b=f.readFully();val raw=try{decrypt(k,"apex-source-meta-653:$sub".toByteArray(),b)}finally{b.fill(0)}
        return try{JSONObject(String(raw,Charsets.UTF_8))}finally{raw.fill(0)}
    }
    private fun stream(reader:Reader):InputStream=object:InputStream(){
        private var pos=0L
        override fun read():Int{val a=ByteArray(1);return if(read(a,0,1)<0)-1 else a[0].toInt() and 255}
        override fun read(b:ByteArray,off:Int,len:Int):Int{
            if(len==0)return 0
            if(pos>=reader.size())return -1
            val n=minOf(65536L,len.toLong(),reader.size()-pos).toInt()
            val raw=reader.read(pos,n);try{raw.copyInto(b,off);pos+=n;return n}finally{raw.fill(0)}
        }
    }
    private fun <T> pdf(c:Context,reader:Reader,fn:(PdfRenderer)->T):T{
        val thread=HandlerThread("apex-source-pdf").apply{start()}
        val manager=c.getSystemService(StorageManager::class.java)?:throw Media650Error("pdf")
        try{
            val fd=manager.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY,object:ProxyFileDescriptorCallback(){
                override fun onGetSize()=reader.size()
                override fun onRead(offset:Long,size:Int,data:ByteArray):Int{
                    val n=minOf(size.toLong(),reader.size()-offset).coerceAtLeast(0).toInt()
                    val raw=reader.read(offset.coerceAtMost(reader.size()),n);try{raw.copyInto(data);return n}finally{raw.fill(0)}
                }
                override fun onRelease(){}
            },Handler(thread.looper))
            return fd.use{PdfRenderer(it).use(fn)}
        }catch(e:Media650Error){throw e}catch(_:Exception){throw Media650Error("pdf")}finally{thread.quitSafely()}
    }
    private fun rows(c:Context,reader:Reader,kind:String,name:String):List<SourceEntry653>{
        if(kind=="zip"){
            return try{ZipSource653.inspect(reader).filter{!it.directory}.map{e->
                val mime=sourceMime653(e.name)
                val why=when{mime==null&&e.name.substringAfterLast('.').lowercase() in nestedExtensions653->"İç içe arşiv açılmaz"
                    mime==null->"Bu biçim gönderilmez"
                    e.size==0L->"Boş dosya"
                    e.size>ZipSource653.FILE_MAX->"Arşiv içi seçim 10 MB sınırını aşıyor; ayrı dosya olarak seç"
                    mime=="text/plain"&&e.size>SOURCE653_TEXT->"Büyük metin: ayrı dosya olarak seçip bölümlerini gönder"
                    else->null}
                SourceEntry653(e.name,e.size,mime,zip=e,reason=why)
            }}catch(e:ZipSource653.Invalid){throw Media650Error("zip_"+e.message)}
        }
        if(kind=="pdf")return pdf(c,reader){p->
            if(p.pageCount !in 1..500)throw Media650Error("pdf_pages")
            (0 until p.pageCount).map{SourceEntry653("Sayfa "+(it+1)+"/"+p.pageCount,0,"application/pdf",offset=it.toLong())}
        }
        if(kind=="image")return listOf(SourceEntry653(name,reader.size(),sourceMime653(name)?: "image/jpeg"))
        require(kind=="text"&&reader.size()<=SOURCE653_NORMAL)
        // Validate UTF-8 and control characters over the full source without allocating 50 MB.
        val decoder=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        var meaningful=false
        try{java.io.InputStreamReader(stream(reader),decoder).use{r->val chars=CharArray(32768);while(true){
            val n=r.read(chars);if(n<0)break;for(i in 0 until n){val ch=chars[i];if(ch.code<32&&ch !in listOf('\t','\n','\r'))throw Media650Error("text");if(!ch.isWhitespace())meaningful=true}
        }}}catch(e:Media650Error){throw e}catch(_:Exception){throw Media650Error("text")}
        if(!meaningful)throw Media650Error("text")
        val entries=mutableListOf<SourceEntry653>();var at=0L
        while(at<reader.size()){
            var end=minOf(reader.size(),at+SOURCE653_TEXT)
            while(end<reader.size()){
                val next=reader.read(end,1)
                val cont=(next[0].toInt() and 0xC0)==0x80;next.fill(0)
                if(!cont)break
                end--
            }
            check(end>at)
            entries+=SourceEntry653("Bölüm "+(entries.size+1)+" · bayt "+(at+1)+"–"+end,end-at,"text/plain",offset=at);at=end
        }
        return entries
    }
    @Synchronized fun load(c:Context,s:OwnerTestSession):SourceDraft653?=runCatching{
        val sub=subject(c,s);if(!metadata(c).baseFile.exists())return null
        val k=key(false);val m=readMeta(c,sub,k)?:return null
        val id=m.getString("id");val kind=m.getString("kind");val length=m.getLong("size");val name=m.getString("name");val chat=m.getString("chat")
        require(ownerMultiUuid(id)&&chat.matches(Regex("[A-Za-z0-9-]{8,64}"))&&kind in listOf("zip","text","pdf","image")&&length in 1..(if(kind=="zip")SOURCE653_ZIP else SOURCE653_NORMAL).toLong()&&name.length<=120)
        SourceDraft653(id,chat,name,kind,length,rows(c,Reader(path(c,id),sub,id,length,k),kind,name))
    }.getOrNull()
    @Synchronized fun stage(c:Context,s:OwnerTestSession,u:Uri,chat:String,kind:String):SourceDraft653{
        require(kind in listOf("zip","text","pdf","image")&&chat.matches(Regex("[A-Za-z0-9-]{8,64}")))
        val sub=subject(c,s);val k=key(true)
        if(metadata(c).baseFile.exists())throw Media650Error("source_existing")
        val cap=if(kind=="zip")SOURCE653_ZIP else SOURCE653_NORMAL
        if((sourceSize653(c,u)?:0)>cap)throw Media650Error(if(kind=="zip")"zip_size" else "source_size")
        val id=UUID.randomUUID().toString();val file=path(c,id);val buf=ByteArray(CHUNK);var total=0L
        try{
            c.contentResolver.openInputStream(u)?.use{input->FileOutputStream(file).use{output->
                var index=0
                while(true){var n=0;while(n<buf.size){val got=input.read(buf,n,buf.size-n);if(got<0)break;if(got==0)throw Media650Error("read");n+=got}
                    if(n==0)break;total+=n;if(total>cap)throw Media650Error(if(kind=="zip")"zip_size" else "source_size")
                    val bytes=encrypt(k,aad(sub,id,index++,n),buf,n);try{output.write(bytes)}finally{bytes.fill(0);buf.fill(0)}
                };output.fd.sync()
            }}?:throw Media650Error("read")
            if(total==0L)throw Media650Error("read")
            val r=Reader(file,sub,id,total,k)
            val name=sourceLabel653(c,u);val draft=SourceDraft653(id,chat,name,kind,total,rows(c,r,kind,name));writeMeta(c,sub,k,draft);return draft
        }catch(e:Throwable){file.delete();throw e}finally{buf.fill(0)}
    }
    @Synchronized fun extract(c:Context,s:OwnerTestSession,d:SourceDraft653,indices:Set<Int>):List<MediaPart650>{
        require(indices.isNotEmpty()&&indices.size<=MEDIA650_MAX_PARTS)
        val sub=subject(c,s);val k=key(false);val m=readMeta(c,sub,k)?:throw Media650Error("source_locked")
        require(m.getString("id")==d.id&&m.getString("chat")==d.chatId&&m.getLong("size")==d.size)
        val r=Reader(path(c,d.id),sub,d.id,d.size,k);val verified=rows(c,r,d.kind,d.name)
        val parts=mutableListOf<MediaPart650>()
        for(i in indices.sorted()){
            val entry=verified.getOrNull(i)?:throw Media650Error("format")
            if(entry.reason!=null||entry.mime==null)throw Media650Error("format")
            val label=if(d.kind=="text")d.name.take(26)+" · "+entry.label.substringBefore(" ·") else entry.label.takeLast(60)
            if(d.kind=="image"){
                parts+=prepareImageStream653({stream(r)},label)
            }else if(d.kind=="pdf"){
                parts+=pdf(c,r){p->p.openPage(entry.offset.toInt()).use{page->preparePdfPage653(page,d.name.take(30)+" · "+entry.label)}}
            }else{
                val raw=try{if(entry.zip!=null)ZipSource653.extract(r,entry.zip)else r.read(entry.offset,entry.bytes.toInt())}catch(e:ZipSource653.Invalid){throw Media650Error("zip_"+e.message)}
                try{parts+=prepareMediaBytes653(c,raw,entry.mime,label)}finally{raw.fill(0)}
            }
            if(parts.size>MEDIA650_MAX_PARTS||parts.sumOf{it.bytes}>MEDIA650_MAX_BYTES)throw Media650Error("size")
        }
        return parts
    }
    @Synchronized fun clear(c:Context,s:OwnerTestSession,d:SourceDraft653):Boolean=runCatching{
        val sub=subject(c,s);val m=readMeta(c,sub,key(false))?:return false
        require(m.getString("id")==d.id&&m.getString("chat")==d.chatId)
        val file=path(c,d.id);require(!file.exists()||file.delete());metadata(c).delete()
        true
    }.getOrDefault(false)
}

@Composable internal fun OwnerSourceDialog653(d:SourceDraft653,busy:Boolean,onExtract:(Set<Int>)->Unit,onRemove:()->Unit,onClose:()->Unit){
    var selection by remember(d.id){mutableStateOf(emptySet<Int>())}
    val enabled=d.rows.count{it.reason==null}
    AlertDialog(onDismissRequest=onClose,title={Text(when(d.kind){"zip"->"ZIP içeriğini seç";"pdf"->"PDF sayfalarını seç";"image"->"Görseli seç";else->"Metin bölümlerini seç"})},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(d.name+" · "+String.format(java.util.Locale.ROOT,"%.2f",d.size/1048576.0)+" MB")
        Text(if(d.kind=="zip")"Arşivin tamamı şifreli olarak cihazda; $enabled/${d.rows.size} desteklenen dosya. Yalnız işaretlediklerin hazırlanır. Arşiv veya içindeki program çalıştırılmaz." else "Dosyanın tamamı şifreli olarak cihazda. ${d.rows.size} öğeden yalnız seçtiklerin gönderilir; kaynak korunur.")
        Text("Bir mesajda en fazla 4 ek/bölüm. Dosya başına 50 MB; yalnız seçilen ve hazırlanmış içerik gönderilir.")
        LazyColumn(Modifier.heightIn(max=330.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){itemsIndexed(d.rows){i,r->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                Checkbox(checked=i in selection,onCheckedChange={v->selection=if(v&&selection.size<MEDIA650_MAX_PARTS)selection+i else if(!v)selection-i else selection},enabled=!busy&&r.reason==null&&(i in selection||selection.size<MEDIA650_MAX_PARTS))
                Column(Modifier.weight(1f)){Text(r.label);Text((if(r.bytes>0)(r.bytes/1024).coerceAtLeast(1).toString()+" KB" else "PDF sayfası")+(r.reason?.let{" · "+it}?:""),style=MaterialTheme.typography.bodySmall)}
            }
        }}
        TextButton(enabled=!busy,onClick=onRemove){Text("Cihazdaki kaynak dosyayı sil")}
    }},confirmButton={TextButton(enabled=!busy&&selection.isNotEmpty(),onClick={onExtract(selection)}){Text("Seçilenleri ekle (${selection.size})")}},dismissButton={TextButton(onClick=onClose){Text("Kapat")}})
}

