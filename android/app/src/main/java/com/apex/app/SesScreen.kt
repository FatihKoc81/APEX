package com.apex.app

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Sesim" (owner 2026-12-20: "Hangi sesi kullanacağımı seçeyim. Otomatik seçsin normalde, değiştirilecek ses ile aynı ton ve
 * duyguda. Ama istersem tek seferlik değiştirebileyim. Sonra yine otomatik seçilsin"). Every option is his own trained clone
 * (APEX Klon); the style only changes the conversion settings and vocal processing (modal/clone_app.py `STYLES`).
 * Auto: the Modal job measures the source vocal and picks the closest style.
 */
internal object SesStyle {
    const val AUTO = "auto"
    val OPTIONS = listOf(AUTO to "Otomatik", "dogal" to "Doğal", "fikret" to "Fikret", "kiper" to "Kiper")
    private val LABELS = mapOf("dogal" to "Doğal sesim", "fikret" to "Fikret tarzı", "kiper" to "Kiper tarzı")
    fun of(v: String?) = if (v != null && OPTIONS.any { it.first == v }) v else AUTO
    fun label(v: String) = LABELS[v] ?: "Otomatik"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("apex_covers", Context.MODE_PRIVATE)

    /** The style a job asked for (at start) or used (from the result); auto = picked by the job itself. */
    fun remember(ctx: Context, key: String, style: String, auto: Boolean) {
        if (style !in LABELS) return
        prefs(ctx).edit().putString("style_$key", style + if (auto) ":auto" else "").apply()
    }

    fun usedLabel(ctx: Context, key: String): String? {
        val v = prefs(ctx).getString("style_$key", null) ?: return null
        return label(v.substringBefore(':')) + if (v.endsWith(":auto")) " (otomatik)" else " (bu sefer)"
    }
}

/**
 * "S" in the header (owner 2026-12-18: "Telefona bir müzik indirdim, MP3 değil M4A. Bunu benim sesimle çevirmek istiyorum;
 * MP3 değilse de MP3 olarak telefona kaydetsin"): pick an audio file on the phone; the same background job as the songs
 * (`CoverWorker`, kind "file") turns its voice into the owner's clone and saves an MP3 to Music/APEX/Sesim.
 * Owner 2026-12-20: opens at the same height as the D panel, with the "Sesim" voice choice inside.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SesSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    // One-time choice: back to auto as soon as a file is sent.
    var style by remember { mutableStateOf(SesStyle.AUTO) }
    val works by remember { WorkManager.getInstance(context).getWorkInfosByTagFlow(CoverWorker.TAG) }.collectAsState(initial = emptyList())
    var hidden by remember { mutableStateOf(CoverWorker.hidden(context)) }
    val mine = works.filter { w -> w.tags.any { it.startsWith(CoverWorker.TAG + ":file:") } }
        .filter { w -> w.tags.first { it.startsWith(CoverWorker.TAG + ":file:") }.removePrefix(CoverWorker.TAG + ":") !in hidden }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        val chosen = style
        scope.launch {
            try {
                val name = pickedName(context, uri)
                val key = withContext(Dispatchers.IO) { CoverWorker.enqueueFile(context.applicationContext, uri, name, chosen) }
                if (chosen != SesStyle.AUTO) SesStyle.remember(context, key, chosen, false)
                style = SesStyle.AUTO
                val how = if (chosen == SesStyle.AUTO) "tonuna en uygun sesinle" else SesStyle.label(chosen) + " ile"
                Toast.makeText(context, "“$name” $how hazırlanıyor; bitince Müzik/APEX/Sesim'e MP3 olarak kaydedilecek", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Dosya alınamadı", Toast.LENGTH_LONG).show()
            } finally { busy = false }
        }
    }
    // Same sheet as D (DubPanel in MainActivity): fully open, same shape and handle, content DubPanelHeight tall.
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = CardColor,
        contentColor = TextMain,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { Box(Modifier.padding(top = 8.dp, bottom = 12.dp).width(36.dp).height(5.dp).background(CardBorder, RoundedCornerShape(50))) }
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp).padding(bottom = 8.dp)
                .height(DubPanelHeight).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Sesimle çevir", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 4.dp))
            Column(Modifier.fillMaxWidth().background(ApexCanvas, RoundedCornerShape(18.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sesim", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SesStyle.OPTIONS.forEach { (key, label) ->
                        StyleChip(label, selected = style == key, modifier = Modifier.weight(1f)) { if (!busy) style = key }
                    }
                }
                Text(
                    if (style == SesStyle.AUTO) "Otomatik: çevrilecek sesin tonuna ve duygusuna en yakın sesin seçilir."
                    else "Bu sefer ${SesStyle.label(style)}; sonraki dosyada yine otomatik.",
                    color = TextMuted, fontSize = 12.sp
                )
            }
            Button(
                onClick = { picker.launch("audio/*") }, enabled = !busy, shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                else Icon(Icons.Outlined.AudioFile, contentDescription = null, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                Text("Telefondan ses dosyası seç", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            mine.sortedBy { it.state.isFinished }.forEach { w ->
                val fullKey = w.tags.first { it.startsWith(CoverWorker.TAG + ":file:") }.removePrefix(CoverWorker.TAG + ":")
                val title = fullKey.removePrefix("file:").substringBeforeLast('|').substringBeforeLast('.')
                val used = SesStyle.usedLabel(context, fullKey)?.let { " · $it" } ?: ""
                val label = when (w.state) {
                    WorkInfo.State.SUCCEEDED -> "Kaydedildi: Müzik/APEX/Sesim (MP3)$used"
                    WorkInfo.State.FAILED -> "Hazırlanamadı"
                    WorkInfo.State.CANCELLED -> "Durduruldu"
                    else -> "Hazırlanıyor…$used"
                }
                Row(Modifier.fillMaxWidth().background(ApexCanvas, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, color = TextMain, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = when (w.state) {
                            WorkInfo.State.SUCCEEDED -> Color(0xFF7BE495); WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> ErrorRed; else -> TextMuted })
                    }
                    // Owner 2026-12-20: "Sil ve durdur seçeneği yok".
                    if (!w.state.isFinished) {
                        Spacer(Modifier.width(6.dp))
                        StyleChip("Durdur", selected = false, modifier = Modifier.width(72.dp)) {
                            CoverWorker.stop(context, fullKey)
                            Toast.makeText(context, "“$title” durduruldu", Toast.LENGTH_SHORT).show()
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    StyleChip("Sil", selected = false, modifier = Modifier.width(52.dp)) {
                        CoverWorker.remove(context, fullKey)
                        hidden = CoverWorker.hidden(context)
                        Toast.makeText(context, if (w.state == WorkInfo.State.SUCCEEDED) "Listeden silindi; MP3 Müzik/APEX/Sesim'de duruyor" else "“$title” silindi",
                            Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFF2F2F2), Color(0xFF9AA0A6), AccentBlue))
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier.height(40.dp).clip(shape).background(if (selected) AccentBlue.copy(alpha = 0.28f) else Color.Transparent)
            .border(androidx.compose.foundation.BorderStroke(if (selected) 2.dp else 1.dp, brush), shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = TextMain, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1, textAlign = TextAlign.Center)
    }
}
