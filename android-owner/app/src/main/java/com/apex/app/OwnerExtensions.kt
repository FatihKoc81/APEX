package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
        "github_device_busy"->"Mevcut GitHub izin işlemi sürüyor."
        "personal_oauth_revoked","google_files_auth_revoked"->"Bu izin kaldırılmış veya süresi dolmuş. Yeniden bağlayabilirsin."
        "personal_oauth_scope_mismatch","google_files_scope_mismatch"->"Resmî izin kapsamı uyuşmadı; bağlantı açılmadı."
        "extension_disabled"->"Bu eklenti kapalı. Önce aç."
        else->if(e.status==404)"Test sunucusu bu bağlantı sürümünü desteklemiyor."else if(e.status==401||e.status==403)"APEX Test oturumu veya sağlayıcı yetkisi doğrulanamadı."else"Sunucuya ulaşıldı fakat bağlantı doğrulanamadı. Yenile'ye dokun."
    }
    else->"Bağlantı denetlenemedi. İnternetini kontrol edip Yenile'ye dokun; önceki bağlantılar hazır sayılmaz."
}
private val extensionCategories=listOf("Tümü","Bağlı","Dosyalar ve belgeler","E-posta","Takvim","Geliştirme","Yapay zekâ")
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
@Composable internal fun OwnerExtensionsDialog(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onOpenGithub:(Boolean)->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var state by remember(session.identityKey){mutableStateOf<OwnerExtensionsState?>(null)}
    var stale by remember(session.identityKey){mutableStateOf(true)}
    var busy by remember{mutableStateOf(true)};var error by remember{mutableStateOf<String?>(null)}
    var permissionsOpen by remember(session.identityKey){mutableStateOf(false)}
    var providersOpen by remember(session.identityKey){mutableStateOf(false)}
    var tab by remember{mutableStateOf("Tümü")};var search by remember{mutableStateOf("")}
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
    val rows=(state?.items?:ownerExtensionCatalog).filter{it.implemented}
    val connectedCount=if(stale||state==null)null else rows.count{it.connected||it.status=="partial"}
    val visible=rows.filter{r->(tab=="Tümü"||tab=="Bağlı"&&!stale&&(r.connected||r.status=="partial")||tab==extensionCategory(r))&&(search.isBlank()||(r.title+" "+r.description).contains(search,ignoreCase=true))}
    Dialog(onDismissRequest={if(!busy)onClose()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=16.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){IconButton(onClick=onClose,enabled=!busy){Icon(Icons.Default.ArrowBack,"Geri")};Text("Eklentiler",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f));IconButton(enabled=!busy,onClick={perform{}}){Icon(Icons.Default.Refresh,"Yenile")}}
                Text(if(connectedCount==null)"Bağlı: doğrulanamadı"else"$connectedCount bağlı hizmet",style=MaterialTheme.typography.bodyMedium,color=TextMuted)
                OutlinedTextField(search,{search=it.take(100)},singleLine=true,placeholder={Text("Eklenti ara")},leadingIcon={Icon(Icons.Default.Search,null)},modifier=Modifier.fillMaxWidth().padding(top=10.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){extensionCategories.forEach{label->FilterChip(selected=tab==label,onClick={tab=label},label={Text(label)})}}
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(vertical=6.dp))}
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    OutlinedButton(onClick={permissionsOpen=true},enabled=!busy,modifier=Modifier.weight(1f)){Text("Yetkiler ve izinler")}
                    OutlinedButton(onClick={providersOpen=true},enabled=!busy,modifier=Modifier.weight(1f)){Text("Yapay zekâ bağlantıları")}
                }
                LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    items(visible,key={it.id}){row->
                        Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                            OwnerServiceLogo(row.id,Modifier.size(42.dp));Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)){Text(row.title,fontWeight=FontWeight.SemiBold);Text(row.description,style=MaterialTheme.typography.bodySmall,color=TextMuted,maxLines=2);Text(if(stale)"Durum doğrulanmadı"else ownerExtensionStatus(row),style=MaterialTheme.typography.labelSmall,color=if(!stale&&(row.connected||row.status=="partial"))AccentBlue else TextMuted)}
                            val actualConnected=!stale&&(row.connected||row.status=="partial")
                            TextButton(enabled=!busy,onClick={connect(row)}){
                                Text(if(stale||row.status=="connection_check_failed")"Yenile"else if(actualConnected)"Yönet"else if(!row.available)"Kurulum"else if(row.status=="authorization_pending")"Tamamla"else"Bağla")
                            }
                        }
                        if(!stale&&row.connected&&row.id in ownerGoogleFileScopes){
                            TextButton(enabled=!busy,onClick={previewId=row.id;fileInput="";range="A1:F20";previewResult=null}){Text(if(row.id=="drive")"Dosya ara"else"Önizle")}
                        }
                        if(!stale&&row.installed){
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                                if(row.enabled)TextButton(enabled=!busy,onClick={change(row,"disable")}){Text("Kapat")}else TextButton(enabled=!busy,onClick={change(row,"enable")}){Text("Aç")}
                                TextButton(enabled=!busy,onClick={confirmation=row.id to "remove"}){Text("Kaldır")}
                            }
                        }
                        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                    }
                    if(visible.isEmpty())item{Text("Bu bölümde uygun eklenti yok.",color=TextMuted)}
                    item{Text("İzinler seçtiğin gerçek sağlayıcı ve kapsama özeldir. Yerel bağlantıyı kaldırmak hesabı veya dosyaları silmez.",style=MaterialTheme.typography.bodySmall,color=TextMuted)}
                }
            }
        }
    }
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
    if(providersOpen)OwnerProviderOnboardingDialog(api,session,{providersOpen=false})
}
