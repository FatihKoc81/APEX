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
import java.util.concurrent.TimeUnit

/**
 * No push credential or task text leaves the device through the notification API.
 * Periodic checks stop when encrypted owner session expires or owner signs out.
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
        prefs(context).edit().putBoolean("enabled",true).apply()
        val constraints=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val req=PeriodicWorkRequestBuilder<OwnerTaskNotificationWorker>(15,TimeUnit.MINUTES)
            .setConstraints(constraints).build()
        runCatching{WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK,ExistingPeriodicWorkPolicy.KEEP,req)}
    }
    fun disable(context:Context){
        prefs(context).edit().putBoolean("enabled",false).apply()
        suspendChecks(context)
    }
    fun suspendChecks(context:Context){
        runCatching{WorkManager.getInstance(context).cancelUniqueWork(WORK)}
        val manager=context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching{manager?.cancel("owner-task",4101)}
    }
    fun resumeIfEnabled(context:Context){if(enabled(context))enable(context)}
    private fun marker(task:OwnerTaskView):String{
        // Each task and terminal status produces at most one notification.
        val bytes=MessageDigest.getInstance("SHA-256").digest((task.id+"|"+task.status).toByteArray(Charsets.UTF_8))
        return bytes.joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    @Synchronized fun observe(context:Context,tasks:List<OwnerTaskView>,session:OwnerTestSession){
        if(!enabled(context)||!session.active())return
        val saved=OwnerSessionStore.load(context)?:return
        if(saved.token!=session.token)return
        val p=prefs(context)
        val seen=p.getStringSet("seen",emptySet()).orEmpty().toMutableSet()
        val terminal=tasks.filter{it.status in setOf("completed","failed")}
        val unseen=terminal.filter{marker(it)!in seen}
        if(unseen.isEmpty())return
        val manager=context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager?:return
        if(!manager.areNotificationsEnabled())return
        if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(NotificationChannel(CHANNEL,"Görev sonuçları",NotificationManager.IMPORTANCE_DEFAULT))
        val completed=unseen.count{it.status=="completed"}
        val failed=unseen.size-completed
        val body=buildList<String>{if(completed>0)add("$completed görev tamamlandı.");if(failed>0)add("$failed görev durdu.")}.joinToString(" ")+" Ayrıntılar Görevler ekranında."
        val intent=Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending=PendingIntent.getActivity(context,4101,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder=if(Build.VERSION.SDK_INT>=26)Notification.Builder(context,CHANNEL)else Notification.Builder(context)
        val notification=builder.setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("APEX · Görevler").setContentText(body)
            .setContentIntent(pending).setAutoCancel(true).setVisibility(Notification.VISIBILITY_SECRET).build()
        // Persist before posting to avoid duplicate delivery by foreground and worker.
        seen.addAll(unseen.map(::marker));val limited=seen.toList().takeLast(1000).toSet()
        if(!p.edit().putStringSet("seen",limited).commit())return
        runCatching{manager.notify("owner-task",4101,notification)}
    }
}
internal class OwnerTaskNotificationWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
    override suspend fun doWork():Result{
        if(!OwnerTaskNotifications.enabled(applicationContext))return Result.success()
        val session=OwnerSessionStore.load(applicationContext)?:return Result.success()
        val api=OwnerTestApi.create(applicationContext.packageName,OwnerTestBuild.ORIGIN,OwnerTestBuild.HOST)
            ?:return Result.success()
        return try{
            val rows=api.multiTasks(session)
            OwnerTaskNotifications.observe(applicationContext,rows,session)
            Result.success()
        }catch(e:CancellationException){throw e}catch(e:OwnerHttpError){
            if(e.status in setOf(401,403,404))Result.success()else Result.retry()
        }catch(_:Exception){Result.retry()}
    }
}
