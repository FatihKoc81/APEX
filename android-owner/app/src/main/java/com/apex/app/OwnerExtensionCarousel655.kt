package com.apex.app

import android.content.Context
import android.provider.Settings
import android.net.Uri
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay

internal data class ExtensionSuggestion655(val id:String,val title:String,val category:String,val status:String,val website:String?=null)
internal val extensionExternal655=listOf(
    ExtensionSuggestion655("canva","Canva","Tasarım","Ayrı entegrasyon gerekli","https://www.canva.com/"),
    ExtensionSuggestion655("whatsapp","WhatsApp","Mesajlaşma","Kişisel: yalnız aç/paylaş","https://www.whatsapp.com/"),
    ExtensionSuggestion655("spotify","Spotify","Eğlence","Ayrı entegrasyon gerekli","https://open.spotify.com/"),
    ExtensionSuggestion655("slack","Slack","Mesajlaşma","Ayrı entegrasyon gerekli","https://slack.com/signin"),
    ExtensionSuggestion655("microsoft365","Microsoft 365","Dosyalar ve belgeler","Ayrı entegrasyon gerekli","https://www.microsoft365.com/"),
    ExtensionSuggestion655("notion","Notion","Dosyalar ve belgeler","Ayrı entegrasyon gerekli","https://www.notion.so/"),
    ExtensionSuggestion655("figma","Figma","Tasarım","Ayrı entegrasyon gerekli","https://www.figma.com/"),
    ExtensionSuggestion655("stripe","Stripe","İş","Ayrı entegrasyon gerekli","https://dashboard.stripe.com/"),
    ExtensionSuggestion655("upwork","Upwork","İş","Ayrı entegrasyon gerekli","https://www.upwork.com/"),
    ExtensionSuggestion655("shop","Shop","Alışveriş","Ayrı entegrasyon gerekli","https://shop.app/")
)
internal fun externalOfficialUri655(id:String):Uri {
    val s=checkNotNull(extensionExternal655.find{it.id==id});val u=Uri.parse(checkNotNull(s.website))
    require(u.scheme=="https"&&u.userInfo.isNullOrEmpty()&&u.port in setOf(-1,443))
    return u
}
internal fun extensionMotionAllowed655(c:Context):Boolean=runCatching{Settings.Global.getFloat(c.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f)>0f}.getOrDefault(false)

/** Real repeated rows, logical order stays stable; touch and system reduced-motion stop auto movement. */
@Composable internal fun OwnerExtensionCarousel655(entries:List<ExtensionSuggestion655>,onSelect:(ExtensionSuggestion655)->Unit,paused:Boolean=false,motionSample:((Int,Int,Int)->Unit)?=null){
    val context=LocalContext.current
    val motion=remember(context){extensionMotionAllowed655(context)}
    Column(verticalArrangement=Arrangement.spacedBy(5.dp),modifier=Modifier.fillMaxWidth()){
        for(row in 0..2){
            val suggestions=entries.filterIndexed{index,_->index%3==row}
            if(suggestions.isNotEmpty())key(row){
                val count=suggestions.size
                val repeated=count*1000
                val center=count*500
                val state=rememberLazyListState(center)
                var touching by remember{mutableStateOf(false)}
                val direction=if(row==1)-1f else 1f
                LaunchedEffect(state,motion,paused,row,count){
                    while(true){
                        delay(30)
                        if(motion&&!paused&&!touching&&!state.isScrollInProgress){
                            try{
                                if(state.firstVisibleItemIndex<count*10||state.firstVisibleItemIndex>repeated-count*10)
                                    state.scrollToItem(center+state.firstVisibleItemIndex%count,state.firstVisibleItemScrollOffset)
                                state.scrollBy(direction*0.85f)
                            }catch(e:CancellationException){currentCoroutineContext().ensureActive()}
                        }
                        motionSample?.invoke(row,state.firstVisibleItemIndex,state.firstVisibleItemScrollOffset)
                    }
                }
                LazyRow(state=state,horizontalArrangement=Arrangement.spacedBy(7.dp),modifier=Modifier.fillMaxWidth().semantics{contentDescription="Öneriler ${row+1}"}.pointerInput(row){
                    awaitPointerEventScope{
                        try{while(true){val event=awaitPointerEvent();touching=event.changes.any{it.pressed}}}finally{touching=false}
                    }
                }){
                    items(repeated,key={index->"suggestion-$row-$index"}){index->
                        val item=suggestions[index%count]
                        Surface(onClick={onSelect(item)},modifier=Modifier.height(34.dp).semantics{contentDescription=item.title+", "+item.status},color=CardColor,shape=RoundedCornerShape(50)){
                            Row(Modifier.fillMaxHeight().padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically){
                                OwnerServiceLogo(item.id,Modifier.size(19.dp));Spacer(Modifier.width(6.dp))
                                Text(item.title,color=TextMain,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

