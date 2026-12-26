package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class OwnerExtension(val id:String,val title:String,val description:String,val implemented:Boolean,
    val installed:Boolean=false,val enabled:Boolean=false,val available:Boolean=false,val connected:Boolean=false,val status:String="unknown")
internal val ownerExtensionCatalog=listOf(
    OwnerExtension("github","GitHub","Depolar, dallar ve yetkili aday değişiklikleri",true),
    OwnerExtension("gmail","Gmail","Konu ve tarih · yalnız okuma",true),
    OwnerExtension("calendar","Google Takvim","Yaklaşan etkinlikler · yalnız okuma",true),
    OwnerExtension("antigravity","Google Antigravity","Doğrulanmış ücretsiz uzman çalışma ortamı",true),
    OwnerExtension("drive","Google Drive","Dosya adıyla arama · yalnız metadata",true),
    OwnerExtension("docs","Google Dokümanlar","Seçilen belge metni · yalnız okuma",true),
    OwnerExtension("sheets","Google E-Tablolar","Seçilen hücre aralığı · yalnız okuma",true),
    OwnerExtension("slides","Google Slaytlar","Seçilen sunum metni · yalnız okuma",true),
    OwnerExtension("web","Web araştırması","Ayrı güvenli arama bağlantısı gerekli",false)
)
internal data class OwnerExtensionsState(val revision:Int,val items:List<OwnerExtension>)
internal fun parseOwnerExtensions(json:JSONObject):OwnerExtensionsState{
    val revision=json.getInt("revision");require(revision>=0);val rows=json.getJSONArray("extensions");require(rows.length()<=30)
    val known=ownerExtensionCatalog.associateBy{it.id};val seen=mutableSetOf<String>()
    val parsed=(0 until rows.length()).mapNotNull{i->
        val r=rows.optJSONObject(i)?:return@mapNotNull null;val spec=known[r.optString("id")]?:return@mapNotNull null
        require(seen.add(spec.id));val installed=r.optBoolean("installed");val implemented=spec.implemented&&r.optBoolean("implemented")
        val enabled=installed&&implemented&&r.optBoolean("enabled");val available=implemented&&r.optBoolean("available")
        val connected=enabled&&available&&r.optBoolean("connected");val partial=enabled&&available&&spec.id=="github"&&r.optBoolean("partial")
        val extra=r.optString("status").takeIf{it in setOf("connection_check_failed","authorization_pending","reauthorization_required")};val status=when{!installed->"catalog";!implemented->"integration_required";!enabled->"disabled";connected->"connected";partial->"partial";extra!=null->extra;available->"authorization_required";else->"configuration_required"}
        spec.copy(implemented=implemented,installed=installed,enabled=enabled,available=available,connected=connected,status=status)
    }
    require(parsed.size==known.size);return OwnerExtensionsState(revision,parsed)
}
internal fun ownerExtensionStatus(row:OwnerExtension)=when(row.status){
    "catalog"->"Kataloğa eklenebilir";"integration_required"->"Entegrasyon gerekli";"disabled"->"Kapalı";"connected"->"Bağlı";
    "partial"->"Kısmi bağlantı · yetkili GitHub kapsamı bağlı";"authorization_required"->"Yetkilendirme gerekli";"configuration_required"->"Sunucu kurulumu gerekli";"connection_check_failed"->"Bağlantı denetimi başarısız";"authorization_pending"->"Resmî izin bekleniyor";"reauthorization_required"->"İzin süresi doldu veya kaldırıldı";else->"Durum doğrulanmadı"
}
internal fun ownerExtensionControl(row:OwnerExtension,action:String):Boolean=when(action){
    "install"->!row.installed;"remove"->row.installed;"enable"->row.installed&&row.implemented&&!row.enabled;
    "disable"->row.installed&&row.enabled;else->false
}
internal fun ownerGoogleExtensionUri(raw:String,gmail:Boolean,calendar:Boolean):Uri {
    require(gmail||calendar);val u=Uri.parse(raw)
    require(u.scheme=="https"&&u.host=="accounts.google.com"&&u.path=="/o/oauth2/v2/auth"&&u.port in setOf(-1,443)&&u.userInfo.isNullOrEmpty())
    require(u.getQueryParameter("redirect_uri")=="https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/personal/oauth/callback"&&u.getQueryParameter("code_challenge_method")=="S256")
    val requested=setOf("openid","email")+(if(gmail)setOf("https://www.googleapis.com/auth/gmail.metadata")else emptySet())+(if(calendar)setOf("https://www.googleapis.com/auth/calendar.events.readonly")else emptySet())
    require(u.getQueryParameter("scope").orEmpty().split(" ").toSet()==requested)
    return u
}
internal val ownerGoogleFileScopes=mapOf("drive" to "https://www.googleapis.com/auth/drive.metadata.readonly","docs" to "https://www.googleapis.com/auth/documents.readonly","sheets" to "https://www.googleapis.com/auth/spreadsheets.readonly","slides" to "https://www.googleapis.com/auth/presentations.readonly")
internal fun ownerFileExtensionUri(raw:String,id:String):Uri{
    val requested=setOf("openid","email",checkNotNull(ownerGoogleFileScopes[id]));val u=Uri.parse(raw)
    require(u.scheme=="https"&&u.host=="accounts.google.com"&&u.path=="/o/oauth2/v2/auth"&&u.port in setOf(-1,443)&&u.userInfo.isNullOrEmpty())
    require(u.getQueryParameter("redirect_uri")=="https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/extensions/google/callback"&&u.getQueryParameter("code_challenge_method")=="S256"&&u.getQueryParameter("scope").orEmpty().split(" ").toSet()==requested)
    return u
}
internal fun ownerFilePreviewId(raw:String,kind:String):String?{
    val pattern=Regex("[A-Za-z0-9_-]{10,150}");val v=raw.trim();if(pattern.matches(v))return v
    val u=runCatching{java.net.URI(v)}.getOrNull()?:return null
    if(u.scheme!="https"||u.host!="docs.google.com"||u.port !in setOf(-1,443)||u.userInfo!=null)return null
    val type=when(kind){"docs"->"document";"sheets"->"spreadsheets";"slides"->"presentation";else->return null}
    return Regex("^/"+type+"/d/([A-Za-z0-9_-]{10,150})(?:/.*)?$").matchEntire(u.path.orEmpty())?.groupValues?.get(1)
}
internal fun ownerConnectorFailureText(e:Throwable):String=when(e){
    is OwnerHttpError->when(e.code){
        "owner_auth_required"->"APEX kişisel oturumu doğrulanamadı. Test cihaz eşleştirmesini kontrol et."
        "github_device_configuration_required","personal_oauth_configuration_required","google_files_configuration_required"->"Bu bağlantının resmî sunucu kurulumu eksik. Kurulum bilgilerini aç."
        "github_device_not_connected","google_files_auth_required"->"Önce bu sağlayıcıyı resmî izin ekranından bağla."
        "github_device_expired","github_device_authorization_rejected","github_device_uncertain_reauthorize"->"GitHub cihaz izni sona erdi veya doğrulanmadı. Yeni kod gerektiğinde Bağla'ya dokun."
        "github_device_already_connected","personal_oauth_already_connected","google_files_already_connected"->"Bu kapsam zaten bağlı. Durumu yenile."
        "github_device_flow_disabled"->"GitHub uygulamanın ayarında cihazla giriş kapalı. GitHub’da Settings, Developer settings, GitHub Apps içinde APEX uygulamasını açıp Enable Device Flow kutusunu işaretle, sonra yeniden Bağla’ya dokun."
        "github_device_client_unknown"->"GitHub bu uygulama kimliğini tanımıyor. Sunucudaki GitHub kimliği yanlış ya da uygulama silinmiş."
        "github_device_transport_failed"->"GitHub şu an cevap vermedi. Biraz sonra yeniden dene."
        "bridge_unreachable","bridge_not_ready"->"GitHub bağlantını taşıyan sunucu uyanıyor. Bir dakika sonra Yenile’ye dokun."
        "github_device_busy"->"Mevcut GitHub izin işlemi sürüyor."
        "personal_oauth_revoked","google_files_auth_revoked"->"Bu izin kaldırılmış veya süresi dolmuş. Yeniden bağlayabilirsin."
        "personal_oauth_scope_mismatch","google_files_scope_mismatch"->"Resmî izin kapsamı uyuşmadı; bağlantı açılmadı."
        "extension_disabled"->"Bu eklenti kapalı. Önce aç."
        else->if(e.status==404)"Test sunucusu bu bağlantı sürümünü desteklemiyor."else if(e.status==401||e.status==403)"APEX Test oturumu veya sağlayıcı yetkisi doğrulanamadı."else"Sunucuya ulaşıldı fakat bağlantı doğrulanamadı. Yenile'ye dokun."
    }
    else->"Bağlantı denetlenemedi. İnternetini kontrol edip Yenile'ye dokun; önceki bağlantılar hazır sayılmaz."
}
private val extensionCategories=listOf("Tümü","Bağlı","Dosyalar ve belgeler","E-posta","Takvim","Geliştirme","İş ve ekip","Tasarım ve medya","Müzik","Mesajlaşma","Yapay zekâ")
private fun extensionCategory(row:OwnerExtension)=when(row.id){
    "drive","docs","sheets","slides"->"Dosyalar ve belgeler";"gmail"->"E-posta";"calendar"->"Takvim";"github"->"Geliştirme";"antigravity"->"Yapay zekâ";else->"Tümü"
}
private fun extensionSetup(id:String)=when(id){
    "github"->"APEX'e ait resmî GitHub App kurulumu ve ayrı cihaz yetkilendirmesi gerekiyor. Metadata izni kod yazma izni değildir."
    "gmail","calendar"->"Google Cloud'da ayrı APEX Test OAuth istemcisi, Gmail metadata / Takvim salt okuma API kapsamı, sahibin test hesabı ve resmî HTTPS callback kaydı gerekli. Anahtar veya şifreni sohbete yazma."
    "drive","docs","sheets","slides"->"Google Cloud'da ayrı APEX dosya ve belge OAuth istemcisi, seçilen Google API'si ve resmî HTTPS callback kaydı gerekli. Kurulunca yalnız seçtiğin kapsam için Google izin ekranı açılır."
    "antigravity"->"Resmî kişisel Free agy oturumu, kalıcı yetkili çalışma ortamı ve doğrulanmış kota/sandbox gerekli. Android uygulaması tek başına uzak çalıştırıcı oluşturmaz."
    else->"Bu bağlantı henüz desteklenmiyor."
}
private fun extensionSetupLink(id:String)=when(id){
    "github"->"https://github.com/settings/apps"
    "antigravity"->"https://antigravity.google/docs/install/?tab=cli"
    "gmail","calendar","drive","docs","sheets","slides"->"https://console.cloud.google.com/apis/credentials"
    else->null
}
/** Real connectors remain separate from a curated list of requested future services. A planned item
 * has no credential action or installed/connected state and is never added to the server parser. */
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
private data class ExtensionShortcut(val id:String,val title:String,val row:OwnerExtension?=null,val planned:OwnerPlannedExtension?=null)
private val ExtensionChipFill=Color(0xFF1A1A1A)
private val ExtensionChipStroke=Color(0xFF353535)
private val ExtensionCapsule=Color(0xFF2B2B2B)
private val ExtensionDivider=Color(0xFF242424)
private fun extensionMatches(title:String,description:String,q:String):Boolean{
    if(q.isBlank())return true
    fun n(v:String)=java.text.Normalizer.normalize(v.lowercase(java.util.Locale.forLanguageTag("tr")),java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"),"").replace('ı','i')
    return n(title+" "+description).contains(n(q.trim()))
}
@Composable private fun ExtensionLogo(id:String,planned:OwnerPlannedExtension?=null,modifier:Modifier=Modifier,small:Boolean=false){
    if(planned==null){
        Box(modifier.clip(RoundedCornerShape(if(small)7.dp else 13.dp))
            .background(if(id=="github")ExtensionChipFill else Color(0xFFF4F4F4)),contentAlignment=Alignment.Center){
            OwnerServiceLogo(id,Modifier.fillMaxSize(if(small)0.84f else 0.72f))
        }
    }else{
        // Category icon only, not an invented or misleading service trademark.
        val symbol=when(planned.icon){
            "team"->Icons.Default.Groups;"files"->Icons.Default.Folder;"document"->Icons.Default.Description
            "code"->Icons.Default.Code;"design"->Icons.Default.DesignServices;"music"->Icons.Default.MusicNote
            "chat"->Icons.Default.ChatBubbleOutline;else->Icons.Default.Search
        }
        Box(modifier.clip(RoundedCornerShape(if(small)7.dp else 13.dp)).background(ExtensionCapsule),contentAlignment=Alignment.Center){
            Icon(symbol,null,tint=TextMain,modifier=Modifier.fillMaxSize(if(small)0.70f else 0.57f))
        }
    }
}
@Composable private fun ExtensionPill(label:String,description:String,enabled:Boolean=true,onClick:()->Unit){
    Box(Modifier.heightIn(min=38.dp).widthIn(min=76.dp).clip(RoundedCornerShape(50))
        .border(1.dp,ExtensionChipStroke,RoundedCornerShape(50))
        .semantics{contentDescription=description}
        .clickable(enabled=enabled,role=Role.Button,onClick=onClick)
        .padding(horizontal=13.dp,vertical=8.dp),contentAlignment=Alignment.Center){
        Text(label,color=if(enabled)TextMain else TextMuted.copy(alpha=.60f),fontSize=14.sp,fontWeight=FontWeight.Medium,maxLines=1)
    }
}
@Composable private fun ExtensionIconButton(symbol:ImageVector,description:String,enabled:Boolean=true,onClick:()->Unit){
    Box(Modifier.size(44.dp).clip(CircleShape).background(ExtensionCapsule)
        .semantics{contentDescription=description}.clickable(enabled=enabled,role=Role.Button,onClick=onClick),
        contentAlignment=Alignment.Center){Icon(symbol,null,tint=if(enabled)TextMain else TextMuted.copy(alpha=.45f),modifier=Modifier.size(24.dp))}
}
@Composable internal fun OwnerExtensionsCatalogScreen(
    state:OwnerExtensionsState?,stale:Boolean,busy:Boolean,error:String?,
    onClose:()->Unit,onRefresh:()->Unit,onManage:()->Unit,
    onPrimary:(OwnerExtension)->Unit,onDetail:(OwnerExtension)->Unit,onPlanned:(OwnerPlannedExtension)->Unit
){
    var tab by rememberSaveable{mutableStateOf("Tümü")}
    var search by rememberSaveable{mutableStateOf("")}
    var searchFocus by remember{mutableStateOf(false)}
    val focus=LocalFocusManager.current
    val rows=(state?.items?:ownerExtensionCatalog).filter{it.id!="web"}
    val verified=!stale&&state!=null
    val connectedRows=if(verified)rows.filter{it.connected}else emptyList()
    val partialCount=if(verified)rows.count{it.status=="partial"}else 0
    val visible=rows.filter{row->
        (tab=="Tümü"||tab=="Bağlı"&&verified&&(row.connected||row.status=="partial")||tab==extensionCategory(row))&&extensionMatches(row.title,row.description,search)
    }
    val plans=ownerPlannedExtensions.filter{plan->
        (tab=="Tümü"||tab!="Bağlı"&&tab in plan.categories)&&extensionMatches(plan.title,plan.description,search)
    }
    val shortcuts=rows.map{ExtensionShortcut(it.id,it.title,row=it)}+ownerPlannedExtensions.map{ExtensionShortcut(it.id,it.title,planned=it)}
    val collapsed=searchFocus||search.isNotBlank()
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()){
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
            ExtensionIconButton(Icons.Default.Close,"Kapat",enabled=!busy,onClick=onClose)
            Spacer(Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(50)).background(ExtensionCapsule)
                .semantics{contentDescription=if(verified)"${connectedRows.size} bağlı hizmet"else"Bağlı: doğrulanamadı"}
                .clickable(role=Role.Button){tab="Bağlı";focus.clearFocus()}
                .heightIn(min=44.dp).padding(horizontal=14.dp,vertical=8.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                connectedRows.take(3).forEach{ExtensionLogo(it.id,modifier=Modifier.size(22.dp),small=true)}
                if(connectedRows.isEmpty())Icon(Icons.Default.Link,null,tint=TextMuted,modifier=Modifier.size(20.dp))
                Column{
                    Text(if(verified)"${connectedRows.size} bağlı"else"Doğrulanamadı",color=TextMain,fontSize=15.sp,fontWeight=FontWeight.Medium,maxLines=1)
                    if(partialCount>0)Text("$partialCount kısmi bağlantı",color=TextMuted,fontSize=10.sp,maxLines=1)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
            Text("Eklentiler",fontSize=29.sp,fontWeight=FontWeight.SemiBold,color=TextMain,modifier=Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(50)).background(ExtensionChipFill)
                .border(1.dp,ExtensionChipStroke,RoundedCornerShape(50)).height(42.dp).padding(horizontal=3.dp),
                verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick=onManage,enabled=!busy,modifier=Modifier.size(40.dp)){Icon(Icons.Default.Tune,"Eklenti yönetimi",tint=TextMain,modifier=Modifier.size(20.dp))}
                Box(Modifier.width(1.dp).height(22.dp).background(ExtensionChipStroke))
                IconButton(onClick=onRefresh,enabled=!busy,modifier=Modifier.size(40.dp)){Icon(Icons.Default.Refresh,"Yenile",tint=TextMain,modifier=Modifier.size(20.dp))}
            }
        }
        if(!collapsed){
            Column(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                repeat(3){line->
                    LazyRow(Modifier.fillMaxWidth(),contentPadding=PaddingValues(horizontal=16.dp),
                        horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        items(shortcuts.filterIndexed{i,_->i%3==line},key={it.id}){item->
                            Row(Modifier.height(46.dp).clip(RoundedCornerShape(50)).background(ExtensionChipFill)
                                .border(1.dp,ExtensionChipStroke,RoundedCornerShape(50))
                                .semantics{contentDescription="${item.title} hızlı ayrıntılar"}
                                .clickable(role=Role.Button){item.row?.let(onDetail)?:item.planned?.let(onPlanned)}
                                .padding(horizontal=13.dp),verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                ExtensionLogo(item.id,item.planned,Modifier.size(25.dp),small=true)
                                Text(item.title,color=TextMain,fontSize=15.sp,fontWeight=FontWeight.Medium,maxLines=1)
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=10.dp),
            horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
            extensionCategories.forEach{label->
                val selected=tab==label
                Box(Modifier.clip(RoundedCornerShape(50)).background(if(selected)Color(0xFFF3F3F3)else Color.Transparent)
                    .selectable(selected=selected,role=Role.Tab,onClick={tab=label})
                    .padding(horizontal=14.dp,vertical=10.dp),contentAlignment=Alignment.Center){
                    Text(label,color=if(selected)Color(0xFF111111)else TextMuted,fontSize=15.sp,fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Medium,maxLines=1)
                }
            }
        }
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp),color=TextMuted,trackColor=ExtensionDivider)
        if(error!=null){
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                Text(error,color=MaterialTheme.colorScheme.error,fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
                TextButton(onClick=onRefresh,enabled=!busy){Text("Yenile",color=TextMain,fontSize=12.sp)}
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(horizontal=16.dp,vertical=3.dp)){
            if(visible.isNotEmpty()){
                item(key="real-title"){Text(if(tab=="Tümü")"Buradan başlayın"else tab,color=TextMain,fontSize=17.sp,
                    fontWeight=FontWeight.Medium,modifier=Modifier.padding(top=8.dp,bottom=6.dp))}
                items(visible,key={"real-"+it.id}){row->
                    ExtensionCatalogRow(row.id,row.title,row.description,null,ownerExtensionPrimaryLabel(row,!verified),!busy,
                        onDetail={onDetail(row)},onAction={onPrimary(row)})
                }
            }
            if(plans.isNotEmpty()){
                item(key="planned-title"){
                    Column(Modifier.padding(top=if(visible.isNotEmpty())22.dp else 8.dp,bottom=6.dp)){
                        Text("Öne çıkanlar",color=TextMain,fontSize=17.sp,fontWeight=FontWeight.Medium)
                        Text("Planlanan hizmetler · henüz bağlanabilir değil",color=TextMuted,fontSize=12.sp,modifier=Modifier.padding(top=3.dp))
                    }
                }
                items(plans,key={"planned-"+it.id}){plan->
                    ExtensionCatalogRow(plan.id,plan.title,plan.description,plan,"Planlanıyor",true,
                        onDetail={onPlanned(plan)},onAction={onPlanned(plan)})
                }
            }
            if(visible.isEmpty()&&plans.isEmpty())item(key="empty"){
                Column(Modifier.fillMaxWidth().padding(vertical=36.dp),horizontalAlignment=Alignment.CenterHorizontally){
                    Icon(if(tab=="Bağlı")Icons.Default.LinkOff else Icons.Default.Search,null,tint=TextMuted,modifier=Modifier.size(36.dp))
                    Text(if(tab=="Bağlı"&&!verified)"Bağlantılar henüz doğrulanamadı"else if(tab=="Bağlı")"Henüz bağlı eklenti yok"else"Uygun eklenti bulunamadı",
                        fontSize=16.sp,color=TextMain,fontWeight=FontWeight.Medium,modifier=Modifier.padding(top=12.dp))
                    Text(if(tab=="Bağlı"&&!verified)"Durumu yenileyerek gerçek bağlantıları kontrol et."else"Başka bir kategori veya arama deneyebilirsin.",
                        fontSize=13.sp,color=TextMuted,modifier=Modifier.padding(top=6.dp),textAlign=TextAlign.Center)
                }
            }
            item(key="info"){Text("Bağlantılar yalnızca seçtiğin hizmetin resmî izin ekranı üzerinden açılır.",fontSize=12.sp,color=TextMuted,modifier=Modifier.padding(vertical=14.dp))}
        }
        Box(Modifier.fillMaxWidth().background(ApexCanvas).padding(horizontal=16.dp,vertical=10.dp)){
            BasicTextField(value=search,onValueChange={search=it.take(100)},singleLine=true,
                textStyle=TextStyle(color=TextMain,fontSize=16.sp),cursorBrush=SolidColor(TextMain),
                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),keyboardActions=KeyboardActions(onSearch={focus.clearFocus()}),
                modifier=Modifier.fillMaxWidth().onFocusChanged{searchFocus=it.isFocused}.semantics{contentDescription="Eklenti ara"},
                decorationBox={inner->
                    Row(Modifier.fillMaxWidth().heightIn(min=54.dp).clip(RoundedCornerShape(50)).background(ExtensionCapsule)
                        .border(1.dp,ExtensionChipStroke,RoundedCornerShape(50)).padding(horizontal=17.dp,vertical=8.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Icon(Icons.Default.Search,null,tint=TextMuted,modifier=Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Box(Modifier.weight(1f),contentAlignment=Alignment.CenterStart){
                            if(search.isBlank())Text("Eklenti ara",fontSize=16.sp,color=TextMuted,maxLines=1)
                            inner()
                        }
                        if(search.isNotBlank())IconButton(onClick={search=""},modifier=Modifier.size(30.dp)){Icon(Icons.Default.Close,"Aramayı temizle",tint=TextMuted,modifier=Modifier.size(18.dp))}
                    }
                })
        }
    }
}
@Composable private fun ExtensionCatalogRow(id:String,title:String,description:String,planned:OwnerPlannedExtension?,label:String,enabled:Boolean,onDetail:()->Unit,onAction:()->Unit){
    Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Row(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).semantics{contentDescription="$title ayrıntıları"}
            .clickable(role=Role.Button,onClick=onDetail),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            ExtensionLogo(id,planned,Modifier.size(44.dp))
            Column(Modifier.weight(1f)){
                Text(title,color=TextMain,fontSize=17.sp,fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(description,color=TextMuted,fontSize=13.5.sp,maxLines=2,overflow=TextOverflow.Ellipsis,lineHeight=18.sp,
                    modifier=Modifier.padding(top=3.dp))
            }
        }
        ExtensionPill(label,"$title $label",enabled,onAction)
    }
    HorizontalDivider(Modifier.padding(start=56.dp),color=ExtensionDivider)
}

@Composable internal fun OwnerExtensionsDialog(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onOpenGithub:(Boolean)->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var state by remember(session.identityKey){mutableStateOf<OwnerExtensionsState?>(null)}
    var stale by remember(session.identityKey){mutableStateOf(true)}
    var busy by remember{mutableStateOf(true)};var error by remember{mutableStateOf<String?>(null)}
    var permissionsOpen by remember(session.identityKey){mutableStateOf(false)}
    var providersOpen by remember(session.identityKey){mutableStateOf(false)}
    var managedOpen by remember(session.identityKey){mutableStateOf(false)}
    var detailId by remember(session.identityKey){mutableStateOf<String?>(null)}
    var plannedId by remember(session.identityKey){mutableStateOf<String?>(null)}
    var confirmation by remember{mutableStateOf<Pair<String,String>?>(null)}
    var setupId by remember{mutableStateOf<String?>(null)}
    var previewId by remember{mutableStateOf<String?>(null)};var fileInput by remember{mutableStateOf("")};var range by remember{mutableStateOf("A1:F20")};var previewResult by remember{mutableStateOf<JSONObject?>(null)}
    var externalPending by remember{mutableStateOf(false)}
    suspend fun reload(){state=parseOwnerExtensions(api.call("GET","/owner-test/extensions",session));stale=false}
    fun perform(refresh:Boolean=true,block:suspend ()->Unit){if(busy)return;busy=true;error=null;scope.launch{
        try{block();if(refresh)reload()}catch(e:CancellationException){throw e}catch(e:Exception){error=ownerConnectorFailureText(e);if(refresh)stale=true}finally{busy=false}
    }}
    LaunchedEffect(session.identityKey){try{reload()}catch(e:CancellationException){throw e}catch(e:Exception){error=ownerConnectorFailureText(e);stale=true}finally{busy=false}}
    // User returning from official consent refreshes the actual state; no repeated approval prompt.
    val activity=generateSequence(context){(it as? android.content.ContextWrapper)?.baseContext?.takeIf{b->b!==it}}.filterIsInstance<androidx.lifecycle.LifecycleOwner>().firstOrNull()
    if(activity!=null)DisposableEffect(activity,session.identityKey){val obs=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==androidx.lifecycle.Lifecycle.Event.ON_RESUME&&externalPending&&!busy){externalPending=false;perform{}}};activity.lifecycle.addObserver(obs);onDispose{activity.lifecycle.removeObserver(obs)}}
    suspend fun modify(id:String,action:String){val current=checkNotNull(state);val r=api.call("POST","/owner-test/extensions/"+id+"/control",session,JSONObject().put("action",action).put("revision",current.revision).put("approved",true));require(r.optBoolean("ok"));reload()}
    fun change(row:OwnerExtension,action:String){if(stale||state==null||!ownerExtensionControl(row,action))return;perform(refresh=false){modify(row.id,action)}}
    fun connect(row:OwnerExtension){
        if(stale){perform{};return}
        if(!row.available||!row.implemented){setupId=row.id;return}
        if(row.connected||row.status=="partial"){if(row.id=="github")onOpenGithub(false)else confirmation=row.id to "disconnect";return}
        if(row.status=="connection_check_failed"){perform{};return}
        perform(refresh=false){
            var r=checkNotNull(state?.items?.find{it.id==row.id})
            if(!r.installed){modify(r.id,"install");r=checkNotNull(state?.items?.find{it.id==row.id})}
            if(!r.enabled){modify(r.id,"enable");r=checkNotNull(state?.items?.find{it.id==row.id})}
            if(r.connected){return@perform}
            if(r.id=="github"){onOpenGithub(true);return@perform}
            if(r.id in setOf("gmail","calendar")){
                val g=r.id=="gmail";val c=r.id=="calendar";val x=api.call("POST","/owner-test/personal/oauth/begin",session,JSONObject().put("approved",true).put("gmail",g).put("calendar",c))
                externalPending=true;context.startActivity(Intent(Intent.ACTION_VIEW,ownerGoogleExtensionUri(x.getString("url"),g,c)))
            }else if(r.id in ownerGoogleFileScopes){
                val x=api.call("POST","/owner-test/extensions/"+r.id+"/oauth/begin",session,JSONObject().put("approved",true));externalPending=true;context.startActivity(Intent(Intent.ACTION_VIEW,ownerFileExtensionUri(x.getString("url"),r.id)))
            }else setupId=r.id
        }
    }
    fun primary(row:OwnerExtension){
        when(ownerExtensionPrimaryLabel(row,stale||state==null)){
            "Yenile"->perform{}
            "Yönet"->detailId=row.id
            "Ekle"->change(row,"install")
            else->connect(row)
        }
    }
    Dialog(onDismissRequest={if(!busy)onClose()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){
            OwnerExtensionsCatalogScreen(state,stale,busy,error,onClose,{perform{}},{managedOpen=true},
                ::primary,{detailId=it.id},{plannedId=it.id})
        }
    }
    if(managedOpen)AlertDialog(onDismissRequest={managedOpen=false},title={Text("Eklenti yönetimi")},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Her hizmetin bağlantısını ve erişim kapsamını ayrı yönetebilirsin.",color=TextMuted,style=MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick={managedOpen=false;permissionsOpen=true},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Yetkiler ve izinler")}
            OutlinedButton(onClick={managedOpen=false;providersOpen=true},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Yapay zekâ bağlantıları")}
            OutlinedButton(onClick={managedOpen=false;perform{}},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Bağlantı durumunu yenile")}
        }
    },confirmButton={TextButton(onClick={managedOpen=false}){Text("Kapat")}})
    plannedId?.let{id->ownerPlannedExtensions.firstOrNull{it.id==id}?.let{plan->
        AlertDialog(onDismissRequest={plannedId=null},title={Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            ExtensionLogo(plan.id,plan,Modifier.size(42.dp));Text(plan.title)
        }},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text(plan.description,color=TextMain)
            Text("Planlanıyor",fontWeight=FontWeight.SemiBold)
            Text("Bu hizmet şu anda APEX'te bağlı veya etkin değil. Gerçek resmî entegrasyon ve izin akışı hazır olmadan bağlanamaz; herhangi bir hesap bilgisi gönderilmez.",color=TextMuted)
        }},confirmButton={TextButton(onClick={plannedId=null}){Text("Kapat")}})
    }}
    detailId?.let{id->(state?.items?:ownerExtensionCatalog).firstOrNull{it.id==id}?.let{row->
        val verified=!stale&&state!=null
        val connected=verified&&(row.connected||row.status=="partial")
        AlertDialog(onDismissRequest={if(!busy)detailId=null},title={Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            ExtensionLogo(row.id,modifier=Modifier.size(44.dp));Text(row.title)
        }},text={Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text(row.description,color=TextMain)
            Text(if(verified)ownerExtensionStatus(row)else"Durum doğrulanmadı",color=if(connected)Color(0xFF58D79B)else TextMuted,fontWeight=FontWeight.Medium)
            if(!verified||row.status=="connection_check_failed"){
                OutlinedButton(onClick={perform{}},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Durumu yenile")}
            }else{
                if(!connected)OutlinedButton(onClick={val label=ownerExtensionPrimaryLabel(row,false);if(label=="Ekle")change(row,"install")else{detailId=null;connect(row)}},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(ownerExtensionPrimaryLabel(row,false))}
                if(connected&&row.id=="github")OutlinedButton(onClick={detailId=null;onOpenGithub(false)},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("GitHub yönetimi")}
                if(row.connected&&row.id in ownerGoogleFileScopes)OutlinedButton(onClick={detailId=null;previewId=row.id;fileInput="";range="A1:F20";previewResult=null},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(row.id=="drive")"Dosya ara"else"Önizle")}
                if(connected)TextButton(onClick={detailId=null;confirmation=row.id to "disconnect"},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Bağlantıyı kes",color=MaterialTheme.colorScheme.error)}
                if(row.installed){
                    OutlinedButton(onClick={change(row,if(row.enabled)"disable"else"enable")},enabled=!busy&&(row.enabled||row.implemented),modifier=Modifier.fillMaxWidth()){Text(if(row.enabled)"Eklentiyi kapat"else"Eklentiyi aç")}
                    TextButton(onClick={detailId=null;confirmation=row.id to "remove"},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Eklentiyi kaldır",color=MaterialTheme.colorScheme.error)}
                }
                if(!row.available)Text(extensionSetup(row.id),color=TextMuted,style=MaterialTheme.typography.bodySmall)
            }
            Text("Yerel bağlantıyı kaldırmak hesabını veya dosyalarını silmez.",color=TextMuted,style=MaterialTheme.typography.bodySmall)
        }},confirmButton={TextButton(onClick={detailId=null},enabled=!busy){Text("Kapat")}})
    }}
    setupId?.let{id->AlertDialog(onDismissRequest={setupId=null},title={Text("Bağlantı kurulumu")},text={Text(extensionSetup(id))},confirmButton={TextButton(onClick={setupId=null;extensionSetupLink(id)?.let{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(it)))}}){Text("Resmî kurulum")}},dismissButton={TextButton(onClick={setupId=null}){Text("Kapat")}})}
    confirmation?.let{(id,action)->AlertDialog(onDismissRequest={confirmation=null},title={Text(if(action=="remove")"Eklenti kaldırılsın mı?"else"Yerel bağlantı kaldırılsın mı?")},text={
        Text(when{action=="remove"->"Eklenti kapanır ve kurulu listeden çıkar. Hesap verileri veya görevler silinmez. İzinler ayrı yönetilir."
            id=="github"->"Bu Test cihazına ait GitHub katalog ve yazıcı bağlantıları yerel olarak kaldırılır. GitHub hesabı veya depolar silinmez."
            id in ownerGoogleFileScopes->"Yalnız bu eklentinin yerel izin kaydı kaldırılır; Google dosyaları silinmez."
            else->"Yalnız seçilen hizmetin yerel izni kaldırılır; diğer Google kapsamları ve hesap verileri silinmez. Google hesabından uzakta iptal etmek için Google Hesabı bağlantı ayarlarını yönet."})
    },confirmButton={TextButton(onClick={confirmation=null;if(action=="remove")state?.items?.find{it.id==id}?.let{change(it,"remove")}else perform{
        if(id=="github"){api.call("POST","/owner-test/extensions/github/disconnect",session,JSONObject().put("approved",true))}
        else if(id in ownerGoogleFileScopes)api.call("POST","/owner-test/extensions/"+id+"/disconnect",session,JSONObject().put("approved",true))
        else api.call("POST","/owner-test/personal/oauth/disconnect",session,JSONObject().put("approved",true).put("id",id))
    }}){Text("Kaldır")}},dismissButton={TextButton(onClick={confirmation=null}){Text("Vazgeç")}})}
    previewId?.let{id->AlertDialog(onDismissRequest={if(!busy){previewId=null;previewResult=null}},title={Text(if(id=="drive")"Drive dosya ara"else"Salt okunur önizleme")},text={Column(Modifier.heightIn(max=440.dp)){
        Text(if(id=="drive")"Dosya adını yaz. Yalnız dosya bilgileri gösterilir."else"Google dosya bağlantısını veya kimliğini gir. Yalnız seçtiğin dosya önizlenir.")
        OutlinedTextField(fileInput,{fileInput=it.take(250)},singleLine=true,enabled=!busy,label={Text(if(id=="drive")"Dosya adı"else"Dosya bağlantısı veya kimliği")})
        if(id=="sheets")OutlinedTextField(range,{range=it.take(60)},singleLine=true,enabled=!busy,label={Text("Hücre aralığı (A1:F20)")})
        previewResult?.let{r->
            val list=r.optJSONArray("items")
            LazyColumn(Modifier.heightIn(max=240.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                if(list!=null)items(minOf(list.length(),20)){index->val item=list.optJSONObject(index)?:return@items;Column{
                    Text(item.optString("name"),fontWeight=FontWeight.Medium);Text(item.optString("mimeType"),style=MaterialTheme.typography.bodySmall,color=TextMuted)
                    TextButton(onClick={val cm=context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager;cm.setPrimaryClip(android.content.ClipData.newPlainText("Dosya kimliği",item.optString("id")))}){Text("Dosya kimliğini kopyala")}
                }}else item{Text(r.optString("title"),fontWeight=FontWeight.SemiBold);Text(r.optString("preview").take(4000))}
                if(r.optBoolean("truncated"))item{Text("Önizleme sınırlı; dosyada daha fazla içerik olabilir.")}
            }
        }
        error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
    }},confirmButton={TextButton(enabled=!busy&&(if(id=="drive")fileInput.length<=80 else ownerFilePreviewId(fileInput,id)!=null),onClick={previewResult=null;perform(refresh=false){
        val body=JSONObject().put("approved",true);if(id=="drive")body.put("query",fileInput)else body.put("fileId",checkNotNull(ownerFilePreviewId(fileInput,id)));if(id=="sheets")body.put("range",range)
        previewResult=api.call("POST","/owner-test/extensions/"+id+"/preview",session,body)
    }}){Text(if(id=="drive")"Ara"else"Önizle")}},dismissButton={TextButton(enabled=!busy,onClick={previewId=null;previewResult=null}){Text("Kapat")}})}
    if(permissionsOpen)OwnerPermissionsDialog(api,session,{permissionsOpen=false})
    if(providersOpen)OwnerConnectionsScreen(api,session,{},{providersOpen=false})
}
