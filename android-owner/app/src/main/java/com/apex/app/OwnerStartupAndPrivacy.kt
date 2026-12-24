package com.apex.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Original ghost/hood and spectacles silhouette, no borrowed brand asset. */
@Composable
internal fun ApexPrivateChatGlyph(tint:Color,modifier:Modifier=Modifier){
    Canvas(modifier){
        val scale=minOf(size.width,size.height)/24f
        val x=(size.width-24f*scale)/2
        val y=(size.height-24f*scale)/2
        fun p(a:Float,b:Float)=Offset(x+a*scale,y+b*scale)
        val width=1.65f*scale
        val stroke=Stroke(width,cap=StrokeCap.Round,join=StrokeJoin.Round)
        val outline=Path().apply{
            moveTo(p(4.3f,18.7f).x,p(4.3f,18.7f).y)
            lineTo(p(4.3f,11.4f).x,p(4.3f,11.4f).y)
            cubicTo(p(4.3f,5.6f).x,p(4.3f,5.6f).y,p(8.0f,2.9f).x,p(8.0f,2.9f).y,p(12f,2.9f).x,p(12f,2.9f).y)
            cubicTo(p(16.0f,2.9f).x,p(16.0f,2.9f).y,p(19.7f,5.6f).x,p(19.7f,5.6f).y,p(19.7f,11.4f).x,p(19.7f,11.4f).y)
            lineTo(p(19.7f,18.7f).x,p(19.7f,18.7f).y)
            quadraticBezierTo(p(19.7f,21.3f).x,p(19.7f,21.3f).y,p(17.2f,19.5f).x,p(17.2f,19.5f).y)
            quadraticBezierTo(p(15.0f,17.8f).x,p(15.0f,17.8f).y,p(13.2f,20.2f).x,p(13.2f,20.2f).y)
            quadraticBezierTo(p(12.0f,21.5f).x,p(12.0f,21.5f).y,p(10.8f,20.2f).x,p(10.8f,20.2f).y)
            quadraticBezierTo(p(9.0f,17.8f).x,p(9.0f,17.8f).y,p(6.8f,19.5f).x,p(6.8f,19.5f).y)
            quadraticBezierTo(p(4.3f,21.3f).x,p(4.3f,21.3f).y,p(4.3f,18.7f).x,p(4.3f,18.7f).y)
            close()
        }
        drawPath(outline,tint,style=stroke)
        // Slim rounded lenses and curved bridge give the hood a distinct incognito face.
        for(left in listOf(6.7f,12.7f)){
            drawRoundRect(tint,topLeft=p(left,9.7f),size=Size(4.6f*scale,4.0f*scale),
                cornerRadius=CornerRadius(1.55f*scale,1.55f*scale),style=Stroke(1.35f*scale,cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
        val bridge=Path().apply{
            moveTo(p(11.3f,10.8f).x,p(11.3f,10.8f).y)
            quadraticBezierTo(p(12f,10.0f).x,p(12f,10.0f).y,p(12.7f,10.8f).x,p(12.7f,10.8f).y)
        }
        drawPath(bridge,tint,style=Stroke(1.35f*scale,cap=StrokeCap.Round))
    }
}

/** Auth-neutral screen. Only an already encrypted, locally stored display label is rendered. */
@Composable
internal fun OwnerStartupGate(checking:Boolean,cachedName:String?,onRetry:()->Unit,onSwitch:()->Unit){
    val name=cachedName?.filterNot{Character.isISOControl(it)}?.trim()?.take(60)?.takeIf{it.isNotBlank()}
    Box(Modifier.fillMaxSize().background(ApexCanvas).statusBarsPadding().navigationBarsPadding()){
        Column(Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal=30.dp),
            horizontalAlignment=Alignment.CenterHorizontally){
            Image(painterResource(R.drawable.apex_mark),contentDescription="APEX",modifier=Modifier.size(88.dp).clip(RoundedCornerShape(20.dp)))
            Spacer(Modifier.height(20.dp))
            if(name!=null){Text(name,color=TextMain,fontSize=21.sp,fontWeight=FontWeight.SemiBold,textAlign=TextAlign.Center);Spacer(Modifier.height(8.dp))}
            Text(if(checking)"Oturum doğrulanıyor…"else"Hesaba bağlanılamadı",
                color=TextMain,fontWeight=FontWeight.SemiBold,fontSize=19.sp,textAlign=TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            if(checking){
                CircularProgressIndicator(Modifier.size(28.dp),strokeWidth=2.dp,color=AccentBlue)
                Spacer(Modifier.height(12.dp))
                Text("Güvenli bağlantı kuruluyor.",color=TextMuted,fontSize=14.sp,textAlign=TextAlign.Center)
            }else{
                Text("Kayıtlı hesabın silinmedi. İnternet bağlantını kontrol edip yeniden dene.",color=TextMuted,fontSize=14.sp,textAlign=TextAlign.Center)
                Spacer(Modifier.height(18.dp))
                Button(onClick=onRetry,modifier=Modifier.fillMaxWidth()){Text("Yeniden denetle")}
                TextButton(onClick=onSwitch){Text("Hesabı değiştir",color=TextMuted)}
            }
        }
    }
}
