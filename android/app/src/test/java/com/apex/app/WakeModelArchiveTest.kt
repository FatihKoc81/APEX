package com.apex.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class WakeModelArchiveTest {
    private val modelRoot = "fixture"
    private val required = setOf("am/final.mdl", "conf/mfcc.conf")
    private fun zip(entries: List<Pair<String,String>>): ByteArray = ByteArrayOutputStream().let { out ->
        ZipOutputStream(out).use { zip ->
            entries.forEach { (path,text) -> zip.putNextEntry(ZipEntry(path)); zip.write(text.toByteArray()); zip.closeEntry() }
        }
        out.toByteArray()
    }
    private fun fixture(): ByteArray = zip(required.map { "$modelRoot/$it" to "model" })
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test fun verifiesShaAndSizeBeforeExtracting() {
        val bytes = fixture()
        WakeModelArchive.verify(ByteArrayInputStream(bytes), bytes.size.toLong(), sha(bytes)) { true }
        assertThrows(IOException::class.java) {
            WakeModelArchive.verify(ByteArrayInputStream(bytes), bytes.size.toLong(), "0".repeat(64)) { true }
        }
        assertThrows(IOException::class.java) {
            WakeModelArchive.verify(ByteArrayInputStream(bytes), bytes.size.toLong() - 1, sha(bytes)) { true }
        }
    }

    @Test fun extractsAllExpectedFilesReportsProgressAndRejectsTraversal() {
        val root = Files.createTempDirectory("wake-archive-test-").toFile()
        try {
            val stage = File(root,"stage").apply { mkdir() }
            val updates = mutableListOf<Long>()
            WakeModelArchive.unpack(ByteArrayInputStream(fixture()),stage,modelRoot,required,100L,{true},updates::add)
            assertEquals(10L,updates.last())
            assertTrue(WakeModelArchive.hasRequiredFiles(stage,required))
            val traversal = zip(listOf("$modelRoot/../bad.txt" to "blocked"))
            assertThrows(IOException::class.java) {
                WakeModelArchive.unpack(ByteArrayInputStream(traversal),stage,modelRoot,required,100L,{true}) {}
            }
            assertFalse(File(root,"bad.txt").exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun incompleteOversizedOrCancelledArchiveDoesNotValidate() {
        val stage = Files.createTempDirectory("wake-archive-test-").toFile()
        try {
            val incomplete = zip(listOf("$modelRoot/am/final.mdl" to "missing the config"))
            assertThrows(IOException::class.java) {
                WakeModelArchive.unpack(ByteArrayInputStream(incomplete),stage,modelRoot,required,100L,{true}) {}
            }
            assertThrows(IOException::class.java) {
                WakeModelArchive.unpack(ByteArrayInputStream(fixture()),stage,modelRoot,required,3L,{true}) {}
            }
            assertThrows(InterruptedException::class.java) {
                WakeModelArchive.unpack(ByteArrayInputStream(fixture()),stage,modelRoot,required,100L,{false}) {}
            }
        } finally { stage.deleteRecursively() }
    }
}
