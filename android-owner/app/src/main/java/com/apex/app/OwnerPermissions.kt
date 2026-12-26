package com.apex.app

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class OwnerCapabilityScope(val scope:String,val active:Boolean,val ready:Boolean)
internal data class OwnerCapability(val id:String,val title:String,val description:String,val mode:String,val implemented:Boolean,val scopes:List<OwnerCapabilityScope>)
internal data class OwnerPermissionReceipt(val receipt:String,val capability:String,val scope:String,val event:String,val status:String,val at:Long)
internal data class OwnerPermissionsState(val revision:Int,val capabilities:List<OwnerCapability>,val audit:List<OwnerPermissionReceipt>)
private val capabilityIds=setOf("github_read","github_candidate_write","test_apk_build","test_apk_sign","play_release","ftv_nightly")
private fun validOwnerScope(id:String,scope:String):Boolean=when(id){
    "github_read"->scope=="catalog_metadata"
    "github_candidate_write"->Regex("fatihkoc81/[A-Za-z0-9._-]{1,90}",RegexOption.IGNORE_CASE).matches(scope)
    else->false
}
internal fun parseOwnerPermissions(j:JSONObject):OwnerPermissionsState {
    val revision=j.getInt("revision");require(revision>=0)
    val a=j.getJSONArray("capabilities");require(a.length()==capabilityIds.size)
    val seen=mutableSetOf<String>()
    val rows=(0 until a.length()).map{i->
        val r=a.getJSONObject(i);val id=r.getString("id");require(id in capabilityIds&&seen.add(id))
        val supported=id=="github_read"||id=="github_candidate_write"
        val scopes=r.getJSONArray("scopes");require(scopes.length()<=80)
        val ready=(0 until scopes.length()).map{scopes.getString(it)}.filter{validOwnerScope(id,it)}.toSet()
        val grants=r.getJSONArray("grants");require(grants.length()<=80)
        val enabled=(0 until grants.length()).associate {n->val g=grants.getJSONObject(n);val k=g.getString("scope");require(validOwnerScope(id,k));k to g.getBoolean("active")}
        OwnerCapability(id,r.getString("title").take(120),r.getString("description").take(500),r.getString("mode"),supported&&r.optBoolean("implemented"),(ready+enabled.keys).sorted().map{k->OwnerCapabilityScope(k,enabled[k]==true,supported&&k in ready)})
    }
    val audit=j.getJSONArray("audit");require(audit.length()<=20)
    val activity=(0 until audit.length()).mapNotNull {i->val r=audit.getJSONObject(i);val id=r.optString("capability");val scope=r.optString("scope");val receipt=r.optString("receipt");if(id !in capabilityIds||!validOwnerScope(id,scope)||!receipt.matches(Regex("[A-Za-z0-9_-]{22}")))null else OwnerPermissionReceipt(receipt,id,scope,r.optString("event").take(32),r.optString("status").take(32),r.optLong("at"))}
    return OwnerPermissionsState(revision,rows,activity)
}
private fun scopeName(scope:String)=if(scope=="catalog_metadata") "Yetkili GitHub depo envanteri" else scope
private fun auditLabel(s:String)=when(s){"active"->"Verildi";"revoked"->"Kaldırıldı";"started"->"Başladı, sonuç doğrulanmadı";"returned"->"Bağlayıcı yanıt verdi · görev sonucuna bak";"denied"->"Yetki kaldırıldı veya bağlantı hazır değil";"failed"->"Başarısız";else->"Durum doğrulanmadı"}
@Composable internal fun OwnerPermissionsDialog(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit) {
    val scope=rememberCoroutineScope()
    var state by remember(session.identityKey){mutableStateOf<OwnerPermissionsState?>(null)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var pending by remember{mutableStateOf<Triple<OwnerCapability,OwnerCapabilityScope,Boolean>?>(null)}
    suspend fun reload(){state=parseOwnerPermissions(api.call("GET","/owner-test/permissions",session))}
    fun perform(block:suspend ()->Unit){if(busy)return;busy=true;error=null;scope.launch{try{block();reload()}catch(e:CancellationException){throw e}catch(_:Exception){error="Yetki durumu doğrulanamadı. Hiçbir yeni yetki etkinleştirilmiş sayılmaz."}finally{busy=false}}}
    LaunchedEffect(session.identityKey){try{reload()}catch(e:CancellationException){throw e}catch(_:Exception){error="Bu Test sunucusunda yetki ekranı henüz hazır değil."}finally{busy=false}}
    Dialog(onDismissRequest={if(!busy)onClose()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=14.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    IconButton(enabled=!busy,onClick=onClose){Icon(Icons.Default.ArrowBack,"Geri")}
                    Text("Yetkiler ve izinler",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                    IconButton(enabled=!busy,onClick={perform{}}){Icon(Icons.Default.Refresh,"Yenile")}
                }
                Text("Yetkiyi sadece seçtiğin kapsam için ver ve istediğin an kaldır. Bu ekran sağlayıcı anahtarı, OAuth veya Play onayı yerine geçmez.",style=MaterialTheme.typography.bodySmall,color=TextMuted)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(vertical=8.dp))}
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(vertical=12.dp)){
                    items(state?.capabilities.orEmpty(),key={it.id}){c->
                        Surface(color=CardColor,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()){
                            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                Text(c.title,fontWeight=FontWeight.SemiBold)
                                Text(c.description,style=MaterialTheme.typography.bodySmall,color=TextMuted)
                                if(!c.implemented||c.mode=="per_release")Text(if(c.mode=="per_release")"Her sürüm için açık talimat · resmî bağlantı gerekli"else"Gerçek bağlayıcı kurulmadı · kapalı",color=TextMuted,style=MaterialTheme.typography.bodySmall)
                                else if(c.scopes.isEmpty())Text("Yetkili sağlayıcı veya doğrulanmış depo bağlantısı gerekli.",color=TextMuted,style=MaterialTheme.typography.bodySmall)
                                c.scopes.forEach{s->
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                        Column(Modifier.weight(1f)){Text(scopeName(s.scope));Text(if(s.active&&s.ready)"Yetkili"else if(s.active)"Yetkili fakat bağlantı hazır değil"else if(s.ready)"İzin verilmedi"else"Bağlantı yok",style=MaterialTheme.typography.bodySmall,color=TextMuted)}
                                        Switch(checked=s.active,enabled=!busy&&(s.ready||s.active),onCheckedChange={pending=Triple(c,s,it)})
                                    }
                                }
                            }
                        }
                    }
                    if(state?.audit?.isNotEmpty()==true)item{Text("Son yetki ve işlem kayıtları",fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=8.dp))}
                    items(state?.audit.orEmpty(),key={it.receipt}){a->
                        Surface(color=CardColor,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth()){
                            Column(Modifier.padding(10.dp)){
                                Text(auditLabel(a.status),fontWeight=FontWeight.Medium)
                                Text(scopeName(a.scope)+" · "+a.receipt,style=MaterialTheme.typography.bodySmall,color=TextMuted)
                            }
                        }
                    }
                }
            }
        }
    }
    pending?.let{(c,s,give)->AlertDialog(
        onDismissRequest={pending=null},title={Text(if(give)"Bu kapsama izin ver"else"Bu kapsamın iznini kaldır")},
        text={Text(c.title+"\n"+scopeName(s.scope)+"\n\n"+if(give)"Bu kapsamda tekrar eden rutin işlemler için izin kaydedilir. Sunucunun güvenlik sınırları, mevcut bağlantı, bütçe ve gerekli diğer onaylar değişmez."else"Yetki kaldırılır. Sonraki dış işlemler engellenir; önceden tamamlanmış işlemler geri alınmaz.")},
        confirmButton={TextButton(onClick={pending=null;val current=state?:return@TextButton;perform{
            val r=api.call("POST","/owner-test/permissions/control",session,JSONObject().put("id",c.id).put("scope",s.scope).put("action",if(give)"grant"else"revoke").put("revision",current.revision).put("approved",true));require(r.optBoolean("ok")&&r.optString("receipt").isNotBlank())
        }}){Text(if(give)"İzin ver"else"İzni kaldır")}},
        dismissButton={TextButton(onClick={pending=null}){Text("Vazgeç")}})
    }
}
