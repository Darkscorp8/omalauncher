package dev.omalauncher.voice

import dev.omalauncher.theme.Toml
import java.net.URI

internal class SpeechModelManifest private constructor(
    val id: String,
    val name: String,
    val kind: SpeechModelKind,
    val languages: Set<String>,
    val description: String,
    val licence: String,
    val source: String?,
    val sample: String?,
    val speakers: List<String>,
    val roles: Map<String, List<String>>,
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
        val kind: SpeechModelKind? = null,
    ) : Exception(message)

    val size: Long get() = files.sumOf { it.size }

    val host: String get() = files.map { it.host }.distinct().joinToString(", ")

    companion object {
        const val FILE = "model.toml"
        const val MAX_BYTES = 16 * 1024L
        const val MAX_FILES = 12
        const val MAX_TOTAL_BYTES = 4L * 1024 * 1024 * 1024
        val HOSTS = setOf("huggingface.co", "github.com")
        val RESERVED_IDS = setOf("parakeet", "supertonic", SpeechModelChoice.PHONE, "proposals")

        private const val MAX_NAME = 60
        private const val MAX_DESCRIPTION = 600
        private const val MAX_LICENCE = 200
        private const val MAX_LANGUAGES = 120
        private const val MAX_SPEAKERS = 200
        private const val MAX_SPEAKER = 40
        private val ID = Regex("[a-z0-9][a-z0-9-]{0,47}")
        private val LANGUAGE = Regex("[a-z]{2,3}")
        private val PATH = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")
        private val SHA256 = Regex("[0-9a-f]{64}")
        private val KEYS = setOf("id", "name", "kind", "languages", "description", "licence", "source", "file")
        private val VOICE_KEYS = setOf("sample", "speakers")

        fun format(kinds: List<SpeechModelKind>): String =
            buildList {
                add("id = \"short-lowercase-id\"          # a-z, 0-9 and -, up to 48 characters; the folder holding this file has the same name")
                add("name = \"Name shown to the user\"")
                add("kind = \"${kinds.joinToString(" | ") { it.wire }}\"")
                add("languages = [\"ru\"]                 # ISO 639-1 codes the model knows")
                add("description = \"One or two sentences on what it is good at and its size\"")
                add("licence = \"The licence in a few words, such as MIT or CC BY-NC 4.0 (non-commercial)\"")
                add("source = \"https://huggingface.co/owner/repo\"   # optional, the model's page")
                if (kinds.any { it is VoiceKind }) {
                    add("sample = \"https://huggingface.co/owner/repo/resolve/<commit id>/sample.mp3\"   # optional, a short recording of the voice, on the same hosts as the files")
                    add("speakers = [\"Anna\", \"Boris\"]       # only for a model with several voices: their names, in the order of their ids from 0")
                }
                add("")
                add("[roles]                            # which file is read as what: encoder = \"encoder.int8.onnx\", or a list where one is allowed")
                kinds.forEach { add("# ${it.wire}: ${it.roles.joinToString(", ")}") }
                add("")
                add("[[file]]                           # one block per file, at most $MAX_FILES")
                add("name = \"encoder.int8.onnx\"         # a plain file name")
                add("url = \"https://huggingface.co/owner/repo/resolve/<commit id>/encoder.int8.onnx\"   # https on ${HOSTS.joinToString(" or ")}, at a commit, not main")
                add("size = 236314144                   # bytes")
                add("sha256 = \"64 lowercase hex characters\"")
            }.joinToString("\n")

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
            val kindName = string(table, "kind", required = true)!!
            val kind = SpeechModelKind.of(kindName) ?: throw Refused("kind $kindName is not one of ${SpeechModelKind.all.joinToString { it.wire }}")
            try {
                return read(text, table, kind, expectedId)
            } catch (e: Refused) {
                throw Refused(e.message.orEmpty(), kind)
            }
        }

        private fun read(
            text: String,
            table: Map<String, Any>,
            kind: SpeechModelKind,
            expectedId: String?,
        ): SpeechModelManifest {
            val roleKeys = table.keys.filter { it.startsWith("roles.") }
            val keys = if (kind is VoiceKind) KEYS + VOICE_KEYS else KEYS
            val unknown = table.keys.filter { it !in keys && it !in roleKeys }
            if (unknown.isNotEmpty()) throw Refused("${unknown.first()} is not something $FILE says")

            val id = string(table, "id", required = true)!!
            if (!ID.matches(id)) throw Refused("id must be a-z, 0-9 and -, up to 48 characters, starting with a letter or digit")
            if (id in RESERVED_IDS) throw Refused("id $id is taken")
            if (expectedId != null && id != expectedId) throw Refused("id $id is not the name of its folder, $expectedId")
            val name = string(table, "name", required = true)!!
            if (name.length > MAX_NAME || name.any { it.isISOControl() }) throw Refused("name is longer than $MAX_NAME characters or has control characters")
            val description = string(table, "description", required = false).orEmpty()
            if (description.length > MAX_DESCRIPTION) throw Refused("description is longer than $MAX_DESCRIPTION characters")
            val licence = string(table, "licence", required = true)!!
            if (licence.length > MAX_LICENCE) throw Refused("licence is longer than $MAX_LICENCE characters")
            val source = string(table, "source", required = false)?.also { if (!isHttps(it)) throw Refused("source must be an https:// address") }
            val sample = string(table, "sample", required = false)?.also { checkDownload("sample", it) }
            val speakers =
                (table["speakers"] ?: emptyList<Any>()).let { it as? List<*> ?: throw Refused("speakers is a list of names") }.map { (it as? String)?.trim() ?: throw Refused("speakers are names") }
            if (speakers.size > MAX_SPEAKERS) throw Refused("speakers has more than $MAX_SPEAKERS names")
            speakers.firstOrNull { it.isEmpty() || it.length > MAX_SPEAKER || it.any(Char::isISOControl) }?.let { throw Refused("a speaker's name is between 1 and $MAX_SPEAKER characters") }

            val languages =
                (table["languages"] as? List<*> ?: throw Refused("needs languages = [\"xx\"]"))
                    .map { (it as? String)?.let { code -> SpeechModelChoice.normalizeLanguage(code) } ?: throw Refused("languages are text, like \"ru\"") }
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

            val roles = LinkedHashMap<String, List<String>>()
            for (key in roleKeys) {
                val name = key.removePrefix("roles.")
                val role = kind.roles.firstOrNull { it.name == name } ?: throw Refused("a ${kind.wire} has no role $name; its roles are ${kind.roles.joinToString()}")
                val named = (table[key] as? List<*> ?: listOf(table[key])).map { it as? String ?: throw Refused("$key is the name of a file") }
                if (named.isEmpty()) throw Refused("$key names no file")
                if (named.size > 1 && !role.many) throw Refused("$key is one file, not a list")
                named.firstOrNull { file -> files.none { it.name == file } }?.let { throw Refused("role $name names $it, which no [[file]] block has") }
                roles[name] = named
            }
            kind.roles.firstOrNull { it.required && it.name !in roles }?.let { throw Refused("[roles] needs ${it.name} = \"file name\" for a ${kind.wire}") }
            return SpeechModelManifest(id, name, kind, languages, description, licence, source, sample, speakers, roles, files, text)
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

        private fun checkDownload(
            what: String,
            url: String,
        ) {
            if (!isHttps(url)) throw Refused("$what must be an https:// address")
            val host = URI(url).host.lowercase()
            if (host !in HOSTS) throw Refused("$what is on $host; the launcher downloads from ${HOSTS.joinToString(" and ")} only")
            if ("/resolve/main/" in url) throw Refused("$what changes when its repository does: put a commit's id in place of main")
        }

        private fun file(block: Map<String, Any>): Download {
            val unknown = block.keys.firstOrNull { it !in setOf("name", "url", "size", "sha256") }
            if (unknown != null) throw Refused("[[file]] has $unknown, which is not one of name, url, size and sha256")
            val name = block["name"] as? String ?: throw Refused("a [[file]] needs name = \"file name\"")
            if (!PATH.matches(name) || name.endsWith(".part") || name.contains("..")) throw Refused("file name $name is not a plain file name")
            val url = block["url"] as? String ?: throw Refused("$name needs url = \"https://...\"")
            checkDownload("$name's url", url)
            val size = (block["size"] as? Double)?.takeIf { it == Math.rint(it) && it > 0 && it <= MAX_TOTAL_BYTES }?.toLong() ?: throw Refused("$name needs size = bytes, a whole number")
            val sha = (block["sha256"] as? String)?.lowercase()?.takeIf { SHA256.matches(it) } ?: throw Refused("$name needs sha256 = 64 hex characters")
            return Download(name, url, size, sha)
        }
    }
}
