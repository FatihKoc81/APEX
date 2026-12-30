package com.apex.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.CalendarContract
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipInputStream

private val tr671=Locale("tr","TR")
/** Many people type without ı, ş, ğ; both ways of writing mean the same day. */
internal fun plain671(t:String)=t.lowercase(tr671).map{when(it){'ı'->'i';'ş'->'s';'ğ'->'g';'ü'->'u';'ö'->'o';'ç'->'c';'â'->'a';else->it}}.joinToString("")
internal data class PhoneEvent(val title:String,val start:Long,val end:Long,val allDay:Boolean,val place:String)

/**
 * The phone's own calendar, which already holds the person's Google Takvim. "Bağla" is Android's permission question; the
 * events are read on the phone and stay there. "Bağlantıyı kes" stops the reading at once, also while Android's permission is on.
 */
internal object PhoneCalendar{
    private const val prefs="apex_phone_calendar_v1"
    fun permitted(c:Context)=c.checkSelfPermission(Manifest.permission.READ_CALENDAR)==PackageManager.PERMISSION_GRANTED
    fun connected(c:Context)=permitted(c)&&c.getSharedPreferences(prefs,Context.MODE_PRIVATE).getBoolean("on",false)
    fun set(c:Context,on:Boolean)=c.getSharedPreferences(prefs,Context.MODE_PRIVATE).edit().putBoolean("on",on).apply()
    fun events(c:Context,from:Long,to:Long,max:Int=40):List<PhoneEvent>{
        if(!connected(c))return emptyList()
        val uri=CalendarContract.Instances.CONTENT_URI.buildUpon().also{ContentUris.appendId(it,from);ContentUris.appendId(it,to)}.build()
        val columns=arrayOf(CalendarContract.Instances.TITLE,CalendarContract.Instances.BEGIN,CalendarContract.Instances.END,CalendarContract.Instances.ALL_DAY,CalendarContract.Instances.EVENT_LOCATION)
        val out=mutableListOf<PhoneEvent>()
        c.contentResolver.query(uri,columns,CalendarContract.Instances.VISIBLE+"=1",null,CalendarContract.Instances.BEGIN+" ASC")?.use{r->
            while(r.moveToNext()&&out.size<max){val allDay=r.getInt(3)==1;var start=r.getLong(1);var end=r.getLong(2)
                // An all-day event is kept at midnight UTC; it belongs to that date, wherever the phone is.
                if(allDay){start-=TimeZone.getDefault().getOffset(start);end-=TimeZone.getDefault().getOffset(end)}
                if(end>from&&start<to)out+=PhoneEvent(r.getString(0)?.trim()?.take(160).orEmpty().ifBlank{"Adsız etkinlik"},start,end,allDay,r.getString(4)?.trim()?.take(120).orEmpty())}
        }
        return out.distinct()
    }
}
internal data class CalendarAsk(val from:Long,val to:Long,val title:String)
/** "Yarın randevum var mı?", "bu hafta takvimimde ne var": the days that are asked, or null when the sentence is about something else. */
internal fun calendarAsk(text:String,now:Calendar=Calendar.getInstance()):CalendarAsk?{
    val t=plain671(text.trim());if(t.length>140)return null
    // "Calendly’de bu haftaki randevularım" is about that service, not about the phone's calendar.
    if(Regex("calendly|notion|todoist|airtable|asana|\\bjira|monday\\.com|\\btrello").containsMatchIn(t))return null
    if(!Regex("takvim(?:im|de)|randevu(?:m|lar)|etkinli(?:gim|klerim)|toplanti(?:m|lar)|program(?:im|imda)|ajanda(?:m|da)").containsMatchIn(t))return null
    if(!Regex("\\bne\\b|neler|\\bvar\\b|hangi|goster|listele|soyle|kacta|ne zaman|\\?").containsMatchIn(t)||Regex("\\bekle\\b|olustur|duzelt|\\bkod|uygulama|ekran").containsMatchIn(t))return null
    val day=(now.clone() as Calendar).apply{set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)}
    fun range(skip:Int,days:Int,title:String,fromNow:Boolean=false):CalendarAsk{val a=(day.clone() as Calendar).apply{add(Calendar.DATE,skip)};val b=(a.clone() as Calendar).apply{add(Calendar.DATE,days)};return CalendarAsk(if(fromNow)now.timeInMillis else a.timeInMillis,b.timeInMillis,title)}
    val toMonday=(Calendar.MONDAY-day.get(Calendar.DAY_OF_WEEK)+7)%7
    return when{
        "yarin" in t->range(1,1,"Yarın");"obur gun" in t->range(2,1,"Öbür gün");"bugun" in t||"bu aksam" in t->range(0,1,"Bugün")
        "gelecek hafta" in t||"onumuzdeki hafta" in t||"haftaya" in t->range(if(toMonday==0)7 else toMonday,7,"Gelecek hafta")
        "bu hafta" in t->range(0,if(toMonday==0)7 else toMonday,"Bu hafta",true);"bu ay" in t->range(0,day.getActualMaximum(Calendar.DAY_OF_MONTH)-day.get(Calendar.DAY_OF_MONTH)+1,"Bu ay",true)
        else->range(0,7,"Önümüzdeki yedi gün",true)
    }
}
/** "Takvime ekle: yarın 15:30 dişçi" opens the phone's calendar with the event filled in; saving stays with the person. */
internal fun calendarAdd(text:String,now:Calendar=Calendar.getInstance()):PlayEvent?{
    val t=text.trim();if(t.length>160||!Regex("takvim(?:e|ime|imize)\\b.*\\b(?:ekle|yaz|koy)|(?:ekle|yaz|koy)\\b.*takvim(?:e|ime)",RegexOption.IGNORE_CASE).containsMatchIn(t))return null
    return parsePlayEvent(t.replace(Regex("takvim(?:e|ime|imize)\\b|\\b(?:ekler misin|ekle|yazar mısın|yaz|koyar mısın|koy)\\b|[:]",RegexOption.IGNORE_CASE)){if(it.value==":"&&it.range.first>0&&t[it.range.first-1].isDigit())":" else " "},now)
}
internal fun calendarAnswer(ask:CalendarAsk,events:List<PhoneEvent>):String{
    if(events.isEmpty())return ask.title+" takviminde bir şey yok."
    val one=ask.to-ask.from<=90000000L;val day=SimpleDateFormat("d MMMM EEEE",tr671);val hour=SimpleDateFormat("HH:mm",tr671)
    return ask.title+" takviminde ${events.size} etkinlik var:\n\n"+events.joinToString("\n"){e->"- "+(if(one)"" else day.format(java.util.Date(e.start))+" ")+(if(e.allDay)(if(one)"Tüm gün" else "tüm gün") else hour.format(java.util.Date(e.start)))+": "+e.title+(if(e.place.isNotBlank())" ("+e.place+")" else "")}
}

internal data class PhoneDocument(val name:String,val text:String,val cut:Boolean)
internal class DocumentProblem(val say:String):Exception(say)
internal const val DOCUMENT_CHARS=40000
private const val OFFICE="application/vnd.openxmlformats-officedocument."
private val textTypes=setOf("application/json","application/xml","application/csv","application/x-csv","application/javascript","application/x-yaml")
private fun InputStream.limited(max:Int):ByteArray{val out=ByteArrayOutputStream();val b=ByteArray(65536);while(true){val n=read(b);if(n<0)break;if(out.size()+n>max)throw DocumentProblem("Dosya çok büyük.");out.write(b,0,n)};return out.toByteArray()}
private fun unescapeXml(s:String)=s.replace("&lt;","<").replace("&gt;",">").replace("&quot;","\"").replace("&apos;","'").replace("&amp;","&")
/** The readable text of a Word, Excel or PowerPoint file; these are zips of XML pages. */
internal fun officeText(input:InputStream):String{
    val pages=java.util.TreeMap<String,String>();var total=0
    ZipInputStream(input).use{z->while(true){val e=z.nextEntry?:break
        if(!e.isDirectory&&Regex("word/(?:document|footnotes)\\.xml|xl/sharedStrings\\.xml|xl/worksheets/sheet\\d{1,3}\\.xml|ppt/slides/slide\\d{1,3}\\.xml").matches(e.name)){
            val out=ByteArrayOutputStream();val b=ByteArray(65536);while(true){val n=z.read(b);if(n<0)break;total+=n;if(total>24_000_000)throw DocumentProblem("Dosya çok büyük.");out.write(b,0,n)}
            pages[e.name.replace(Regex("(\\d+)(?=\\.xml)")){it.value.padStart(4,'0')}]=out.toString("UTF-8")}}}
    fun runs(xml:String,tag:String)=Regex("<$tag(?: [^>]*)?>(.*?)</$tag>",RegexOption.DOT_MATCHES_ALL).findAll(xml).joinToString(""){unescapeXml(it.groupValues[1])}
    pages["word/document.xml"]?.let{xml->return xml.split("</w:p>").joinToString("\n"){p->runs(p.replace(Regex("<w:tab ?/>"),"<w:t>\t</w:t>").replace(Regex("<w:br ?/>"),"<w:t>\n</w:t>"),"w:t")}.trim()}
    val slides=pages.filterKeys{it.startsWith("ppt/")};if(slides.isNotEmpty())return slides.values.mapIndexed{i,xml->"Sayfa ${i+1}\n"+xml.split("</a:p>").map{runs(it,"a:t")}.filter{it.isNotBlank()}.joinToString("\n")}.joinToString("\n\n").trim()
    val shared=pages["xl/sharedStrings.xml"]?.split("</si>")?.map{runs(it,"t")}.orEmpty()
    return pages.filterKeys{it.startsWith("xl/worksheets/")}.values.joinToString("\n\n"){xml->
        Regex("<row[ >].*?</row>",RegexOption.DOT_MATCHES_ALL).findAll(xml).map{r->Regex("<c([^>]*?)(?:/>|>(.*?)</c>)",RegexOption.DOT_MATCHES_ALL).findAll(r.value).joinToString(" | "){c->
            val v=runs(c.groupValues[2],"v");when{"t=\"s\"" in c.groupValues[1]->v.toIntOrNull()?.let(shared::getOrNull).orEmpty();"t=\"inlineStr\"" in c.groupValues[1]->runs(c.groupValues[2],"t");else->v}}}.filter{it.replace(" | ","").isNotBlank()}.joinToString("\n")}.trim()
}
private fun pdfText(c:Context,input:InputStream):String{
    if(Build.VERSION.SDK_INT<35)throw DocumentProblem("Bu telefonda PDF yazısı okunamıyor. Dosyayı Word ya da metin olarak seç.")
    val f=File.createTempFile("belge",".pdf",c.cacheDir)
    try{f.writeBytes(input.limited(30_000_000));PdfRenderer(ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY)).use{pdf->val out=StringBuilder()
        for(i in 0 until pdf.pageCount){if(out.length>DOCUMENT_CHARS)break;pdf.openPage(i).use{p->out.append(p.textContents.joinToString("\n"){it.text}).append("\n\n")}};return out.toString().trim()}}
    catch(e:DocumentProblem){throw e}catch(_:Exception){throw DocumentProblem("PDF açılamadı.")}finally{f.delete()}
}
/** Reads one file the person picked: from the phone, Google Drive or any other app in the picker. Google's own documents are taken as Word, Excel, PowerPoint or PDF. */
internal fun readPhoneDocument(c:Context,uri:Uri):PhoneDocument{
    val r=c.contentResolver;val name=runCatching{r.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0) else null}}.getOrNull()?.trim()?.take(120).orEmpty().ifBlank{"Belge"}
    val own=r.getType(uri).orEmpty().substringBefore(';').lowercase(Locale.ROOT);val end=name.substringAfterLast('.',"").lowercase(Locale.ROOT)
    fun office(m:String)=m.startsWith(OFFICE)
    fun plain(m:String)=m.startsWith("text/")||m in textTypes
    val byName=when(end){"docx","xlsx","pptx"->OFFICE+end;"pdf"->"application/pdf";"txt","md","csv","json","log","srt","html","htm","xml","kt","js","py"->"text/plain";else->""}
    val direct=if(office(own)||own=="application/pdf"||plain(own))own else byName
    val kind=direct.ifBlank{val offers=r.getStreamTypes(uri,"*/*").orEmpty();offers.firstOrNull(::office)?:offers.firstOrNull{it=="text/plain"||it=="text/csv"}?:offers.firstOrNull{it=="application/pdf"}?:throw DocumentProblem("Bu dosya türü okunamıyor. Word, Excel, PowerPoint, PDF ya da metin seç.")}
    fun stream():InputStream=(if(direct.isNotBlank())r.openInputStream(uri) else r.openTypedAssetFileDescriptor(uri,kind,null)?.createInputStream())?:throw DocumentProblem("Dosya açılamadı.")
    val raw=try{stream().use{s->when{office(kind)->officeText(s);kind=="application/pdf"->pdfText(c,s);else->String(s.limited(4_000_000),Charsets.UTF_8).let{if(end.startsWith("htm")||own=="text/html")it.replace(Regex("(?is)<(script|style).*?</\\1>")," ").replace(Regex("<[^>]+>")," ").let(::unescapeXml) else it}}}}
        catch(e:DocumentProblem){throw e}catch(_:SecurityException){throw DocumentProblem("Dosyaya izin verilmedi.")}catch(_:Exception){throw DocumentProblem("Dosya okunamadı.")}
    val text=raw.replace("\u0000","").replace(Regex("[ \\t]+\n"),"\n").replace(Regex("\n{3,}"),"\n\n").trim()
    if(text.isBlank())throw DocumentProblem("Bu dosyada okunabilir yazı yok.")
    return PhoneDocument(name,text.take(DOCUMENT_CHARS),text.length>DOCUMENT_CHARS)
}
