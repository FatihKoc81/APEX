package com.apex.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CopyAll
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Owner request 2027-01-01 (704): like Claude's own chat, holding a message selects text with handles and opens
// Yanıtla, Kopyala (the selected part), Mesajı kopyala (all of it), Tümünü seç and Paylaş.
// The menu is drawn inside the chat area, not in a separate window, so the system's copy bar never covers it.

/** First line of a quoted reply; long messages are shortened so the draft stays readable. */
internal fun replyQuote704(text:String):String{
    val one=messageShareText(text).lines().map{it.trim()}.filter{it.isNotEmpty()}.joinToString(" ")
    val cut=if(one.length>160)one.take(159).trimEnd()+"…" else one
    return if(cut.isEmpty())"" else "> $cut\n"
}

internal class MessageMenuHost704{
    internal class Shown(val owner:Any,val rect:Rect,val text:String,val copy:(()->Unit)?,val selectAll:(()->Unit)?,val reply:((String)->Unit)?,val release:()->Unit)
    var shown by mutableStateOf<Shown?>(null)
    fun close(){shown?.release?.invoke();shown=null}
}

private class MessageToolbar704(val host:MessageMenuHost704):TextToolbar{
    var text=""; var reply:((String)->Unit)?=null; var release:()->Unit={}
    override val status:TextToolbarStatus get()=if(host.shown?.owner===this)TextToolbarStatus.Shown else TextToolbarStatus.Hidden
    override fun showMenu(rect:Rect,onCopyRequested:(()->Unit)?,onPasteRequested:(()->Unit)?,onCutRequested:(()->Unit)?,onSelectAllRequested:(()->Unit)?){
        host.shown=MessageMenuHost704.Shown(this,rect,text,onCopyRequested,onSelectAllRequested,reply,release)
    }
    override fun hide(){if(host.shown?.owner===this)host.shown=null}
}

/** Wraps one message: its text becomes selectable and a long press opens the message menu. */
@Composable internal fun MessageSelection704(host:MessageMenuHost704,text:String,onReply:((String)->Unit)?,content:@Composable ()->Unit){
    var epoch by remember{mutableIntStateOf(0)}
    val bar=remember(host){MessageToolbar704(host)}
    bar.text=text;bar.reply=onReply;bar.release={epoch++}
    DisposableEffect(bar){onDispose{bar.hide()}}
    CompositionLocalProvider(LocalTextToolbar provides bar){key(epoch){content()}}
}

/** The owner's own sent message, selectable like the answers. */
@Composable internal fun UserMessageBubble704(host:MessageMenuHost704,text:String,onReply:((String)->Unit)?){
    MessageSelection704(host,text,onReply){
        Surface(color=CardColor,shape=RoundedCornerShape(20.dp)){
            SelectionContainer{Text(text,color=TextMain,fontSize=16.sp,modifier=Modifier.padding(horizontal=15.dp,vertical=10.dp))}
        }
    }
}

/** Put last inside the Box that holds the chat list. */
@Composable internal fun MessageMenuLayer704(host:MessageMenuHost704){
    val shown=host.shown
    var origin by remember{mutableStateOf(Offset.Zero)}
    Box(Modifier.fillMaxSize().onGloballyPositioned{origin=it.positionInRoot()}){
        if(shown==null)return@Box
        val context=LocalContext.current
        // A tap anywhere else closes the menu and clears the selection.
        Box(Modifier.fillMaxSize().pointerInput(shown){awaitEachGesture{awaitFirstDown(requireUnconsumed=false);host.close()}})
        val gap=with(LocalDensity.current){12.dp.roundToPx()};val handles=with(LocalDensity.current){34.dp.roundToPx()}
        Layout(content={
            Surface(color=Color(0xFF2B2D34),shape=RoundedCornerShape(16.dp),shadowElevation=10.dp,modifier=Modifier.width(230.dp)){
                Column(Modifier.padding(vertical=6.dp)){
                    shown.reply?.let{r->MenuRow704(Icons.AutoMirrored.Outlined.Reply,"Yanıtla"){host.close();r(replyQuote704(shown.text))}}
                    shown.copy?.let{c->MenuRow704(Icons.Outlined.ContentCopy,"Kopyala"){c();host.close();android.widget.Toast.makeText(context,"Kopyalandı",android.widget.Toast.LENGTH_SHORT).show()}}
                    MenuRow704(Icons.Outlined.CopyAll,"Mesajı kopyala"){host.close();copyMessage703(context,shown.text)}
                    shown.selectAll?.let{s->MenuRow704(Icons.Outlined.SelectAll,"Tümünü seç"){host.shown=null;s()}}
                    MenuRow704(Icons.Outlined.Share,"Paylaş"){host.close();shareMessage703(context,shown.text)}
                }
            }
        }){m,c->
            val p=m.first().measure(c.copy(minWidth=0,minHeight=0))
            val r=shown.rect.translate(-origin)
            val x=(r.center.x.toInt()-p.width/2).coerceIn(gap,(c.maxWidth-p.width-gap).coerceAtLeast(gap))
            val above=r.top.toInt()-p.height-gap
            val below=r.bottom.toInt()+handles
            val y=when{above>=gap->above;below+p.height<=c.maxHeight-gap->below;else->((c.maxHeight-p.height)/2)}.coerceAtLeast(0)
            layout(c.maxWidth,c.maxHeight){p.place(x,y)}
        }
    }
}

@Composable private fun MenuRow704(icon:ImageVector,label:String,onClick:()->Unit){
    Row(Modifier.fillMaxWidth().clickable(onClick=onClick).padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
        Icon(icon,null,tint=TextMain,modifier=Modifier.size(20.dp));Spacer(Modifier.width(14.dp));Text(label,color=TextMain,fontSize=15.sp)
    }
}
