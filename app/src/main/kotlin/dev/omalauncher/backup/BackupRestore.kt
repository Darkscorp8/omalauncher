package dev.omalauncher.backup

import dev.omalauncher.backup.Journal.State
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.FacePage
import dev.omalauncher.widgets.HomeFile
import dev.omalauncher.widgets.HomeStore
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

class RestorePreview internal constructor(
    val backup: Backup,
    internal val targets: List<Pair<Member, Target>>,
    val unknownSections: List<String>,
    val refused: Map<Omission?, Int>,
    val secretWidgets: List<String>,
    val missingApps: List<String>,
    val unreadable: List<String>,
    val packageCount: Int,
) {
    val created: Long get() = backup.manifest.created
    val appVersionCode: Int? get() = backup.manifest.appVersionCode
    val lost: List<String> get() = backup.manifest.lost
    val notes: List<String> get() = backup.manifest.notes
    val encrypted: Boolean get() = backup.encrypted

    internal val launcherSections: List<Section>
        get() {
            val used = targets.mapNotNull { (_, t) -> (t as? Target.Launcher)?.section ?: (t as? Target.Prefs)?.section }.toSet()
            val carried = used.flatMap(BackupSections::carriedBy).toSet()
            return BackupSections.all.filter { it in used || it in carried }
        }

    val linuxParts: Boolean get() = targets.any { (_, t) -> t is Target.Guest || t is Target.SystemLayer }

    val areas: Set<Area>
        get() =
            targets
                .mapNotNull { (_, t) ->
                    when (t) {
                        is Target.Launcher -> t.section.area
                        is Target.Prefs -> t.section.area
                        is Target.Guest -> t.section.area
                        is Target.SystemLayer -> t.section.area
                        is Target.Refused -> null
                    }
                }.toSet()
}

class RestoreReport(
    val applied: List<String>,
    val waiting: List<String>,
    val failed: List<String>,
    val skipped: List<String>,
    val replaced: Boolean = false,
)

class RestoreStatus(
    val undoable: Boolean,
    val waiting: List<String>,
    val packages: List<String>,
    val interrupted: Boolean,
)

class BackupRestore(
    private val env: RestoreEnv,
) {
    private val root = File(env.filesDir, ROOT)
    private val imports = File(root, "imports")
    private val undo = File(root, "undo")
    private val undoTmp = File(root, "undo.tmp")
    private val journalFile = File(root, "journal.json")

    fun preview(
        file: File,
        passphrase: CharArray?,
    ): RestorePreview {
        val backup = BackupReader.open(file, passphrase)
        val targets = backup.members.map { it to RestoreTargets.classify(it.path, backup.encrypted) }
        val byPath = targets.associate { (m, t) -> m.path to t }
        val secrets = ArrayList<String>()
        val missing = LinkedHashSet<String>()
        val unreadable = ArrayList<String>()
        var packages = 0
        backup.read { member, input ->
            when (val target = byPath.getValue(member.path)) {
                is Target.SystemLayer ->
                    if (member.path.endsWith(NATIVE_LIST)) {
                        packages += input.readBytes().toString(Charsets.UTF_8).lines().count { it.isNotBlank() }
                    }
                is Target.Launcher ->
                    when {
                        member.path.startsWith("launcher/widgets/") && member.path.endsWith(".owl") ->
                            if (declaresSecret(input.readBytes().toString(Charsets.UTF_8))) secrets += member.path.substringAfterLast('/')
                        member.path == "launcher/home/${HomeStore.FILE}" -> missing += appPackages(input.readBytes().toString(Charsets.UTF_8))
                    }
                is Target.Prefs -> if (PreferenceJson.decode(input.readBytes()) == null) unreadable += target.name
                else -> Unit
            }
        }
        return RestorePreview(
            backup = backup,
            targets = targets,
            unknownSections = backup.manifest.sections.filter { BackupSections.byId(it) == null },
            refused = targets.filter { it.second is Target.Refused }.groupingBy { (it.second as Target.Refused).omission }.eachCount(),
            secretWidgets = secrets.sorted(),
            missingApps = missing.filterNot(env::isInstalled),
            unreadable = unreadable.sorted(),
            packageCount = packages,
        )
    }

    fun restore(preview: RestorePreview): RestoreReport {
        recover()
        val backup = preview.backup
        val importId = sha256Hex(backup.manifest.toJson())
        val previous = journal()
        val attempt = if (previous?.import == importId) previous.attempt + 1 else 1
        val replaced = previous != null && previous.import != importId && previous.waitingForLinux().isNotEmpty()
        val skipped = ArrayList<String>()
        val sections =
            preview.launcherSections.filter { section ->
                val blocked = (listOf(section) + BackupSections.carriersOf(section)).firstOrNull { it.prefsName?.let(preview.unreadable::contains) == true }
                if (blocked != null) skipped += if (blocked === section) "${section.id}: not readable" else "${section.id}: ${blocked.id} not readable"
                blocked == null
            }
        val dir = importDir(importId, attempt)
        dir.deleteRecursively()
        val staged =
            try {
                RestoreStage.stage(backup, dir, env).also { env.checkpoint("staged") }
            } catch (e: Exception) {
                dir.deleteRecursively()
                throw e
            }
        try {
            env.keepRecoveryCopy("before restore")
            snapshot(importId, attempt, sections)
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
        env.checkpoint("snapshot")

        val guest = guestParts(preview)
        var journal = Journal(importId, attempt, sections.associate { it.id to State.PENDING }, guest.associateWith { State.PENDING })
        Journal.write(journalFile, journal)
        val applied = ArrayList<String>()
        val failed = ArrayList<String>()
        val presentIds = sections.mapTo(HashSet()) { it.id }
        for (section in sections) {
            val carried = BackupSections.carriedBy(section).filter { it.id in presentIds }
            val rollbackGroup = listOf(section) + carried
            journal = journal.copy(current = rollbackGroup.joinToString(",") { it.id })
            Journal.write(journalFile, journal)
            try {
                env.checkpoint("apply:${section.id}")
                LauncherApply(env, dir, staged.encrypted).replace(section)
                journal = journal.withLauncher(section.id, State.DONE)
                applied += section.id
            } catch (e: Exception) {
                failed += "${section.id}: ${e.message ?: e.javaClass.simpleName}"
                for (member in rollbackGroup) {
                    journal = journal.withLauncher(member.id, putBack(member))
                    applied.remove(member.id)
                }
                journal = journal.copy(current = null)
                Journal.write(journalFile, journal)
                break
            }
            journal = journal.copy(current = null)
            Journal.write(journalFile, journal)
        }
        val home = env.linuxHome()
        if (failed.isEmpty() && home != null && guest.isNotEmpty()) {
            val result = RestoreGuest.apply(staged, home, env)
            env.checkpoint("guest")
            skipped += result.skipped
            journal = guestApplied(journal, result)
        } else if (failed.isNotEmpty()) {
            journal = journal.copy(guest = journal.guest.mapValues { (_, s) -> if (s == State.PENDING) State.FAILED else s })
        }
        Journal.write(journalFile, journal)
        if ("widgets" in applied || "widget-identity" in applied || "widget-storage" in applied) {
            runCatching { dev.omalauncher.widgets.WidgetPermissions.resetOnRestore(env.filesDir) }
        }
        if ("widget-connections" in applied || "widgets" in applied || "widget-identity" in applied) {
            runCatching { dev.omalauncher.widgets.WidgetConnections.disableOnRestore(env.filesDir) }
        }
        if (journal.waitingForLinux().isEmpty()) dir.deleteRecursively()
        return RestoreReport(applied, journal.waitingForLinux(), failed, skipped, replaced)
    }

    fun undo(): RestoreReport? {
        recover()
        val info = undoInfo() ?: return null
        val applied = ArrayList<String>()
        val failed = ArrayList<String>()
        for (id in info.sections) {
            val section = BackupSections.byId(id) ?: continue
            try {
                LauncherApply(env, undo, sensitive = true).replace(section)
                applied += id
            } catch (e: Exception) {
                failed += "$id: ${e.message ?: e.javaClass.simpleName}"
                break
            }
        }
        if (failed.isEmpty()) {
            undo.deleteRecursively()
            journal()?.let { Journal.write(journalFile, it.copy(launcher = emptyMap(), current = null)) }
        }
        return RestoreReport(applied, emptyList(), failed, emptyList())
    }

    fun recover(): Boolean {
        undoTmp.deleteRecursively()
        var journal =
            journal() ?: run {
                imports.deleteRecursively()
                return false
            }
        var interrupted = false
        val current = journal.current
        if (current != null) {
            val hasUndo = undoInfo()?.import == journal.import
            val ids = current.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            for (id in ids) {
                val section = BackupSections.byId(id)
                val state = if (section != null && hasUndo) putBack(section) else State.FAILED
                journal = journal.withLauncher(id, state)
            }
            journal = journal.copy(current = null)
            Journal.write(journalFile, journal)
            interrupted = true
        }
        val keep = importDir(journal.import, journal.attempt).name
        imports.listFiles().orEmpty().filter { it.name != keep }.forEach(File::deleteRecursively)
        return interrupted
    }

    fun applyPendingGuest(): RestoreReport? {
        val journal = journal() ?: return null
        val waiting = journal.waitingForLinux()
        if (waiting.isEmpty()) return null
        val home = env.linuxHome() ?: return null
        val dir = importDir(journal.import, journal.attempt)
        val staged = Staged.read(dir)
        if (staged == null) {
            Journal.write(journalFile, waiting.fold(journal) { j, part -> j.withGuest(part, State.FAILED) })
            return RestoreReport(emptyList(), emptyList(), listOf(HOME_PART), emptyList())
        }
        val result = RestoreGuest.apply(staged, home, env)
        env.checkpoint("guest")
        val next = guestApplied(journal, result)
        Journal.write(journalFile, next)
        if (next.waitingForLinux().isEmpty()) dir.deleteRecursively()
        return RestoreReport(waiting.filterNot { it in next.waitingForLinux() }, next.waitingForLinux(), emptyList(), result.skipped)
    }

    fun status(): RestoreStatus {
        val journal = journal()
        return RestoreStatus(
            undoable = undoInfo() != null,
            waiting = journal?.waitingForLinux().orEmpty(),
            packages = packageList(),
            interrupted = journal?.current != null,
        )
    }

    fun packageList(): List<String> {
        val journal = journal() ?: return emptyList()
        if (journal.guest[PACKAGES] != State.PENDING) return emptyList()
        val home = env.linuxHome() ?: return emptyList()
        return File(home, "${RestoreGuest.PROPOSALS}/pacman-native.txt").takeIf { it.isFile }?.readLines()?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
    }

    fun packagesInstalled() {
        val journal = journal() ?: return
        Journal.write(journalFile, journal.withGuest(PACKAGES, State.DONE))
    }

    private fun guestApplied(
        journal: Journal,
        result: GuestResult,
    ): Journal {
        val next = journal.withGuest(HOME_PART, State.DONE).withGuest(SYSTEM_PART, State.DONE)
        return if (result.packages > 0) next.withGuest(PACKAGES, State.PENDING) else next.withGuest(PACKAGES, State.DONE)
    }

    private fun guestParts(preview: RestorePreview): List<String> {
        val parts = ArrayList<String>()
        if (preview.targets.any { (_, t) -> t is Target.Guest }) parts += HOME_PART
        if (preview.targets.any { (_, t) -> t is Target.SystemLayer }) parts += SYSTEM_PART
        if (preview.packageCount > 0) parts += PACKAGES
        return parts
    }

    private fun putBack(section: Section): State =
        try {
            LauncherApply(env, undo, sensitive = true).replace(section)
            State.ROLLED_BACK
        } catch (e: Exception) {
            State.FAILED
        }

    private fun snapshot(
        importId: String,
        attempt: Int,
        sections: List<Section>,
    ) {
        undoTmp.deleteRecursively()
        undoTmp.mkdirs()
        LauncherApply(env, undoTmp, sensitive = true).snapshot(sections)
        Versioned.writeFile(
            File(undoTmp, UNDO_FILE),
            UNDO_VERSION,
            JSONObject().put("import", importId).put("attempt", attempt).put("sections", JSONArray(sections.map { it.id })),
        )
        undo.deleteRecursively()
        Files.move(undoTmp.toPath(), undo.toPath(), ATOMIC_MOVE)
    }

    private class UndoInfo(
        val import: String,
        val sections: List<String>,
    )

    private fun undoInfo(): UndoInfo? {
        val json = Versioned.readFile(File(undo, UNDO_FILE), UNDO_VERSION) ?: return null
        val list = json.getJSONArray("sections")
        return UndoInfo(json.getString("import"), (0 until list.length()).map { list.getString(it) })
    }

    private fun journal() = Journal.read(journalFile)

    private fun importDir(
        importId: String,
        attempt: Int,
    ) = File(imports, "$importId-$attempt")

    companion object {
        const val ROOT = "restore"
        const val HOME_PART = "guest-home"
        const val SYSTEM_PART = "system-layer"
        const val PACKAGES = "packages"
        private const val NATIVE_LIST = "pacman-native.txt"
        private const val UNDO_FILE = "undo.json"
        private const val UNDO_VERSION = 1

        fun declaresSecret(source: String): Boolean = runCatching { Compiler.compile(source).globals.any { it is Global.State && it.secret } }.getOrDefault(false)

        fun appPackages(layout: String): List<String> {
            val decoded = HomeFile.decode(Toml.parse(layout), Style()[Style.COLUMNS])
            return decoded.layout.pages
                .flatMap { page ->
                    when (page) {
                        is FacePage -> emptyList()
                        is TilePage -> page.tiles.mapNotNull { (it as? AppTile)?.app }
                    }
                }.mapNotNull(::packageOf).distinct()
        }

        private fun packageOf(app: String): String? {
            if (listOf("linux:", "owl:", "shortcut:", "app:").any(app::startsWith)) return null
            return app.substringBefore('/').takeIf { it.isNotBlank() }
        }
    }
}
