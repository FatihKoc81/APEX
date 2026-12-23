package com.apex.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Same real Android FGS services and consent flows; no access to owner integrations or history. */
@Composable
internal fun ReviewVoiceControls(activity: ComponentActivity, session: PlaySession) {
    var requested by remember(session.token) { mutableStateOf(ReviewVoiceScope.wakeSession()?.token == session.token) }
    val state by WakeService.state.collectAsState()
    val progress by WakeService.modelProgress.collectAsState()
    val lastReport by ReviewVoiceScope.report.collectAsState()
    val reportScope = rememberCoroutineScope()
    var reporting by remember(session.token) { mutableStateOf(false) }
    val required = listOfNotNull(Manifest.permission.RECORD_AUDIO,
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null)
    fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    fun startGranted() {
        if (!ReviewVoiceScope.matches(session)) return
        if (required.any { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            toast("Hey APEX için mikrofon ve bildirim izinleri gerekli.")
            return
        }
        requested = runCatching { WakeService.startReview(activity, session) }.getOrDefault(false)
        if (!requested) toast("Hey APEX başlatılamadı. Tekrar dene.")
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        startGranted()
    }
    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null ||
            !ReviewVoiceScope.matches(session) || ReviewVoiceScope.wakeSession()?.token != session.token ||
            ScreenShare.active.value || ScreenShare.service != null) return@rememberLauncherForActivityResult
        if (ReviewVoiceScope.allowProjection(session)) {
            runCatching { ScreenShare.start(activity, result.resultCode, data) }.onFailure {
                ReviewVoiceScope.stopProjection(session.token); toast("Ekran paylaşımı başlatılamadı.")
            }
        }
    }
    val label = when {
        !requested || state == "off" || state == "error" -> "Hey APEX: kapalı"
        state == "preparing" -> "Hey APEX: model hazırlanıyor %$progress"
        state == "listening" -> "Hey APEX: dinliyor – kapat"
        else -> "Hey APEX: açık – kapat"
    }
    PlayDrawerIconRow(Icons.Default.RecordVoiceOver, label, onClick = {
        if (!ReviewVoiceScope.matches(session)) return@PlayDrawerIconRow
        if (requested && state != "off" && state != "error") {
            requested = false; ReviewVoiceScope.disableWake(session.token); ScreenShare.stop(activity)
            activity.stopService(android.content.Intent(activity, WakeService::class.java))
        } else {
            AlertDialog.Builder(activity)
                .setTitle("Hey APEX")
                .setMessage("Mikrofon yalnız ekran açık ve kilit kaldırılmışken yerel uyandırma modelini dinler. Uyandırınca Android konuşma tanıma kullanılır. Söylediğin soru metin olarak APEX sunucusu ve Groq ile işlenir; yanıt seslendirilir. Ses kaydı APEX sunucusuna gitmez. Bildirimden istediğin zaman kapatabilirsin.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Devam") { _, _ ->
                    if (ReviewVoiceScope.matches(session)) {
                        val missing = required.filter { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                        if (missing.isEmpty()) startGranted() else permissions.launch(missing.toTypedArray())
                    }
                }.show()
        }
    })
    lastReport?.takeIf { ReviewVoiceScope.matches(session) }?.let { ticket ->
        PlayDrawerIconRow(Icons.Outlined.Flag, "Son sesli yanıtı bildir", enabled = !reporting, onClick = {
            AlertDialog.Builder(activity)
                .setTitle("Son sesli yanıtı bildir?")
                .setMessage("Yalnız aşağıdaki yapay zekâ yanıtı incelenmek üzere gönderilir. Ekran görüntüsü, ses kaydı ve konuştuğun soru gönderilmez.\n\n" + ticket.text)
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Bildir") { _, _ ->
                    if (ReviewVoiceScope.matches(session) && ReviewVoiceScope.report.value?.id == ticket.id && !reporting) {
                        reporting = true
                        reportScope.launch {
                            try {
                                if (!ReviewVoiceScope.matches(session)) return@launch
                                PlayAccountApi.report(session, ticket.id)
                                ReviewVoiceScope.clearReport(session.token, ticket.id)
                                toast("Yanıt bildirildi.")
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { toast("Yanıt bildirilemedi. Süresi dolmuş olabilir.") }
                            finally { reporting = false }
                        }
                    }
                }.show()
        })
    }
    if (requested && state != "off" && state != "error") PlayDrawerIconRow(Icons.Default.RecordVoiceOver, if (ScreenShare.active.value) "Hey APEX: ekran paylaşımını durdur" else "Hey APEX: ekran paylaşımını başlat", onClick = {
        if (!ReviewVoiceScope.matches(session)) return@PlayDrawerIconRow
        if (ScreenShare.active.value) { ReviewVoiceScope.stopProjection(session.token); ScreenShare.stop(activity) }
        else {
            AlertDialog.Builder(activity)
                .setTitle("Ekran paylaşımı")
                .setMessage("Ekran paylaşımını başlatınca Android izin ekranı açılır. Yalnız 'çek' veya İngilizce 'capture screen' dediğinde ekran görüntüsü APEX sunucusu ve Groq ile tek görüntü olarak işlenir. Şifre ve özel bilgi içeren ekranları paylaşma. Paylaşımı bildirimden durdurabilirsin.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Devam") { _, _ ->
                    if (ReviewVoiceScope.matches(session) && ReviewVoiceScope.wakeSession()?.token == session.token) {
                        val manager = activity.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        projectionLauncher.launch(manager.createScreenCaptureIntent())
                    }
                }.show()
        }
    })
}
