package com.apex.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.*
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * No push credential or task text leaves the device through the notification API.
 * Receipts permit terminal-only background checks after session expiry; explicit sign-out revokes and clears them.
 * Android may defer background work; visible UI polls more frequently.
 */
internal object OwnerTaskNotifications{
    private const val PREFS="apex_owner_multi_task_notifications"
    private const val CHANNEL="apex_owner_task_results"
    private const val WORK="apex_owner_task_status"
    private fun prefs(context:Context)=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
    fun enabled(context:Context)=context.packageName=="com.fatihkoc.apexassistant.test"&&
        prefs(context).getBoolean("enabled",false)&&
        (Build.VERSION.SDK_INT<33||context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
    fun enable(context:Context){
        if(context.packageName!="com.fatihkoc.apexassistant.test")return
        prefs(context).edit().putBoolean("enabled",true).putBoolean("muted",false).apply()
        val constraints=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val req=PeriodicWorkRequestBuilder<OwnerTaskNotificationWorker>(15,TimeUnit.MINUTES)
            .setConstraints(constraints).build()
        runCatching{WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK,ExistingPeriodicWorkPolicy.KEEP,req)}
    }
    fun disable(context:Context){
        prefs(context).edit().putBoolean("enabled",false).putBoolean("muted",true).apply()
        suspendChecks(context,clearReceipts=false)
    }
    fun suspendChecks(context:Context,clearReceipts:Boolean=true){
        if(clearReceipts)CompletionReceiptStore.clear(context)
        runCatching{WorkManager.getInstance(context).cancelUniqueWork(WORK)}
        val manager=context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching{manager?.cancel("owner-task",4101);manager?.cancel("owner-antigravity",4102)}
        OwnerAgWatch.cancel(context)
    }
    fun resumeIfEnabled(context:Context){if(enabled(context))enable(context)}
    /** Triggered only by an accepted owner command. A denial is not repeatedly prompted. */
    fun notificationPermissionNeeded(context:Context):Boolean{
        if(context.packageName!="com.fatihkoc.apexassistant.test")return false
        val p=prefs(context)
        if(p.getBoolean("muted",false))return false
        if(Build.VERSION.SDK_INT<33||context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED){
            enable(context);return false
        }
        if(p.getBoolean("prompted",false))return false
        return p.edit().putBoolean("prompted",true).commit()
    }
    fun recordReceipt(context:Context,reply:OwnerIngressReply){
        val id=reply.id?:return;val receipt=reply.receipt?:return
        if(context.packageName!="com.fatihkoc.apexassistant.test")return
        CompletionReceiptStore.put(context,id,receipt)
        resumeIfEnabled(context)
    }
    /** True when results may be announced; uses a permission that was already given and never asks for one. */
    fun allowQuietly(context:Context):Boolean{
        if(context.packageName!="com.fatihkoc.apexassistant.test"||prefs(context).getBoolean("muted",false))return false
        if(!enabled(context)&&(Build.VERSION.SDK_INT<33||context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED))enable(context)
        return enabled(context)
    }
    /** Ended Antigravity jobs: each one is announced once, and not at all while APEX shows it anyway. */
    @Synchronized fun postAntigravity(context:Context,jobs:List<OwnerAgJob>,alreadyVisible:Boolean){
        if(!enabled(context))return
        val p=prefs(context);val seen=p.getStringSet("seen",emptySet()).orEmpty()
        val recent=System.currentTimeMillis()-3*60*60*1000L
        val fresh=jobs.filter{!it.polled&&it.state!="cancelled"&&it.updatedAt>recent&&marker(it.id,it.state)!in seen}
        if(fresh.isEmpty())return
        if(!p.edit().putStringSet("seen",(seen+fresh.map{marker(it.id,it.state)}).toList().takeLast(1000).toSet()).commit()||alreadyVisible)return
        val manager=context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager?:return
        if(!manager.areNotificationsEnabled())return
        if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(NotificationChannel(CHANNEL,"Görev sonuçları",NotificationManager.IMPORTANCE_DEFAULT))
        val job=fresh.first();val name=if(job.repo!=null)ownerAgName(job) else "Antigravity işin"
        val body=name+if(job.look==OwnerAgLook.DONE)(if(OwnerAgFiles.entries.value[job.id]?.kind==OwnerAgFiles.Kind.SAVED)" bitti, dosyası İndirilenler'de. Sonuca bakmak için dokun." else " bitti. Sonuca bakmak için dokun.") else if(job.look==OwnerAgLook.HALF)" yarım kaldı. Ayrıntı için dokun." else " olmadı. Nedenini görmek için dokun."
        val intent=Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(OwnerAgWatch.EXTRA_JOB,job.id)
        val pending=PendingIntent.getActivity(context,4102,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder=if(Build.VERSION.SDK_INT>=26)Notification.Builder(context,CHANNEL)else Notification.Builder(context)
        runCatching{manager.notify("owner-antigravity",4102,builder.setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("APEX · Antigravity").setContentText(body).setContentIntent(pending).setAutoCancel(true).setVisibility(Notification.VISIBILITY_SECRET).build())}
    }
    private fun marker(task:OwnerTaskView):String=marker(task.id,task.status)
    private fun marker(id:String,status:String):String{
        // Each task and terminal status produces at most one notification.
        val bytes=MessageDigest.getInstance("SHA-256").digest((id+"|"+status).toByteArray(Charsets.UTF_8))
        return bytes.joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    @Synchronized fun observe(context:Context,tasks:List<OwnerTaskView>,session:OwnerTestSession){
        if(!enabled(context)||!session.active())return
        val saved=OwnerSessionStore.load(context)?:return
        if(saved.identityKey!=session.identityKey)return
        post(context,tasks.filter{it.status in setOf("completed","failed")}.map{it.id to it.status})
    }
    @Synchronized fun post(context:Context,terminal:List<Pair<String,String>>){
        if(!enabled(context))return
        val p=prefs(context)
        val seen=p.getStringSet("seen",emptySet()).orEmpty().toMutableSet()
        val unseen=terminal.filter{marker(it.first,it.second)!in seen}
        if(unseen.isEmpty())return
        val manager=context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager?:return
        if(!manager.areNotificationsEnabled())return
        if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(NotificationChannel(CHANNEL,"Görev sonuçları",NotificationManager.IMPORTANCE_DEFAULT))
        val completed=unseen.count{it.second=="completed"}
        val failed=unseen.size-completed
        val body=buildList<String>{if(completed>0)add("$completed görev tamamlandı.");if(failed>0)add("$failed görev durdu.")}.joinToString(" ")+" Ayrıntılar Görevler ekranında."
        val intent=Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending=PendingIntent.getActivity(context,4101,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder=if(Build.VERSION.SDK_INT>=26)Notification.Builder(context,CHANNEL)else Notification.Builder(context)
        val notification=builder.setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("APEX · Görevler").setContentText(body)
            .setContentIntent(pending).setAutoCancel(true).setVisibility(Notification.VISIBILITY_SECRET).build()
        seen.addAll(unseen.map{marker(it.first,it.second)});val limited=seen.toList().takeLast(1000).toSet()
        if(!p.edit().putStringSet("seen",limited).commit())return
        runCatching{manager.notify("owner-task",4101,notification)}
    }

}
internal class OwnerTaskNotificationWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
    override suspend fun doWork():Result{
        if(!OwnerTaskNotifications.enabled(applicationContext))return Result.success()

        val api=OwnerTestApi.create(applicationContext.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST,applicationContext)
            ?:return Result.success()
        var retry=false
        val receipts=CompletionReceiptStore.load(applicationContext)
        for(receipt in receipts){
            try{
                val state=api.completionReceipt(receipt.id,receipt.token)
                if(state!="pending"){
                    if(state in setOf("completed","failed")&&CompletionReceiptStore.matches(applicationContext,receipt.id,receipt.token))OwnerTaskNotifications.post(applicationContext,listOf(receipt.id to state))
                    CompletionReceiptStore.remove(applicationContext,receipt.id,receipt.token)
                }
            }catch(e:CancellationException){throw e}catch(e:OwnerHttpError){
                if(e.status in setOf(401,403,404,410))CompletionReceiptStore.remove(applicationContext,receipt.id,receipt.token)else retry=true
            }catch(_:Exception){retry=true}
        }
        val session=OwnerSessionStore.load(applicationContext)
        if(session!=null)try{
            val rows=api.multiTasks(session);OwnerTaskNotifications.observe(applicationContext,rows,session)
        }catch(e:CancellationException){throw e}catch(e:OwnerHttpError){if(e.status !in setOf(401,403,404))retry=true}catch(_:Exception){retry=true}
        return if(retry)Result.retry()else Result.success()
    }
}
/** Independent encrypted, opaque receipts contain only terminal status authority, never owner auth. */
private data class CompletionReceipt(val id:String,val token:String,val expires:Long)
private object CompletionReceiptStore{
    private const val ALIAS="apex.owner.test.receipts.v1"
    private fun prefs(context:Context)=context.getSharedPreferences("apex_owner_task_receipts",Context.MODE_PRIVATE)
    private fun key(create:Boolean):SecretKey?{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        if(!create)return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    @Synchronized fun load(context:Context):List<CompletionReceipt>{
        val raw=prefs(context).getString("v1",null)?:return emptyList()
        return runCatching{
            val bytes=Base64.decode(raw,Base64.NO_WRAP);require(bytes.size>28)
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,checkNotNull(key(false)),GCMParameterSpec(128,bytes,0,12))
            val json=JSONArray(String(cipher.doFinal(bytes,12,bytes.size-12),Charsets.UTF_8))
            (0 until minOf(json.length(),150)).map{val j=json.getJSONObject(it);CompletionReceipt(j.getString("id"),j.getString("token"),j.getLong("expires"))}.filter{it.expires>System.currentTimeMillis()}
        }.getOrDefault(emptyList())
    }
    private fun save(context:Context,list:List<CompletionReceipt>){
        runCatching{
            val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,checkNotNull(key(true)));require(cipher.iv.size==12)
            val json=JSONArray(list.takeLast(150).map{JSONObject().put("id",it.id).put("token",it.token).put("expires",it.expires)})
            prefs(context).edit().putString("v1",Base64.encodeToString(cipher.iv+cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)).commit()
        }
    }
    @Synchronized fun put(context:Context,id:String,receipt:String){
        save(context,load(context).filter{it.id!=id}+CompletionReceipt(id,receipt,System.currentTimeMillis()+48*60*60*1000L))
    }
    @Synchronized fun matches(context:Context,id:String,token:String)=load(context).any{it.id==id&&it.token==token}
    @Synchronized fun remove(context:Context,id:String,token:String){save(context,load(context).filter{it.id!=id||it.token!=token})}
    @Synchronized fun clear(context:Context){
        prefs(context).edit().clear().commit()
        runCatching{KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(ALIAS)}}
    }
}
