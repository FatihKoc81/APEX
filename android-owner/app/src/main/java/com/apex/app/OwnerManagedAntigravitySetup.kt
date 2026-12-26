package com.apex.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal const val MANAGED_AG_ID="antigravity_managed"
internal const val MANAGED_AG_ROOT="/owner-test/managed-antigravity"
internal const val MANAGED_AG_PROJECT="apex-isolated-test-fk26"
private tailrec fun managedActivity(c:Context):Activity?=when(c){is Activity->c;is ContextWrapper->managedActivity(c.baseContext);else->null}

/** Standalone secure setup. No API key persisted on device, no key preview, telemetry or clipboard export. */
@Composable
internal fun OwnerManagedAntigravitySetup(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,request:suspend (String,String,JSONObject?)->JSONObject={method,path,body->api.call(method,path,session,body)}){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val window=managedActivity(context)?.window
    val secure=remember(window){window!=null}
    var key by remember { mutableStateOf("") }
    var approved by remember { mutableStateOf(false) }
    var dataConsent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf("Durum doğrulanıyor…") }
    var setupAvailable by remember { mutableStateOf(false) }
    DisposableEffect(window){
        val previous=window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_SECURE)!=0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose{key="";if(!previous)window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)}
    }
    LaunchedEffect(Unit){try{val j=request("GET","$MANAGED_AG_ROOT/status",null);setupAvailable=j.optBoolean("setupAvailable");state=managedSetupStatus(j)}catch(e:CancellationException){throw e}catch(_:Exception){state="Bağlantı doğrulanamadı. Ücretli istek gönderilmeyecek."}}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text("Antigravity (Google AI Studio)",style=MaterialTheme.typography.headlineSmall)
        Text("APEX Isolated Test · $MANAGED_AG_PROJECT")
        Text("Google AI Studio’da yalnız bu ücretsiz proje için özel API anahtarı oluştur. Faturalandırmayı açma. Anahtarı sohbete gönderme; yalnız aşağıdaki korumalı alana yapıştır.")
        OutlinedButton(enabled=setupAvailable,onClick={runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://aistudio.google.com/api-keys")))}}){Text("Google AI Studio’yu aç")}
        if(!secure)Text("Ekran koruması kullanılamıyor; anahtar girişi kapalı.")
        OutlinedTextField(value=key,onValueChange={if(it.length<=150)key=it},label={Text("Google AI Studio API anahtarı")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),visualTransformation=PasswordVisualTransformation(),singleLine=true,enabled=secure&&setupAvailable&&!busy,modifier=Modifier.fillMaxWidth())
        Row{Checkbox(checked=approved,onCheckedChange={approved=it},enabled=!busy);Text("Bu bağlantıyı yalnız APEX Isolated Test ücretsiz projesi için onaylıyorum.")}
        Row{Checkbox(checked=dataConsent,onCheckedChange={dataConsent=it},enabled=!busy);Text("Ücretsiz Google hizmetinde gönderilen veriler ürün geliştirmede kullanılabilir. Gizli bilgi veya kişisel belge göndermeyeceğim.")}
        Button(enabled=secure&&setupAvailable&&!busy&&approved&&dataConsent&&key.matches(Regex("[A-Za-z0-9_-]{30,150}")),onClick={
            val submitted=key;key="";busy=true
            scope.launch{try{val body=JSONObject().put("provider",MANAGED_AG_ID).put("key",submitted).put("projectId",MANAGED_AG_PROJECT).put("approved",true).put("acknowledgeGoogleData",true);val response=request("POST","$MANAGED_AG_ROOT/setup",body);body.remove("key");state=managedSetupStatus(response)}catch(e:CancellationException){throw e}catch(_:Exception){state="Bağlantı doğrulanamadı. Anahtar yeniden gönderilmedi."}finally{key="";busy=false}}
        }){Text("Güvenli bağlantıyı kaydet")}
        Text(state)
        Text("Google projesi ve anahtar eşleşmesi bağımsız doğrulanmadan çalıştırma kapalıdır. Ücretli modele geçiş yoktur.")
        TextButton(onClick=onClose,enabled=!busy){Text("Geri")}
    }
}
private fun managedSetupStatus(j:JSONObject):String{
    require(j.getString("provider")==MANAGED_AG_ID)
    return when(j.optString("state")){"ready"->"Ücretsiz bağlantı doğrulandı.";"pending_verification"->"Anahtar güvenli kaydedildi; proje doğrulaması bekleniyor.";"blocked"->"Kota veya bağlantı nedeniyle durduruldu.";else->"Henüz bağlı değil."}
}
