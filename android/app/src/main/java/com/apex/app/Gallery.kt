package com.apex.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File

/**
 * Gallery orders (owner 2026-12-03: "galerideki son resmi al videoya dönüştür", "galerideki 3 dakikalık videoyu benim
 * sesimle dublaj yap"): the newest photo / video from MediaStore, so no picker is needed.
 */
object Gallery {
    /** Permissions to ask for (Android 13+: images + videos; 14+ may grant only the selected ones). */
    fun permissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun granted(context: Context, image: Boolean): Boolean {
        fun has(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> true
            Build.VERSION.SDK_INT >= 33 -> has(if (image) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_MEDIA_VIDEO)
            else -> has(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    /**
     * Newest gallery item. For a video with [seconds] ("3 dakikalık") the newest one whose length is within
     * max(20 s, 20 %) of it; null when nothing fits.
     */
    fun newest(context: Context, ref: GalleryRef): Uri? {
        val collection = if (ref.image) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = if (ref.image) arrayOf(MediaStore.MediaColumns._ID)
            else arrayOf(MediaStore.MediaColumns._ID, MediaStore.Video.VideoColumns.DURATION)
        val order = "${MediaStore.MediaColumns.DATE_ADDED} DESC"
        // APEX's own outputs (Pictures/APEX, Movies/APEX, Download/APEX) are not "the gallery's last photo":
        // a generated picture was picked once (owner 2026-12-04: "rast gele bi resim oluşturmuş").
        val (sel, args) = if (Build.VERSION.SDK_INT >= 29)
            "${MediaStore.MediaColumns.RELATIVE_PATH} NOT LIKE ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} NOT LIKE ?" to arrayOf("%APEX%", "Download%")
            else null to null
        context.contentResolver.query(collection, projection, sel, args, order)?.use { c ->
            var n = 0
            while (c.moveToNext() && n++ < 500) {
                val id = c.getLong(0)
                if (!ref.image && ref.seconds != null) {
                    val secs = c.getLong(1) / 1000.0
                    if (kotlin.math.abs(secs - ref.seconds) > maxOf(20.0, ref.seconds * 0.2)) continue
                }
                return ContentUris.withAppendedId(collection, id)
            }
        }
        return null
    }

    /** The photo as a JPEG (≤ 2048 px, EXIF rotation applied; HEIC from Samsung cameras too) for upload. */
    fun jpegCopy(context: Context, uri: Uri): File {
        val max = 2048
        val bmp: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val w = info.size.width; val h = info.size.height
                val k = maxOf(w, h).toFloat() / max
                if (k > 1f) decoder.setTargetSize((w / k).toInt(), (h / k).toInt())
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= max) sample *= 2
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
                ?: throw IllegalStateException("Fotoğraf açılamadı.")
        }
        val out = File(context.cacheDir, "video-foto.jpg")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return out
    }
}
