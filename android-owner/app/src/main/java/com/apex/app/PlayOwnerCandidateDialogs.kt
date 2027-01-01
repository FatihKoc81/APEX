package com.apex.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.json.JSONObject

private fun copyReference(context:Context,label:String,value:String){
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label,value))
}
@Composable internal fun PlayOwnerConnectCandidateDialog(client:PlayOwnerCandidateClient,onClose:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var pending by remember(client){client.expire();mutableStateOf(client.pending)}
    var binding by remember(client){mutableStateOf(client.binding)}
    var team by remember(client){mutableStateOf<JSONObject?>(null)}
    var connections by remember(client){mutableStateOf<JSONObject?>(null)}
    var profile by remember(client){mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    LaunchedEffect(client){while(true){delay(1000);client.expire();pending=client.pending;binding=client.binding;if(!client.ready()){team=null;connections=null;profile=null}}}
    fun run(action:suspend ()->Unit){if(busy)return;scope.launch{busy=true;status="";try{action()}catch(e:CancellationException){throw e}catch(_:Exception){status="İşlem tamamlanmadı. Hesabı, süreyi ve Test onayını kontrol edin."}finally{pending=client.pending;binding=client.binding;if(!client.ready()){team=null;connections=null;profile=null};busy=false}}}
    AlertDialog(onDismissRequest={if(!busy)onClose()},title={Text("Ekibim · güvenli eşleştirme")},text={
        Column(Modifier.heightIn(max=500.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)){
            Text("Kişisel çalışma alanı yalnız mevcut APEX Test cihazınızın açık onayıyla bağlanır. Bu işlem normal Play hesabınızı değiştirmez.")
            if(binding!=null){
                Text("Bağlı · yalnız doğrulanmış okuma erişimi")
                TextButton(enabled=!busy,onClick={run{team=null;team=client.read("team.read");status="Ekip bilgisi doğrulandı."}}){Text("Ekibi getir")}
                team?.optJSONArray("members")?.let{rows->for(i in 0 until rows.length()){rows.optJSONObject(i)?.let{Text(it.optString("name")+" · "+it.optString("role")+if(it.optBoolean("available"))" · Hazır" else " · Beklemede")}}}
                TextButton(enabled=!busy,onClick={run{connections=null;connections=client.read("connections.status.read");status="Bağlantı durumu doğrulandı."}}){Text("Yapay zekâ bağlantı durumunu getir")}
                connections?.optJSONArray("connections")?.let{rows->for(i in 0 until rows.length()){rows.optJSONObject(i)?.let{Text(it.optString("label")+if(it.optBoolean("connected"))" · Bağlı" else " · Bağlı değil")}}}
                TextButton(enabled=!busy,onClick={run{profile=null;profile=client.read("profile.read");status="Profil doğrulandı."}}){Text("Kişisel profili getir")}
                profile?.let{Text(it.optString("displayName")+if(it.optBoolean("workspaceReady"))" · Çalışma alanı hazır" else "")}
                TextButton(enabled=!busy,onClick={copyReference(context,"Eşleştirme referansı",checkNotNull(binding).id);status="İptal referansı kopyalandı."}){Text("İptal referansını kopyala")}
                TextButton(enabled=!busy,onClick={client.disconnect();pending=null;binding=null;team=null;connections=null;profile=null;status="Bu cihazdaki bağlantı kaldırıldı. Test cihazından da iptal edebilirsin."}){Text("Bu cihazdaki bağlantıyı kaldır")}
            }else if(pending!=null){
                val p=checkNotNull(pending)
                Text("1. APEX Test’te Ayarlar > APEX Play hesabını eşleştir bölümünü aç.")
                Text("2. Bu kodu oraya yapıştır ve iki ekrandaki parmak izini karşılaştır.")
                Text("Hesap kimliği: "+p.subject)
                Text("Parmak izi: "+p.fingerprint)
                TextButton(enabled=!busy,onClick={copyReference(context,"APEX tek kullanımlık kod",p.nonce);status="Eşleştirme kodu kopyalandı."}){Text("Eşleştirme kodunu kopyala")}
                TextButton(enabled=!busy,onClick={run{client.finish();status="Bağlantı doğrulandı."}}){Text("Test onayı verildi · bağlan")}
                TextButton(enabled=!busy,onClick={client.disconnect();pending=null;status="İstek iptal edildi."}){Text("İptal et")}
            }else{
                Text("Eşleştirme kodu beş dakika geçerlidir. Ekip, bağlantı durumu ve profil bilgileri dışında yetki verilmez.")
                Button(enabled=!busy,onClick={run{client.begin();status="Test cihazında onay gerekiyor."}}){Text("Güvenli bağlantıyı başlat")}
            }
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(status.isNotBlank())Text(status)
        }
    },confirmButton={TextButton(enabled=!busy,onClick=onClose){Text("Kapat")}})
}
@Composable internal fun TestPlayOwnerApprovalCandidateDialog(client:TestPlayOwnerApprovalClient,onClose:()->Unit){
    val scope=rememberCoroutineScope()
    var code by remember{mutableStateOf("")}
    var inspection by remember{mutableStateOf<PlayOwnerPairInspection?>(null)}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var revokeRef by remember{mutableStateOf("")}
    var revokeConfirm by remember{mutableStateOf(false)}
    fun run(action:suspend ()->Unit){if(busy)return;scope.launch{busy=true;status="";try{action()}catch(e:CancellationException){throw e}catch(_:Exception){status="İstek doğrulanamadı veya süresi doldu."}finally{busy=false}}}
    AlertDialog(onDismissRequest={if(!busy)onClose()},title={Text("APEX Play hesabını eşleştir")},text={
        Column(Modifier.heightIn(max=500.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)){
            Text("Sadece kendi Play ekranındaki kodu kullan. Hesap kimliği ve parmak izi aynı değilse onaylama.")
            OutlinedTextField(value=code,onValueChange={code=it.trim().take(43);inspection=null},label={Text("Play eşleştirme kodu")},singleLine=true,enabled=!busy)
            TextButton(enabled=!busy&&playPairNonce.matches(code),onClick={run{inspection=client.inspect(code)}}){Text("İsteği incele")}
            inspection?.let{p->
                Text("Doğrulanan Google kimliği: "+p.subject)
                Text("Cihaz parmak izi: "+p.fingerprint)
                Text("Verilecek izin: ekip, bağlantı durumu ve profil için yalnız okuma; 24 saat. Ödeme ve görev gönderme yok.")
                Button(enabled=!busy,onClick={run{client.approve(code,p);inspection=null;status="Onay verildi. Play uygulamasında bağlantıyı tamamla."}}){Text("Bu hesabı açıkça onayla")}
            }
            HorizontalDivider()
            OutlinedTextField(value=revokeRef,onValueChange={revokeRef=it.trim().take(43);revokeConfirm=false},label={Text("İptal referansı")},singleLine=true,enabled=!busy)
            TextButton(enabled=!busy&&playPairNonce.matches(revokeRef),onClick={revokeConfirm=true}){Text("Bağlantıyı iptal et")}
            if(revokeConfirm)TextButton(enabled=!busy,onClick={run{client.revoke(revokeRef);revokeConfirm=false;status="Bağlantı sunucuda iptal edildi."}}){Text("İptali onayla")}
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(status.isNotBlank())Text(status)
        }
    },confirmButton={TextButton(enabled=!busy,onClick=onClose){Text("Kapat")}})
}
