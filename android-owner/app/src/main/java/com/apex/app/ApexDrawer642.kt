package com.apex.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Explicit app-bundled Source Sans 3: unaffected by the Samsung/Android custom system typeface. */
internal val Apex646DrawerFont=FontFamily(
    Font(R.font.siir_sans_400,FontWeight.Normal),
    Font(R.font.siir_sans_600,FontWeight.SemiBold),
    Font(R.font.siir_sans_700,FontWeight.Bold)
)
@Composable internal fun apex646DrawerScale():Float=(LocalConfiguration.current.screenWidthDp/390f).coerceIn(.82f,1.12f)
internal fun apex646DrawerTextStyle(size:Float,weight:FontWeight=FontWeight.SemiBold):TextStyle=
    TextStyle(fontFamily=Apex646DrawerFont,fontWeight=weight,fontSize=size.sp,lineHeight=(size*1.18f).sp,color=TextMain)

internal enum class Apex646Glyph { PERSON, PUZZLE, TUNE, SHIELD, LOCK, UPDATE, SEARCH, CLOSE, PENCIL, TEAM }
private fun apex646Glyph(kind:Apex646Glyph):ImageVector {
    val paths=when(kind){
        Apex646Glyph.PERSON -> listOf("M12,2.7 A4.4,4.4 0 1 1 12,11.5 A4.4,4.4 0 1 1 12,2.7Z","M2.7,21.3 C2.7,16 6.7,13.6 12,13.6 C17.3,13.6 21.3,16 21.3,21.3 Z")
        Apex646Glyph.PUZZLE -> listOf("M4,7.5 H8 V5.2 C8,2 12.8,2 12.8,5.2 V7.5 H18.5 Q20,7.5 20,9 V11 H21.1 C24,11 24,15 21.1,15 H20 V19.8 Q20,21.2 18.5,21.2 H13.8 V19.6 C13.8,16.8 9.4,16.8 9.4,19.6 V21.2 H4 Q2.8,21.2 2.8,19.8 V15.2 H4.4 C7.2,15.2 7.2,10.8 4.4,10.8 H2.8 V9 Q2.8,7.5 4,7.5Z")
        Apex646Glyph.TUNE -> listOf("M2,5.2 H8 M14,5.2 H22 M8,5.2 A3,3 0 1 0 14,5.2 A3,3 0 1 0 8,5.2","M2,12 H22","M2,18.8 H6 M12,18.8 H22 M6,18.8 A3,3 0 1 0 12,18.8 A3,3 0 1 0 6,18.8")
        Apex646Glyph.SHIELD -> listOf("M12,2 L21.5,6.1 V11.2 C21.5,16.3 18.2,20 12,22 C5.8,20 2.5,16.3 2.5,11.2 V6.1 Z","M7.4,12 L10.7,15.3 L16.9,9.2")
        Apex646Glyph.LOCK -> listOf("M6,10 V7 A6,6 0 0 1 18,7 V10","M4.2,10 H19.8 Q21,10 21,11.4 V21 H3 V11.4 Q3,10 4.2,10Z","M12,14 V17")
        Apex646Glyph.UPDATE -> listOf("M4,3 H20 V21 H4Z","M12,6 V16 M8,12 L12,16 L16,12")
        Apex646Glyph.SEARCH -> listOf("M10.2,3.1 A7.2,7.2 0 1 1 10.2,17.5 A7.2,7.2 0 1 1 10.2,3.1Z","M15.6,15.6 L22,22")
        Apex646Glyph.CLOSE -> listOf("M5,5 L19,19 M19,5 L5,19")
        Apex646Glyph.TEAM -> listOf("M9.2,4.6 A2.8,2.8 0 1 1 14.8,4.6 A2.8,2.8 0 1 1 9.2,4.6Z","M12,7.4 V12 M4.6,15 V12 H19.4 V15 M12,12 V15","M2.2,17.8 A2.4,2.4 0 1 1 7,17.8 A2.4,2.4 0 1 1 2.2,17.8Z","M9.6,17.8 A2.4,2.4 0 1 1 14.4,17.8 A2.4,2.4 0 1 1 9.6,17.8Z","M17,17.8 A2.4,2.4 0 1 1 21.8,17.8 A2.4,2.4 0 1 1 17,17.8Z")
        Apex646Glyph.PENCIL -> listOf("M3,16.2 L3,21 H7.8 L20.7,8.1 L15.9,3.3 Z","M13.8,5.4 L18.6,10.2")
    }
    return ImageVector.Builder(kind.name,24.dp,24.dp,24f,24f).apply{
        paths.forEach{addPath(addPathNodes(it),stroke=SolidColor(Color.Black),strokeLineWidth=1.55f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round)}
    }.build()
}
@Composable internal fun Apex646Icon(kind:Apex646Glyph,modifier:Modifier=Modifier,tint:Color=Apex642Lavender,description:String?=null){
    Icon(remember(kind){apex646Glyph(kind)},description,tint=tint,modifier=modifier)
}
/** Procedural, quiet dark-blue gradients, not a screenshot or static menu image. */
internal fun Modifier.apex646DrawerBackground()=drawBehind{
    drawRect(Brush.verticalGradient(listOf(Color(0xFF06070B),Color(0xFF0A0D14),Color(0xFF06070B))))
    drawRect(Brush.radialGradient(listOf(Color(0xFF141926).copy(alpha=.48f),Color.Transparent),center=Offset(size.width*.65f,size.height*.27f),radius=size.height*.57f))
    drawRect(Brush.radialGradient(listOf(Color(0xFF101521).copy(alpha=.35f),Color.Transparent),center=Offset(size.width*.14f,size.height*.68f),radius=size.height*.42f))
}
internal fun Modifier.apex646GroupBackground()=drawBehind{
    drawRect(Brush.verticalGradient(listOf(Color(0xFF11141C),Color(0xFF0D1017))))
    drawRect(Brush.radialGradient(listOf(Color(0xFF202532).copy(alpha=.32f),Color.Transparent),center=Offset(size.width*.24f,size.height*.12f),radius=size.width*.9f))
}

@Composable internal fun Apex642DrawerRow(icon:Apex646Glyph,title:String,onClick:()->Unit){
    val scale=apex646DrawerScale()
    val display=if(title.startsWith("Yapay zekâ "))title.replace("Yapay zekâ ","Yapay zekâ\n") else title
    Row(Modifier.fillMaxWidth().heightIn(min=47.dp*scale).clickable(onClick=onClick)
        .semantics{contentDescription=title}.padding(horizontal=19.dp*scale,vertical=8.dp*scale),
        verticalAlignment=Alignment.CenterVertically){
        Apex646Icon(icon,Modifier.size(25.dp*scale));Spacer(Modifier.width(17.dp*scale))
        Text(display,style=apex646DrawerTextStyle(19f*scale),modifier=Modifier.weight(1f))
    }
}
@Composable internal fun Apex642MenuDivider(){
    HorizontalDivider(Modifier.padding(horizontal=12.dp*apex646DrawerScale()),color=Color(0xFF252A34).copy(alpha=.85f),thickness=.65.dp)
}

/** The original geometric ΛPΞX wordmark; real vector strokes, no device font. */
@Composable internal fun Apex644Wordmark(modifier:Modifier=Modifier){
    val unit=apex646DrawerScale()
    Canvas(modifier.width(104.dp*unit).height(28.dp*unit).semantics{contentDescription="APEX"}){
        val scale=minOf(size.width/108f,size.height/28f)
        val y=(size.height-28f*scale)/2
        fun p(x:Float,v:Float)=Offset(x*scale,y+v*scale)
        val stroke=Stroke(width=3.4f*scale,cap=StrokeCap.Butt,join=StrokeJoin.Miter)
        fun line(x1:Float,y1:Float,x2:Float,y2:Float)=drawLine(TextMain,p(x1,y1),p(x2,y2),3.4f*scale,StrokeCap.Butt)
        drawPath(Path().apply{moveTo(p(3f,23f).x,p(3f,23f).y);lineTo(p(12f,5f).x,p(12f,5f).y);lineTo(p(21f,23f).x,p(21f,23f).y)},TextMain,style=stroke)
        drawPath(Path().apply{moveTo(p(31f,23f).x,p(31f,23f).y);lineTo(p(31f,5f).x,p(31f,5f).y);lineTo(p(44f,5f).x,p(44f,5f).y);quadraticBezierTo(p(51f,5f).x,p(51f,5f).y,p(51f,10f).x,p(51f,10f).y);quadraticBezierTo(p(51f,15f).x,p(51f,15f).y,p(44f,15f).x,p(44f,15f).y);lineTo(p(31f,15f).x,p(31f,15f).y)},TextMain,style=stroke)
        line(60f,5f,76f,5f);line(60f,14f,76f,14f);line(60f,23f,76f,23f)
        line(87f,5f,105f,23f);line(105f,5f,87f,23f)
    }
}

/** Measure the same bundled font actually drawn. The real full name is never split into two lines. */
@Composable internal fun Apex644FooterName(name:String,modifier:Modifier=Modifier,targetSp:Float=21f){
    val scale=apex646DrawerScale()
    BoxWithConstraints(modifier){
        val density=LocalDensity.current
        val measure=rememberTextMeasurer()
        val target=targetSp*scale
        val maxPx=with(density){(maxWidth-2.dp).toPx()}.coerceAtLeast(1f)
        val width=measure.measure(name,style=apex646DrawerTextStyle(target),maxLines=1,softWrap=false).size.width.coerceAtLeast(1)
        val fit=(target*(maxPx/width).coerceAtMost(1f)).coerceAtLeast(8f)
        Text(name,style=apex646DrawerTextStyle(fit),maxLines=1,softWrap=false,overflow=TextOverflow.Ellipsis)
    }
}
