package com.apex.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/** F TV gece bakımının sonucu ve aç/kapa düğmesi. Sunucu yalnız sahibin Google hesabına cevap verir; başka hesapta satır hiç çıkmaz. */
internal data class PlayGece(val open:Boolean,val night:String,val running:Boolean,val summary:String)

internal fun parsePlayGece(j:JSONObject):PlayGece {
    val last=j.optJSONObject("sonGece")
    return PlayGece(j.getBoolean("acik"),last?.optString("gece").orEmpty().take(10),last?.optString("durum")=="calisiyor",
        last?.optString("ozet").orEmpty().replace(Regex("\\s+")," ").trim().take(700))
}
private val playGeceMonths=listOf("Ocak","Şubat","Mart","Nisan","Mayıs","Haziran","Temmuz","Ağustos","Eylül","Ekim","Kasım","Aralık")
internal fun playGeceText(v:PlayGece):String {
    val day=Regex("\\d{4}-(\\d{2})-(\\d{2})").matchEntire(v.night)?.let{m->playGeceMonths.getOrNull(m.groupValues[1].toInt()-1)?.let{"${m.groupValues[2].toInt()} $it gecesi: "}}.orEmpty()
    return when{v.running->"Şu an çalışıyor.";v.night.isEmpty()->"Henüz bir gece çalışmadı.";else->day+v.summary.ifEmpty{"Sonuç yazılmadı."}}
}

@Composable internal fun PlayGeceRow(session:PlaySession){
    val scope=rememberCoroutineScope()
    var value by remember(session.token){mutableStateOf<PlayGece?>(null)}
    var open by remember(session.token){mutableStateOf(false)}
    var busy by remember(session.token){mutableStateOf(false)}
    var error by remember(session.token){mutableStateOf<String?>(null)}
    LaunchedEffect(session.token,open){
        if(session.review||!session.active())return@LaunchedEffect
        try{value=PlayAccountApi.gece(session)}catch(e:CancellationException){throw e}catch(_:Exception){if(open)error="Şu an ulaşılamadı."}
    }
    val current=value?:return
    Apex642DrawerRow(Icons.Outlined.Build,"F TV gece bakımı"){error=null;open=true}
    Apex642MenuDivider()
    if(open)AlertDialog(onDismissRequest={if(!busy)open=false},title={Text("F TV gece bakımı")},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text(playGeceText(current))
            Text(if(current.open)"Her gece 03:00'te çalışır." else "Kapalı, bu gece çalışmaz.",color=TextMuted,fontSize=13.sp)
            error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp)}
        }},
        confirmButton={TextButton(enabled=!busy,onClick={
            busy=true;error=null
            scope.launch{
                try{value=PlayAccountApi.gece(session,if(current.open)"durdur" else "baslat")}catch(e:CancellationException){throw e}
                catch(_:Exception){error="Değiştirilemedi, yeniden dene."}finally{busy=false}
            }
        }){Text(if(current.open)"Durdur" else "Devam et")}},
        dismissButton={TextButton(enabled=!busy,onClick={open=false}){Text("Kapat")}})
}
