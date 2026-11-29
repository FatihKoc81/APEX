package com.apex.canlidublaj

import android.content.Context
import org.json.JSONObject
import java.io.File

data class FilmLine(val s: Long, val e: Long, val t: String, val sp: String, val g: String, val d: String = "")
data class Film(val id: String, val title: String, val year: Int, val sourceLanguage: String, val lines: List<FilmLine>, val speakers: List<Pair<String, String>>)
data class FilmInfo(val id: String, val title: String, val lines: Int, val speakers: Int)

/** Prepared dub scripts, kept on the device (the server forgets them). */
object FilmStore {
    private fun dir(ctx: Context) = File(ctx.filesDir, "films").apply { mkdirs() }

    fun save(ctx: Context, id: String, script: JSONObject) { File(dir(ctx), "$id.json").writeText(script.toString()) }
    fun delete(ctx: Context, id: String) { File(dir(ctx), "$id.json").delete(); sesDir(ctx, id).deleteRecursively() }
    /** İnen satır sesleri: film silinene kadar telefonda kalır, internet ve ücret gerekmez. */
    fun sesDir(ctx: Context, id: String) = File(ctx.filesDir, "ses/$id")
    fun has(ctx: Context, id: String) = File(dir(ctx), "$id.json").exists()

    fun list(ctx: Context): List<FilmInfo> = dir(ctx).listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        .sortedByDescending { it.lastModified() }
        .mapNotNull { f -> runCatching { val j = JSONObject(f.readText()); FilmInfo(f.nameWithoutExtension, j.optString("title"), j.optJSONArray("lines")?.length() ?: 0, j.optJSONArray("speakers")?.length() ?: 0) }.getOrNull() }

    fun load(ctx: Context, id: String): Film? = runCatching { parse(id, JSONObject(File(dir(ctx), "$id.json").readText())) }.getOrNull()

    fun parse(id: String, j: JSONObject): Film {
        val arr = j.getJSONArray("lines")
        val lines = (0 until arr.length()).map { k -> arr.getJSONObject(k).let { FilmLine(it.getLong("s"), it.getLong("e"), it.getString("t"), it.optString("sp", "?"), it.optString("g", "?"), it.optString("d", "")) } }
            .sortedBy { it.s }
        val sp = j.optJSONArray("speakers")
        val speakers = if (sp == null) emptyList() else (0 until sp.length()).map { k -> sp.getJSONObject(k).let { it.getString("name") to it.optString("g", "?") } }
        return Film(id, j.optString("title"), j.optInt("year"), j.optString("sourceLanguage"), lines, speakers)
    }
}
