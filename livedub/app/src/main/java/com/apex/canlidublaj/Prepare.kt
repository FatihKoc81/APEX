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

    private val VIDEO = Regex("\\.(mkv|mp4|avi|mov|m4v|webm|wmv|flv|ts|mpg|mpeg)$", RegexOption.IGNORE_CASE)
    fun videoMu(ad: String) = VIDEO.containsMatchIn(ad)

    /** Video dosya adından film adı (+ yıl): "The.Matrix.1999.1080p.BluRay.x264.mkv" → "The Matrix 1999". */
    fun filmAdi(dosya: String): String {
        var s = dosya.substringAfterLast('/').replace(VIDEO, "").replace(Regex("[._]+"), " ").replace(Regex("\\[[^]]*]|\\([^)]*(rip|1080|720|x26|web)[^)]*\\)", RegexOption.IGNORE_CASE), " ")
        val yil = Regex("\\b(19[2-9]\\d|20[0-4]\\d)\\b").find(s)
        if (yil != null && yil.range.first > 0) s = s.substring(0, yil.range.last + 1)
        else {
            val etiket = Regex("\\b(2160p|1080p|720p|480p|4k|bluray|brrip|bdrip|web-?dl|webrip|hdrip|dvdrip|x264|x265|h264|hevc|aac|türkçe|dublaj|altyazı)\\b", RegexOption.IGNORE_CASE).find(s)
            if (etiket != null && etiket.range.first > 0) s = s.substring(0, etiket.range.first)
        }
        return s.replace(Regex("[()]"), " ").replace(Regex("[\\-]+$"), "").replace(Regex("\\s+"), " ").trim()
    }

    fun youtubeMu(s: String) = Regex("(?i)(youtu\\.be/|youtube\\.com/)").containsMatchIn(s)
    private val http = okhttp3.OkHttpClient.Builder().callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
    private fun youtubeAdi(link: String): String {
        val url = "https://www.youtube.com/oembed?format=json&url=" + java.net.URLEncoder.encode(link.trim(), "UTF-8")
        http.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r -> require(r.isSuccessful); return JSONObject(r.body!!.string()).optString("title") }
    }
    /** "Uyuyan Güzel | Fantastik Film" → "Uyuyan Güzel"; "X (2014) Türkçe Dublaj Full HD İzle" → "X 2014". */
    fun filmAdiTemizle(baslik: String): String {
        var t = baslik.split(Regex("\\s[|–—]\\s|\\s-\\s|#")).first()
        t = t.replace(Regex("(?iU)\\b(türkçe|turkce|dublaj(lı|li)?|altyazı(lı)?|full|hd|1080p|720p|4k|izle|İzle|İZLE|tek parça|film(i)?|fantastik|aksiyon|korku|komedi|dram|bilim kurgu|macera|animasyon|yeni|resmi|fragman|official|trailer|movie)\\b"), " ")
        return t.replace(Regex("[()\\[\\]]"), " ").replace(Regex("\\s+"), " ").trim()
    }
    /** Sunucu filmi bulamayıp alakasız bir altyazı döndürdüyse: ad "YouTube" gibi genel ya da film için çok az satır. */
    fun yanlisFilm(st: PrepareState): Boolean {
        val n = st.script?.optJSONArray("lines")?.length() ?: 0
        return st.title.trim().equals("youtube", true) || n in 1 until 60
    }

    fun start(ctx: Context, linkOrTitle: String, subtitle: String?, subtitleName: String?, onError: (String) -> Unit) {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        scope.launch {
            // Sahip 2026-11-29: YouTube linkinde sunucu sayfanın adını okuyamıyor (veri merkezinden "YouTube" dönüyor) ve
            // rastgele bir altyazı buluyordu. Adı telefon kendisi alır (oEmbed) ve sunucuya filmin adını gönderir.
            val sorgu = if (subtitle == null && youtubeMu(linkOrTitle)) (runCatching { youtubeAdi(linkOrTitle) }.getOrNull()?.let { filmAdiTemizle(it) }?.ifBlank { null }
                ?: run { onError("YouTube videosunun adı alınamadı. Kutuya filmin adını yazın."); return@launch }) else linkOrTitle
            runCatching { FilmApi.prepare(prefs.token, sorgu, subtitle, subtitleName) }
                .onSuccess { id ->
                    saveInput(app, id, JSONObject().put("input", sorgu).put("subtitle", subtitle ?: "").put("name", subtitleName ?: "").put("retried", false))
                    prefs.pendingJobs = prefs.pendingJobs + id
                    jobs.update { it + (id to PrepareState(id, "running", "Başladı…", 0.0, sorgu, "", null)) }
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
                    if (st.state == "done" && st.script != null && yanlisFilm(st)) {
                        // yanlış altyazı: kaydetme, uyar
                        prefs.pendingJobs = prefs.pendingJobs - id; inputFile(app, id).delete()
                        jobs.update { it + (id to st.copy(state = "failed", script = null, error = "Film bulunamadı (bulunan altyazı bu filme ait değil). Filmin adını yazın ya da Dosya seç ile altyazı seçin.")) }
                    } else if (st.state == "done" && st.script != null) {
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
