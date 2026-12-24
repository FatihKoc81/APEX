package com.apex.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A file APEX produced in a reply (server field `files`), stored in the app's private files dir. */
data class OutFile(val name: String, val mimeType: String, val path: String, val size: Long)

fun saveToDownloads(context: Context, file: OutFile): Uri? {
    val src = File(file.path)
    if (!src.exists()) return null
    if (Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.MIME_TYPE, file.mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/APEX")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
        values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }
    // Android 8–9: app-specific Downloads folder (no storage permission needed).
    val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return null
    val dest = File(dir, file.name)
    src.copyTo(dest, overwrite = true)
    return Uri.fromFile(dest)
}

/** Open a saved download with whatever app handles its type. */
sealed class Segment { data class Prose(val text: String) : Segment(); data class Code(val lang: String, val code: String) : Segment() }
