package com.apex.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Eklentiler (owner 2026-12-20: "Tıpkı sana eklediğimiz gibi eklentiler ekleyebilelim. İlk başta da github. Bağlı değilse."):
 * every service APEX can use on the owner's behalf, its state and a Bağlan / Bağlantıyı kes button. The list comes from the
 * server (GET /connectors), so a new extension shows up here without a new APK. Signing in happens on the service's own page.
 */
data class ExtensionInfo(
    val id: String, val name: String, val description: String, val state: String,
    val account: String?, val connect: String, val canDisconnect: Boolean, val note: String?,
)

private fun parseExtensions(raw: String): List<ExtensionInfo> {
    val arr = JSONObject(raw).optJSONArray("connectors") ?: return emptyList()
    return (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        ExtensionInfo(
            id = o.optString("id"), name = o.optString("name"), description = o.optString("description"),
            state = o.optString("state"), account = o.optString("account").takeIf { !o.isNull("account") && it.isNotBlank() },
            connect = o.optString("connect"), canDisconnect = o.optBoolean("canDisconnect"),
            note = o.optString("note").takeIf { o.has("note") && !o.isNull("note") && it.isNotBlank() },
        )
    }
}

@Composable
fun ExtensionsDialog(activity: Activity, deviceToken: String, onEnroll: () -> Unit, onDismiss: () -> Unit) {
    var list by remember { mutableStateOf<List<ExtensionInfo>?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(reload, deviceToken, GithubLink.connected.value, Links.version.value) {
        if (deviceToken.isBlank()) { error = "Önce bu cihazı yetkilendir."; return@LaunchedEffect }
        Thread {
            try {
                val req = Request.Builder().url(apiUrl("/connectors")).header("Authorization", "Bearer $deviceToken").get().build()
                http.newCall(req).execute().use { r ->
                    val raw = r.body?.string().orEmpty()
                    if (!r.isSuccessful) throw Exception(runCatching { JSONObject(raw).optString("error") }.getOrNull()?.ifBlank { null } ?: "HTTP ${r.code}")
                    val parsed = parseExtensions(raw)
                    activity.runOnUiThread { list = parsed; error = "" }
                }
            } catch (e: Exception) { activity.runOnUiThread { error = "Eklentiler alınamadı: ${e.message}" } }
        }.start()
    }

    fun connect(ext: ExtensionInfo) {
        busy = ext.id
        Thread {
            val msg: String? = try {
                val req = Request.Builder().url(apiUrl("/connectors/${ext.id}/connect")).header("Authorization", "Bearer $deviceToken")
                    .post("{}".toRequestBody(JSON_TYPE)).build()
                http.newCall(req).execute().use { r ->
                    val j = JSONObject(r.body?.string().orEmpty().ifBlank { "{}" })
                    val url = j.optString("url")
                    if (r.isSuccessful && url.startsWith("https://")) {
                        activity.runOnUiThread { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }; null
                    } else j.optString("error").ifBlank { "${ext.name} bağlantısı başlatılamadı (HTTP ${r.code})." }
                }
            } catch (e: Exception) { "Sunucuya ulaşılamadı: ${e.message}" }
            activity.runOnUiThread { busy = null; if (msg != null) Toast.makeText(activity, msg, Toast.LENGTH_LONG).show() }
        }.start()
    }

    fun disconnect(ext: ExtensionInfo) {
        busy = ext.id
        Thread {
            val ok = try {
                val req = Request.Builder().url(apiUrl("/connectors/${ext.id}/disconnect")).header("Authorization", "Bearer $deviceToken")
                    .post("{}".toRequestBody(JSON_TYPE)).build()
                http.newCall(req).execute().use { it.isSuccessful }
            } catch (_: Exception) { false }
            activity.runOnUiThread {
                busy = null
                if (ok && ext.id == "github") GithubLink.forget(activity)
                if (ok && ext.id != "github") Links.forget(activity, ext.id)
                Toast.makeText(activity, if (ok) "${ext.name} bağlantısı kesildi." else "Bağlantı kesilemedi, tekrar dene.", Toast.LENGTH_LONG).show()
                reload++
            }
        }.start()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Eklentiler") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Bağlı eklentileri Kimi ve ekibi tek emrinle kullanır. Giriş, servisin kendi sayfasında yapılır; şifren APEX'e gelmez.",
                    color = TextMuted, fontSize = 12.sp)
                val l = list
                when {
                    error.isNotBlank() -> Text(error, color = ErrorRed, fontSize = 13.sp)
                    l == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = TextMuted, strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
                        Text("Yükleniyor…", color = TextMuted, fontSize = 13.sp)
                    }
                    else -> {
                        val ready = l.filter { it.state != "coming_soon" }
                        val soon = l.filter { it.state == "coming_soon" }
                        ready.forEach { ext -> ExtensionCard(ext, busy == ext.id, { connect(ext) }, { disconnect(ext) }) }
                        if (soon.isNotEmpty()) {
                            Text("Yakında", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                            soon.forEach { ext -> ExtensionCard(ext, false, {}, {}) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Kapat") } },
        dismissButton = { if (deviceToken.isBlank()) TextButton(onClick = onEnroll) { Text("YETKİLENDİR") } else TextButton(onClick = { list = null; reload++ }) { Text("YENİLE") } },
    )
}

@Composable
private fun ExtensionCard(ext: ExtensionInfo, busy: Boolean, onConnect: () -> Unit, onDisconnect: () -> Unit) {
    val (stateText, stateColor) = when (ext.state) {
        "connected" -> ("Bağlı" + (ext.account?.let { " • $it" } ?: "")) to Color(0xFF48D597)
        "not_connected" -> "Bağlı değil" to Color(0xFFF2B84B)
        "unavailable" -> "Sunucuda ayar eksik" to ErrorRed
        else -> "Yakında" to TextMuted
    }
    Column(Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(14.dp)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ext.name, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(stateText, color = stateColor, fontSize = 12.sp)
        }
        Text(ext.description, color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        ext.note?.let { Text(it, color = TextMuted.copy(alpha = 0.8f), fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp)) }
        if (ext.state != "coming_soon") Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = TextMuted, strokeWidth = 2.dp)
            else if (ext.state == "connected" && ext.canDisconnect) TextButton(onClick = onDisconnect) { Text("Bağlantıyı kes", color = ErrorRed) }
            else if (ext.state == "connected") TextButton(onClick = onConnect) { Text("Başka hesapla bağlan") }
            else if (ext.state == "not_connected") TextButton(onClick = onConnect) { Text("Bağlan") }
        }
    }
}
