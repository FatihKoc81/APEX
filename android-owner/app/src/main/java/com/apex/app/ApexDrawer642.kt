package com.apex.app
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun Apex642DrawerRow(icon:ImageVector,title:String,onClick:()->Unit){
    Row(Modifier.fillMaxWidth().clickable(onClick=onClick).padding(horizontal=18.dp,vertical=13.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(icon,null,tint=Apex642Lavender,modifier=Modifier.size(25.dp));Spacer(Modifier.width(15.dp))
        Text(title,color=TextMain,fontSize=18.sp,fontWeight=FontWeight.SemiBold,lineHeight=22.sp)
    }
}
@Composable internal fun Apex642MenuDivider(){HorizontalDivider(Modifier.padding(horizontal=13.dp),color=Color(0xFF242834),thickness=.7.dp)}
