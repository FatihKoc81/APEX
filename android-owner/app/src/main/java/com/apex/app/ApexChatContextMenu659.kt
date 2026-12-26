package com.apex.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

internal data class OwnerChatMeta659(val title:String?=null,val pinned:Boolean=false)
internal fun normalizeChatTitle659(value:String?):String?=value?.replace(Regex("[\\p{Cntrl}\\s]+")," ")?.trim()?.take(80)?.takeIf{it.isNotBlank()}
internal fun ownerChatTitle659(chat:MemberChat,drafts:Map<String,String>,metadata:Map<String,OwnerChatMeta659>)=
    metadata[chat.id]?.title?:ownerHistoryTitle(chat,drafts)
internal fun ownerChatSort659(rows:List<MemberChat>,active:String,metadata:Map<String,OwnerChatMeta659>):List<MemberChat> =
    rows.asReversed().sortedWith(compareByDescending<MemberChat>{metadata[it.id]?.pinned==true}.thenByDescending{it.id==active})
internal fun encodeChatMetadata659(metadata:Map<String,OwnerChatMeta659>):JSONObject=JSONObject().also{json->
    metadata.entries.filter{it.key.matches(Regex("[A-Za-z0-9-]{8,64}"))&&(it.value.pinned||normalizeChatTitle659(it.value.title)!=null)}.takeLast(128).forEach{(id,meta)->
        json.put(id,JSONObject().put("title",normalizeChatTitle659(meta.title)).put("pinned",meta.pinned))
    }
}
internal fun decodeChatMetadata659(json:JSONObject?):Map<String,OwnerChatMeta659>{
    if(json==null)return emptyMap()
    return json.keys().asSequence().take(128).mapNotNull{id->
        if(!id.matches(Regex("[A-Za-z0-9-]{8,64}")))return@mapNotNull null
        val obj=json.optJSONObject(id)?:return@mapNotNull null
        val meta=OwnerChatMeta659(normalizeChatTitle659(obj.optString("title").takeUnless{it=="null"}),obj.optBoolean("pinned"))
        if(meta.title==null&&!meta.pinned)null else id to meta
    }.toMap()
}
/** Only a never-sent local queue or the first pre-network persistence failure can be cleared in the same confirmation. */
internal fun localChatDeleteSafe659(entry:OwnerDispatchEntry):Boolean=
    (entry.status in setOf("queued","retry")&&entry.attempts==0)||
        (entry.status=="retry"&&entry.attempts==1&&entry.error=="Yerel kayıt alınamadığı için gönderilmedi.")

@Composable internal fun ApexChatContextMenu659(expanded:Boolean,pinned:Boolean,onDismiss:()->Unit,onDelete:()->Unit,onPin:()->Unit,onRename:()->Unit){
    val red=Color(0xFFFF6868)
    DropdownMenu(expanded=expanded,onDismissRequest=onDismiss,modifier=Modifier.width(240.dp),
        shape=RoundedCornerShape(20.dp),containerColor=Color(0xFF2D2D2D),border=BorderStroke(.75.dp,Color(0xFF484848))){
        DropdownMenuItem(text={Text("Sil",color=red,fontSize=16.sp)},leadingIcon={Icon(Icons.Outlined.Delete,null,tint=red)},onClick=onDelete)
        DropdownMenuItem(text={Text(if(pinned)"Sabitlemeyi kaldır" else "Sabitle",color=Color.White,fontSize=16.sp)},leadingIcon={Icon(Icons.Outlined.PushPin,null,tint=Color.White)},onClick=onPin)
        DropdownMenuItem(text={Text("Yeniden adlandır",color=Color.White,fontSize=16.sp)},leadingIcon={Icon(Icons.Outlined.Edit,null,tint=Color.White)},onClick=onRename)
    }
}
