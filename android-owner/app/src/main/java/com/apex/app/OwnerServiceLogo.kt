package com.apex.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val googleBlue=Color(0xFF4285F4)
private val googleGreen=Color(0xFF34A853)
private val googleYellow=Color(0xFFFBBC05)
private val googleRed=Color(0xFFEA4335)
private val githubMark=PathParser().parsePathString("M12 .75C5.78.75.75 5.78.75 12c0 4.97 3.23 9.19 7.7 10.68.56.1.77-.24.77-.54 0-.27-.01-1.16-.02-2.1-3.14.68-3.8-1.33-3.8-1.33-.51-1.3-1.25-1.65-1.25-1.65-1.03-.7.08-.69.08-.69 1.13.08 1.73 1.16 1.73 1.16 1.01 1.73 2.65 1.23 3.29.94.1-.73.39-1.23.72-1.51-2.51-.29-5.15-1.25-5.15-5.56 0-1.23.44-2.24 1.16-3.03-.12-.28-.5-1.43.11-2.99 0 0 .95-.3 3.1 1.16a10.8 10.8 0 0 1 5.63 0c2.16-1.46 3.1-1.16 3.1-1.16.61 1.56.23 2.71.11 2.99.72.79 1.16 1.8 1.16 3.03 0 4.32-2.64 5.27-5.16 5.55.41.35.77 1.04.77 2.09 0 1.51-.01 2.72-.01 3.09 0 .3.2.65.78.54A11.25 11.25 0 0 0 23.25 12C23.25 5.78 18.22.75 12 .75Z").toPath()
private fun polygon(vararg xy:Float)=Path().apply{moveTo(xy[0],xy[1]);for(i in 2 until xy.size step 2)lineTo(xy[i],xy[i+1]);close()}
@Composable internal fun OwnerServiceLogo(id:String,modifier:Modifier=Modifier){
    Box(modifier,contentAlignment=Alignment.Center){
        Canvas(Modifier.fillMaxSize()){
            val factor=minOf(size.width,size.height)/24f
            scale(factor,factor,pivot=Offset.Zero){
                when(id){
                    "github"->drawPath(githubMark,Color.White)
                    "gmail"->{
                        drawRoundRect(Color.White,Offset(1f,3f),Size(22f,18f),CornerRadius(3f))
                        drawLine(googleBlue,Offset(3.5f,8f),Offset(3.5f,20f),3.5f,StrokeCap.Round)
                        drawLine(googleGreen,Offset(20.5f,8f),Offset(20.5f,20f),3.5f,StrokeCap.Round)
                        drawLine(googleRed,Offset(3.5f,6.2f),Offset(12f,12.5f),3.5f,StrokeCap.Round)
                        drawLine(googleRed,Offset(12f,12.5f),Offset(20.5f,6.2f),3.5f,StrokeCap.Round)
                    }
                    "drive"->{
                        drawPath(polygon(8f,2f,15f,2f,21.5f,13f,14.5f,13f),googleYellow)
                        drawPath(polygon(8f,2f,1f,14.8f,4.7f,21f,11.7f,8.8f),googleGreen)
                        drawPath(polygon(4.7f,21f,19.4f,21f,23f,14.8f,8.2f,14.8f),googleBlue)
                    }
                    "calendar"->{
                        drawRoundRect(googleBlue,Offset(2f,2f),Size(20f,20f),CornerRadius(3f))
                        drawRect(Color.White,Offset(5f,6f),Size(14f,13f))
                        drawPath(polygon(17.5f,22f,22f,17.5f,17.5f,17.5f),googleRed)
                        drawRect(googleYellow,Offset(2f,2f),Size(5f,3f));drawRect(googleGreen,Offset(17f,2f),Size(5f,3f))
                    }
                    "docs","sheets","slides"->{
                        val accent=when(id){"docs"->googleBlue;"sheets"->googleGreen;else->googleYellow}
                        drawPath(polygon(4f,1f,15f,1f,21f,7f,21f,23f,4f,23f),accent)
                        drawPath(polygon(15f,1f,15f,7f,21f,7f),Color.White.copy(alpha=.65f))
                        when(id){
                            "docs"->{for(y in listOf(11f,14f,17f))drawLine(Color.White,Offset(8f,y),Offset(17f,y),1.4f,StrokeCap.Round)}
                            "sheets"->{drawRect(Color.White,Offset(7.5f,10f),Size(10f,8f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.2f));drawLine(Color.White,Offset(12.5f,10f),Offset(12.5f,18f),1f);drawLine(Color.White,Offset(7.5f,14f),Offset(17.5f,14f),1f)}
                            else->drawRect(Color.White,Offset(7.5f,10f),Size(10f,8f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.6f))
                        }
                    }
                    "whatsapp"->{drawCircle(Color(0xFF25D366),11f,Offset(12f,12f));drawPath(polygon(3f,20f,2f,23f,7f,21f),Color(0xFF25D366));drawArc(Color.White,20f,300f,false,Offset(5f,5f),Size(14f,14f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.5f));drawLine(Color.White,Offset(8f,8f),Offset(10f,13f),2.6f,StrokeCap.Round);drawLine(Color.White,Offset(10f,13f),Offset(15f,15f),2.6f,StrokeCap.Round)}
                    "search_console"->{drawCircle(Color(0xFF4285F4),6.5f,Offset(10f,10f),style=androidx.compose.ui.graphics.drawscope.Stroke(2.6f));drawLine(Color(0xFFFBBC04),Offset(15f,15f),Offset(20.5f,20.5f),3f,cap=StrokeCap.Round);drawLine(Color(0xFF34A853),Offset(7.5f,12f),Offset(7.5f,10f),1.8f);drawLine(Color(0xFFEA4335),Offset(10f,12f),Offset(10f,8f),1.8f);drawLine(Color(0xFF34A853),Offset(12.5f,12f),Offset(12.5f,9f),1.8f)}
                    "canva"->drawCircle(Color(0xFF13AAB8),11f,Offset(12f,12f))
                    "spotify"->{drawCircle(Color(0xFF1ED760),11f,Offset(12f,12f));for(y in listOf(8f,12f,16f))drawArc(Color(0xFF151515),205f,130f,false,Offset(4f,y-3f),Size(16f,9f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.5f,cap=StrokeCap.Round))}
                    "slack"->{for((idx,col) in listOf(Color(0xFF36C5F0),Color(0xFF2EB67D),Color(0xFFECB22E),Color(0xFFE53935)).withIndex()){val x=if(idx%2==0)3f else 13f;val y=if(idx<2)3f else 13f;drawRoundRect(col,Offset(x,y),Size(8f,8f),CornerRadius(2f))}}
                    "microsoft365"->{drawRect(Color(0xFFF25022),Offset(2f,2f),Size(9f,9f));drawRect(Color(0xFF7FBA00),Offset(13f,2f),Size(9f,9f));drawRect(Color(0xFF00A4EF),Offset(2f,13f),Size(9f,9f));drawRect(Color(0xFFFFB900),Offset(13f,13f),Size(9f,9f))}
                    "notion"->drawRoundRect(Color.White,Offset(2f,2f),Size(20f,20f),CornerRadius(3f))
                    "figma"->{drawCircle(Color(0xFFF24E1E),4f,Offset(8f,5f));drawCircle(Color(0xFFFF7262),4f,Offset(16f,5f));drawCircle(Color(0xFF4285F4),4f,Offset(8f,13f));drawCircle(Color(0xFF1ABCFE),4f,Offset(16f,13f));drawCircle(Color(0xFF0ACF83),4f,Offset(8f,21f))}
                    "todoist"->drawRoundRect(Color(0xFFE44332),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "airtable"->drawRoundRect(Color(0xFFFCB400),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "monday"->drawRoundRect(Color(0xFF6161FF),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "atlassian"->drawRoundRect(Color(0xFF2684FF),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "calendly"->drawRoundRect(Color(0xFF006BFF),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "miro"->drawRoundRect(Color(0xFFFFD02F),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "gamma"->drawRoundRect(Color(0xFF5B6CF6),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "sentry"->drawRoundRect(Color(0xFF6C5FC7),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "vercel"->drawRoundRect(Color(0xFFFFFFFF),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "netlify"->drawRoundRect(Color(0xFF05BDBA),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "supabase"->drawRoundRect(Color(0xFF3ECF8E),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "huggingface"->drawRoundRect(Color(0xFFFFD21E),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "thy"->drawRoundRect(Color(0xFFC70A0C),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "documents"->{drawPath(polygon(4f,1f,15f,1f,21f,7f,21f,23f,4f,23f),googleBlue);drawPath(polygon(15f,1f,15f,7f,21f,7f),Color.White.copy(alpha=.65f));for(y in listOf(11f,14.5f,18f))drawLine(Color.White,Offset(8f,y),Offset(17f,y),1.4f,StrokeCap.Round)}
                    "mail"->{drawRoundRect(Color(0xFF8FA2FF),Offset(1.5f,4.5f),Size(21f,15f),CornerRadius(3f));drawLine(Color(0xFF12151D),Offset(4f,7.5f),Offset(12f,13.5f),1.8f,StrokeCap.Round);drawLine(Color(0xFF12151D),Offset(12f,13.5f),Offset(20f,7.5f),1.8f,StrokeCap.Round)}
                    "maps"->{drawPath(polygon(5.4f,12.5f,18.6f,12.5f,12f,23f),googleRed);drawCircle(googleRed,7.5f,Offset(12f,9f));drawCircle(Color.White,2.9f,Offset(12f,9f))}
                    "pdf"->{drawPath(polygon(4f,1f,15f,1f,21f,7f,21f,23f,4f,23f),googleRed);drawPath(polygon(15f,1f,15f,7f,21f,7f),Color.White.copy(alpha=.65f))}
                    "share"->{drawLine(Color(0xFF8FA2FF),Offset(6f,12f),Offset(17.5f,5.5f),1.8f);drawLine(Color(0xFF8FA2FF),Offset(6f,12f),Offset(17.5f,18.5f),1.8f);for((x,y) in listOf(6f to 12f,17.5f to 5.5f,17.5f to 18.5f))drawCircle(Color(0xFF8FA2FF),3.4f,Offset(x,y))}
                    "stripe"->drawRoundRect(Color(0xFF635BFF),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "upwork"->drawRoundRect(Color(0xFF14A800),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "shop"->drawRoundRect(Color(0xFF2563EB),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "linear"->drawRoundRect(Color(0xFF5E6AD2),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "jira","confluence"->drawRoundRect(Color(0xFF2684FF),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "asana"->{drawCircle(Color(0xFFEA4335),4f,Offset(12f,6f));drawCircle(Color(0xFFEA4335),4f,Offset(6f,17f));drawCircle(Color(0xFFEA4335),4f,Offset(18f,17f))}
                    "adobe"->drawRoundRect(Color(0xFFFF0000),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "dropbox"->{drawPath(polygon(2f,7f,7f,3f,12f,7f,7f,11f),Color(0xFF0061FF));drawPath(polygon(12f,7f,17f,3f,22f,7f,17f,11f),Color(0xFF0061FF));drawPath(polygon(2f,15f,7f,11f,12f,15f,7f,19f),Color(0xFF0061FF));drawPath(polygon(12f,15f,17f,11f,22f,15f,17f,19f),Color(0xFF0061FF))}
                    "box"->drawRoundRect(Color(0xFF0061D5),Offset(2f,2f),Size(20f,20f),CornerRadius(5f))
                    "web"->{drawCircle(Color(0xFF6CA3F8),10f,Offset(12f,12f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.7f));drawLine(Color(0xFF6CA3F8),Offset(2f,12f),Offset(22f,12f),1.5f);drawOval(Color(0xFF6CA3F8),Offset(7f,2f),Size(10f,20f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.5f))}
                    "antigravity"->{
                        // Google Antigravity's recognizable multicolor arch; no fake connected badge.
                        drawLine(googleBlue,Offset(4f,19f),Offset(8f,8f),4f,StrokeCap.Round)
                        drawLine(googleGreen,Offset(8f,8f),Offset(12f,4f),4f,StrokeCap.Round)
                        drawLine(googleYellow,Offset(12f,4f),Offset(16f,8f),4f,StrokeCap.Round)
                        drawLine(googleRed,Offset(16f,8f),Offset(20f,19f),4f,StrokeCap.Round)
                    }
                }
            }
        }
        when(id){
            "calendar"->Text("31",color=googleBlue,fontSize=13.sp,fontWeight=FontWeight.Bold)
            "canva"->Text("C",color=Color.White,fontSize=17.sp,fontWeight=FontWeight.Bold)
            "notion"->Text("N",color=Color.Black,fontSize=17.sp,fontWeight=FontWeight.Bold)
            "todoist"->Text("T",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "airtable"->Text("A",color=Color.Black,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "monday"->Text("m",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "atlassian"->Text("J",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "calendly"->Text("C",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "miro"->Text("M",color=Color.Black,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "gamma"->Text("G",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "sentry"->Text("S",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "vercel"->Text("▲",color=Color.Black,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "netlify"->Text("N",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "supabase"->Text("S",color=Color.Black,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "huggingface"->Text("H",color=Color.Black,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "thy"->Text("TK",color=Color.White,fontSize=12.sp,fontWeight=FontWeight.Bold)
            "pdf"->Text("PDF",color=Color.White,fontSize=8.sp,fontWeight=FontWeight.Bold,modifier=Modifier.offset(y=4.dp))
            "stripe"->Text("S",color=Color.White,fontSize=16.sp,fontWeight=FontWeight.Bold)
            "upwork"->Text("U",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "shop"->Text("S",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "linear"->Text("L",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "jira"->Text("J",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "confluence"->Text("C",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "adobe"->Text("A",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
            "box"->Text("B",color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold)
        }
    }
}
