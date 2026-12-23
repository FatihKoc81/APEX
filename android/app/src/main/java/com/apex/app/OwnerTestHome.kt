package com.apex.app

import android.graphics.BitmapFactory
import android.media.MediaPlayer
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

private data class OwnerModel(val id:String,val title:String,val model:String,val ready:Boolean,val free:Boolean)
private val ownerTitles=linkedMapOf("kimi" to "Kimi K3.1 Pro","amazon_ergo" to "Amazon Ergo 1.0","openai" to "OpenAI / ChatGPT","deepseek_v41" to "DeepSeek V4.1","muse_ember" to "Muse Ember 1.1")
private data class OwnerTurn(val label:String,val text:String)
private enum class OwnerSendMode { CHAT, TASK }

@Composable internal fun OwnerTestHome(activity:ComponentActivity,api:OwnerTestApi,session:OwnerTestSession,onLogout:()->Unit) {
    val scope=rememberCoroutineScope(); val drawer=rememberDrawerState(DrawerValue.Closed)
    var models by remember(session.token){mutableStateOf(emptyList<OwnerModel>())}
    var turns by remember(session.token){mutableStateOf(emptyList<OwnerTurn>())}
    var input by remember(session.token){mutableStateOf("")}; var chosen by remember(session.token){mutableStateOf("auto")}
    var taskId by remember(session.token){mutableStateOf<String?>(null)};var taskStatus by remember(session.token){mutableStateOf("")}
    var taskSteps by remember(session.token){mutableStateOf(emptyList<OwnerTurn>())}; var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)};var picker by remember{mutableStateOf(false)};var creative by remember{mutableStateOf(false)}
    var mediaJobId by remember(session.token){mutableStateOf<String?>(null)};var mediaJobKind by remember{mutableStateOf("")};var mediaJobStatus by remember{mutableStateOf("")}
    var jobFile by remember(session.token){mutableStateOf<File?>(null)};var dubUri by remember{mutableStateOf<android.net.Uri?>(null)}
    var showDubConsent by remember{mutableStateOf(false)}
    val chooseDub=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null){dubUri=uri;showDubConsent=true}}
    val saveJobVideo=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")){uri->val f=jobFile;if(uri!=null&&f!=null)scope.launch{withContext(Dispatchers.IO){runCatching{activity.contentResolver.openOutputStream(uri)?.use{out->f.inputStream().use{it.copyTo(out)}}}}}}
    val saveDubAudio=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/flac")){uri->val f=jobFile;if(uri!=null&&f!=null)scope.launch{withContext(Dispatchers.IO){runCatching{activity.contentResolver.openOutputStream(uri)?.use{out->f.inputStream().use{it.copyTo(out)}}}}}}
    var mediaReady by remember(session.token){mutableStateOf(emptySet<String>())}
    var mediaKind by remember{mutableStateOf<String?>(null)};var mediaPrompt by remember{mutableStateOf("")}
    var mediaResult by remember(session.token){mutableStateOf<OwnerMediaOutput?>(null)}
    var mediaPlayer by remember{mutableStateOf<MediaPlayer?>(null)};var mediaFile by remember{mutableStateOf<File?>(null)}
    fun stopMedia(){runCatching{mediaPlayer?.release()};mediaPlayer=null;mediaFile?.delete();mediaFile=null}
    val saveImage=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")){uri->val bytes=mediaResult?.takeIf{it.mime=="image/jpeg"}?.bytes;if(uri!=null&&bytes!=null)scope.launch{withContext(Dispatchers.IO){runCatching{activity.contentResolver.openOutputStream(uri)?.use{it.write(bytes)}}};}}
    val saveAudio=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/mpeg")){uri->val bytes=mediaResult?.takeIf{it.mime=="audio/mpeg"}?.bytes;if(uri!=null&&bytes!=null)scope.launch{withContext(Dispatchers.IO){runCatching{activity.contentResolver.openOutputStream(uri)?.use{it.write(bytes)}}};}}
    var socialVideo by remember(session.token){mutableStateOf<File?>(null)}
    val saveVideo=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")){uri->val f=socialVideo;if(uri!=null&&f!=null)scope.launch{withContext(Dispatchers.IO){runCatching{activity.contentResolver.openOutputStream(uri)?.use{out->f.inputStream().use{it.copyTo(out)}}}}}}
    var socialOpen by remember(session.token){mutableStateOf(false)};var socialStatus by remember(session.token){mutableStateOf<JSONObject?>(null)};var socialBusy by remember{mutableStateOf(false)};var socialError by remember{mutableStateOf<String?>(null)}
    fun socialRequest(block:suspend()->JSONObject){if(socialBusy)return;socialBusy=true;socialError=null;scope.launch{try{socialStatus=block()}catch(e:CancellationException){throw e}catch(_:Exception){socialError="Social Studio bağlantısı hazır değil veya istek tamamlanamadı."}finally{socialBusy=false}}}
    var approve by remember{mutableStateOf<OwnerSendMode?>(null)};var confirmLogout by remember{mutableStateOf(false)}
    val active=if(chosen=="auto")models.firstOrNull{it.free&&it.ready}else models.firstOrNull{it.id==chosen&&it.ready}
    suspend fun refresh(){
        val status=api.configuration(session);val rows=status.getJSONArray("providers");val media=status.optJSONArray("creative");mediaReady=if(media==null)emptySet()else(0 until media.length()).map{media.getJSONObject(it)}.filter{it.optBoolean("ready")}.map{it.optString("id")}.toSet();val mapped=(0 until rows.length()).map{rows.getJSONObject(it)}.associateBy{it.optString("id")}
        models=ownerTitles.map { (id,label)->val r=mapped[id];OwnerModel(id,label,r?.optString("model").orEmpty(),r?.optBoolean("configured")==true,r?.optBoolean("free")==true) }
        if(chosen!="auto"&&models.none{it.id==chosen&&it.ready})chosen="auto"
    }
    LaunchedEffect(session.token){try{refresh()}catch(e:CancellationException){throw e}catch(_:Exception){error="Kişisel model bağlantısı doğrulanamadı. Yeniden giriş yap veya tekrar dene."}}
    fun send(mode:OwnerSendMode,paid:Boolean){
        val prompt=input.trim();if(prompt.isEmpty()||busy||taskId!=null)return
        val model=active
        if(mode==OwnerSendMode.CHAT&&model==null){error="Hazır ücretsiz model yok. Model seçerek devam et.";return}
        if(mode==OwnerSendMode.TASK&&models.none{it.id=="kimi"&&it.ready}){error="Kimi bağlantısı henüz hazır değil.";return}
        if(mode==OwnerSendMode.TASK&&!paid || mode==OwnerSendMode.CHAT&&model?.free!=true&&!paid){approve=mode;return}
        input="";busy=true;error=null;turns=turns+OwnerTurn("Sen",prompt)
        scope.launch{try{
            if(mode==OwnerSendMode.CHAT)turns=turns+OwnerTurn(model!!.title,api.chat(session,model.id,prompt,paid))
            else { taskId=api.startTask(session,prompt,paid);taskStatus="Kimi plan hazırlıyor";taskSteps=emptyList() }
        }catch(e:CancellationException){throw e}catch(_:Exception){error="İstek tamamlanamadı. Model bağlantısı, kota ve oturumu kontrol et.";input=prompt}finally{busy=false}}
    }
    LaunchedEffect(taskId){val id=taskId?:return@LaunchedEffect;repeat(180){
        try{val task=api.task(session,id);val status=task.optString("status");val arr=task.optJSONArray("steps");taskSteps=if(arr==null)emptyList()else (0 until arr.length()).map{arr.getJSONObject(it).let{r->OwnerTurn(ownerTitles[r.optString("provider")]?:"Uzman",r.optString("text"))}}
            taskStatus=when(status){"running"->"Uzmanlar çalışıyor";"completed"->"Tamamlandı";"cancelled"->"İptal edildi";"interrupted"->"Kesildi";else->"Tamamlanamadı"}
            if(status!="running"){turns=turns+taskSteps;task.optString("result").takeIf{it.isNotBlank()}?.let{turns=turns+OwnerTurn("Kimi · Sonuç",it)};taskId=null;return@LaunchedEffect}
        }catch(e:CancellationException){throw e}catch(_:Exception){error="Görev durumu alınamadı. Yeniden denenecek."};delay(2000)
    };error="Görev sürüyor; sunucu durumunu yenile."}
    LaunchedEffect(mediaJobId){val id=mediaJobId?:return@LaunchedEffect;val kind=mediaJobKind;repeat(60){try{val status=api.mediaJobStatus(session,kind,id);mediaJobStatus=status;if(status=="completed"){val f=withContext(Dispatchers.IO){File.createTempFile("apex-owner-job-",if(kind=="video")".mp4"else".flac",activity.cacheDir)};if(api.downloadMediaJob(session,kind,id,f)){jobFile?.delete();jobFile=f;mediaJobId=null;return@LaunchedEffect}else{f.delete();error="Üretim tamamlandı fakat dosya alınamadı.";mediaJobId=null;return@LaunchedEffect}};if(status in setOf("failed","stale")){error="Üretim tamamlanamadı.";mediaJobId=null;return@LaunchedEffect}}catch(e:CancellationException){throw e}catch(_:Exception){error="Üretim durumu alınamadı."};delay(5000)};error="Üretim henüz hazır değil; daha sonra kontrol et.";mediaJobId=null}
    DisposableEffect(session.token){onDispose{stopMedia();socialVideo?.delete();jobFile?.delete()}}
    suspend fun loadSocialVideo(id:String){val f=withContext(Dispatchers.IO){File.createTempFile("apex-social-preview-",".mp4",activity.cacheDir)};if(api.downloadSocialPreview(session,id,f)){socialVideo?.delete();socialVideo=f}else{f.delete();socialError="Önizleme dosyası hazır değil veya süresi doldu."}}
    if(socialOpen){
        SocialStudioScreen(status=socialStatus,busy=socialBusy,error=socialError,onBack={socialOpen=false;socialVideo?.delete();socialVideo=null},onRefresh={socialRequest{api.socialStatus(session)}},onConfigure={body->socialRequest{api.socialConfigure(session,body);api.socialStatus(session)}},onPreview={socialRequest{val result=api.socialPreview(session);val id=result.optString("id");if(id.isNotBlank())loadSocialVideo(id);api.socialStatus(session)}},onDownloadPreview={id->scope.launch{try{loadSocialVideo(id)}catch(_:Exception){socialError="Önizleme dosyası alınamadı."}}})
        socialVideo?.let{f->AlertDialog(onDismissRequest={f.delete();socialVideo=null},title={Text("Social Studio Test videosu")},text={Column{AndroidView(factory={ctx->VideoView(ctx).apply{setVideoPath(f.absolutePath);setOnPreparedListener{start()}}},modifier=Modifier.fillMaxWidth().height(260.dp));TextButton(onClick={saveVideo.launch("APEX-Social-Test.mp4")}){Text("Videoyu kaydet")}}},confirmButton={TextButton(onClick={f.delete();socialVideo=null}){Text("Kapat")}})}
        return
    }
    ModalNavigationDrawer(drawerState=drawer,scrimColor=Color.Black.copy(alpha=.55f),drawerContent={
        ModalDrawerSheet(drawerContainerColor=Color(0xff17191c),drawerShape=RoundedCornerShape(0.dp),modifier=Modifier.fillMaxWidth(.8f)){
            Column(Modifier.fillMaxHeight().statusBarsPadding().navigationBarsPadding().padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                Text("APEX",fontSize=28.sp,color=TextMain)
                TextButton(onClick={if(!busy&&taskId==null){turns=emptyList();input=""};scope.launch{drawer.close()}}){Icon(Icons.Default.Edit,null);Spacer(Modifier.width(8.dp));Text("Yeni sohbet")}
                TextButton(onClick={picker=true;scope.launch{drawer.close()}}){Icon(Icons.Default.Tune,null);Spacer(Modifier.width(8.dp));Text("Yapay zekâ sağlayıcıları")}
                TextButton(onClick={creative=true;scope.launch{drawer.close()}}){Icon(Icons.Default.Add,null);Spacer(Modifier.width(8.dp));Text("Üretim araçları")}
                TextButton(onClick={scope.launch{drawer.close();try{val jobs=api.mediaJobs(session);if(jobs.length()>0){val latest=jobs.getJSONObject(0);mediaJobKind=latest.getString("kind");mediaJobStatus="Yenileniyor";mediaJobId=latest.getString("id")}else error="Kayıtlı video veya dublaj işi yok."}catch(_:Exception){error="Üretim geçmişi alınamadı."}}}){Icon(Icons.Default.Refresh,null);Spacer(Modifier.width(8.dp));Text("Son medya işini aç")}
                TextButton(onClick={socialOpen=true;scope.launch{drawer.close()};socialRequest{api.socialStatus(session)}}){Icon(Icons.Default.Share,null);Spacer(Modifier.width(8.dp));Text("Social Studio")}
                Spacer(Modifier.weight(1f));Text("Kişisel APEX Test",color=TextMuted);TextButton(onClick={confirmLogout=true}){Text("Çıkış yap")}
            }
        }
    }){
        Column(Modifier.fillMaxSize().background(Color(0xff0b0d10)).statusBarsPadding().navigationBarsPadding()){
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick={scope.launch{drawer.open()}}){Icon(Icons.Default.Menu,"Menü",tint=TextMain)}
                Row(Modifier.clickable{picker=true}.weight(1f),verticalAlignment=Alignment.CenterVertically){Text("APEX",color=TextMain,fontSize=19.sp);Text("  "+(if(chosen=="auto")"Otomatik"else active?.title?:"Model seç"),color=TextMuted,fontSize=16.sp);Icon(Icons.Default.KeyboardArrowDown,"Model seç",tint=TextMuted)}
                IconButton(onClick={creative=true}){Icon(Icons.Default.Add,"Üretim araçları",tint=TextMain)}
            }
            if(turns.isEmpty()&&taskId==null&&mediaJobId==null)Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){Text("Nasıl yardımcı olabilirim?",fontSize=22.sp,color=TextMain)}
            else LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                items(turns+taskSteps){turn->Column{Text(turn.label,color=TextMuted,fontSize=12.sp);Text(turn.text,color=TextMain,fontSize=15.sp)}}
                if(mediaJobId!=null)item{Text("Medya üretimi: $mediaJobStatus",color=TextMuted)}
                if(taskId!=null)item{Row(verticalAlignment=Alignment.CenterVertically){CircularProgressIndicator(Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text(taskStatus);TextButton(onClick={val id=taskId?:return@TextButton;scope.launch{runCatching{api.cancelTask(session,id)};taskStatus="İptal istendi"}}){Text("Durdur")}}}
            }
            error?.let{Text(it,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(horizontal=16.dp))}
            Row(Modifier.fillMaxWidth().padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                OutlinedTextField(input,{input=it.take(4000)},modifier=Modifier.weight(1f),enabled=!busy&&taskId==null,placeholder={Text("Emret...")},shape=RoundedCornerShape(22.dp),maxLines=5)
                IconButton(onClick={send(OwnerSendMode.CHAT,false)},enabled=input.isNotBlank()&&!busy&&taskId==null){Icon(Icons.Default.ArrowUpward,"Gönder",tint=TextMain)}
            }
            TextButton(onClick={send(OwnerSendMode.TASK,false)},enabled=input.isNotBlank()&&!busy&&taskId==null,modifier=Modifier.align(Alignment.CenterHorizontally)){Text("Kimi ile görev yürüt")}
        }
    }
    if(picker)AlertDialog(onDismissRequest={picker=false},title={Text("Model seç")},text={Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
        TextButton(onClick={chosen="auto";picker=false}){Text("Otomatik · yalnız ücretsiz hazır model")}
        ownerTitles.forEach{(id,title)->val model=models.firstOrNull{it.id==id};Row(Modifier.fillMaxWidth().clickable(enabled=model?.ready==true){chosen=id;picker=false}.padding(8.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(title);Text(if(model?.ready==true)model.model+(if(model.free)" · ücretsiz"else " · ücretli olabilir")else "Bağlantı gerekli",color=TextMuted,fontSize=11.sp)};if(chosen==id)Icon(Icons.Default.Check,"Seçili")}}
        TextButton(onClick={scope.launch{runCatching{refresh()}.onFailure{error="Modeller alınamadı."}}}){Text("Yenile")}
    }},confirmButton={TextButton(onClick={picker=false}){Text("Kapat")}})
    if(creative)AlertDialog(onDismissRequest={creative=false},title={Text("Üretim araçları")},text={Column{
        TextButton(onClick={input="Bir şiir yaz: ";creative=false}){Text("Şiir yaz")}
        TextButton(onClick={input="Bir şarkı sözü yaz: ";creative=false}){Text("Şarkı sözü")}
        linkedMapOf("image" to "Görsel oluştur","speech" to "Seslendir (AI ses)","music" to "Şarkı oluştur (30 sn)","video" to "Video oluştur","dubbing" to "Dublaj").forEach{(id,label)->
            if(id in mediaReady)TextButton(onClick={creative=false;if(id=="dubbing")chooseDub.launch(arrayOf("audio/*","video/mp4"))else{mediaKind=id;mediaPrompt=""}}){Text(label)}else Text("$label · Test bağlantısı gerekli",color=TextMuted,modifier=Modifier.padding(vertical=7.dp))
        }
    }},confirmButton={TextButton(onClick={creative=false}){Text("Kapat")}})
    mediaKind?.let{kind->AlertDialog(onDismissRequest={if(!busy)mediaKind=null},title={Text(when(kind){"image"->"Görsel oluştur";"speech"->"AI seslendir";"video"->"Video oluştur (15 sn)";else->"Şarkı oluştur (30 sn)"})},text={Column{OutlinedTextField(mediaPrompt,{mediaPrompt=it.take(if(kind=="speech")1000 else 1500)},label={Text("İstek")},maxLines=6);Text("Bu tek üretim sağlayıcı hesabında ücret oluşturabilir. Onaylarsan içerik ilgili sağlayıcıya gönderilir.",color=TextMuted)}} ,confirmButton={TextButton(enabled=mediaPrompt.isNotBlank()&&!busy,onClick={val prompt=mediaPrompt;mediaKind=null;busy=true;error=null;stopMedia();mediaResult=null;scope.launch{try{if(kind=="video"){mediaJobKind="video";mediaJobStatus="Sırada";mediaJobId=api.startVideo(session,prompt)}else mediaResult=api.media(session,kind,prompt,true)}catch(e:CancellationException){throw e}catch(_:Exception){error="Medya oluşturulamadı. Sağlayıcı bağlantısını ve kotayı kontrol et."}finally{busy=false}}}){Text("Onayla ve oluştur")}},dismissButton={TextButton(onClick={mediaKind=null}){Text("Vazgeç")}})}
    if(showDubConsent)AlertDialog(onDismissRequest={showDubConsent=false;dubUri=null},title={Text("Türkçe dublaj")},text={Text("En fazla 60 saniyelik, 8 MB ses veya MP4. İçeriği yükleme hakkın ve konuşanların ses kullanımına izni olmalıdır. Dublaj sağlayıcısı ücret alabilir. Bu tek dosyayı gönderip Türkçe ses üretimini onaylıyor musun?")},confirmButton={TextButton(onClick={val uri=dubUri;showDubConsent=false;dubUri=null;if(uri!=null){busy=true;error=null;scope.launch{try{val mime=activity.contentResolver.getType(uri)?:"";val bytes=withContext(Dispatchers.IO){activity.contentResolver.openInputStream(uri)?.use{src->val out=java.io.ByteArrayOutputStream();val chunk=ByteArray(32768);var total=0;while(true){val n=src.read(chunk);if(n<0)break;total+=n;require(total<=8*1024*1024);out.write(chunk,0,n)};out.toByteArray()}?:throw java.io.IOException("Dosya açılamadı")};mediaJobKind="dubbing";mediaJobStatus="Sırada";mediaJobId=api.startDubbing(session,bytes,mime)}catch(e:CancellationException){throw e}catch(_:Exception){error="Dublaj başlatılamadı. Dosya boyutu, süre ve sağlayıcıyı kontrol et."}finally{busy=false}}}}){Text("Onayla ve dublajla")}},dismissButton={TextButton(onClick={showDubConsent=false;dubUri=null}){Text("Vazgeç")}})
    jobFile?.let{f->AlertDialog(onDismissRequest={stopMedia();f.delete();jobFile=null},title={Text(if(mediaJobKind=="video")"Üretilen video"else"Türkçe dublaj sesi")},text={Column{
        if(mediaJobKind=="video")AndroidView(factory={ctx->VideoView(ctx).apply{setVideoPath(f.absolutePath);setOnPreparedListener{start()}}},modifier=Modifier.fillMaxWidth().height(260.dp))else{Text("AI ile üretilen Türkçe ses.");TextButton(onClick={stopMedia();runCatching{mediaPlayer=MediaPlayer().apply{setDataSource(f.absolutePath);prepare();start()}}.onFailure{error="Ses oynatılamadı."}}){Text("Oynat")};TextButton(onClick={stopMedia()}){Text("Durdur")}}
        TextButton(onClick={if(mediaJobKind=="video")saveJobVideo.launch("APEX-Test-video.mp4")else saveDubAudio.launch("APEX-Test-dublaj.flac")}){Text("Dosyayı kaydet")}
    }},confirmButton={TextButton(onClick={stopMedia();f.delete();jobFile=null}){Text("Kapat")}})}
    mediaResult?.let{result->AlertDialog(onDismissRequest={stopMedia();mediaResult=null},title={Text("Üretilen içerik")},text={Column{
        if(result.mime=="image/jpeg"){
            val bitmap=remember(result){runCatching{val options=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(result.bytes,0,result.bytes.size,options);require(options.outWidth in 1..2048&&options.outHeight in 1..2048);BitmapFactory.decodeByteArray(result.bytes,0,result.bytes.size)}.getOrNull()}
            if(bitmap!=null)Image(bitmap.asImageBitmap(),"Üretilen görsel",modifier=Modifier.fillMaxWidth())else Text("Görsel önizlemesi açılamadı.")
        }else{Text("Yapay zekâ tarafından üretilen ses.");TextButton(onClick={stopMedia();runCatching{val f=File.createTempFile("apex-owner-audio-",".mp3",activity.cacheDir);f.writeBytes(result.bytes);mediaFile=f;mediaPlayer=MediaPlayer().apply{setDataSource(f.absolutePath);prepare();start()}}.onFailure{stopMedia();error="Ses oynatılamadı."}}){Text("Oynat")};TextButton(onClick={stopMedia()}){Text("Durdur")}}
        TextButton(onClick={if(result.mime=="image/jpeg")saveImage.launch("APEX-Test.jpg")else saveAudio.launch("APEX-Test.mp3")}){Text("Dosyayı kaydet")}
    }},confirmButton={TextButton(onClick={stopMedia();mediaResult=null}){Text("Kapat")}})}
    approve?.let{mode->AlertDialog(onDismissRequest={approve=null},title={Text("Ücretli model kullanımı")},text={Text(if(mode==OwnerSendMode.TASK)"Kimi plan oluşturacak, en fazla dört uzman modele görev verecek ve sonucu birleştirecek. Sağlayıcı hesabında ücret oluşabilir. Bu tek görev için izin veriyor musun?"else "Seçilen model hesabında ücret oluşabilir. Yalnız bu isteği onaylıyor musun?")},confirmButton={TextButton(onClick={approve=null;send(mode,true)}){Text("Onayla")}},dismissButton={TextButton(onClick={approve=null}){Text("Vazgeç")}})}
    if(confirmLogout)AlertDialog(onDismissRequest={confirmLogout=false},title={Text("Çıkış yap?")},text={Text("Bu cihazdaki sohbet görünümü ve oturum temizlenir. Sunucuya bağlı model ayarların korunur.")},confirmButton={TextButton(onClick={confirmLogout=false;onLogout()}){Text("Çıkış yap")}},dismissButton={TextButton(onClick={confirmLogout=false}){Text("Vazgeç")}})
}
