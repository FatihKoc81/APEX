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

fun outFilesToJson(files: List<OutFile>): JSONArray = JSONArray().also { arr ->
    files.forEach { arr.put(JSONObject().put("name", it.name).put("mimeType", it.mimeType).put("path", it.path).put("size", it.size)) }
}
fun jsonToOutFiles(arr: JSONArray?): List<OutFile> = if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
    val o = arr.optJSONObject(i) ?: return@mapNotNull null
    OutFile(o.optString("name"), o.optString("mimeType"), o.optString("path"), o.optLong("size"))
}.filter { it.path.isNotBlank() && File(it.path).exists() }

/** Write the server's files to disk: base64 data as is, PDFs rendered from their text. */
fun materializeFiles(context: Context, files: JSONArray?): List<OutFile> {
    if (files == null || files.length() == 0) return emptyList()
    val dir = File(context.filesDir, "apex-files").apply { mkdirs() }
    val out = mutableListOf<OutFile>()
    for (i in 0 until files.length()) {
        val f = files.optJSONObject(i) ?: continue
        val name = f.optString("name").replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").take(120).ifBlank { "dosya.txt" }
        val mime = f.optString("mimeType", "application/octet-stream")
        val target = File(dir, "${System.currentTimeMillis()}-$i-$name")
        try {
            if (mime == "application/pdf" && f.has("text")) renderTextPdf(f.optString("text"), target)
            else target.writeBytes(Base64.decode(f.optString("data"), Base64.DEFAULT))
            out += OutFile(name, mime, target.absolutePath, target.length())
        } catch (_: Exception) { target.delete() }
    }
    return out
}

/** A4 PDF from plain text (light markdown cleanup); system fonts cover Turkish letters. */
fun renderTextPdf(raw: String, target: File) {
    val text = raw.lines().joinToString("\n") { it.replace(Regex("^#{1,6}\\s+"), "").replace("**", "").replace("__", "") }.trimEnd()
    val pageW = 595; val pageH = 842; val margin = 50
    val paint = TextPaint().apply { isAntiAlias = true; textSize = 11.5f; color = android.graphics.Color.BLACK }
    val width = pageW - 2 * margin
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(2f, 1.15f).build()
    val doc = PdfDocument()
    var line = 0; var pageNo = 1
    do {
        val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
        if (layout.lineCount > 0) {
            val top = layout.getLineTop(line)
            var last = line
            while (last < layout.lineCount && layout.getLineBottom(last) - top <= pageH - 2 * margin) last++
            if (last == line) last = line + 1
            val c = page.canvas
            c.save()
            c.translate(margin.toFloat(), (margin - top).toFloat())
            c.clipRect(0f, top.toFloat(), width.toFloat(), layout.getLineTop(last).toFloat())
            layout.draw(c)
            c.restore()
            line = last
        }
        doc.finishPage(page); pageNo++
    } while (line < layout.lineCount)
    target.outputStream().use { doc.writeTo(it) }
    doc.close()
}

/** Copy a file into the public Downloads folder; returns its content Uri. */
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
fun openDownloaded(context: Context, uri: Uri, mimeType: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: Exception) { false }

fun humanSize(bytes: Long): String = when {
    bytes >= 1_000_000 -> String.format(java.util.Locale("tr", "TR"), "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes B"
}

/** Split a reply into plain text and fenced code blocks, for per-block copy buttons. */
sealed class Segment { data class Prose(val text: String) : Segment(); data class Code(val lang: String, val code: String) : Segment() }
fun splitSegments(text: String): List<Segment> {
    val out = mutableListOf<Segment>()
    val re = Regex("```([\\w+#.-]*)[ \\t]*\\n([\\s\\S]*?)```")
    var at = 0
    for (m in re.findAll(text)) {
        val before = text.substring(at, m.range.first).trim('\n')
        if (before.isNotBlank()) out += Segment.Prose(before)
        out += Segment.Code(m.groupValues[1], m.groupValues[2].trimEnd('\n'))
        at = m.range.last + 1
    }
    val rest = text.substring(at).trim('\n')
    if (rest.isNotBlank()) out += Segment.Prose(rest)
    return out
}
