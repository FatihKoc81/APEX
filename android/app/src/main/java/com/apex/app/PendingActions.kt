package com.apex.app

import android.app.Activity
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Things APEX may not do on its own (owner 2026-12-20, Eklentiler): send a mail, add a calendar event, post to Slack.
 * The model only prepares them; each shows here as a card with the full text and Onayla / İptal. Nothing goes out before Onayla.
 */
data class PendingAction(val id: String, val title: String, val detail: String)

object PendingActions {
    val list: SnapshotStateList<PendingAction> = mutableStateListOf()

    fun addFrom(arr: JSONArray?) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val a = PendingAction(o.optString("id"), o.optString("title"), o.optString("detail"))
            if (a.id.isNotBlank() && list.none { it.id == a.id }) list.add(a)
        }
    }

    /** Asks the server for actions still waiting (also those a task prepared). */
    fun refresh(activity: Activity, deviceToken: String) {
        if (deviceToken.isBlank()) return
        Thread {
            try {
                val req = Request.Builder().url(apiUrl("/actions")).header("Authorization", "Bearer $deviceToken").get().build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@use
                    val arr = JSONObject(r.body?.string().orEmpty()).optJSONArray("actions")
                    activity.runOnUiThread { addFrom(arr) }
                }
            } catch (_: Exception) {}
        }.start()
    }

    fun answer(activity: Activity, deviceToken: String, a: PendingAction, confirm: Boolean, done: () -> Unit) {
        Thread {
            val msg = try {
                val req = Request.Builder().url(apiUrl("/actions/${a.id}/${if (confirm) "confirm" else "cancel"}"))
                    .header("Authorization", "Bearer $deviceToken").post("{}".toRequestBody(JSON_TYPE)).build()
                http.newCall(req).execute().use { r ->
                    val j = JSONObject(r.body?.string().orEmpty().ifBlank { "{}" })
                    if (!confirm) "İptal edildi." else if (r.isSuccessful) j.optString("message").ifBlank { "Yapıldı." } else j.optString("error").ifBlank { "Yapılamadı (HTTP ${r.code})." }
                }
            } catch (e: Exception) { "Sunucuya ulaşılamadı: ${e.message}" }
            activity.runOnUiThread { list.removeAll { it.id == a.id }; Toast.makeText(activity, msg, Toast.LENGTH_LONG).show(); done() }
        }.start()
    }
}

@Composable
fun PendingActionCards(activity: Activity, deviceToken: String) {
    if (PendingActions.list.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PendingActions.list.toList().forEach { a -> PendingActionCard(activity, deviceToken, a) }
    }
}

@Composable
private fun PendingActionCard(activity: Activity, deviceToken: String, a: PendingAction) {
    var busy by remember(a.id) { mutableStateOf(false) }
    var open by remember(a.id) { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.fillMaxWidth().background(CardColor, shape).border(1.dp, Color(0xFFF2B84B).copy(alpha = 0.5f), shape).padding(12.dp)) {
        Text("Onayını bekliyor", color = Color(0xFFF2B84B), fontSize = 11.sp)
        Text(a.title, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(a.detail, color = TextMuted, fontSize = 13.sp, maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp).clickable { open = !open })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = TextMuted, strokeWidth = 2.dp)
            else {
                TextButton(onClick = { busy = true; PendingActions.answer(activity, deviceToken, a, false) { busy = false } }) { Text("İptal", color = TextMuted) }
                TextButton(onClick = { busy = true; PendingActions.answer(activity, deviceToken, a, true) { busy = false } }) { Text("Onayla", color = TextMain, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}
