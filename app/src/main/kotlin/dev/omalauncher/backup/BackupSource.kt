package dev.omalauncher.backup

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

fun interface Selection {
    fun keeps(
        section: Section,
        kind: Kind,
    ): Boolean

    fun only(section: Section): Set<String>? = null

    companion object {
        fun portable(encrypted: Boolean) = Selection { _, kind -> RestoreTargets.allowed(kind, encrypted) }

        val recovery = Selection { section, kind -> section.copied && kind != Kind.TRANSIENT }

        fun beforeUpdate(homeFiles: Collection<String>): Selection {
            val kept = homeFiles.mapTo(HashSet()) { "${BackupSections.GUEST_HOME}/$it" }
            return object : Selection {
                override fun keeps(
                    section: Section,
                    kind: Kind,
                ) = recovery.keeps(section, kind)

                override fun only(section: Section) = kept.takeIf { section.area == Area.LINUX_HOME }
            }
        }
    }
}

typealias GuestCommand = suspend (command: String) -> GuestAnswer

data class GuestAnswer(
    val code: Int,
    val out: String,
)

enum class Omission(
    val english: String,
) {
    DEVICE_BOUND("stays on this phone; set it up again if needed"),
    PASSPHRASE("needs a passphrase to be included"),
    REBUILT("rebuilt by the launcher or Linux setup"),
    CHANGED("changed while it was copied, so it was left out"),
    NOT_RUNNING("Linux was not running, so this is unknown"),
    UNREADABLE("Linux did not answer, so this is unknown"),
    NOT_ARCHIVED("Linux system files are not in this copy"),
    NOT_UPDATED("an update doesn't change it, so it is not in this copy"),
}

data class Left(
    val area: Area,
    val section: String,
    val omission: Omission,
    val detail: String? = null,
) {
    fun line(): String = "$section: ${omission.english}" + detail?.let { " ($it)" }.orEmpty()
}

class Entry(
    val section: String,
    val area: Area,
    val item: Item,
)

class Plan(
    val created: Long,
    val appVersionCode: Int?,
    val entries: List<Entry>,
    val left: List<Left>,
    val notes: List<String>,
) {
    val sections: List<String> get() = entries.map { it.section }.distinct()

    val areas: Set<Area> get() = entries.map { it.area }.toSet()

    fun manifest(): Manifest =
        Manifest(
            source = Manifest.Source.APP,
            created = created,
            sections = sections,
            appVersionCode = appVersionCode,
            lost = left.map(Left::line),
            notes = notes,
        )

    fun dropping(path: String): Plan {
        val entry = entries.firstOrNull { it.item.path == path } ?: error("no archive entry $path to drop")
        return Plan(
            created,
            appVersionCode,
            entries.filterNot { it.item.path == path },
            left + Left(entry.area, entry.section, Omission.CHANGED, path),
            notes,
        )
    }
}

class BackupSource(
    private val filesDir: File,
    private val preferences: (String) -> Map<String, Any?>,
    private val modeOf: (Path) -> Int,
    private val appVersionCode: Int?,
) {
    sealed interface Linux {
        data object NotInstalled : Linux

        data object NotRequested : Linux

        data object NotRunning : Linux

        class Running(
            val command: GuestCommand,
        ) : Linux
    }

    suspend fun plan(
        selection: Selection,
        linux: Linux,
        created: Long,
    ): Plan {
        val gather = Gather(selection)
        if (linux == Linux.NotInstalled) gather.notes += "Linux is not installed: no Linux home or package list"
        for (section in BackupSections.all) {
            if (linux == Linux.NotInstalled && section.isLinux()) continue
            when {
                section.paths.isEmpty() -> gather.packages(section, linux)
                section.paths.all { it.startsWith("prefs/") } -> gather.prefsFile(section)
                else -> gather.files(section)
            }
        }
        if (gather.skipped > 0) gather.notes += "${gather.skipped} special files (sockets, pipes, devices) were not backed up"
        return Plan(created, appVersionCode, gather.entries, gather.left, gather.notes)
    }

    private inner class Gather(
        private val selection: Selection,
    ) {
        val entries = ArrayList<Entry>()
        val left = ArrayList<Left>()
        val notes = ArrayList<String>()
        var skipped = 0

        fun files(section: Section) {
            val present = section.paths.flatMap(::resolve)
            if (present.isEmpty()) return
            if (!selection.keeps(section, section.kind)) {
                left += Left(section.area, section.id, omission(section.kind))
                return
            }
            if (section.paths.any(::isLinuxSystem)) {
                left += Left(section.area, section.id, Omission.NOT_ARCHIVED)
                return
            }
            val only = selection.only(section)
            if (only == null) {
                for (rel in present) walk(section, rel)
                return
            }
            left += Left(section.area, section.id, Omission.NOT_UPDATED)
            only.sorted()
                .filter { rel -> present.any { rel == it || rel.startsWith("$it/") } && Files.exists(File(filesDir, rel).toPath(), LinkOption.NOFOLLOW_LINKS) }
                .forEach { walk(section, it) }
        }

        fun prefsFile(section: Section) {
            val name = section.paths.single().removePrefix("prefs/")
            val values = preferences(name)
            if (values.isEmpty()) return
            val kept = LinkedHashMap<String, Any?>()
            val dropped = LinkedHashMap<Omission, MutableList<String>>()
            for ((key, value) in values) {
                val kind = section.keys[key] ?: section.kind
                if (selection.keeps(section, kind)) kept[key] = value else dropped.getOrPut(omission(kind)) { ArrayList() } += key
            }
            for ((omission, keys) in dropped) left += Left(section.area, section.id, omission, keys.sorted().joinToString(", "))
            if (kept.isEmpty()) return
            val bytes = PreferenceJson.encode(kept)
            add(section, Item.Regular(section.paths.single(), bytes.size.toLong()) { ByteArrayInputStream(bytes) })
        }

        suspend fun packages(
            section: Section,
            linux: Linux,
        ) {
            when (linux) {
                Linux.NotInstalled, Linux.NotRequested -> Unit
                Linux.NotRunning -> left += Left(section.area, section.id, Omission.NOT_RUNNING)
                is Linux.Running ->
                    for ((member, arguments) in PACKAGE_LISTS) packageList(section, linux.command, member, arguments)
            }
        }

        private suspend fun packageList(
            section: Section,
            command: GuestCommand,
            member: String,
            arguments: String,
        ) {
            val answer =
                try {
                    command("timeout $PACKAGE_SECONDS pacman $arguments")
                } catch (e: IOException) {
                    left += Left(section.area, section.id, Omission.UNREADABLE, e.message)
                    return
                }
            if (answer.code != 0 && !(answer.code == PACMAN_NO_MATCH && answer.out.isEmpty())) {
                left += Left(section.area, section.id, Omission.UNREADABLE, "pacman exited with ${answer.code}")
                return
            }
            val bytes = answer.out.toByteArray(Charsets.UTF_8)
            add(section, Item.Regular(member, bytes.size.toLong()) { ByteArrayInputStream(bytes) })
        }

        private fun walk(
            section: Section,
            rel: String,
        ) {
            if (section.except.any { BackupSections.matches(it, rel) }) return
            val file = File(filesDir, rel)
            val path = file.toPath()
            val member = member(rel)
            when {
                Files.isSymbolicLink(path) -> add(section, Item.Link(member, Files.readSymbolicLink(path).toString()))
                Files.isDirectory(path) -> {
                    add(section, Item.Directory(member, modeOf(path)))
                    file.list().orEmpty().sorted().forEach { walk(section, "$rel/$it") }
                }
                Files.isRegularFile(path) -> add(section, Item.Regular.of(member, file, modeOf(path)))
                else -> skipped++
            }
        }

        private fun add(
            section: Section,
            item: Item,
        ) {
            entries += Entry(section.id, section.area, item)
        }

        private fun resolve(path: String): List<String> {
            if ('*' !in path) return if (Files.exists(File(filesDir, path).toPath(), LinkOption.NOFOLLOW_LINKS)) listOf(path) else emptyList()
            val parent = path.substringBeforeLast('/')
            val name = BackupSections.glob(path.substringAfterLast('/'))
            return File(filesDir, parent).list().orEmpty().sorted().filter(name::matches).map { "$parent/$it" }
        }

        private fun omission(kind: Kind): Omission =
            when (kind) {
                Kind.DEVICE_BOUND -> Omission.DEVICE_BOUND
                Kind.SENSITIVE -> Omission.PASSPHRASE
                Kind.REBUILDABLE, Kind.TRANSIENT -> Omission.REBUILT
                Kind.INCLUDE -> error("included data has no omission")
            }
    }

    private companion object {
        const val PACKAGE_SECONDS = 60
        const val PACMAN_NO_MATCH = 1
        val PACKAGE_LISTS = listOf("guest/system-layer/pacman-native.txt" to "-Qqen", "guest/system-layer/pacman-foreign.txt" to "-Qqem")

        fun Section.isLinux() = paths.isEmpty() || paths.any { it == BackupSections.LINUX_ROOT || it.startsWith("${BackupSections.LINUX_ROOT}/") }

        fun isLinuxSystem(path: String): Boolean {
            val inLinux = path == BackupSections.LINUX_ROOT || path.startsWith("${BackupSections.LINUX_ROOT}/")
            val inHome = path == BackupSections.GUEST_HOME || path.startsWith("${BackupSections.GUEST_HOME}/")
            return inLinux && !inHome
        }

        fun member(rel: String): String =
            when {
                rel == BackupSections.GUEST_HOME -> "guest/home"
                rel.startsWith("${BackupSections.GUEST_HOME}/") -> "guest/home/" + rel.removePrefix("${BackupSections.GUEST_HOME}/")
                rel == BackupSections.LINUX_ROOT || rel.startsWith("${BackupSections.LINUX_ROOT}/") ->
                    error("Linux files outside the home have no place in the archive yet: $rel")
                else -> "launcher/$rel"
            }
    }
}
