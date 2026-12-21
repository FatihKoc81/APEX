package com.apex.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay

/**
 * Model picker (owner 2026-12-03: "modeller yazmıyor, seçemiyorum; alt alta hafif şeffaf yazsın"):
 * every model one under the other on a translucent dark card. While the list is still loading it says
 * so and asks the server again, instead of an empty menu.
 */
private val PICKER_ORDER = listOf("kimi", "amazon_ergo", "openai", "deepseek_v41", "lebrel", "muse_ember")
/** Owner 2026-12-20: "Muse, deepseek, kimi, Openai ve Amazon Ergo hariç tüm modelleri sil" — also when the backup server answers. */
private val ALLOWED = PICKER_ORDER.toSet()
/** Owner 2026-12-20: "Belli belirsiz yuvarlatılmış köşeli dikdörtgen olsun model butonları." */
private val ROW_SHAPE = RoundedCornerShape(8.dp)

@Composable
fun ModelListPopup(providers: List<ProviderInfo>, selected: String, onRetry: () -> Unit, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    // Owner 2026-12-13: "Sıralama Kimi, Ergo, Claude, OpenAI olsun" — those four first, the rest after in server order.
    // Owner 2026-12-20: only Kimi, Ergo, OpenAI, DeepSeek V4.1 and Muse Ember 1.1 remain (the server hides the rest).
    val ready = providers.filter { it.configured && it.id in ALLOWED }.sortedBy { PICKER_ORDER.indexOf(it.id).let { i -> if (i < 0) PICKER_ORDER.size else i } }
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        onRetry()   // always ask again on open, so a changed server list shows at once
        delay(8_000); waited = true
    }
    val maxH = (LocalConfiguration.current.screenHeightDp * 0.62f).dp
    Popup(offset = IntOffset(0, 120), onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Column(
            Modifier.widthIn(min = 260.dp, max = 330.dp).heightIn(max = maxH)
                .background(Color(0xFF1B1B1B).copy(alpha = 0.78f), RoundedCornerShape(18.dp))
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
                .verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ModelRow("Otomatik", "En hızlı çalışan, sorun olursa yedeğe geçer", selected == "auto", true) { onPick("auto") }
            ready.forEach { p ->
                val effort = p.effort.takeIf { it.isNotBlank() }?.let { " • " + it.replaceFirstChar { c -> c.uppercase() } }.orEmpty()
                ModelRow(p.label, p.model.ifBlank { p.id } + effort + if (!p.healthy) " • sorunlu" else "", selected == p.id, p.healthy) { onPick(p.id) }
            }
            if (ready.isEmpty()) Row(Modifier.fillMaxWidth().clickable { waited = false; onRetry() }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (!waited) { CircularProgressIndicator(Modifier.size(16.dp), color = TextMuted, strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)) }
                Text(if (waited) "Modeller alınamadı • dokun, tekrar dene" else "Modeller yükleniyor…", color = TextMuted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun ModelRow(title: String, sub: String, checked: Boolean, healthy: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(ROW_SHAPE)
            .background(Color.White.copy(alpha = if (checked) 0.12f else 0.05f), ROW_SHAPE)
            .border(1.dp, Color.White.copy(alpha = if (checked) 0.22f else 0.09f), ROW_SHAPE)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextMain.copy(alpha = 0.92f), fontSize = 15.sp, fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = if (healthy) TextMuted.copy(alpha = 0.8f) else ErrorRed.copy(alpha = 0.85f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (checked) Icon(Icons.Default.Check, contentDescription = null, tint = TextMain, modifier = Modifier.size(18.dp))
    }
}
