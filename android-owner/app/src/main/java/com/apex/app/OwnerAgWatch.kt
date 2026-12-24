package com.apex.app

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.TimeUnit

/** Saves the file of a job that ended while APEX was away and announces it. Never asks for a permission. */
internal object OwnerAgWatch {
    private const val WORK = "apex_antigravity_watch"
    const val EXTRA_JOB = "apex_antigravity_job"
    /** A tapped notification asks for this job; the workspace opens it and clears the request. */
    val requested = MutableStateFlow<String?>(null)
    @Volatile var visible = false
    fun request(id: String?) { if (id != null && runCatching { ownerAgJobPath(id) }.isSuccess) requested.value = id }
    fun expect(context: Context) {
        OwnerTaskNotifications.allowQuietly(context)
        enqueue(context, ExistingWorkPolicy.REPLACE)
    }
    internal fun enqueue(context: Context, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<OwnerAgWatchWorker>().setInitialDelay(2, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        runCatching { WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request) }
    }
    fun cancel(context: Context) { runCatching { WorkManager.getInstance(context).cancelUniqueWork(WORK) } }
}

internal class OwnerAgWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val session = OwnerSessionStore.load(applicationContext) ?: return Result.success()
        val api = OwnerTestApi.create(applicationContext.packageName, OwnerTestBuild.ORIGIN, OwnerTestBuild.HOST, applicationContext) ?: return Result.success()
        val jobs = try { api.agJobs(session) } catch (e: CancellationException) { throw e }
            catch (e: OwnerHttpError) { if (e.status in setOf(401, 403, 404)) return Result.success() else null } catch (_: Exception) { null }
        // The server ends every job within half an hour, so this chain always ends as well.
        if (jobs == null) return if (runAttemptCount < 6) Result.retry() else Result.success()
        try { OwnerAgFiles.saveFinished(applicationContext, api, session, jobs) } catch (e: CancellationException) { throw e } catch (_: Exception) {}
        OwnerTaskNotifications.postAntigravity(applicationContext, jobs, OwnerAgWatch.visible)
        if (jobs.any { it.polled } || OwnerAgFiles.due(jobs, OwnerAgFiles.entries.value).isNotEmpty()) OwnerAgWatch.enqueue(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}
