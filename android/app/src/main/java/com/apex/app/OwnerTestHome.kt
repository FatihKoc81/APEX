package com.apex.app

import android.graphics.BitmapFactory
import android.content.Intent
import android.speech.RecognizerIntent
import java.util.Locale
import android.widget.VideoView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun OwnerWorkspaceSettings(displayName:String?,close:()->Unit,models:()->Unit,logout:()->Unit,initialPrivacy:Boolean=false,api:OwnerTestApi,session:OwnerTestSession,onDeleted:()->Unit){
    var privacy by remember{mutableStateOf(initialPrivacy)};var logOutConfirm by remember{mutableStateOf(false)};var deleteConfirm by remember{mutableStateOf(false)};var deleteText by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)};var error by remember{mutableStateOf<String?>(null)};val scope=rememberCoroutineScope()
    if(!privacy)AlertDialog(onDismissRequest=close,title={Text("Hesap ve güvenlik")},text={Column{
        Text(displayName?:"Kişisel Google hesabı",style=MaterialTheme.typography.titleMedium)
        Text("Hesap · Google ile giriş")
        TextButton(onClick=models){Text("Yapay zekâ sağlayıcıları")}
        TextButton(onClick={privacy=true}){Text("Veri kontrolleri")}
        TextButton(onClick={logOutConfirm=true}){Text("Oturumu kapat",color=MaterialTheme.colorScheme.error)}
    }},confirmButton={TextButton(onClick=close){Text("Kapat")}})
    if(privacy&&!deleteConfirm)AlertDialog(onDismissRequest=close,title={Text("Veri kontrolleri")},text={Column{Text("Kişisel APEX çalışma alanını kalıcı olarak silebilirsin. Standart Play hesabı ve eski kişisel sağlayıcı verileri ayrı kalır.");error?.let{Text(it,color=MaterialTheme.colorScheme.error)}}},confirmButton={TextButton(onClick={deleteConfirm=true;deleteText="";error=null}){Text("Hesabı sil",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton(onClick=close){Text("Kapat")}})
    if(deleteConfirm)AlertDialog(onDismissRequest={if(!busy){deleteConfirm=false;deleteText=""}},title={Text("Kişisel APEX hesabını sil?")},text={Column{
        Text("Yeni kişisel çalışma alanındaki bulut hesabı, görevler, Social Studio ayarları ve bütün oturumlar kalıcı silinir. Eski kişisel APEX, sağlayıcı hesapları ve ayrı standart Play hesabı silinmez. Otomatik yeniden kurulum yapılmaz. Devam etmek için SİL yaz.")
        OutlinedTextField(deleteText,{deleteText=it.take(8)},singleLine=true,enabled=!busy,label={Text("SİL")});if(busy)CircularProgressIndicator(Modifier.size(20.dp))
    }},confirmButton={TextButton(enabled=!busy&&deleteText.uppercase(Locale("tr","TR"))=="SİL",onClick={busy=true;scope.launch{try{api.deleteAccount(session);deleteConfirm=false;deleteText="";onDeleted()}catch(e:CancellationException){throw e}catch(_:Exception){error="Bulut hesabının silindiği doğrulanamadı. Bağlantını kontrol et.";deleteConfirm=false;deleteText=""}finally{busy=false}}}){Text("Hesabı kalıcı sil",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton(enabled=!busy,onClick={deleteConfirm=false;deleteText=""}){Text("Vazgeç")}})
    if(logOutConfirm)AlertDialog(onDismissRequest={logOutConfirm=false},title={Text("Oturum kapatılsın mı?")},text={Text("Bu cihazdaki kişisel oturum kapanır; sonraki giriş Google ile yapılır.")},confirmButton={TextButton(onClick=logout){Text("Oturumu kapat")}},dismissButton={TextButton(onClick={logOutConfirm=false}){Text("Vazgeç")}})
}

@Composable
internal fun OwnerWorkspaceExtras(activity:ComponentActivity, api:OwnerTestApi, session:OwnerTestSession,
    creativeOpen:Boolean,onCreativeClose:()->Unit,imageReady:Boolean,socialOpen:Boolean,onSocialClose:()->Unit){
    val scope=rememberCoroutineScope()
    var busy by remember(session.token){mutableStateOf(false)}
    var error by remember(session.token){mutableStateOf<String?>(null)}
    var mediaPrompt by remember(session.token){mutableStateOf("")}
    var mediaResult by remember(session.token){mutableStateOf<OwnerMediaOutput?>(null)}
    val saveImage=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")){uri->val bytes=mediaResult?.bytes;if(uri!=null&&bytes!=null)scope.launch{withContext(Dispatchers.IO){runCatching{activity.contentResolver.openOutputStream(uri)?.use{it.write(bytes)}}}}}
    var socialVideo by remember(session.token){mutableStateOf<File?>(null)}
    val saveVideo=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")){uri->val f=socialVideo;if(uri!=null&&f!=null)scope.launch{withContext(Dispatchers.IO){runCatching{activity.contentResolver.openOutputStream(uri)?.use{out->f.inputStream().use{it.copyTo(out)}}}}}}
    var socialStatus by remember(session.token){mutableStateOf<JSONObject?>(null)};var socialBusy by remember{mutableStateOf(false)};var socialError by remember{mutableStateOf<String?>(null)}
    fun socialRequest(block:suspend()->JSONObject){if(socialBusy)return;socialBusy=true;socialError=null;scope.launch{try{socialStatus=block()}catch(e:CancellationException){throw e}catch(_:Exception){socialError="Social Studio bağlantısı hazır değil veya istek tamamlanamadı."}finally{socialBusy=false}}}
    suspend fun loadSocialVideo(id:String){val f=withContext(Dispatchers.IO){File.createTempFile("apex-social-preview-",".mp4",activity.cacheDir)};if(api.downloadSocialPreview(session,id,f)){socialVideo?.delete();socialVideo=f}else{f.delete();socialError="Önizleme dosyası hazır değil veya süresi doldu."}}
    DisposableEffect(session.token){onDispose{socialVideo?.delete()}}
    LaunchedEffect(socialOpen){if(socialOpen)socialRequest{api.socialStatus(session)}}
    fun closeSocial(){socialVideo?.delete();socialVideo=null;onSocialClose()}
    if(socialOpen)androidx.compose.ui.window.Dialog(onDismissRequest={closeSocial()},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
            SocialStudioScreen(status=socialStatus,busy=socialBusy,error=socialError,onBack={closeSocial()},onRefresh={socialRequest{api.socialStatus(session)}},onConfigure={body->socialRequest{api.socialConfigure(session,body);api.socialStatus(session)}},onPreview={socialRequest{val result=api.socialPreview(session);val id=result.optString("id");if(id.isNotBlank())loadSocialVideo(id);api.socialStatus(session)}},onDownloadPreview={id->scope.launch{try{loadSocialVideo(id)}catch(_:Exception){socialError="Önizleme dosyası alınamadı."}}})
        }
    }
    socialVideo?.let{f->AlertDialog(onDismissRequest={f.delete();socialVideo=null},title={Text("Social Studio Test videosu")},text={Column{AndroidView(factory={ctx->VideoView(ctx).apply{setVideoPath(f.absolutePath);setOnPreparedListener{start()}}},modifier=Modifier.fillMaxWidth().height(260.dp));TextButton(onClick={saveVideo.launch("APEX-Social-Test.mp4")}){Text("Videoyu kaydet")}}},confirmButton={TextButton(onClick={f.delete();socialVideo=null}){Text("Kapat")}})}
    LaunchedEffect(creativeOpen){if(creativeOpen){mediaPrompt="";error=null}}
    if(creativeOpen)AlertDialog(onDismissRequest={if(!busy)onCreativeClose()},title={Text("Görsel oluştur")},text={Column{
        if(imageReady){OutlinedTextField(mediaPrompt,{mediaPrompt=it.take(1500)},label={Text("İstek")},maxLines=6,enabled=!busy);Text("Bu tek üretim sağlayıcı hesabında ücret oluşturabilir. Yalnız onaylarsan içerik iletilir.",color=TextMuted)}else Text("Test bağlantısı gerekli",color=TextMuted)
        error?.let{Text(it,color=MaterialTheme.colorScheme.error)};if(busy)CircularProgressIndicator(Modifier.size(20.dp))
    }},confirmButton={TextButton(enabled=imageReady&&mediaPrompt.isNotBlank()&&!busy,onClick={val prompt=mediaPrompt;busy=true;error=null;scope.launch{try{mediaResult=api.media(session,"image",prompt,true);onCreativeClose()}catch(e:CancellationException){throw e}catch(_:Exception){error="Görsel oluşturulamadı. Model bağlantısını ve kotayı kontrol et."}finally{busy=false}}}){Text("Onayla ve oluştur")}},dismissButton={TextButton(enabled=!busy,onClick=onCreativeClose){Text("Vazgeç")}})
    mediaResult?.let{result->AlertDialog(onDismissRequest={mediaResult=null},title={Text("Üretilen görsel")},text={Column{
        val bitmap=remember(result){runCatching{val options=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(result.bytes,0,result.bytes.size,options);require(options.outWidth in 1..2048&&options.outHeight in 1..2048);BitmapFactory.decodeByteArray(result.bytes,0,result.bytes.size)}.getOrNull()}
        if(bitmap!=null)Image(bitmap.asImageBitmap(),"Üretilen görsel",modifier=Modifier.fillMaxWidth())else Text("Görsel önizlemesi açılamadı.")
        TextButton(onClick={saveImage.launch("APEX-Test.jpg")}){Text("Dosyayı kaydet")}
    }},confirmButton={TextButton(onClick={mediaResult=null}){Text("Kapat")}})}
}
