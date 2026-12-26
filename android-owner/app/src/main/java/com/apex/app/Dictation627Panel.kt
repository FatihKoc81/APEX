package com.apex.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.abs

/** The compact owner microphone recorder. It never owns or uploads audio. The
 * caller supplies real level/status and controls the single recognition turn. */
@Composable internal fun Dictation627Panel(
    detail:String, preview:String, level:Float, listening:Boolean, processing:Boolean,
    canRetry:Boolean, protectedVoice:Boolean, onCancel:()->Unit, onFinish:()->Unit,
    onRetry:()->Unit,retryLabel:String="Tekrar konuş"
){
    val ink=Color(0xfff4f4f5);val muted=Color(0xffa9abb0);val surface=Color(0xff1a1b1e)
    val amplitude=if(level.isFinite())level.coerceIn(0f,1f)else 0f
    Dialog(onDismissRequest=onCancel,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.BottomCenter){
            Box(Modifier.matchParentSize().clickable(interactionSource=null,indication=null,onClick=onCancel))
            Surface(color=surface,shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp,bottomStart=20.dp,bottomEnd=20.dp),
                modifier=Modifier.navigationBarsPadding().padding(horizontal=12.dp,vertical=10.dp).widthIn(max=560.dp).fillMaxWidth()){
                Column(Modifier.padding(18.dp).heightIn(max=480.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.size(34.dp).background(Color(0xff32343a),CircleShape),contentAlignment=Alignment.Center){
                            Icon(Icons.Default.Mic,null,tint=ink,modifier=Modifier.size(19.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)){Text("Dikte et",color=ink,fontWeight=FontWeight.SemiBold,style=MaterialTheme.typography.titleMedium)
                            Text(if(protectedVoice)"Kayıtlı ses doğrulaması"else "Türkçe ses tanıma",color=muted,style=MaterialTheme.typography.labelMedium)}
                        IconButton(onClick=onCancel){Icon(Icons.Default.Close,"Vazgeç",tint=ink)}
                    }
                    Text(detail,color=ink,style=MaterialTheme.typography.bodyMedium)
                    if(listening||processing){
                        Canvas(Modifier.fillMaxWidth().height(42.dp).semantics{contentDescription=if(listening)"Mikrofon ses seviyesi"else "Ses işleniyor"}){
                            val count=23;val dx=size.width/(count+1)
                            for(i in 1..count){
                                val envelope=(1f-abs(i-(count+1)/2f)/(count/2f)).coerceIn(.12f,1f)
                                val shape=.45f+((i*17)%9)/15f
                                val h=size.height*(.10f+amplitude*.80f*envelope*shape)
                                drawLine(color=if(listening)ink else muted,start=Offset(dx*i,(size.height-h)/2),end=Offset(dx*i,(size.height+h)/2),strokeWidth=3.dp.toPx(),cap=StrokeCap.Round)
                            }
                        }
                    }
                    if(preview.isNotBlank())Text(preview,color=ink,style=MaterialTheme.typography.bodyLarge)
                    else if(protectedVoice&&listening)Text("Metin, ses sahibi doğrulandıktan sonra gönderilir.",color=muted,style=MaterialTheme.typography.bodySmall)
                    if(listening)Text("Yaklaşık bir saniye sustuğunda otomatik gönderilir.",color=muted,style=MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        OutlinedButton(onClick=onCancel,modifier=Modifier.weight(1f)){Text("Vazgeç",color=ink)}
                        if(canRetry)Button(onClick=onRetry,modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=ink,contentColor=Color.Black)){Text(retryLabel)}
                        else Button(onClick=onFinish,enabled=listening&&!processing,modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=ink,contentColor=Color.Black)){
                            Icon(Icons.Default.Check,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(5.dp));Text(if(processing)"İşleniyor"else "Bitir ve gönder")
                        }
                    }
                }
            }
        }
    }
}
