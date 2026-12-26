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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun normalizeManagerAlias(value:String)=value.trim().filter{!it.isISOControl()}.take(30)
internal fun ownerDisplayName(name:String?,verifiedOwner:Boolean)=name?.trim()?.takeIf{it.isNotEmpty()}?:if(verifiedOwner)"Fatih Koç" else null
internal fun ownerActiveTaskCount(tasks:List<OwnerTaskView>)=tasks.count{it.status=="running"||it.status=="queued"}

/** Final approved layout: only three attachment tiles, slightly shorter than Test641. */
internal const val OWNER_ATTACH_CONTENT_HEIGHT_DP=154
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun OwnerAttachmentSheet(onClose:()->Unit,onCamera:()->Unit,onPhotos:()->Unit,onFiles:()->Unit){
    ModalBottomSheet(onDismissRequest=onClose,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=ColorSheet642,contentColor=TextMain,shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),dragHandle={Box(Modifier.padding(top=8.dp,bottom=10.dp).width(42.dp).height(5.dp).background(Apex642Lavender.copy(alpha=.6f),RoundedCornerShape(50)))}){
        Column(Modifier.fillMaxWidth().navigationBarsPadding().height(OWNER_ATTACH_CONTENT_HEIGHT_DP.dp).padding(horizontal=15.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Text("Sohbete ekle",color=TextMain,fontSize=19.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(bottom=2.dp))
            Text("Dosya / ZIP: 50 MB",color=TextMain,fontSize=12.sp,modifier=Modifier.padding(bottom=10.dp))
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                data class Tile(val title:String,val icon:ImageVector,val action:()->Unit,val hint:String)
                listOf(Tile("Kamera",Icons.Outlined.CameraAlt,onCamera,"Kamera"),Tile("Fotoğraflar",Icons.Outlined.Image,onPhotos,"Fotoğraflar ve videolar, en fazla 20"),Tile("Dosyalar",Icons.Outlined.InsertDriveFile,onFiles,"Dosyalar · ZIP ve normal 50 MB")).forEach{tile->
                    Surface(modifier=Modifier.weight(1f).height(92.dp).semantics{contentDescription=tile.hint},color=CardColor,shape=RoundedCornerShape(16.dp),onClick=tile.action){
                        Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                            Icon(tile.icon,null,tint=Apex642Lavender,modifier=Modifier.size(30.dp))
                            Spacer(Modifier.height(8.dp));Text(tile.title,color=TextMain,fontSize=14.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
private val ColorSheet642=androidx.compose.ui.graphics.Color(0xFF15161A)
