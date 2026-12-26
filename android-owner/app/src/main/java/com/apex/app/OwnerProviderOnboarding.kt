package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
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

internal data class OwnerProviderReadiness(val id:String,val title:String,val model:String,val status:String,val setup:String,val free:Boolean)
private val readinessIds=setOf("kimi","openai","deepseek_v41","amazon_ergo","muse_ember","openrouter_free","codex","antigravity")
internal fun parseOwnerProviderReadiness(j:JSONObject):List<OwnerProviderReadiness>{
    val a=j.getJSONArray("readiness");require(a.length()==readinessIds.size);val seen=mutableSetOf<String>()
    return (0 until a.length()).map{i->val r=a.getJSONObject(i);val id=r.getString("id");require(id in readinessIds&&seen.add(id))
        OwnerProviderReadiness(id,r.getString("title").take(100),r.getString("model").take(150),r.getString("status").take(50),r.getString("setup").take(600),r.optBoolean("free"))}
}
internal fun ownerOpenRouterOAuthUri(raw:String):Uri {
    val u=Uri.parse(raw);require(u.scheme=="https"&&u.host=="openrouter.ai"&&u.port in setOf(-1,443)&&u.path=="/auth"&&u.userInfo.isNullOrEmpty())
    require(u.getQueryParameter("callback_url")=="https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/providers/openrouter/callback")
    require(u.getQueryParameter("code_challenge_method")=="S256"&&u.getQueryParameter("state").orEmpty().matches(Regex("[A-Za-z0-9_-]{43}"))&&u.getQueryParameter("code_challenge").orEmpty().matches(Regex("[A-Za-z0-9_-]{43}")))
    require(u.getQueryParameter("limit")=="0.01"&&u.getQueryParameter("expiration")=="30-days")
    require(u.queryParameterNames==setOf("callback_url","state","code_challenge","code_challenge_method","limit","expiration","key_label"))
    return u
}
internal fun ownerOpenRouterManageUri(raw:String):Uri {
    val u=Uri.parse(raw);require(u.scheme=="https"&&u.host=="openrouter.ai"&&u.port in setOf(-1,443)&&u.userInfo.isNullOrEmpty()&&u.path.orEmpty().matches(Regex("/keys/[a-f0-9]{64}"))&&u.query.isNullOrEmpty()&&u.fragment.isNullOrEmpty())
    return u
}
private val officialOnboarding=mapOf(
    "kimi" to "https://platform.kimi.ai/console/projects/api-keys",
    "openai" to "https://platform.openai.com/api-keys",
    "deepseek_v41" to "https://platform.deepseek.com/api_keys",
    "amazon_ergo" to "https://openrouter.ai/settings/keys",
    "muse_ember" to "https://openrouter.ai/collections/free-models",
    "codex" to "https://platform.openai.com/api-keys",
    "antigravity" to "https://antigravity.google/docs/install/?tab=cli"
)
private fun readinessText(status:String)=when(status){
    "key_verified"->"Anahtar ve sınır doğrulandı · ücretsiz rota"
    "configured_unverified"->"Bağlantı yapılandırıldı · gerçek model erişimi henüz doğrulanmadı"
    "missing_key","disconnected"->"Bağlı değil"
    "budget_required"->"Ücretli çağrı kapalı · ortak bütçe gerekli"
    "approval_required"->"Sağlayıcı sınırı ve kullanım onayı gerekli"
    "runner_required"->"Yetkili kalıcı Free çalışma ortamı gerekli"
    "authorization_pending"->"OpenRouter izin ekranı bekleniyor"
    "provider_limit_unverified"->"Sağlayıcı anahtar sınırı doğrulanamadı"
    "model_unavailable"->"Model resmî katalogda bulunamadı"
    "provider_unavailable"->"Sağlayıcı kullanıma hazır değil"
    else->"Durum doğrulanamadı"
}
@Composable internal fun OwnerProviderOnboardingDialog(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit) {
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var rows by remember(session.identityKey){mutableStateOf<List<OwnerProviderReadiness>>(emptyList())}
    var connection by remember(session.identityKey){mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(true)};var error by remember{mutableStateOf<String?>(null)}
    var consent by remember{mutableStateOf(false)};var disconnect by remember{mutableStateOf(false)}
    var manageAfterDisconnect by remember{mutableStateOf<String?>(null)}
    suspend fun reload(){rows=parseOwnerProviderReadiness(api.call("GET","/owner-test/providers/readiness",session));connection=api.call("GET","/owner-test/providers/openrouter/status",session)}
    fun perform(block:suspend ()->Unit){if(busy)return;busy=true;error=null;scope.launch{try{block();reload()}catch(e:CancellationException){throw e}catch(_:Exception){error="Bağlantı doğrulanamadı. Ücretli model veya başka hesap kullanılmadı."}finally{busy=false}}}
    LaunchedEffect(session.identityKey){try{reload()}catch(e:CancellationException){throw e}catch(_:Exception){error="Model bağlantı ekranı bu sunucuda henüz hazır değil."}finally{busy=false}}
    Dialog(onDismissRequest={if(!busy)onClose()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=14.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    IconButton(enabled=!busy,onClick=onClose){Icon(Icons.Default.ArrowBack,"Geri")}
                    Text("Yapay zekâ bağlantıları",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                    IconButton(enabled=!busy,onClick={perform{}}){Icon(Icons.Default.Refresh,"Yenile")}
                }
                Text("Kimi yönetici olarak kalır. Bağlantı hazır değilse görev başka modele gizlice verilmez. API anahtarlarını sohbete yazma.",style=MaterialTheme.typography.bodySmall,color=TextMuted)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(vertical=8.dp))}
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(vertical=12.dp)){
                    items(rows,key={it.id}){r->
                        Surface(color=CardColor,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()){
                            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                                Text(r.title,fontWeight=FontWeight.SemiBold)
                                Text(r.model,style=MaterialTheme.typography.bodySmall,color=TextMuted)
                                Text(readinessText(r.status),style=MaterialTheme.typography.bodyMedium,color=if(r.status=="key_verified")AccentBlue else TextMuted)
                                Text(r.setup,style=MaterialTheme.typography.bodySmall)
                                if(r.id=="openrouter_free"){
                                    if(connection?.optBoolean("connected")==true)OutlinedButton(enabled=!busy,onClick={disconnect=true}){Text("Bağlantıyı kaldır")}
                                    else Button(enabled=!busy&&r.status!="model_unavailable",onClick={consent=true}){Text("Ücretsiz OpenRouter bağla")}
                                    val manage=connection?.optString("manageUrl").orEmpty().ifBlank{manageAfterDisconnect.orEmpty()}
                                    if(manage.isNotBlank())TextButton(enabled=!busy,onClick={runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,ownerOpenRouterManageUri(manage)))}.onFailure{error="Resmî anahtar yönetim sayfası doğrulanamadı."}}){Text("OpenRouter anahtarını yönet")}
                                }else officialOnboarding[r.id]?.let{url->TextButton(enabled=!busy,onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}){Text("Resmî hesap / kurulum")}}
                            }
                        }
                    }
                }
            }
        }
    }
    if(consent)AlertDialog(onDismissRequest={consent=false},title={Text("Ücretsiz OpenRouter bağlantısı")},text={Text("OpenRouter hesabını resmî izin ekranında bağla. APEX yalnız sıfır fiyatı doğrulanmış çağrılara izin verir; ücretli model, kredi alımı ve abonelik yok. OpenRouter izin formu en küçük pozitif sağlayıcı sınırı olarak 0,01 USD ve 30 gün önerir; APEX gerçek anahtar sınırını doğrulamadan bağlantıyı kabul etmez. Sonrasında APEX’e dönüp Yenile’ye dokun.")},
        confirmButton={TextButton(onClick={consent=false;perform{val r=api.call("POST","/owner-test/providers/openrouter/begin",session,JSONObject().put("approved",true).put("freeOnly",true));context.startActivity(Intent(Intent.ACTION_VIEW,ownerOpenRouterOAuthUri(r.getString("url"))))}}){Text("Resmî izin ekranını aç")}},dismissButton={TextButton(onClick={consent=false}){Text("Vazgeç")}})
    if(disconnect)AlertDialog(onDismissRequest={disconnect=false},title={Text("APEX bağlantısını kaldır")},text={Text("APEX anahtarı kullanmayı bırakır ve kendi sakladığı kopyayı kaldırır. OpenRouter tarafındaki anahtarı da kapatmak için resmî anahtar yönetim sayfasını açabilirsin.")},confirmButton={TextButton(onClick={disconnect=false;perform{val r=api.call("POST","/owner-test/providers/openrouter/disconnect",session,JSONObject().put("approved",true));require(r.optBoolean("disconnected"));manageAfterDisconnect=r.optString("manageUrl").takeIf{it.isNotBlank()}}}){Text("Bağlantıyı kaldır")}},dismissButton={TextButton(onClick={disconnect=false}){Text("Vazgeç")}})
}
