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
    val backup: BackupArchive,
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

    fun restore(preview: RestorePreview): RestoreReport = restore(preview) {}

    internal fun restore(
        preview: RestorePreview,
        phase: (RestorePhase) -> Unit,
    ): RestoreReport {
        phase(RestorePhase.RECOVER)
        recover()
        phase(RestorePhase.STAGE)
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
            phase(RestorePhase.COPY)
            env.keepRecoveryCopy("before restore")
            phase(RestorePhase.SNAPSHOT)
            snapshot(importId, attempt, sections)
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
        env.checkpoint("snapshot")

        val guest = guestParts(preview)
        val needsPermReset = sections.any { it.id in WIDGET_PERMISSION_SECTIONS }
        val needsConnDisable = sections.any { it.id in WIDGET_CONNECTION_SECTIONS }
        var journal =
            Journal(
                import = importId,
                attempt = attempt,
                launcher = sections.associate { it.id to State.PENDING },
                guest = guest.associateWith { State.PENDING },
                operation = Journal.Operation.RESTORE,
                resetWidgetPermissions = needsPermReset,
                disableWidgetConnections = needsConnDisable,
            )
        phase(RestorePhase.JOURNAL)
        Journal.write(journalFile, journal)
        phase(RestorePhase.APPLY)
        if (needsPermReset) dev.omalauncher.widgets.WidgetPermissions.resetOnRestore(env.filesDir)
        if (needsConnDisable) dev.omalauncher.widgets.WidgetConnections.disableOnRestore(env.filesDir)
        val applied = ArrayList<String>()
        val failed = ArrayList<String>()
        val presentIds = sections.mapTo(HashSet()) { it.id }
        val activeGroup = LinkedHashSet<String>()
        for (section in sections) {
            val rollbackGroup = carryGroup(section, presentIds)
            val groupIds = rollbackGroup.mapTo(LinkedHashSet()) { it.id }
            activeGroup += groupIds
            journal = journal.copy(current = activeGroup.joinToString(","))
            Journal.write(journalFile, journal)
            try {
                env.checkpoint("apply:${section.id}")
                LauncherApply(env, dir, staged.encrypted).replace(section)
                journal = journal.withLauncher(section.id, State.DONE)
                applied += section.id
            } catch (e: Exception) {
                failed += "${section.id}: ${e.message ?: e.javaClass.simpleName}"
                for (id in activeGroup) {
                    val member = BackupSections.byId(id) ?: continue
                    journal = journal.withLauncher(member.id, putBack(member))
                    applied.remove(member.id)
                }
                activeGroup.clear()
                journal = journal.copy(current = null)
                Journal.write(journalFile, journal)
                break
            }
            if (groupIds.all { id -> journal.launcher[id] == State.DONE }) {
                activeGroup.removeAll(groupIds)
                journal = journal.copy(current = activeGroup.takeIf { it.isNotEmpty() }?.joinToString(","))
            }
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
        journal = applyWidgetResets(journal, failed)
        Journal.write(journalFile, journal)
        if (failed.isEmpty()) {
            if (!journal.resetWidgetPermissions && !journal.disableWidgetConnections) {
                journal = journal.copy(current = null, operation = Journal.Operation.NONE)
                Journal.write(journalFile, journal)
            }
        } else if (journal.launcher.values.none { it == State.FAILED }) {
            val resolved = journal.launcher.mapValues { (_, s) -> if (s == State.PENDING) State.ROLLED_BACK else s }
            journal = journal.copy(launcher = resolved, current = null)
            if (!journal.resetWidgetPermissions && !journal.disableWidgetConnections) {
                journal = journal.copy(operation = Journal.Operation.NONE)
            }
            Journal.write(journalFile, journal)
        }
        if (journal.waitingForLinux().isEmpty()) dir.deleteRecursively()
        return RestoreReport(applied, journal.waitingForLinux(), failed, skipped, replaced)
    }

    fun undo(): RestoreReport? {
        recover()
        val info = undoInfo() ?: return null
        val previous = journal()
        val preserveGuest = previous != null && previous.import == info.import
        val attempt = if (preserveGuest) previous.attempt else info.attempt
        val guest = if (preserveGuest) previous.guest else emptyMap()
        val needsPermReset = info.sections.any { it in WIDGET_PERMISSION_SECTIONS }
        val needsConnDisable = info.sections.any { it in WIDGET_CONNECTION_SECTIONS }
        val applied = ArrayList<String>()
        val failed = ArrayList<String>()
        var journal =
            Journal(
                import = info.import,
                attempt = attempt,
                launcher = info.sections.associateWith { State.PENDING },
                guest = guest,
                operation = Journal.Operation.UNDO,
                resetWidgetPermissions = needsPermReset,
                disableWidgetConnections = needsConnDisable,
            )
        Journal.write(journalFile, journal)
        if (needsPermReset) dev.omalauncher.widgets.WidgetPermissions.resetOnRestore(env.filesDir)
        if (needsConnDisable) dev.omalauncher.widgets.WidgetConnections.disableOnRestore(env.filesDir)
        val presentIds = info.sections.toSet()
        val activeGroup = LinkedHashSet<String>()
        for (id in info.sections) {
            val section = BackupSections.byId(id) ?: continue
            val rollbackGroup = carryGroup(section, presentIds)
            val groupIds = rollbackGroup.mapTo(LinkedHashSet()) { it.id }
            activeGroup += groupIds
            journal = journal.copy(current = activeGroup.joinToString(","))
            Journal.write(journalFile, journal)
            try {
                LauncherApply(env, undo, sensitive = true).replace(section)
                journal = journal.withLauncher(id, State.DONE)
                applied += id
            } catch (e: Exception) {
                failed += "$id: ${e.message ?: e.javaClass.simpleName}"
                for (memberId in activeGroup) {
                    val member = BackupSections.byId(memberId) ?: continue
                    journal = journal.withLauncher(member.id, putBack(member))
                    applied.remove(member.id)
                }
                activeGroup.clear()
                journal = journal.copy(current = null)
                Journal.write(journalFile, journal)
                break
            }
            if (groupIds.all { memberId -> journal.launcher[memberId] == State.DONE }) {
                activeGroup.removeAll(groupIds)
                journal = journal.copy(current = activeGroup.takeIf { it.isNotEmpty() }?.joinToString(","))
            }
            Journal.write(journalFile, journal)
        }
        journal = applyWidgetResets(journal, failed)
        Journal.write(journalFile, journal)
        if (failed.isEmpty()) {
            undo.deleteRecursively()
            Journal.write(journalFile, journal.copy(launcher = emptyMap(), current = null, operation = Journal.Operation.NONE))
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
                if (id in WIDGET_PERMISSION_SECTIONS) journal = journal.copy(resetWidgetPermissions = true)
                if (id in WIDGET_CONNECTION_SECTIONS) journal = journal.copy(disableWidgetConnections = true)
            }
            journal = journal.copy(current = null)
            Journal.write(journalFile, journal)
            interrupted = true
        }
        val info = undoInfo()
        if (journal.operation == Journal.Operation.UNDO && info?.import == journal.import) {
            val remaining = journal.launcher.filterValues { it == State.PENDING || it == State.FAILED }.keys.toList()
            for (id in remaining) {
                val section = BackupSections.byId(id) ?: continue
                journal = journal.copy(current = id)
                if (id in WIDGET_PERMISSION_SECTIONS) journal = journal.copy(resetWidgetPermissions = true)
                if (id in WIDGET_CONNECTION_SECTIONS) journal = journal.copy(disableWidgetConnections = true)
                Journal.write(journalFile, journal)
                val state = putBack(section)
                journal = journal.withLauncher(id, state).copy(current = null)
                Journal.write(journalFile, journal)
                interrupted = true
            }
        } else if (journal.operation == Journal.Operation.RESTORE) {
            if (info?.import == journal.import) {
                val failedIds = journal.launcher.filterValues { it == State.FAILED }.keys.toList()
                for (id in failedIds) {
                    val section = BackupSections.byId(id) ?: continue
                    val state = putBack(section)
                    journal = journal.withLauncher(id, state)
                    interrupted = true
                }
            }
            val resolved = journal.launcher.mapValues { (_, s) -> if (s == State.PENDING) State.ROLLED_BACK else s }
            if (resolved != journal.launcher) {
                journal = journal.copy(launcher = resolved)
                Journal.write(journalFile, journal)
            }
        }
        val afterResets = applyWidgetResets(journal, failed = null)
        if (afterResets != journal) {
            journal = afterResets
            Journal.write(journalFile, journal)
        }
        if (!journal.resetWidgetPermissions &&
            !journal.disableWidgetConnections &&
            journal.current == null &&
            journal.launcher.values.none { it == State.FAILED || it == State.PENDING }
        ) {
            if (journal.operation == Journal.Operation.UNDO) undo.deleteRecursively()
            if (journal.operation != Journal.Operation.NONE) {
                journal = journal.copy(launcher = emptyMap(), current = null, operation = Journal.Operation.NONE)
                Journal.write(journalFile, journal)
            }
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

    fun hasPendingInvalidation(): Boolean {
        val journal = journal() ?: return false
        return journal.current != null ||
            journal.resetWidgetPermissions ||
            journal.disableWidgetConnections ||
            journal.operation == Journal.Operation.UNDO ||
            journal.launcher.values.any { it == State.PENDING || it == State.FAILED }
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

    private fun carryGroup(
        section: Section,
        presentIds: Set<String>,
    ): List<Section> {
        val seen = LinkedHashSet<Section>()
        val queue = ArrayDeque<Section>()
        queue += section
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            if (next.id !in presentIds || !seen.add(next)) continue
            BackupSections.carriedBy(next).forEach { queue += it }
            BackupSections.carriersOf(next).forEach { queue += it }
        }
        return seen.toList()
    }

    private fun applyWidgetResets(
        initial: Journal,
        failed: MutableList<String>?,
    ): Journal {
        var journal = initial
        if (journal.resetWidgetPermissions) {
            val anyTouched = WIDGET_PERMISSION_SECTIONS.any { id -> journal.launcher[id]?.let { it != State.PENDING } == true }
            if (!anyTouched && journal.launcher.isNotEmpty() && journal.current == null && failed?.isNotEmpty() == true) {
                journal = journal.copy(resetWidgetPermissions = false)
            } else {
                try {
                    dev.omalauncher.widgets.WidgetPermissions.resetOnRestore(env.filesDir)
                    journal = journal.copy(resetWidgetPermissions = false)
                } catch (e: Exception) {
                    if (failed != null) {
                        failed += "widget-permissions: ${e.message ?: e.javaClass.simpleName}"
                    } else {
                        throw e
                    }
                }
            }
        }
        if (journal.disableWidgetConnections) {
            val anyTouched = WIDGET_CONNECTION_SECTIONS.any { id -> journal.launcher[id]?.let { it != State.PENDING } == true }
            if (!anyTouched && journal.launcher.isNotEmpty() && journal.current == null && failed?.isNotEmpty() == true) {
                journal = journal.copy(disableWidgetConnections = false)
            } else {
                try {
                    dev.omalauncher.widgets.WidgetConnections.disableOnRestore(env.filesDir)
                    journal = journal.copy(disableWidgetConnections = false)
                } catch (e: Exception) {
                    if (failed != null) {
                        failed += "widget-connections: ${e.message ?: e.javaClass.simpleName}"
                    } else {
                        throw e
                    }
                }
            }
        }
        return journal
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
        val attempt: Int,
        val sections: List<String>,
    )

    private fun undoInfo(): UndoInfo? {
        val json = Versioned.readFile(File(undo, UNDO_FILE), UNDO_VERSION) ?: return null
        val list = json.getJSONArray("sections")
        return UndoInfo(json.getString("import"), json.optInt("attempt", 1), (0 until list.length()).map { list.getString(it) })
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
        private val WIDGET_PERMISSION_SECTIONS = setOf("widgets", "widget-identity", "widget-storage")
        private val WIDGET_CONNECTION_SECTIONS = setOf("widget-connections", "widgets", "widget-identity")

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
