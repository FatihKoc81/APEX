package com.apex.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

internal const val MEDIA650_MAX_BYTES=6*1024*1024
internal const val MEDIA650_MAX_PARTS=4
internal const val MEDIA650_MAX_INPUT=50*1024*1024
internal data class MediaPart650(val mime:String,val data:String,val label:String,val bytes:Int)
internal data class MediaRoute650(val model:String,val endpoint:String,val provider:String,val zdr:Boolean=true){
    fun valid()=if(endpoint=="google-ai-studio-direct")model=="gemini-3.8-flash"&&provider=="Google AI Studio"&&!zdr else model.matches(Regex("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+:free"))&&model.length<=140&&endpoint.matches(Regex("[a-zA-Z0-9._/-]{1,90}"))&&provider.isNotBlank()&&provider.length<=100
}
internal data class MediaRecord650(val chatId:String,val parts:List<MediaPart650>,val text:String="",val requestId:String=UUID.randomUUID().toString(),val createdAt:Long=System.currentTimeMillis(),val route:MediaRoute650?=null){
    fun valid()=createdAt>0&&chatId.matches(Regex("[A-Za-z0-9-]{8,64}"))&&ownerMultiUuid(requestId)&&text.length<=4000&&parts.size in 1..MEDIA650_MAX_PARTS&&parts.sumOf{it.bytes}<=MEDIA650_MAX_BYTES&&parts.all{it.mime in setOf("image/jpeg","image/png","image/webp","text/plain")&&it.bytes>0&&it.data.length==((it.bytes+2)/3)*4&&it.label.length<=60}&&(route==null||route.valid())
}
internal data class MediaReadiness650(val ready:Boolean,val configured:Boolean,val routes:List<MediaRoute650>,val reason:String,val consentGranted:Boolean=false,val setupAvailable:Boolean=false)
internal class Media650Error(val reason:String):Exception(reason)
private fun MediaPart650.json()=JSONObject().put("mime",mime).put("data",data).put("label",label).put("bytes",bytes)
private fun MediaRoute650.json()=JSONObject().put("model",model).put("endpoint",endpoint).put("provider",provider).put("zdr",zdr)
internal fun MediaRecord650.encode()=JSONObject().put("chatId",chatId).put("parts",JSONArray(parts.map{it.json()})).put("text",text).put("requestId",requestId).put("createdAt",createdAt).put("route",route?.json())
internal fun decodeMediaRecord650(o:JSONObject):MediaRecord650?=runCatching{
    val a=o.getJSONArray("parts");require(a.length() in 1..MEDIA650_MAX_PARTS)
    val parts=(0 until a.length()).map{i->a.getJSONObject(i).let{MediaPart650(it.getString("mime"),it.getString("data"),it.getString("label"),it.getInt("bytes"))}}
    val route=o.optJSONObject("route")?.let{MediaRoute650(it.getString("model"),it.getString("endpoint"),it.getString("provider"),it.getBoolean("zdr"))}
    MediaRecord650(o.getString("chatId"),parts,o.getString("text"),o.getString("requestId"),o.getLong("createdAt"),route).takeIf{it.valid()}
}.getOrNull()
internal object OwnerMediaStore650{
    private const val ALIAS="apex.owner.media.650"
    private fun file(c:Context)=AtomicFile(File(c.noBackupFilesDir,"owner-media-draft-650.enc"))
    private fun aad(c:Context,s:OwnerTestSession)=OwnerVoiceConsent648.subject(c,s)?.let{"apex-owner-media-v1:$it".toByteArray()}
    private fun key(create:Boolean):SecretKey?{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)};(ks.getKey(ALIAS,null) as? SecretKey)?.let{return it};if(!create)return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())}.generateKey()
    }
    @Synchronized fun save(c:Context,s:OwnerTestSession,r:MediaRecord650):Boolean{
        val a=aad(c,s)?:return false;if(!r.valid())return false
        val raw=r.encode().toString().toByteArray();if(raw.size>8_500_000){raw.fill(0);return false}
        return try{val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,checkNotNull(key(true)));cipher.updateAAD(a);val bytes=cipher.iv+cipher.doFinal(raw);val f=file(c);val o=f.startWrite();try{o.write(bytes);f.finishWrite(o);true}catch(e:Exception){f.failWrite(o);false}finally{bytes.fill(0)}}catch(_:Exception){false}finally{raw.fill(0)}
    }
    @Synchronized fun load(c:Context,s:OwnerTestSession,now:Long=System.currentTimeMillis()):MediaRecord650?{
        val a=aad(c,s)?:return null;val f=file(c);if(!f.baseFile.isFile||f.baseFile.length() !in 29..8_500_040)return null
        val bytes=runCatching{f.readFully()}.getOrNull()?:return null;var plain:ByteArray?=null
        return try{val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,checkNotNull(key(false)),GCMParameterSpec(128,bytes,0,12));cipher.updateAAD(a);val raw=cipher.doFinal(bytes,12,bytes.size-12);plain=raw;val r=decodeMediaRecord650(JSONObject(String(raw,Charsets.UTF_8)));r}catch(_:Exception){null}finally{plain?.fill(0);bytes.fill(0)}
    }
    @Synchronized fun saveDraftText(c:Context,s:OwnerTestSession,r:MediaRecord650):Boolean{
        val current=load(c,s)?:return false
        if(current.requestId!=r.requestId||current.route!=null||r.route!=null||current.parts!=r.parts)return false
        return save(c,s,r)
    }
    @Synchronized fun clear(c:Context,s:OwnerTestSession):Boolean{if(aad(c,s)==null)return false;return runCatching{file(c).delete();check(!file(c).baseFile.exists());KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(ALIAS)};true}.getOrDefault(false)}
}
private fun limitedRead(c:Context,u:Uri,max:Int):ByteArray{
    return c.contentResolver.openInputStream(u)?.use{input->val result=ByteArrayOutputStream();val buf=ByteArray(8192);try{while(true){val n=input.read(buf);if(n<0)break;if(result.size()+n>max)throw Media650Error("size");result.write(buf,0,n)};result.toByteArray()}finally{buf.fill(0)}}?:throw Media650Error("read")
}
private fun jpegPart650(bitmap:Bitmap,label:String):MediaPart650{
    val ratio=minOf(1f,1800f/maxOf(bitmap.width,bitmap.height));val scaled=if(ratio<1f)Bitmap.createScaledBitmap(bitmap,maxOf(1,(bitmap.width*ratio).toInt()),maxOf(1,(bitmap.height*ratio).toInt()),true)else bitmap
    val b=if(scaled.hasAlpha())Bitmap.createBitmap(scaled.width,scaled.height,Bitmap.Config.ARGB_8888).also{val c=android.graphics.Canvas(it);c.drawColor(AndroidColor.WHITE);c.drawBitmap(scaled,0f,0f,null)}else scaled
    try{for(q in listOf(90,80,65,48)){val o=ByteArrayOutputStream();check(b.compress(Bitmap.CompressFormat.JPEG,q,o));val bytes=o.toByteArray();if(bytes.size<=1_450_000){try{return MediaPart650("image/jpeg",Base64.encodeToString(bytes,Base64.NO_WRAP),label,bytes.size)}finally{bytes.fill(0)}};bytes.fill(0)};throw Media650Error("size")}finally{if(b!==scaled)b.recycle();if(scaled!==bitmap)scaled.recycle()}
}
internal fun cameraMedia650(bitmap:Bitmap)=jpegPart650(bitmap,"Kamera görüntüsü")
internal fun prepareImageStream653(open:()->java.io.InputStream,label:String):MediaPart650{
    val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    open().use{BitmapFactory.decodeStream(it,null,bounds)}
    if(bounds.outWidth<=0||bounds.outHeight<=0||bounds.outWidth.toLong()*bounds.outHeight>100_000_000L||bounds.outMimeType !in listOf("image/jpeg","image/png","image/webp"))throw Media650Error("image")
    var sample=1;while(maxOf(bounds.outWidth,bounds.outHeight)/sample>2400)sample*=2
    val bitmap=open().use{BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=sample})}?:throw Media650Error("image")
    try{
        val orient=if(bounds.outMimeType=="image/jpeg")runCatching{open().use{android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,1)}}.getOrDefault(1)else 1
        val mx=android.graphics.Matrix();when(orient){2->mx.setScale(-1f,1f);3->mx.setRotate(180f);4->mx.setScale(1f,-1f);5->{mx.setRotate(90f);mx.postScale(-1f,1f)};6->mx.setRotate(90f);7->{mx.setRotate(-90f);mx.postScale(-1f,1f)};8->mx.setRotate(-90f)}
        val corrected=if(orient in 2..8)Bitmap.createBitmap(bitmap,0,0,bitmap.width,bitmap.height,mx,true)else bitmap
        try{return jpegPart650(corrected,label.take(60))}finally{if(corrected!==bitmap)corrected.recycle()}
    }finally{bitmap.recycle()}
}
internal fun preparePdfPage653(page:PdfRenderer.Page,label:String):MediaPart650{
    val ratio=minOf(3f,1700f/maxOf(page.width,page.height))
    val b=Bitmap.createBitmap(maxOf(1,(page.width*ratio).toInt()),maxOf(1,(page.height*ratio).toInt()),Bitmap.Config.ARGB_8888)
    return try{b.eraseColor(AndroidColor.WHITE);page.render(b,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);jpegPart650(b,label.take(60))}finally{b.recycle()}
}
internal fun prepareMediaBytes653(c:Context,raw:ByteArray,mime:String,label:String):List<MediaPart650>{
    if(raw.isEmpty())throw Media650Error("read")
    return when(mime){
        "image/jpeg","image/png","image/webp"->listOf(prepareImageStream653({java.io.ByteArrayInputStream(raw)},label))
        "text/plain"->{
            if(raw.size>SOURCE653_TEXT)throw Media650Error("source_select")
            try{val t=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw))
                if(t.any{it.code<32&&it !in listOf('\t','\n','\r')})throw Media650Error("text")
                if(!t.any{!it.isWhitespace()})throw Media650Error("text_empty")
                listOf(MediaPart650("text/plain",Base64.encodeToString(raw,Base64.NO_WRAP),label.take(60),raw.size))
            }catch(e:Media650Error){throw e}catch(_:Exception){throw Media650Error("text")}
        }
        "application/pdf"->{
            val thread=android.os.HandlerThread("apex-zip-pdf").apply{start()}
            try{
                val manager=c.getSystemService(android.os.storage.StorageManager::class.java)?:throw Media650Error("pdf")
                val fd=manager.openProxyFileDescriptor(android.os.ParcelFileDescriptor.MODE_READ_ONLY,object:android.os.ProxyFileDescriptorCallback(){
                    override fun onGetSize()=raw.size.toLong()
                    override fun onRead(offset:Long,size:Int,data:ByteArray):Int{val n=minOf(size.toLong(),raw.size-offset).coerceAtLeast(0).toInt();if(n>0)raw.copyInto(data,0,offset.toInt(),offset.toInt()+n);return n}
                    override fun onRelease(){}
                },android.os.Handler(thread.looper))
                fd.use{PdfRenderer(it).use{pdf->
                    if(pdf.pageCount !in 1..MEDIA650_MAX_PARTS)throw Media650Error("pdf_pages")
                    (0 until pdf.pageCount).map{i->pdf.openPage(i).use{page->preparePdfPage653(page,label.take(42)+" · sayfa "+(i+1)+"/"+pdf.pageCount)}}
                }}
            }catch(e:Media650Error){throw e}catch(_:Exception){throw Media650Error("pdf")}finally{thread.quitSafely()}
        }
        else->throw Media650Error("format")
    }
}
private fun checkInputSize653(c:Context,u:Uri):Long{
    var total=0L;val buf=ByteArray(65536)
    try{c.contentResolver.openInputStream(u)?.use{input->while(true){val n=input.read(buf);if(n<0)break;if(n==0)throw Media650Error("read");total+=n;if(total>MEDIA650_MAX_INPUT)throw Media650Error("source_size")}}?:throw Media650Error("read")}finally{buf.fill(0)}
    if(total==0L)throw Media650Error("read")
    return total
}
internal fun readMediaSelection650(c:Context,uris:List<Uri>):List<MediaPart650>{
    if(uris.isEmpty()||uris.size>MEDIA650_MAX_PARTS)throw Media650Error("count")
    val output=mutableListOf<MediaPart650>();var sourceTotal=0L
    for(u in uris.distinct()){
        val label=sourceLabel653(c,u);val original=c.contentResolver.getType(u)?.lowercase().orEmpty()
        val mime=sourceMime653(label,original)
        sourceTotal+=checkInputSize653(c,u)
        if(sourceTotal>MEDIA650_MAX_INPUT)throw Media650Error("source_size")
        when(mime){
            "image/jpeg","image/png","image/webp"->output+=prepareImageStream653({c.contentResolver.openInputStream(u)?:throw Media650Error("read")},label)
            "text/plain"->{val raw=limitedRead(c,u,SOURCE653_TEXT);try{output+=prepareMediaBytes653(c,raw,mime,label)}finally{raw.fill(0)}}
            "application/pdf"->{val raw=limitedRead(c,u,ZipSource653.FILE_MAX);try{output+=prepareMediaBytes653(c,raw,mime,label)}finally{raw.fill(0)}}
            else->when{original.startsWith("video/")->throw Media650Error("video");original.startsWith("audio/")->throw Media650Error("audio");else->throw Media650Error("format")}
        }
        if(output.size>MEDIA650_MAX_PARTS||output.sumOf{it.bytes}>MEDIA650_MAX_BYTES)throw Media650Error("size")
    }
    return output
}
internal fun mediaError650(e:Throwable)=when((e as? Media650Error)?.reason){
    "size"->"Seçilen eklerin hazırlanmış toplamı 6 MB sınırını aşıyor. Daha az öğe seç."
    "source_size"->"Normal dosya boyutu veya bir kerede seçilen toplam 50 MB sınırını aşıyor."
    "zip_size"->"ZIP dosyası sıkıştırılmış 50 MB sınırını aşıyor."
    "source_existing"->"Önce cihazdaki açık kaynak dosyayı tamamla veya sil."
    "source_locked"->"Şifreli kaynak bu hesapla açılamadı."
    "source_select"->"Büyük metin/PDF/ZIP dosyalarını tek başına seç, ardından gönderilecek bölümlerini seç."
    "text_empty"->"Seçilen bölüm yalnız boşluk içeriyor; kaynak dosya korunuyor."
    "count"->"Bir mesajda en fazla dört ek veya PDF sayfası seçebilirsin."
    "video"->"Video analizi henüz desteklenmiyor; fotoğraf veya PDF seçebilirsin."
    "audio"->"Ses dosyasının analizi henüz desteklenmiyor. Sesim bölümünde WAV önizleyebilirsin."
    "format"->"JPG, PNG, WebP, PDF, UTF-8 metin ve ZIP desteklenir. Diğer biçimler gönderilmez."
    "pdf_pages"->"PDF sayfa sınırını aşıyor. Normal PDF'yi tek başına seçip sayfaları ayrı ayrı gönder; arşiv içi PDF en fazla dört sayfa. Hiçbir sayfa atlanmadı."
    "pdf"->"PDF güvenli olarak açılamadı."
    "text"->"Metin dosyası geçerli UTF-8 değil veya boş."
    else->if((e as? Media650Error)?.reason?.startsWith("zip_")==true)"ZIP güvenli değil veya desteklenmeyen yapıda (yol, bağlantı, şifreleme, iç boyut ya da bütünlük sınırı). Dosya açılmadı." else "Dosya güvenli olarak hazırlanamadı. Başka bir dosya seç."
}
internal suspend fun OwnerTestApi.mediaReadiness650(session:OwnerTestSession):MediaReadiness650{
    val j=call("GET","/owner-test/media/readiness",session);require(j.getBoolean("supported"))
    val rows=j.optJSONArray("routes")?:JSONArray();val routes=(0 until minOf(rows.length(),12)).mapNotNull{i->rows.optJSONObject(i)?.let{MediaRoute650(it.optString("model"),it.optString("endpoint"),it.optString("provider"),it.optBoolean("zdr",false)).takeIf{r->r.valid()}}}
    return MediaReadiness650(j.optBoolean("ready")&&routes.isNotEmpty(),j.optBoolean("configured"),routes,j.optString("reason"),j.optBoolean("consentGranted"),j.optBoolean("setupAvailable"))
}
internal suspend fun OwnerTestApi.googleMediaPermission650(session:OwnerTestSession,grant:Boolean){
    val b=JSONObject().put("provider","Google AI Studio").put("action",if(grant)"grant" else "revoke").put("approved",true).apply{if(grant)put("acknowledgeGoogleData",true)}
    val j=call("POST","/owner-test/media/google/control",session,b);require(j.getBoolean("ok")&&j.getBoolean("consentGranted")==grant)
}
internal suspend fun OwnerTestApi.sendMedia650(session:OwnerTestSession,r:MediaRecord650):String{
    require(r.valid());val route=checkNotNull(r.route);val payload=JSONObject().put("requestId",r.requestId).put("text",r.text).put("model",route.model).put("endpoint",route.endpoint).put("consent",true).put("freeOnly",true).put("retentionAccepted",!route.zdr).put("parts",JSONArray(r.parts.map{JSONObject().put("mime",it.mime).put("data",it.data)}))
    val j=call("POST","/owner-test/media",session,payload);require(j.getBoolean("accepted")&&j.getString("requestId")==r.requestId&&j.getString("provider")==route.provider&&j.getString("model")==route.model&&j.getString("kind")=="chat")
    return j.getString("text").trim().take(8000).also{require(it.isNotBlank())}
}
internal fun mediaTransportError650(e:Throwable)=when((e as? OwnerHttpError)?.code){
    "media_uncertain"->"Önceki sağlayıcı işlemi doğrulanamadı. Aynı istek ikinci kez çalıştırılmayacak; ekleri silmeden önce sonucu kontrol et."
    "media_processing"->"Ek işleniyor. Aynı istek numarasıyla biraz sonra denetle."
    "google_free_project_verification_required"->"Google ücretsiz projesi ve anahtar eşleşmesi henüz doğrulanmadı. Ekler cihazda korunuyor."
    "media_provider_not_connected"->"Yetkilendirilmiş medya modeli hazır değil; ekler cihazda korunuyor."
    "media_free_route_unavailable"->"Seçili ücretsiz görsel model şu anda doğrulanamadı. Ekler cihazda; başka modele gönderilmedi."
    "media_request_conflict"->"İstek içeriği değişmiş; güvenlik nedeniyle gönderilmedi."
    "media_retention_consent_required"->"Bu sağlayıcının veri işleme onayı gerekli; dosya gönderilmedi."
    "media_receipt_expired"->"Eski işlem makbuzu süresi doldu; aynı dosya yeniden gönderilmedi."
    "media_too_large","media_invalid"->"Ek biçimi veya boyutu sunucuda doğrulanamadı; dosya gönderilmedi."
    else->"Medya bağlantısı tamamlanamadı. Ekler ve aynı istek numarası cihazda korunuyor; ücretli veya başka modele geçilmedi."
}
@Composable internal fun OwnerMediaPreview650(record:MediaRecord650,locked:Boolean,onRemove:(Int)->Unit,onClose:()->Unit){
    AlertDialog(onDismissRequest=onClose,title={Text("Ek önizlemesi")},text={Column(Modifier.heightIn(max=530.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){record.parts.forEachIndexed{i,p->
        Text(p.label+" · "+(p.bytes/1024).coerceAtLeast(1)+" KB")
        if(p.mime.startsWith("image/")){val bmp=remember(p.data){runCatching{val bytes=Base64.decode(p.data,Base64.NO_WRAP);try{BitmapFactory.decodeByteArray(bytes,0,bytes.size)}finally{bytes.fill(0)}}.getOrNull()};bmp?.let{Image(it.asImageBitmap(),p.label,Modifier.fillMaxWidth().heightIn(max=180.dp),contentScale=ContentScale.Fit)}}
        else Text(remember(p.data){runCatching{val t=String(Base64.decode(p.data,Base64.NO_WRAP),Charsets.UTF_8);t.take(700)+if(t.length>700)"\n(İlk 700 karakter önizlemesi; seçilen bölümün tamamı gönderilir.)" else ""}.getOrDefault("")})
        if(!locked)TextButton(onClick={onRemove(i)}){Text("Bu eki kaldır")}
    }}},confirmButton={TextButton(onClick=onClose){Text("Tamam")}})
}
@Composable internal fun OwnerMediaRouteDialog650(readiness:MediaReadiness650?,loading:Boolean,record:MediaRecord650,onRefresh:()->Unit,onSend:(MediaRoute650)->Unit,onClose:()->Unit,onSetup:()->Unit={}){
    AlertDialog(onDismissRequest=onClose,title={Text("Ekleri gönder")},text={Column(Modifier.heightIn(max=470.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text("Ekler önce yalnız cihazda şifreli saklanır. Yalnız açıkça yetkilendirdiğin hazır medya modeli dosyaları işleyebilir. Ücretli ya da başka modele geçilmez. Yalnız seçilen dosya/bölüm/sayfalar gönderilir. PDF sayfaları yerel görsele çevrilir; arşivin kendisi ve belge metaverileri gönderilmez.")
        if(loading)CircularProgressIndicator(Modifier.size(26.dp))
        else if(readiness?.ready!=true){Text(if(readiness?.configured==false)"Yetkilendirilmiş medya modeli yok. Ekler cihazda bekliyor."else"Doğrulanmış ücretsiz görsel model hazır değil veya medya sunucusu henüz güncellenmedi. Ekler cihazda bekliyor.");TextButton(onClick=onRefresh){Text("Bağlantıyı yenile")};if(readiness?.setupAvailable==true)TextButton(onClick=onSetup){Text("Google bağlantısını kur")}}
        else readiness.routes.forEach{r->
            if(r.endpoint=="google-ai-studio-direct"){Text("Google Gemini 3.8 Flash · Google AI Studio · Ücretsiz, doğrudan. Seçtiğin ekler Google’a gider; ücretsiz hizmet verileri ürün geliştirme veya insan incelemesi için kullanabilir. Gizli veya hassas dosya gönderme. İzin Google bağlantı ayarlarından geri alınabilir.");OutlinedButton(onClick={onSend(r)},modifier=Modifier.fillMaxWidth()){Text(if(readiness.consentGranted)"Google Gemini ile gönder" else "Google medya iznini ver ve gönder")}}
            else if(r.zdr)OutlinedButton(onClick={onSend(r)},modifier=Modifier.fillMaxWidth()){Text("OpenRouter → "+r.model+" · "+r.provider+" · Ücretsiz, sıfır saklama")}
            else{Text("OpenRouter → "+r.model+" · "+r.provider+" · Ücretsiz. Bu uç noktanın sıfır saklama güvencesi yok. Google ücretsiz hizmetlerinde içerik işlenebilir, saklanabilir, ürün geliştirmede kullanılabilir ve insan incelemesine konu olabilir. Kişisel, gizli veya hassas dosya gönderme. Koşullar: aistudio.google.com/docs/terms")
                OutlinedButton(onClick={onSend(r)},modifier=Modifier.fillMaxWidth()){Text("Yalnız hassas olmayan dosyalar; koşulları kabul et ve ücretsiz gönder")}}
        }
    }},confirmButton={TextButton(onClick=onClose){Text("Vazgeç")}})
}
