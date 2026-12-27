package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    "partial"->"Kısmi bağlantı · yetkili GitHub kapsamı bağlı";"authorization_required"->"Yetkilendirme gerekli";"configuration_required"->"Bağlantı kurulmalı";"connection_check_failed"->"Bağlantı denetimi başarısız";"authorization_pending"->"Resmî izin bekleniyor";"reauthorization_required"->"İzin süresi doldu veya kaldırıldı";else->"Durum doğrulanmadı"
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
        "github_device_configuration_required","github_web_configuration_required","personal_oauth_configuration_required","google_files_configuration_required"->"Bu bağlantı henüz hazır değil. Kurulum tamamlanınca resmî izin ekranı açılır."
        "github_device_not_connected","google_files_auth_required"->"Önce bu sağlayıcıyı resmî izin ekranından bağla."
        "github_device_expired","github_device_authorization_rejected","github_device_uncertain_reauthorize","github_web_callback_invalid","github_web_callback_rejected"->"GitHub cihaz izni sona erdi veya doğrulanmadı. Yeni kod gerektiğinde Bağla'ya dokun."
        "github_device_already_connected"->"Sunucu eski bir GitHub izin kaydı bildiriyor (HTTP 409). Bağlantı doğrulanmadı; şu an bağlanılamıyor."
        "personal_oauth_already_connected","google_files_already_connected"->"Sunucu mevcut izin kaydı bildiriyor. Bağlantıyı yenileyerek doğrula."
        "github_device_busy"->"Mevcut GitHub izin işlemi sürüyor."
        "github_device_consent_required"->"GitHub izni için bu Test cihazının güvenli oturumu doğrulanmalı (HTTP 409). Eski eşleştirmeyi silme; APEX'le yeniden dene."
        "personal_oauth_revoked","google_files_auth_revoked"->"Bu izin kaldırılmış veya süresi dolmuş. Yeniden bağlayabilirsin."
        "personal_oauth_scope_mismatch","google_files_scope_mismatch"->"Resmî izin kapsamı uyuşmadı; bağlantı açılmadı."
        "extension_disabled"->"Bu eklenti kapalı. Önce aç."
        else->if(e.status==404)"Test sunucusu bu bağlantı sürümünü desteklemiyor."else if(e.status==401||e.status==403)"APEX Test oturumu veya sağlayıcı yetkisi doğrulanamadı (HTTP ${e.status})."else"Sunucuya ulaşıldı fakat bağlantı doğrulanamadı (HTTP ${e.status}). Yenile'ye dokun."
    }
    else->"Bağlantı denetlenemedi. İnternetini kontrol edip Yenile'ye dokun; önceki bağlantılar hazır sayılmaz."
}
private val extensionCategories=listOf("Tümü","Bağlı","Dosyalar ve belgeler","E-posta","Mesajlaşma","Takvim","Geliştirme","İş ve ekip","Tasarım ve medya","Müzik","Yapay zekâ","Alışveriş","Web")
private fun extensionCategory(row:OwnerExtension)=when(row.id){
    "drive","docs","sheets","slides"->"Dosyalar ve belgeler";"gmail"->"E-posta";"calendar"->"Takvim";"github"->"Geliştirme";"antigravity"->"Yapay zekâ";"web"->"Web";else->"Tümü"
}
private fun extensionSetup(id:String)=when(id){
    "github"->"GitHub bağlantısı henüz hazır değil. Kurulum tamamlanınca Bağla resmî GitHub izin ekranını açar. Hesabın bağlı değil."
    "gmail","calendar","drive","docs","sheets","slides"->"Google bağlantısı henüz hazır değil. Kurulum tamamlanınca Bağla resmî Google izin ekranını açar. Hesabın bağlı değil."
    "antigravity"->"Google Antigravity bağlantısı henüz doğrulanmadı. Resmî kurulum sayfasını açabilirsin."
    else->"Bu eklentinin bağlantısı henüz hazır değil."
}
private fun extensionSetupLink(id:String)=when(id){
    "github"->"https://github.com/settings/apps"
    "antigravity"->"https://antigravity.google/docs/install/?tab=cli"
    "gmail","calendar","drive","docs","sheets","slides"->"https://console.cloud.google.com/auth/overview/personal"
    else->null
}
@Composable internal fun OwnerExtensionsDialog(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onOpenGithub:(Boolean)->Unit,request:ExtensionRequest655={m,p,b->api.call(m,p,session,b)},externalOpen:((Uri)->Unit)?=null,motionSample:((Int,Int,Int)->Unit)?=null){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var state by remember(session.identityKey){mutableStateOf<OwnerExtensionsState?>(null)}
    var stale by remember(session.identityKey){mutableStateOf(true)}
    var busy by remember{mutableStateOf(true)};var error by remember{mutableStateOf<String?>(null)}
    var permissionsOpen by remember(session.identityKey){mutableStateOf(false)}
    var providersOpen by remember(session.identityKey){mutableStateOf(false)}
    var selectedId by remember{mutableStateOf<String?>(null)}
    var managedOpen by remember{mutableStateOf(false)}
    var confirmation by remember{mutableStateOf<Pair<String,String>?>(null)}
    var setupId by remember{mutableStateOf<String?>(null)}
    var previewId by remember{mutableStateOf<String?>(null)};var fileInput by remember{mutableStateOf("")};var range by remember{mutableStateOf("A1:F20")};var previewResult by remember{mutableStateOf<JSONObject?>(null)}
    var externalPending by remember{mutableStateOf(false)}
    var pendingProvider by remember(session.identityKey){mutableStateOf<String?>(null)}
    var whatsappShare by remember{mutableStateOf(false)}
    var whatsappDraft by remember{mutableStateOf("")}
    fun openExternal(uri:Uri){if(externalOpen!=null)externalOpen(uri)else context.startActivity(Intent(Intent.ACTION_VIEW,uri))}
    fun openPersonalWhatsApp(){
        if(externalOpen!=null){externalOpen(externalOfficialUri655("whatsapp"));return}
        val whatsapp=context.packageManager.getLaunchIntentForPackage("com.whatsapp")
        if(whatsapp!=null)context.startActivity(whatsapp)else openExternal(externalOfficialUri655("whatsapp"))
    }
    fun sharePersonalWhatsApp(){
        val v=whatsappDraft.trim();if(v.isBlank())return
        try{val intent=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,v).setPackage("com.whatsapp")
            context.startActivity(intent);whatsappShare=false;whatsappDraft=""
        }catch(_:Exception){error="WhatsApp uygulaması açılamadı. Mesaj gönderilmedi."}
    }
    suspend fun reload(){state=parseOwnerExtensions(request("GET","/owner-test/extensions",null));stale=false;if(state?.items?.any{it.id==pendingProvider&&(it.connected||it.status=="reauthorization_required"||it.status=="connection_check_failed")}==true){pendingProvider=null;externalPending=false}}
    fun perform(refresh:Boolean=true,block:suspend ()->Unit){if(busy)return;busy=true;error=null;scope.launch{
        try{block();if(refresh)reload()}catch(e:CancellationException){throw e}catch(e:Exception){error=ownerConnectorFailureText(e);if(refresh)stale=true}finally{busy=false}
    }}
    LaunchedEffect(session.identityKey){try{reload()}catch(e:CancellationException){throw e}catch(e:Exception){error=ownerConnectorFailureText(e);stale=true}finally{busy=false}}
    // User returning from official consent refreshes the actual state; no repeated approval prompt.
    val activity=generateSequence(context){(it as? android.content.ContextWrapper)?.baseContext?.takeIf{b->b!==it}}.filterIsInstance<androidx.lifecycle.LifecycleOwner>().firstOrNull()
    if(activity!=null)DisposableEffect(activity,session.identityKey){val obs=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==androidx.lifecycle.Lifecycle.Event.ON_RESUME&&externalPending&&!busy){perform(refresh=false){repeat(4){reload();if(pendingProvider==null)return@perform;kotlinx.coroutines.delay(1500L)}}}};activity.lifecycle.addObserver(obs);onDispose{activity.lifecycle.removeObserver(obs)}}
    LaunchedEffect(externalPending,pendingProvider){
        if(!externalPending||pendingProvider==null)return@LaunchedEffect
        repeat(6){kotlinx.coroutines.delay(5000L)
            if(pendingProvider==null||!externalPending)return@LaunchedEffect
            if(!busy){busy=true;try{reload()}catch(e:CancellationException){throw e}catch(e:Exception){stale=true;error=ownerConnectorFailureText(e)}finally{busy=false}}
        }
        // No second OAuth request from a pending button; a fresh tap is possible after the check window.
        if(externalPending&&pendingProvider!=null){externalPending=false;pendingProvider=null;error="Resmî izin henüz doğrulanmadı. Durumu yenile."}
    }
    suspend fun modify(id:String,action:String){val current=checkNotNull(state);val r=request("POST","/owner-test/extensions/"+id+"/control",JSONObject().put("action",action).put("revision",current.revision).put("approved",true));require(r.optBoolean("ok"));reload()}
    fun change(row:OwnerExtension,action:String){if(stale||state==null||!ownerExtensionControl(row,action))return;perform(refresh=false){modify(row.id,action)}}
    fun connect(row:OwnerExtension){
        if(stale){perform{};return}
        if(!row.available||!row.implemented){setupId=row.id;return}
        if(row.connected||row.status=="partial"){if(row.id=="github")onOpenGithub(false)else confirmation=row.id to "disconnect";return}
        if(row.status=="connection_check_failed"||row.status=="authorization_pending"||pendingProvider==row.id){perform{};return}
        perform(refresh=false){
            var r=checkNotNull(state?.items?.find{it.id==row.id})
            if(!r.installed){modify(r.id,"install");r=checkNotNull(state?.items?.find{it.id==row.id})}
            if(!r.enabled){modify(r.id,"enable");r=checkNotNull(state?.items?.find{it.id==row.id})}
            if(r.connected){return@perform}
            if(!r.available||!r.implemented){setupId=r.id;return@perform}
            check(r.installed&&r.enabled)
            if(r.status=="authorization_pending"||r.status=="connection_check_failed"){error="Bağlantı henüz doğrulanmadı. Durumu yenile.";return@perform}
            if(r.id=="github"){onOpenGithub(true);return@perform}
            if(r.id in setOf("gmail","calendar")){
                val g=r.id=="gmail";val c=r.id=="calendar";val x=request("POST","/owner-test/personal/oauth/begin",JSONObject().put("approved",true).put("gmail",g).put("calendar",c))
                val uri=ownerGoogleExtensionUri(x.getString("url"),g,c);openExternal(uri);pendingProvider=r.id;externalPending=true
            }else if(r.id in ownerGoogleFileScopes){
                val x=request("POST","/owner-test/extensions/"+r.id+"/oauth/begin",JSONObject().put("approved",true));val uri=ownerFileExtensionUri(x.getString("url"),r.id);openExternal(uri);pendingProvider=r.id;externalPending=true
            }else setupId=r.id
        }
    }
    val rows=(state?.items?:ownerExtensionCatalog)
    fun rowActionText(row:OwnerExtension)=if(row.id=="antigravity"&&row.available&&!row.connected&&!stale)"Kurulum" else if(pendingProvider==row.id&&!row.connected&&!stale)"Yenile" else ownerExtensionPrimaryLabel(row,stale)
    fun primaryAction(row:OwnerExtension){
        when(rowActionText(row)){
            "Yenile"->perform{}
            "Yönet"->selectedId=row.id
            "Ekle"->change(row,"install")
            else->connect(row)
        }
    }
    fun extAction(item:ExtensionSuggestion655){
        try{if(item.id=="whatsapp")openPersonalWhatsApp()else openExternal(externalOfficialUri655(item.id))}
        catch(_:Exception){error="Resmî sayfa açılamadı."}
    }
    Dialog(onDismissRequest={if(!busy)onClose()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){
            OwnerExtensionsCatalogScreen(state,stale,busy,error,onClose,{perform{}},{managedOpen=true},::primaryAction,{selectedId=it.id},{selectedId=it.id},pendingProvider,motionSample,::extAction)
        }
    }
    if(managedOpen)AlertDialog(onDismissRequest={managedOpen=false},title={Text("Eklenti yönetimi")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        OutlinedButton(onClick={managedOpen=false;permissionsOpen=true},modifier=Modifier.fillMaxWidth()){Text("Yetkiler ve izinler")}
        OutlinedButton(onClick={managedOpen=false;providersOpen=true},modifier=Modifier.fillMaxWidth()){Text("Yapay zekâ bağlantıları")}
        OutlinedButton(onClick={managedOpen=false;perform{}},modifier=Modifier.fillMaxWidth()){Text("Bağlantı durumunu yenile")}
    }},confirmButton={TextButton(onClick={managedOpen=false}){Text("Kapat")}})
    selectedId?.let{id->
        val row=rows.find{it.id==id};val ext=extensionExternal655.find{it.id==id}
        if(row!=null||ext!=null){
            val title=row?.title?:checkNotNull(ext).title
            val status=if(row!=null){if(stale)"Durum doğrulanmadı" else ownerExtensionStatus(row)}else checkNotNull(ext).status
            val description=row?.description?:if(id=="whatsapp")"Kişisel WhatsApp hesabı APEX'e bağlanmaz, gelen kutusu okunmaz. Uygulamayı açabilir veya kendi seçtiğin metni WhatsApp'ta paylaşabilirsin. Business Platform ayrı resmî entegrasyon gerektirir." else (ext?.description?.takeIf{it.isNotBlank()}?.plus(". ")?: "")+"$title için APEX'in doğrulanmış bağlantısı henüz yok. Resmî siteyi açabilirsin; bu işlem hesabını bağlamaz."
            val domain=when(id){"github"->"github.com";"gmail","calendar","drive","docs","sheets","slides"->"accounts.google.com";"antigravity"->"antigravity.google";else->ext?.website?.let{Uri.parse(it).host}.orEmpty().ifBlank{"Bağlantı adresi yok"}}
            Dialog(onDismissRequest={selectedId=null},properties=DialogProperties(usePlatformDefaultWidth=false)){
                Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(15.dp)){
                    Surface(onClick={selectedId=null},color=CardColor,shape=RoundedCornerShape(50),modifier=Modifier.size(40.dp)){Box(contentAlignment=Alignment.Center){Icon(Icons.Default.ArrowBack,"Geri")}}
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),horizontalAlignment=Alignment.CenterHorizontally){
                        Spacer(Modifier.height(8.dp));Surface(color=CardColor,shape=RoundedCornerShape(16.dp),modifier=Modifier.size(62.dp)){Box(contentAlignment=Alignment.Center){OwnerServiceLogo(id,Modifier.size(42.dp))}}
                        Spacer(Modifier.height(14.dp));Text(title,fontSize=23.sp,fontWeight=FontWeight.SemiBold);Text(status,color=TextMuted,fontSize=13.sp)
                        Spacer(Modifier.height(20.dp));Surface(color=CardColor,shape=RoundedCornerShape(13.dp),modifier=Modifier.fillMaxWidth()){Text(description,fontSize=14.sp,modifier=Modifier.padding(14.dp))}
                        Spacer(Modifier.height(12.dp));Text("Ayrıntılar",modifier=Modifier.fillMaxWidth(),color=TextMuted,fontSize=13.sp)
                        if(row!=null&&!stale&&row.installed){
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
                                TextButton(enabled=!busy,onClick={change(row,if(row.enabled)"disable" else "enable")}){Text(if(row.enabled)"Kapat" else "Aç")}
                                TextButton(enabled=!busy,onClick={confirmation=row.id to "remove"}){Text("Kaldır")}
                                if(row.connected&&row.id in ownerGoogleFileScopes)TextButton(enabled=!busy,onClick={previewId=row.id;fileInput="";range="A1:F20";previewResult=null}){Text(if(row.id=="drive")"Dosya ara" else "Önizle")}
                            }
                            if(row.connected||row.status=="partial")TextButton(onClick={confirmation=row.id to "disconnect"},enabled=!busy){Text("Bağlantıyı ayır")}
                        }
                        if(id=="whatsapp")TextButton(onClick={whatsappShare=true}){Text("Kendim paylaşacağım")}
                    }
                    Row(Modifier.fillMaxWidth().padding(top=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        Surface(color=CardColor,shape=RoundedCornerShape(12.dp),modifier=Modifier.weight(1f)){Column(Modifier.padding(10.dp)){Text("Resmî sağlayıcı",color=TextMuted,fontSize=10.sp);Text(domain,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)}}
                        Surface(onClick={if(row!=null){if(row.id=="github"&&(row.connected||row.status=="partial")&&!stale)onOpenGithub(false)else if(row.connected||row.status=="partial")confirmation=row.id to "disconnect" else primaryAction(row)}else ext?.let{extAction(it)}},enabled=!busy,color=Color.White,shape=RoundedCornerShape(50)){Text(if(row!=null){if(id=="github"&&(row.connected||row.status=="partial")&&!stale)"Çalışma alanını aç" else if(!stale&&(row.connected||row.status=="partial"))"Ayır" else rowActionText(row)}else if(id=="whatsapp")"Aç"else"Resmî site",color=Color.Black,fontSize=13.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(horizontal=19.dp,vertical=11.dp))}
                    }
                }}
            }
        }
    }
    if(whatsappShare)AlertDialog(onDismissRequest={whatsappShare=false},title={Text("WhatsApp'ta paylaş")},text={Column{Text("Paylaşım WhatsApp uygulamasında senin kontrolünde açılır; APEX hiçbir mesaj göndermez veya hesabı bağlamaz.");OutlinedTextField(whatsappDraft,{whatsappDraft=it.take(4000)},label={Text("Paylaşacağın metin")},modifier=Modifier.fillMaxWidth())}},confirmButton={TextButton(enabled=whatsappDraft.isNotBlank(),onClick={sharePersonalWhatsApp()}){Text("WhatsApp'ı aç")}},dismissButton={TextButton(onClick={whatsappShare=false}){Text("Vazgeç")}})
    setupId?.let{id->
        if(id in googleSetupProviders656)OwnerGoogleWorkspaceSetup656(request,{setupId=null},{setupId=null;perform{}},::openExternal)
        else {val link=extensionSetupLink(id)
        AlertDialog(onDismissRequest={setupId=null},title={Text("Bağlantı kurulumu")},text={Text(extensionSetup(id))},confirmButton={TextButton(onClick={setupId=null;if(link!=null)openExternal(Uri.parse(link))}){Text(if(link!=null)"Resmî kurulumu aç" else "Kapat")}},dismissButton={if(link!=null)TextButton(onClick={setupId=null}){Text("Kapat")}})}
    }
    confirmation?.let{(id,action)->AlertDialog(onDismissRequest={confirmation=null},title={Text(if(action=="remove")"Eklenti kaldırılsın mı?"else"Yerel bağlantı kaldırılsın mı?")},text={
        Text(when{action=="remove"->"Eklenti kapanır ve kurulu listeden çıkar. Hesap verileri veya görevler silinmez. İzinler ayrı yönetilir."
            id=="github"->"Bu Test cihazına ait GitHub katalog ve yazıcı bağlantıları yerel olarak kaldırılır. GitHub hesabı veya depolar silinmez."
            id in ownerGoogleFileScopes->"Yalnız bu eklentinin yerel izin kaydı kaldırılır; Google dosyaları silinmez."
            else->"Yalnız seçilen hizmetin yerel izni kaldırılır; diğer Google kapsamları ve hesap verileri silinmez. Google hesabından uzakta iptal etmek için Google Hesabı bağlantı ayarlarını yönet."})
    },confirmButton={TextButton(onClick={confirmation=null;if(action=="remove")state?.items?.find{it.id==id}?.let{change(it,"remove")}else perform{
        if(id=="github"){request("POST","/owner-test/extensions/github/disconnect",JSONObject().put("approved",true))}
        else if(id in ownerGoogleFileScopes)request("POST","/owner-test/extensions/"+id+"/disconnect",JSONObject().put("approved",true))
        else request("POST","/owner-test/personal/oauth/disconnect",JSONObject().put("approved",true).put("id",id))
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
        previewResult=request("POST","/owner-test/extensions/"+id+"/preview",body)
    }}){Text(if(id=="drive")"Ara"else"Önizle")}},dismissButton={TextButton(enabled=!busy,onClick={previewId=null;previewResult=null}){Text("Kapat")}})}
    if(permissionsOpen)OwnerPermissionsDialog(api,session,{permissionsOpen=false})
    if(providersOpen)OwnerProviderOnboardingDialog(api,session,{providersOpen=false})
}

/** Compact list summaries; full permissions and configuration remain visible in the detail screen. */
internal fun ownerExtensionListLabel665(row:OwnerExtension,stale:Boolean,pending:Boolean=false):String=when{
    stale->"Doğrulanmadı"
    row.connected->"Bağlı"
    row.status=="partial"->"Sınırlı bağlı"
    pending||row.status=="authorization_pending"->"İzin bekleniyor"
    row.status=="connection_check_failed"->"Doğrulanamadı"
    row.status=="reauthorization_required"->"İzin süresi doldu"
    row.installed&&!row.enabled->"Kapalı"
    else->when(row.id){
        "github"->"Depo ve dallar";"gmail"->"E-posta bilgileri";"calendar"->"Takvim etkinlikleri";"antigravity"->"Çalışma ortamı"
        "drive"->"Dosya arama";"docs"->"Belge okuma";"sheets"->"Tablo okuma";"slides"->"Sunum okuma";"web"->"Web arama";else->"Ayrıntılar"
    }
}
internal fun externalExtensionListLabel665(id:String):String=when(id){
    "whatsapp"->"Aç / paylaş";"slack"->"Ekip mesajları";"microsoft365"->"Ofis araçları";"notion"->"Notlar ve belgeler"
    "linear","jira","asana"->"Proje takibi";"confluence"->"Ekip belgeleri";"canva","figma","adobe"->"Tasarım araçları"
    "dropbox","box"->"Bulut dosyaları";"spotify"->"Müzik ve podcast";"stripe"->"Ödeme bilgileri";"upwork"->"İş fırsatları";"shop"->"Alışveriş";else->"Resmî site"
}
@Composable private fun OwnerExtensionListRow665(id:String,title:String,summary:String,summaryColor:Color,button:String,busy:Boolean,detail:()->Unit,action:()->Unit){
    Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
        Row(Modifier.weight(1f).clickable(onClick=detail).semantics{contentDescription=title+" ayrıntıları"},verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Surface(color=CardColor,shape=RoundedCornerShape(11.dp),modifier=Modifier.size(43.dp)){
                Box(contentAlignment=Alignment.Center){OwnerServiceLogo(id,Modifier.size(27.dp))}
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(title,fontSize=14.sp,fontWeight=FontWeight.SemiBold,maxLines=2,lineHeight=17.sp)
                Text(summary,fontSize=11.sp,lineHeight=14.sp,color=summaryColor,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
        Surface(onClick=action,enabled=!busy,color=CardColor,shape=RoundedCornerShape(50),
            modifier=Modifier.widthIn(min=74.dp).heightIn(min=44.dp).semantics{contentDescription=title+" "+button}){
            Box(contentAlignment=Alignment.Center,modifier=Modifier.padding(horizontal=11.dp,vertical=8.dp)){
                Text(button,fontSize=12.sp,maxLines=1,fontWeight=FontWeight.SemiBold)
            }
        }
    }
}

private fun asPlanned(item:ExtensionSuggestion655)=ownerPlannedExtensions.firstOrNull{it.id==item.id}?:OwnerPlannedExtension(item.id,item.title,item.description,item.categories,"site")
@Composable internal fun OwnerExtensionsCatalogScreen(
    state:OwnerExtensionsState?,stale:Boolean,busy:Boolean,error:String?,onClose:()->Unit,onRefresh:()->Unit,onManage:()->Unit,
    onPrimary:(OwnerExtension)->Unit,onDetail:(OwnerExtension)->Unit,onPlanned:(OwnerPlannedExtension)->Unit,
    pendingProvider:String?=null,motionSample:((Int,Int,Int)->Unit)?=null,
    onExternalAction:(ExtensionSuggestion655)->Unit={item->onPlanned(asPlanned(item))}
){
    var tab by remember{mutableStateOf("Tümü")};var search by remember{mutableStateOf("")}
    var carouselPaused by remember{mutableStateOf(false)};var carouselShuffle by remember{mutableIntStateOf(0)}
    val rows=state?.items?:ownerExtensionCatalog
    val connectedCount=if(stale||state==null)null else rows.count{it.implemented&&(it.connected||it.status=="partial")}
    val visible=rows.filter{r->(tab=="Tümü"||tab=="Bağlı"&&!stale&&(r.connected||r.status=="partial")||tab==extensionCategory(r))&&(search.isBlank()||(r.title+" "+r.description).contains(search,ignoreCase=true))}
    val externalVisible=extensionExternal655.filter{e->(tab=="Tümü"||tab in e.categories)&&(search.isBlank()||(e.title+" "+e.description).contains(search,ignoreCase=true))}
    val recommendations=rows.map{r->ExtensionSuggestion655(r.id,r.title,extensionCategory(r),if(stale)"Durum doğrulanmadı" else ownerExtensionStatus(r))}+extensionExternal655
    val orderedRecommendations=remember(recommendations,carouselShuffle){
        if(carouselShuffle!=0)recommendations.shuffled(kotlin.random.Random(carouselShuffle))
        else {
            val linked=recommendations.filter{it.website==null};val sites=recommendations.filter{it.website!=null}
            buildList{for(i in 0 until maxOf(linked.size,sites.size)){linked.getOrNull(i)?.let{add(it)};sites.getOrNull(i)?.let{add(it)}}}
        }
    }
    fun rowActionText(row:OwnerExtension)=if(row.id=="antigravity"&&row.available&&!row.connected&&!stale)"Kurulum" else if(pendingProvider==row.id&&!row.connected&&!stale)"Yenile" else ownerExtensionPrimaryLabel(row,stale)
    fun onRecommendation(item:ExtensionSuggestion655){rows.firstOrNull{it.id==item.id}?.let(onDetail)?:onPlanned(asPlanned(item))}
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=14.dp)){
        Row(Modifier.fillMaxWidth().padding(top=6.dp),verticalAlignment=Alignment.CenterVertically){
            Surface(onClick=onClose,enabled=!busy,color=CardColor,shape=RoundedCornerShape(50),modifier=Modifier.size(40.dp)){Box(contentAlignment=Alignment.Center){Icon(Icons.Default.Close,"Kapat")}}
            Spacer(Modifier.weight(1f))
            Surface(onClick={tab="Bağlı";search=""},color=CardColor,shape=RoundedCornerShape(50),modifier=Modifier.semantics{contentDescription=if(connectedCount==null)"Bağlı: doğrulanamadı" else "$connectedCount bağlı hizmet"}){
                Row(Modifier.padding(horizontal=10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    if(!stale)rows.filter{it.connected||it.status=="partial"}.take(3).forEach{OwnerServiceLogo(it.id,Modifier.size(18.dp))}
                    Text(if(connectedCount==null)"Bağlı: —" else "$connectedCount bağlı",fontSize=12.sp,fontWeight=FontWeight.SemiBold)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top=10.dp,bottom=9.dp),verticalAlignment=Alignment.CenterVertically){
            Text("Eklentiler",fontSize=21.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
            Surface(color=CardColor,shape=RoundedCornerShape(50)){
                Row(Modifier.height(36.dp),verticalAlignment=Alignment.CenterVertically){
                    IconButton(onClick={carouselPaused=!carouselPaused},modifier=Modifier.size(39.dp)){Icon(if(carouselPaused)Icons.Default.PlayArrow else Icons.Default.Pause,if(carouselPaused)"Önerileri oynat" else "Önerileri duraklat",modifier=Modifier.size(18.dp))}
                    IconButton(onClick={carouselShuffle++},modifier=Modifier.size(39.dp)){Icon(Icons.Default.Shuffle,"Önerileri karıştır",modifier=Modifier.size(18.dp))}
                }
            }
        }
        OwnerExtensionCarousel655(orderedRecommendations,{onRecommendation(it)},carouselPaused,motionSample)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
            extensionCategories.forEach{label->
                Surface(onClick={tab=label},shape=RoundedCornerShape(50),color=if(tab==label)Color.White else Color.Transparent){
                    Text(label,color=if(tab==label)Color.Black else TextMain,fontSize=12.sp,modifier=Modifier.padding(horizontal=12.dp,vertical=7.dp))
                }
            }
        }
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        if(pendingProvider!=null)Text("Resmî izin onayı bekleniyor",color=TextMuted,fontSize=11.sp,modifier=Modifier.fillMaxWidth().padding(vertical=3.dp).semantics{contentDescription="Resmî izin onayı bekleniyor"})
        error?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(vertical=4.dp))}
        if(tab=="Bağlı")Text(if(connectedCount==null)"Bağlı hizmetler doğrulanamadı" else "Bağlı hizmetler • $connectedCount",fontSize=13.sp,color=TextMuted,modifier=Modifier.padding(vertical=6.dp))
        else Text(if(tab=="Tümü")"Buradan başlayın" else "Popüler",fontSize=13.sp,color=TextMuted,modifier=Modifier.padding(vertical=6.dp))
        LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            items(visible,key={it.id}){row->
                OwnerExtensionListRow665(row.id,row.title,ownerExtensionListLabel665(row,stale,pendingProvider==row.id),
                    if(!stale&&(row.connected||row.status=="partial"))AccentBlue else TextMuted,rowActionText(row),busy,{onDetail(row)},{onPrimary(row)})
            }
            items(externalVisible,key={it.id}){item->
                OwnerExtensionListRow665(item.id,item.title,externalExtensionListLabel665(item.id),TextMuted,
                    if(item.id=="whatsapp")"Aç" else "Resmî site",busy,{onPlanned(asPlanned(item))},{onExternalAction(item)})
            }
            if(visible.isEmpty()&&externalVisible.isEmpty())item{Text(if(tab=="Bağlı")"Doğrulanmış bağlantı yok."else"Bu bölümde uygun eklenti yok.",color=TextMuted)}
            item{
                Text("Bir hizmet bağlandığında yalnız onayladığın gerçek kapsam kullanılabilir. Diğer hizmetler ayrı entegrasyon gerektirir.",fontSize=11.sp,color=TextMuted,modifier=Modifier.padding(top=5.dp,bottom=4.dp))
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    TextButton(onClick={onManage()},enabled=!busy,modifier=Modifier.weight(1f)){Text("Yetkiler ve izinler",fontSize=11.sp)}
                    TextButton(onClick={onManage()},enabled=!busy,modifier=Modifier.weight(1f)){Text("Yapay zekâ bağlantıları",fontSize=11.sp)}
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
            TextField(value=search,onValueChange={search=it.take(100)},singleLine=true,placeholder={Text("${recommendations.size} eklentide ara",fontSize=13.sp)},leadingIcon={Icon(Icons.Default.Search,null,modifier=Modifier.size(20.dp))},shape=RoundedCornerShape(50),colors=TextFieldDefaults.colors(focusedContainerColor=CardColor,unfocusedContainerColor=CardColor,focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent),modifier=Modifier.weight(1f).heightIn(min=48.dp).semantics{contentDescription="Eklenti ara"},trailingIcon={if(search.isNotBlank())IconButton(onClick={search=""}){Icon(Icons.Default.Close,"Aramayı temizle")}})
            IconButton(onClick={onManage()},enabled=!busy){Icon(Icons.Default.Extension,"Eklenti yönetimi",modifier=Modifier.size(20.dp))}
                    IconButton(onClick={onRefresh()},enabled=!busy){Icon(Icons.Default.Refresh,"Yenile",modifier=Modifier.size(20.dp))}
        }
    }
}
