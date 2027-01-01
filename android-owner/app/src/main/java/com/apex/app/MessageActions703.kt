package com.apex.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Owner request 2027-01-01: holding a sent message offers Kopyala and Paylaş; an answer has the same two buttons under it.
internal const val MESSAGE_SHARE_LIMIT=100_000
internal fun messageShareText(text:String)=text.trim().take(MESSAGE_SHARE_LIMIT)

internal fun copyMessage703(context:Context,text:String):Boolean=runCatching{
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("APEX",messageShareText(text)))
}.isSuccess.also{Toast.makeText(context,if(it)"Kopyalandı" else "Kopyalanamadı",Toast.LENGTH_SHORT).show()}

internal fun shareMessage703(context:Context,text:String){
    val send=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,messageShareText(text))
    runCatching{context.startActivity(Intent.createChooser(send,"Paylaş").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
        .onFailure{Toast.makeText(context,"Paylaşılacak uygulama bulunamadı.",Toast.LENGTH_SHORT).show()}
}

/** The owner's own sent message: a long press opens Kopyala / Paylaş. */
@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun UserMessageBubble703(text:String){
    val context=LocalContext.current
    var menu by remember{mutableStateOf(false)}
    Box{
        Surface(color=CardColor,shape=RoundedCornerShape(20.dp),modifier=Modifier
            .combinedClickable(onClickLabel=null,onLongClickLabel="Mesaj seçenekleri",onClick={},onLongClick={menu=true})){
            Text(text,color=TextMain,fontSize=16.sp,modifier=Modifier.padding(horizontal=15.dp,vertical=10.dp))
        }
        DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
            DropdownMenuItem(text={Text("Kopyala")},leadingIcon={Icon(Icons.Outlined.ContentCopy,null)},onClick={menu=false;copyMessage703(context,text)})
            DropdownMenuItem(text={Text("Paylaş")},leadingIcon={Icon(Icons.Outlined.Share,null)},onClick={menu=false;shareMessage703(context,text)})
        }
    }
}

/** Under a model answer: the answer text stays selectable, and these two buttons copy or share all of it. */
@Composable internal fun AnswerActions703(text:String){
    val context=LocalContext.current
    Row(horizontalArrangement=Arrangement.spacedBy(2.dp)){
        IconButton(onClick={copyMessage703(context,text)},modifier=Modifier.size(36.dp)){Icon(Icons.Outlined.ContentCopy,"Yanıtı kopyala",tint=TextMuted,modifier=Modifier.size(18.dp))}
        IconButton(onClick={shareMessage703(context,text)},modifier=Modifier.size(36.dp)){Icon(Icons.Outlined.Share,"Yanıtı paylaş",tint=TextMuted,modifier=Modifier.size(18.dp))}
    }
}
