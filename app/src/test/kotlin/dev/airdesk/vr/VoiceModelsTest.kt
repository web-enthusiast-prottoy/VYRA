package dev.airdesk.vr

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceModelsTest {
    @get:Rule val temp = TemporaryFolder()

    private val gzip = ByteArrayOutputStream().apply {
        GZIPOutputStream(this).use { it.write("abc".toByteArray()) }
    }.toByteArray()
    private val first = VoiceModels.Model(
        "first", gzip.size.toLong(), 3,
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
    )
    private val second = first.copy(name = "second")

    @Test
    fun publishesOnlyAfterBothFilesAreVerifiedAndReportsProgress() {
        val dir = temp.root.resolve("models")
        val progress = mutableListOf<Int>()
        VoiceModels.install(dir, listOf(first, second), { gzip.inputStream() }, { false }) {
            assertFalse(dir.exists())
            progress.add(it)
        }
        assertEquals("abc", dir.resolve("first").readText())
        assertEquals("abc", dir.resolve("second").readText())
        assertEquals(100, progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> a <= b })
        assertFalse(temp.root.resolve("models.part").exists())
    }

    @Test
    fun corruptOrIncompleteBundlePreservesExistingFilesAndCanRetry() {
        val dir = temp.newFolder("models")
        dir.resolve("previous").writeText("installed")
        for (invalid in listOf(second.copy(sha256 = "bad"), second.copy(size = 2), second.copy(compressed = 1))) {
            assertThrows(IOException::class.java) {
                VoiceModels.install(dir, listOf(first, invalid), { gzip.inputStream() }, { false }) {}
            }
            assertEquals("installed", dir.resolve("previous").readText())
            assertFalse(temp.root.resolve("models.part").exists())
        }
        assertThrows(IOException::class.java) {
            VoiceModels.install(dir, listOf(first), { gzip.copyOf(gzip.size - 2).inputStream() }, { false }) {}
        }
        VoiceModels.install(dir, listOf(first, second), { gzip.inputStream() }, { false }) {}
        assertEquals("abc", dir.resolve("second").readText())
    }

    @Test
    fun cancellationDuringTransferOrJustBeforeActivationCleansUp() {
        val dir = temp.root.resolve("models")
        for (threshold in listOf(10, 100)) {
            var cancelled = false
            assertThrows(CancellationException::class.java) {
                VoiceModels.install(dir, listOf(first, second), { gzip.inputStream() }, { cancelled }) {
                    cancelled = it >= threshold
                }
            }
            assertFalse(dir.exists())
            assertFalse(temp.root.resolve("models.part").exists())
        }
    }

    @Test
    fun readinessRequiresEveryPinnedFileAtInstalledSize() {
        val dir = temp.newFolder("models")
        val sizes = mapOf(
            "bn.tzf" to 40_115_488L,
            "en-ru-uk.tzf" to 38_257_705L,
            "tinylid.bin" to 4_443_098L,
            "silero_vad.onnx" to 2_204_103L,
        )
        assertFalse(VoiceModels.installed(dir))
        for ((name, size) in sizes) {
            java.io.RandomAccessFile(dir.resolve(name), "rw").use { it.setLength(size) }
        }
        assertTrue(VoiceModels.installed(dir))
        dir.resolve("tinylid.bin").writeText("short")
        assertFalse(VoiceModels.installed(dir))
    }
}
