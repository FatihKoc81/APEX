package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Refresh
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
        val status=when{!installed->"catalog";!implemented->"integration_required";!enabled->"disabled";connected->"connected";partial->"partial";available->"authorization_required";else->"configuration_required"}
        spec.copy(implemented=implemented,installed=installed,enabled=enabled,available=available,connected=connected,status=status)
    }
    require(parsed.size==known.size);return OwnerExtensionsState(revision,parsed)
}
internal fun ownerExtensionStatus(row:OwnerExtension)=when(row.status){
    "catalog"->"Kataloğa eklenebilir";"integration_required"->"Entegrasyon gerekli";"disabled"->"Kapalı";"connected"->"Bağlı";
    "partial"->"Kısmi bağlantı · GitHub izinlerini tamamla";"authorization_required"->"Yetkilendirme gerekli";"configuration_required"->"Sunucu bağlantısı gerekli";else->"Durum doğrulanmadı"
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
@Composable internal fun OwnerExtensionsDialog(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onOpenGithub:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var state by remember(session.identityKey){mutableStateOf<OwnerExtensionsState?>(null)}
    var busy by remember{mutableStateOf(true)};var error by remember{mutableStateOf<String?>(null)}
    var tab by remember{mutableIntStateOf(0)};var confirmation by remember{mutableStateOf<Pair<String,String>?>(null)}
    var fileConsent by remember{mutableStateOf<String?>(null)};var previewId by remember{mutableStateOf<String?>(null)};var fileInput by remember{mutableStateOf("")};var range by remember{mutableStateOf("A1:F20")};var previewResult by remember{mutableStateOf<JSONObject?>(null)}
    var googleConsent by remember{mutableStateOf(false)};var gmail by remember{mutableStateOf(false)};var calendar by remember{mutableStateOf(false)}
    suspend fun reload(){state=parseOwnerExtensions(api.call("GET","/owner-test/extensions",session))}
    fun perform(refresh:Boolean=true,block:suspend ()->Unit){if(busy)return;busy=true;error=null;scope.launch{
        try{block();if(refresh)reload()}catch(e:CancellationException){throw e}catch(_:Exception){error="Eklenti durumu doğrulanamadı. Sunucu hazır olduğunda Yenile'ye dokun."}finally{busy=false}
    }}
    LaunchedEffect(session.identityKey){try{reload()}catch(e:CancellationException){throw e}catch(_:Exception){error="Eklenti sunucusu henüz hazır değil. Katalog görüntülenebilir; durum veya izin değişikliği yapılmadı."}finally{busy=false}}
    fun change(row:OwnerExtension,action:String){val current=state?:return;if(!ownerExtensionControl(row,action))return
        perform{val result=api.call("POST","/owner-test/extensions/"+row.id+"/control",session,JSONObject().put("action",action).put("revision",current.revision).put("approved",true));require(result.optBoolean("ok"))}}
    fun google(id:String){gmail=id=="gmail";calendar=id=="calendar";googleConsent=true}
    val rows=state?.items?:ownerExtensionCatalog
    val installed=rows.filter{it.installed}
    val visible=if(tab==0&&state!=null)installed else if(tab==1&&state!=null)rows.filterNot{it.installed}else rows
    Dialog(onDismissRequest={if(!busy)onClose()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=14.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    IconButton(onClick=onClose,enabled=!busy){Icon(Icons.Default.ArrowBack,"Geri")}
                    Text("Eklentiler",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                    IconButton(enabled=!busy,onClick={perform{}}){Icon(Icons.Default.Refresh,"Yenile")}
                }
                Text("Kur, aç veya kapat. Ayrı izinler olmadan hiçbir dış işlem yapılmaz.",style=MaterialTheme.typography.bodySmall)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(vertical=8.dp))}
                Row(Modifier.fillMaxWidth().padding(vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    FilterChip(selected=tab==0,onClick={tab=0},label={Text("Kurulu"+if(state!=null)" · "+installed.size else "")})
                    FilterChip(selected=tab==1,onClick={tab=1},label={Text("Katalog")})
                }
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(bottom=16.dp)){
                    items(visible,key={it.id}){row->
                        Surface(shape=RoundedCornerShape(18.dp),color=CardColor,modifier=Modifier.fillMaxWidth()){
                            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    Icon(Icons.Default.Extension,null,tint=TextMuted,modifier=Modifier.size(24.dp));Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)){Text(row.title,fontWeight=FontWeight.SemiBold);Text(row.description,style=MaterialTheme.typography.bodySmall,color=TextMuted)}
                                    if(row.installed&&row.implemented)Switch(checked=row.enabled,enabled=state!=null&&!busy,onCheckedChange={change(row,if(it)"enable"else"disable")})
                                }
                                Text(ownerExtensionStatus(row),color=if(row.connected)AccentBlue else TextMuted,style=MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    if(!row.installed) TextButton(enabled=state!=null&&!busy,onClick={change(row,"install")}){Text("Ekle")}
                                    else{
                                        TextButton(enabled=state!=null&&!busy,onClick={confirmation=row.id to "remove"}){Text("Kaldır")}
                                        if(row.enabled&&row.available&&row.id=="github")TextButton(enabled=!busy,onClick=onOpenGithub){Text(if(row.connected||row.status=="partial")"Bağlantıyı yönet"else"Bağla")}
                                        if(row.enabled&&row.available&&row.id in setOf("gmail","calendar"))TextButton(enabled=!busy,onClick={google(row.id)}){Text(if(row.connected)"İzinleri yönet"else"Bağla")}
                                        if(row.enabled&&row.available&&row.id in ownerGoogleFileScopes){
                                            TextButton(enabled=!busy,onClick={fileConsent=row.id}){Text(if(row.connected)"İzinleri yönet"else"Bağla")}
                                            if(row.connected)TextButton(enabled=!busy,onClick={previewId=row.id;fileInput="";range="A1:F20";previewResult=null}){Text(if(row.id=="drive")"Dosya ara"else"Önizle")}
                                        }
                                        if(row.id in ownerGoogleFileScopes&&row.available)TextButton(enabled=!busy,onClick={confirmation=row.id to "disconnect"}){Text("Bağlantıyı kaldır")}
                                        if(row.id=="github"&&row.available)TextButton(enabled=!busy,onClick={confirmation="github" to "disconnect"}){Text("Bağlantıyı kaldır")}
                                    }
                                }
                            }
                        }
                    }
                    if(visible.isEmpty())item{Text("Bu bölümde eklenti yok.",color=TextMuted)}
                    if(rows.any{it.id in setOf("gmail","calendar")&&it.available})item{
                        TextButton(enabled=!busy,onClick={confirmation="google" to "disconnect"}){Text("Google bağlantısını kaldır (Gmail ve Takvim)")}
                    }
                    item{Text("Bir eklentiyi kapatınca yeni çağrılar durur. Başlamış bir istek tamamlanabilir. Kaldırma kişisel verileri veya uzak görevleri silmez; ortak Google izni ayrı yönetilir.",style=MaterialTheme.typography.bodySmall,color=TextMuted)}
                }
            }
        }
    }
    confirmation?.let{(id,action)->AlertDialog(onDismissRequest={confirmation=null},title={Text(if(action=="remove")"Eklenti kaldırılsın mı?"else"Yerel bağlantı kaldırılsın mı?")},text={
        Text(when{action=="remove"->"Eklenti kapanır ve kurulu listeden çıkar. Hesap verileri veya görevler silinmez. İzinler ayrı yönetilir."
            id=="github"->"Bu Test cihazına ait GitHub katalog ve yazıcı bağlantıları yerel olarak kaldırılır. GitHub hesabı veya depolar silinmez."
            id in ownerGoogleFileScopes->"Yalnız bu eklentinin yerel izin kaydı kaldırılır; Google dosyaları silinmez."
            else->"Gmail ve Takvim'in bu Test hesabındaki ortak Google bağlantısı kaldırılır; Google hesabı ve verileri silinmez."})
    },confirmButton={TextButton(onClick={confirmation=null;if(action=="remove")state?.items?.find{it.id==id}?.let{change(it,"remove")}else perform{
        if(id=="github"){api.call("POST","/owner-test/extensions/github/disconnect",session,JSONObject().put("approved",true))}
        else if(id in ownerGoogleFileScopes)api.call("POST","/owner-test/extensions/"+id+"/disconnect",session,JSONObject().put("approved",true))
        else api.call("POST","/owner-test/personal/oauth/disconnect",session,JSONObject().put("approved",true))
    }}){Text("Kaldır")}},dismissButton={TextButton(onClick={confirmation=null}){Text("Vazgeç")}})}
    fileConsent?.let{id->AlertDialog(onDismissRequest={fileConsent=null},title={Text("Google salt okunur izin")},text={Text(
        "Yalnız "+rows.first{it.id==id}.title+" kapsamı istenir. "+(if(id=="drive")"Dosya adları, türleri ve tarihleri okunur; dosyalar indirilmez."else"Google ilgili belge türünü salt okumaya izin verir; APEX yalnız senin seçtiğin dosya kimliğini önizler. İçerik modele gönderilmez, değiştirilmez.")
    )},confirmButton={TextButton(onClick={fileConsent=null;perform{
        val r=api.call("POST","/owner-test/extensions/"+id+"/oauth/begin",session,JSONObject().put("approved",true));context.startActivity(Intent(Intent.ACTION_VIEW,ownerFileExtensionUri(r.getString("url"),id)))
    }}){Text("Google izin ekranını aç")}},dismissButton={TextButton(onClick={fileConsent=null}){Text("Vazgeç")}})}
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
    if(googleConsent)AlertDialog(onDismissRequest={googleConsent=false},title={Text("Google izinleri · yalnız okuma")},text={Column{
        Text("Bağlamak istediğin kapsamları seç. Yalnız seçilen kapsamlar istenir; yeniden bağlantı önceki ortak izni değiştirebilir.")
        Row(verticalAlignment=Alignment.CenterVertically){Checkbox(gmail,{gmail=it},enabled=rows.any{it.id=="gmail"&&it.enabled&&it.available});Text("Gmail konu ve tarih")}
        Row(verticalAlignment=Alignment.CenterVertically){Checkbox(calendar,{calendar=it},enabled=rows.any{it.id=="calendar"&&it.enabled&&it.available});Text("Takvim etkinlikleri")}
        Text("Mesaj gönderilmez, e-posta gövdesi okunmaz, takvim değiştirilmez.")
    }},confirmButton={TextButton(enabled=gmail||calendar,onClick={googleConsent=false;perform{
        val r=api.call("POST","/owner-test/personal/oauth/begin",session,JSONObject().put("gmail",gmail).put("calendar",calendar).put("approved",true))
        context.startActivity(Intent(Intent.ACTION_VIEW,ownerGoogleExtensionUri(r.getString("url"),gmail,calendar)))
    }}){Text("Google izin ekranını aç")}},dismissButton={TextButton(onClick={googleConsent=false}){Text("Vazgeç")}})
}
