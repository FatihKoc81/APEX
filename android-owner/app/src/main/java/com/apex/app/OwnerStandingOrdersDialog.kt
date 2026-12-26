package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

private val standingKinds=linkedMapOf("repository_catalog" to "GitHub depolarını kontrol et","task_monitor" to "Görevi takip et","gmail_metadata" to "Gmail gelen kutusunu kontrol et","calendar_upcoming" to "Takvimde yaklaşan etkinliklere bak")
private val standingStates=mapOf("active" to "Etkin","paused" to "Duraklatıldı","blocked" to "Bağlantı bekliyor","cancelled" to "İptal edildi")
internal data class OwnerStandingOrder(val id:String,val kind:String,val title:String,val interval:Int,val revision:Int,val status:String,val last:String?)
internal fun parseStandingOrder(j:JSONObject):OwnerStandingOrder? {
    val id=j.optString("id");val kind=j.optString("kind");val status=j.optString("status");val revision=j.optInt("revision");val interval=j.optInt("everyMinutes")
    if(!id.matches(Regex("order_[A-Za-z0-9_-]{24}"))||kind !in standingKinds||status !in standingStates||revision<1||interval !in 60..10080)return null
    val title=j.optString("title").take(120).takeIf{it.isNotBlank()}?:return null
    val last=j.optJSONObject("last")?.let{if(it.optString("status")=="completed")it.optString("summary").take(700)else "Son kontrol başarısız."}
    return OwnerStandingOrder(id,kind,title,interval,revision,status,last)
}

@Composable internal fun OwnerStandingOrdersDialog(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,managerName:String="Negan"){
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    var oauthAvailable by remember(session.identityKey){mutableStateOf(false)}
    var gmailConnected by remember(session.identityKey){mutableStateOf(false)}
    var calendarConnected by remember(session.identityKey){mutableStateOf(false)}
    var wantGmail by remember{mutableStateOf(true)}
    var wantCalendar by remember{mutableStateOf(true)}
    var rows by remember(session.identityKey){mutableStateOf(emptyList<OwnerStandingOrder>())}
    var ready by remember(session.identityKey){mutableStateOf(emptySet<String>())}
    var busy by remember(session.identityKey){mutableStateOf(true)}
    var error by remember(session.identityKey){mutableStateOf<String?>(null)}
    var kind by remember{mutableStateOf("repository_catalog")}
    var title by remember{mutableStateOf("")}
    var interval by remember{mutableStateOf("1440")}
    var taskId by remember{mutableStateOf("")}
    var requestId by remember{mutableStateOf(UUID.randomUUID().toString())}
    var editing by remember{mutableStateOf<OwnerStandingOrder?>(null)}
    var approved by remember{mutableStateOf(false)}
    suspend fun reload(){
        val oauth=try{api.call("GET","/owner-test/personal/oauth/status",session)}catch(e:CancellationException){throw e}catch(_:Exception){null}
        oauthAvailable=oauth?.optBoolean("available")==true;gmailConnected=oauth?.optBoolean("gmail")==true;calendarConnected=oauth?.optBoolean("calendar")==true
        val bots=api.call("GET","/owner-test/bots",session)
        val a=bots.optJSONArray("bots");ready=if(bots.optBoolean("standingOrdersReady")&&a!=null)(0 until minOf(a.length(),10)).mapNotNull{i->a.optJSONObject(i)?.let{if(it.optBoolean("ready")&&it.optBoolean("readOnly"))it.optString("id").takeIf{it in standingKinds}else null}}.toSet()else emptySet()
        if(bots.optBoolean("standingOrdersReady")){
            val list=api.call("GET","/owner-test/orders",session).optJSONArray("orders")
            rows=if(list==null)emptyList()else (0 until minOf(list.length(),12)).mapNotNull{i->list.optJSONObject(i)?.let(::parseStandingOrder)}
        }
    }
    fun perform(action:suspend ()->Unit){
        if(busy)return
        busy=true;error=null
        scope.launch{try{action();reload()}catch(e:CancellationException){throw e}catch(_:Exception){error="Bağlantı kurulamadı. Durumu yenile ve tekrar dene."}finally{busy=false}}
    }
    LaunchedEffect(session.identityKey){try{reload()}catch(e:CancellationException){throw e}catch(_:Exception){error="Ayrılmış kalıcı emir sunucusu henüz doğrulanmadı."}finally{busy=false}}
    val minutes=interval.toIntOrNull()
    val valid=title.trim().length in 3..120&&minutes!=null&&minutes in 60..10080&&kind in ready&&(kind!="task_monitor"||editing!=null||taskId.matches(Regex("multi_[A-Za-z0-9_-]{32}")))
    AlertDialog(onDismissRequest={if(!busy)onClose()},title={Text("Kalıcı emirler · $managerName")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            Text("Yalnız açıkça seçtiğin ve onayladığın okuma kontrolleri otomatik çalışır. Gönderme, silme, değiştirme ve ücretli çağrı yapılmaz.")
            if(oauthAvailable){
                Text("Google hesabı · yalnız okuma")
                Row{Checkbox(wantGmail,{wantGmail=it},enabled=!busy);Text("Gmail konu ve tarih bilgisi"+if(gmailConnected)" · bağlı"else"")}
                Row{Checkbox(wantCalendar,{wantCalendar=it},enabled=!busy);Text("Takvim etkinlikleri"+if(calendarConnected)" · bağlı"else"")}
                TextButton(enabled=!busy&&(wantGmail||wantCalendar),onClick={perform{
                    val reply=api.call("POST","/owner-test/personal/oauth/begin",session,JSONObject().put("approved",true).put("gmail",wantGmail).put("calendar",wantCalendar))
                    val u=Uri.parse(reply.getString("url"));require(u.scheme=="https"&&u.host=="accounts.google.com"&&u.path=="/o/oauth2/v2/auth"&&u.getQueryParameter("redirect_uri")=="https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/personal/oauth/callback"&&u.getQueryParameter("code_challenge_method")=="S256")
                    val scopes=u.getQueryParameter("scope").orEmpty().split(" ").toSet()
                    val allowed=setOf("openid","email")+(if(wantGmail)setOf("https://www.googleapis.com/auth/gmail.metadata")else emptySet())+(if(wantCalendar)setOf("https://www.googleapis.com/auth/calendar.events.readonly")else emptySet())
                    require(scopes==allowed)
                    context.startActivity(Intent(Intent.ACTION_VIEW,u))
                }}){Text("Google hesabını güvenli bağla")}
                if(gmailConnected||calendarConnected)TextButton(enabled=!busy,onClick={perform{api.call("POST","/owner-test/personal/oauth/disconnect",session,JSONObject().put("approved",true))}}){Text("Yerel bağlantıyı kaldır")}
                Text("Google izin ekranını tamamlayınca buraya dönüp Yenile'ye dokun. Gmail gövdesi okunmaz, mesaj gönderilmez, takvim değiştirilmez.",style=MaterialTheme.typography.bodySmall)
            }else Text("Google hesabı bağlantısı henüz etkin değil; Gmail ve Takvim botları kapalı.",style=MaterialTheme.typography.bodySmall)
            rows.forEach{r->
                Card{Column(Modifier.padding(10.dp)){
                    Text(r.title);Text("${standingStates[r.status]} · ${r.interval} dk")
                    r.last?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
                    Row{if(r.status!="cancelled"){
                        TextButton(enabled=!busy,onClick={editing=r;kind=r.kind;title=r.title;interval=r.interval.toString();approved=false}){Text("Düzenle")}
                        val action=if(r.status=="active")"pause" else "resume"
                        TextButton(enabled=!busy,onClick={perform{api.call("POST","/owner-test/orders/${r.id}/control",session,JSONObject().put("revision",r.revision).put("action",action))}}){Text(if(action=="pause")"Duraklat"else"Başlat")}
                        TextButton(enabled=!busy,onClick={perform{api.call("POST","/owner-test/orders/${r.id}/control",session,JSONObject().put("revision",r.revision).put("action","cancel"))}}){Text("İptal")}
                    }}
                }}
            }
            Text(if(editing==null)"Yeni okuma emri"else"Emri düzenle")
            standingKinds.forEach{(k,label)->Row{RadioButton(selected=kind==k,onClick={kind=k;requestId=UUID.randomUUID().toString();approved=false},enabled=!busy&&editing==null&&k in ready);Text(label+if(k !in ready)" (bağlı değil)"else"")}}
            OutlinedTextField(title,{title=it.take(120);approved=false;requestId=UUID.randomUUID().toString()},label={Text("Emir adı")},enabled=!busy,singleLine=true)
            OutlinedTextField(interval,{interval=it.take(5);approved=false;requestId=UUID.randomUUID().toString()},label={Text("Tekrar aralığı (dakika, 60–10080)")},enabled=!busy,singleLine=true)
            if(kind=="task_monitor"&&editing==null)OutlinedTextField(taskId,{taskId=it.take(38);approved=false;requestId=UUID.randomUUID().toString()},label={Text("Görev kimliği")},enabled=!busy,singleLine=true)
            Row{Checkbox(checked=approved,onCheckedChange={approved=it},enabled=!busy);Text("Bu okuma emrinin belirttiğim sıklıkta tekrarlanmasını onaylıyorum.")}
            Button(enabled=!busy&&valid&&approved,onClick={perform{
                val ed=editing;val b=JSONObject().put("title",title.trim()).put("everyMinutes",minutes)
                if(ed==null){b.put("kind",kind).put("approvedReadOnly",true).put("requestId",requestId);if(kind=="task_monitor")b.put("taskId",taskId);api.call("POST","/owner-test/orders",session,b)}
                else api.call("POST","/owner-test/orders/${ed.id}/control",session,b.put("action","edit").put("revision",ed.revision))
                editing=null;title="";approved=false;requestId=UUID.randomUUID().toString()
            }}){Text("Kaydet")}
            if(editing!=null)TextButton(enabled=!busy,onClick={editing=null;title="";approved=false}){Text("Yeni emre dön")}
        }
    },confirmButton={TextButton(enabled=!busy,onClick={perform{}}){Text("Yenile")}},dismissButton={TextButton(enabled=!busy,onClick=onClose){Text("Kapat")}})
}
