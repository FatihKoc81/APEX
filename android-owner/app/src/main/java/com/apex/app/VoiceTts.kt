package com.apex.app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Live voice replies in a natural cloud voice (owner 2026-12-04: "Ses kalitesi seninle aynı olsun"): `POST /voice/tts`
 * (OpenAI gpt-4o-mini-tts) → MP3 → MediaPlayer. Any error falls back to the phone's TTS ([speakLive]). When the clip
 * ends, a blank "apex-live-reply" utterance tells the existing listener that APEX finished speaking.
 */
object VoiceTts {
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    @Volatile private var gen = 0
    private val client by lazy { http.newBuilder().callTimeout(25, TimeUnit.SECONDS).build() }

    fun stop() { gen++; main.post { runCatching { player?.stop() }; player?.release(); player = null } }

    fun speak(context: Context, token: String, tts: TextToSpeech, answer: String) {
        val text = speakableText(answer).trim().take(1500)
        val my = ++gen
        if (text.isBlank() || token.isBlank()) { speakLive(tts, answer); return }
        Thread {
            val file = try {
                val req = Request.Builder().url(apiUrl("/voice/tts")).header("Authorization", "Bearer $token")
                    .post(JSONObject().put("text", text).apply { if (VoiceStylePref.current.isNotBlank()) put("voiceStyle", VoiceStylePref.current) }.toString().toRequestBody("application/json".toMediaType())).build()
                client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) null else File(context.cacheDir, "apex-voice-$my.mp3").apply { writeBytes(r.body!!.bytes()) }
                }
            } catch (_: Exception) { null }
            main.post {
                if (my != gen) { file?.delete(); return@post }
                if (file == null) { speakLive(tts, answer); return@post }
                runCatching { player?.release() }
                val mp = MediaPlayer()
                player = mp
                try {
                    mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    mp.setDataSource(file.absolutePath)
                    mp.setOnCompletionListener {
                        it.release(); if (player === it) player = null; file.delete()
                        if (my == gen) tts.speak(" ", TextToSpeech.QUEUE_FLUSH, null, "apex-live-reply")
                    }
                    mp.setOnErrorListener { p, _, _ -> p.release(); if (player === p) player = null; file.delete(); if (my == gen) speakLive(tts, answer); true }
                    mp.prepare(); mp.start()
                } catch (_: Exception) {
                    mp.release(); player = null; file.delete(); speakLive(tts, answer)
                }
            }
        }.start()
    }
}
