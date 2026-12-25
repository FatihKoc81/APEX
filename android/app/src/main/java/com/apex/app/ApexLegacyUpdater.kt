package com.apex.app
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext
private const val MAX_APK_BYTES=200L*1024*1024
private const val MAX_RELEASE_BYTES=8*1024*1024
private const val APEX_LEGACY_PACKAGE="com.nexora.mobile"
private const val REPO_RELEASES="https://api.github.com/repos/FatihKoc81/APEX/releases"
internal fun apexLegacyTagVersion(tag:String):Int?=Regex("^apex-v([1-9][0-9]{0,7})$").matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()?.plus(200)
internal fun apexLegacyAssetUrl(version:Int):String="https://github.com/FatihKoc81/APEX/releases/download/apex-v${version-200}/app-debug.apk"
internal fun apexLegacyAssetHostAllowed(url:URI,firstUrl:String):Boolean{if(url.scheme!="https"||(url.port!=-1&&url.port!=443)||url.rawUserInfo!=null||url.fragment!=null)return false;return when(url.host?.lowercase(Locale.ROOT)){"github.com"->url.toString()==firstUrl;"release-assets.githubusercontent.com","objects.githubusercontent.com","github-releases.githubusercontent.com"->true;else->false}}
private data class ApexLegacyRelease(val version:Int,val size:Long,val digest:String,val url:String)
private fun connect(uri:URI,json:Boolean=false):HttpURLConnection=(uri.toURL().openConnection()as HttpURLConnection).apply{requestMethod="GET";instanceFollowRedirects=false;connectTimeout=15000;readTimeout=30000;setRequestProperty("User-Agent","APEX-Legacy-Updater");setRequestProperty("Accept",if(json)"application/vnd.github+json"else"application/octet-stream");if(json)setRequestProperty("X-GitHub-Api-Version","2022-11-28")}
private suspend fun releasesPage(page:Int):JSONArray=withContext(Dispatchers.IO){val c=connect(URI("$REPO_RELEASES?per_page=100&page=$page"),true);try{check(c.responseCode==200){"Sürüm listesi alınamadı (HTTP ${c.responseCode})."};val length=c.contentLengthLong;check(length<0||length<=MAX_RELEASE_BYTES){"Sürüm listesi çok büyük."};val out=ByteArrayOutputStream();c.inputStream.use{input->val buffer=ByteArray(16384);while(true){coroutineContext.ensureActive();val count=input.read(buffer);if(count<0)break;check(out.size()+count<=MAX_RELEASE_BYTES){"Sürüm listesi sınırı aşıldı."};out.write(buffer,0,count)}};JSONArray(out.toString("UTF-8"))}finally{c.disconnect()}}
private suspend fun newestApexLegacyRelease(current:Int):ApexLegacyRelease?{
 var newest:Pair<Int,JSONObject>?=null;for(page in 1..5){val rows=releasesPage(page);for(i in 0 until rows.length()){val r=rows.optJSONObject(i)?:continue;if(r.optBoolean("prerelease",true)||r.optBoolean("draft",true))continue;val n=apexLegacyTagVersion(r.optString("tag_name"))?:continue;if(n>current&&n>(newest?.first?:current))newest=n to r};if(rows.length()<100)break;check(page<5){"Sürüm listesi sınırı aşıldı; güncelleme durduruldu."}}
 val(version,release)=newest?:return null;val assets=release.optJSONArray("assets")?:error("APEX APK bulunamadı.");val candidates=(0 until assets.length()).mapNotNull{assets.optJSONObject(it)}.filter{it.optString("name")=="app-debug.apk"};check(candidates.size==1){"Tek bir doğrulanabilir APEX APK bulunamadı."};val asset=candidates.single();val url=apexLegacyAssetUrl(version);val size=asset.optLong("size",-1);check(asset.optString("state")=="uploaded"&&asset.optString("browser_download_url")==url&&size in 1L..MAX_APK_BYTES){"APEX APK bilgisi geçersiz."};val digest=asset.optString("digest").lowercase(Locale.ROOT);check(digest.matches(Regex("sha256:[a-f0-9]{64}"))){"APEX APK sağlama değeri mevcut değil."};return ApexLegacyRelease(version,size,digest.substringAfter(':'),url)
}
@Suppress("DEPRECATION") private fun packageSigner(info:PackageInfo):String?{val signatures=if(Build.VERSION.SDK_INT>=28)info.signingInfo?.apkContentsSigners else info.signatures;val bytes=signatures?.singleOrNull()?.toByteArray()?:return null;return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}}
private data class LegacyInstalled(val version:Int,val signer:String)
@Suppress("DEPRECATION") private fun validateInstalledLegacy(activity:ComponentActivity):LegacyInstalled{
    check(activity.packageName==APEX_LEGACY_PACKAGE){"Bu güncelleme yalnız eski APEX APK kanalı içindir."}
    val pm=activity.packageManager
    val installer=if(Build.VERSION.SDK_INT>=30)pm.getInstallSourceInfo(activity.packageName).installingPackageName else pm.getInstallerPackageName(activity.packageName)
    check(installer!="com.android.vending"){"Bu uygulamayı Google Play üzerinden güncelle."}
    val flag=if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val info=pm.getPackageInfo(activity.packageName,flag)
    val version=if(Build.VERSION.SDK_INT>=28)info.longVersionCode else info.versionCode.toLong()
    check(info.packageName==APEX_LEGACY_PACKAGE && version==BuildConfig.VERSION_CODE.toLong()){"Kurulu paket veya sürüm doğrulanamadı."}
    return LegacyInstalled(BuildConfig.VERSION_CODE,packageSigner(info)?:error("Kurulu imza doğrulanamadı."))
}
@Suppress("DEPRECATION") private fun validateDownloadedLegacy(activity:ComponentActivity,file:File,version:Int,installedSigner:String){
    val flag=if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val info=activity.packageManager.getPackageArchiveInfo(file.absolutePath,flag)?:error("APK okunamadı.")
    val foundVersion=if(Build.VERSION.SDK_INT>=28)info.longVersionCode else info.versionCode.toLong()
    check(info.packageName==APEX_LEGACY_PACKAGE && foundVersion==version.toLong() && foundVersion>BuildConfig.VERSION_CODE && packageSigner(info)==installedSigner){"APK paket adı, sürümü veya imzası doğrulanamadı."}
}
private suspend fun downloadLegacy(activity:ComponentActivity,release:ApexLegacyRelease,installedSigner:String,progress:suspend(Float)->Unit):File=withContext(Dispatchers.IO){
 val dir=File(activity.filesDir,"apex-files/legacy-update");check(dir.mkdirs()||dir.isDirectory);val part=File(dir,"APEX.apk.part");val apk=File(dir,"APEX.apk");part.delete();apk.delete();var uri=URI(release.url);var connection:HttpURLConnection?=null;val deadline=System.nanoTime()+4L*60*1_000_000_000
 try{var redirects=0;while(true){coroutineContext.ensureActive();check(apexLegacyAssetHostAllowed(uri,release.url)){"APK adresi doğrulanamadı."};val c=connect(uri);connection=c;val code=c.responseCode;if(code==200)break;check(code in listOf(301,302,303,307,308)&&redirects++<5){"APK indirilemedi (HTTP $code)."};val location=c.getHeaderField("Location")?:error("APK yönlendirmesi eksik.");uri=uri.resolve(location);c.disconnect();connection=null};val c=checkNotNull(connection);val length=c.contentLengthLong;check(length<0||length==release.size){"APK boyutu uyuşmuyor."};val digest=MessageDigest.getInstance("SHA-256");var total=0L;var last=0L
 c.inputStream.use{input->part.outputStream().use{output->val buffer=ByteArray(64*1024);while(true){coroutineContext.ensureActive();check(System.nanoTime()<=deadline){"APK indirme süresi aşıldı."};val count=input.read(buffer);if(count<0)break;total+=count;check(total<=release.size&&total<=MAX_APK_BYTES){"APK boyut sınırı aşıldı."};output.write(buffer,0,count);digest.update(buffer,0,count);if(total-last>=512*1024){last=total;withContext(Dispatchers.Main){progress(total.toFloat()/release.size.toFloat())}}}}}
 check(total==release.size&&digest.digest().joinToString(""){"%02x".format(it)}==release.digest){"APK bütünlük kontrolü başarısız."};check(part.renameTo(apk)){"APK kaydedilemedi."};try{validateDownloadedLegacy(activity,apk,release.version,installedSigner)}catch(e:Exception){apk.delete();throw e};withContext(Dispatchers.Main){progress(1f)};apk
 }finally{connection?.disconnect();part.delete()}
}
internal enum class ApexUpdateInstallAction { NONE, INSTALL, REQUEST_PERMISSION }
internal fun apexUpdateInstallAction(verified:Boolean, hasPermission:Boolean):ApexUpdateInstallAction =
    if(!verified) ApexUpdateInstallAction.NONE else if(hasPermission) ApexUpdateInstallAction.INSTALL else ApexUpdateInstallAction.REQUEST_PERMISSION

@Composable internal fun ApexLegacyUpdaterDialog(activity:ComponentActivity,onDismiss:()->Unit){
    var status by remember { mutableStateOf("Sürüm denetleniyor…") }
    var progress by remember { mutableStateOf<Float?>(null) }
    var ready by remember { mutableStateOf<File?>(null) }
    var checking by remember { mutableStateOf(true) }
    var retry by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    fun install(file:File){
        runCatching {
            check(activity.packageName==APEX_LEGACY_PACKAGE && file.isFile)
            check(activity.packageManager.canRequestPackageInstalls())
            val uri=FileProvider.getUriForFile(activity,"${activity.packageName}.paylas",file)
            activity.startActivity(Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri,"application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            status="APK doğrulandı (%100). Android kurulum ekranında Güncelle'ye dokun."
        }.onFailure { status="Android kurulum ekranı açılamadı. KUR düğmesiyle tekrar dene." }
    }

    val permission=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){
        val file=ready
        if(file!=null && activity.packageManager.canRequestPackageInstalls()) install(file)
        else status="Kurulum izni verilmedi. İndirilen APK hazır; istersen yeniden izin ver."
    }
    fun continueInstall(){
        // A verified archive alone can reach Android's install confirmation. Never grant OS permission ourselves.
        when(apexUpdateInstallAction(ready?.isFile==true,activity.packageManager.canRequestPackageInstalls())){
            ApexUpdateInstallAction.INSTALL -> ready?.let(::install)
            ApexUpdateInstallAction.REQUEST_PERMISSION -> {
                status="APK doğrulandı (%100). Açılan Android ekranında bu kaynaktan kuruluma izin ver; geri dönünce kurulum açılır."
                runCatching { permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:${activity.packageName}"))) }
                    .onFailure { status="Kurulum izin ekranı açılamadı. KURULUMA İZİN VER ile yeniden dene." }
            }
            ApexUpdateInstallAction.NONE -> Unit
        }
    }
    LaunchedEffect(attempt){
        checking=true; retry=false; progress=null; ready=null
        status="Sürüm denetleniyor…"
        try {
            val current=withContext(Dispatchers.IO){validateInstalledLegacy(activity)}
            val release=newestApexLegacyRelease(current.version)
            if(release==null){status="APEX güncel (sürüm ${current.version}).";return@LaunchedEffect}
            status="APEX ${release.version} indiriliyor…"
            progress=0f
            val file=downloadLegacy(activity,release,current.signer){progress=it}
            // downloadLegacy verifies exact GitHub digest, package, newer version and same certificate as the installed legacy APK.
            ready=file
            progress=1f
            checking=false
            continueInstall()   // the original update button is all that is required
        } catch(e:CancellationException){throw e}
        catch(e:Exception){
            progress=null;retry=true
            status=if(e is IllegalStateException && e.message?.contains("://")!=true)
                e.message?.take(150)?:"Güncelleme tamamlanamadı."
            else "Güncelleme tamamlanamadı. Bağlantını kontrol edip yeniden dene."
        } finally { checking=false }
    }

    val navy=Color(0xFF0B1528);val border=Color(0xFF2F7BE5);val blue=Color(0xFF4EA0FF)
    val secondary=Color(0xFFC9D3E6)
    val label=when {
        checking && progress==null -> "DENETLENİYOR…"
        checking -> "İNDİRİLİYOR %${((progress?:0f)*100).toInt()}"
        ready!=null && activity.packageManager.canRequestPackageInstalls() -> "KUR"
        ready!=null -> "KURULUMA İZİN VER"
        retry -> "TEKRAR DENE"
        else -> "GÜNCEL"
    }
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Box(Modifier.fillMaxWidth().padding(horizontal=20.dp),contentAlignment=Alignment.Center){
            Surface(Modifier.widthIn(max=400.dp).fillMaxWidth(),shape=RoundedCornerShape(24.dp),
                color=navy,border=BorderStroke(2.dp,border)){
                Column(Modifier.padding(start=22.dp,end=22.dp,top=26.dp,bottom=22.dp),
                    verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Text("APEX GÜNCELLEMESİ",color=Color.White,fontWeight=FontWeight.Black,fontSize=21.sp)
                    Text(status,color=secondary,fontSize=16.sp,lineHeight=23.sp)
                    progress?.let { value->
                        LinearProgressIndicator(progress={value.coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth(),
                            color=blue,trackColor=Color(0xFF1B2A47))
                    }
                    OutlinedButton(onClick={if(ready!=null)continueInstall() else attempt++},
                        enabled=!checking&&(ready!=null||retry),
                        modifier=Modifier.fillMaxWidth().heightIn(min=54.dp),
                        shape=RoundedCornerShape(18.dp),border=BorderStroke(2.dp,border),
                        colors=ButtonDefaults.outlinedButtonColors(contentColor=blue,disabledContentColor=blue)){
                        Text(label,fontWeight=FontWeight.Bold,fontSize=16.sp)
                    }
                    OutlinedButton(onClick=onDismiss,modifier=Modifier.fillMaxWidth().heightIn(min=54.dp),
                        shape=RoundedCornerShape(18.dp),border=BorderStroke(2.dp,Color(0xFF4D5A70)),
                        colors=ButtonDefaults.outlinedButtonColors(contentColor=secondary)){
                        Text(if(checking)"İPTAL" else "ŞİMDİ DEĞİL",fontWeight=FontWeight.Bold,fontSize=16.sp)
                    }
                }
            }
        }
    }
}
