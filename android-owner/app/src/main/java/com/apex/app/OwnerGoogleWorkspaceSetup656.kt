package com.apex.app

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

internal const val googleSetupOfficial656="https://console.cloud.google.com/auth/overview/personal"
internal const val googleSetupRevoke656="https://myaccount.google.com/connections"
internal const val googleSetupStatus656="/owner-test/google-workspace/setup/status"
internal const val googleSetupImport656="/owner-test/google-workspace/setup/import"
internal val googleSetupProviders656=setOf("gmail","calendar","drive","docs","sheets","slides","search_console")
internal val googleSetupRedirects656=mapOf("personal" to "https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/personal/oauth/callback","files" to "https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/extensions/google/callback")
private val prodClient656="265748255738-9mj15l6bcdtn1ua4ashbci1e7o1cinrp.apps.googleusercontent.com"
private const val maxFile656=6500
private fun keys656(j:JSONObject)=j.keys().asSequence().toSet()
internal data class GoogleSetupAvailability656(val enabled:Boolean,val configured:Boolean)
internal fun parseGoogleSetupStatus656(r:JSONObject):GoogleSetupAvailability656{
    require(r.optString("mode")=="personal"&&r.optString("scope")=="read_only"&&r.optString("operation")=="one_time_import")
    val d=r.getJSONObject("redirects");require(keys656(d)==googleSetupRedirects656.keys&&googleSetupRedirects656.all{d.optString(it.key)==it.value})
    val enabled=r.getBoolean("enabled");val configured=r.getBoolean("configured");require(enabled||!configured)
    return GoogleSetupAvailability656(enabled,configured)
}
/** Keep Google secrets solely in transient in-memory JSON; never display, persist, log or copy them. */
internal fun parseGoogleClient656(bytes:ByteArray,kind:String):JSONObject{
    require(bytes.size in 1..maxFile656)
    val s=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    val tokener=JSONTokener(s);val root=tokener.nextValue() as? JSONObject?:throw IllegalArgumentException();require(tokener.nextClean()=='\u0000')
    require(keys656(root)==setOf("web"));val w=root.getJSONObject("web")
    require(keys656(w).all{it in setOf("client_id","client_secret","project_id","auth_uri","token_uri","auth_provider_x509_cert_url","redirect_uris","javascript_origins")})
    val id=w.getString("client_id");require(id!=prodClient656&&id.matches(Regex("[0-9]{5,24}-[A-Za-z0-9_-]{10,150}\\.apps\\.googleusercontent\\.com")))
    require(w.getString("project_id").matches(Regex("[a-z][a-z0-9-]{4,28}[a-z0-9]")))
    require(w.getString("client_secret").matches(Regex("[A-Za-z0-9_-]{16,256}")))
    require(w.getString("auth_uri") in setOf("https://accounts.google.com/o/oauth2/auth","https://accounts.google.com/o/oauth2/v2/auth")&&w.getString("token_uri")=="https://oauth2.googleapis.com/token")
    require(!w.has("auth_provider_x509_cert_url")||w.getString("auth_provider_x509_cert_url")=="https://www.googleapis.com/oauth2/v1/certs")
    val redirects=w.getJSONArray("redirect_uris");require(redirects.length()==1&&redirects.getString(0)==googleSetupRedirects656[kind])
    require(!w.has("javascript_origins")||w.getJSONArray("javascript_origins").length()==0)
    return root
}
internal fun googleSetupImportBody656(personal:JSONObject,files:JSONObject,approved:Boolean,confirmed:Boolean):JSONObject{
    require(approved&&confirmed)
    val p=parseGoogleClient656(personal.toString().toByteArray(),"personal");val f=parseGoogleClient656(files.toString().toByteArray(),"files")
    val a=p.getJSONObject("web");val b=f.getJSONObject("web")
    require(a.getString("project_id")==b.getString("project_id")&&a.getString("client_id")!=b.getString("client_id")&&a.getString("client_secret")!=b.getString("client_secret"))
    return JSONObject().put("personal",p).put("files",f).put("approved",true).put("personalModeConfirmed",true).also{require(it.toString().toByteArray().size<=16384)}
}
internal suspend fun readGoogleClient656(context:Context,uri:Uri,kind:String):JSONObject=withContext(Dispatchers.IO){
    require(uri.scheme=="content")
    val bytes=ByteArray(maxFile656+1)
    try{
        var total=0;checkNotNull(context.contentResolver.openInputStream(uri)).use{input->while(total<bytes.size){val n=input.read(bytes,total,bytes.size-total);if(n<0)break;if(n==0)throw IllegalArgumentException();total+=n}}
        require(total in 1..maxFile656);val exact=bytes.copyOf(total);try{parseGoogleClient656(exact,kind)}finally{exact.fill(0)}
    }finally{bytes.fill(0)}
}
@Composable internal fun OwnerGoogleWorkspaceSetup656(request:ExtensionRequest655,onDismiss:()->Unit,onImported:()->Unit,openExternal:(Uri)->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var status by remember{mutableStateOf<GoogleSetupAvailability656?>(null)};var busy by remember{mutableStateOf(true)};var error by remember{mutableStateOf<String?>(null)}
    var personal by remember{mutableStateOf<JSONObject?>(null)};var files by remember{mutableStateOf<JSONObject?>(null)};var confirmed by remember{mutableStateOf(false)};var approved by remember{mutableStateOf(false)}
    suspend fun refresh(){status=parseGoogleSetupStatus656(request("GET",googleSetupStatus656,null))}
    fun refreshNow(){if(busy)return;busy=true;error=null;scope.launch{try{refresh()}catch(e:CancellationException){throw e}catch(_:Exception){status=null;error="Kurulum durumu doğrulanamadı."}finally{busy=false}}}
    LaunchedEffect(Unit){try{refresh()}catch(e:CancellationException){throw e}catch(_:Exception){status=null}finally{busy=false}}
    fun clear(){personal=null;files=null;approved=false;confirmed=false}
    fun select(uri:Uri?,kind:String){if(uri==null)return;if(busy||status?.enabled!=true||status?.configured==true)return;approved=false;error=null;busy=true;if(kind=="personal")personal=null else files=null;scope.launch{try{val v=readGoogleClient656(context,uri,kind);if(kind=="personal")personal=v else files=v}catch(e:CancellationException){throw e}catch(_:Exception){error="Dosya doğrulanamadı. Resmî Web uygulaması JSON dosyasını ve doğru yönlendirme adresini seç."}finally{busy=false}}}
    val personalPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){select(it,"personal")}
    val filesPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){select(it,"files")}
    val types=arrayOf("application/json","text/plain","application/octet-stream")
    fun openOfficial(url:String){try{openExternal(Uri.parse(url))}catch(_:Exception){error="Resmî Google sayfası açılamadı."}}
    fun copy(kind:String){val cm=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager;cm.setPrimaryClip(ClipData.newPlainText("APEX Google yönlendirme adresi",checkNotNull(googleSetupRedirects656[kind])))}
    Dialog(onDismissRequest={if(!busy){clear();onDismiss()}},properties=DialogProperties(usePlatformDefaultWidth=false,securePolicy=SecureFlagPolicy.SecureOn)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){Text("Google bağlantısı",style=MaterialTheme.typography.headlineSmall);TextButton(enabled=!busy,onClick={clear();onDismiss()}){Text("Kapat")}}
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(status?.configured==true){Text("Kurulum hazır. Hesabın henüz bağlı sayılmaz. Her Google hizmetinde Bağla'ya dokun ve resmî izin ekranını tamamla.");Button(modifier=Modifier.fillMaxWidth(),enabled=!busy,onClick={clear();onImported()}){Text("Eklentilere dön")}}
                    else if(status?.enabled!=true){
                         Text("Google bağlantısı henüz hazır değil. Hesabın bağlı değil.")
                         if(status==null)Text("APEX Test sunucusundan kurulum durumu alınamadı. Önce durumu yenile.")
                         else Text("APEX Test sunucusunda güvenli istemci aktarımı henüz etkin değil veya mevcut ayarlarla uyuşmuyor. Yalnızca uygulamayı güncellemek Google iznini açmaz. Önce sunucu kurulumu doğrulanmalı.")
                         Text("Google hesabının şifresini veya OAuth JSON dosyalarını sohbette paylaşma.")
                         OutlinedButton(enabled=!busy,onClick={refreshNow()},modifier=Modifier.fillMaxWidth()){Text("Kurulum durumunu yenile")}
                         TextButton(enabled=!busy,onClick={openOfficial(googleSetupOfficial656)}){Text("Resmî Google kurulumu")}
                     }
                    else {
                        Text("Bir kez kur, sonra Bağla",style=MaterialTheme.typography.titleLarge)
                        Text("1. Google'da kişisel (Personal) projeni aç. Kredi kartı veya ücretli paket açma. Aynı projede iki Web uygulaması OAuth istemcisi oluştur. Google'ın Personal koşullarını kendin onayla.")
                        Button(enabled=!busy,onClick={openOfficial(googleSetupOfficial656)},modifier=Modifier.fillMaxWidth()){Text("Google kurulumunu aç")}
                        Text("2. Yetkili yönlendirme adreslerini aşağıdaki iki düğmeyle ayrı istemcilere ekle. Başka adres veya JavaScript kaynağı ekleme. Gmail/Takvim ve Dosyalar/Search Console için ayrı JSON dosyalarını Google’dan indir.")
                        OutlinedButton(enabled=!busy,onClick={copy("personal")},modifier=Modifier.fillMaxWidth()){Text("Gmail/Takvim adresini kopyala")}
                        OutlinedButton(enabled=!busy,onClick={copy("files")},modifier=Modifier.fillMaxWidth()){Text("Dosyalar adresini kopyala")}
                        Text("3. İndirdiğin iki dosyayı seç. Şifreli APEX Test sunucusuna yalnız bu OAuth istemci bilgileri gönderilir. Gerçek Google hesabı izni bu aşamada verilmez. Dosyalar cihazda APEX tarafından kalıcı olarak saklanmaz; sohbetle paylaşma.")
                        Button(enabled=!busy,onClick={try{personalPicker.launch(types)}catch(_:Exception){error="Dosya seçici açılamadı."}},modifier=Modifier.fillMaxWidth()){Text(if(personal==null)"Gmail/Takvim JSON seç" else "Gmail/Takvim dosyası seçildi · Değiştir")}
                        Button(enabled=!busy,onClick={try{filesPicker.launch(types)}catch(_:Exception){error="Dosya seçici açılamadı."}},modifier=Modifier.fillMaxWidth()){Text(if(files==null)"Dosyalar JSON seç" else "Dosyalar dosyası seçildi · Değiştir")}
                        Text("4. İzinler: Gmail konu/tarih bilgisi, takvim etkinlikleri, Drive dosya bilgisi, seçilen Dokümanlar, E-Tablolar ve Slaytlar önizlemesi ve Search Console site mülkleri; yalnız okuma. Aynı kişisel Google projesinde kullandığın hizmetin API’sini etkinleştir: Gmail, Takvim, Drive, Dokümanlar, E-Tablolar, Slaytlar veya Search Console. Google’da her hizmeti ayrıca Bağla ile onaylarsın. E-posta gönderme, dosya değiştirme veya silme yoktur.")
                        Row(Modifier.fillMaxWidth().toggleable(value=confirmed,enabled=!busy,role=Role.Checkbox,onValueChange={confirmed=it}),verticalAlignment=Alignment.CenterVertically){Checkbox(checked=confirmed,onCheckedChange=null,enabled=!busy);Spacer(Modifier.width(8.dp));Text("Kişisel mod ve aynı Google projesini doğruladım.")}
                        Row(Modifier.fillMaxWidth().toggleable(value=approved,enabled=!busy,role=Role.Checkbox,onValueChange={approved=it}),verticalAlignment=Alignment.CenterVertically){Checkbox(checked=approved,onCheckedChange=null,enabled=!busy);Spacer(Modifier.width(8.dp));Text("İki JSON dosyasını APEX Test'e güvenli aktarmayı onaylıyorum.")}
                        Button(enabled=!busy&&personal!=null&&files!=null&&approved&&confirmed,onClick={busy=true;error=null;scope.launch{try{
                            val body=googleSetupImportBody656(checkNotNull(personal),checkNotNull(files),approved,confirmed);val result=request("POST",googleSetupImport656,body);require(result.getBoolean("configured")&&!result.getBoolean("connected")&&result.getString("next")=="google_consent_required");clear();refresh();require(status?.configured==true)
                        }catch(e:CancellationException){throw e}catch(_:Exception){clear();error="Aktarım doğrulanmadı. Durumu yenile; Google hesabı bağlı sayılmaz.";try{refresh()}catch(e:CancellationException){throw e}catch(_:Exception){status=null}}finally{busy=false}}},modifier=Modifier.fillMaxWidth()){Text("Güvenli kurulumu tamamla")}
                    }
                    error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                    Text("İstediğin zaman eklenti yönetiminden yerel bağlantıyı ayırabilir; Google'ın hesap bağlantıları sayfasından uzaktaki izni kaldırabilirsin.",style=MaterialTheme.typography.bodySmall)
                    TextButton(enabled=!busy,onClick={openOfficial(googleSetupRevoke656)}){Text("Google izinlerini yönet")}
                }
            }
        }
    }
}
