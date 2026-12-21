package com.apex.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.Base64
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import okhttp3.Interceptor
import org.json.JSONObject

/**
 * Eklentiler beyond GitHub (owner 2026-12-20: "Bunlar niye bekliyor. Onları da aç."): Gmail, Google Takvim, Google Drive, Slack.
 * Signing in happens on Google's / Slack's own page; the server answers `apex://link?c=<id>&t=<sealed>`. Only those sealed
 * blobs are stored here (the server alone can open them); all of them ride in `x-apex-links` on API requests, so a link
 * survives server restarts. No model ever sees a token. Removing a blob here (Bağlantıyı kes) disconnects it.
 */
object Links {
    private const val PREF = "apex_links"
    private val ids = listOf("gmail", "google_calendar", "google_drive", "slack")
    private val blobs = mutableMapOf<String, String>()
    @Volatile private var header: String? = null
    /** Bumped on every change, so open screens reload. */
    val version = mutableStateOf(0)

    private fun rebuild() {
        header = if (blobs.isEmpty()) Base64.encodeToString("{}".toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        else Base64.encodeToString(JSONObject(blobs as Map<*, *>).toString().toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        version.value++
    }

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        blobs.clear()
        ids.forEach { id -> p.getString(id, null)?.let { blobs[id] = it } }
        rebuild()
    }

    val interceptor = Interceptor { chain ->
        val req = chain.request()
        val h = header
        if (h != null && req.url.toString().startsWith(BuildConfig.API_BASE_URL.trimEnd('/')))
            chain.proceed(req.newBuilder().header("x-apex-links", h).build())
        else chain.proceed(req)
    }

    /** `apex://link?c=gmail&t=apl1.…` from the server's callback page. Returns true if it was ours. */
    fun handleIntent(act: Activity, intent: Intent?): Boolean {
        val data = intent?.data ?: return false
        if (data.scheme != "apex" || data.host != "link") return false
        val id = data.getQueryParameter("c")?.takeIf { it in ids } ?: return true
        val t = data.getQueryParameter("t")?.takeIf { it.startsWith("apl1.") } ?: return true
        act.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(id, t).apply()
        blobs[id] = t; rebuild()
        val name = when (id) { "gmail" -> "Gmail"; "google_calendar" -> "Google Takvim"; "google_drive" -> "Google Drive"; else -> "Slack" }
        Toast.makeText(act, "$name bağlandı ✓", Toast.LENGTH_LONG).show()
        return true
    }

    fun forget(ctx: Context, id: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove(id).apply()
        blobs.remove(id); rebuild()
    }
}
