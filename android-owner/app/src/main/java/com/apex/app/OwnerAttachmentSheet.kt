package com.apex.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun normalizeManagerAlias(value:String)=value.trim().filter{!it.isISOControl()}.take(30)
internal fun ownerDisplayName(name:String?,verifiedOwner:Boolean)=name?.trim()?.takeIf{it.isNotEmpty()}?:if(verifiedOwner)"Fatih Koç" else null
internal fun ownerActiveTaskCount(tasks:List<OwnerTaskView>)=tasks.count{it.status=="running"||it.status=="queued"}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun OwnerAttachmentSheet(onClose:()->Unit,onCamera:()->Unit,onPhotos:()->Unit,onFiles:()->Unit,onText:()->Unit,onExtensions:(()->Unit)?,onTools:()->Unit,managerName:String){
    ModalBottomSheet(onDismissRequest=onClose,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=CardColor,contentColor=TextMain,shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),dragHandle={Box(Modifier.padding(top=8.dp,bottom=12.dp).width(36.dp).height(5.dp).background(CardBorder,RoundedCornerShape(50)))}){
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal=12.dp).padding(bottom=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                data class Tile(val title:String,val icon:ImageVector,val action:()->Unit)
                listOf(Tile("Kamera",Icons.Outlined.CameraAlt,onCamera),Tile("Fotoğraflar",Icons.Outlined.Image,onPhotos),Tile("Dosyalar",Icons.Outlined.InsertDriveFile,onFiles)).forEach{tile->
                    Surface(modifier=Modifier.weight(1f).height(92.dp),color=ApexCanvas,shape=RoundedCornerShape(20.dp),onClick=tile.action){
                        Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){Icon(tile.icon,null,tint=TextMain,modifier=Modifier.size(26.dp));Spacer(Modifier.height(8.dp));Text(tile.title,color=TextMain,fontSize=14.sp)}
                    }
                }
            }
            Text("Fotoğraflar ve videolar · en fazla 20",fontSize=12.sp,color=TextMuted,modifier=Modifier.padding(horizontal=6.dp))
            TextButton(onClick=onText,modifier=Modifier.fillMaxWidth()){Text("Metin dosyasını mesaja ekle")}
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                if(onExtensions!=null)OutlinedButton(onClick=onExtensions,modifier=Modifier.weight(1f)){Text("Eklentiler")}
                OutlinedButton(onClick=onTools,modifier=Modifier.weight(1f)){Text("Diğer araçlar",maxLines=1)}
            }
        }
    }
}
