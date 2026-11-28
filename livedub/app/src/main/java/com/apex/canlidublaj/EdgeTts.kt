package com.apex.canlidublaj

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Doğal Türkçe ses (sahip 2026-11-29: "robot gibi, duygu yok"): Microsoft Edge'in sesli okuma servisi, sinirsel
 * Türkçe sesler — erkek AhmetNeural, kadın EmelNeural. Sunucu gerekmez, telefon doğrudan bağlanır.
 * Resmî bir API değil (Edge'in "Sesli oku" özelliğinin servisi); ulaşılamazsa çağıran yerel sese döner.
 * Aynı cinsiyetteki karakterler perde ve hızla ayrılır.
 */
class EdgeTts(private val ctx: Context) {
    companion object {
        private const val TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
        private const val VER = "1-140.0.3485.14"
        private const val ERKEK = "Microsoft Server Speech Text to Speech Voice (tr-TR, AhmetNeural)"
        private const val KADIN = "Microsoft Server Speech Text to Speech Voice (tr-TR, EmelNeural)"
        private val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()

        /** Sec-MS-GEC: 5 dakikalık dilime yuvarlanmış Windows zamanı (100 ns) + istemci anahtarı, SHA-256, büyük harf. */
        fun gec(nowMs: Long = System.currentTimeMillis()): String {
            var t = nowMs / 1000 + 11644473600L
            t -= t % 300
            val ticks = t * 10_000_000L
            val d = MessageDigest.getInstance("SHA-256").digest("$ticks$TOKEN".toByteArray(Charsets.US_ASCII))
            return d.joinToString("") { "%02X".format(it) }
        }

        fun ssml(text: String, female: Boolean, rank: Int, speed: Float): String {
            val esc = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
            val pitch = if (female) 4 * (rank % 3) else -5 * (rank % 3)          // Hz: aynı sesten farklı karakterler
            val rate = ((speed - 1f) * 100).toInt().coerceIn(0, 60) + (rank % 2) * 4 // %: süreye sığdırma
            val voice = if (female) KADIN else ERKEK
            return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='tr-TR'><voice name='$voice'>" +
                "<prosody pitch='${if (pitch >= 0) "+" else ""}${pitch}Hz' rate='+${rate}%' volume='+0%'>$esc</prosody></voice></speak>"
        }
    }

    @Volatile var hataSayisi = 0; private set
    /** Üst üste 3 hata: bu oturumda yerel sese geç (her satırda boşuna beklemesin). */
    val kullanilabilir get() = hataSayisi < 3

    /** Mono PCM (-1..1) [rate] Hz, ya da null (hata). Engelleyici; tek iş parçacığından çağırın. */
    fun render(text: String, v: Speakers.Voice, speed: Float, rate: Int): FloatArray? {
        if (!kullanilabilir || text.isBlank()) return null
        val mp3 = runCatching { indir(ssml(text, v.female, v.voiceIndex, speed)) }.getOrNull()
        if (mp3 == null || mp3.isEmpty()) { hataSayisi++; return null }
        val pcm = runCatching { coz(mp3) }.getOrNull()
        if (pcm == null) { hataSayisi++; return null }
        hataSayisi = 0
        return Audio.resample(pcm.first, pcm.second, rate)
    }

    private fun zaman(): String = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())

    private fun indir(ssml: String): ByteArray? {
        val baglanti = UUID.randomUUID().toString().replace("-", "")
        val url = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken=$TOKEN" +
            "&Sec-MS-GEC=${gec()}&Sec-MS-GEC-Version=$VER&ConnectionId=$baglanti"
        val req = Request.Builder().url(url)
            .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36 Edg/140.0.0.0")
            .header("Pragma", "no-cache").header("Cache-Control", "no-cache").build()
        val ses = ByteArrayOutputStream()
        val bitti = CountDownLatch(1)
        var ok = false
        val ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val z = zaman()
                webSocket.send("X-Timestamp:$z\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n" +
                    "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"}," +
                    "\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}")
                webSocket.send("X-RequestId:${UUID.randomUUID().toString().replace("-", "")}\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:${z}Z\r\nPath:ssml\r\n\r\n$ssml")
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("Path:turn.end")) { ok = true; bitti.countDown(); webSocket.close(1000, null) }
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val b = bytes.toByteArray()
                if (b.size < 2) return
                val hl = ((b[0].toInt() and 0xff) shl 8) or (b[1].toInt() and 0xff)
                if (b.size < 2 + hl) return
                val baslik = String(b, 2, hl, Charsets.US_ASCII)
                if (baslik.contains("Path:audio")) ses.write(b, 2 + hl, b.size - 2 - hl)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { bitti.countDown() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { bitti.countDown() }
        })
        if (!bitti.await(20, TimeUnit.SECONDS)) ws.cancel()
        return if (ok) ses.toByteArray() else null
    }

    /** MP3 → mono float PCM (Android'in kendi çözücüsü). */
    private fun coz(mp3: ByteArray): Pair<FloatArray, Int> {
        val f = File(ctx.cacheDir, "edge_line.mp3"); f.writeBytes(mp3)
        val ex = MediaExtractor(); ex.setDataSource(f.absolutePath)
        val iz = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        ex.selectTrack(iz)
        val fmt = ex.getTrackFormat(iz)
        var hiz = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var kanal = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0); codec.start()
        val out = ArrayList<Short>(hiz * 4)
        val info = MediaCodec.BufferInfo()
        var girdiBitti = false; var ciktiBitti = false
        while (!ciktiBitti) {
            if (!girdiBitti) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val buf = codec.getInputBuffer(i)!!
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); girdiBitti = true }
                    else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                hiz = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE); kanal = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else if (o >= 0) {
                val buf = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                while (buf.hasRemaining()) out.add(buf.get())
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ciktiBitti = true
            }
        }
        codec.stop(); codec.release(); ex.release(); f.delete()
        val k = kanal.coerceAtLeast(1)
        val mono = FloatArray(out.size / k) { i -> var s = 0f; for (c in 0 until k) s += out[i * k + c]; s / k / 32768f }
        return mono to hiz
    }
}
