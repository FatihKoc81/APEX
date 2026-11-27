package com.apex.canlidublaj

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.app.Notification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.nio.charset.Charset

/** Follows film preparations on the server, saves finished scripts and says so with a notification. */
object Prepare {
    val jobs = MutableStateFlow<Map<String, PrepareState>>(emptyMap())
    val films = MutableStateFlow<List<FilmInfo>>(emptyList())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var poller: Job? = null

    fun refresh(ctx: Context) { films.value = FilmStore.list(ctx.applicationContext) }

    fun start(ctx: Context, linkOrTitle: String, subtitle: String?, subtitleName: String?, onError: (String) -> Unit) {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        scope.launch {
            runCatching { FilmApi.prepare(prefs.token, linkOrTitle, subtitle, subtitleName) }
                .onSuccess { id ->
                    saveInput(app, id, JSONObject().put("input", linkOrTitle).put("subtitle", subtitle ?: "").put("name", subtitleName ?: "").put("retried", false))
                    prefs.pendingJobs = prefs.pendingJobs + id
                    jobs.update { it + (id to PrepareState(id, "running", "Başladı…", 0.0, linkOrTitle, "", null)) }
                    follow(app)
                }
                .onFailure { onError(it.message ?: "Sunucuya ulaşılamadı") }
        }
    }

    /** Polls every pending preparation until it is done or failed (also after the app restarts). */
    fun follow(ctx: Context) {
        val app = ctx.applicationContext
        if (poller?.isActive == true) return
        poller = scope.launch {
            val prefs = Prefs(app)
            while (isActive && prefs.pendingJobs.isNotEmpty()) {
                for (id in prefs.pendingJobs) {
                    val st = runCatching { FilmApi.status(prefs.token, id) }.getOrElse { e ->
                        if (e is ApiError && e.status == 404) {
                            // The server restarted (deploy / spin-down) and forgot the job: start it again once.
                            if (restart(app, prefs, id)) null
                            else PrepareState(id, "failed", "Başarısız", 0.0, jobs.value[id]?.title ?: "", e.message ?: "", null)
                        } else null
                    } ?: continue
                    jobs.update { it + (id to st.copy(script = null)) }
                    if (st.state == "done" && st.script != null) {
                        FilmStore.save(app, id, st.script)
                        prefs.pendingJobs = prefs.pendingJobs - id
                        inputFile(app, id).delete()
                        refresh(app)
                        notifyReady(app, st.title)
                    } else if (st.state == "failed") { prefs.pendingJobs = prefs.pendingJobs - id; inputFile(app, id).delete() }
                }
                delay(3000)
            }
        }
    }

    private fun inputFile(ctx: Context, id: String) = File(File(ctx.filesDir, "pending").apply { mkdirs() }, "$id.json")
    private fun saveInput(ctx: Context, id: String, j: JSONObject) = runCatching { inputFile(ctx, id).writeText(j.toString()) }

    private fun restart(ctx: Context, prefs: Prefs, oldId: String): Boolean {
        val j = runCatching { JSONObject(inputFile(ctx, oldId).readText()) }.getOrNull() ?: return false
        if (j.optBoolean("retried")) return false
        val sub = j.optString("subtitle").ifEmpty { null }
        val newId = runCatching { FilmApi.prepare(prefs.token, j.optString("input"), sub, j.optString("name").ifEmpty { null }) }.getOrNull() ?: return false
        saveInput(ctx, newId, j.put("retried", true))
        inputFile(ctx, oldId).delete()
        prefs.pendingJobs = prefs.pendingJobs - oldId + newId
        val title = jobs.value[oldId]?.title ?: ""
        jobs.update { it - oldId + (newId to PrepareState(newId, "running", "Sunucu yeniden başladı, tekrar hazırlanıyor…", 0.0, title, "", null)) }
        return true
    }

    private fun notifyReady(ctx: Context, title: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel("hazir") == null) nm.createNotificationChannel(NotificationChannel("hazir", "Dublaj hazır", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(title.hashCode(), Notification.Builder(ctx, "hazir").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Türkçe dublaj hazır").setContentText("$title — Başlat'a basıp filmi açın").setContentIntent(open).setAutoCancel(true).build())
    }

    /** Subtitle files are UTF-8 or (Turkish ones, often) Windows-1254. */
    fun decodeSubtitle(bytes: ByteArray): String {
        val utf = String(bytes, Charsets.UTF_8)
        return if (utf.contains('�')) String(bytes, Charset.forName("windows-1254")) else utf
    }
}
