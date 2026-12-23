package com.apex.app

import java.util.Locale

/**
 * Chat orders that belong to the header's V (video) and D (dubbing) panels (owner request 2026-12-03:
 * "verdiğim emirler sağ üstteki V ve D bölümlerini harekete geçirsin"). Pure, so it can be unit tested.
 */
sealed class MediaOrder {
    /** Dubbing / remake of a video; [self] = "benim sesim ve yüzümle" (owner's own voice and face). */
    data class Dub(val url: String, val self: Boolean, val selfVoice: Boolean, val selfFace: Boolean, val lang: String = "") : MediaOrder()
    /** [fromImage] = the video is made from one photo (attached with + or the newest gallery photo). */
    data class Video(val prompt: String, val durationSeconds: Int?, val aspect: String?, val fromImage: Boolean = false) : MediaOrder()
}

private val TR = Locale("tr", "TR")
private val URL_RE = Regex("https?://\\S+")
private val DUB_WORD = Regex("\\bdubla[jy]\\w*|\\bseslendir\\w*")
private val SELF_VOICE = Regex("\\b(benim|kendi)\\s+(ses|sesim|sesimle|sesimi)\\b|\\bsesim(le|i)?\\b")
private val SELF_FACE = Regex("\\b(benim|kendi)\\s+(yüz|yüzüm|yüzümle|yüzümü)\\b|\\byüzüm(le|ü)?\\b")
private val REMAKE = Regex("\\b(yeniden|tekrar|baştan)\\s+(oluştur|yap|çek|üret|hazırla)\\w*")
private val VIDEO_WORD = Regex("\\b(video|videosu|videoyu|videosunu|klip|kısa\\s+video|reels|shorts)\\b")
private val MAKE_VERB = Regex("\\b(yap|oluştur|olustur|hazırla|üret|çek|çıkar|kur|istiyorum|lazım)\\w*")
private val QUESTION = Regex("\\b(nasıl\\s+(yapılır|yaparım|yapabilirim)|nedir|ne\\s+demek|mı\\s*\\?|mi\\s*\\?)")
private val SECONDS = Regex("(\\d{2,3})\\s*(sn|saniye|saniyelik)")
private val MINUTES = Regex("(\\d)\\s*(dk|dakika|dakikalık)")
private val TURKISH_SOURCE = Regex("(\\btürkçe\\s+(bir\\s+)?(video|klip)\\w*|\\b(video|klip)\\w*\\s+(zaten\\s+)?türkçe)(?!\\w|\\s+(dubla|seslendir|çevir|yap))")
private val LANGS = mapOf("ingilizce" to "en", "almanca" to "de", "fransızca" to "fr", "ispanyolca" to "es", "italyanca" to "it",
    "rusça" to "ru", "arapça" to "ar", "japonca" to "ja", "korece" to "ko", "çince" to "zh")

/** "galerideki son resmi …", "galerideki 3 dakikalık videoyu …" (owner 2026-12-03): which gallery item the order means. */
data class GalleryRef(val image: Boolean, val seconds: Int?)

private val GALLERY = Regex("\\bgaleri\\w*|\\bfotoğraflarım\\w*|\\bvideolarım\\w*")
private val IMAGE_WORD = Regex("\\b(resim|resmi|resmim|fotoğraf|fotograf|foto|görsel|selfie)\\w*")
private val ANY_VIDEO = Regex("\\b(video|klip)\\w*")
private val CONVERT = Regex("\\b(dönüştür|donustur|çevir|cevir|yap|oluştur|olustur|hazırla|üret|canlandır)\\w*")

fun galleryRef(text: String): GalleryRef? {
    val t = text.lowercase(TR)
    if (!GALLERY.containsMatchIn(t)) return null
    val image = IMAGE_WORD.containsMatchIn(t)
    if (!image && !ANY_VIDEO.containsMatchIn(t)) return null
    val secs = if (image) null else SECONDS.find(t)?.groupValues?.get(1)?.toIntOrNull()
        ?: MINUTES.find(t)?.groupValues?.get(1)?.toIntOrNull()?.times(60)
    return GalleryRef(image, secs)
}

/**
 * [hasVideoAttachment] = the message carries a video picked with "+" or taken from the gallery (its Uri is handed to
 * the D panel); [hasImageAttachment] = a photo ("bunu videoya dönüştür" → V panel makes a video from it).
 * Returns null for normal chat.
 */
fun parseMediaOrder(text: String, hasVideoAttachment: Boolean = false, hasImageAttachment: Boolean = false): MediaOrder? {
    val t = text.lowercase(TR)
    if (t.startsWith("/görev")) return null
    if (hasImageAttachment && ANY_VIDEO.containsMatchIn(t) && CONVERT.containsMatchIn(t) && !QUESTION.containsMatchIn(t)) {
        val secs = SECONDS.find(t)?.groupValues?.get(1)?.toIntOrNull() ?: MINUTES.find(t)?.groupValues?.get(1)?.toIntOrNull()?.times(60)
        return MediaOrder.Video(text.trim(), secs?.let { listOf(30, 60, 90, 120).minByOrNull { d -> kotlin.math.abs(d - it) } }, null, fromImage = true)
    }
    val url = URL_RE.find(text)?.value?.trimEnd('.', ',', ')', '!', '?').orEmpty()
    val selfVoice = SELF_VOICE.containsMatchIn(t)
    val selfFace = SELF_FACE.containsMatchIn(t)
    val dub = DUB_WORD.containsMatchIn(t)
    val remake = REMAKE.containsMatchIn(t)
    val hasSource = url.isNotEmpty() || hasVideoAttachment
    if ((hasSource && (dub || selfVoice || selfFace || remake)) || (!hasSource && dub && !QUESTION.containsMatchIn(t)) ||
        (!hasSource && (selfVoice || selfFace) && remake)) {
        // "Türkçe video" / "video Türkçe" = the source is Turkish (no translation; only voice/face change).
        val lang = if (TURKISH_SOURCE.containsMatchIn(t)) "tr" else LANGS.entries.firstOrNull { t.contains(it.key) }?.value.orEmpty()
        return MediaOrder.Dub(url, selfVoice || selfFace, selfVoice, selfFace, lang)
    }
    if (url.isEmpty() && VIDEO_WORD.containsMatchIn(t) && MAKE_VERB.containsMatchIn(t) && !QUESTION.containsMatchIn(t)) {
        val secs = SECONDS.find(t)?.groupValues?.get(1)?.toIntOrNull() ?: MINUTES.find(t)?.groupValues?.get(1)?.toIntOrNull()?.times(60)
        val duration = secs?.let { listOf(30, 60, 90, 120).minByOrNull { d -> kotlin.math.abs(d - it) } }
        val aspect = when {
            Regex("\\b(yatay|16:9|youtube)\\b").containsMatchIn(t) -> "16:9"
            Regex("\\b(dikey|9:16|tiktok|reels|shorts)\\b").containsMatchIn(t) -> "9:16"
            else -> null
        }
        return MediaOrder.Video(text.trim(), duration, aspect)
    }
    return null
}
