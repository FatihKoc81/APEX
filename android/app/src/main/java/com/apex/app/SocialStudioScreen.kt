package com.apex.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** OwnerTestHome mounts this only after its server-verified owner session. */
@Composable
internal fun SocialStudioScreen(
    status: JSONObject?,
    busy: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onConfigure: (JSONObject) -> Unit,
    onPreview: () -> Unit,
    onDownloadPreview: ((String)->Unit)? = null,
) {
    val networks = listOf("twitter" to "X (Twitter)", "instagram" to "Instagram", "tiktok" to "TikTok", "youtube" to "YouTube")
    val config = status?.optJSONObject("config")
    val current = config?.optJSONObject("platforms")
    val platformStatus = status?.optJSONObject("platforms")
    val enabled = config?.optBoolean("enabled") == true
    val live = config?.optString("mode") == "live"
    val liveAvailable = status?.optBoolean("liveAvailable") == true
    var selected by remember(status) { mutableStateOf(networks.associate { (id, _) -> id to (current?.optBoolean(id, true) ?: true) }) }
    var consentDialog by remember { mutableStateOf(false) }
    val ready = networks.filter { (id, _) ->
        selected[id] == true && platformStatus?.optJSONObject(id)?.optString("state") == "connected"
    }
    fun configuration(start: Boolean, mode: String): JSONObject {
        val targets = JSONObject()
        val consent = JSONObject()
        networks.forEach { (id, _) ->
            targets.put(id, selected[id] == true)
            if (mode == "live" && start && selected[id] == true) {
                val p = platformStatus?.optJSONObject(id)
                val accountId = p?.optString("accountId", "").orEmpty()
                if (p?.optString("state") == "connected" && accountId.isNotBlank() && accountId != "null") {
                    consent.put(id, accountId)
                }
            }
        }
        return JSONObject().put("enabled", start).put("mode", mode).put("platforms", targets).put("consent", consent)
    }
    fun stateName(s: String): String = when(s) {
        "connected" -> "Bağlı"
        "connection_required" -> "Hesap bağlantısı gerekli"
        "cost_approval_required" -> "Ücret onayı gerekli"
        "adapter_unavailable" -> "Yayın bağlantısı hazır değil"
        "dry_run_ready" -> "Test içeriği hazır"
        "public_media_required" -> "Video depolama bağlantısı gerekli"
        "account_unverified" -> "Hesap doğrulanamadı"
        "paused_or_consent_required" -> "Duraklatıldı / onay gerekli"
        "submitted" -> "Gönderildi, yayın doğrulanıyor"
        "published" -> "Yayında"
        "uncertain" -> "Sonuç belirsiz; tekrar gönderilmeyecek"
        "disabled" -> "Kapalı"
        "failed" -> "Başarısız"
        "sending" -> "Gönderiliyor"
        "pending" -> "Bekliyor"
        else -> "Henüz hazır değil"
    }
    if (consentDialog) {
        AlertDialog(
            onDismissRequest = { consentDialog = false },
            title = { Text("Otomatik yayını başlat") },
            text = {
                Text("Her gün Türkiye saatiyle 00:00, 06:00, 12:00 ve 18:00'de aşağıdaki doğrulanmış hesaplara birer içerik gönderilecek:\n\n" +
                    ready.joinToString("\n") { (id, label) -> label + ": " + platformStatus?.optJSONObject(id)?.optString("account").orEmpty() } +
                    "\n\nÜcretli veya bağlı olmayan ağlar otomatik paylaşılmaz. Durdur düğmesi sonraki gönderileri engeller.")
            },
            confirmButton = { Button(onClick = { consentDialog = false; onConfigure(configuration(true, "live")) }) { Text("Başlat") } },
            dismissButton = { TextButton(onClick = { consentDialog = false }) { Text("Vazgeç") } },
        )
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Geri") }
            Text("APEX Sosyal Stüdyo", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onRefresh, enabled = !busy) { Text("Yenile") }
        }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (status == null) {
            Text("Sosyal Stüdyo sunucusuna bağlanılıyor. Bu durumda otomatik yayın başlatılmaz.")
            return@Column
        }
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (enabled) if (live) "Otomatik yayın etkin" else "Test üretimi etkin" else "Otomasyon duraklatıldı",
                    style = MaterialTheme.typography.titleLarge)
                Text("Her 6 saatte bir · Türkiye saati")
                Text("00:00  •  06:00  •  12:00  •  18:00", style = MaterialTheme.typography.titleMedium)
                val next = status.optLong("nextSlot",0)
                if(next>0) {
                    val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.forLanguageTag("tr-TR")).apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }
                    Text("Sonraki zaman: " + fmt.format(Date(next)))
                }
                Text("Telefonun açık kalması gerekmez. Sunucu görevi kurulu olmalıdır.")
            }
        }
        Text("Paylaşım hedefleri", style=MaterialTheme.typography.titleLarge)
        networks.forEach { (id, label) ->
            val p = platformStatus?.optJSONObject(id)
            val state = p?.optString("state", "connection_required") ?: "connection_required"
            val account = p?.optString("account", "").orEmpty()
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.titleMedium)
                        Text(stateName(state), style = MaterialTheme.typography.bodyMedium)
                        if (account.isNotBlank() && account != "null") Text(account, style=MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked=selected[id]==true, onCheckedChange={ selected=selected+(id to it) }, enabled=!busy)
                }
            }
        }
        Text("Her içerik güncel resmî kaynaktan hazırlanır. Video: dikey MP4, Türkçe seslendirme ve altyazı. Uygun kaynak yoksa o zaman aralığı atlanır.")
        OutlinedButton(onClick=onPreview, enabled=!busy,modifier=Modifier.fillMaxWidth()) { Text("Test içeriği üret (paylaşım yok)") }
        Button(onClick={onConfigure(configuration(true,"dry-run"))},enabled=!busy,modifier=Modifier.fillMaxWidth()) { Text("6 saatlik test üretimini başlat") }
        Button(onClick={consentDialog=true},enabled=!busy&&liveAvailable&&ready.isNotEmpty(),modifier=Modifier.fillMaxWidth()) { Text("Otomatik yayını başlat") }
        OutlinedButton(onClick={onConfigure(configuration(false,"dry-run"))},enabled=!busy,modifier=Modifier.fillMaxWidth()) { Text("Durdur") }
        if (!liveAvailable) Text("Canlı yayın sunucuda kapalı. Test sürümü kendiliğinden gönderi yayımlamaz.")
        Text("Son üretim ve gönderiler", style=MaterialTheme.typography.titleLarge)
        val recent=status.optJSONArray("recent")
        if (recent==null||recent.length()==0) Text("Henüz üretim kaydı yok.")
        if (recent!=null) for(i in 0 until recent.length().coerceAtMost(6)){
            val row=recent.optJSONObject(i)?:continue
            val info=row.optJSONObject("topic")
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Text(info?.optString("title")?.takeIf{it.isNotBlank()}?:row.optString("id"),style=MaterialTheme.typography.titleMedium)
                    info?.optString("source")?.takeIf{it.isNotBlank()}?.let{Text("Kaynak: "+it)}
                    if(row.optBoolean("previewStored") && onDownloadPreview!=null) OutlinedButton(onClick={onDownloadPreview(row.optString("id"))},enabled=!busy) { Text("Videoyu aç / kaydet") }
                    networks.forEach { (id,label) ->
                        val p=row.optJSONObject("platforms")?.optJSONObject(id)
                        Text(label+": "+stateName(p?.optString("state")?:"pending"),style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
