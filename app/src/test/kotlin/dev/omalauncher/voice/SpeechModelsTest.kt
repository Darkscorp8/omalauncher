package dev.omalauncher.voice

import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import dev.omalauncher.R
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class SpeechModelsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun fakeModel(
        id: String,
        languages: Set<String>,
        multilingual: Boolean,
    ): SpeechModel =
        SpeechModel(
            id = id,
            labelRes = R.string.voice_recognition_parakeet,
            aboutRes = R.string.voice_parakeet_about,
            deleteRes = R.string.voice_parakeet_delete,
            languages = languages,
            multilingual = multilingual,
            files = ModelFiles(id, "speech", emptyList(), pref = id),
            config = { OfflineRecognizerConfig() },
        )

    private fun writeTarBz2(
        outFile: File,
        entries: List<Pair<String, ByteArray>>,
    ) {
        TarArchiveOutputStream(BZip2CompressorOutputStream(FileOutputStream(outFile))).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            for ((name, bytes) in entries) {
                val entry = TarArchiveEntry(name)
                entry.size = bytes.size.toLong()
                tar.putArchiveEntry(entry)
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
    }

    @Test
    fun registryContainsParakeet() {
        assertEquals(listOf("parakeet", "gigaam"), SpeechModels.ALL.map { it.id })
        assertEquals(ParakeetModel.model, SpeechModels.byId("parakeet"))
        assertEquals(GigaAmModel.model, SpeechModels.byId("gigaam"))
        assertNull(SpeechModels.byId("missing"))
    }

    @Test
    fun languageSpecificModelWinsOverMultilingualWhenDownloaded() {
        val parakeet = fakeModel("parakeet", setOf("en", "ru", "de"), multilingual = true)
        val russian = fakeModel("gigaam", setOf("ru"), multilingual = false)
        val models = listOf(parakeet, russian)

        assertEquals(
            russian,
            SpeechModels.selectModel(models, "ru", null, isDownloaded = { true }, isOn = { true }),
        )
        assertEquals(
            parakeet,
            SpeechModels.selectModel(models, "en", null, isDownloaded = { true }, isOn = { true }),
        )
        assertNull(
            SpeechModels.selectModel(models, "ja", null, isDownloaded = { true }, isOn = { true }),
        )
    }

    @Test
    fun userOverrideAndPhoneChoiceAreRespected() {
        val parakeet = fakeModel("parakeet", setOf("en", "ru"), multilingual = true)
        val russian = fakeModel("gigaam", setOf("ru"), multilingual = false)
        val models = listOf(parakeet, russian)

        assertEquals(
            parakeet,
            SpeechModels.selectModel(models, "ru", "parakeet", isDownloaded = { true }, isOn = { true }),
        )
        assertNull(
            SpeechModels.selectModel(models, "ru", SpeechModels.PHONE_RECOGNIZER, isDownloaded = { true }, isOn = { true }),
        )
    }

    @Test
    fun restoredPreferenceWithoutFilesFallsBackToDownloadedModel() {
        val parakeet = fakeModel("parakeet", setOf("en", "ru"), multilingual = true)
        val russian = fakeModel("gigaam", setOf("ru"), multilingual = false)
        val models = listOf(parakeet, russian)

        assertEquals(
            parakeet,
            SpeechModels.selectModel(
                models = models,
                language = "ru",
                preferredId = "gigaam",
                isDownloaded = { it.id == "parakeet" },
                isOn = { true },
            ),
        )
        assertNull(
            SpeechModels.selectModel(
                models = models,
                language = "ru",
                preferredId = "gigaam",
                isDownloaded = { false },
                isOn = { true },
            ),
        )
    }

    @Test
    fun disabledModelIsSkipped() {
        val parakeet = fakeModel("parakeet", setOf("en", "ru"), multilingual = true)
        val russian = fakeModel("gigaam", setOf("ru"), multilingual = false)
        val models = listOf(parakeet, russian)

        assertEquals(
            parakeet,
            SpeechModels.selectModel(
                models = models,
                language = "ru",
                preferredId = null,
                isDownloaded = { true },
                isOn = { it.id == "parakeet" },
            ),
        )
    }

    @Test
    fun extractsTarBz2AndPreservesOtherFiles() {
        val targetDir = temp.newFolder("speech")
        val existing = File(targetDir, "silero_vad.onnx").apply { writeText("vad") }
        val archive = File(temp.root, "model.tar.bz2")
        writeTarBz2(
            archive,
            listOf(
                "gigaam/encoder.int8.onnx" to "enc".toByteArray(),
                "gigaam/tokens.txt" to "tok".toByteArray(),
            ),
        )

        ArchiveExtractor.extractTarBz2(
            archiveFile = archive,
            targetDir = targetDir,
            expectedFiles = listOf("gigaam/encoder.int8.onnx", "gigaam/tokens.txt"),
        )

        assertEquals("vad", existing.readText())
        assertEquals("enc", File(targetDir, "gigaam/encoder.int8.onnx").readText())
        assertEquals("tok", File(targetDir, "gigaam/tokens.txt").readText())
        assertFalse(File(targetDir, ".extracting").exists())
    }

    @Test
    fun rejectsTraversalAndSizeLimitsWithoutClobberingExistingModel() {
        val targetDir = temp.newFolder("speech-limits")
        val previous = File(targetDir, "gigaam/encoder.int8.onnx").apply {
            parentFile?.mkdirs()
            writeText("working-model")
        }

        val traversal = File(temp.root, "traversal.tar.bz2")
        writeTarBz2(traversal, listOf("../escape.txt" to "bad".toByteArray()))
        assertThrows(IOException::class.java) {
            ArchiveExtractor.extractTarBz2(traversal, targetDir, listOf("gigaam/encoder.int8.onnx"))
        }
        assertFalse(File(temp.root, "escape.txt").exists())
        assertEquals("working-model", previous.readText())

        val oversized = File(temp.root, "oversized.tar.bz2")
        writeTarBz2(oversized, listOf("gigaam/encoder.int8.onnx" to ByteArray(256)))
        assertThrows(IOException::class.java) {
            ArchiveExtractor.extractTarBz2(
                archiveFile = oversized,
                targetDir = targetDir,
                expectedFiles = listOf("gigaam/encoder.int8.onnx"),
                maxExtractedBytes = 64,
            )
        }
        assertEquals("working-model", previous.readText())
        assertFalse(File(targetDir, ".extracting").exists())

        val tooMany = File(temp.root, "many.tar.bz2")
        writeTarBz2(
            tooMany,
            listOf(
                "gigaam/a" to "1".toByteArray(),
                "gigaam/b" to "2".toByteArray(),
                "gigaam/c" to "3".toByteArray(),
            ),
        )
        assertThrows(IOException::class.java) {
            ArchiveExtractor.extractTarBz2(
                archiveFile = tooMany,
                targetDir = targetDir,
                expectedFiles = listOf("gigaam/a"),
                maxEntries = 2,
            )
        }
        assertTrue(previous.exists())
    }
}
