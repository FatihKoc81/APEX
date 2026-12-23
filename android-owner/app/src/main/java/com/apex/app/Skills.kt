package com.apex.app

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.Request
import org.json.JSONObject

/**
 * Skiller (owner 2026-12-20: "Web araması butonu Eklentiler ve Skiller olarak yan yana iki buton olsun"). A skill is a packaged
 * way of doing one kind of job (new app, APK, bug fix, picture, document…). Tapping one puts its tag ("/apk ") in the composer;
 * the owner writes the rest and sends. The list comes from the server (GET /skills), so new skills need no new APK.
 */
data class SkillInfo(val id: String, val name: String, val description: String, val prefill: String, val task: Boolean)

@Composable
fun SkillsDialog(activity: Activity, deviceToken: String, onEnroll: () -> Unit, onPick: (SkillInfo) -> Unit, onDismiss: () -> Unit) {
    var list by remember { mutableStateOf<List<SkillInfo>?>(null) }
    var error by remember { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(reload, deviceToken) {
        if (deviceToken.isBlank()) { error = "Önce bu cihazı yetkilendir."; return@LaunchedEffect }
        Thread {
            try {
                val req = Request.Builder().url(apiUrl("/skills")).header("Authorization", "Bearer $deviceToken").get().build()
                http.newCall(req).execute().use { r ->
                    val raw = r.body?.string().orEmpty()
                    if (!r.isSuccessful) throw Exception(runCatching { JSONObject(raw).optString("error") }.getOrNull()?.ifBlank { null } ?: "HTTP ${r.code}")
                    val arr = JSONObject(raw).optJSONArray("skills")
                    val parsed = if (arr == null) emptyList() else (0 until arr.length()).map { i ->
                        val o = arr.getJSONObject(i)
                        SkillInfo(o.optString("id"), o.optString("name"), o.optString("description"), o.optString("prefill"), o.optBoolean("task"))
                    }
                    activity.runOnUiThread { list = parsed; error = "" }
                }
            } catch (e: Exception) { activity.runOnUiThread { error = "Skiller alınamadı: ${e.message}" } }
        }.start()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Skiller") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Birine dokun, yazı alanına gelsin; gerisini yazıp gönder. Kimi işi o skille yapar.", color = TextMuted, fontSize = 12.sp)
                val l = list
                when {
                    error.isNotBlank() -> Text(error, color = ErrorRed, fontSize = 13.sp)
                    l == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = TextMuted, strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
                        Text("Yükleniyor…", color = TextMuted, fontSize = 13.sp)
                    }
                    else -> l.forEach { s ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.05f))
                            .clickable { onPick(s) }.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(s.name, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text(if (s.task) "görev" else "sohbet", color = TextMuted, fontSize = 11.sp)
                            }
                            Text(s.description, color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Kapat") } },
        dismissButton = { if (deviceToken.isBlank()) TextButton(onClick = onEnroll) { Text("YETKİLENDİR") } else TextButton(onClick = { list = null; reload++ }) { Text("YENİLE") } },
    )
}
