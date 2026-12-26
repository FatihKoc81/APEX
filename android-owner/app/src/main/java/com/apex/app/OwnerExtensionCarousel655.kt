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

internal data class ExtensionSuggestion655(val id:String,val title:String,val category:String,val status:String,val website:String?=null,val categories:Set<String> = setOf(category),val description:String="")
internal data class OwnerPlannedExtension(val id:String,val title:String,val description:String,val categories:Set<String>,val icon:String)
internal val ownerPlannedExtensions=listOf(
    OwnerPlannedExtension("slack","Slack","Ekip mesajları, kanallar ve çalışma alanları",setOf("İş ve ekip","Mesajlaşma"),"team"),
    OwnerPlannedExtension("microsoft365","Microsoft 365","OneDrive, Outlook, Teams ve SharePoint",setOf("İş ve ekip","Dosyalar ve belgeler","E-posta"),"files"),
    OwnerPlannedExtension("notion","Notion","Notlar, belgeler ve çalışma alanları",setOf("Dosyalar ve belgeler","İş ve ekip"),"document"),
    OwnerPlannedExtension("linear","Linear","Yazılım görevleri ve proje takibi",setOf("Geliştirme","İş ve ekip"),"code"),
    OwnerPlannedExtension("jira","Jira","Proje ve iş takibi",setOf("Geliştirme","İş ve ekip"),"team"),
    OwnerPlannedExtension("confluence","Confluence","Ekip belgeleri ve bilgi bankası",setOf("Dosyalar ve belgeler","İş ve ekip"),"document"),
    OwnerPlannedExtension("asana","Asana","Görevler, projeler ve planlar",setOf("İş ve ekip"),"team"),
    OwnerPlannedExtension("canva","Canva","Tasarım, sunum ve içerik",setOf("Tasarım ve medya","Dosyalar ve belgeler"),"design"),
    OwnerPlannedExtension("figma","Figma","Tasarım ve prototip dosyaları",setOf("Tasarım ve medya"),"design"),
    OwnerPlannedExtension("adobe","Adobe","Görsel içerik ve belge araçları",setOf("Tasarım ve medya","Dosyalar ve belgeler"),"design"),
    OwnerPlannedExtension("dropbox","Dropbox","Bulut dosyaları ve klasörler",setOf("Dosyalar ve belgeler"),"files"),
    OwnerPlannedExtension("box","Box","Ekip dosyaları ve belgeler",setOf("Dosyalar ve belgeler"),"files"),
    OwnerPlannedExtension("spotify","Spotify","Müzik ve podcast bağlantısı",setOf("Tasarım ve medya","Müzik"),"music"),
    OwnerPlannedExtension("whatsapp","WhatsApp","Mesajlaşma bağlantısı",setOf("Mesajlaşma"),"chat"),
    OwnerPlannedExtension("web","Web araştırması","Güvenli arama bağlantısı",setOf("Geliştirme"),"search")
)
internal fun ownerExtensionPrimaryLabel(row:OwnerExtension,stale:Boolean):String=when{
    stale||row.status=="connection_check_failed"->"Yenile"
    row.connected||row.status=="partial"->"Yönet"
    !row.implemented->"Kurulum"
    !row.installed&&!row.available->"Ekle"
    !row.available->"Kurulum"
    row.status=="authorization_pending"->"Tamamla"
    else->"Bağla"
}
private val officialExternal655=mapOf(
    "slack" to "https://slack.com/signin", "microsoft365" to "https://www.microsoft365.com/", "notion" to "https://www.notion.so/",
    "linear" to "https://linear.app/", "jira" to "https://www.atlassian.com/software/jira", "confluence" to "https://www.atlassian.com/software/confluence",
    "asana" to "https://asana.com/", "canva" to "https://www.canva.com/", "figma" to "https://www.figma.com/", "adobe" to "https://www.adobe.com/",
    "dropbox" to "https://www.dropbox.com/", "box" to "https://www.box.com/", "spotify" to "https://open.spotify.com/", "whatsapp" to "https://www.whatsapp.com/"
)
internal val extensionExternal655=ownerPlannedExtensions.filter{it.id!="web"}.map{p->
    ExtensionSuggestion655(p.id,p.title,p.categories.first(),if(p.id=="whatsapp")"Kişisel: yalnız aç/paylaş" else "Ayrı entegrasyon gerekli",checkNotNull(officialExternal655[p.id]),p.categories,p.description)
}+listOf(
    ExtensionSuggestion655("stripe","Stripe","İş ve ekip","Ayrı entegrasyon gerekli","https://dashboard.stripe.com/",description="Ödeme ve iş hesapları"),
    ExtensionSuggestion655("upwork","Upwork","İş ve ekip","Ayrı entegrasyon gerekli","https://www.upwork.com/",description="Serbest çalışma ve iş fırsatları"),
    ExtensionSuggestion655("shop","Shop","Alışveriş","Ayrı entegrasyon gerekli","https://shop.app/",description="Mağazalar ve alışveriş")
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
                val direction=(if(row==1)-1f else 1f)*androidx.compose.ui.platform.LocalDensity.current.density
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
                        Surface(onClick={onSelect(item)},modifier=Modifier.height(34.dp).semantics{contentDescription=item.title+", "+item.status+", "+item.title+" hızlı ayrıntılar"},color=CardColor,shape=RoundedCornerShape(50)){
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

