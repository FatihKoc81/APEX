package com.fk.playpresence

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ServerValue
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import kotlin.coroutines.resume

private const val PROJECT="fk-play-production-metrics"
// Play Integrity App Check reads the Cloud project number from gcmSenderId; without it the token request fails on every device.
private const val NUMBER="233685157996"
private const val APP="FkPlayPresence"
private const val CFG="fk-play-presence.json"
// Each app has its own true Play package binding in its compiled source/config; never QA package names.
private data class Config(val slug:String,val pkg:String,val url:String,val id:String,val key:String){
 companion object{
  fun read(c:Context,slug:String,pkg:String):Config?=runCatching{
   require(c.packageName==pkg && slug.matches(Regex("[a-z][a-z0-9-]{1,31}")))
   @Suppress("DEPRECATION")
   val installer=if(Build.VERSION.SDK_INT>=30)c.packageManager.getInstallSourceInfo(pkg).installingPackageName else c.packageManager.getInstallerPackageName(pkg)
   // This local distribution check is only a preliminary gate. Server-validated Play Integrity is required too.
   require(installer=="com.android.vending")
   val j=c.assets.open(CFG).bufferedReader().use{JSONObject(it.readText())}
   require(j.optBoolean("enabled",false)&&j.optString("namespace")=="play"&&j.optString("projectId")==PROJECT)
   require(j.optString("slug")==slug&&j.optString("packageName")==pkg)
   val url=j.getString("databaseUrl"); val id=j.getString("applicationId"); val key=j.getString("apiKey")
   require(url.matches(Regex("https://fk-play-production-metrics-default-rtdb(?:\\.[a-z0-9-]+\\.firebasedatabase\\.app|\\.firebaseio\\.com)")))
   require(id.matches(Regex("1:[0-9]+:android:[a-f0-9]+"))&&key.matches(Regex("AIza[A-Za-z0-9_-]{35}")))
   Config(slug,pkg,url,id,key)
  }.getOrNull()
 }
}
private class Prefs(private val p:SharedPreferences):PlayPresenceState{
 override var consent:Boolean get()=p.getBoolean("consent",true);set(v){check(p.edit().putBoolean("consent",v).commit())}
 override var deletePending:Boolean get()=p.getBoolean("deletePending",false);set(v){check(p.edit().putBoolean("deletePending",v).commit())}
 override var hadData:Boolean get()=p.getBoolean("hadData",false);set(v){check(p.edit().putBoolean("hadData",v).commit())}
 override var lastSeenCleared:Boolean get()=p.getBoolean("lastSeenCleared",false);set(v){check(p.edit().putBoolean("lastSeenCleared",v).commit())}
 override var recordsCleared:Boolean get()=p.getBoolean("recordsCleared",false);set(v){check(p.edit().putBoolean("recordsCleared",v).commit())}
 override var boundUid:String? get()=p.getString("boundUid",null);set(v){check(p.edit().putString("boundUid",v).commit())}
 override var lastAttemptMs:Long get()=p.getLong("lastAttemptMs",0);set(v){check(p.edit().putLong("lastAttemptMs",v).commit())}
 var resetIdentity:Boolean get()=p.getBoolean("resetIdentity",false);set(v){check(p.edit().putBoolean("resetIdentity",v).commit())}
 // Local-only diagnostics: which step of the last attempt failed. Never sent anywhere.
 var lastStatus:String get()=p.getString("lastStatus","")?:"";set(v){p.edit().putString("lastStatus",v).putLong("lastStatusMs",System.currentTimeMillis()).apply()}
 // Local-only: the error text Google returned for the failed step, so the owner can read it on the phone.
 var lastDetail:String get()=p.getString("lastDetail","")?:"";set(v){p.edit().putString("lastDetail",v.take(200)).apply()}
 val lastStatusMs:Long get()=p.getLong("lastStatusMs",0)
 var offered:Boolean get()=p.getBoolean("offered",false);set(v){p.edit().putBoolean("offered",v).apply()}
 fun revoke(){check(p.edit().putBoolean("consent",false).putBoolean("deletePending",true).commit())}
}
private suspend fun Task<*>.ok(ms:Long=12_000):Boolean=withTimeoutOrNull(ms){
 suspendCancellableCoroutine<Boolean>{c->addOnCompleteListener{t->if(c.isActive)c.resume(t.isSuccessful)}}
}?:false
private class PlayTransport(private val ctx:Context,private val cfg:Config,private val prefs:Prefs,private val allowed:()->Boolean):PlayPresenceTransport{
 private var app:FirebaseApp?=null
 private var checkProvider:FirebaseAppCheck?=null
 private var auth:FirebaseAuth?=null
 private var db:FirebaseDatabase?=null
 private var creating:Task<*>?=null
 var stage:String="start"
 var detail:String=""
 private fun why(t:Task<*>):String=t.exception?.let{(it.javaClass.simpleName+": "+(it.message?:"")).replace(Regex("\\s+")," ").take(200)}?:(if(t.isComplete)"" else "zaman aşımı")
 override val uid:String? get()=auth?.currentUser?.takeIf{it.isAnonymous}?.uid
 private fun ref(kind:String):DatabaseReference? {
  val u=uid?.takeIf{it.matches(Regex("[A-Za-z0-9_-]{1,128}"))}?:return null
  return db?.getReference(if(kind=="installApp")"v1/play/installApp/$u" else "v1/play/lastSeen/${cfg.slug}/$u")
 }
 override suspend fun open(allowNewUser:Boolean):Boolean{
  stage="start";detail=""
  if(!allowed())return false
  if(app==null){
   val options=FirebaseOptions.Builder().setApplicationId(cfg.id).setApiKey(cfg.key).setProjectId(PROJECT).setGcmSenderId(NUMBER).setDatabaseUrl(cfg.url).build()
   val named=FirebaseApp.getApps(ctx).firstOrNull{it.name==APP}?:FirebaseApp.initializeApp(ctx,options,APP)
   if(named.options.projectId!=PROJECT||named.options.databaseUrl!=cfg.url||named.options.applicationId!=cfg.id||named.options.apiKey!=cfg.key)return false
   named.setDataCollectionDefaultEnabled(false)
   val provider=FirebaseAppCheck.getInstance(named)
   provider.installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
   provider.setTokenAutoRefreshEnabled(false) // fetch only in foreground measurement/deletion attempts
   checkProvider=provider;app=named
  }
  // Fail closed: no Auth sign-in or database operation without an attestation succeeded in this attempt.
  stage="integrity"
  val token=checkProvider?.getAppCheckToken(false)?:return false
  if(!token.ok(20_000)||token.result?.token.isNullOrBlank()||!allowed()){detail=why(token);return false}
  stage="auth"
  if(auth==null)auth=FirebaseAuth.getInstance(app!!)
  val a=auth!!
  if(prefs.resetIdentity){a.signOut();prefs.resetIdentity=false}
  if(a.currentUser?.isAnonymous==false)return false
  if(a.currentUser==null && allowNewUser && prefs.consent && !prefs.deletePending && allowed()){
   val t=creating?:a.signInAnonymously().also{creating=it}
   if(!t.ok(20_000)){detail=why(t);return false}
   creating=null
  }
  if(creating?.isComplete==false && !allowNewUser)return false
  if(creating?.isComplete==true)creating=null
  if(!allowed())return false
  if(uid==null)return !allowNewUser
  stage="write"
  if(db==null){val d=FirebaseDatabase.getInstance(app!!,cfg.url);d.setPersistenceEnabled(false);d.goOffline();db=d}
  db?.goOnline()
  return true
 }
 override suspend fun claim()=allowed()&&(ref("installApp")?.setValue(cfg.slug)?.ok()?:false)
 override suspend fun writeLastSeen()=allowed()&&(ref("lastSeen")?.setValue(ServerValue.TIMESTAMP)?.ok()?:false)
 override suspend fun deleteLastSeen()=allowed()&&(ref("lastSeen")?.removeValue()?.ok()?:false)
 override suspend fun deleteClaim()=allowed()&&(ref("installApp")?.removeValue()?.ok()?:false)
 override suspend fun deleteIdentity():Boolean {
  val a=auth?:return false
  val u=a.currentUser?:return true
  if(!u.isAnonymous||!allowed())return false
  val ok=u.delete().ok(20_000)
  if(ok)a.signOut()
  return ok
 }
 override fun stopImmediately(){db?.purgeOutstandingWrites();db?.goOffline()}
}
object FkPlayPresence {
 private var available=false
 private var foreground=false
 private var prefs:Prefs?=null
 private var transport:PlayTransport?=null
 private var engine:PlayPresenceEngine?=null
 private var loop:Job?=null
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
 private val lock=Mutex()
 @JvmStatic fun install(activity:Activity,slug:String,playPackage:String){
  if(available)return
  val c=activity.applicationContext
  val cfg=Config.read(c,slug,playPackage)?:return
  val raw=c.getSharedPreferences("fk_play_presence_v1",Context.MODE_PRIVATE)
  val marker=java.io.File(c.noBackupFilesDir,"fk_play_presence_install_v1")
  if(!marker.exists()){
   if(!raw.edit().clear().putBoolean("resetIdentity",true).commit())return
   if(!runCatching{marker.createNewFile()}.getOrDefault(false))return
  }
  val p=Prefs(raw);prefs=p
  val t=PlayTransport(c,cfg,p){foreground&&(p.consent||p.deletePending)};transport=t
  engine=PlayPresenceEngine(p,t,{System.currentTimeMillis()}){foreground}
  available=true
 }
 @JvmStatic fun available()=available
 @JvmStatic fun foreground(value:Boolean){
  if(foreground==value)return
  foreground=value
  if(value)start()else{loop?.cancel();loop=null;transport?.stopImmediately()}
 }
 private fun start(){
  val p=prefs?:return
  if(!foreground||(!p.consent&&!p.deletePending)||loop?.isActive==true)return
  loop=scope.launch{
   while(isActive&&foreground&&(p.consent||p.deletePending)){
    val result=lock.withLock{engine?.step()?:PlayPresenceResult.OFF}
    when(result){PlayPresenceResult.RECORDED->{p.lastDetail="";p.lastStatus="ok"};PlayPresenceResult.UNAVAILABLE->{p.lastDetail=transport?.detail?:"";p.lastStatus=transport?.stage?:"start"};else->{}}
    if(result==PlayPresenceResult.DELETED||result==PlayPresenceResult.OFF)break
    delay(60_000)
   }
  }
 }
 @JvmStatic fun showConsent(a:Activity)=showConsent(a,true)
 private fun statusLine(p:Prefs,turkish:Boolean):String{
  fun l(tr:String,en:String)=if(turkish)tr else en
  val t=p.lastStatusMs.takeIf{it>0}?.let{java.text.SimpleDateFormat("dd.MM HH:mm",java.util.Locale.ROOT).format(java.util.Date(it))}?:""
  val d=p.lastDetail.takeIf{it.isNotBlank()&&p.lastStatus!="ok"}?.let{"\n"+l("Ayrıntı: ","Detail: ")+it}?:""
  return when(p.lastStatus){
   "ok"->l("Son ölçüm gönderildi: $t","Last measurement sent: $t")
   "integrity"->l("Son deneme gönderilemedi ($t): cihaz doğrulaması (Play Integrity / App Check) alınamadı.","Last attempt not sent ($t): device check (Play Integrity / App Check) failed.")
   "auth"->l("Son deneme gönderilemedi ($t): anonim ölçüm hesabı açılamadı.","Last attempt not sent ($t): anonymous measurement account failed.")
   "write"->l("Son deneme gönderilemedi ($t): sunucu kaydı kabul etmedi.","Last attempt not sent ($t): server did not accept the record.")
   "start"->l("Son deneme gönderilemedi ($t): ölçüm başlatılamadı.","Last attempt not sent ($t): measurement could not start.")
   else->l("Henüz ölçüm denemesi yapılmadı. Uygulama açıkken bir dakika içinde denenir.","No attempt yet. It runs within a minute while the app is open.")
  }+d
 }
 @JvmStatic fun showConsent(a:Activity,turkish:Boolean){
  val p=prefs?:return
  fun l(tr:String,en:String)=if(turkish)tr else en
  val body=l("Anonim kullanım sayımı. Uygulama açıkken dakikada bir, bu kuruluma özel rastgele bir kimlik, uygulamanın adı ve sunucu saati ayrı bir Firebase projesine gönderilir. Ad, e-posta, telefon, Google hesabı, reklam kimliği, cihaz kimliği, konum veya uygulama içeriği gönderilmez. Bu sayım yalnız kaç kurulumun uygulamayı kullandığını görmek içindir. Kayıtlar 7 günden eski olunca silinir. Google Firebase ve Play Integrity güvenlik için IP adresi ve cihaz bütünlük bilgisini işleyebilir. Sayımı buradan kapatabilirsiniz; kapatınca kendi kaydınız ve anonim sayım hesabınız silinir.","Anonymous usage count. While the app is open, once a minute a random ID unique to this installation, the app name and the server time are sent to a separate Firebase project. No name, email, phone, Google account, advertising ID, device ID, location or app content is sent. The count only shows how many installations use the app. Records older than 7 days are deleted. Google Firebase and Play Integrity may process the IP address and device integrity data for security. You can turn the count off here; turning it off deletes your own record and the anonymous counting account.")
  if(p.deletePending)AlertDialog.Builder(a).setTitle(l("Sayım kapalı · Silme bekliyor","Count off · Deletion pending")).setMessage(l("Yeni veri gönderilmez. Yalnızca silme yeniden denenir.","No new data is sent. Only deletion is retried.")).setPositiveButton(l("Silmeyi yeniden dene","Retry deletion")){_,_->start()}.setNegativeButton(l("Kapat","Close"),null).show()
  else if(p.consent)AlertDialog.Builder(a).setTitle(l("Anonim kullanım sayımı açık","Anonymous usage count on")).setMessage(statusLine(p,turkish)+"\n\n"+body).setPositiveButton(l("Sayımı kapat ve kaydımı sil","Turn off and delete my record")){_,_->p.revoke();loop?.cancel();loop=null;transport?.stopImmediately();start()}.setNegativeButton(l("Vazgeç","Cancel"),null).show()
  else AlertDialog.Builder(a).setTitle(l("Anonim kullanım sayımı kapalı","Anonymous usage count off")).setMessage(body).setPositiveButton(l("Sayımı yeniden aç","Turn the count back on")){_,_->p.consent=true;start()}.setNegativeButton(l("Kapalı kalsın","Keep it off"),null).show()
 }
}
