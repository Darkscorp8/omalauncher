package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SpeechModelManifestTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val hf = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-transducer-giga-am-v2-russian-2025-04-19/resolve/4b2e5c1f0b8a3d9e7c6f5a4b3c2d1e0f9a8b7c6d"

    private fun manifest(
        head: String = "",
        roles: String = "encoder = \"encoder.int8.onnx\"\ndecoder = \"decoder.onnx\"\njoiner = \"joiner.onnx\"\ntokens = \"tokens.txt\"",
        files: String =
            "[[file]]\nname = \"encoder.int8.onnx\"\nurl = \"$hf/encoder.int8.onnx\"\nsize = 236314144\nsha256 = \"b51efc61e3c0037ad1cb804079975468de3d175324fe8323aef5be4f5c6a38a1\"\n" +
                "[[file]]\nname = \"decoder.onnx\"\nurl = \"$hf/decoder.onnx\"\nsize = 3331651\nsha256 = \"208e24cc150fb0ebca3fab169502796daa12e0255dcf7b4acf65015c436e9f76\"\n" +
                "[[file]]\nname = \"joiner.onnx\"\nurl = \"$hf/joiner.onnx\"\nsize = 1440448\nsha256 = \"4b02eced18e033fc5173e6c47b6ab166b5efea8d35c3f33a6755ff0d622fb5b0\"\n" +
                "[[file]]\nname = \"tokens.txt\"\nurl = \"$hf/tokens.txt\"\nsize = 196\nsha256 = \"17cc514451bcceac9c280068c71502f8448f99e9fb1456b8d0761651fd0392f2\"\n",
    ) = "id = \"giga-ru\"\nname = \"GigaAM v2, Russian\"\nkind = \"nemo_transducer\"\nlanguages = [\"ru\"]\ndescription = \"Russian speech\"\nlicence = \"non-commercial\"\n$head\n[roles]\n$roles\n$files"

    private fun refusal(text: String): String = runCatching { SpeechModelManifest.parse(text) }.exceptionOrNull().let { (it as? SpeechModelManifest.Refused)?.message ?: error("parsed: $it") }

    @Test
    fun aCompleteManifestParsesIntoWhatTheRecognizerNeeds() {
        val m = SpeechModelManifest.parse(manifest())
        assertEquals("giga-ru", m.id)
        assertEquals(SpeechModelManifest.Kind.NEMO_TRANSDUCER, m.kind)
        assertEquals(setOf("ru"), m.languages)
        assertEquals(236314144L + 3331651 + 1440448 + 196, m.size)
        assertEquals("huggingface.co", m.host)
        assertEquals("non-commercial", m.licence)
        val config = m.kind.config(File("/speech/giga-ru"), m.roles).modelConfig
        assertEquals(File("/speech/giga-ru", "encoder.int8.onnx").path, config.transducer.encoder)
        assertEquals(File("/speech/giga-ru", "tokens.txt").path, config.tokens)
        assertEquals("nemo_transducer", config.modelType)
    }

    @Test
    fun theLanguageOfAnIndonesianModelIsTheOneAndroidCallsIt() {
        val m = SpeechModelManifest.parse(manifest().replace("languages = [\"ru\"]", "languages = [\"in\", \"en\"]"))
        assertEquals(setOf("id", "en"), m.languages)
    }

    @Test
    fun everyKindBuildsAConfigFromItsOwnRoles() {
        for (kind in SpeechModelManifest.Kind.entries) {
            val roles = kind.roles.associateWith { "$it.onnx" }
            val config = kind.config(File("/d"), roles).modelConfig
            assertEquals(kind.wire, File("/d", roles.getValue("tokens")).path, config.tokens)
        }
        assertNotNull(SpeechModelManifest.Kind.NEMO_CTC.config(File("/d"), mapOf("model" to "m.onnx", "tokens" to "t.txt")).modelConfig.nemo)
    }

    @Test
    fun theFormatTheAgentIsGivenNamesEveryKindAndHost() {
        val format = SpeechModelManifest.format()
        for (kind in SpeechModelManifest.Kind.entries) assertTrue(kind.wire, format.contains(kind.wire))
        for (host in SpeechModelManifest.HOSTS) assertTrue(host, format.contains(host))
        assertTrue(format.contains("[[file]]"))
        assertTrue(format.contains("[roles]"))
    }

    @Test
    fun aRuleBrokenIsRefusedWithWhatToFix() {
        assertTrue(refusal(manifest().replace("id = \"giga-ru\"", "id = \"parakeet\"")).contains("taken"))
        assertTrue(refusal(manifest().replace("id = \"giga-ru\"", "id = \"Giga Ru\"")).contains("id must be"))
        assertTrue(refusal(manifest().replace("kind = \"nemo_transducer\"", "kind = \"whisper\"")).contains("kind whisper"))
        assertTrue(refusal(manifest().replace("/resolve/4b2e5c1f0b8a3d9e7c6f5a4b3c2d1e0f9a8b7c6d/", "/resolve/main/")).contains("commit"))
        assertTrue(refusal(manifest().replace("licence = \"non-commercial\"", "")).contains("licence"))
        assertTrue(refusal(manifest(head = "shell = \"rm\"")).contains("shell"))
        assertTrue(refusal(manifest().replace("https://huggingface.co", "http://huggingface.co")).contains("https"))
        assertTrue(refusal(manifest().replace("https://huggingface.co", "https://example.com")).contains("example.com"))
        assertTrue(refusal(manifest().replace("size = 196", "size = 19.5")).contains("size"))
        assertTrue(refusal(manifest().replace("17cc514451bcceac9c280068c71502f8448f99e9fb1456b8d0761651fd0392f2", "abc")).contains("sha256"))
        assertTrue(refusal(manifest().replace("name = \"tokens.txt\"", "name = \"../tokens.txt\"")).contains("plain file name"))
        assertTrue(refusal(manifest().replace("name = \"joiner.onnx\"", "name = \"decoder.onnx\"")).contains("same name"))
        assertTrue(refusal(manifest(roles = "encoder = \"encoder.int8.onnx\"")).contains("decoder"))
        assertTrue(refusal(manifest(roles = "encoder = \"gone.onnx\"\ndecoder = \"decoder.onnx\"\njoiner = \"joiner.onnx\"\ntokens = \"tokens.txt\"")).contains("gone.onnx"))
        assertTrue(refusal(manifest(roles = "encoder = \"encoder.int8.onnx\"\ndecoder = \"decoder.onnx\"\njoiner = \"joiner.onnx\"\ntokens = \"tokens.txt\"\nmodel = \"tokens.txt\"")).contains("no role model"))
    }

    @Test
    fun aManifestNamedForAnotherFolderOrTooLargeIsRefused() {
        assertTrue(runCatching { SpeechModelManifest.parse(manifest(), expectedId = "other") }.exceptionOrNull()!!.message!!.contains("other"))
        assertTrue(refusal(manifest() + "#" + "x".repeat(SpeechModelManifest.MAX_BYTES.toInt())).contains("larger"))
    }

    @Test
    fun aFolderOfProposalsKeepsTheGoodOnesAndSaysWhyTheOthersWereLeftOut() {
        val root = temp.newFolder("proposals")

        fun folder(
            name: String,
            text: String,
            extra: String? = null,
        ) {
            File(root, name).mkdirs()
            File(root, "$name/model.toml").writeText(text)
            if (extra != null) File(root, "$name/$extra").writeText("x")
        }
        folder("giga-ru", manifest())
        folder("other", manifest().replace("giga-ru", "other"), extra = "model.bin")
        folder("mine", manifest().replace("giga-ru", "mine"))
        folder("broken", "not toml")
        File(root, "stray.txt").writeText("x")

        val scan = SpeechModelProposals.scan(root, taken = setOf("mine"))
        assertEquals(listOf("giga-ru"), scan.proposals.map { it.manifest.id })
        assertEquals(setOf("other", "mine", "broken"), scan.refused.map { it.substringBefore(":") }.toSet())
        assertFalse(scan.refused.any { it.startsWith("giga-ru") })
    }

    @Test
    fun discardingAProposalRemovesItsFolder() {
        val root = temp.newFolder("proposals")
        File(root, "giga-ru").mkdirs()
        File(root, "giga-ru/model.toml").writeText(manifest())
        val proposal = SpeechModelProposals.scan(root, emptySet()).proposals.single()
        SpeechModelProposals.discard(proposal)
        assertFalse(File(root, "giga-ru").exists())
    }

    @Test
    fun theSearchPromptNamesTheLanguageTheKindsAndWhereToWrite() {
        val prompt = SpeechModelSearch.prompt("ru", "Russian", listOf("Parakeet"))
        assertTrue(prompt.contains("Russian (ru)"))
        assertTrue(prompt.contains("nemo_transducer"))
        assertTrue(prompt.contains("~/.config/omalauncher/speech/proposals/<id>/"))
        assertTrue(prompt.contains("Parakeet"))
    }
}
