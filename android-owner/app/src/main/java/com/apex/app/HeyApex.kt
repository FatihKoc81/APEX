package com.apex.app

import android.Manifest
import android.app.AlertDialog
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
internal fun heyApexWaveColor(look: HeyApexLook): Color = if (look == HeyApexLook.ON) AccentBlue else TextMain

private fun part(name: String, vararg paths: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        paths.forEach { addPath(addPathNodes(it), fill = SolidColor(Color.Black)) }
    }.build()

private val heyApexPerson by lazy {
    part("HeyApexPerson", "M9,5a4,4 0,1 1,0 8a4,4 0,1 1,0 -8z", "M9,15c-2.67,0 -8,1.34 -8,4v2h16v-2c0,-2.66 -5.33,-4 -8,-4z")
}
private val heyApexWaves by lazy {
    part("HeyApexWaves", "M16.76,5.36l-1.68,1.69c0.84,1.18 0.84,2.71 0,3.89l1.68,1.69c2.02,-2.02 2.02,-5.07 0,-7.27z",
        "M20.07,2l-1.63,1.63c2.77,3.02 2.77,7.56 0,10.74L20.07,16c3.9,-3.89 3.91,-9.95 0,-14z")
}

/** The whole row is the switch: no separate button at the right. */
@Composable
internal fun HeyApexRow(look: HeyApexLook, progress: Int, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth()
        .toggleable(value = look == HeyApexLook.ON, role = Role.Switch, onValueChange = { onToggle() })
        .semantics { stateDescription = look.spoken }
        .padding(horizontal = 24.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(25.dp)) {
            Icon(heyApexPerson, null, tint = TextMain, modifier = Modifier.fillMaxSize())
            Icon(heyApexWaves, null, tint = heyApexWaveColor(look), modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(18.dp))
        Text("Hey APEX", color = TextMain, fontSize = 18.sp, modifier = Modifier.weight(1f))
        if (look == HeyApexLook.PREPARING) Text("Hazırlanıyor %$progress", color = TextMuted, fontSize = 13.sp)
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
    fun screenAsked(c: Context) = prefs(c).getBoolean("screen_asked", false)
    fun setScreenAsked(c: Context) = prefs(c).edit().putBoolean("screen_asked", true).apply()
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
    val askScreen by ScreenEye.askRequested.collectAsState()
    LaunchedEffect(askScreen) { if (askScreen) { ScreenEye.askRequested.value = false; ScreenEye.ask(activity) } }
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
        else if (ScreenEye.available(activity) && ScreenEye.service == null && !OwnerWakeScope.screenAsked(activity)) { OwnerWakeScope.setScreenAsked(activity); ScreenEye.ask(activity) }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { start() }
    fun ask() {
        val missing = listOfNotNull(Manifest.permission.RECORD_AUDIO, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null)
            .filter { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (microphoneAllowed(activity) || missing.isEmpty()) start() else permissions.launch(missing.toTypedArray())
    }
    HeyApexRow(heyApexLook(state), progress) {
        if (heyApexLook(state) != HeyApexLook.OFF) {
            OwnerWakeScope.want(activity, false)
            activity.stopService(Intent(activity, WakeService::class.java))
        } else if (OwnerWakeScope.informed(activity)) ask()
        else AlertDialog.Builder(activity).setTitle("Hey APEX")
            .setMessage("Açıkken mikrofon, ekran açık ve kilitsizken yalnız “Hey APEX” sözünü telefonun içinde dinler. Uyandırınca sorunu Android konuşma tanıma yazıya çevirir ve kişisel APEX'in ücretsiz modeli sesli yanıtlar. “Çek” dersen ekranının resmini alıp nereye basacağını söyler; bunun için ayrıca bir izin ister. Bildirimden veya bu satırdan kapatabilirsin.")
            .setNegativeButton("Vazgeç", null)
            .setPositiveButton("Aç") { _, _ -> OwnerWakeScope.setInformed(activity); ask() }.show()
    }
}
