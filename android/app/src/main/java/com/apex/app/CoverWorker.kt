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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Owner 2026-12-15 ("Bir şarkıya bir defa dokunacağım. Sonra otomatik olarak APEX benim sesimle şarkıyı okuyacak. Müziği de
 * alacak şarkıdan. Ve telefona otomatik olarak kaydedecek. Şiirler için de aynısını yap youtube için"): one tap enqueues this
 * worker; it runs in the background (also with the app closed): the song's / poem recitation's sound comes from YouTube on the
 * phone (search + audio only, nothing shown), `POST /voice/cover` has Modal split vocals/music and turn the vocals into the
 * owner's trained clone, the MP3 is saved to Music/APEX and a notification says so. A poem without a matching YouTube
 * recitation (or when that fails) is read from its text in the owner's voice (`/voice/read`), as before.
 */
class CoverWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        VoiceStylePref.load(ctx)
        val kind = inputData.getString("kind") ?: return Result.failure()      // song | poem | text | file
        val key = inputData.getString("key") ?: return Result.failure()
        val title = inputData.getString("title") ?: ""
        val artist = inputData.getString("artist") ?: ""
        val style = inputData.getString("style") ?: "auto"     // "Sesim" (owner 2026-12-20), only for kind "file"
        val token = ctx.getSharedPreferences("apex_device_auth", Context.MODE_PRIVATE).getString("device_token", "") ?: ""
        if (token.isBlank()) return Result.failure()
        val st = state(ctx)
        if (runAttemptCount > 25) return fail(ctx, key, title, "çok uzun sürdü")
        val dir = File(ctx.filesDir, "cover/" + key.hashCode().toUInt().toString(16))
        try {
            if (kind != "text" && st.getString("text_$key", null) == null) {
                var job = st.getString("job_$key", null)
                if (job == null) {
                    val audio = try { fetchAudio(ctx, kind, title, artist, dir) } catch (e: Exception) {
                        if (kind == "poem") { st.edit().putString("text_$key", "1").apply(); null } else throw e
                    }
                    if (audio != null) {
                        job = try { upload(token, audio, if (kind == "file") style else null) } catch (e: ApiException) {
                            if (kind == "poem" && e.status in 400..499 && e.status != 401) { st.edit().putString("text_$key", "1").apply(); null }
                            else if (e.status in 400..499) return fail(ctx, key, title, e.message ?: "olmadı") else throw e
                        }
                        if (job != null) st.edit().putString("job_$key", job).apply()
                    }
                }
                if (job != null) {
                    val until = System.currentTimeMillis() + 8 * 60_000L
                    while (System.currentTimeMillis() < until) {
                        val mp3 = try { poll(token, job, key) } catch (e: ApiException) {
                            st.edit().remove("job_$key").apply()
                            if (kind == "poem") { st.edit().putString("text_$key", "1").apply(); null }
                            else return fail(ctx, key, title, e.message ?: "olmadı")
                        }
                        if (mp3 != null) return done(ctx, kind, key, title, artist, mp3, dir)
                        if (st.getString("text_$key", null) != null) break
                        delay(60_000)   // owner 2026-12-18: once a minute
                    }
                    if (st.getString("text_$key", null) == null) return Result.retry()
                }
            }
            // Poem / own text from its words, piece by piece (pieces kept on disk, so a stopped worker resumes).
            val text = File(dir.parentFile, dir.name + ".txt").takeIf { it.exists() }?.readText() ?: return fail(ctx, key, title, "metin yok")
            val pieces = poemChunks(text, 320)
            val pdir = File(dir.parentFile, dir.name + "-parca").apply { mkdirs() }
            val out = ByteArrayOutputStream()
            pieces.forEachIndexed { i, t ->
                val f = File(pdir, "$i.mp3")
                if (!f.exists()) f.writeBytes(readPiece(token, t, "siir"))
                val b = f.readBytes()
                out.write(if (i == 0) b else stripId3(b))
            }
            pdir.deleteRecursively()
            return done(ctx, kind, key, title, artist, out.toByteArray(), dir)
        } catch (e: ApiException) {
            if (e.status == 401) return Result.failure()
            // Owner 2026-12-20: no endless "Hazırlanıyor…" when the server says the feature is not there.
            if (e.code == "fallback_unavailable" && runAttemptCount >= 2) return fail(ctx, key, title, e.message ?: "sunucu hazır değil")
            if (e.status in 400..499 && e.status != 429) return fail(ctx, key, title, e.message ?: "olmadı")
            return Result.retry()
        } catch (e: Exception) {
            return if (runAttemptCount < 3) Result.retry() else fail(ctx, key, title, e.message ?: "olmadı")
        }
    }

    private fun fetchAudio(ctx: Context, kind: String, title: String, artist: String, dir: File): File {
        // "S" (owner 2026-12-18): the phone's own audio file, copied in when the job was started.
        if (kind == "file") return File(dir.parentFile, dir.name + "-yt").listFiles()?.firstOrNull { it.isFile && it.length() > 4096 }
            ?: throw IllegalStateException("Ses dosyası bulunamadı")
        val prefs = ctx.getSharedPreferences("apex_device_auth", Context.MODE_PRIVATE)
        val query = if (kind == "song") "$artist $title official audio" else "$title $artist şiir"
        val (id, ytTitle) = PhoneDownload.searchYoutube(ctx, prefs, query)
        // A poem must really be on YouTube: the video title has to carry the poem's title words.
        if (kind == "poem" && !titleMatches(title, ytTitle)) throw IllegalStateException("YouTube'da bu şiir yok")
        return PhoneDownload.downloadAudio(ctx, prefs, id, File(dir.parentFile, dir.name + "-yt"))
    }

    private fun upload(token: String, audio: File, style: String?): String {
        val path = if (style != null) "/voice/cover?style=" + SesStyle.of(style) else "/voice/cover"
        val req = Request.Builder().url(apiUrl(path)).header("Authorization", "Bearer $token")
            .post(audio.asRequestBody("audio/mp4".toMediaType())).build()
        return coverHttp.newCall(req).execute().use { r ->
            val raw = r.body?.string() ?: "{}"
            if (!r.isSuccessful) throw readError(r.code, raw)
            JSONObject(raw).getString("id")
        }.also { audio.parentFile?.deleteRecursively() }
    }

    /** null while Modal still works on it. */
    private fun poll(token: String, job: String, key: String): ByteArray? {
        val req = Request.Builder().url(apiUrl("/voice/cover/$job")).header("Authorization", "Bearer $token").get().build()
        return coverHttp.newCall(req).execute().use { r ->
            if (r.code == 202) return@use null
            if (!r.isSuccessful) throw readError(r.code, r.body?.string() ?: "")
            r.header("x-apex-style")?.takeIf { it.isNotBlank() }?.let { st ->
                SesStyle.remember(applicationContext, key, st, r.header("x-apex-style-auto") == "1")
            }
            r.body!!.bytes()
        }
    }

    private fun done(ctx: Context, kind: String, key: String, title: String, artist: String, mp3: ByteArray, dir: File): Result {
        val prefix = when (kind) { "song" -> "Sarki-"; "file" -> "Sesim-"; else -> "Siir-" }
        val name = prefix + safe("$artist $title").ifBlank { "ses" } + "-" + System.currentTimeMillis() / 1000 + ".mp3"
        val folder = when (kind) { "song" -> "Music/APEX/Şarkılar"; "file" -> SES_FOLDER; else -> "Music/APEX" }
        val uri = saveToMusic(ctx, name, mp3, folder)
        when (kind) { "song" -> SavedSongs.put(ctx, key, uri); "file" -> SavedVoices.put(ctx, key, uri); else -> SavedPoems.putKey(ctx, key, uri) }
        state(ctx).edit().remove("job_$key").remove("text_$key").apply()
        File(dir.parentFile, dir.name + ".txt").delete()
        val used = if (kind == "file") SesStyle.usedLabel(ctx, key)?.let { " · $it" } ?: "" else ""
        notify(ctx, key, "Senin sesinle kaydedildi", "$title · " + when (kind) { "song" -> "Müzik/APEX/Şarkılar"; "file" -> "Müzik/APEX/Sesim (MP3)$used"; else -> "Müzik/APEX" })
        return Result.success()
    }

    private fun fail(ctx: Context, key: String, title: String, why: String): Result {
        state(ctx).edit().remove("job_$key").remove("text_$key").apply()
        notify(ctx, key, "Hazırlanamadı: $title", why.take(120))
        return Result.failure()
    }

    private fun notify(ctx: Context, key: String, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Senin sesinle şarkı / şiir", NotificationManager.IMPORTANCE_DEFAULT))
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = open?.let { android.app.PendingIntent.getActivity(ctx, key.hashCode(), it, android.app.PendingIntent.FLAG_IMMUTABLE) }
        val n = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title).setContentText(text).setAutoCancel(true).apply { if (pi != null) setContentIntent(pi) }.build()
        runCatching { nm.notify(key.hashCode(), n) }
    }

    companion object {
        private const val CHANNEL = "cover_done"
        const val TAG = "apex-cover"
        const val SES_FOLDER = "Music/APEX/Sesim"
        private val coverHttp by lazy { http.newBuilder().writeTimeout(15, TimeUnit.MINUTES).readTimeout(3, TimeUnit.MINUTES).callTimeout(20, TimeUnit.MINUTES).build() }
        private fun state(ctx: Context) = ctx.getSharedPreferences("apex_covers", Context.MODE_PRIVATE)

        private fun safe(s: String): String {
            val tr = mapOf('ç' to 'c', 'ğ' to 'g', 'ı' to 'i', 'ö' to 'o', 'ş' to 's', 'ü' to 'u', 'Ç' to 'C', 'Ğ' to 'G', 'İ' to 'I', 'Ö' to 'O', 'Ş' to 'S', 'Ü' to 'U')
            return s.map { tr[it] ?: it }.joinToString("").replace(Regex("[^A-Za-z0-9 ]"), "").trim().replace(Regex("\\s+"), "-").take(60)
        }

        internal fun titleMatches(title: String, ytTitle: String): Boolean {
            val tr = java.util.Locale("tr", "TR")
            fun words(s: String) = s.lowercase(tr).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }
            val want = words(title).filterNot { it in setOf("son", "ilk", "bölüm") }
            if (want.isEmpty()) return false
            val have = words(ytTitle).toSet()
            return want.count { it in have } * 10 >= want.size * 6
        }

        /**
         * "S" (owner 2026-12-18: "telefondaki müziği (M4A) benim sesimle çevirsin, MP3 olarak kaydetsin"): copies the picked file
         * into the app (the picker's permission ends with the screen) and starts the same background job; the result is an MP3.
         */
        fun enqueueFile(ctx: Context, uri: android.net.Uri, title: String, style: String = SesStyle.AUTO): String {
            val key = "file:" + title + "|" + System.currentTimeMillis()
            val dir = File(ctx.filesDir, "cover/" + key.hashCode().toUInt().toString(16) + "-yt")
            dir.deleteRecursively(); dir.mkdirs()
            val ext = title.substringAfterLast('.', "m4a").lowercase().takeIf { it.length in 2..4 && it.all(Char::isLetterOrDigit) } ?: "m4a"
            val out = File(dir, "ses.$ext")
            val input = ctx.contentResolver.openInputStream(uri) ?: throw IllegalStateException("Dosya açılamadı")
            input.use { inp -> out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var total = 0L
                while (true) { val n = inp.read(buf); if (n < 0) break; total += n
                    if (total > 60L * 1024 * 1024) { dir.deleteRecursively(); throw IllegalStateException("Dosya 60 MB'tan büyük") }
                    o.write(buf, 0, n) }
            } }
            if (out.length() <= 4096) { dir.deleteRecursively(); throw IllegalStateException("Ses dosyası boş") }
            enqueue(ctx, "file", key, title.substringBeforeLast('.'), "", style = SesStyle.of(style))
            return key
        }

        /**
         * Durdur / Sil (owner 2026-12-20: "Sil ve durdur seçeneği yok"): stops the background job and the GPU job behind it;
         * [remove] also takes it off the list (a saved MP3 stays in Music/APEX).
         */
        fun stop(ctx: Context, key: String) {
            WorkManager.getInstance(ctx).cancelUniqueWork("cover-$key")
            val st = state(ctx)
            val job = st.getString("job_$key", null)
            st.edit().remove("job_$key").remove("text_$key").apply()
            File(ctx.filesDir, "cover/" + key.hashCode().toUInt().toString(16) + "-yt").deleteRecursively()
            val token = ctx.getSharedPreferences("apex_device_auth", Context.MODE_PRIVATE).getString("device_token", "") ?: ""
            if (job != null && token.isNotBlank()) Thread {
                runCatching {
                    http.newCall(Request.Builder().url(apiUrl("/voice/cover/$job/cancel")).header("Authorization", "Bearer $token")
                        .post("{}".toRequestBody(JSON_TYPE)).build()).execute().close()
                }
            }.start()
        }

        fun remove(ctx: Context, key: String) {
            stop(ctx, key)
            val st = state(ctx)
            st.edit().putStringSet("hidden", (st.getStringSet("hidden", emptySet()) ?: emptySet()) + key).remove("style_$key").apply()
        }

        fun hidden(ctx: Context): Set<String> = state(ctx).getStringSet("hidden", emptySet()) ?: emptySet()

        /** One tap: the job runs by itself; WorkManager keeps one job per song/poem. */
        fun enqueue(ctx: Context, kind: String, key: String, title: String, artist: String, text: String? = null, style: String = SesStyle.AUTO) {
            if (text != null) {
                val f = File(ctx.filesDir, "cover/" + key.hashCode().toUInt().toString(16) + ".txt")
                f.parentFile?.mkdirs(); f.writeText(text)
            }
            if (kind == "text") state(ctx).edit().putString("text_$key", "1").apply()
            val req = OneTimeWorkRequestBuilder<CoverWorker>()
                .setInputData(workDataOf("kind" to kind, "key" to key, "title" to title, "artist" to artist, "style" to style))
                .addTag(TAG).addTag("$TAG:$key")
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("cover-$key", ExistingWorkPolicy.KEEP, req)
        }
    }
}

/** Songs saved in the owner's voice (prefs `apex_songs` → `saved`, key → MediaStore uri). */
internal object SavedSongs {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("apex_songs", Context.MODE_PRIVATE)
    fun load(ctx: Context): Map<String, android.net.Uri> = try {
        val o = JSONObject(prefs(ctx).getString("saved", "{}") ?: "{}")
        o.keys().asSequence().associateWith { android.net.Uri.parse(o.getString(it)) }
    } catch (_: Exception) { emptyMap() }
    fun put(ctx: Context, key: String, uri: android.net.Uri) {
        val o = JSONObject(); (load(ctx) + (key to uri)).forEach { (k, v) -> o.put(k, v.toString()) }
        prefs(ctx).edit().putString("saved", o.toString()).apply()
    }
    fun remove(ctx: Context, key: String) {
        val o = JSONObject(); (load(ctx) - key).forEach { (k, v) -> o.put(k, v.toString()) }
        prefs(ctx).edit().putString("saved", o.toString()).apply()
    }
    /** Owner 2026-12-15 ("Telefondan sildim … izin vermiyor"): a recording deleted from the phone no longer counts as saved. */
    fun loadExisting(ctx: Context): Map<String, android.net.Uri> {
        val all = load(ctx)
        val gone = all.filter { (_, u) -> !exists(ctx, u) }.keys
        gone.forEach { remove(ctx, it) }
        return all - gone
    }
    private fun exists(ctx: Context, u: android.net.Uri): Boolean = try {
        ctx.contentResolver.openFileDescriptor(u, "r")?.use { true } ?: false
    } catch (_: Exception) { false }
    /** "Sil": deletes the MP3 (when the app still owns it) and the saved mark, so the song can be made again. */
    fun delete(ctx: Context, key: String) {
        load(ctx)[key]?.let { u -> try { ctx.contentResolver.delete(u, null, null) } catch (_: Exception) { } }
        remove(ctx, key)
        WorkManager.getInstance(ctx).pruneWork()
    }
}

/** "S" recordings in the owner's voice (prefs `apex_voices` → `saved`, key → MediaStore uri). */
internal object SavedVoices {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("apex_voices", Context.MODE_PRIVATE)
    fun load(ctx: Context): Map<String, android.net.Uri> = try {
        val o = JSONObject(prefs(ctx).getString("saved", "{}") ?: "{}")
        o.keys().asSequence().associateWith { android.net.Uri.parse(o.getString(it)) }
    } catch (_: Exception) { emptyMap() }
    fun put(ctx: Context, key: String, uri: android.net.Uri) {
        val o = JSONObject(); (load(ctx) + (key to uri)).forEach { (k, v) -> o.put(k, v.toString()) }
        prefs(ctx).edit().putString("saved", o.toString()).apply()
    }
}
