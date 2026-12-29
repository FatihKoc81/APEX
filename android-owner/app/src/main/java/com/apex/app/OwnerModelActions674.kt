package com.apex.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Owner-only action surface. The model list remains independently scrollable. */
@Composable
internal fun OwnerModelActions674(teamEnabled:Boolean,onTeam:()->Unit,onAntigravity:()->Unit,onTools:()->Unit,onConnections:()->Unit) {
    Column(Modifier.fillMaxWidth().padding(top=5.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            OwnerModelAction674("Ekibe iş ver",null,Icons.Default.Tune,Modifier.weight(1f),teamEnabled,onTeam)
            OwnerModelAction674("Google Antigravity","Ajan çalışma alanı",Icons.Default.AutoAwesome,Modifier.weight(1f),teamEnabled,onAntigravity)
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            OwnerModelAction674("Diğer araçlar",null,Icons.Default.Build,Modifier.weight(1f),true,onTools)
            OwnerModelAction674("Bağlantılar ve aylık sınır",null,Icons.Default.Settings,Modifier.weight(1f),true,onConnections)
        }
    }
}
@Composable
private fun OwnerModelAction674(title:String,subtitle:String?,icon:ImageVector,modifier:Modifier,enabled:Boolean,onClick:()->Unit) {
    val label=if(subtitle==null)title else "$title · $subtitle"
    Surface(onClick=onClick,enabled=enabled,
        modifier=modifier.height(84.dp).semantics { contentDescription=label },
        color=Color(0xFF222731),shape=RoundedCornerShape(14.dp),
        border=BorderStroke(1.dp,if(enabled)Color(0xFF414B61)else Color(0xFF303540))) {
        Column(Modifier.fillMaxSize().padding(horizontal=7.dp,vertical=7.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
            Icon(icon,null,tint=Color(0xFFB8C8EE).copy(alpha=if(enabled)1f else .45f),modifier=Modifier.size(19.dp))
            Spacer(Modifier.height(4.dp))
            Text(title,color=Color(0xFFF1F3FA).copy(alpha=if(enabled)1f else .55f),fontSize=12.sp,lineHeight=14.sp,fontWeight=FontWeight.SemiBold,textAlign=TextAlign.Center)
            if(subtitle!=null)Text(subtitle,color=Color(0xFFB5BFCE).copy(alpha=if(enabled)1f else .55f),fontSize=10.sp,lineHeight=12.sp,textAlign=TextAlign.Center)
        }
    }
}
