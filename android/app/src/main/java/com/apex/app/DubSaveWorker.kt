package com.apex.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

/**
 * Owner 2026-12-08 ("Galeriye otomatik kaydetmiyor. Tıklayınca yapıyor."): every dub job gets its own background
 * worker that waits for the job and saves the video to Movies/APEX by itself, also with the app closed.
 * One worker per job, so a big old video no longer holds up a new one.
 */
class DubSaveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString("id") ?: return Result.failure()
        val prefs = applicationContext.getSharedPreferences("apex_device_auth", Context.MODE_PRIVATE)
        val token = PlaySessionStore.ownerToken(applicationContext)
        if (token.isBlank()) return Result.success()
        // Saved on the phone: only the server copy may still need deleting (owner 2026-12-18).
        if (isDubSaved(prefs, id)) return if (!isDubDropPending(prefs, id) || dropServerDub(prefs, token, id) || runAttemptCount > 10) Result.success() else Result.retry()
        if (runAttemptCount > 40) return Result.failure()
        val until = System.currentTimeMillis() + 8 * 60_000L
        while (System.currentTimeMillis() < until) {
            try {
                val o = apiGet("/dub/$id", token)
                when (o.optString("status")) {
                    "failed" -> { markDubSaved(prefs, id); return Result.success() }
                    "done" -> {
                        if (!o.optBoolean("videoReady")) { markDubSaved(prefs, id); return Result.success() }
                        if (autoSaveDub(applicationContext, prefs, token, id) != null) notifySaved(id)
                        return if (isDubSaved(prefs, id)) Result.success() else Result.retry()
                    }
                }
            } catch (e: ApiException) {
                if (e.status == 410) { markDubSaved(prefs, id); return Result.success() }
                if (e.status == 401 || e.status == 404) return Result.failure()
                return Result.retry()
            } catch (_: Exception) { return Result.retry() }
            delay(60_000)   // owner 2026-12-18: once a minute
        }
        return Result.retry()
    }

    private fun notifySaved(id: String) {
        val nm = applicationContext.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Dublaj hazır", NotificationManager.IMPORTANCE_DEFAULT))
        val open = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = open?.let { android.app.PendingIntent.getActivity(applicationContext, id.hashCode(), it, android.app.PendingIntent.FLAG_IMMUTABLE) }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Dublaj galeriye kaydedildi")
            .setContentText("Filmler/APEX klasöründe")
            .setAutoCancel(true)
            .apply { if (pi != null) setContentIntent(pi) }
            .build()
        runCatching { nm.notify(id.hashCode(), n) }
    }

    companion object {
        private const val CHANNEL = "dub_done"

        fun enqueue(context: Context, id: String) {
            val req = OneTimeWorkRequestBuilder<DubSaveWorker>()
                .setInputData(workDataOf("id" to id))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("dub-save-$id", ExistingWorkPolicy.KEEP, req)
        }
    }
}
