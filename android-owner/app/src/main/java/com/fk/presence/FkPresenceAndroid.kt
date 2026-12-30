package com.fk.presence

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.security.SecureRandom
import kotlin.coroutines.resume

private const val PROJECT = "fk-play-panel-metrics"
private const val RTDB = "https://fk-play-panel-metrics-default-rtdb.europe-west1.firebasedatabase.app"
private const val NAME = "fkPresence"
private const val CFG = "fk-presence-test.json"
private val allowed = mapOf("arena" to "com.fatihkoc.arena.mobile.test", "apex" to "com.fatihkoc.apexassistant.test",
    "testpro" to "com.fatihkoc.testersqajournal.testbuild", "ftv" to "com.fatihkoc.ftvtest")
private data class Config(val slug: String, val appId: String, val apiKey: String) {
    companion object {
        fun read(ctx: Context, slug: String): Config? {
            if (allowed[slug] != ctx.packageName) return null
            return runCatching {
                val j = ctx.assets.open(CFG).bufferedReader().use { JSONObject(it.readText()) }
                require(j.optBoolean("enabled", false) && j.optString("namespace") == "test")
                require(j.optString("projectId") == PROJECT && j.optString("databaseUrl") == RTDB)
                require(j.optString("packageName") == ctx.packageName && j.optString("slug") == slug)
                val appId = j.getString("applicationId"); val key = j.getString("apiKey")
                require(appId.matches(Regex("1:[0-9]+:android:[a-f0-9]+")) && key.matches(Regex("AIza[A-Za-z0-9_-]{35}")))
                Config(slug, appId, key)
            }.getOrNull()
        }
    }
}
private class Prefs(private val p: SharedPreferences) : PresenceStore {
    override var consent: Boolean get() = p.getBoolean("consent",false); set(v) { check(p.edit().putBoolean("consent",v).commit()) }
    override var deletePending: Boolean get() = p.getBoolean("deletePending",false); set(v) { check(p.edit().putBoolean("deletePending",v).commit()) }
    override var hadData: Boolean get() = p.getBoolean("hadData",false); set(v) { check(p.edit().putBoolean("hadData",v).commit()) }
    override var boundUid: String? get() = p.getString("boundUid",null); set(v){check(p.edit().putString("boundUid",v).commit())}
    var resetRestoredIdentity: Boolean get()=p.getBoolean("resetRestoredIdentity",false);set(v){check(p.edit().putBoolean("resetRestoredIdentity",v).commit())}
    override var lastAttemptMs: Long get() = p.getLong("lastAttempt",0); set(v) { check(p.edit().putLong("lastAttempt",v).commit()) }
    override var connections: Set<String> get() = p.getStringSet("connections", emptySet())?.toSet() ?: emptySet()
        set(v) { check(v.size <= 16); check(p.edit().putStringSet("connections",v.toSet()).commit()) }
    fun revoke() { check(p.edit().putBoolean("consent",false).putBoolean("deletePending",true).commit()) }
}
private suspend fun Task<*>.ack(ms: Long = 12_000): Boolean = withTimeoutOrNull(ms) {
    suspendCancellableCoroutine<Boolean> { c -> addOnCompleteListener { t -> if(c.isActive) c.resume(t.isSuccessful) } }
} ?: false

private class FirebaseTransport(private val ctx: Context, private val cfg: Config, private val prefs: Prefs,
    private val canCreate: () -> Boolean) : PresenceTransport {
    private var auth: FirebaseAuth? = null
    private var db: FirebaseDatabase? = null
    private var listener: ValueEventListener? = null
    private var isOnline = false
    override val connected: Boolean get() = isOnline
    override var epoch: Long = 0; private set
    override val uid: String? get() = auth?.currentUser?.takeIf { it.isAnonymous }?.uid
    private var creating: Task<*>? = null
    private fun ref(kind: String, suffix: String = ""): DatabaseReference? {
        val id = uid ?: return null
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,128}"))) return null
        val path = "v1/test/$kind/${cfg.slug}/$id" + suffix
        return db?.getReference(path)
    }
    private fun leaf(id: String): DatabaseReference? =
        if(id.matches(Regex("[A-Za-z0-9_-]{22,64}"))) ref("presence", "/$id") else null

    override suspend fun open(permitNewAnonymousUser: Boolean): Boolean {
        if (db == null) {
            val options = FirebaseOptions.Builder().setApplicationId(cfg.appId).setApiKey(cfg.apiKey)
                .setProjectId(PROJECT).setDatabaseUrl(RTDB).build()
            val app = FirebaseApp.getApps(ctx).firstOrNull{it.name == NAME}
                ?: FirebaseApp.initializeApp(ctx, options,NAME)
            if (app.options.projectId != PROJECT || app.options.databaseUrl != RTDB ||
                app.options.applicationId != cfg.appId || app.options.apiKey != cfg.apiKey) return false
            app.setDataCollectionDefaultEnabled(false)
            auth = FirebaseAuth.getInstance(app)
            val d = FirebaseDatabase.getInstance(app, RTDB)
            d.setPersistenceEnabled(false) // before creating any reference, once for named instance
            d.goOffline()
            db = d
        }
        val a = auth ?: return false
        // Never reuse an anonymous auth restored from another install. Sign out the named app only.
        if(prefs.resetRestoredIdentity){a.signOut();prefs.resetRestoredIdentity=false}
        if(a.currentUser != null && !a.currentUser!!.isAnonymous) return false
        if(a.currentUser == null && permitNewAnonymousUser && canCreate()) {
            val t = creating ?: a.signInAnonymously().also { creating = it }
            if(!t.ack(20_000)) return false
            creating = null
            if(!canCreate()) return false
        }
        // A cancelled sign-in may still be completing. Never report deletion complete until settled.
        if(!permitNewAnonymousUser && creating?.isComplete == false) return false
        if(creating?.isComplete == true) creating = null
        if(uid == null) return !permitNewAnonymousUser
        if (listener == null) {
            val d = db ?: return false
            val l = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if(listener !== this) return
                    val next = snapshot.getValue(Boolean::class.java) == true
                    if(next && !isOnline) epoch++
                    if(!next) d.purgeOutstandingWrites()
                    isOnline = next
                }
                override fun onCancelled(error: DatabaseError) { if(listener === this) { isOnline=false; d.purgeOutstandingWrites() } }
            }
            listener = l
            d.getReference(".info/connected").addValueEventListener(l)
            d.goOnline()
        }
        // First connection is asynchronous; give it a bounded window without queuing any writes.
        if(!isOnline) withTimeoutOrNull(8_000) { while(!isOnline) delay(100) }
        return true
    }
    override suspend fun registerDisconnectRemoval(connection: String) =
        if(connected) leaf(connection)?.onDisconnect()?.removeValue()?.ack() ?: false else false
    override suspend fun setPresenceTimestamp(connection: String) =
        if(connected && canCreate()) leaf(connection)?.setValue(ServerValue.TIMESTAMP)?.ack() ?: false else false
    override suspend fun setLastSeenTimestamp() =
        if(connected && canCreate()) ref("lastSeen")?.setValue(ServerValue.TIMESTAMP)?.ack() ?: false else false
    override suspend fun removePresence(connection: String) =
        if(connected) leaf(connection)?.removeValue()?.ack() ?: false else false
    override suspend fun removeLastSeen() =
        if(connected) ref("lastSeen")?.removeValue()?.ack() ?: false else false
    override suspend fun deleteIdentity(): Boolean {
        val user = auth?.currentUser ?: return true
        if(!user.isAnonymous) return false
        if(!user.delete().ack()) return false
        auth?.signOut()
        return true
    }
    override fun purge() { db?.purgeOutstandingWrites() }
    override fun disconnect() {
        val d=db; listener?.let{ d?.getReference(".info/connected")?.removeEventListener(it) }
        listener=null; isOnline=false; d?.goOffline(); d?.purgeOutstandingWrites()
    }
}

object FkPresenceAndroid {
    private var available = false
    private var foreground = false
    private var prefs: Prefs? = null
    private var transport: FirebaseTransport? = null
    private var engine: PresenceEngine? = null
    private var status = PresenceResult.OFF
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val lock = Mutex()
    private var loop: Job? = null
    private val random = SecureRandom()
    @JvmStatic fun install(activity: Activity, slug: String) {
        if(available) return
        val context=activity.applicationContext
        val cfg=Config.read(context,slug) ?: return
        val raw=context.getSharedPreferences("fk_presence_v1", Context.MODE_PRIVATE)
        // Consent must never restore automatically from another device. Sentinel is never backed up.
        val marker=java.io.File(context.noBackupFilesDir,"fk_presence_install_v1")
        if(!marker.exists()) {
            if(!raw.edit().clear().putBoolean("resetRestoredIdentity",true).commit()) return
            if(!runCatching{marker.createNewFile()}.getOrDefault(false)) return
        }
        val p=Prefs(raw)
        prefs=p
        val t=FirebaseTransport(context,cfg,p){ foreground && p.consent && !p.deletePending }
        transport=t
        engine=PresenceEngine(p,t,{ System.currentTimeMillis() },{
            val bytes=ByteArray(24);random.nextBytes(bytes);Base64.encodeToString(bytes,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }){ foreground }
        available=true
    }
    @JvmStatic fun available() = available
    @JvmStatic fun foreground(value: Boolean) {
        if(foreground==value) return
        foreground=value
        if(!available) return
        if(value) start() else {
            loop?.cancel(); loop=null
            transport?.purge() // immediate prevent offline replay, even if task awaiting ack
            scope.launch{lock.withLock{engine?.stop()}}
        }
    }
    private fun start() {
        val p=prefs ?: return
        if(!foreground || (!p.consent && !p.deletePending)) return
        if(loop?.isActive == true) return
        loop=scope.launch {
            var errorDelay=60_000L
            while(isActive && foreground && (p.consent || p.deletePending)) {
                status=lock.withLock { engine?.step() ?: PresenceResult.OFF }
                if(status==PresenceResult.DELETED || status==PresenceResult.OFF) break
                val delayMs=when(status) {
                    PresenceResult.RECORDED -> { errorDelay=60_000; 60_000L }
                    PresenceResult.WAITING -> 60_000L
                    else -> { val d=errorDelay; errorDelay=(errorDelay*2).coerceAtMost(120_000); d+(random.nextInt(1000)) }
                }
                delay(delayMs)
            }
        }
    }
    @JvmStatic fun showConsent(a: Activity) = showConsent(a,true)
    @JvmStatic fun showConsent(a: Activity, turkish: Boolean) {
        val p=prefs ?: return
        fun l(tr: String, en: String) = if(turkish) tr else en
        val body=l("İsteğe bağlı TEST ölçümü (varsayılan kapalı). Açarsan yalnız bu uygulama ön plandayken anonim kurulum kimliği ve sunucu zaman damgası 60 saniyede bir ayrı Firebase test projesine gönderilir. Hesap, konuşma, oyun, e-posta, telefon, konum ve reklam kimliği gönderilmez. Bu veri Google Play testçi/kurulum sayısını kanıtlamaz; yönetici yalnız toplu test istatistiği görür. Ham son görülme kayıtları en fazla 7 gün için planlanmıştır. Kapatınca yeni ölçüm durur ve kendi kayıtlarının silinmesi denenir; çevrimdışıysa silme bekler.", "Optional TEST measurement (off by default). If allowed, an anonymous installation ID and server timestamp are sent to a separate Firebase test project every 60 seconds while the app is in the foreground. No account, conversations, gameplay, email, phone, location or ad identifiers are sent. This cannot prove Google Play testers or installs. Owner sees aggregate test estimates. Raw last-seen records have a planned seven-day maximum retention. Turning off stops new measurements and attempts to remove your records; offline deletion remains pending.")
        if(p.deletePending) {
            AlertDialog.Builder(a).setTitle(l("Test ölçümü kapalı · Silme bekliyor","Test measurement off · Deletion pending")).setMessage(l("Yeni ölçüm yok. İnternet geldiğinde yalnız silme yeniden denenir.","No new measurements. Only deletion is retried when connected."))
                .setPositiveButton(l("Silmeyi yeniden dene","Retry deletion")){_,_->start()}.setNegativeButton(l("Kapat","Close"),null).show();return
        }
        if(p.consent) {
            AlertDialog.Builder(a).setTitle(l("Test ölçümü açık","Test measurement on")).setMessage(body)
                .setPositiveButton(l("Kapat ve verilerimi sil","Turn off and delete my data")){_,_->
                    p.revoke(); loop?.cancel();loop=null; transport?.purge(); start()
                }.setNegativeButton(l("Vazgeç","Cancel"),null).show()
        } else {
            AlertDialog.Builder(a).setTitle(l("Test ölçümüne izin ver?","Allow test measurement?")).setMessage(body)
                .setPositiveButton(l("İzin ver","Allow")){_,_->p.consent=true; start()}
                .setNegativeButton(l("İzin verme","Do not allow"),null).show()
        }
    }
}
