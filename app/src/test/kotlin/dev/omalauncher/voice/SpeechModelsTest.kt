package dev.omalauncher.voice

import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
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
    ): RecognizerModel =
        RecognizerModel(
            id = id,
            label = { id },
            about = { id },
            delete = { id },
            languages = languages,
            multilingual = multilingual,
            files = ModelFiles(id, id, "speech", emptyList(), pref = id),
            engine = Recognizer { OfflineRecognizerConfig() },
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
    fun theLauncherCarriesOnlyParakeet() {
        assertEquals(listOf("parakeet"), SpeechModels.builtin.map { it.id })
        assertEquals(ParakeetModel.model, SpeechModels.builtin.single())
    }

    @Test
    fun supertonicIsTheOnlyVoiceTheLauncherCarries() {
        assertEquals(listOf(SupertonicModel.model), VoiceModels.builtin)
    }

    @Test
    fun aVoiceIsPickedForALanguageTheSameWayAsARecognizer() {
        fun voice(
            id: String,
            languages: Set<String>,
        ) = VoiceModel(id, { id }, { id }, { id }, null, languages, languages.size > 1, ModelFiles(id, id, "voices/$id", emptyList(), pref = id), Reader(1, { _, _ -> id }, { OfflineTtsConfig() }))
        val many = voice("many", setOf("en", "ru", "id"))
        val russian = voice("russian", setOf("ru"))
        val voices = listOf(many, russian)

        fun pick(
            language: String,
            preferred: String? = null,
        ) = VoiceModels.selectModel(voices, language, preferred, isDownloaded = { true }, isOn = { true })
        assertEquals(russian, pick("ru"))
        assertEquals(many, pick("ru", "many"))
        assertEquals(many, pick("in"))
        assertNull(pick("ru", SpeechModelChoice.PHONE))
        assertNull(pick("zh"))
    }

    @Test
    fun languageSpecificModelWinsOverMultilingualWhenDownloaded() {
        val parakeet = fakeModel("parakeet", setOf("en", "ru", "de"), multilingual = true)
        val russian = fakeModel("russian", setOf("ru"), multilingual = false)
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
        val russian = fakeModel("russian", setOf("ru"), multilingual = false)
        val models = listOf(parakeet, russian)

        assertEquals(
            parakeet,
            SpeechModels.selectModel(models, "ru", "parakeet", isDownloaded = { true }, isOn = { true }),
        )
        assertNull(
            SpeechModels.selectModel(models, "ru", SpeechModelChoice.PHONE, isDownloaded = { true }, isOn = { true }),
        )
    }

    @Test
    fun restoredPreferenceWithoutFilesFallsBackToDownloadedModel() {
        val parakeet = fakeModel("parakeet", setOf("en", "ru"), multilingual = true)
        val russian = fakeModel("russian", setOf("ru"), multilingual = false)
        val models = listOf(parakeet, russian)

        assertEquals(
            parakeet,
            SpeechModels.selectModel(
                models = models,
                language = "ru",
                preferredId = "russian",
                isDownloaded = { it.id == "parakeet" },
                isOn = { true },
            ),
        )
        assertNull(
            SpeechModels.selectModel(
                models = models,
                language = "ru",
                preferredId = "russian",
                isDownloaded = { false },
                isOn = { true },
            ),
        )
    }

    @Test
    fun disabledModelIsSkipped() {
        val parakeet = fakeModel("parakeet", setOf("en", "ru"), multilingual = true)
        val russian = fakeModel("russian", setOf("ru"), multilingual = false)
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
