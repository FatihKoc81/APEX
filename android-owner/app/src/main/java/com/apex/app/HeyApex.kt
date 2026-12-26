package com.apex.app

import android.Manifest
import android.app.AlertDialog
import android.app.Activity
import android.media.projection.MediaProjectionManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RecordVoiceOver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/** What the "Hey APEX" row shows; always derived from the real service state, never from the tap. */
internal enum class HeyApexLook(val spoken: String) { OFF("Kapalı"), PREPARING("Hazırlanıyor"), ON("Açık") }

internal fun heyApexLook(serviceState: String): HeyApexLook = when (serviceState) {
    "off", "error" -> HeyApexLook.OFF
    "preparing" -> HeyApexLook.PREPARING
    else -> HeyApexLook.ON
}

/** Only the sound waves ever change color; the person keeps the menu's icon color. */
internal fun heyApexWaveColor(look: HeyApexLook): Color = if (look == HeyApexLook.ON) AccentBlue else Apex642Lavender

private fun part(name: String, vararg paths: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        paths.forEach { addPath(addPathNodes(it), stroke = SolidColor(Color.Black), strokeLineWidth = 1.55f, strokeLineCap=StrokeCap.Round, strokeLineJoin=StrokeJoin.Round) }
    }.build()

private val heyApexPerson by lazy {
    part("HeyApexPerson", "M8.3,4a3.5,3.5 0,1 1,0 7a3.5,3.5 0,1 1,0 -7z", "M1.2,21v-1.6c0,-3 3.8,-5.3 7.1,-5.3s7.1,2.3 7.1,5.3V21z")
}
private val heyApexWaves by lazy {
    part("HeyApexWaves", "M16,6q3,3.5 0,7", "M19.5,3.5q5,6 0,12")
}

/** The whole row is the switch: no separate button at the right. */
@Composable
internal fun HeyApexRow(look: HeyApexLook, progress: Int, onToggle: () -> Unit) {
    val scale=apex646DrawerScale()
    Row(Modifier.fillMaxWidth().heightIn(min=47.dp*scale)
        .toggleable(value = look == HeyApexLook.ON, role = Role.Switch, onValueChange = { onToggle() })
        .semantics { stateDescription = look.spoken }
        .padding(horizontal=19.dp*scale,vertical=8.dp*scale),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.size(25.dp*scale)) {
            Icon(heyApexPerson, null, tint = Apex642Lavender, modifier = Modifier.fillMaxSize())
            Icon(heyApexWaves, null, tint = heyApexWaveColor(look), modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(17.dp*scale))
        Text("Hey APEX",style=apex646DrawerTextStyle(19f*scale),modifier=Modifier.weight(1f))
        if (look == HeyApexLook.PREPARING) Text("Hazırlanıyor %$progress",style=apex646DrawerTextStyle(12f*scale),color=TextMuted)
    }
}

/** The signed-in owner whose voice questions "Hey APEX" may carry. Lives only in this process. */
internal object OwnerWakeScope {
    class Grant(val api: OwnerTestApi, val session: OwnerTestSession)
    private const val PREFS = "apex_owner_wake"
    @Volatile private var bound: Grant? = null
    fun bind(api: OwnerTestApi, session: OwnerTestSession) { bound = Grant(api, session) }
    fun clear() { bound = null }
    fun current(): Grant? = bound?.takeIf { it.session.usable() }
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    /** The user's last choice; survives a restart of the app. */
    fun wanted(c: Context) = prefs(c).getBoolean("on", false)
    fun want(c: Context, on: Boolean) = prefs(c).edit().putBoolean("on", on).apply()
    fun informed(c: Context) = prefs(c).getBoolean("informed", false)
    fun setInformed(c: Context) = prefs(c).edit().putBoolean("informed", true).apply()
}

private fun microphoneAllowed(c: Context) = c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/** Turns listening back on when the app comes to the front, if the owner had left it on. */
@Composable
internal fun OwnerWakeKeeper(activity: ComponentActivity, api: OwnerTestApi, session: OwnerTestSession, microphoneBusy: Boolean) {
    DisposableEffect(session.identityKey) {
        OwnerWakeScope.bind(api, session)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && WakeService.state.value == "off" && OwnerWakeScope.wanted(activity) && microphoneAllowed(activity))
                WakeService.startOwner(activity)
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    // A voice screen or dictation needs the microphone; "Hey APEX" waits until it closes.
    DisposableEffect(microphoneBusy) {
        WakeService.voiceActive = microphoneBusy
        onDispose { WakeService.voiceActive = false }
    }
}

@Composable
internal fun OwnerWakeRow(activity: ComponentActivity) {
    val state by WakeService.state.collectAsState()
    val progress by WakeService.modelProgress.collectAsState()
    fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    var tapped by remember { mutableStateOf(false) }
    LaunchedEffect(state) { if (state == "error" && tapped) toast("Hey APEX açılamadı. Tekrar dokunup dene."); if (state != "preparing" && state != "off") tapped = false }
    fun start() {
        if (!microphoneAllowed(activity)) { OwnerWakeScope.want(activity, false); toast("Hey APEX için mikrofon izni gerekli."); return }
        OwnerWakeScope.want(activity, true); tapped = true
        if (!WakeService.startOwner(activity)) { OwnerWakeScope.want(activity, false); toast("Hey APEX açılamadı. Tekrar dokunup dene.") }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { start() }
    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null || OwnerWakeScope.current() == null ||
            !OwnerWakeScope.wanted(activity) || ScreenShare.active.value || ScreenShare.service != null) return@rememberLauncherForActivityResult
        runCatching { ScreenShare.start(activity, result.resultCode, data) }.onFailure { toast("Ekran paylaşımı başlatılamadı.") }
    }
    fun ask() {
        val missing = listOfNotNull(Manifest.permission.RECORD_AUDIO, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null)
            .filter { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (microphoneAllowed(activity) || missing.isEmpty()) start() else permissions.launch(missing.toTypedArray())
    }
    HeyApexRow(heyApexLook(state), progress) {
        if (heyApexLook(state) != HeyApexLook.OFF) {
            OwnerWakeScope.want(activity, false)
            activity.stopService(Intent(activity, WakeService::class.java))
            ScreenShare.stop(activity)
        } else if (OwnerWakeScope.informed(activity)) ask()
        else AlertDialog.Builder(activity).setTitle("Hey APEX")
            .setMessage("Açıkken mikrofon, ekran açık ve kilitsizken yalnız “Hey APEX” sözünü telefonun içinde dinler. Uyandırınca sorunu Android konuşma tanıma yazıya çevirir ve kişisel APEX'in ücretsiz modeli sesli yanıtlar. Ekran yardımı isteğe bağlıdır: ekran paylaşımını menüden Android izniyle başlat, “çek” de, seçtiğin resmi kontrol edip gönderme onayı ver. Onaylamazsan görüntü gönderilmez. Bildirimden veya bu satırdan kapatabilirsin.")
            .setNegativeButton("Vazgeç", null)
            .setPositiveButton("Aç") { _, _ -> OwnerWakeScope.setInformed(activity); ask() }.show()
    }
    if (heyApexLook(state) != HeyApexLook.OFF) PlayDrawerIconRow(Icons.Default.RecordVoiceOver,
        if (ScreenShare.active.value) "Hey APEX: ekran paylaşımını durdur" else "Hey APEX: ekran paylaşımını başlat", onClick = {
        if (ScreenShare.active.value) ScreenShare.stop(activity)
        else if (OwnerWakeScope.current() != null && OwnerWakeScope.wanted(activity)) {
            if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                toast("Paylaşım ve resim onayı bildirimleri için önce bildirim izni ver.")
                return@PlayDrawerIconRow
            }
            AlertDialog.Builder(activity).setTitle("İsteğe bağlı ekran yardımı")
                .setMessage("Android’in ekran paylaşım iznini ayrıca onaylayacaksın. Seçenek varsa yalnız incelemek istediğin uygulamayı paylaş. “Çek” dediğinde tek kare alınır; önizlemesini ve sorunu kontrol edip Gönder’e dokunmadan resim sunucuya gitmez. Resim ve soru APEX sunucusu üzerinden Google Gemini’ye gönderilir; ücretsiz Gemini’de insan incelemesi ve hizmet/model geliştirme olabilir. Kişisel, gizli veya hassas bilgi gönderme; banka, parola, doğrulama kodu, kimlik ve başka kişilere ait bilgi içeren ekranları paylaşma. İptal edersen sesli sohbet çalışmaya devam eder. Bildirimden her an durdurabilirsin.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Android ekran seçimini aç") { _, _ ->
                    if (OwnerWakeScope.current() != null && OwnerWakeScope.wanted(activity)) {
                        val manager = activity.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        projectionLauncher.launch(manager.createScreenCaptureIntent())
                    }
                }.show()
        }
    })
}
