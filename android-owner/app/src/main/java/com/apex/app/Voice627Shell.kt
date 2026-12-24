package com.apex.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.sin

internal enum class Voice627Phase { READY, CONNECTING, LISTENING, THINKING, SPEAKING, PAUSED }
private val VoiceInk=Color(0xFF08090C)
private val VoicePanel=Color(0xFF1A1C22)
private val VoiceMuted=Color(0xFFADB4C2)

@Composable private fun Voice627Orb(phase:Voice627Phase,status:String,size:Dp,level:Float?=null){
 val motion=rememberInfiniteTransition(label="apex-voice-orb").animateFloat(
     initialValue=0f,targetValue=6.283f,animationSpec=infiniteRepeatable(tween(2600,easing=LinearEasing)),label="phase").value
 val moving=phase in setOf(Voice627Phase.CONNECTING,Voice627Phase.LISTENING,Voice627Phase.THINKING,Voice627Phase.SPEAKING)
 val amplitude=when(phase){
     Voice627Phase.LISTENING->level?.let{(.14f+it.coerceIn(0f,1f)*.85f)}?:.42f
     Voice627Phase.SPEAKING->.72f
     Voice627Phase.THINKING,Voice627Phase.CONNECTING->.3f
     else->.10f
 }
 Canvas(Modifier.size(size).semantics{contentDescription="Ses durumu: "+status}){
    val c=center;val r=this.size.minDimension*.39f
    val drift=if(moving)sin(motion)*r*.06f else 0f
    val dark=phase==Voice627Phase.PAUSED||phase==Voice627Phase.READY
    drawCircle(Brush.radialGradient(listOf(Color(0xFF1B46B2).copy(alpha=if(dark).18f else .36f),Color.Transparent),center=c,radius=r*1.4f),r*1.37f,c)
    drawCircle(Brush.radialGradient(listOf(
        if(dark)Color(0xFF404C69)else Color(0xFF70D8F6),
        if(dark)Color(0xFF27365C)else Color(0xFF3267E0),
        if(dark)Color(0xFF131B2C)else Color(0xFF1C3F8F),
        Color(0xFF101727)),center=c+Offset(drift,-r*.32f),radius=r*1.45f),r,c)
    drawCircle(Color(0xFF95C8FF).copy(alpha=if(dark).18f else .45f),r,c,style=androidx.compose.ui.graphics.drawscope.Stroke(1.25.dp.toPx()))
    val bars=9
    val spacing=r*.17f
    repeat(bars){i->
        val x=c.x+(i-(bars-1)/2f)*spacing
        val wave=if(moving)abs(sin(motion*1.8f+i*.7f)) else .15f
        val taper=1f-abs(i-(bars-1)/2f)/(bars+2f)
        val h=r*(.13f+amplitude*(.3f+.65f*wave))*taper
        drawLine(Color.White.copy(alpha=if(dark).65f else .93f),Offset(x,c.y-h),Offset(x,c.y+h),
            strokeWidth=3.2.dp.toPx(),cap=StrokeCap.Round)
    }
 }
}
@Composable private fun Voice627Control(label:String,icon:ImageVector,onClick:()->Unit,enabled:Boolean=true,end:Boolean=false,selected:Boolean=false){
 Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.widthIn(min=84.dp)){
  Surface(onClick=onClick,enabled=enabled,
      color=if(end)Color(0xFFE04451)else if(selected)Color(0xFFE9EDF6)else VoicePanel,
      contentColor=if(selected&&!end)Color(0xFF101114)else Color.White,
      shape=CircleShape,modifier=Modifier.size(62.dp).semantics{contentDescription=label}){
      Box(contentAlignment=Alignment.Center){Icon(icon,contentDescription=null,modifier=Modifier.size(27.dp))}
  }
  Spacer(Modifier.height(7.dp))
  Text(label,color=if(enabled)Color(0xFFE4E8EF)else VoiceMuted,fontSize=12.sp,textAlign=TextAlign.Center,maxLines=2)
 }
}

/** Owner Test-only, edge-to-edge conversational UI. Capture/transport decisions stay in controllers.
 * Orb movement represents the actual state; it isn't advertised as a microphone level meter. */
@Composable internal fun Voice627Shell(
 mode:String,phase:Voice627Phase,status:String,active:Boolean,muted:Boolean=false,
 onClose:()->Unit,onStart:()->Unit,startLabel:String="Başlat",canStart:Boolean=true,
 onMute:(()->Unit)?=null,onInterrupt:(()->Unit)?=null,
 choice:String?=null,onChoice:(()->Unit)?=null,
 secondaryLabel:String?=null,onSecondary:(()->Unit)?=null,
 heard:String="",answer:String="",effect:String="",level:Float?=null,
 consentSummary:String,disclosure:String,denied:Boolean=false
){
 var info by remember{mutableStateOf(false)}
 BoxWithConstraints(Modifier.fillMaxSize().background(VoiceInk).windowInsetsPadding(WindowInsets.safeDrawing)){
  val orbSize=(maxHeight*.37f).coerceIn(142.dp,238.dp)
  Column(Modifier.fillMaxSize().padding(horizontal=22.dp,vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally){
   Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically){
    IconButton(onClick=onClose,modifier=Modifier.size(44.dp).background(VoicePanel,CircleShape)){
      Icon(Icons.Default.Close,"Sesli oturumu kapat",tint=Color.White)
    }
    Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally){
      Text("Sesli sohbet",color=Color.White,fontSize=19.sp,fontWeight=FontWeight.SemiBold)
      Text(mode,color=VoiceMuted,fontSize=12.sp,textAlign=TextAlign.Center,maxLines=2)
    }
    IconButton(onClick={info=true},modifier=Modifier.size(44.dp).background(VoicePanel,CircleShape)){
      Icon(Icons.Default.Info,"Sesli sohbet hakkında",tint=Color.White)
    }
   }
   if(choice!=null&&onChoice!=null){
    OutlinedButton(onClick=onChoice,enabled=!active,shape=RoundedCornerShape(22.dp),modifier=Modifier.padding(top=10.dp)){
      Text("Ses: "+choice,color=Color.White,fontSize=13.sp);Spacer(Modifier.width(3.dp));Icon(Icons.Default.KeyboardArrowDown,null,tint=VoiceMuted)
    }
   }
   Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical=12.dp),horizontalAlignment=Alignment.CenterHorizontally){
     Voice627Orb(if(muted)Voice627Phase.PAUSED else phase,status,orbSize,level)
     Spacer(Modifier.height(16.dp))
     Text(status,color=Color.White,fontSize=22.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
     if(active&&!muted&&phase==Voice627Phase.LISTENING)
       Text("Rahatça konuşabilirsin.",color=VoiceMuted,fontSize=13.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=6.dp))
     if(denied)Text("Mikrofon izni verilmedi.",color=Color(0xFFFF969D),fontSize=13.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=8.dp))
     if(!active)Text(consentSummary,color=VoiceMuted,fontSize=13.sp,lineHeight=20.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=10.dp))
     if(effect.isNotBlank())Text(effect,color=VoiceMuted,fontSize=11.sp,lineHeight=15.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=10.dp))
     if(heard.isNotBlank())Text(heard,color=VoiceMuted,fontSize=15.sp,lineHeight=22.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=13.dp))
     if(answer.isNotBlank())Text(answer,color=Color.White,fontSize=16.sp,lineHeight=23.sp,textAlign=TextAlign.Center,modifier=Modifier.padding(top=10.dp))
    }
   }
   if(active){
    Row(Modifier.fillMaxWidth().padding(top=8.dp,bottom=12.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.Top){
     if(onMute!=null)Voice627Control(if(muted)"Mikrofonu aç"else"Mikrofonu kapat",if(muted)Icons.Default.MicOff else Icons.Default.Mic,onMute,selected=muted)
     if(onInterrupt!=null&&!muted)Voice627Control("Yanıtı kes",Icons.Default.GraphicEq,onInterrupt)
     Voice627Control("Oturumu bitir",Icons.Default.Close,onClose,end=true)
    }
   }else{
    Button(onClick=onStart,enabled=canStart,shape=RoundedCornerShape(28.dp),colors=ButtonDefaults.buttonColors(containerColor=Color(0xFFE7ECF6),contentColor=VoiceInk),
        modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)){
      Icon(Icons.Default.Mic,null);Spacer(Modifier.width(9.dp));Text(startLabel,fontWeight=FontWeight.SemiBold)
    }
    if(secondaryLabel!=null&&onSecondary!=null)TextButton(onClick=onSecondary,modifier=Modifier.fillMaxWidth()){
      Text(secondaryLabel,color=Color(0xFFB5CBFF),textAlign=TextAlign.Center)
    }
   }
  }
 }
 if(info)AlertDialog(onDismissRequest={info=false},title={Text("Sesli sohbet hakkında")},text={Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())){Text(disclosure)}},confirmButton={TextButton(onClick={info=false}){Text("Anladım")}})
}
