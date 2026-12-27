package com.apex.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Eklentiler of the Play APEX. Each one works with the phone's own apps and finishes there on the person's own tap:
 * no account link, no key, no extra permission and no server change. Nothing that cannot run is listed.
 */
internal data class PlayEvent(val title:String,val start:Long,val allDay:Boolean)
private val trLocale=Locale("tr","TR")
private val playDays=listOf("pazar","pazartesi","salı","çarşamba","perşembe","cuma","cumartesi")
private val playMonths=listOf("ocak","şubat","mart","nisan","mayıs","haziran","temmuz","ağustos","eylül","ekim","kasım","aralık")

/** "yarın 15:30 dişçi", "cuma saat 9 toplantı", "3 ocak doğum günü". What is not a day or an hour stays as the title. */
internal fun parsePlayEvent(text:String,now:Calendar=Calendar.getInstance()):PlayEvent?{
    var rest=" "+text.trim().replace(Regex("\\s+")," ")+" ";val low={rest.lowercase(trLocale)}
    val day=(now.clone() as Calendar).apply{set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)};var dated=false
    fun cut(m:MatchResult){rest=rest.removeRange(m.range.first,m.range.last+1).let{it.substring(0,m.range.first)+" "+it.substring(m.range.first)}}
    Regex(" (\\d{1,2}) ("+playMonths.joinToString("|")+")(?:['’]?(?:da|de|ta|te))?(?= )").find(low())?.let{m->
        val d=m.groupValues[1].toInt();val month=playMonths.indexOf(m.groupValues[2]);day.set(Calendar.MONTH,Calendar.JANUARY)
        val year=now.get(Calendar.YEAR);val trial=(day.clone() as Calendar).apply{isLenient=false;set(year,month,d)}
        if(runCatching{trial.timeInMillis}.isFailure)return null
        if(trial.timeInMillis<(now.timeInMillis-86400000L))trial.set(Calendar.YEAR,year+1)
        day.timeInMillis=trial.timeInMillis;dated=true;cut(m)
    }
    if(!dated)Regex(" (bugün|yarın|öbür gün|haftaya)(?= )").find(low())?.let{m->day.add(Calendar.DATE,when(m.groupValues[1]){"yarın"->1;"öbür gün"->2;"haftaya"->7;else->0});dated=true;cut(m)}
    if(!dated)Regex(" ("+playDays.sortedByDescending{it.length}.joinToString("|")+")(?: günü)?(?= )").find(low())?.let{m->
        val ahead=(playDays.indexOf(m.groupValues[1])+1-now.get(Calendar.DAY_OF_WEEK)+7)%7;day.add(Calendar.DATE,if(ahead==0)7 else ahead);dated=true;cut(m)}
    val part=Regex(" (sabah|öğlen|öğleden sonra|akşam|gece)(?= )").find(low())?.also(::cut)?.groupValues?.get(1)
    val hour=Regex(" (?:saat )?([01]?\\d|2[0-3])[:.]([0-5]\\d)(?:['’]?(?:da|de|ta|te))?(?= )").find(low())?:Regex(" saat ([01]?\\d|2[0-3])()(?:['’]?(?:da|de|ta|te))?(?= )").find(low())?:Regex(" ([01]?\\d|2[0-3])()['’](?:da|de|ta|te)(?= )").find(low())
    if(hour!=null){var h=hour.groupValues[1].toInt();if(h in 1..11&&part in setOf("öğleden sonra","akşam","gece"))h+=12;day.set(Calendar.HOUR_OF_DAY,h);day.set(Calendar.MINUTE,hour.groupValues[2].toIntOrNull()?:0);cut(hour)}
    if(!dated&&hour==null)return null
    if(!dated&&day.timeInMillis<now.timeInMillis)day.add(Calendar.DATE,1)
    val title=rest.trim().trim(',','.','-').trim().replaceFirstChar{it.titlecase(trLocale)}.take(120)
    return PlayEvent(title.ifBlank{"Hatırlatma"},day.timeInMillis,hour==null)
}
internal fun playEventIntent(e:PlayEvent):Intent=Intent(Intent.ACTION_INSERT,CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE,e.title)
    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,e.start).putExtra(CalendarContract.EXTRA_EVENT_END_TIME,e.start+(if(e.allDay)86400000L else 3600000L)).putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY,e.allDay)
internal fun playMailIntent(subject:String,body:String):Intent=Intent(Intent.ACTION_SENDTO,Uri.parse("mailto:?subject="+Uri.encode(subject)+"&body="+Uri.encode(body))).putExtra(Intent.EXTRA_SUBJECT,subject).putExtra(Intent.EXTRA_TEXT,body)
internal fun playMapIntent(place:String):Intent=Intent(Intent.ACTION_VIEW,Uri.parse("geo:0,0?q="+Uri.encode(place.trim().take(200))))
/** Plain words for mail, share and paper: the model's bold and heading marks are removed. */
internal fun playPlainText(t:String)=t.replace(Regex("(?m)^#{1,6} +"),"").replace("**","").replace(Regex("(?m)^[*] "),"• ").trim()
internal fun playEventText(e:PlayEvent)=e.title+" · "+SimpleDateFormat(if(e.allDay)"d MMMM EEEE" else "d MMMM EEEE HH:mm",trLocale).format(java.util.Date(e.start))

/** Writes the text as an A4 PDF into Downloads/APEX and returns its name. */
internal fun playPdf(context:Context,title:String,text:String):String?{
    val doc=android.graphics.pdf.PdfDocument();val paint=android.text.TextPaint().apply{textSize=12f;color=android.graphics.Color.BLACK;isAntiAlias=true}
    val full=android.text.SpannableString(title+"\n\n"+playPlainText(text)).apply{setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD),0,title.length,0);setSpan(android.text.style.RelativeSizeSpan(1.4f),0,title.length,0)}
    val layout=android.text.StaticLayout.Builder.obtain(full,0,full.length,paint,595-96).setLineSpacing(3f,1f).build()
    var line=0;var page=1
    while(line<layout.lineCount&&page<=100){
        val top=layout.getLineTop(line);var end=line
        while(end<layout.lineCount&&layout.getLineBottom(end)-top<=842-96)end++
        if(end==line)end++
        val p=doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595,842,page++).create())
        p.canvas.save();p.canvas.clipRect(0,48,595,48+layout.getLineBottom(end-1)-top);p.canvas.translate(48f,48f-top);layout.draw(p.canvas);p.canvas.restore();doc.finishPage(p);line=end
    }
    val name="APEX "+SimpleDateFormat("d MMMM HH.mm",trLocale).format(java.util.Date())+".pdf";val file=File(context.cacheDir,"apex-play.pdf")
    return try{file.outputStream().use(doc::writeTo);if(saveToDownloads(context,OutFile(name,"application/pdf",file.path,file.length()))!=null)name else null}finally{doc.close();file.delete()}
}

@Composable internal fun PlayExtensionsScreen(title:String,answer:String?,onText:()->Unit,onClose:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var ask by remember{mutableStateOf<String?>(null)};var note by remember{mutableStateOf<String?>(null)};var bad by remember{mutableStateOf(false)};var busy by remember{mutableStateOf(false)}
    fun go(i:Intent,missing:String){bad=runCatching{context.startActivity(i)}.isFailure;note=if(bad)missing else null}
    val plain=answer?.let(::playPlainText)
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=14.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){IconButton(onClick=onClose){Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Geri",tint=TextMain)};Text("Eklentiler",fontSize=21.sp,fontWeight=FontWeight.SemiBold,color=TextMain)}
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=10.dp),verticalArrangement=Arrangement.spacedBy(11.dp)){
                Text("Telefonundaki uygulamalarla çalışır. Son adımda onayı hep sen verirsin.",color=TextMuted,fontSize=14.sp,lineHeight=20.sp,modifier=Modifier.padding(horizontal=6.dp))
                note?.let{Text(it,color=if(bad)Color(0xFFFFC46B) else Color(0xFF58D79B),fontSize=14.sp,modifier=Modifier.padding(horizontal=6.dp))}
                ExtensionCard(Icons.Outlined.Event,"Takvim","Yazdığını etkinlik yapar: “yarın 15:30 dişçi”.","Etkinlik ekle"){ask="calendar"}
                ExtensionCard(Icons.Outlined.Place,"Haritalar","Yeri haritada açar, yol tarifi alırsın.","Yer ara"){ask="map"}
                ExtensionCard(Icons.Outlined.Mail,"E-posta","Son cevabı e-posta taslağı yapar.","Taslak aç",plain!=null){go(playMailIntent(title,plain!!),"Telefonunda e-posta uygulaması bulunamadı.")}
                ExtensionCard(Icons.Outlined.PictureAsPdf,"PDF belge","Son cevabı PDF olarak İndirilenler klasörüne koyar.","PDF yap",plain!=null&&!busy){busy=true;scope.launch{val name=withContext(Dispatchers.IO){runCatching{playPdf(context,title,plain!!)}.getOrNull()};bad=name==null;note=if(name!=null)"$name İndirilenler klasöründe." else "PDF kaydedilemedi.";busy=false}}
                ExtensionCard(Icons.Outlined.Share,"Paylaş","Son cevabı WhatsApp ya da başka bir uygulamaya gönderir.","Paylaş",plain!=null){go(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,plain),"Paylaş"),"Paylaşılamadı.")}
                ExtensionCard(Icons.Outlined.Description,"Metin dosyası","Dosyadaki yazıyı mesajına ekler, soru sorarsın.","Dosya seç",onClick=onText)
                if(plain==null)Text("E-posta, PDF ve Paylaş, bu sohbette bir cevap olunca açılır.",color=TextMuted,fontSize=13.sp,modifier=Modifier.padding(horizontal=6.dp))
            }
        }}
    }
    ask?.let{kind->ExtensionAsk(kind,{ask=null}){text->ask=null
        if(kind=="map")go(playMapIntent(text),"Telefonunda harita uygulaması bulunamadı.") else parsePlayEvent(text)?.let{go(playEventIntent(it),"Telefonunda takvim uygulaması bulunamadı.")}}}
}
@Composable private fun ExtensionCard(icon:ImageVector,title:String,detail:String,button:String,enabled:Boolean=true,onClick:()->Unit)=Surface(color=Color(0xFF12151D),shape=RoundedCornerShape(20.dp),border=BorderStroke(1.dp,Color(0xFF262C3A)),modifier=Modifier.fillMaxWidth()){
    Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(icon,null,tint=Apex642Lavender,modifier=Modifier.size(26.dp));Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)){Text(title,color=TextMain,fontSize=16.sp,fontWeight=FontWeight.SemiBold);Text(detail,color=TextMuted,fontSize=13.sp,lineHeight=18.sp)}
        Spacer(Modifier.width(8.dp))
        TextButton(onClick=onClick,enabled=enabled,modifier=Modifier.semantics{contentDescription="$title: $button"}){Text(button,color=if(enabled)Color(0xFFB5BFFF) else TextMuted,fontSize=14.sp,fontWeight=FontWeight.Medium)}
    }
}
@Composable internal fun ExtensionAsk(kind:String,onClose:()->Unit,onGo:(String)->Unit){
    var text by remember{mutableStateOf("")};val event=if(kind=="calendar")parsePlayEvent(text) else null
    AlertDialog(onDismissRequest=onClose,title={Text(if(kind=="calendar")"Takvime ekle" else "Haritada ara")},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
        OutlinedTextField(text,{text=it.take(200)},singleLine=true,label={Text(if(kind=="calendar")"Ne, ne zaman?" else "Neresi?")},placeholder={Text(if(kind=="calendar")"yarın 15:30 dişçi" else "Düzce otogar")},keyboardOptions=KeyboardOptions(capitalization=KeyboardCapitalization.Sentences),modifier=Modifier.fillMaxWidth())
        if(kind=="calendar"&&text.isNotBlank())Text(event?.let(::playEventText)?:"Bir gün ya da saat yaz: yarın, cuma, 3 Ocak, 15:30.",color=TextMuted,fontSize=13.sp)
    }},confirmButton={TextButton(enabled=if(kind=="calendar")event!=null else text.isNotBlank(),onClick={onGo(text)}){Text("Aç")}},dismissButton={TextButton(onClick=onClose){Text("Vazgeç")}})
}
