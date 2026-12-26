package com.apex.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** An answer as the person expects to read it: bold is bold, a list is a list, code has its own box and a copy button. */
internal data class AnswerPart(val text:String,val code:Boolean)
internal fun answerParts(text:String):List<AnswerPart>{
    val out=mutableListOf<AnswerPart>();var at=0
    for(m in Regex("(?ms)^```[^\\n`]*\\n(.*?)(?:^```[ \\t]*$|\\z)").findAll(text)){
        text.substring(at,m.range.first).trim('\n').takeIf{it.isNotBlank()}?.let{out+=AnswerPart(it,false)}
        m.groupValues[1].trimEnd().takeIf{it.isNotBlank()}?.let{out+=AnswerPart(it,true)};at=m.range.last+1
    }
    text.substring(at.coerceAtMost(text.length)).trim('\n').takeIf{it.isNotBlank()}?.let{out+=AnswerPart(it,false)}
    return out
}
private val inlineMark=Regex("\\*\\*(\\S(?:[^\\n]*?\\S)?)\\*\\*|`([^`\\n]+)`|(https://[^\\s<>()\\[\\]\"]+[^\\s<>()\\[\\]\".,;:!?’'])")
internal fun answerText(raw:String):AnnotatedString=buildAnnotatedString{
    raw.split('\n').forEachIndexed{i,line->
        if(i>0)append('\n')
        val head=Regex("^#{1,6}\\s+(.*)$").find(line);val item=Regex("^(\\s*)[*-]\\s+(.*)$").find(line)
        val body=head?.groupValues?.get(1)?.replace("**","")?:item?.let{it.groupValues[1]+"•  "+it.groupValues[2]}?:line
        fun rich(){var p=0
            for(m in inlineMark.findAll(body)){append(body.substring(p,m.range.first));val(bold,code,link)=m.destructured
                when{bold.isNotEmpty()->withStyle(SpanStyle(fontWeight=FontWeight.SemiBold)){append(bold)}
                    code.isNotEmpty()->withStyle(SpanStyle(fontFamily=FontFamily.Monospace,background=Color(0xFF2A2D36))){append(code)}
                    else->withLink(LinkAnnotation.Url(link,TextLinkStyles(SpanStyle(color=Color(0xFF9DB0FF))))){append(link)}}
                p=m.range.last+1}
            append(body.substring(p))}
        if(head!=null)withStyle(SpanStyle(fontWeight=FontWeight.SemiBold,fontSize=18.sp)){rich()}else rich()
    }
}
private fun copy(context:Context,text:String)=runCatching{(context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("APEX",text))}.isSuccess
@Composable private fun CopyMark(text:String,label:String){
    val context=LocalContext.current;var done by remember(text){mutableStateOf(false)}
    LaunchedEffect(done){if(done){delay(1800);done=false}}
    Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClickLabel=label){done=copy(context,text)}.padding(horizontal=6.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(Icons.Outlined.ContentCopy,label,tint=TextMuted,modifier=Modifier.size(16.dp));if(done)Text("  Kopyalandı",color=TextMuted,fontSize=12.sp)}
}
@Composable internal fun ApexAnswer(text:String){
    val parts=remember(text){answerParts(text)}
    SelectionContainer{Column(verticalArrangement=Arrangement.spacedBy(8.dp)){parts.forEach{p->
        if(!p.code)Text(remember(p.text){answerText(p.text)},color=TextMain,fontSize=16.sp,lineHeight=24.sp)
        else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF17191F)).padding(start=12.dp,end=4.dp,bottom=10.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){CopyMark(p.text,"Kodu kopyala")}
            Text(p.text,color=TextMain,fontFamily=FontFamily.Monospace,fontSize=13.sp,lineHeight=19.sp,softWrap=false,modifier=Modifier.horizontalScroll(rememberScrollState()))
        }
    }}}
    if(text.length>40)CopyMark(text,"Cevabı kopyala")
}
