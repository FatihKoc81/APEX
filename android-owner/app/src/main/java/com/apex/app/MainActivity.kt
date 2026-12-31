package com.apex.app

import android.Manifest
import androidx.compose.ui.text.withStyle
import android.os.Build
import android.util.Base64
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Share
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.TimeUnit

internal val http = OkHttpClient.Builder()
    .connectTimeout(60, TimeUnit.SECONDS)
    .readTimeout(150, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .callTimeout(180, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)
    .addInterceptor(GithubLink.interceptor)
    .addInterceptor(Links.interceptor)
    .build()

internal val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
internal fun apiUrl(path: String) = PlayOrigin.url(path)

fun speakableText(raw: String): String = raw
    .replace(Regex("```[\\s\\S]*?```"), " ")
    .replace(Regex("`([^`]*)`"), "$1")
    .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
    .replace(Regex("(?m)^\\s{0,3}(#{1,6}|>|[-*+•]|\\d+[.)])\\s+"), "")
    .replace(Regex("[*_~#|]+"), "")
    .replace(Regex("https?://\\S+"), "bağlantı")
    .replace(Regex("[\\p{So}\\p{Cn}]"), "")
    .replace(Regex("\\s+"), " ")
    .trim()

class MainActivity : ComponentActivity() {
    override fun onResume() { super.onResume(); com.fk.playpresence.FkPlayPresence.foreground(true) }
    override fun onPause() { com.fk.playpresence.FkPlayPresence.foreground(false); super.onPause() }
    override fun onCreate(savedInstanceState: Bundle?) {
        VoiceStylePref.load(this)
        // Draw behind the status and navigation bars (ChatGPT-style full-screen canvas);
        // dark style keeps the system bar icons light on the dark background.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        com.fk.playpresence.FkPlayPresence.install(this,"apex","com.fatihkoc.apexassistant")
        if (savedInstanceState == null) window.decorView.postDelayed({ if (!isFinishing) com.fk.playpresence.FkPlayPresence.offerOnce(this) }, 2500)
        if (savedInstanceState == null) { OwnerAgWatch.request(intent?.getStringExtra(OwnerAgWatch.EXTRA_JOB)) }
        setContent { PlayAccountGate(this) }
    }


    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        OwnerAgWatch.request(intent.getStringExtra(OwnerAgWatch.EXTRA_JOB))
        if (PlaySessionStore.ownerToken(this).isNotBlank() && !GithubLink.handleIntent(this, intent)) Links.handleIntent(this, intent)
    }
}

internal val ApexCanvas = Color(0xFF000000)          // ChatGPT dark: pure black canvas
internal val AccentBlue = Color(0xFF2F6BF2)
internal val CardColor = Color(0xFF303030)
internal val CardBorder = Color(0xFF424242)
internal val TextMain = Color(0xFFECECEC)
internal val TextMuted = Color(0xFFB4B4B4)
