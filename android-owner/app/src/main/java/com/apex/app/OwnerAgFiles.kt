package com.apex.app

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import java.io.File
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Owner, 2026-12-25: "Gravity dosyayı indir seçeneği olmasın. Direkt indirsin download klasörüne. Sürekli böyle olsun."
 * Every finished job's own file goes to the phone's Download folder once, whether APEX is open or not.
 */
internal object OwnerAgFiles {
    enum class Kind { SAVED, NONE, FOREIGN, FAILED, OLD }
    data class Entry(val kind: Kind, val name: String = "", val uri: String = "", val sha: String = "", val reason: String = "", val tries: Int = 0)
    private const val PREFS = "apex_owner_antigravity_files"
    private const val MAX_TRIES = 8
    private val lock = Mutex()
    val entries = MutableStateFlow<Map<String, Entry>>(emptyMap())
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    internal fun encode(all: Map<String, Entry>): String = JSONObject().apply {
        all.entries.toList().takeLast(60).forEach { (id, e) -> put(id, JSONObject().put("k", e.kind.name).put("n", e.name).put("u", e.uri).put("s", e.sha).put("r", e.reason).put("t", e.tries)) }
    }.toString()
    internal fun decode(raw: String?): Map<String, Entry> = runCatching {
        val j = JSONObject(raw.orEmpty())
        j.keys().asSequence().associateWith { id -> j.getJSONObject(id).let { Entry(Kind.valueOf(it.getString("k")), it.optString("n"), it.optString("u"), it.optString("s"), it.optString("r"), it.optInt("t")) } }
    }.getOrDefault(emptyMap())
    private fun load(c: Context): Map<String, Entry> = decode(prefs(c).getString("jobs", null)).also { if (entries.value != it) entries.value = it }
    private fun put(c: Context, id: String, e: Entry) {
        val all = LinkedHashMap(load(c)); all.remove(id); all[id] = e
        prefs(c).edit().putString("jobs", encode(all)).commit(); entries.value = all
    }

    /** Which jobs still need their file. Jobs that ended before this version existed are left alone. */
    internal fun due(jobs: List<OwnerAgJob>, known: Map<String, Entry>): List<OwnerAgJob> =
        jobs.filter { it.hasFile && known[it.id].let { e -> e == null || (e.kind == Kind.FAILED && e.tries < MAX_TRIES) } }

    /** Null when the archive can be this job's; otherwise why it is not saved. The agent stamps files in UTC. */
    internal fun notOwn(newest: Long?, sha: String, job: OwnerAgJob, known: Map<String, Entry>): String? = when {
        known.any { it.key != job.id && it.value.kind == Kind.SAVED && it.value.sha == sha } -> "Bu iş yeni dosya üretmedi; gelen dosya önceki işin dosyasıyla aynı."
        newest != null && job.createdAt > 0 && newest < job.createdAt - 10 * 60_000L -> "Bu iş yeni dosya üretmedi; çalışma alanındaki dosya daha eski bir işten."
        else -> null
    }
    internal fun newestEntry(zip: File): Long? {
        var newest: Long? = null
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            var n = 0
            while (n++ < 20000) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory) { val t = runCatching { (e.timeLocal as LocalDateTime).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull(); if (t != null && t > (newest ?: Long.MIN_VALUE)) newest = t }
            }
        }
        return newest
    }

    suspend fun saveFinished(context: Context, api: OwnerTestApi, session: OwnerTestSession, jobs: List<OwnerAgJob>) = lock.withLock {
        withContext(Dispatchers.IO) {
            val p = prefs(context)
            if (!p.getBoolean("started", false)) {
                jobs.filter { !it.polled }.forEach { put(context, it.id, Entry(Kind.OLD)) }
                p.edit().putBoolean("started", true).commit()
            }
            for (job in due(jobs, load(context))) save(context, api, session, job)
        }
    }
    suspend fun again(context: Context, api: OwnerTestApi, session: OwnerTestSession, job: OwnerAgJob) = lock.withLock { withContext(Dispatchers.IO) { save(context, api, session, job) } }

    private suspend fun save(context: Context, api: OwnerTestApi, session: OwnerTestSession, job: OwnerAgJob) {
        val known = load(context); val tries = (known[job.id]?.takeIf { it.kind == Kind.FAILED }?.tries ?: 0) + 1
        var temp: File? = null
        val entry = try {
            val name = ownerAgFileName(job)
            val file = File(api.downloadAntigravityZip(context, session, job.id, name).path); temp = file
            val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            val foreign = notOwn(newestEntry(file), sha, job, known)
            if (foreign != null) Entry(Kind.FOREIGN, reason = foreign)
            else Entry(Kind.SAVED, name, toDownloads(context, file, name).toString(), sha)
        } catch (e: CancellationException) { throw e } catch (e: OwnerHttpError) {
            if (e.code == "antigravity_no_file" || e.code == "antigravity_file_too_large" || e.code == "antigravity_key_changed") Entry(Kind.NONE, reason = ownerAgErrorText(e.code).orEmpty())
            else Entry(Kind.FAILED, reason = ownerAgFailure(e), tries = tries)
        } catch (_: java.io.IOException) { Entry(Kind.FAILED, reason = "İnternet veya telefonun depolaması izin vermedi.", tries = tries) }
        catch (_: Exception) { Entry(Kind.FAILED, reason = "Dosya telefona kaydedilemedi.", tries = tries) }
        finally { temp?.delete() }
        put(context, job.id, entry)
    }

    /** Straight into Download, no subfolder. */
    internal fun toDownloads(context: Context, source: File, name: String, mime: String = "application/zip"): Uri {
        if (Build.VERSION.SDK_INT < 29) {
            val dir = checkNotNull(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)); val out = File(dir, name)
            source.copyTo(out, overwrite = true); return androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".paylas", out)
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS); put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            checkNotNull(resolver.openOutputStream(uri)).use { out -> source.inputStream().use { it.copyTo(out) } }
            values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0); resolver.update(uri, values, null, null)
            return uri
        } catch (e: Exception) { runCatching { resolver.delete(uri, null, null) }; throw e }
    }

    /** Opens the saved file; without an app for it, the phone's download list. */
    fun open(context: Context, e: Entry) {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(e.uri), "application/zip").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(view) }.recoverCatching { context.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Toast.makeText(context, "Dosya İndirilenler klasöründe: " + e.name, Toast.LENGTH_LONG).show() }
    }
}
