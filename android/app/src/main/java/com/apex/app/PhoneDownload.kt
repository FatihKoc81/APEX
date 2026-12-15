package com.apex.app

import android.content.Context
import android.content.SharedPreferences
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.net.URI
import java.util.Locale

/** Video page hosts (same list as media/dub_pipeline.py PAGE_HOSTS): these are downloaded on the phone. */
internal val PAGE_HOSTS = listOf("youtube.com", "youtu.be", "tiktok.com", "instagram.com", "facebook.com", "fb.watch",
    "x.com", "twitter.com", "vimeo.com", "dailymotion.com", "twitch.tv", "reddit.com")

internal fun isPageUrl(url: String): Boolean {
    val host = try { URI(url.trim()).host?.lowercase(Locale.ROOT) } catch (_: Exception) { null } ?: return false
    return PAGE_HOSTS.any { host == it || host.endsWith(".$it") }
}

/** The useful line of a yt-dlp error ("ERROR: [youtube] …: Video unavailable"), shortened for a toast. */
internal fun ytdlpErrorLine(raw: String?): String {
    val lines = raw.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
    val line = lines.lastOrNull { it.startsWith("ERROR:") } ?: lines.lastOrNull() ?: "bilinmeyen hata"
    return line.removePrefix("ERROR:").trim().take(200)
}

/**
 * Dubbing owner request (2026-11-27): paste a YouTube link, press start, the app downloads the video itself.
 * YouTube refuses GitHub's and Kaggle's datacenter IPs ("not a bot"), but not the phone's connection, so yt-dlp
 * runs here (youtubedl-android: bundled Python + QuickJS) and the file then goes through POST /dub/upload.
 */
internal object PhoneDownload {
    private const val UPDATED_KEY = "ytdlp_updated_at"
    private const val PROCESS_ID = "apex-dub-download"

    @Synchronized
    private fun ready(context: Context) = YoutubeDL.getInstance().init(context.applicationContext)

    /** YouTube changes often; take the newest stable yt-dlp at most once a day (failures are ignored). */
    private fun refresh(context: Context, prefs: SharedPreferences) {
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(UPDATED_KEY, 0L) < 24 * 3_600_000L) return
        try {
            YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext, YoutubeDL.UpdateChannel.STABLE)
            prefs.edit().putLong(UPDATED_KEY, now).apply()
        } catch (_: Exception) { /* the bundled version still works for many links */ }
    }

    /** Downloads [url] into the cache (one file with sound, ≤720p, no ffmpeg needed) and returns it. */
    fun download(context: Context, prefs: SharedPreferences, url: String, onProgress: (Int) -> Unit): File {
        try { ready(context) } catch (e: Exception) { throw IllegalStateException("İndirici başlatılamadı: ${e.message}".take(200)) }
        refresh(context, prefs)
        val dir = File(context.cacheDir, "dub-source").apply { deleteRecursively(); mkdirs() }
        val req = YoutubeDLRequest(url.trim())
            .addOption("--no-playlist")
            .addOption("-f", "b[ext=mp4][height<=720]/b[height<=720]/b")
            .addOption("--max-filesize", "2G")
            // Big videos come in 10 MB pieces; a dropped piece is fetched again instead of failing the job.
            .addOption("--http-chunk-size", "10M")
            .addOption("--retries", "10")
            .addOption("--fragment-retries", "10")
            .addOption("--continue")
            .addOption("-o", dir.absolutePath + "/source.%(ext)s")
        try {
            YoutubeDL.getInstance().execute(req, PROCESS_ID) { progress, _, _ -> onProgress(progress.toInt().coerceIn(0, 100)) }
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw IllegalStateException("Video indirilemedi: " + ytdlpErrorLine(e.message))
        }
        return dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") && it.length() > 1024 }?.maxByOrNull { it.length() }
            ?: throw IllegalStateException("Video indirilemedi (dosya çok büyük ya da boş olabilir).")
    }

    /** Owner 2026-12-15: the first YouTube result for [query] as (video id, title); search only. */
    fun searchYoutube(context: Context, prefs: SharedPreferences, query: String): Pair<String, String> {
        try { ready(context) } catch (e: Exception) { throw IllegalStateException("Arama başlatılamadı: ${e.message}".take(200)) }
        refresh(context, prefs)
        val req = YoutubeDLRequest("ytsearch1:$query")
            .addOption("--flat-playlist").addOption("--no-warnings").addOption("--print", "%(id)s\t%(title)s")
        val out = try { YoutubeDL.getInstance().execute(req, "apex-song-search").out } catch (e: Exception) {
            throw IllegalStateException("YouTube'da bulunamadı: " + ytdlpErrorLine(e.message))
        }
        val line = out.lineSequence().map { it.trim() }.firstOrNull { Regex("^[A-Za-z0-9_-]{11}\t").containsMatchIn(it) }
            ?: throw IllegalStateException("YouTube'da bulunamadı")
        return line.substringBefore('\t') to line.substringAfter('\t')
    }

    /** Only the sound of a YouTube video (m4a, no ffmpeg needed), into [dir]. */
    fun downloadAudio(context: Context, prefs: SharedPreferences, videoId: String, dir: File): File {
        try { ready(context) } catch (e: Exception) { throw IllegalStateException("İndirici başlatılamadı: ${e.message}".take(200)) }
        refresh(context, prefs)
        dir.deleteRecursively(); dir.mkdirs()
        val req = YoutubeDLRequest("https://www.youtube.com/watch?v=$videoId")
            .addOption("--no-playlist").addOption("-f", "ba[ext=m4a]/ba").addOption("--max-filesize", "60M")
            .addOption("--retries", "10").addOption("-o", dir.absolutePath + "/ses.%(ext)s")
        try { YoutubeDL.getInstance().execute(req, "apex-song-audio") } catch (e: Exception) {
            throw IllegalStateException("Ses indirilemedi: " + ytdlpErrorLine(e.message))
        }
        return dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") && it.length() > 4096 }?.maxByOrNull { it.length() }
            ?: throw IllegalStateException("Ses indirilemedi")
    }

    fun cancel() { try { YoutubeDL.getInstance().destroyProcessById(PROCESS_ID) } catch (_: Exception) {} }
}
