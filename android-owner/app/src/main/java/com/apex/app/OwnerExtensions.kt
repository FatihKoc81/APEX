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
    val installed:Boolean=false,val enabled:Boolean=false,val available:Boolean=false,val connected:Boolean=false,val status:String="unknown",val connectionKnown:Boolean=true)
internal val ownerExtensionCatalog=listOf(
    OwnerExtension("github","GitHub","Depolar, dallar ve yetkili aday değişiklikleri",true),
    OwnerExtension("gmail","Gmail","Konu ve tarih · yalnız okuma",true),
    OwnerExtension("calendar","Google Takvim","Yaklaşan etkinlikler · yalnız okuma",true),
    OwnerExtension("antigravity","Google Antigravity","Doğrulanmış ücretsiz uzman çalışma ortamı",true),
    OwnerExtension("drive","Google Drive","Dosya adıyla arama · yalnız metadata",true),
    OwnerExtension("docs","Google Dokümanlar","Seçilen belge metni · yalnız okuma",true),
    OwnerExtension("sheets","Google E-Tablolar","Seçilen hücre aralığı · yalnız okuma",true),
    OwnerExtension("slides","Google Slaytlar","Seçilen sunum metni · yalnız okuma",true),
    OwnerExtension("search_console","Google Search Console","Yetkili site mülkleri · yalnız okuma",true),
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
        val rawConnected=r.opt("connected") as? Boolean
        val rawPartial=r.opt("partial") as? Boolean
        val declared=r.optString("status")
        val positive=rawConnected==true||rawPartial==true
        val connectionKnown=rawConnected!=null&&(spec.id!="github"||!r.has("partial")||rawPartial!=null)&&
            !(rawConnected==true&&rawPartial==true)&&(!positive||(enabled&&available))&&
            (declared!="connected"||rawConnected==true)&&(declared!="partial"||rawPartial==true)
        val extra=r.optString("status").takeIf{it in setOf("connection_check_failed","authorization_pending","reauthorization_required")}
        val unreliable=!connectionKnown||extra in setOf("connection_check_failed","authorization_pending","reauthorization_required")
        val connected=enabled&&available&&!unreliable&&r.opt("connected")==true
        val partial=enabled&&available&&!unreliable&&spec.id=="github"&&r.opt("partial")==true
        val status=when{!installed->"catalog";!implemented->"integration_required";!enabled->"disabled";!connectionKnown->"connection_check_failed";extra!=null->extra;connected->"connected";partial->"partial";available->"authorization_required";else->"configuration_required"}
        spec.copy(implemented=implemented,installed=installed,enabled=enabled,available=available,connected=connected,status=status,connectionKnown=connectionKnown)
    }
    require(parsed.map{it.id}.toSet().containsAll(known.keys-"search_console"));return OwnerExtensionsState(revision,parsed)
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
internal val ownerGoogleFileScopes=mapOf("drive" to "https://www.googleapis.com/auth/drive.metadata.readonly","docs" to "https://www.googleapis.com/auth/documents.readonly","sheets" to "https://www.googleapis.com/auth/spreadsheets.readonly","slides" to "https://www.googleapis.com/auth/presentations.readonly","search_console" to "https://www.googleapis.com/auth/webmasters.readonly")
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
        "github_device_already_connected","personal_oauth_already_connected","google_files_already_connected"->"Bu kapsam zaten bağlı. Durumu yenile."
        "github_device_flow_disabled"->"GitHub uygulamanın ayarında cihazla giriş kapalı. GitHub’da Settings, Developer settings, GitHub Apps içinde APEX uygulamasını açıp Enable Device Flow kutusunu işaretle, sonra yeniden Bağla’ya dokun."
        "github_device_client_unknown"->"GitHub bu uygulama kimliğini tanımıyor. Sunucudaki GitHub kimliği yanlış ya da uygulama silinmiş."
        "github_device_transport_failed"->"GitHub şu an cevap vermedi. Biraz sonra yeniden dene."
        "github_web_state_unavailable"->"GitHub izin oturumu kaydedilemedi. İzin başlatılmadı; Yenile’ye dokun."
        "github_device_code_invalid","github_device_response_invalid","github_device_response_limit"->"GitHub resmî izin yanıtı doğrulanamadı. Hesap bağlı sayılmadı."
        "extension_control_rejected"->"Eklenti işlemi doğrulanmadı. Yetki veya durum güncellenmeli; Yenile’ye dokun."
        "connector_state_unavailable"->"Web ve diğer servislerin bağlantı kaydı okunamadı. GitHub ve telefon takvimi bundan bağımsızdır."
        "isolated_test_unavailable"->"APEX kişisel bağlantı hizmeti yanıtı hazırlayamadı (HTTP ${e.status}). Yenile’ye dokun."
        "provider_budget_unverified"->"Ücretli model sınırı doğrulanmadı. GitHub izni için ücretli model gerekmez."
        "bridge_unreachable","bridge_not_ready"->"GitHub bağlantını taşıyan sunucu uyanıyor. Bir dakika sonra Yenile’ye dokun."
        "github_device_busy"->"Mevcut GitHub izin işlemi sürüyor."
        "github_device_consent_required"->"GitHub izni için bu Test cihazının güvenli oturumu doğrulanmalı (HTTP 409). Eski eşleştirmeyi silme; APEX'le yeniden dene."
        "personal_oauth_revoked","google_files_auth_revoked"->"Bu izin kaldırılmış veya süresi dolmuş. Yeniden bağlayabilirsin."
        "personal_oauth_scope_mismatch","google_files_scope_mismatch"->"Resmî izin kapsamı uyuşmadı; bağlantı açılmadı."
        "extension_disabled"->"Bu eklenti kapalı. Önce aç."
        else->if(e.status==404)"Test sunucusu bu bağlantı sürümünü desteklemiyor."else if(e.status==401||e.status==403)"APEX Test oturumu veya sağlayıcı yetkisi doğrulanamadı."else"Sunucuya ulaşıldı fakat bağlantı doğrulanamadı (HTTP ${e.status}${e.code.takeIf{it.matches(Regex("[a-z_]{1,60}"))}?.let{" · "+it}.orEmpty()}). Yenile’ye dokun."
    }
    else->"Bağlantı denetlenemedi. İnternetini kontrol edip Yenile'ye dokun; önceki bağlantılar hazır sayılmaz."
}
