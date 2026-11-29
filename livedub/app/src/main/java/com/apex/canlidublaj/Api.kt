package com.apex.canlidublaj

import android.content.Context
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ApiError(val status: Int, message: String) : Exception(message)

/** APEX server calls (same server and invite code as the APEX app; this app has its own device token). */
object Api {
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(35, TimeUnit.SECONDS).build()
    private fun url(path: String) = BuildConfig.API_BASE_URL.trimEnd('/') + path

    fun enroll(inviteCode: String, deviceName: String): String {
        val body = JSONObject().put("inviteCode", inviteCode).put("deviceName", deviceName).toString().toRequestBody(JSON)
        http.newCall(Request.Builder().url(url("/auth/enroll")).post(body).build()).execute().use { r ->
            val j = runCatching { JSONObject(r.body?.string() ?: "{}") }.getOrDefault(JSONObject())
            if (!r.isSuccessful) throw ApiError(r.code, j.optString("error", "Bağlanılamadı (HTTP ${r.code})"))
            return j.getString("token")
        }
    }

    data class Line(val text: String, val source: String, val language: String, val skipped: String)

    fun segment(token: String, wav: ByteArray, context: List<String>, sourceLang: String): Line {
        val body = JSONObject()
            .put("audio", Base64.encodeToString(wav, Base64.NO_WRAP))
            .put("mimeType", "audio/wav")
            .put("context", JSONArray(context.takeLast(4)))
        if (sourceLang.isNotEmpty()) body.put("sourceLang", sourceLang)
        val req = Request.Builder().url(url("/livedub/segment")).header("authorization", "Bearer $token").post(body.toString().toRequestBody(JSON)).build()
        http.newCall(req).execute().use { r ->
            val j = runCatching { JSONObject(r.body?.string() ?: "{}") }.getOrDefault(JSONObject())
            if (!r.isSuccessful) throw ApiError(r.code, j.optString("error", "Sunucu hatası (HTTP ${r.code})"))
            return Line(j.optString("text"), j.optString("source"), j.optString("language"), j.optString("skipped"))
        }
    }
}

data class PrepareState(val id: String, val state: String, val step: String, val progress: Double, val title: String, val error: String, val script: JSONObject?)

object FilmApi {
    /** Satır sesi (Ogg Opus; eski sunucu WAV): sunucu deposundan ya da OpenAI ile (anahtar sunucuda). Hata = ApiError. */
    fun tts(token: String, text: String, gender: String, rank: Int, emotion: String, speed: Float): ByteArray {
        val b = JSONObject().put("text", text).put("gender", if (gender == "m" || gender == "f") gender else "?").put("rank", rank.coerceIn(0, 50)).put("speed", speed.toDouble())
        if (emotion.isNotBlank()) b.put("emotion", emotion.take(40))
        val req = Request.Builder().url(url("/livedub/tts")).header("authorization", "Bearer $token").post(b.toString().toRequestBody(JSON)).build()
        ttsHttp.newCall(req).execute().use { r ->
            if (!r.isSuccessful) { val j = runCatching { JSONObject(r.body?.string() ?: "{}") }.getOrDefault(JSONObject()); throw ApiError(r.code, j.optString("error", "Ses alınamadı (HTTP ${r.code})")) }
            return r.body!!.bytes()
        }
    }
    data class LibFilm(val id: String, val title: String, val year: Int, val lines: Int, val speakers: Int)

    /** Ortak kütüphane: başkalarının hazırladığı filmler (ücretsiz). */
    fun library(token: String): List<LibFilm> {
        val req = Request.Builder().url(url("/livedub/library")).header("authorization", "Bearer $token").build()
        http.newCall(req).execute().use { r ->
            val j = runCatching { JSONObject(r.body?.string() ?: "{}") }.getOrDefault(JSONObject())
            if (!r.isSuccessful) throw ApiError(r.code, if (r.code == 404) "Kütüphane sunucuda henüz açık değil." else j.optString("error", "Sunucu hatası (HTTP ${r.code})"))
            val a = j.optJSONArray("films") ?: JSONArray()
            return (0 until a.length()).map { a.getJSONObject(it).let { f -> LibFilm(f.getString("id"), f.optString("title"), f.optInt("year"), f.optInt("lines"), f.optInt("speakers")) } }
        }
    }

    fun libraryScript(token: String, id: String): JSONObject {
        val req = Request.Builder().url(url("/livedub/library/$id")).header("authorization", "Bearer $token").build()
        http.newCall(req).execute().use { r ->
            val j = runCatching { JSONObject(r.body?.string() ?: "{}") }.getOrDefault(JSONObject())
            if (!r.isSuccessful) throw ApiError(r.code, j.optString("error", "Sunucu hatası (HTTP ${r.code})"))
            return j.getJSONObject("script")
        }
    }

    private val ttsHttp = okhttp3.OkHttpClient.Builder().callTimeout(35, java.util.concurrent.TimeUnit.SECONDS).build()

    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private fun url(path: String) = BuildConfig.API_BASE_URL.trimEnd('/') + path

    fun prepare(token: String, linkOrTitle: String, subtitle: String?, subtitleName: String?): String {
        val b = JSONObject()
        val v = linkOrTitle.trim()
        if (v.startsWith("http")) b.put("link", v) else if (v.isNotEmpty()) b.put("title", v)
        if (subtitle != null) { b.put("subtitle", subtitle); b.put("subtitleName", subtitleName ?: "film.srt") }
        val req = Request.Builder().url(url("/livedub/prepare")).header("authorization", "Bearer $token").post(b.toString().toRequestBody(JSON)).build()
        http.newCall(req).execute().use { r ->
            val j = runCatching { JSONObject(r.body?.string() ?: "{}") }.getOrDefault(JSONObject())
            if (!r.isSuccessful) throw ApiError(r.code, j.optString("error", "Sunucu hatası (HTTP ${r.code})"))
            return j.getString("id")
        }
    }

    fun status(token: String, id: String): PrepareState {
        val req = Request.Builder().url(url("/livedub/prepare/$id")).header("authorization", "Bearer $token").build()
        http.newCall(req).execute().use { r ->
            val j = runCatching { JSONObject(r.body?.string() ?: "{}") }.getOrDefault(JSONObject())
            if (!r.isSuccessful) throw ApiError(r.code, j.optString("error", "Sunucu hatası (HTTP ${r.code})"))
            return PrepareState(id, j.optString("state"), j.optString("step"), j.optDouble("progress", 0.0), j.optString("title"), j.optString("error"), j.optJSONObject("script"))
        }
    }
}

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("canli_dublaj", Context.MODE_PRIVATE)
    var token: String
        get() = p.getString("token", "") ?: ""
        set(v) = p.edit().putString("token", v).apply()
    /** Original film sound kept under the dub, percent (music and effects). */
    var bedPercent: Int
        get() = p.getInt("bed", 15)
        set(v) = p.edit().putInt("bed", v.coerceIn(0, 60)).apply()
    /** Dub voice gain, percent. */
    var dubPercent: Int
        get() = p.getInt("dub", 100)
        set(v) = p.edit().putInt("dub", v.coerceIn(30, 200)).apply()
    /** Mute the device's media volume so only this app's sound is heard (needs the separate channel). */
    var muteOriginal: Boolean
        get() = p.getBoolean("mute", true)
        set(v) = p.edit().putBoolean("mute", v).apply()
    /** true: play on the alarm channel (own volume); false: media channel. */
    var separateChannel: Boolean
        get() = p.getBoolean("separate", true)
        set(v) = p.edit().putBoolean("separate", v).apply()
    var sourceLang: String
        get() = p.getString("lang", "") ?: ""
        set(v) = p.edit().putString("lang", v).apply()
    /** Media volume saved while it is muted, restored on stop or after a crash. */
    var savedMusicVolume: Int
        get() = p.getInt("saved_music", -1)
        set(v) = p.edit().putInt("saved_music", v).apply()
    /** Film app volume while the prepared dub plays, percent of what it was (owner: a third). */
    var filmPercent: Int
        get() = p.getInt("film_pct", 33)
        set(v) = p.edit().putInt("film_pct", v.coerceIn(10, 100)).apply()
    /** Shift of the dub against the film, ms (+ = later). */
    var offsetMs: Int
        get() = p.getInt("offset", 0)
        set(v) = p.edit().putInt("offset", v.coerceIn(-30_000, 30_000)).apply()
    /** Preparations still running on the server. */
    var pendingJobs: Set<String>
        get() = p.getStringSet("pending", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("pending", v).apply()
    var savedAlarmVolume: Int
        get() = p.getInt("saved_alarm", -1)
        set(v) = p.edit().putInt("saved_alarm", v).apply()
}
