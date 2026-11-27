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
    var savedAlarmVolume: Int
        get() = p.getInt("saved_alarm", -1)
        set(v) = p.edit().putInt("saved_alarm", v).apply()
}
