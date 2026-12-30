package com.apex.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Eklentiler. "Bağla" opens the service's own permission page and brings the owner back connected; there is no key to copy and
 * no setting to look for. Only what really works is listed: services the server has checked, and what the phone does by itself.
 * Server side: mcp-connectors.mjs, github-source.mjs, google-file-connectors.mjs.
 */
internal data class OwnerConnector(val id:String,val title:String,val description:String,val category:String,val connected:Boolean,val reauthorize:Boolean,val host:String,val connectionKnown:Boolean=true)
internal data class OwnerConnectors(val preparing:Boolean,val services:List<OwnerConnector>,val web:Boolean,val checkFailed:Boolean=false,val webKnown:Boolean=true)
/** The domains a permission page may stand on; an address outside them is never opened, whatever the server says. */
internal val connectorHosts671=mapOf("notion" to setOf("notion.com","notion.so"),"todoist" to setOf("todoist.net","todoist.com"),"linear" to setOf("linear.app"),"airtable" to setOf("airtable.com"),"monday" to setOf("monday.com"),"atlassian" to setOf("atlassian.com"),"asana" to setOf("asana.com"),"calendly" to setOf("calendly.com"),"canva" to setOf("canva.com"),"miro" to setOf("miro.com"),"gamma" to setOf("gamma.app"),"dropbox" to setOf("dropbox.com"),"sentry" to setOf("sentry.dev","sentry.io"),"vercel" to setOf("vercel.com"),"netlify" to setOf("netlify-mcp.netlify.app","netlify.com"),"supabase" to setOf("supabase.com"),"huggingface" to setOf("huggingface.co"),"thy" to setOf("turkishtechlab.com","turkishairlines.com","thy.com"))
internal fun parseOwnerConnectors(j:JSONObject):OwnerConnectors{
    val rows=j.getJSONArray("services");require(rows.length()<=40)
    val web=j.optJSONObject("web")?.opt("connected") as? Boolean
    return OwnerConnectors(j.optBoolean("preparing"),(0 until rows.length()).mapNotNull{rows.optJSONObject(it)}.filter{it.optString("id") in connectorHosts671}.map{r->
        val connected=r.opt("connected") as? Boolean
        OwnerConnector(r.getString("id"),r.getString("title").take(60),r.optString("description").take(160),r.optString("category").take(40),connected==true,r.optBoolean("reauthorize"),r.optString("host").take(120),connected!=null)
    }.distinctBy{it.id},web==true,j.optBoolean("checkFailed"),web!=null)
}
internal fun connectorUri671(raw:String,id:String):Uri{
    val u=Uri.parse(raw);val host=u.host.orEmpty();require(u.scheme=="https"&&u.userInfo.isNullOrEmpty()&&u.port in setOf(-1,443)&&connectorHosts671[id].orEmpty().any{host==it||host.endsWith(".$it")})
    require(u.getQueryParameter("redirect_uri")=="https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/connectors/callback"&&u.getQueryParameter("code_challenge_method")=="S256"&&!u.getQueryParameter("state").isNullOrBlank());return u
}
/** The permission page opens as a tab on top of APEX (Chrome and most browsers), so coming back needs no search for the app. */
internal fun openConsent671(c:Context,u:Uri)=c.startActivity(Intent(Intent.ACTION_VIEW,u).putExtras(Bundle().apply{putBinder("android.support.customtabs.extra.SESSION",null)}).putExtra("android.support.customtabs.extra.TOOLBAR_COLOR",0xFF000000.toInt()))

internal enum class ExtKind{GITHUB,ANTIGRAVITY,GOOGLE,CONNECTOR,WEB,CALENDAR,DOCUMENT,MAIL,MAP,PDF,SHARE,WHATSAPP}
internal data class Ext671(val id:String,val title:String,val detail:String,val category:String,val kind:ExtKind,val connected:Boolean=false,val reauthorize:Boolean=false,val phone:Boolean=false,val enabled:Boolean=true,val partial:Boolean=false,val statusUnknown:Boolean=false,val setupRequired:Boolean=false,val serverUnsupported:Boolean=false){
    val needsConnection get()=!phone||kind==ExtKind.CALENDAR
    val action get()=when{serverUnsupported->"Sunucu güncellemesi";statusUnknown->"Yenile";setupRequired->"Kurulum";connected||partial->"Yönet";reauthorize->"Yeniden bağla";needsConnection->"Bağla";else->"Aç"}
    val status get()=when{serverUnsupported->"Sunucu güncellenmeli";statusUnknown->"Durum doğrulanmadı";setupRequired->"Kurulum gerekli";connected->"Bağlı";partial->"Kısmi izin";reauthorize->"İzni sona ermiş";needsConnection->"Bağlı değil";else->"Telefonunda hazır"}
}
private val googleText671=mapOf("gmail" to "Gelen kutunun konu ve tarihlerini okur","calendar" to "Yaklaşan etkinliklerini okur","drive" to "Dosyalarını adıyla arar","docs" to "Seçtiğin belgeyi okur","sheets" to "Seçtiğin tabloyu okur","slides" to "Seçtiğin sunumu okur","search_console" to "Yetkili sitelerini ve izin düzeylerini listeler")
/** Every row the screen shows. A service that cannot be connected right now has no row, so there is no button that does nothing. */
internal fun extRows671(server:OwnerExtensionsState?,connectors:OwnerConnectors?,calendar:Boolean,answer:Boolean,whatsapp:Boolean):List<Ext671> = buildList{
    fun live(id:String)=server?.items?.firstOrNull{it.id==id}
    live("github")?.takeIf{it.available||it.connected||it.status=="partial"||it.status=="connection_check_failed"}?.let{add(Ext671("github","GitHub",if(it.status=="partial")"Depo bilgisi izni var; kod yazma yetkisi ayrıca doğrulanmalı." else "Depolarını okur; yetkili işlerde kodu ayrı dala yazar","Geliştirme",ExtKind.GITHUB,it.connected,it.status=="reauthorization_required",partial=it.status=="partial",statusUnknown=it.status=="connection_check_failed"))}
    add(Ext671("calendar","Takvim","Google Takvim’indeki etkinlikleri okur, yenisini ekler","Takvim",ExtKind.CALENDAR,calendar,phone=true))
    // A failed /connectors status request is UNKNOWN, not absence or a disconnected result. Keep the recovery control available.
    add(Ext671("web","Web araştırması","Sorunu internette arar; Muse araştırmada kullanır","Web",ExtKind.WEB,connectors?.web==true,statusUnknown=connectors?.webKnown!=true))
    add(Ext671("documents","Drive ve belgeler","Drive’dan ya da telefondan seçtiğin belgeyi okur","Dosyalar ve belgeler",ExtKind.DOCUMENT,phone=true))
    live("antigravity")?.takeIf{it.connected}?.let{add(Ext671("antigravity","Google Antigravity","Uygulama ve oyun yapar, dosyası İndirilenler’e iner","Yapay zekâ",ExtKind.ANTIGRAVITY,true))}
    for((id,text) in googleText671)if(id!="calendar"&&server!=null){
        val r=live(id);val spec=ownerExtensionCatalog.first{it.id==id};val category=if(id=="gmail")"E-posta" else if(id=="search_console")"Web" else "Dosyalar ve belgeler"
        add(Ext671(id,spec.title,text,category,ExtKind.GOOGLE,r?.connected==true,r?.status=="reauthorization_required",enabled=r!=null&&r.implemented,statusUnknown=r?.status=="connection_check_failed",setupRequired=r?.status=="configuration_required",serverUnsupported=r==null))
    }
    connectors?.services?.forEach{add(Ext671(it.id,it.title,it.description,it.category,ExtKind.CONNECTOR,it.connected,it.reauthorize,statusUnknown=!it.connectionKnown))}
    add(Ext671("mail","E-posta",if(answer)"Son cevabı e-posta taslağı yapar" else "E-posta taslağı açar","E-posta",ExtKind.MAIL,phone=true))
    add(Ext671("maps","Haritalar","Yeri haritada açar, yol tarifi alırsın","Seyahat",ExtKind.MAP,phone=true))
    add(Ext671("pdf","PDF belge",if(answer)"Son cevabı PDF olarak İndirilenler’e koyar" else "Bu sohbette bir cevap olunca açılır","Dosyalar ve belgeler",ExtKind.PDF,phone=true,enabled=answer))
    add(Ext671("share","Paylaş",if(answer)"Son cevabı başka bir uygulamaya gönderir" else "Bu sohbette bir cevap olunca açılır","Mesajlaşma",ExtKind.SHARE,phone=true,enabled=answer))
    if(whatsapp)add(Ext671("whatsapp","WhatsApp",if(answer)"Son cevabı WhatsApp’ta paylaşır" else "WhatsApp’ı açar","Mesajlaşma",ExtKind.WHATSAPP,phone=true))
}
/** A mutation receipt is not evidence that the independently refreshed connection state agrees. */
internal enum class ExtensionReadback683 { CONNECTED, PARTIAL, DISCONNECTED, UNKNOWN }
/** Immutable attempt identity keeps a new permission flow distinct from an older poll, even for the same service. */
internal data class ConsentAttempt684(val id:String,val title:String,val kind:ExtKind,val serial:Int)
internal data class ConsentTiming684(val waitingAttempts:Int=60,val waitingDelayMs:Long=5000L,val returnedAttempts:Int=12,val returnedDelayMs:Long=1500L)
internal fun consentResult684(title:String,state:ExtensionReadback683,manual:Boolean):String=when(state){
    ExtensionReadback683.CONNECTED->"$title bağlandı."
    ExtensionReadback683.PARTIAL->"$title için yalnız kısmi izin doğrulandı. Yönet bölümünü kontrol et."
    ExtensionReadback683.DISCONNECTED->"$title son denetimde bağlı değildi. "+(if(manual)"Bekleme durduruldu. " else "İzin bekleme süresi doldu. ")+"Bağla veya Kurulum ile tekrar deneyebilirsin."
    ExtensionReadback683.UNKNOWN->"$title bağlantısı doğrulanamadı. "+(if(manual)"Bekleme durduruldu. " else "İzin bekleme süresi doldu. ")+"Önce Yenile; doğrulanana kadar bağlı sayılmaz."
}

internal fun extensionReadback683(kind:ExtKind,id:String,server:OwnerExtensionsState?,connectors:OwnerConnectors?):ExtensionReadback683 {
    return when(kind){
        ExtKind.GITHUB,ExtKind.GOOGLE->{
            val row=server?.items?.firstOrNull{it.id==id}
            when{
                row==null||!row.connectionKnown||row.status in setOf("connection_check_failed","authorization_pending")->ExtensionReadback683.UNKNOWN
                row.connected&&row.status=="connected"->ExtensionReadback683.CONNECTED
                row.status=="partial"->ExtensionReadback683.PARTIAL
                !row.connected&&row.status in setOf("authorization_required","configuration_required","reauthorization_required","disabled","catalog")->ExtensionReadback683.DISCONNECTED
                else->ExtensionReadback683.UNKNOWN
            }
        }
        ExtKind.WEB->when{
            connectors==null||!connectors.webKnown->ExtensionReadback683.UNKNOWN
            connectors.web->ExtensionReadback683.CONNECTED
            else->ExtensionReadback683.DISCONNECTED
        }
        ExtKind.CONNECTOR->{
            val row=connectors?.services?.firstOrNull{it.id==id}
            when{row==null||!row.connectionKnown->ExtensionReadback683.UNKNOWN;row.connected->ExtensionReadback683.CONNECTED;else->ExtensionReadback683.DISCONNECTED}
        }
        else->ExtensionReadback683.UNKNOWN
    }
}
internal fun extPrompt671(r:Ext671)=when(r.id){"notion"->"Notion’da son düzenlediğim sayfaları göster";"todoist"->"Todoist’te bugünkü görevlerimi göster";"linear"->"Linear’da bana atanmış açık işleri göster";"airtable"->"Airtable’daki tablolarımı listele";"monday"->"monday.com’daki panolarımı listele";"atlassian"->"Jira’da bana atanmış açık işleri göster";"asana"->"Asana’da bugünkü görevlerimi göster";"calendly"->"Calendly’de bu haftaki randevularımı göster"
    "canva"->"Canva’daki son tasarımlarımı göster";"miro"->"Miro’daki panolarımı listele";"gamma"->"Gamma’da kısa bir sunum hazırla: ";"dropbox"->"Dropbox’ta son dosyalarımı göster";"sentry"->"Sentry’de son hataları göster";"vercel"->"Vercel’deki projelerimi listele";"netlify"->"Netlify’daki sitelerimi listele";"supabase"->"Supabase’deki projelerimi listele";"huggingface"->"Hugging Face’te Türkçe konuşma modeli ara";"thy"->"Türk Hava Yolları ile yarın İstanbul’dan Ankara’ya uçuşları göster"
    "web"->"İnternette ara: ";"calendar"->"Bu hafta takvimimde ne var?";"github"->"Depolarımı listele";else->""}
/** Web failures from Worker681 are typed, safe codes. Do not turn a provider denial into an account error or a paid recommendation. */
internal fun webFailure682(e:Throwable):String{
    val h=e as? OwnerHttpError ?: return "Web araştırmasının bağlantısı doğrulanamadı. İnternetini kontrol et; bağlantı açık sayılmadı."
    val reason=when(h.code){
        "connector_upstream_forbidden"->"Arama sağlayıcısı ücretsiz bağlantıyı reddetti (sağlayıcı HTTP 403). Ücretli aramaya geçilmedi."
        "connector_upstream_rate_limited"->"Arama sağlayıcısı ücretsiz kullanım sınırı bildirdi (sağlayıcı HTTP 429). Ücretli aramaya geçilmedi; daha sonra dene."
        "connector_protocol_unsupported"->"Arama sağlayıcısı ile desteklenen bağlantı protokolü uyuşmadı."
        "connector_response_timeout"->"Arama sağlayıcısı süre sınırında yanıt vermedi."
        "connector_answer_invalid"->"Arama sağlayıcısından doğrulanabilir bir bağlantı yanıtı alınamadı."
        "connector_answer_too_large"->"Arama sağlayıcısının yanıtı güvenli boyut sınırını aştı."
        "connector_tool_failed"->"Arama sağlayıcısı test isteğini tamamlayamadı."
        "connector_unreachable"->"Arama sağlayıcısına ulaşılamadı; kesin sağlayıcı nedeni doğrulanmadı."
        "connector_busy"->"Arama sağlayıcısı şu an yoğun."
        "connector_session_lost"->"Arama sağlayıcısının bağlantı oturumu sona erdi."
        "connector_request_invalid"->"APEX web bağlantı isteğini doğrulayamadı."
        "connector_state_unavailable"->"APEX web bağlantı kaydı şu anda okunamadı."
        "owner_auth_required"->"APEX kişisel oturumu doğrulanamadı."
        "isolated_test_unavailable"->"APEX web bağlantı hizmeti yanıtı hazırlayamadı."
        else->null
    }
    val safeCode=h.code.takeIf{reason!=null}
    return (reason?:"Web bağlantısı tamamlanamadı; sağlayıcı nedeni doğrulanmadı.")+
        " (APEX HTTP "+h.status+(safeCode?.let{" · "+it}?:"")+")"
}
internal fun extFailure671(e:Throwable,title:String):String=if(title=="Web araştırması")webFailure682(e) else when((e as? OwnerHttpError)?.code){
    "connector_unavailable","connector_refused_app","connector_not_offered"->"$title şu an yeni bağlantı kabul etmiyor."
    "connector_already_connected"->"$title zaten bağlı.";"connector_permission_ended"->"$title izni sona ermiş. Bağla’ya yeniden dokun."
    "connector_unreachable","connector_answer_invalid","connector_busy"->"$title şu an cevap vermedi. Biraz sonra yeniden dene."
    "provider_cf_quota_exhausted"->"Günlük ücretsiz kota doğrulanmış olarak doldu. Gece 03:00’te yenilenir.";"provider_rate_limit"->"Ücretsiz model şu an yoğun veya güvenlik payı yeterli değil; kota doldu sayılmaz.";"input_too_large_or_secret"->"Bu dosyada şifre ya da anahtar gibi görünen bir yazı var, gönderilmedi."
    else->if((e as? OwnerHttpError)?.status==404)"$title için APEX sunucusunun güncellenmesi gerekiyor." else ownerConnectorFailureText(e)
}
/** What the screen may do with the chat behind it. */
internal class ExtensionChat671(val title:String="APEX",val answer:String?=null,val onPrompt:(String)->Unit={},val onAntigravity:()->Unit={},val onTurns:(String,String)->Unit={_,_->})

@Composable internal fun OwnerExtensionsDialog671(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onOpenGithub:(Boolean)->Unit,request:ExtensionRequest655,chat:ExtensionChat671=ExtensionChat671(),externalOpen:((Uri)->Unit)?=null,motionSample:((Int,Int,Int)->Unit)?=null){
    OwnerExtensionsDialog684(api,session,onClose,onOpenGithub,request,chat,externalOpen,motionSample,ConsentTiming684())
}
@Composable internal fun OwnerExtensionsDialog684(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onOpenGithub:(Boolean)->Unit,request:ExtensionRequest655,chat:ExtensionChat671,externalOpen:((Uri)->Unit)?,motionSample:((Int,Int,Int)->Unit)?,timing:ConsentTiming684){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var server by remember(session.identityKey){mutableStateOf<OwnerExtensionsState?>(null)};var connectors by remember(session.identityKey){mutableStateOf<OwnerConnectors?>(null)}
    var serverOld by remember{mutableStateOf(false)};var loaded by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(true)};var note by remember{mutableStateOf<String?>(null)};var bad by remember{mutableStateOf(false)}
    var pending by remember(session.identityKey){mutableStateOf<ConsentAttempt684?>(null)};var serial by remember(session.identityKey){mutableIntStateOf(0)};var returned by remember(session.identityKey){mutableIntStateOf(0)};var selected by remember{mutableStateOf<String?>(null)};var cutting by remember{mutableStateOf<Ext671?>(null)}
    var calendar by remember{mutableStateOf(PhoneCalendar.connected(context))};var ask by remember{mutableStateOf<String?>(null)};var document by remember{mutableStateOf<PhoneDocument?>(null)};var preview by remember{mutableStateOf<String?>(null)}
    var permissions by remember{mutableStateOf(false)};var models by remember{mutableStateOf(false)};var googleSetup by remember{mutableStateOf(false)}
    val whatsapp=remember{listOf("com.whatsapp","com.whatsapp.w4b").firstOrNull{context.packageManager.getLaunchIntentForPackage(it)!=null}}
    val rows=extRows671(server,connectors,calendar,chat.answer!=null,whatsapp!=null)
    fun say(text:String?,wrong:Boolean=false){note=text;bad=wrong}
    suspend fun reload(){
        val failures=mutableListOf<String>()
        try{server=parseOwnerExtensions(request("GET","/owner-test/extensions",null))}catch(e:CancellationException){throw e}catch(e:Exception){server=null;failures.add("GitHub ve hesap eklentileri: "+ownerConnectorFailureText(e))}
        try{connectors=parseOwnerConnectors(request("GET","/owner-test/connectors",null));serverOld=false;if(connectors?.checkFailed==true)failures.add("Bazı web eklentilerinin izin kaydı doğrulanamadı.")}catch(e:CancellationException){throw e}catch(e:Exception){connectors=null;serverOld=(e as? OwnerHttpError)?.status==404;if(!serverOld)failures.add("Web ve diğer eklentiler: "+ownerConnectorFailureText(e))}
        loaded=server!=null||connectors!=null
        val p=pending;val verified=p!=null&&extensionReadback683(p.kind,p.id,server,connectors)==ExtensionReadback683.CONNECTED
        if(verified&&p!=null&&pending==p){pending=null;say(consentResult684(p.title,ExtensionReadback683.CONNECTED,false))}
        if(failures.isNotEmpty())say((if(verified&&p!=null)consentResult684(p.title,ExtensionReadback683.CONNECTED,false)+"\n" else "")+failures.joinToString("\n"),true)
    }
    fun run(title:String,block:suspend ()->Unit){if(busy)return;busy=true;say(null);scope.launch{try{block()}catch(e:CancellationException){throw e}catch(e:Exception){say(extFailure671(e,title),true)}finally{busy=false}}}
    fun go(i:Intent,missing:String){if(runCatching{context.startActivity(i)}.isFailure)say(missing,true)}
    fun consent(u:Uri){if(externalOpen!=null)externalOpen(u)else openConsent671(context,u)}
    fun pendingConsent(r:Ext671,u:Uri){
        returned=0;val attempt=ConsentAttempt684(r.id,r.title,r.kind,++serial);pending=attempt
        try{consent(u)}catch(e:Exception){if(pending==attempt)pending=null;throw e}
    }
    fun finishWaiting(attempt:ConsentAttempt684,manual:Boolean){
        if(pending!=attempt)return
        val actual=extensionReadback683(attempt.kind,attempt.id,server,connectors)
        pending=null
        say(consentResult684(attempt.title,actual,manual),actual!=ExtensionReadback683.CONNECTED)
    }
    val calendarPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(ok){PhoneCalendar.set(context,true);calendar=true;say("Takvim bağlandı.")}else say("Takvim izni verilmedi. İstersen Bağla’ya yeniden dokun.",true)}
    val pickDocument=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null&&!busy){busy=true;say(null);scope.launch{try{document=withContext(Dispatchers.IO){readPhoneDocument(context,uri)}}catch(e:CancellationException){throw e}catch(e:Exception){say((e as? DocumentProblem)?.say?:"Dosya okunamadı.",true)}finally{busy=false}}}}
    fun connect(r:Ext671){when(r.kind){
        ExtKind.GITHUB->run(r.title){
            val x=try{request("POST","/owner-test/extensions/github/connect",JSONObject().put("approved",true))}catch(e:OwnerHttpError){if(e.status !in setOf(404,503))throw e;null}
            if(x?.opt("connected")==true||x?.opt("partial")==true){
                reload()
                val actual=extensionReadback683(r.kind,r.id,server,connectors)
                when{
                    x?.opt("connected")==true&&x?.opt("partial")!=true&&actual==ExtensionReadback683.CONNECTED->say("GitHub bağlandı.")
                    x?.opt("partial")==true&&x?.opt("connected")!=true&&actual==ExtensionReadback683.PARTIAL->say("GitHub depo izni kısmen bağlı. Yazma yetkisi ayrıca doğrulanmalı.")
                    else->say("GitHub bağlantısı yeniden doğrulanamadı. Durumu yenile.",true)
                }
            }else onOpenGithub(true)}
        ExtKind.CONNECTOR->run(r.title){val x=request("POST","/owner-test/connectors/${r.id}/begin",JSONObject().put("approved",true));val u=connectorUri671(x.getString("url"),r.id);pendingConsent(r,u)}
        ExtKind.WEB->run(r.title){
            val verified=request("POST","/owner-test/connectors/web",JSONObject().put("approved",true).put("on",true)).opt("connected")==true
            reload()
            if(verified&&extensionReadback683(r.kind,r.id,server,connectors)==ExtensionReadback683.CONNECTED)say("Web araştırması açıldı.")
            else say("Web araştırmasının bağlantısı yeniden doğrulanamadı; açık olduğu onaylanmadı.",true)
        }
        ExtKind.GOOGLE->if(r.serverUnsupported){say("Search Console için Test sunucusu güncellenmeli.",true)}else if(r.setupRequired){googleSetup=true}else run(r.title){val gmail=r.id=="gmail"
            // Connect only the service selected by the owner, with fresh revisions; never enable another service.
            suspend fun enableSelected(action:String){val current=checkNotNull(server);request("POST","/owner-test/extensions/${r.id}/control",JSONObject().put("approved",true).put("revision",current.revision).put("action",action));reload()}
            if(server?.items?.firstOrNull{it.id==r.id}?.installed==false)enableSelected("install")
            if(server?.items?.firstOrNull{it.id==r.id}?.enabled==false)enableSelected("enable")
            require(server?.items?.firstOrNull{it.id==r.id}?.enabled==true)
            val x=try{
                if(gmail)request("POST","/owner-test/personal/oauth/begin",JSONObject().put("approved",true).put("gmail",true).put("calendar",false)) else request("POST","/owner-test/extensions/${r.id}/oauth/begin",JSONObject().put("approved",true))
            }catch(e:OwnerHttpError){
                if(e.code !in setOf("personal_oauth_configuration_required","google_files_configuration_required"))throw e
                // The server says the OAuth application is not configured, not that the user denied consent.
                reload();googleSetup=true;return@run
            }
            val u=if(gmail)ownerGoogleExtensionUri(x.getString("url"),true,false)else ownerFileExtensionUri(x.getString("url"),r.id);pendingConsent(r,u)}
        ExtKind.CALENDAR->if(PhoneCalendar.permitted(context)){PhoneCalendar.set(context,true);calendar=true;say("Takvim bağlandı.")}else calendarPermission.launch(android.Manifest.permission.READ_CALENDAR)
        else->{}
    }}
    fun open(r:Ext671){val plain=chat.answer?.let(::playPlainText);when(r.kind){
        ExtKind.DOCUMENT->runCatching{pickDocument.launch(arrayOf("*/*"))}.onFailure{say("Dosya seçici açılamadı.",true)}
        ExtKind.MAIL->go(playMailIntent(if(plain==null)"" else chat.title,plain.orEmpty()),"Telefonunda e-posta uygulaması bulunamadı.")
        ExtKind.MAP->ask="map"
        ExtKind.PDF->if(plain!=null)run(r.title){val name=withContext(Dispatchers.IO){playPdf(context,chat.title,plain)};say(if(name!=null)"$name İndirilenler klasöründe." else "PDF kaydedilemedi.",name==null)}
        ExtKind.SHARE->if(plain!=null)go(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,plain),"Paylaş"),"Paylaşılamadı.")
        ExtKind.WHATSAPP->if(plain!=null)go(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,plain).setPackage(whatsapp),"WhatsApp açılamadı.")else context.packageManager.getLaunchIntentForPackage(whatsapp.orEmpty())?.let{go(it,"WhatsApp açılamadı.")}
        else->{}
    }}
    fun primary(r:Ext671){
        if(pending!=null&&r.kind in setOf(ExtKind.GOOGLE,ExtKind.CONNECTOR)&&r.action in setOf("Bağla","Yeniden bağla")){
            say("Önce mevcut izin beklemesini bitir veya izni tamamla.",true);return
        }
        when(r.action){"Yönet"->selected=r.id;"Aç"->open(r);"Yenile"->run(r.title){reload()};else->connect(r)}
    }
    fun disconnect(r:Ext671){selected=null;if(r.kind==ExtKind.CALENDAR){PhoneCalendar.set(context,false);calendar=false;say("Takvim ayrıldı. APEX artık okumuyor.");return}
        run(r.title){val yes=JSONObject().put("approved",true);val result=when(r.kind){
            ExtKind.GITHUB->request("POST","/owner-test/extensions/github/disconnect",yes);ExtKind.CONNECTOR->request("POST","/owner-test/connectors/${r.id}/disconnect",yes);ExtKind.WEB->request("POST","/owner-test/connectors/web",yes.put("on",false))
            ExtKind.GOOGLE->if(r.id=="gmail")request("POST","/owner-test/personal/oauth/disconnect",yes.put("id","gmail"))else request("POST","/owner-test/extensions/${r.id}/disconnect",yes);else->null};reload()
            if(result?.opt("connected")==false&&extensionReadback683(r.kind,r.id,server,connectors)==ExtensionReadback683.DISCONNECTED)say(r.title+" ayrıldı.")
            else say(r.title+" bağlantısının kesildiği doğrulanamadı. Durumu yenile.",true)}}
    LaunchedEffect(session.identityKey){try{reload()}catch(e:CancellationException){throw e}catch(e:Exception){say(ownerConnectorFailureText(e),true)}finally{busy=false}}
    // Services are checked a few at a time on the server; the list grows by itself while this screen is open.
    LaunchedEffect(connectors?.preparing){var turn=0;while(connectors?.preparing==true&&turn++<14){delay(2500);if(!busy)runCatching{connectors=parseOwnerConnectors(request("GET","/owner-test/connectors",null))}}}
    // Back from a permission page: the real state is asked, nothing has to be pressed.
    val owner=remember(context){generateSequence(context){(it as? android.content.ContextWrapper)?.baseContext}.filterIsInstance<androidx.lifecycle.LifecycleOwner>().firstOrNull()}
    if(owner!=null)DisposableEffect(owner){val o=LifecycleEventObserver{_,e->if(e==Lifecycle.Event.ON_RESUME){calendar=PhoneCalendar.connected(context);if(pending!=null)returned++}};owner.lifecycle.addObserver(o);onDispose{owner.lifecycle.removeObserver(o)}}
    LaunchedEffect(returned,pending){
        val attempt=pending?:return@LaunchedEffect
        val back=returned>0
        repeat(if(back)timing.returnedAttempts else timing.waitingAttempts){
            delay(if(back)timing.returnedDelayMs else timing.waitingDelayMs)
            if(pending!=attempt)return@LaunchedEffect
            if(!busy){busy=true;try{reload()}catch(e:CancellationException){throw e}catch(_:Exception){}finally{busy=false}}
        }
        finishWaiting(attempt,false)
    }
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){
            OwnerExtensionsCatalog684(rows,loaded,busy,pending?.id,note,bad,serverOld,connectors?.preparing==true,onClose,{run("Eklentiler"){reload()}},{selected=it.id},::primary,{permissions=true},{models=true},motionSample,pending?.title,{pending?.let{finishWaiting(it,true)}})
        }
    }
    selected?.let{id->rows.firstOrNull{it.id==id}?.let{r->Extension671Detail(r,busy,calendar,onClose={selected=null},onPrimary={if(!r.connected&&!r.partial){selected=null;primary(r)}},onCut={cutting=r},
         onCompletePartial=if(r.kind==ExtKind.GITHUB&&r.partial){{selected=null;onOpenGithub(true)}}else null,
        onChat=extPrompt671(r).takeIf{it.isNotBlank()&&(r.connected||r.partial)}?.let{p->{selected=null;chat.onPrompt(p)}},
        onExtra=when{!r.connected&&!r.partial->null;r.kind==ExtKind.GITHUB->"Depolarımı aç" to {selected=null;onOpenGithub(false)};r.kind==ExtKind.ANTIGRAVITY->"Antigravity’yi aç" to {selected=null;chat.onAntigravity()};r.kind==ExtKind.CALENDAR->"Etkinlik ekle" to {ask="calendar"};r.kind==ExtKind.GOOGLE&&r.id!="gmail"->(if(r.id=="drive")"Dosya ara" else if(r.id=="search_console")"Sitelerimi listele" else "Belge oku") to {preview=r.id};else->null})}}
    cutting?.let{r->AlertDialog(onDismissRequest={cutting=null},title={Text("${r.title} ayrılsın mı?")},text={Text(if(r.kind==ExtKind.CALENDAR)"APEX takvimini okumayı bırakır. Etkinliklerin yerinde kalır." else "APEX bu hesabı kullanmayı bırakır ve iznini siler. Hesabındaki hiçbir şey silinmez.")},confirmButton={TextButton(onClick={cutting=null;disconnect(r)}){Text("Ayır")}},dismissButton={TextButton(onClick={cutting=null}){Text("Vazgeç")}})}
    ask?.let{kind->ExtensionAsk(kind,{ask=null}){text->ask=null;if(kind=="map")go(playMapIntent(text),"Telefonunda harita uygulaması bulunamadı.")else parsePlayEvent(text)?.let{go(playEventIntent(it),"Telefonunda takvim uygulaması bulunamadı.")}}}
    document?.let{d->Document671Ask(d,busy,{document=null}){q->run("Belge"){val x=request("POST","/owner-test/document",JSONObject().put("name",d.name).put("text",d.text).put("question",q));val out=x.getString("text").trim();require(out.isNotEmpty());document=null;chat.onTurns(q+"\n(${d.name})",out+(if(d.cut)"\n\nBelge uzun olduğu için ilk $DOCUMENT_CHARS harfini okudum." else ""))}}}
    preview?.let{id->GooglePreview671(id,{preview=null}){body->request("POST","/owner-test/extensions/$id/preview",body)}}
    if(permissions)OwnerPermissionsDialog(api,session,{permissions=false})
    if(models)OwnerConnectionsScreen(api,session,{},{models=false})
    if(googleSetup)OwnerGoogleWorkspaceSetup656(request,{googleSetup=false},{googleSetup=false;run("Google"){reload()}},::consent)
}

private val categories671=listOf("Tümü","Bağlı","Dosyalar ve belgeler","Takvim","E-posta","Geliştirme","İş ve ekip","Tasarım ve medya","Mesajlaşma","Web","Seyahat","Yapay zekâ")
@Composable internal fun OwnerExtensionsCatalog671(rows:List<Ext671>,loaded:Boolean,busy:Boolean,pending:String?,note:String?,bad:Boolean,serverOld:Boolean,preparing:Boolean,onClose:()->Unit,onRefresh:()->Unit,onDetail:(Ext671)->Unit,onPrimary:(Ext671)->Unit,onPermissions:()->Unit,onModels:()->Unit,motionSample:((Int,Int,Int)->Unit)?=null){
    OwnerExtensionsCatalog684(rows,loaded,busy,pending,note,bad,serverOld,preparing,onClose,onRefresh,onDetail,onPrimary,onPermissions,onModels,motionSample,null,null)
}
@Composable private fun OwnerExtensionsCatalog684(rows:List<Ext671>,loaded:Boolean,busy:Boolean,pending:String?,note:String?,bad:Boolean,serverOld:Boolean,preparing:Boolean,onClose:()->Unit,onRefresh:()->Unit,onDetail:(Ext671)->Unit,onPrimary:(Ext671)->Unit,onPermissions:()->Unit,onModels:()->Unit,motionSample:((Int,Int,Int)->Unit)?,pendingTitle:String?,onEndPending:(()->Unit)?){
    var tab by remember{mutableStateOf("Tümü")};var search by remember{mutableStateOf("")};var paused by remember{mutableStateOf(false)};var shuffle by remember{mutableIntStateOf(0)}
    val connected=rows.count{it.connected}
    val visible=rows.filter{r->(tab=="Tümü"||tab=="Bağlı"&&r.connected||tab==r.category)&&(search.isBlank()||(r.title+" "+r.detail+" "+r.category).contains(search.trim(),ignoreCase=true))}.sortedByDescending{it.connected}
    val suggestions=remember(rows.map{it.id to it.status},shuffle){rows.map{ExtensionSuggestion655(it.id,it.title,it.category,it.status)}.let{if(shuffle==0)it else it.shuffled(kotlin.random.Random(shuffle))}}
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=14.dp)){
        Row(Modifier.fillMaxWidth().padding(top=6.dp),verticalAlignment=Alignment.CenterVertically){
            Surface(onClick=onClose,color=CardColor,shape=RoundedCornerShape(50),modifier=Modifier.size(40.dp)){Box(contentAlignment=Alignment.Center){Icon(Icons.Default.Close,"Kapat")}}
            Spacer(Modifier.weight(1f))
            Surface(onClick={tab="Bağlı";search=""},color=CardColor,shape=RoundedCornerShape(50),modifier=Modifier.semantics{contentDescription="$connected bağlı hizmet"}){
                Row(Modifier.padding(horizontal=10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    rows.filter{it.connected}.take(3).forEach{OwnerServiceLogo(it.id,Modifier.size(18.dp))}
                    Text("$connected bağlı",fontSize=12.sp,fontWeight=FontWeight.SemiBold)}}
        }
        Row(Modifier.fillMaxWidth().padding(top=10.dp,bottom=9.dp),verticalAlignment=Alignment.CenterVertically){
            Text("Eklentiler",fontSize=21.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
            Surface(color=CardColor,shape=RoundedCornerShape(50)){Row(Modifier.height(36.dp),verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick={paused=!paused},modifier=Modifier.size(39.dp)){Icon(if(paused)Icons.Default.PlayArrow else Icons.Default.Pause,if(paused)"Önerileri oynat" else "Önerileri duraklat",modifier=Modifier.size(18.dp))}
                IconButton(onClick={shuffle++},modifier=Modifier.size(39.dp)){Icon(Icons.Default.Shuffle,"Önerileri karıştır",modifier=Modifier.size(18.dp))}}}
        }
        OwnerExtensionCarousel655(suggestions,{s->rows.firstOrNull{it.id==s.id}?.let(onDetail)},paused,motionSample)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
            categories671.filter{c->c=="Tümü"||c=="Bağlı"||rows.any{it.category==c}}.forEach{label->Surface(onClick={tab=label},shape=RoundedCornerShape(50),color=if(tab==label)Color.White else Color.Transparent){Text(label,color=if(tab==label)Color.Black else TextMain,fontSize=12.sp,modifier=Modifier.padding(horizontal=12.dp,vertical=7.dp))}}
        }
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        val waiting=pendingTitle?:pending?.let{p->rows.firstOrNull{it.id==p}?.title}
        if(waiting!=null)Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
            Text("$waiting izin sayfasında onayını bekliyor.",color=Glow655,fontSize=13.sp,modifier=Modifier.weight(1f))
            if(onEndPending!=null)TextButton(enabled=!busy,onClick=onEndPending){Text("Beklemeyi bitir",fontSize=12.sp)}
        }
        note?.let{Text(it,color=if(bad)Warn655 else Good655,fontSize=13.sp,lineHeight=18.sp,modifier=Modifier.fillMaxWidth().padding(vertical=5.dp))}
        LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            // A row's semantics and click target must be recreated after the observed connection state changes.
            // The suggestion carousel may already know the new state while Android still exposes an old LazyColumn item.
            items(visible,key={r->"${r.id}:${r.action}:${r.status}:${r.enabled}"}){r->
                Row(Modifier.fillMaxWidth().padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically){
                    Row(Modifier.weight(1f).clickable{onDetail(r)}.semantics{contentDescription=r.title+" ayrıntıları"},verticalAlignment=Alignment.CenterVertically){
                        Surface(color=CardColor,shape=RoundedCornerShape(11.dp),modifier=Modifier.size(43.dp)){Box(contentAlignment=Alignment.Center){OwnerServiceLogo(r.id,Modifier.size(27.dp))}}
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)){Text(r.title,fontSize=15.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis);Text(r.detail,fontSize=12.sp,lineHeight=16.sp,color=TextMuted,maxLines=2,overflow=TextOverflow.Ellipsis);Text(r.status,fontSize=11.sp,color=if(r.connected)Good655 else if(r.reauthorize)Warn655 else TextMuted)}
                    }
                    Spacer(Modifier.width(6.dp))
                    val main=!r.connected&&r.needsConnection
                    Surface(onClick={onPrimary(r)},enabled=!busy&&r.enabled,color=if(main)Color.White else CardColor,shape=RoundedCornerShape(50),modifier=Modifier.semantics{contentDescription=r.title+" "+r.action}){Text(r.action,color=if(main)Color.Black else if(r.enabled)TextMain else TextMuted,fontSize=13.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(horizontal=14.dp,vertical=9.dp))}
                }
            }
            if(visible.isEmpty())item{Text(if(tab=="Bağlı")"Henüz bağlı hizmet yok." else "Uygun eklenti yok.",color=TextMuted,fontSize=14.sp,modifier=Modifier.padding(vertical=10.dp))}
            item{Column(Modifier.padding(top=6.dp,bottom=8.dp)){
                if(preparing)Text("Diğer hizmetler hazırlanıyor…",fontSize=12.sp,color=TextMuted)
                if(loaded&&serverOld)Text("Notion, Todoist ve diğer hizmetler APEX sunucusu güncellenince burada açılır.",fontSize=12.sp,lineHeight=17.sp,color=TextMuted)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){TextButton(onClick=onPermissions,modifier=Modifier.weight(1f)){Text("Yetkiler ve izinler",fontSize=12.sp)};TextButton(onClick=onModels,modifier=Modifier.weight(1f)){Text("Yapay zekâ bağlantıları",fontSize=12.sp)}}
            }}
        }
        Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
            TextField(value=search,onValueChange={search=it.take(60)},singleLine=true,placeholder={Text("${rows.size} eklentide ara",fontSize=13.sp)},leadingIcon={Icon(Icons.Default.Search,null,modifier=Modifier.size(20.dp))},trailingIcon=if(search.isNotEmpty()){{IconButton(onClick={search=""}){Icon(Icons.Default.Close,"Aramayı temizle",modifier=Modifier.size(18.dp))}}}else null,shape=RoundedCornerShape(50),colors=TextFieldDefaults.colors(focusedContainerColor=CardColor,unfocusedContainerColor=CardColor,focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent),modifier=Modifier.weight(1f))
            IconButton(onClick=onRefresh,enabled=!busy){Icon(Icons.Default.Refresh,"Yenile",modifier=Modifier.size(20.dp))}
        }
    }
}

@Composable private fun Extension671Detail(r:Ext671,busy:Boolean,calendar:Boolean,onClose:()->Unit,onPrimary:()->Unit,onCut:()->Unit,onChat:(()->Unit)?,onExtra:Pair<String,()->Unit>?,onCompletePartial:(()->Unit)?){
    val context=LocalContext.current;var events by remember{mutableStateOf<List<PhoneEvent>?>(null)}
    if(r.kind==ExtKind.CALENDAR&&calendar)LaunchedEffect(Unit){while(true){events=withContext(Dispatchers.IO){runCatching{val n=System.currentTimeMillis();PhoneCalendar.events(context,n,n+7*86400000L,12)}.getOrDefault(emptyList())};delay(4000)}}
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)){
            Surface(onClick=onClose,color=CardColor,shape=RoundedCornerShape(50),modifier=Modifier.size(40.dp)){Box(contentAlignment=Alignment.Center){Icon(Icons.Default.ArrowBack,"Geri")}}
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
                Surface(color=CardColor,shape=RoundedCornerShape(18.dp),modifier=Modifier.size(68.dp)){Box(contentAlignment=Alignment.Center){OwnerServiceLogo(r.id,Modifier.size(44.dp))}}
                Text(r.title,fontSize=23.sp,fontWeight=FontWeight.SemiBold);Chip655(r.status,if(r.connected)Good655 else if(r.reauthorize)Warn655 else TextMuted)
                Panel{Text(r.detail+".",fontSize=15.sp,lineHeight=21.sp)
                    Text(when{r.kind==ExtKind.CALENDAR->"Etkinlikler telefonunda kalır, sohbette “yarın takvimimde ne var?” diye sorabilirsin.";r.kind==ExtKind.CONNECTOR&&r.connected->"Sohbette adını yazman yeter. Bir şeyi değiştirmeden önce senden “onayla” bekler.";r.phone->"Telefonundaki uygulamayla çalışır, hesap istemez.";r.partial->"Yalnız doğrulanan depo bilgisi kullanılabilir; yazma izni ayrıca doğrulanır.";r.connected->"Sohbette ve işlerde kullanılır."
                        r.kind==ExtKind.WEB->"Hesap istemez. Açıkken yalnız araştırma soruların arama hizmetine gider.";else->"Bağla’ya dokununca ${r.title} kendi izin sayfasını açar. Onayladığında APEX’e dönersin. Anahtar ya da şifre istenmez."},color=TextMuted,fontSize=13.sp,lineHeight=19.sp)}
                events?.let{list->Panel{Text("Önümüzdeki yedi gün",fontWeight=FontWeight.SemiBold,fontSize=16.sp);if(list.isEmpty())Text("Takviminde bir şey yok.",color=TextMuted,fontSize=14.sp) else calendarAnswer(CalendarAsk(0,7*86400000L,""),list).substringAfter("\n\n").lines().forEach{Text(it.removePrefix("- "),fontSize=14.sp,lineHeight=20.sp)}}}
            }
            Column(verticalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.padding(top=10.dp)){
                onChat?.let{Main655("Sohbette dene",!busy,Modifier.fillMaxWidth(),it)}
                onExtra?.let{(label,act)->Quiet655(label,!busy,Modifier.fillMaxWidth(),onClick=act)}
                if(!r.connected&&!r.partial)Main655(r.action,!busy&&r.enabled,Modifier.fillMaxWidth(),onPrimary)
                else {
                    onCompletePartial?.let{Main655("Yazma iznini tamamla",!busy&&r.enabled,Modifier.fillMaxWidth(),it)}
                    if(r.kind!=ExtKind.ANTIGRAVITY)Quiet655("Bağlantıyı kes",!busy,Modifier.fillMaxWidth(),color=TextMuted,onClick=onCut)
                }
            }
        }}
    }
}
@Composable private fun Document671Ask(d:PhoneDocument,busy:Boolean,onClose:()->Unit,onAsk:(String)->Unit){
    var q by remember{mutableStateOf("Kısaca özetle")}
    AlertDialog(onDismissRequest={if(!busy)onClose()},title={Text(d.name,fontSize=18.sp,maxLines=2,overflow=TextOverflow.Ellipsis)},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("Belge okundu. Yazısı yalnız bu soru için kendi APEX sunucuna gider.",color=TextMuted,fontSize=13.sp,lineHeight=18.sp)
        OutlinedTextField(q,{q=it.take(900)},enabled=!busy,label={Text("Ne öğrenmek istiyorsun?")},modifier=Modifier.fillMaxWidth());if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    }},confirmButton={TextButton(enabled=!busy&&q.isNotBlank(),onClick={onAsk(q.trim())}){Text("Sor")}},dismissButton={TextButton(enabled=!busy,onClick=onClose){Text("Vazgeç")}})
}
/** The older Google file reading (server side) keeps its preview; it appears only when that connection is really there. */
@Composable private fun GooglePreview671(id:String,onClose:()->Unit,ask:suspend (JSONObject)->JSONObject){
    val scope=rememberCoroutineScope();var input by remember{mutableStateOf("")};var range by remember{mutableStateOf("A1:F20")};var out by remember{mutableStateOf<JSONObject?>(null)};var busy by remember{mutableStateOf(false)};var error by remember{mutableStateOf<String?>(null)}
    val ready=if(id=="search_console")true else if(id=="drive")input.length in 1..80 else ownerFilePreviewId(input,id)!=null
    AlertDialog(onDismissRequest={if(!busy)onClose()},title={Text(if(id=="search_console")"Search Console mülkleri" else if(id=="drive")"Drive’da ara" else "Belge oku")},text={Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(id!="search_console")OutlinedTextField(input,{input=it.take(250)},singleLine=true,enabled=!busy,label={Text(if(id=="drive")"Dosya adı" else "Google dosya bağlantısı")});if(id=="sheets")OutlinedTextField(range,{range=it.take(60)},singleLine=true,enabled=!busy,label={Text("Hücre aralığı")})
        out?.let{r->val list:JSONArray?=r.optJSONArray("items");if(list!=null)(0 until minOf(list.length(),20)).mapNotNull{list.optJSONObject(it)?.optString("name")}.ifEmpty{listOf(if(id=="search_console")"Yetkili mülk bulunamadı." else "Bu adla dosya bulunamadı.")}.forEach{Text(it)} else{Text(r.optString("title"),fontWeight=FontWeight.SemiBold);Text(r.optString("preview").take(4000))}}
        error?.let{Text(it,color=Warn655,fontSize=13.sp)};if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    }},confirmButton={TextButton(enabled=!busy&&ready,onClick={busy=true;error=null;out=null;scope.launch{try{val b=JSONObject().put("approved",true);if(id=="drive")b.put("query",input)else if(id!="search_console")b.put("fileId",ownerFilePreviewId(input,id));if(id=="sheets")b.put("range",range);out=ask(b)}catch(e:CancellationException){throw e}catch(e:Exception){error=ownerConnectorFailureText(e)}finally{busy=false}}}){Text(if(id=="search_console")"Listele" else if(id=="drive")"Ara" else "Oku")}},dismissButton={TextButton(enabled=!busy,onClick=onClose){Text("Kapat")}})
}
/** "Yarın takvimimde ne var?" is answered on the phone; null when the sentence is not about the connected calendar. */
internal fun phoneCalendarReply(c:Context,text:String):String?{val a=calendarAsk(text,Calendar.getInstance())?:return null;if(!PhoneCalendar.connected(c))return "Takvimin bağlı değil. Menüden Eklentiler’i aç, Takvim’in yanındaki Bağla’ya dokun.";return runCatching{calendarAnswer(a,PhoneCalendar.events(c,a.from,a.to))}.getOrNull()}
