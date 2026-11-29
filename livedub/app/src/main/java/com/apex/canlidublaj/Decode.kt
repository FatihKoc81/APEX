package com.apex.canlidublaj

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File

/** Sıkıştırılmış ses (Ogg Opus, MP3, AAC, WAV) → mono float PCM, Android'in kendi çözücüsüyle. */
object Decode {
    fun pcm(ctx: Context, data: ByteArray, rate: Int): FloatArray? {
        if (data.size > 4 && data[0] == 'R'.code.toByte() && data[1] == 'I'.code.toByte()) // RIFF: eski sunucunun WAV'ı
            return Audio.readWav(data)?.let { Audio.resample(it.samples, it.sampleRate, rate) }
        val f = File.createTempFile("ses", ".bin", ctx.cacheDir)
        try {
            f.writeBytes(data)
            val (mono, hz) = coz(f) ?: return null
            return Audio.resample(mono, hz, rate)
        } catch (_: Exception) { return null } finally { f.delete() }
    }

    private fun coz(f: File): Pair<FloatArray, Int>? {
        val ex = MediaExtractor(); ex.setDataSource(f.absolutePath)
        val iz = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: run { ex.release(); return null }
        ex.selectTrack(iz)
        val fmt = ex.getTrackFormat(iz)
        var hiz = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var kanal = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0); codec.start()
        val out = java.io.ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()
        var girdiBitti = false; var ciktiBitti = false; var bos = 0
        while (!ciktiBitti && bos < 500) {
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
                bos = 0
                val buf = codec.getOutputBuffer(o)!!
                val b = ByteArray(info.size); buf.position(info.offset); buf.get(b); out.write(b)
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ciktiBitti = true
            } else if (girdiBitti) bos++
        }
        codec.stop(); codec.release(); ex.release()
        val bytes = out.toByteArray()
        val k = kanal.coerceAtLeast(1)
        val n = bytes.size / 2 / k
        val mono = FloatArray(n) { i -> var s = 0f; for (c in 0 until k) { val j = (i * k + c) * 2; s += ((bytes[j].toInt() and 0xff) or (bytes[j + 1].toInt() shl 8)).toShort().toFloat() }; s / k / 32768f }
        return mono to hiz
    }
}
