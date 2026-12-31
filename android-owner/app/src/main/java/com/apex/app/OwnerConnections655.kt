package com.apex.app

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

/** "Yapay zekâ bağlantıları": every model account of the owner in one place (server side: provider-vault.mjs). */
internal data class OwnerAccountModel(val id:String,val title:String,val job:String,val state:String)
internal data class OwnerAccount(val id:String,val title:String,val oauth:Boolean,val state:String,val source:String?,val balance:String?,val serverAvailable:Boolean,val models:List<OwnerAccountModel>){
    val connected get()=state!="disconnected"
}
internal data class OwnerConnections(val monthlyUsd:Double,val ask:Boolean,val maxUsd:Double,val spentUsd:Double,val accounts:List<OwnerAccount>,val freeReady:List<String>,val freeUsedPercent:Int,val serverReady:Boolean,val last:Pair<String,String>?,val freePlanVerified:Boolean?,val autoAdmission:String?=null,val autoPaidEligible:Boolean=false,val lastUsd:Double=20.0)
private val accountStates=setOf("disconnected","ready","no_credit","invalid_key","busy","model_unavailable","unreachable","budget_unverified")
internal fun parseOwnerConnections(j:JSONObject):OwnerConnections{
    val b=j.getJSONObject("budget");val rows=j.getJSONArray("accounts");require(rows.length()<=12)
    val accounts=(0 until rows.length()).map{i->
        val r=rows.getJSONObject(i);val id=r.getString("id");require(id.matches(Regex("[a-z]{3,20}")))
        val models=r.getJSONArray("models")
        OwnerAccount(id,r.getString("title").take(60),r.optBoolean("oauth"),r.getString("state").takeIf{it in accountStates}?:"unreachable",r.optString("source").takeIf{it in setOf("key","server")},
            r.optJSONObject("balance")?.let{c->val amount=c.optString("amount");val currency=c.optString("currency");if(amount.matches(Regex("-?[0-9]{1,9}\\.[0-9]{2}"))&&currency in setOf("USD","CNY"))amount.replace('.',',')+if(currency=="USD")" $" else " ¥" else null},
            r.optBoolean("serverAvailable"),(0 until minOf(models.length(),6)).map{k->val m=models.getJSONObject(k);OwnerAccountModel(m.getString("id").take(40),m.getString("title").take(60),m.optString("job").take(120),m.optString("state").takeIf{it in accountStates}?:"disconnected")})
    }
    val free=j.optJSONArray("free");val usage=j.optJSONObject("freeUsage");val limit=usage?.optDouble("limit",0.0)?:0.0
    return OwnerConnections(b.getDouble("monthlyUsd").coerceIn(0.0,1000.0),b.optBoolean("ask",true),b.optDouble("maxUsd",20.0),j.optDouble("spentUsd",0.0).takeIf{it.isFinite()&&it>=0}?:0.0,accounts,
        (0 until (free?.length()?:0)).mapNotNull{free!!.optJSONObject(it)?.takeIf{f->f.optBoolean("ready")}?.optString("title")?.take(40)},
        if(limit>0)((usage?.optDouble("used",0.0)?:0.0)/limit*100).toInt().coerceIn(0,100)else 0,j.optJSONObject("server")?.optBoolean("ready")==true,
        j.optJSONObject("last")?.let{it.optString("account") to it.optString("state")},usage?.takeIf{it.has("planVerified")}?.optBoolean("planVerified"),j.optJSONObject("automaticText")?.optString("admission")?.takeIf{it in setOf("ready","exhausted","local_admission_blocked","plan_unverified","ledger_unavailable")},j.optJSONObject("automaticText")?.let{it.optBoolean("paidFallbackApproved")&&it.optBoolean("paidFallbackEligible")&&it.optBoolean("paidOnlyOnVerifiedFreeExhaustion")}==true,b.optDouble("lastUsd",20.0).takeIf{it.isFinite()&&it>0}?:20.0)
}
internal fun ownerAccountStateText(state:String)=when(state){
    "ready"->"Bağlı";"no_credit"->"Kredi yok";"invalid_key"->"Anahtar geçersiz";"busy"->"Bağlı · şu an yoğun"
    "budget_unverified"->"Sağlayıcı sınırı doğrulanmalı";"model_unavailable"->"Model şu an açık değil";"unreachable"->"Bağlandı, deneme cevabı alınamadı";else->"Bağlı değil"
}
internal fun ownerAccountResultText(title:String,state:String)=if(title=="Tripo"&&state=="ready")"Tripo bağlandı, kredin en az bir 3D modele yetiyor." else if(title=="Tripo"&&state=="no_credit")"Tripo bağlandı ama kredisi bir 3D modele yetmiyor (1,10 $). Kredi yükleyip Yeniden dene’ye dokun." else when(state){
    "ready"->"$title bağlandı ve gerçek bir cevap verdi.";"no_credit"->"$title bağlandı ama kredisi yok. Kredi yükleyip Yeniden dene’ye dokun."
    "invalid_key"->"$title bu anahtarı kabul etmedi. Anahtar saklanmadı.";"busy"->"$title şu an yoğun. Biraz sonra Yeniden dene’ye dokun."
    "budget_unverified"->"$title henüz çalışır durumda değil. Resmî sağlayıcı sınırı ve güvenli bağlantı doğrulanmalı. Ücretli deneme yapılmadı."; "disconnected"->"$title bağlantısı kaldırıldı.";else->"$title bağlandı ama deneme cevabı alınamadı. Yeniden dene’ye dokun."
}
/** Official pages only; the address never comes from the server. */
internal val ownerKeyPages=mapOf("kimi" to "https://platform.kimi.ai/console/api-keys","openrouter" to "https://openrouter.ai/settings/keys","deepseek" to "https://platform.deepseek.com/api_keys","tripo" to "https://developers.tripo3d.ai/tr/keys","openai" to "https://platform.openai.com/api-keys")
internal val ownerCreditPages=mapOf("kimi" to "https://platform.kimi.ai/console/pay","openrouter" to "https://openrouter.ai/settings/credits","deepseek" to "https://platform.deepseek.com/top_up","tripo" to "https://developers.tripo3d.ai/tr/pricing?action=topup","openai" to "https://platform.openai.com/settings/organization/billing")
internal fun ownerKeyShape(account:String,key:String)=key.trim().matches(when(account){"openrouter"->Regex("sk-or-v1-[A-Za-z0-9_-]{32,130}");"tripo"->Regex("(?!sk-or-|gh[pousr]_|AIza)[A-Za-z0-9][A-Za-z0-9_-]{19,200}");else->Regex("sk-[A-Za-z0-9_-]{20,250}")})
internal fun ownerConnectUri(raw:String):Uri{
    val u=Uri.parse(raw);require(u.scheme=="https"&&u.host=="openrouter.ai"&&u.port in setOf(-1,443)&&u.path=="/auth"&&u.userInfo.isNullOrEmpty())
    require(u.getQueryParameter("callback_url")=="https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/connections/openrouter/callback"&&u.getQueryParameter("code_challenge_method")=="S256")
    require(u.queryParameterNames==setOf("callback_url","state","code_challenge","code_challenge_method","key_label"));return u
}
internal fun ownerDollar(v:Double)=String.format(Locale("tr"),if(v>0&&v<0.01)"%.4f $" else "%.2f $",v)
/** The amount as typed on a Turkish keyboard: "5", "7,5". Null when it is not a number between 0 and the ceiling. */
internal fun ownerBudgetInput(text:String,max:Double)=text.trim().replace(',','.').takeIf{it.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,2})?"))}?.toDoubleOrNull()?.takeIf{it in 0.0..max}
internal fun ownerConnectionFailure(e:Throwable)=when((e as? OwnerHttpError)?.code){
    "connection_key_format"->"Bu, beklenen anahtara benzemiyor. Anahtarı sayfadan kopyalayıp yeniden yapıştır."
    "connection_attempt_limit"->"Çok sık denendi. On dakika sonra yeniden dene."
    "connection_server_unavailable"->"Eski sunucudaki hesap şu an bulunamadı. Kendi anahtarınla bağlayabilirsin."
    "provider_budget_unverified"->"Doğrudan sağlayıcı bağlantısı ve harcama sınırı doğrulanmalı; ücretli deneme yapılmadı."
    "budget_invalid"->"Sınır 0 ile 20 dolar arasında olmalı."
    "owner_auth_required"->"Kişisel oturum sona erdi. Yeniden giriş yap."
    else->if((e as? OwnerHttpError)?.status==404)"Sunucu bu ekranı henüz bilmiyor; önce sunucunun güncellenmesi gerekiyor." else "Sunucuya ulaşılamadı. İnternetini kontrol edip yenile."
}

internal val Glow655=Color(0xFF8FA2FF)
internal val Panel655=Color(0xFF12151D)
internal val Line655=Color(0xFF262C3A)
internal val Good655=Color(0xFF58D79B)
internal val Warn655=Color(0xFFFFC46B)
internal val Bad655=Color(0xFFFF9A8B)
internal fun stateColor655(state:String)=when(state){"ready"->Good655;"no_credit","busy","unreachable","model_unavailable","budget_unverified"->Warn655;"invalid_key"->Bad655;else->TextMuted}
@Composable internal fun Panel(modifier:Modifier=Modifier,accent:Boolean=false,content:@Composable ColumnScope.()->Unit)=Surface(color=Panel655,shape=RoundedCornerShape(22.dp),border=BorderStroke(1.dp,if(accent)Glow655.copy(alpha=.55f)else Line655),modifier=modifier.fillMaxWidth()){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp),content=content)}
@Composable internal fun Main655(text:String,enabled:Boolean=true,modifier:Modifier=Modifier,onClick:()->Unit)=Button(onClick,modifier.heightIn(min=46.dp),enabled=enabled,shape=RoundedCornerShape(16.dp),colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF4A5DD8),contentColor=Color.White,disabledContainerColor=Color(0xFF242936),disabledContentColor=TextMuted)){Text(text,fontSize=15.sp,fontWeight=FontWeight.SemiBold)}
@Composable internal fun Quiet655(text:String,enabled:Boolean=true,modifier:Modifier=Modifier,color:Color=TextMain,onClick:()->Unit)=OutlinedButton(onClick,modifier.heightIn(min=46.dp),enabled=enabled,shape=RoundedCornerShape(16.dp),border=BorderStroke(1.dp,Color(0xFF39415A)),colors=ButtonDefaults.outlinedButtonColors(contentColor=color)){Text(text,fontSize=15.sp)}
@Composable internal fun Chip655(text:String,color:Color)=Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){Box(Modifier.size(8.dp).clip(CircleShape).background(color));Text(text,color=color,fontSize=13.sp,fontWeight=FontWeight.Medium)}
@Composable internal fun Head655(title:String,busy:Boolean,onClose:()->Unit,onRefresh:()->Unit){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        IconButton(onClick=onClose){Icon(Icons.Default.ArrowBack,"Geri",tint=TextMain)}
        Text(title,fontSize=21.sp,fontWeight=FontWeight.SemiBold,color=TextMain,modifier=Modifier.weight(1f))
        IconButton(enabled=!busy,onClick=onRefresh){Icon(Icons.Default.Refresh,"Yenile",tint=if(busy)TextMuted else TextMain)}
    }
}

@Composable internal fun OwnerConnectionsScreen(api:OwnerTestApi,session:OwnerTestSession,onChanged:()->Unit,onClose:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var data by remember(session.identityKey){mutableStateOf<OwnerConnections?>(null)}
    var busy by remember{mutableStateOf(true)};var working by remember{mutableStateOf<String?>(null)}
    var note by remember{mutableStateOf<String?>(null)};var failed by remember{mutableStateOf(false)}
    var keyFor by remember{mutableStateOf<OwnerAccount?>(null)};var budget by remember{mutableStateOf(false)};var removing by remember{mutableStateOf<OwnerAccount?>(null)}
    var waitingBrowser by remember{mutableStateOf(false)}
    var direct by remember(session.identityKey){mutableStateOf<List<DirectSpecialist679>?>(emptyList())}
    suspend fun load(){
        direct=try{parseDirectSpecialists679(api.call("GET","/owner-test/manager-pipeline/status",session))}catch(e:CancellationException){throw e}catch(_:Exception){emptyList()}
        data=parseOwnerConnections(api.call("GET","/owner-test/connections",session))
    }
    fun run(label:String?,block:suspend ()->Unit){if(busy)return;busy=true;working=label;note=null;failed=false;scope.launch{try{block();onChanged()}catch(e:CancellationException){throw e}catch(e:Exception){failed=true;note=ownerConnectionFailure(e)}finally{busy=false;working=null}}}
    suspend fun post(body:JSONObject){val v=parseOwnerConnections(api.call("POST","/owner-test/connections",session,body.put("approved",true)));data=v;v.last?.let{(id,state)->failed=state!in setOf("ready","disconnected");note=ownerAccountResultText(v.accounts.firstOrNull{it.id==id}?.title?:id,state)}}
    fun spend(amount:Double,ask:Boolean)=run("budget"){data=parseOwnerConnections(api.call("PUT","/owner-test/connections/budget",session,JSONObject().put("monthlyUsd",amount).put("ask",ask).put("approved",true)));note=if(amount>0)"Ortak sınırın ${ownerDollar(amount)} oldu." else "Ücretli modeller durduruldu. Ücretsiz modeller çalışmaya devam eder."}
    fun open(url:String?){url?.let{runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(it)))}.onFailure{failed=true;note="Tarayıcı açılamadı."}}}
    // The provider's own page asks which account to use, so this also leaves an old key behind.
    fun consent(a:OwnerAccount)=run(a.id){val r=api.call("POST","/owner-test/connections/openrouter/begin",session,JSONObject().put("approved",true));waitingBrowser=true;openConsent671(context,ownerConnectUri(r.getString("url")))}
    fun connect(a:OwnerAccount)=when{
        direct!=null->Unit
        a.serverAvailable->run(a.id){post(JSONObject().put("account",a.id).put("action","connect").put("useServer",true))}
        a.oauth->consent(a)
        else->keyFor=a
    }
    LaunchedEffect(session.identityKey){try{load()}catch(e:CancellationException){throw e}catch(e:Exception){failed=true;note=ownerConnectionFailure(e)}finally{busy=false}}
    // Back from OpenRouter's own permission page: read the real state, nothing to press.
    val owner=remember(context){generateSequence(context){(it as? android.content.ContextWrapper)?.baseContext}.filterIsInstance<androidx.lifecycle.LifecycleOwner>().firstOrNull()}
    if(owner!=null)DisposableEffect(owner){val o=LifecycleEventObserver{_,e->if(e==Lifecycle.Event.ON_RESUME&&waitingBrowser&&!busy){waitingBrowser=false;run("openrouter"){load();data?.accounts?.firstOrNull{it.id=="openrouter"}?.let{failed=it.state!="ready";note=if(it.connected)ownerAccountResultText(it.title,it.state)else"OpenRouter izni tamamlanmadı."}}}};owner.lifecycle.addObserver(o);onDispose{owner.lifecycle.removeObserver(o)}}
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Surface(color=ApexCanvas,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=14.dp)){
                Head655("Yapay zekâ bağlantıları",busy,onClose){run(null){load()}}
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth(),color=Glow655,trackColor=Line655)
                OwnerConnectionsBody(data,busy,working,note,failed,
                    onAll={run("all"){for(a in data?.accounts.orEmpty().filter{it.serverAvailable&&it.id!="openai"}){working=a.id;post(JSONObject().put("account",a.id).put("action","connect").put("useServer",true))};val n=data?.accounts.orEmpty();failed=n.any{it.connected&&it.state!="ready"};note=n.filter{it.connected}.joinToString("\n"){ownerAccountResultText(it.title,it.state)}}},
                    onConnect=::connect,onOwnKey={if(direct==null)keyFor=it},onTest={a->run(a.id){post(JSONObject().put("account",a.id).put("action","test"))}},onCredit={open(ownerCreditPages[it.id])},onRemove={removing=it},onBudget={budget=true},direct=direct,onOfficial=::open,onSpend={amount->spend(amount,data?.ask!=false)},onReconnect={if(direct==null){if(it.oauth)consent(it) else keyFor=it}})
            }
        }
    }
    keyFor?.let{a->OwnerKeyDialog(a,onClose={keyFor=null},onPage={open(ownerKeyPages[a.id])}){key->keyFor=null;run(a.id){val body=JSONObject().put("account",a.id).put("action","connect").put("key",key);try{post(body)}finally{body.remove("key")}}}}
    if(budget)OwnerBudgetDialog(data,{budget=false}){amount,ask->budget=false;spend(amount,ask)}
    removing?.let{a->AlertDialog(onDismissRequest={removing=null},title={Text("${a.title} kaldırılsın mı?")},text={Text("APEX bu hesabı kullanmayı bırakır ve sakladığı kopyayı siler. Hesabın ve kredin yerinde kalır.")},confirmButton={TextButton(onClick={removing=null;run(a.id){post(JSONObject().put("account",a.id).put("action","disconnect"))}}){Text("Kaldır",color=Bad655)}},dismissButton={TextButton(onClick={removing=null}){Text("Vazgeç")}})}
}

@Composable internal fun OwnerConnectionsBody(data:OwnerConnections?,busy:Boolean,working:String?,note:String?,failed:Boolean,onAll:()->Unit,onConnect:(OwnerAccount)->Unit,onOwnKey:(OwnerAccount)->Unit,onTest:(OwnerAccount)->Unit,onCredit:(OwnerAccount)->Unit,onRemove:(OwnerAccount)->Unit,onBudget:()->Unit,direct:List<DirectSpecialist679>?=null,onOfficial:(String)->Unit={},onSpend:(Double)->Unit={},onReconnect:(OwnerAccount)->Unit={}){
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        note?.let{Panel(accent=!failed){Text(it,color=if(failed)Warn655 else Good655,fontSize=15.sp,lineHeight=21.sp)}}
        if(data!=null)OwnerSharedBudget701(data,busy,onSpend,onBudget)
        if(direct!=null){
            Panel(accent=true){
                Text("Negan · doğrudan yapay zekâ sağlayıcıları",fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=TextMain)
                Text("Her sağlayıcı için resmî hesap, ayrı Test anahtarı ve doğrulanmış harcama sınırı gerekir. Bu ekran canlı deneme başlatmaz. Anahtarlarını sohbete yapıştırma.",color=TextMuted,fontSize=14.sp,lineHeight=20.sp)
                if(direct.isEmpty()&&!busy)Text("Gerçek sağlayıcı durumları okunamadı. Yenile’ye dokun.",color=Warn655)
            }
            direct.forEach{p->Panel{
                Text(p.title,fontSize=17.sp,fontWeight=FontWeight.SemiBold,color=TextMain)
                Text(p.model,color=TextMuted,fontSize=13.sp)
                Chip655(p.label,Warn655)
                Quiet655("Resmî kurulum",!busy,Modifier.fillMaxWidth()){onOfficial(p.official)}
            }}
        }
        if(data==null){if(!busy)Text("Bağlantılar okunamadı.",color=TextMuted);return@Column}
        val ready=data.accounts.filter{it.serverAvailable&&it.id!="openai"}
        if(direct==null&&ready.size>1)Panel(accent=true){
            Text("Hesapların hazır",fontSize=17.sp,fontWeight=FontWeight.SemiBold,color=TextMain)
            Text(ready.joinToString(", "){it.title}+" eski APEX sunucunda duruyor. Anahtar yazmadan bağlanır; her birine küçük bir deneme sorusu gider.",color=TextMuted,fontSize=14.sp,lineHeight=20.sp)
            Main655(if(working!=null)"Deneniyor…" else "Hepsini bağla",!busy,Modifier.fillMaxWidth(),onAll)
        }
        if(direct==null)data.accounts.forEach{a->
            Panel{
                Row(verticalAlignment=Alignment.CenterVertically){Text(a.title,fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=TextMain,modifier=Modifier.weight(1f));if(working==a.id)CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp,color=Glow655)else Chip655(ownerAccountStateText(a.state),stateColor655(a.state))}
                a.models.forEach{m->Row{Text((if(a.models.size>1)m.title+": " else "")+m.job,color=TextMuted,fontSize=14.sp,lineHeight=19.sp,modifier=Modifier.weight(1f));if(a.models.size>1&&a.connected&&m.state!=a.state)Text(ownerAccountStateText(m.state),color=stateColor655(m.state),fontSize=12.sp)}}
                a.balance?.let{Text("Kalan kredi: $it",color=TextMain,fontSize=14.sp)}
                if(!a.connected){
                    Main655(if(a.id=="openai")"Bağla (gerekli değil)" else "Bağla",!busy,Modifier.fillMaxWidth().semantics{contentDescription="${a.title} bağla"}){onConnect(a)}
                    if(a.serverAvailable||a.oauth)TextButton(onClick={onOwnKey(a)},enabled=!busy){Text("Kendi anahtarımla bağla",color=TextMuted,fontSize=13.sp)}
                }else{
                    if(a.source=="server")Text("Eski sunucundaki anahtarla bağlı.",color=TextMuted,fontSize=13.sp)
                    // Two buttons a row at most: with a large font a third one left the screen ("Kaldır", 2026-12-31).
                    if(a.state!="ready")Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        Quiet655("Yeniden dene",!busy,Modifier.weight(1f)){onTest(a)}
                        if(a.state=="no_credit")Main655("Kredi yükle",!busy,Modifier.weight(1f)){onCredit(a)}
                    }
                    if(a.state!="ready"||a.source=="server")Quiet655(if(a.oauth)"Hesabıma girip yeniden bağla" else "Başka anahtarla bağla",!busy,Modifier.fillMaxWidth()){onReconnect(a)}
                    Quiet655("Kaldır",!busy,Modifier.fillMaxWidth(),color=TextMuted){onRemove(a)}
                }
            }
        }
        Panel{
            Text("Ücretsiz sohbet",fontSize=17.sp,fontWeight=FontWeight.SemiBold,color=TextMain)
            Text(when {data.freePlanVerified==false||data.autoAdmission=="plan_unverified"->"Ücretsiz sohbet şu an kapalı. Ücretli çağrı yapılmaz.";data.autoAdmission=="exhausted"->"Bugünlük ücretsiz pay doldu. Gece 03:00’te yenilenir.";data.autoAdmission=="local_admission_blocked"->"Bugünkü ücretsiz pay bitmek üzere. Gece 03:00’te yenilenir.";data.autoAdmission=="ledger_unavailable"->"Ücretsiz kullanım kaydı doğrulanamadı. Ücretli çağrı yapılmaz.";data.freeReady.isEmpty()->"Ücretsiz modeller şu an hazır değil.";else->data.freeReady.joinToString(" ve ")+" hazır. Bugünkü ücretsiz payın yüzde ${data.freeUsedPercent} kadarı kullanıldı."},color=TextMuted,fontSize=14.sp,lineHeight=20.sp)
            if(direct==null)Text("Sohbette hep önce ücretsiz model cevaplar"+if(data.monthlyUsd>0&&!data.ask&&data.accounts.any{it.id=="kimi"&&it.connected})"; günlük pay biterse sınırının içinde Kimi." else ".",color=TextMuted,fontSize=13.sp,lineHeight=18.sp)
            else if(data.autoAdmission!=null)Text(if(data.autoPaidEligible)"Otomatik yazılı sohbet: önce Gemma 4 / GPT-OSS; yalnız doğrulanmış günlük kota dolduğunda aylık sınır içinde ChatGPT." else "Otomatik yazılı sohbet: önce Gemma 4 / GPT-OSS. Ücretli ChatGPT yedeği henüz doğrulanmadı.",color=TextMuted,fontSize=13.sp,lineHeight=18.sp)
        }
        Text(if(direct==null)"Anahtarlar sohbete yazılmaz, telefonda saklanmaz ve geri gösterilmez; yalnız kendi sunucunda şifreli durur." else "Doğrudan uzman anahtarları sadece ayrı Test sunucusunun güvenli gizli alanında yapılandırılmalıdır.",color=TextMuted,fontSize=12.sp,lineHeight=17.sp,modifier=Modifier.padding(horizontal=6.dp))
    }
}

/** Next amount for the minus and plus buttons: whole steps of 5, never below 5 and never above the server's ceiling. */
internal fun ownerBudgetStep(current:Double,up:Boolean,max:Double):Double{
    val next=if(up)(kotlin.math.floor(current/5+1e-9)+1)*5 else (kotlin.math.ceil(current/5-1e-9)-1)*5
    return next.coerceIn(minOf(5.0,max),max)
}
/** One monthly wallet for every paid model: stop or resume, raise, lower. The server counts the spending. */
@Composable internal fun OwnerSharedBudget701(data:OwnerConnections,busy:Boolean,onSpend:(Double)->Unit,onBudget:()->Unit){
    val on=data.monthlyUsd>0;val amount=if(on)data.monthlyUsd else minOf(data.lastUsd,data.maxUsd)
    Panel(accent=!on){
        Row(verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){Text("Ortak harcama",fontSize=17.sp,fontWeight=FontWeight.SemiBold,color=TextMain);Text(if(on)"Açık" else "Durduruldu",fontSize=13.sp,color=if(on)Good655 else Warn655)}
            Switch(on,{onSpend(if(it)amount else 0.0)},enabled=!busy,modifier=Modifier.semantics{contentDescription="Ücretli modelleri aç veya durdur"})
        }
        Text("${ownerDollar(data.spentUsd)} / ${ownerDollar(amount)}",fontSize=22.sp,fontWeight=FontWeight.SemiBold,color=TextMain)
        LinearProgressIndicator(progress={(data.spentUsd/amount).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),color=Glow655,trackColor=Line655)
        Text(if(!on)"Ücretli modeller durdu, ücretsizler çalışır." else "Bütün ücretli modeller bu tek aylık sınırdan harcar. "+if(data.ask)"Ücretli işten önce sana sorulur." else "Sınırın içinde sormadan çalışır.",color=TextMuted,fontSize=13.sp,lineHeight=18.sp)
        if(on)Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Quiet655("− 5 $",!busy&&ownerBudgetStep(amount,false,data.maxUsd)<amount,Modifier.weight(1f)){onSpend(ownerBudgetStep(amount,false,data.maxUsd))}
            Quiet655("+ 5 $",!busy&&ownerBudgetStep(amount,true,data.maxUsd)>amount,Modifier.weight(1f)){onSpend(ownerBudgetStep(amount,true,data.maxUsd))}
        }
        Quiet655("Sınırı değiştir",!busy,Modifier.fillMaxWidth(),onClick=onBudget)
    }
}

@Composable internal fun OwnerKeyDialog(account:OwnerAccount,onClose:()->Unit,onPage:()->Unit,onSave:(String)->Unit){
    val context=LocalContext.current;val clipboard=remember{context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager}
    var key by remember{mutableStateOf("")};var pasted by remember{mutableStateOf(false)}
    DisposableEffect(Unit){onDispose{key=""}}
    // The window is closed to screenshots and screen sharing; the field is masked and is not kept when the app is restored.
    AlertDialog(onDismissRequest=onClose,properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn),title={Text("${account.title} anahtarı")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("1. Resmî sayfayı aç, yeni anahtar oluştur ve kopyala.\n2. Buraya dön, Yapıştır’a dokun.",fontSize=14.sp,lineHeight=20.sp)
        Quiet655("Resmî anahtar sayfasını aç",modifier=Modifier.fillMaxWidth(),onClick=onPage)
        OutlinedTextField(key,{key=it.take(260)},label={Text("Anahtar")},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false),modifier=Modifier.fillMaxWidth())
        Quiet655("Yapıştır",modifier=Modifier.fillMaxWidth()){clipboard.primaryClip?.takeIf{it.itemCount>0}?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.takeIf{it.length in 20..260}?.let{key=it;pasted=true}}
        if(key.isNotBlank()&&!ownerKeyShape(account.id,key))Text("Bu, ${account.title} anahtarına benzemiyor.",color=Warn655,fontSize=13.sp)
    }},confirmButton={TextButton(enabled=ownerKeyShape(account.id,key),onClick={val k=key.trim();key="";if(pasted&&Build.VERSION.SDK_INT>=28)runCatching{clipboard.clearPrimaryClip()};onSave(k)}){Text("Bağla ve dene")}},dismissButton={TextButton(onClick=onClose){Text("Vazgeç")}})
}

@Composable internal fun OwnerBudgetDialog(data:OwnerConnections?,onClose:()->Unit,onSave:(Double,Boolean)->Unit){
    val max=data?.maxUsd?:20.0
    var text by remember{mutableStateOf(data?.monthlyUsd?.takeIf{it>0}?.let{String.format(Locale("tr"),"%.2f",it).removeSuffix(",00")}.orEmpty())};var free by remember{mutableStateOf(data?.monthlyUsd?.let{it>0&&!data.ask}==true)}
    val amount=ownerBudgetInput(text,max)
    AlertDialog(onDismissRequest=onClose,title={Text("Ortak aylık sınır")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text("Bir ayda en çok kaç dolar harcansın? Sınıra gelince ücretli modeller durur, ücretsizler sürer.",fontSize=14.sp,lineHeight=20.sp)
        OutlinedTextField(text,{text=it.take(6)},label={Text("Dolar (en çok ${max.toInt()})")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth())
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){Switch(free,{free=it});Text("Bu sınırın içinde bana sormadan çalışsın",fontSize=14.sp,modifier=Modifier.weight(1f))}
        Text(if(free)"Verdiğin iş, sınıra gelene kadar kendiliğinden sürer." else "Her ücretli işin başında bir kez onayın istenir.",color=TextMuted,fontSize=13.sp)
    }},confirmButton={TextButton(enabled=amount!=null,onClick={onSave(checkNotNull(amount),!free||amount<=0)}){Text("Kaydet")}},dismissButton={TextButton(onClick=onClose){Text("Vazgeç")}})
}
