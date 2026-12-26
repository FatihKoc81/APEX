package com.apex.app
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun Apex642DrawerRow(icon:ImageVector,title:String,onClick:()->Unit){
    Row(Modifier.fillMaxWidth().clickable(onClick=onClick).padding(horizontal=18.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(icon,null,tint=Apex642Lavender,modifier=Modifier.size(25.dp));Spacer(Modifier.width(15.dp))
        Text(title,color=TextMain,fontSize=17.sp,fontWeight=FontWeight.SemiBold,lineHeight=21.sp)
    }
}
@Composable internal fun Apex642MenuDivider(){HorizontalDivider(Modifier.padding(horizontal=13.dp),color=Color(0xFF242834),thickness=.7.dp)}

/** Open A, three independent E strokes and angular X; semantic label stays APEX. */
@Composable internal fun Apex644Wordmark(modifier:Modifier=Modifier){
    Canvas(modifier.width(108.dp).height(28.dp).semantics{contentDescription="APEX"}){
        val scale=minOf(size.width/108f,size.height/28f)
        val y=(size.height-28f*scale)/2
        fun p(x:Float,v:Float)=Offset(x*scale,y+v*scale)
        fun line(x1:Float,y1:Float,x2:Float,y2:Float)=drawLine(TextMain,p(x1,y1),p(x2,y2),3.4f*scale,StrokeCap.Square)
        line(3f,23f,12f,5f);line(12f,5f,21f,23f)
        line(31f,23f,31f,5f);line(31f,5f,44f,5f);line(44f,5f,49f,9f);line(49f,9f,49f,12f);line(49f,12f,44f,15f);line(44f,15f,31f,15f)
        line(60f,5f,76f,5f);line(60f,14f,76f,14f);line(60f,23f,76f,23f)
        line(87f,5f,105f,23f);line(105f,5f,87f,23f)
    }
}

/** Keep footer on one baseline, reducing size only as needed; full name remains accessible. */
@Composable internal fun Apex644FooterName(name:String,modifier:Modifier=Modifier){
    BoxWithConstraints(modifier){
        val density=LocalDensity.current
        val measure=rememberTextMeasurer()
        val target=18.sp
        val maxPx=with(density){maxWidth.toPx()}.coerceAtLeast(1f)
        val width=measure.measure(name,style=TextStyle(fontSize=target,fontWeight=FontWeight.SemiBold),maxLines=1,softWrap=false).size.width.coerceAtLeast(1)
        val fit=(18f*(maxPx/width).coerceAtMost(1f)).coerceAtLeast(11f)
        Text(name,color=TextMain,fontSize=fit.sp,fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false,overflow=TextOverflow.Ellipsis)
    }
}
