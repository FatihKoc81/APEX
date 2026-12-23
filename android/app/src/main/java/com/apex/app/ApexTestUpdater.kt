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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
private const val MAX_APK_BYTES=180L*1024*1024
private const val MAX_RELEASE_BYTES=8*1024*1024
private const val REPO_RELEASES="https://api.github.com/repos/FatihKoc81/APEX/releases"
internal fun apexTestTagVersion(tag:String):Int?=Regex("^apex-test-([1-9][0-9]{0,8})$").matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()
internal fun apexTestAssetUrl(version:Int):String="https://github.com/FatihKoc81/APEX/releases/download/apex-test-$version/APEX-Test.apk"
internal fun apexTestAssetHostAllowed(url:URI,firstUrl:String):Boolean{if(url.scheme!="https"||(url.port!=-1&&url.port!=443)||url.rawUserInfo!=null||url.fragment!=null)return false;return when(url.host?.lowercase(Locale.ROOT)){"github.com"->url.toString()==firstUrl;"release-assets.githubusercontent.com","objects.githubusercontent.com","github-releases.githubusercontent.com"->true;else->false}}
private data class ApexTestRelease(val version:Int,val size:Long,val digest:String,val url:String)
private fun connect(uri:URI,json:Boolean=false):HttpURLConnection=(uri.toURL().openConnection()as HttpURLConnection).apply{requestMethod="GET";instanceFollowRedirects=false;connectTimeout=15000;readTimeout=30000;setRequestProperty("User-Agent","APEX-Test-Updater");setRequestProperty("Accept",if(json)"application/vnd.github+json"else"application/octet-stream");if(json)setRequestProperty("X-GitHub-Api-Version","2022-11-28")}
private suspend fun releasesPage(page:Int):JSONArray=withContext(Dispatchers.IO){val c=connect(URI("$REPO_RELEASES?per_page=100&page=$page"),true);try{check(c.responseCode==200){"Sürüm listesi alınamadı (HTTP ${c.responseCode})."};val length=c.contentLengthLong;check(length<0||length<=MAX_RELEASE_BYTES){"Sürüm listesi çok büyük."};val out=ByteArrayOutputStream();c.inputStream.use{input->val buffer=ByteArray(16384);while(true){coroutineContext.ensureActive();val count=input.read(buffer);if(count<0)break;check(out.size()+count<=MAX_RELEASE_BYTES){"Sürüm listesi sınırı aşıldı."};out.write(buffer,0,count)}};JSONArray(out.toString("UTF-8"))}finally{c.disconnect()}}
private suspend fun newestApexTestRelease(current:Int):ApexTestRelease?{
 var newest:Pair<Int,JSONObject>?=null;for(page in 1..5){val rows=releasesPage(page);for(i in 0 until rows.length()){val r=rows.optJSONObject(i)?:continue;if(!r.has("prerelease")||!r.optBoolean("prerelease")||r.optBoolean("draft",true))continue;val n=apexTestTagVersion(r.optString("tag_name"))?:continue;if(n>current&&n>(newest?.first?:current))newest=n to r};if(rows.length()<100)break;check(page<5){"Sürüm listesi sınırı aşıldı; güncelleme durduruldu."}}
 val(version,release)=newest?:return null;val assets=release.optJSONArray("assets")?:error("Test APK bulunamadı.");val candidates=(0 until assets.length()).mapNotNull{assets.optJSONObject(it)}.filter{it.optString("name")=="APEX-Test.apk"};check(candidates.size==1){"Tek bir doğrulanabilir Test APK bulunamadı."};val asset=candidates.single();val url=apexTestAssetUrl(version);val size=asset.optLong("size",-1);check(asset.optString("state")=="uploaded"&&asset.optString("browser_download_url")==url&&size in 1L..MAX_APK_BYTES){"Test APK bilgisi geçersiz."};val digest=asset.optString("digest").lowercase(Locale.ROOT);check(digest.matches(Regex("sha256:[a-f0-9]{64}"))){"Test APK sağlama değeri mevcut değil."};return ApexTestRelease(version,size,digest.substringAfter(':'),url)
}
@Suppress("DEPRECATION") private fun packageSigner(info:PackageInfo):String?{val signatures=if(Build.VERSION.SDK_INT>=28)info.signingInfo?.apkContentsSigners else info.signatures;val bytes=signatures?.singleOrNull()?.toByteArray()?:return null;return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}}
@Suppress("DEPRECATION") private fun validateInstalledTest(activity:ComponentActivity):Int{check(activity.packageName==APEX_TEST_PACKAGE){"Bu güncelleme yalnız APEX Test içindir."};val pm=activity.packageManager;val flag=if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES;val info=pm.getPackageInfo(activity.packageName,flag);val version=if(Build.VERSION.SDK_INT>=28)info.longVersionCode else info.versionCode.toLong();check(info.packageName==APEX_TEST_PACKAGE&&packageSigner(info)==APEX_TEST_CERT_SHA256&&version==BuildConfig.VERSION_CODE.toLong()){"Kurulu Test paketi veya imzası doğrulanamadı."};return BuildConfig.VERSION_CODE}
@Suppress("DEPRECATION") private fun validateDownloadedTest(activity:ComponentActivity,file:File,version:Int){val flag=if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES;val info=activity.packageManager.getPackageArchiveInfo(file.absolutePath,flag)?:error("APK okunamadı.");val foundVersion=if(Build.VERSION.SDK_INT>=28)info.longVersionCode else info.versionCode.toLong();check(info.packageName==APEX_TEST_PACKAGE&&foundVersion==version.toLong()&&foundVersion>BuildConfig.VERSION_CODE&&packageSigner(info)==APEX_TEST_CERT_SHA256){"APK paket adı, sürümü veya imzası doğrulanamadı."}}
private suspend fun downloadTest(activity:ComponentActivity,release:ApexTestRelease,progress:suspend(Float)->Unit):File=withContext(Dispatchers.IO){
 val dir=File(activity.filesDir,"apex-files/test-update");check(dir.mkdirs()||dir.isDirectory);val part=File(dir,"APEX-Test.apk.part");val apk=File(dir,"APEX-Test.apk");part.delete();apk.delete();var uri=URI(release.url);var connection:HttpURLConnection?=null;val deadline=System.nanoTime()+4L*60*1_000_000_000
 try{var redirects=0;while(true){coroutineContext.ensureActive();check(apexTestAssetHostAllowed(uri,release.url)){"APK adresi doğrulanamadı."};val c=connect(uri);connection=c;val code=c.responseCode;if(code==200)break;check(code in listOf(301,302,303,307,308)&&redirects++<5){"APK indirilemedi (HTTP $code)."};val location=c.getHeaderField("Location")?:error("APK yönlendirmesi eksik.");uri=uri.resolve(location);c.disconnect();connection=null};val c=checkNotNull(connection);val length=c.contentLengthLong;check(length<0||length==release.size){"APK boyutu uyuşmuyor."};val digest=MessageDigest.getInstance("SHA-256");var total=0L;var last=0L
 c.inputStream.use{input->part.outputStream().use{output->val buffer=ByteArray(64*1024);while(true){coroutineContext.ensureActive();check(System.nanoTime()<=deadline){"APK indirme süresi aşıldı."};val count=input.read(buffer);if(count<0)break;total+=count;check(total<=release.size&&total<=MAX_APK_BYTES){"APK boyut sınırı aşıldı."};output.write(buffer,0,count);digest.update(buffer,0,count);if(total-last>=512*1024){last=total;withContext(Dispatchers.Main){progress(total.toFloat()/release.size.toFloat())}}}}}
 check(total==release.size&&digest.digest().joinToString(""){"%02x".format(it)}==release.digest){"APK bütünlük kontrolü başarısız."};check(part.renameTo(apk)){"APK kaydedilemedi."};try{validateDownloadedTest(activity,apk,release.version)}catch(e:Exception){apk.delete();throw e};withContext(Dispatchers.Main){progress(1f)};apk
 }finally{connection?.disconnect();part.delete()}
}
@Composable internal fun ApexTestUpdaterDialog(activity:ComponentActivity,onDismiss:()->Unit){
 var status by remember{mutableStateOf("Test sürümü denetleniyor…")};var progress by remember{mutableStateOf<Float?>(null)};var ready by remember{mutableStateOf<File?>(null)}
 fun install(file:File){runCatching{check(activity.packageName==APEX_TEST_PACKAGE&&file.isFile);val uri=FileProvider.getUriForFile(activity,"${activity.packageName}.paylas",file);activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));status="APK doğrulandı. Android kurulum ekranında Güncelle'ye dokun."}.onFailure{status="Android kurulum ekranı açılamadı."}}
 val permission=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){if(activity.packageManager.canRequestPackageInstalls())ready?.let(::install)else status="Kurulum izni verilmedi. APK indirildi; istersen yeniden izin ver."}
 LaunchedEffect(Unit){try{val current=withContext(Dispatchers.IO){validateInstalledTest(activity)};val release=newestApexTestRelease(current);if(release==null){status="APEX Test güncel (sürüm $current).";return@LaunchedEffect};status="APEX Test ${release.version} indiriliyor…";progress=0f;val file=downloadTest(activity,release){progress=it};ready=file;progress=null;if(activity.packageManager.canRequestPackageInstalls())install(file)else status="APK imzası doğrulandı. Android'de bu kaynaktan güncelleme kurulumuna izin ver."}catch(e:CancellationException){throw e}catch(e:Exception){progress=null;status=if(e is IllegalStateException&&e.message?.contains("://")!=true)e.message?.take(150)?:"Test güncellemesi tamamlanamadı."else"Test güncellemesi tamamlanamadı. Bağlantını kontrol edip yeniden dene."}}
 AlertDialog(onDismissRequest=onDismiss,title={Text("APEX Test güncellemeleri")},text={Column{Text(status);progress?.let{value->LinearProgressIndicator(progress={value.coerceIn(0f,1f)});Text("%${(value*100).toInt()}")}}},confirmButton={ready?.let{file->TextButton(onClick={if(activity.packageManager.canRequestPackageInstalls())install(file)else runCatching{permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:${activity.packageName}")))}.onFailure{status="Kurulum izin ekranı açılamadı."}}){Text(if(activity.packageManager.canRequestPackageInstalls())"Kurulumu aç"else"Kuruluma izin ver")}}},dismissButton={TextButton(onClick=onDismiss){Text(if(progress!=null)"İptal"else"Kapat")}})
}
