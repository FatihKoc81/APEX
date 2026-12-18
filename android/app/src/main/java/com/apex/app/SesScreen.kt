package com.apex.app

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "S" in the header (owner 2026-12-18: "Telefona bir müzik indirdim, MP3 değil M4A. Bunu benim sesimle çevirmek istiyorum;
 * MP3 değilse de MP3 olarak telefona kaydetsin"): pick an audio file on the phone; the same background job as the songs
 * (`CoverWorker`, kind "file") turns its voice into the owner's clone and saves an MP3 to Music/APEX/Sesim.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SesSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val works by remember { WorkManager.getInstance(context).getWorkInfosByTagFlow(CoverWorker.TAG) }.collectAsState(initial = emptyList())
    val mine = works.filter { w -> w.tags.any { it.startsWith(CoverWorker.TAG + ":file:") } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val name = pickedName(context, uri)
                withContext(Dispatchers.IO) { CoverWorker.enqueueFile(context.applicationContext, uri, name) }
                Toast.makeText(context, "“$name” senin sesinle hazırlanıyor; bitince Müzik/APEX/Sesim'e MP3 olarak kaydedilecek", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Dosya alınamadı", Toast.LENGTH_LONG).show()
            } finally { busy = false }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = CardColor) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Sesimle çevir", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Button(
                onClick = { picker.launch("audio/*") }, enabled = !busy, shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth().height(64.dp)
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                else Icon(Icons.Outlined.AudioFile, contentDescription = null, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                Text("Telefondan ses dosyası seç", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                mine.sortedBy { it.state.isFinished }.forEach { w ->
                    val key = w.tags.first { it.startsWith(CoverWorker.TAG + ":file:") }.removePrefix(CoverWorker.TAG + ":file:")
                    val title = key.substringBeforeLast('|').substringBeforeLast('.')
                    val label = when (w.state) {
                        WorkInfo.State.SUCCEEDED -> "Kaydedildi: Müzik/APEX/Sesim (MP3)"
                        WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> "Hazırlanamadı"
                        else -> "Hazırlanıyor…"
                    }
                    Row(Modifier.fillMaxWidth().background(ApexCanvas, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, color = TextMain, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(label, fontSize = 12.sp, color = when (w.state) {
                                WorkInfo.State.SUCCEEDED -> Color(0xFF7BE495); WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> ErrorRed; else -> TextMuted })
                        }
                    }
                }
            }
        }
    }
}
