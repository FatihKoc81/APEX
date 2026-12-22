package com.apex.app

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Reads only the bundled publisher archive, never a URL during wake setup. */
internal object WakeModelArchive {
    fun verify(input: InputStream, expectedBytes: Long, expectedSha256: String, alive: () -> Boolean) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        var bytes = 0L
        input.use { stream ->
            while (true) {
                if (!alive()) throw InterruptedException()
                val n = stream.read(buf)
                if (n < 0) break
                bytes += n
                if (bytes > expectedBytes) throw IOException("Model dosyası beklenen boyutta değil.")
                digest.update(buf, 0, n)
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (bytes != expectedBytes || sha != expectedSha256) throw IOException("Ses modeli doğrulanamadı.")
    }

    fun unpack(
        input: InputStream,
        target: File,
        topFolder: String,
        required: Set<String>,
        maxUnpackedBytes: Long,
        alive: () -> Boolean,
        progress: (Long) -> Unit,
    ) {
        val root = target.canonicalFile
        val buf = ByteArray(32 * 1024)
        val paths = mutableSetOf<String>()
        var bytes = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                if (!alive()) throw InterruptedException()
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (name == "$topFolder/" && entry.isDirectory) { zip.closeEntry(); continue }
                if (!name.startsWith("$topFolder/")) throw IOException("Ses modeli klasörü doğrulanamadı.")
                val rel = name.removePrefix("$topFolder/").removeSuffix("/")
                if (rel.isEmpty() || rel.contains('\\') || rel.split('/').any { it.isEmpty() || it == "." || it == ".." })
                    throw IOException("Geçersiz model arşiv yolu.")
                val out = File(root, rel).canonicalFile
                if (!out.path.startsWith(root.path + File.separator) || !paths.add(rel) || paths.size > 512)
                    throw IOException("Geçersiz model arşiv girdisi.")
                if (entry.isDirectory) {
                    if (!out.isDirectory && !out.mkdirs()) throw IOException("Ses modeli klasörü açılamadı.")
                } else {
                    val parent = out.parentFile ?: throw IOException("Ses modeli klasörü açılamadı.")
                    if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Ses modeli klasörü açılamadı.")
                    out.outputStream().use { dest ->
                        while (true) {
                            if (!alive()) throw InterruptedException()
                            val n = zip.read(buf)
                            if (n < 0) break
                            bytes += n
                            if (bytes > maxUnpackedBytes) throw IOException("Ses modeli arşivi çok büyük.")
                            dest.write(buf, 0, n)
                            progress(bytes)
                        }
                    }
                }
                zip.closeEntry()
            }
        }
        if (!hasRequiredFiles(root, required)) throw IOException("Ses modeli dosyaları eksik.")
    }

    fun hasRequiredFiles(dir: File, required: Set<String>): Boolean =
        required.all { File(dir, it).let { f -> f.isFile && f.length() > 0 } }
}
