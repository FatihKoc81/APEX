package com.apex.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * "GitHub'a Bağlan" (owner request 2026-12-12). The drawer row asks the server for GitHub's OAuth page,
 * GitHub sends the owner back to the server, the server answers with `apex://github?t=<sealed>`.
 * Only the sealed blob is stored here (the server alone can open it); it is sent as `x-apex-github`
 * on API requests so the link survives server restarts. No model ever sees the GitHub token.
 */
object GithubLink {
    private const val PREF = "apex_github"
    @Volatile var sealed: String? = null
        private set
    val login = mutableStateOf<String?>(null)
    val connected = mutableStateOf(false)

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        sealed = p.getString("sealed", null)
        login.value = p.getString("login", null)
        connected.value = sealed != null
    }

    /** OkHttp: adds the sealed link to requests for the APEX API only. */
    val interceptor = Interceptor { chain ->
        val req = chain.request()
        val s = sealed
        if (s != null && req.url.toString().startsWith(BuildConfig.API_BASE_URL.trimEnd('/')))
            chain.proceed(req.newBuilder().header("x-apex-github", s).build())
        else chain.proceed(req)
    }

    /** Handles `apex://github?t=…` from the server's callback page. Returns true if it was ours. */
    fun handleIntent(act: Activity, intent: Intent?): Boolean {
        val data = intent?.data ?: return false
        if (data.scheme != "apex" || data.host != "github") return false
        val t = data.getQueryParameter("t")?.takeIf { it.startsWith("ghl1.") } ?: return true
        act.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("sealed", t).apply()
        sealed = t; connected.value = true
        Toast.makeText(act, "GitHub bağlandı ✓", Toast.LENGTH_LONG).show()
        refreshStatus(act, act.getSharedPreferences("apex_device_auth", Context.MODE_PRIVATE).getString("device_token", "") ?: "")
        return true
    }

    /** Drawer row: open GitHub's authorize page in the browser. */
    fun connect(act: Activity, deviceToken: String) {
        if (deviceToken.isBlank()) { Toast.makeText(act, "Önce bu cihazı yetkilendir.", Toast.LENGTH_LONG).show(); return }
        Toast.makeText(act, "GitHub açılıyor…", Toast.LENGTH_SHORT).show()
        Thread {
            val msg: String? = try {
                val req = Request.Builder().url(apiUrl("/auth/github/link")).header("Authorization", "Bearer $deviceToken")
                    .post("{}".toRequestBody(JSON_TYPE)).build()
                http.newCall(req).execute().use { r ->
                    val j = JSONObject(r.body?.string().orEmpty().ifBlank { "{}" })
                    val url = j.optString("url")
                    if (r.isSuccessful && url.startsWith("https://github.com/")) {
                        act.runOnUiThread { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }; null
                    } else j.optString("error").ifBlank { "GitHub bağlantısı başlatılamadı (HTTP ${r.code})." }
                }
            } catch (e: Exception) { "Sunucuya ulaşılamadı: ${e.message}" }
            if (msg != null) act.runOnUiThread { Toast.makeText(act, msg, Toast.LENGTH_LONG).show() }
        }.start()
    }

    /** Eklentiler → "Bağlantıyı kes": drop the sealed link kept on this phone. */
    fun forget(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove("sealed").remove("login").apply()
        sealed = null; login.value = null; connected.value = false
    }

    fun refreshStatus(ctx: Context, deviceToken: String) {
        if (deviceToken.isBlank()) return
        Thread {
            try {
                val req = Request.Builder().url(apiUrl("/auth/github/status")).header("Authorization", "Bearer $deviceToken").get().build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@use
                    val j = JSONObject(r.body?.string().orEmpty())
                    val name = j.optString("login").takeIf { it.isNotBlank() && it != "null" }
                    connected.value = j.optBoolean("connected")
                    if (name != null) {
                        login.value = name
                        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("login", name).apply()
                    }
                }
            } catch (_: Exception) {}
        }.start()
    }
}
