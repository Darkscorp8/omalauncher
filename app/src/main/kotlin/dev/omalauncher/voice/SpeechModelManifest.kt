package dev.omalauncher.voice

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import dev.omalauncher.theme.Toml
import java.io.File
import java.net.URI

internal class SpeechModelManifest private constructor(
    val id: String,
    val name: String,
    val kind: Kind,
    val languages: Set<String>,
    val description: String,
    val licence: String,
    val source: String?,
    val roles: Map<String, String>,
    val files: List<Download>,
    val text: String,
) {
    class Download(
        val name: String,
        val url: String,
        val size: Long,
        val sha256: String,
    ) {
        val host: String get() = URI(url).host
    }

    class Refused(
        message: String,
    ) : Exception(message)

        enum class Kind(
        val wire: String,
        val roles: List<String>,
        private val modelType: String? = null,
    ) {
        TRANSDUCER("transducer", listOf("encoder", "decoder", "joiner", "tokens")),
        NEMO_TRANSDUCER("nemo_transducer", listOf("encoder", "decoder", "joiner", "tokens"), modelType = "nemo_transducer"),
        NEMO_CTC("nemo_ctc", listOf("model", "tokens")),
        PARAFORMER("paraformer", listOf("model", "tokens")),
        SENSE_VOICE("sense_voice", listOf("model", "tokens")),
        ;

        fun config(
            dir: File,
            roles: Map<String, String>,
        ): OfflineRecognizerConfig {
            fun path(role: String) = File(dir, roles.getValue(role)).path
            val model =
                when (this) {
                    TRANSDUCER, NEMO_TRANSDUCER ->
                        OfflineModelConfig(
                            transducer = OfflineTransducerModelConfig(encoder = path("encoder"), decoder = path("decoder"), joiner = path("joiner")),
                            tokens = path("tokens"),
                            modelType = modelType.orEmpty(),
                            numThreads = THREADS,
                        )
                    NEMO_CTC -> OfflineModelConfig(nemo = OfflineNemoEncDecCtcModelConfig(model = path("model")), tokens = path("tokens"), numThreads = THREADS)
                    PARAFORMER -> OfflineModelConfig(paraformer = OfflineParaformerModelConfig(model = path("model")), tokens = path("tokens"), numThreads = THREADS)
                    SENSE_VOICE -> OfflineModelConfig(senseVoice = OfflineSenseVoiceModelConfig(model = path("model")), tokens = path("tokens"), numThreads = THREADS)
                }
            return OfflineRecognizerConfig(modelConfig = model)
        }

        companion object {
            fun of(wire: String): Kind? = entries.firstOrNull { it.wire == wire }
        }
    }

    val size: Long get() = files.sumOf { it.size }

    val host: String get() = files.map { it.host }.distinct().joinToString(", ")

    companion object {
        const val FILE = "model.toml"
        const val MAX_BYTES = 16 * 1024L
        const val MAX_FILES = 12
        const val MAX_TOTAL_BYTES = 4L * 1024 * 1024 * 1024
        val HOSTS = setOf("huggingface.co", "github.com")
        val RESERVED_IDS = setOf("parakeet", SpeechModels.PHONE_RECOGNIZER, "proposals")

        private const val THREADS = 4
        private const val MAX_NAME = 60
        private const val MAX_DESCRIPTION = 600
        private const val MAX_LICENCE = 200
        private const val MAX_LANGUAGES = 120
        private val ID = Regex("[a-z0-9][a-z0-9-]{0,47}")
        private val LANGUAGE = Regex("[a-z]{2,3}")
        private val PATH = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")
        private val SHA256 = Regex("[0-9a-f]{64}")
        private val KEYS = setOf("id", "name", "kind", "languages", "description", "licence", "source", "file")

                fun format(): String =
            """
            id = "short-lowercase-id"          # a-z, 0-9 and -, up to 48 characters; the folder holding this file has the same name
            name = "Name shown to the user"
            kind = "${Kind.entries.joinToString(" | ") { it.wire }}"
            languages = ["ru"]                 # ISO 639-1 codes the model recognizes
            description = "One or two sentences on what it is good at and its size"
            licence = "The licence in a few words, such as MIT or CC BY-NC 4.0 (non-commercial)"
            source = "https://huggingface.co/owner/repo"   # optional, the model's page

            [roles]                            # which file is read as what
            ${Kind.entries.joinToString("\n            ") { "# ${it.wire}: " + it.roles.joinToString(", ") }}

            [[file]]                           # one block per file, at most $MAX_FILES
            name = "encoder.int8.onnx"         # a plain file name
            url = "https://huggingface.co/owner/repo/resolve/<commit id>/encoder.int8.onnx"   # https on ${HOSTS.joinToString(" or ")}, at a commit, not main
            size = 236314144                   # bytes
            sha256 = "64 lowercase hex characters"
            """.trimIndent()

        @Throws(Refused::class)
        fun parse(
            text: String,
            expectedId: String? = null,
        ): SpeechModelManifest {
            if (text.length > MAX_BYTES) throw Refused("$FILE is larger than ${MAX_BYTES / 1024} KB")
            val table =
                try {
                    Toml.parse(text)
                } catch (e: Toml.Error) {
                    throw Refused("$FILE ${e.message}")
                }
            val roleKeys = table.keys.filter { it.startsWith("roles.") }
            val unknown = table.keys.filter { it !in KEYS && it !in roleKeys }
            if (unknown.isNotEmpty()) throw Refused("${unknown.first()} is not something $FILE says")

            val id = string(table, "id", required = true)!!
            if (!ID.matches(id)) throw Refused("id must be a-z, 0-9 and -, up to 48 characters, starting with a letter or digit")
            if (id in RESERVED_IDS) throw Refused("id $id is taken")
            if (expectedId != null && id != expectedId) throw Refused("id $id is not the name of its folder, $expectedId")
            val name = string(table, "name", required = true)!!
            if (name.length > MAX_NAME || name.any { it.isISOControl() }) throw Refused("name is longer than $MAX_NAME characters or has control characters")
            val kindName = string(table, "kind", required = true)!!
            val kind = Kind.of(kindName) ?: throw Refused("kind $kindName is not one of ${Kind.entries.joinToString { it.wire }}")
            val description = string(table, "description", required = false).orEmpty()
            if (description.length > MAX_DESCRIPTION) throw Refused("description is longer than $MAX_DESCRIPTION characters")
            val licence = string(table, "licence", required = true)!!
            if (licence.length > MAX_LICENCE) throw Refused("licence is longer than $MAX_LICENCE characters")
            val source = string(table, "source", required = false)?.also { if (!isHttps(it)) throw Refused("source must be an https:// address") }

            val languages =
                (table["languages"] as? List<*> ?: throw Refused("needs languages = [\"xx\"]"))
                    .map { (it as? String)?.let(SpeechModels::normalizeLanguage) ?: throw Refused("languages are text, like \"ru\"") }
                    .toSet()
            if (languages.isEmpty() || languages.size > MAX_LANGUAGES) throw Refused("languages needs between 1 and $MAX_LANGUAGES codes")
            languages.firstOrNull { !LANGUAGE.matches(it) }?.let { throw Refused("$it is not a language code like \"ru\"") }

            val files =
                (table["file"] as? List<*> ?: throw Refused("needs [[file]] blocks")).map { entry ->
                    @Suppress("UNCHECKED_CAST")
                    file(entry as? Map<String, Any> ?: throw Refused("[[file]] is a block of name, url, size and sha256"))
                }
            if (files.isEmpty() || files.size > MAX_FILES) throw Refused("needs between 1 and $MAX_FILES [[file]] blocks")
            if (files.map { it.name }.distinct().size != files.size) throw Refused("two [[file]] blocks have the same name")
            if (files.sumOf { it.size } > MAX_TOTAL_BYTES) throw Refused("the files add up to more than ${MAX_TOTAL_BYTES shr 30} GB")

            val roles = LinkedHashMap<String, String>()
            for (key in roleKeys) {
                val role = key.removePrefix("roles.")
                if (role !in kind.roles) throw Refused("a ${kind.wire} has no role $role; its roles are ${kind.roles.joinToString()}")
                roles[role] = table[key] as? String ?: throw Refused("$key is the name of a file")
            }
            for (role in kind.roles) {
                val file = roles[role] ?: throw Refused("[roles] needs $role = \"file name\" for a ${kind.wire}")
                if (files.none { it.name == file }) throw Refused("role $role names $file, which no [[file]] block has")
            }
            return SpeechModelManifest(id, name, kind, languages, description, licence, source, roles, files, text)
        }

        private fun string(
            table: Map<String, Any>,
            key: String,
            required: Boolean,
        ): String? {
            val value = table[key] ?: return if (required) throw Refused("needs $key = \"...\"") else null
            val text = (value as? String ?: throw Refused("$key must be text")).trim()
            if (required && text.isEmpty()) throw Refused("$key is empty")
            return text
        }

        private fun isHttps(url: String): Boolean = runCatching { URI(url).let { it.scheme == "https" && !it.host.isNullOrEmpty() } }.getOrDefault(false)

        private fun file(block: Map<String, Any>): Download {
            val unknown = block.keys.firstOrNull { it !in setOf("name", "url", "size", "sha256") }
            if (unknown != null) throw Refused("[[file]] has $unknown, which is not one of name, url, size and sha256")
            val name = block["name"] as? String ?: throw Refused("a [[file]] needs name = \"file name\"")
            if (!PATH.matches(name) || name.endsWith(".part") || name.contains("..")) throw Refused("file name $name is not a plain file name")
            val url = block["url"] as? String ?: throw Refused("$name needs url = \"https://...\"")
            if (!isHttps(url)) throw Refused("$name's url must be an https:// address")
            val host = URI(url).host.lowercase()
            if (host !in HOSTS) throw Refused("$name's url is on $host; the launcher downloads from ${HOSTS.joinToString(" and ")} only")
            if ("/resolve/main/" in url) throw Refused("$name's url changes when its repository does: put a commit's id in place of main")
            val size = (block["size"] as? Double)?.takeIf { it == Math.rint(it) && it > 0 && it <= MAX_TOTAL_BYTES }?.toLong() ?: throw Refused("$name needs size = bytes, a whole number")
            val sha = (block["sha256"] as? String)?.lowercase()?.takeIf { SHA256.matches(it) } ?: throw Refused("$name needs sha256 = 64 hex characters")
            return Download(name, url, size, sha)
        }
    }
}
