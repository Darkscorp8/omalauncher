package dev.omalauncher.backup

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.voice.VoiceFiles
import dev.omalauncher.widgets.HomeFile
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

internal class LauncherApply(
    private val env: RestoreEnv,
    private val tree: File,
    private val sensitive: Boolean,
) {
    private sealed interface Incoming {
        val rel: String

        class Bytes(
            override val rel: String,
            val bytes: ByteArray,
        ) : Incoming

        class Copy(
            override val rel: String,
            val source: File,
        ) : Incoming
    }

    fun replace(section: Section) {
        val name = section.prefsName
        if (name != null) replacePrefs(section, name) else replaceFiles(section)
    }

    fun snapshot(sections: List<Section>) {
        for (section in sections) {
            val name = section.prefsName
            if (name != null) {
                val values = env.prefs(name).all().filterKeys { allowed(section, it) }.filterValues { it != null }
                AtomicFiles.write(File(tree, "prefs/$name"), PreferenceJson.encode(values))
            } else {
                for (file in owned(section)) {
                    val rel = file.relativeTo(env.filesDir).invariantSeparatorsPath
                    val copy = File(tree, "launcher/$rel")
                    copy.parentFile?.mkdirs()
                    Files.copy(file.toPath(), copy.toPath())
                }
            }
        }
    }

    private fun replacePrefs(
        section: Section,
        name: String,
    ) {
        val source = RestoreTargets.prefsFile(tree, name)
        val incoming = if (source.isFile) PreferenceJson.decode(source.readBytes()) ?: throw IllegalStateException("$name is not readable") else emptyMap()
        val put = incoming.filterKeys { allowed(section, it) }
        val live = env.prefs(name).all()
        val gone = live.keys.filter { allowed(section, it) && it !in put }.toSet()
        env.prefs(name).replace(gone, put)
    }

    private fun replaceFiles(section: Section) {
        val incoming = incoming(section).map(::prepare)
        for (file in owned(section)) Files.deleteIfExists(file.toPath())
        for (item in incoming) {
            val dest = File(env.filesDir, item.rel)
            when (item) {
                is Incoming.Bytes -> AtomicFiles.write(dest, item.bytes)
                is Incoming.Copy -> AtomicFiles.write(dest) { out -> item.source.inputStream().use { it.copyTo(out, BackupFormat.COPY_BYTES) } }
            }
        }
    }

    private fun prepare(item: Incoming): Incoming {
        if (item !is Incoming.Copy) return item
        return when (item.rel) {
            STYLE -> Incoming.Bytes(item.rel, style(item.source.readText()))
            HOME -> Incoming.Bytes(item.rel, home(item.source.readText()))
            else -> if (item.rel.startsWith(VOICE) && item.rel.endsWith(".json")) Incoming.Bytes(item.rel, voice(item.rel, item.source.readText())) else item
        }
    }

    private fun voice(
        rel: String,
        text: String,
    ): ByteArray {
        val data = VoiceFiles.decode(text) ?: throw IllegalStateException("$rel is not readable")
        return VoiceFiles.encode(data).toByteArray()
    }

    private fun style(text: String): ByteArray {
        val table = Toml.parse(text)
        StyleFile.migrate(table)
        val decoded = StyleFile.decode(table)
        return Toml.write(StyleFile.encode(table, decoded.style), StyleFile.HEADER).toByteArray()
    }

    private fun home(text: String): ByteArray {
        val table = Toml.parse(text)
        val version = (table[VERSION_KEY] as? Double)?.toInt() ?: HomeFile.VERSION
        if (version > HomeFile.VERSION) throw IllegalStateException("the home layout is format $version: it needs a newer launcher")
        HomeFile.decode(table, Style()[Style.COLUMNS])
        return text.toByteArray()
    }

    private fun incoming(section: Section): List<Incoming> {
        val base = File(tree, "launcher")
        if (!base.isDirectory) return emptyList()
        return Files.walk(base.toPath()).use { paths ->
            paths.iterator().asSequence()
                .filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                .map { it.toFile() }
                .map { it to it.relativeTo(base).invariantSeparatorsPath }
                .filter { (_, rel) -> BackupSections.owner(rel) == section && RestoreTargets.allowed(section.kind, sensitive) }
                .map { (file, rel) -> Incoming.Copy(rel, file) }
                .toList()
        }
    }

    private fun owned(section: Section): List<File> {
        val found = ArrayList<File>()
        for (path in section.paths) {
            val start = File(env.filesDir, path).toPath()
            if (!Files.exists(start, LinkOption.NOFOLLOW_LINKS)) continue
            if (Files.isSymbolicLink(start)) continue
            if (Files.isRegularFile(start, LinkOption.NOFOLLOW_LINKS)) {
                if (BackupSections.owner(path) == section) found += start.toFile()
                continue
            }
            Files.walk(start).use { walk ->
                walk.iterator().asSequence()
                    .filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                    .map { it.toFile() }
                    .filter { BackupSections.owner(it.relativeTo(env.filesDir).invariantSeparatorsPath) == section }
                    .forEach(found::add)
            }
        }
        return found
    }

    private fun allowed(
        section: Section,
        key: String,
    ) = RestoreTargets.allowed(section.keys[key] ?: section.kind, sensitive)

    companion object {
        private const val STYLE = "style/style.toml"
        private const val HOME = "home/layout.toml"
        private const val VOICE = "voice/"
        private const val VERSION_KEY = "version"
    }
}
