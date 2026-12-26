package dev.omalauncher.widgets

import android.content.Context
import android.util.Log
import androidx.annotation.MainThread
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.lang.STORE_APP
import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.SyncedFile
import java.io.File

enum class HomeMove { DONE, NOTHING, CHANGED, BUSY, UNAVAILABLE, LOCKED }

@MainThread
class HomeStore(
    context: Context,
    private val engine: WidgetEngine,
    private val runtime: Runtime,
    private val source: HomeSource,
) {
    private val dir = LauncherData.homeDir(context)
    private val layout get() = engine.layout
    private val shortcuts get() = engine.shortcuts

    /** Keys this launcher doesn't know are written back as they were. */
    private var table: Map<String, Any> = emptyMap()

    private val synced =
        SyncedFile(File(dir, FILE), File(dir, ERRORS), "home's layout") {
            table = HomeFile.encode(table, snapshot(Screen.MAIN), Screen.entries.filter { it != Screen.MAIN && layout.has(it) }.associateWith(::snapshot), shortcuts.items.map { it.toAppItem() })
            Toml.write(table, HomeFile.HEADER)
        }

    private val history = HomeHistory(LauncherData.homeHistoryDir(context), LauncherData.widgetsDir(context))

    val lock = HomeLock(LauncherData.homeLockFile(context))

    init {
        synced.onWritten = ::remember
    }

    val errors get() = synced.errors

    val layoutFile: File get() = synced.file

    val writable get() = ready && synced.readable

    fun settled(): Boolean = synced.flushNow()

    fun rendered(): String = synced.rendered()

    fun currentLayoutText(): String = synced.onDiskText() ?: synced.rendered()

    fun applyWorkspaceLayout(text: String): Boolean {
        val parsed = runCatching { Toml.parse(text) }.getOrNull() ?: return false
        synced.readable = true
        table = parsed
        if ("page" !in parsed) {
            synced.setProblems(listOf("$FILE: no [[page]]; home stays as it is"))
            return false
        }
        holdingSaves { applyTable(parsed, atStart = false) }
        remember(text)
        return true
    }

    fun adopt(text: String) = synced.adopt(text)

    private var ready = false

    private var applying = false

    private var held = false

    fun changed() {
        if (ready && !applying && !held) synced.save()
    }

    fun holdingSaves(block: () -> Unit) {
        held = true
        try {
            block()
        } finally {
            held = false
        }
    }

    suspend fun settle() = synced.settle()

    suspend fun followRestore(reload: suspend () -> Unit) {
        held = true
        try {
            reload()
        } finally {
            held = false
        }
        if (ready) synced.onDiskText()?.let { read(it, atStart = false) }
    }

    fun loaded() {
        if (ready) return
        val text = synced.open()
        ready = true
        val start = source.start
        when (start) {
            HomeAuthority.Start.Fresh -> takeOver()
            is HomeAuthority.Start.Legacy -> {
                if (start.edited) {
                    read(text.orEmpty(), atStart = true)
                } else {
                    table = runCatching { Toml.parse(text.orEmpty()) }.getOrDefault(emptyMap())
                    synced.setProblems(emptyList())
                }
                takeOver()
            }
            HomeAuthority.Start.Current, HomeAuthority.Start.Unreadable, HomeAuthority.Start.Damaged -> read(text.orEmpty(), atStart = true)
            HomeAuthority.Start.Missing -> {
                synced.readable = false
                synced.setProblems(listOf("$FILE is missing, and home lives in it now: home stays empty and nothing is saved until it is back"))
            }
        }
        if (start == HomeAuthority.Start.Current) remember(text.orEmpty())
        synced.start {
            read(it, atStart = false)
            remember(it)
        }
    }

    private fun takeOver() {
        if (synced.create()) source.tookOver()
    }

    private fun read(
        text: String,
        atStart: Boolean,
    ) {
        if (text.isBlank()) {
            synced.readable = true
            synced.setProblems(emptyList())
            table = emptyMap()
            synced.save()
            return
        }
        val parsed =
            try {
                Toml.parse(text)
            } catch (e: Toml.Error) {
                synced.readable = false
                synced.setProblems(listOf("$FILE ${e.message}; nothing in it was applied, and moving things on home won't save it until it's fixed"))
                return
            }
        synced.readable = true
        table = parsed
        // Says nothing about pages, as a file of only `version`: nothing to move, and apps left out mustn't all come off.
        if ("page" !in parsed) {
            synced.setProblems(listOf("$FILE: no [[page]]; home stays as it is"))
            return
        }
        if (applyTable(parsed, atStart)) synced.save()
    }

    private fun applyTable(
        parsed: Map<String, Any>,
        atStart: Boolean,
    ): Boolean {
        val decoded = HomeFile.decode(parsed, layout.columnsOf(Screen.MAIN), layout::columnsOf)
        val problems = ArrayList(decoded.problems)
        val gone = apply(decoded.layout, problems, decoded.leftOutWidgetsStay)
        layout.setLooks(decoded.looks)
        for (screen in Screen.entries) {
            if (screen == Screen.MAIN) continue
            val section = decoded.screens[screen]
            if (section != null) applyOn(screen, section, problems) else if (layout.has(screen)) layout.reset(screen)
        }
        if (atStart && gone) problems.removeAll { it.endsWith(MISSING) }
        synced.setProblems(problems)
        return (atStart && gone) || decoded.screens.any { (screen, l) -> l.columns != layout.columnsOf(screen) }
    }

    fun undo(): HomeMove = move(-1)

    fun redo(): HomeMove = move(1)

    val canUndo: Boolean get() = canMove(-1)

    val canRedo: Boolean get() = canMove(1)

    private fun canMove(delta: Int) = !lock.locked && synced.readable && history.canStep(delta)

    private fun move(delta: Int): HomeMove {
        if (lock.locked) return HomeMove.LOCKED
        if (!synced.readable) return report(HomeMove.UNAVAILABLE)
        if (!synced.flushNow()) return report(HomeMove.BUSY)
        val onDisk = synced.onDiskText()
        return when (val step = history.step(delta, onDisk)) {
            HomeHistory.Step.None -> done(HomeMove.NOTHING)
            HomeHistory.Step.Changed -> {
                onDisk?.let(::remember)
                report(HomeMove.CHANGED)
            }
            HomeHistory.Step.Unavailable -> report(HomeMove.UNAVAILABLE)
            is HomeHistory.Step.To -> {
                val parsed = runCatching { Toml.parse(step.text) }.getOrNull() ?: return report(HomeMove.UNAVAILABLE)
                if (!synced.replace(step.text)) return report(HomeMove.BUSY)
                table = parsed
                holdingSaves { applyTable(parsed, atStart = false) }
                history.seek(step.index)
                done(HomeMove.DONE)
            }
        }
    }

    private fun done(move: HomeMove): HomeMove {
        synced.drop { it in MOVE_PROBLEMS }
        return move
    }

    private fun report(move: HomeMove): HomeMove {
        when (move) {
            HomeMove.CHANGED -> synced.report(CHANGED_PROBLEM)
            HomeMove.BUSY -> synced.report(BUSY_PROBLEM)
            HomeMove.UNAVAILABLE -> synced.report(UNAVAILABLE_PROBLEM)
            HomeMove.DONE, HomeMove.NOTHING, HomeMove.LOCKED -> {}
        }
        return move
    }

    private fun remember(text: String) {
        if (!synced.readable || text.isBlank()) return
        runCatching { history.record(text) }.onFailure { Log.w(TAG, "can't keep home's history", it) }
    }

    private fun snapshot(screen: Screen): HomeLayout = HomeFile.snapshot(layout.columnsOf(screen), engine.itemsByPageOn(screen), { layout.cell(it, screen) }, ::fileKey, layout::look)

    private fun applyOn(
        screen: Screen,
        section: HomeLayout,
        problems: MutableList<String>,
    ) {
        val numbers = HomeFile.numbers(section.pages)
        val cols = layout.columnsOf(screen)
        val onHome = engine.itemsByPageOn(Screen.MAIN).values.flatten().associateBy { it.key }
        val specs = engine.specs.filter(engine::onHome).associateBy { it.file.name }
        val placed = HashSet<String>()
        val moves = ArrayList<Pair<HomeItem, Int>>()
        val cells = HashMap<String, Cell?>()
        val prefix = "${screen.key}."

        fun item(
            tile: Tile,
            where: String,
        ): HomeItem? {
            val key =
                when (tile) {
                    is WidgetTile -> tile.file
                    is AppTile -> shortcutKey(tile.app)
                    is FolderTile -> tile.apps.firstNotNullOfOrNull(::shortcutKey)?.let { first -> shortcuts.items.firstOrNull { it.key == first }?.folder }
                    is AndroidWidgetTile -> androidWidgetKey(tile.id)
                    is StackTile -> stackKey(tile.id)
                }
            val item = key?.let(onHome::get)
            return when {
                item == null -> null.also { problems += "$where: ${(tile as? WidgetTile)?.file ?: (tile as? AppTile)?.app ?: (tile as? AndroidWidgetTile)?.id ?: (tile as? StackTile)?.id ?: "the folder"} isn't on home; the pages at the top put things on home" }
                !placed.add(item.key) -> null.also { problems += "$where: ${item.key} is on this screen already; left out here" }
                else -> item
            }
        }

        section.pages.forEachIndexed { i, entry ->
            val page = numbers[i]
            val where = "${prefix}page ${i + 1}"
            when (entry) {
                is FacePage -> {
                    val item = item(WidgetTile(entry.file), where) ?: return@forEachIndexed
                    if (!item.isFace) problems += "$where: ${entry.file} isn't a face; write it as a tile" else moves += item to page
                }
                is TilePage -> {
                    val taken = ArrayList<Cell>()
                    entry.tiles.forEachIndexed { j, tile ->
                        val at = "$where, tile ${j + 1}"
                        val item = item(tile, at) ?: return@forEachIndexed
                        if (item.isFace) {
                            problems += "$at: ${item.key} is a face; write it as a page, face = \"${item.key}\""
                            return@forEachIndexed
                        }
                        moves += item to page
                        cells[item.key] = cell(tile.cell, sizeOf(item.key, screen, specs, cols), section.columns, cols, item.resizable, taken, at, problems)
                    }
                }
            }
        }

        applying = true
        try {
            for ((item, page) in moves) if (layout.page(item.key, screen) != page) engine.moveToPage(item, page, screen)
            for ((key, cell) in cells) if (cell == null) layout.clearCell(key, screen) else layout.set(key, cell, screen)
            layout.save()
        } finally {
            applying = false
        }
    }

    private fun apply(
        file: HomeLayout,
        problems: MutableList<String>,
        leftOutWidgetsStay: Boolean,
    ): Boolean {
        val numbers = HomeFile.numbers(file.pages)
        val specs = engine.specs.filter(engine::isHomeKind).associateBy { it.file.name }
        val cols = layout.columnsOf(Screen.MAIN)
        var gone = false
        val placed = HashSet<String>()
        val widgets = ArrayList<Pair<WidgetSpec, Int>>()
        val apps = ArrayList<Shortcut>()
        val folders = ArrayList<FolderEntry>()
        val androidWidgets = ArrayList<AndroidWidgetItem>()
        val stacks = ArrayList<StackItem>()
        val cells = HashMap<String, Cell?>()
        val known = shortcuts.items.associateBy { it.key }

        fun widget(
            name: String,
            page: Int,
            face: Boolean,
            where: String,
            allowAnyKind: Boolean = false,
            recordTopLevel: Boolean = true,
        ): WidgetSpec? {
            val spec = specs[name]
            when {
                spec == null -> {
                    gone = true
                    problems += "$where: $name$MISSING"
                }
                !allowAnyKind && spec.isFace != face -> problems += if (face) "$where: $name isn't a face; write it as a tile" else "$where: $name is a face; write it as a page, face = \"$name\""
                !placed.add(name) -> problems += "$where: $name is on home already; left out here"
                else -> {
                    if (recordTopLevel) widgets += spec to page
                    return spec
                }
            }
            return null
        }

        fun app(
            name: String,
            page: Int,
            folder: String?,
            where: String,
            stack: String? = null,
        ): Shortcut? {
            val key = shortcutKey(name)
            val app = key?.let { known[it] ?: newShortcut(it) }
            return when {
                app == null -> null.also { problems += "$where: $name isn't an app on this phone; see the drawer" }
                !placed.add(app.key) -> null.also { problems += "$where: $name is on home already; left out here" }
                else -> app.copy(page = page, folder = folder, stack = stack).also { apps += it }
            }
        }

        fun androidWidget(
            tile: AndroidWidgetTile,
            page: Int,
            where: String,
        ): AndroidWidgetItem? {
            val component = android.content.ComponentName.unflattenFromString(tile.provider)
            if (component == null) {
                problems += "$where: ${tile.provider} isn't a valid widget provider"
                return null
            }
            val key = androidWidgetKey(tile.id)
            if (!placed.add(key)) {
                problems += "$where: ${tile.id} is on home already; left out here"
                return null
            }
            val sizing = engine.androidWidgetInfo(component, tile.profile)
            return AndroidWidgetItem(
                id = tile.id,
                provider = component,
                profile = tile.profile,
                label = tile.label ?: sizing?.label,
                page = page,
                size = sizing?.defaultSize,
                minSize = sizing?.minSize ?: (1 to 1),
                resizable = sizing?.resizable ?: true,
            )
        }

        file.pages.forEachIndexed { i, entry ->
            val page = numbers[i]
            val where = "page ${i + 1}"
            when (entry) {
                is FacePage -> widget(entry.file, page, face = true, where)
                is TilePage -> {
                    val taken = ArrayList<Cell>()
                    entry.tiles.forEachIndexed { j, tile ->
                        val at = "$where, tile ${j + 1}"
                        val key: String
                        val size: Pair<Int, Int>
                        var resizable = tile is WidgetTile
                        when (tile) {
                            is WidgetTile -> {
                                if (widget(tile.file, page, face = false, at) == null) return@forEachIndexed
                                key = tile.file
                                size = sizeOf(key, Screen.MAIN, specs, cols)
                            }
                            is AppTile -> {
                                key = app(tile.app, page, null, at)?.key ?: return@forEachIndexed
                                size = 1 to 1
                            }
                            is FolderTile -> {
                                val first = tile.apps.firstNotNullOfOrNull(::shortcutKey)
                                val folder = first?.let { known[it] }?.folder ?: ("folder:" + System.currentTimeMillis().toString(36) + "-$i-$j")
                                val members = tile.apps.mapNotNull { app(it, page, folder, at) }
                                if (members.isEmpty()) return@forEachIndexed
                                folders += FolderEntry(folder, page, tile.name, together = tile.together)
                                key = folder
                                size = 1 to 1
                            }
                            is AndroidWidgetTile -> {
                                val item = androidWidget(tile, page, at) ?: return@forEachIndexed
                                key = item.key
                                androidWidgets += item
                                resizable = item.resizable
                                size = layout.cell(key, Screen.MAIN)?.let { it.w to it.h } ?: item.size ?: (cols / 2 to 3)
                            }
                            is StackTile -> {
                                key = stackKey(tile.id)
                                if (!placed.add(key)) {
                                    problems += "$at: ${tile.id} is on home already; left out here"
                                    return@forEachIndexed
                                }
                                if (tile.tiles.isEmpty()) {
                                    problems += "$at: stack ${tile.id} has no tiles"
                                    return@forEachIndexed
                                }
                                val members =
                                    tile.tiles.mapIndexedNotNull { k, sub ->
                                        val subAt = "$at, tile ${k + 1}"
                                        when (sub) {
                                            is WidgetTile -> widget(sub.file, page, face = false, subAt, allowAnyKind = true, recordTopLevel = false)?.let { WidgetItem(it.onPage(page)) }
                                            is AppTile -> app(sub.app, page, null, subAt, stack = tile.id)
                                            is FolderTile -> {
                                                val first = sub.apps.firstNotNullOfOrNull(::shortcutKey)
                                                val folder = first?.let { known[it] }?.folder ?: ("folder:" + System.currentTimeMillis().toString(36) + "-$i-$j-$k")
                                                val folderMembers = sub.apps.mapNotNull { app(it, page, folder, subAt, stack = tile.id) }
                                                if (folderMembers.isEmpty()) null
                                                else {
                                                    folders += FolderEntry(folder, page, sub.name, stack = tile.id, together = sub.together)
                                                    Folder(folder, page, folderMembers, sub.name, sub.together)
                                                }
                                            }
                                            is AndroidWidgetTile -> androidWidget(sub, page, subAt)
                                            is StackTile -> {
                                                problems += "$subAt: a stack can't hold another stack"
                                                null
                                            }
                                        }
                                    }
                                if (members.isEmpty()) return@forEachIndexed
                                val active = tile.active.coerceIn(0, members.lastIndex)
                                val minW = members.maxOfOrNull { it.minSize.first } ?: 1
                                val minH = members.maxOfOrNull { it.minSize.second } ?: 1
                                val stackResizable = members.any { it.resizable }
                                val defaultSize =
                                    members.firstNotNullOfOrNull { m ->
                                        when (m) {
                                            is WidgetItem -> m.size
                                            is AndroidWidgetItem -> m.size
                                            else -> null
                                        }
                                    } ?: (cols / 2 to 3)
                                val item = StackItem(tile.id, members, active, page, defaultSize, minW to minH, stackResizable)
                                stacks += item
                                resizable = stackResizable
                                size = layout.cell(key, Screen.MAIN)?.let { it.w to it.h } ?: defaultSize
                            }
                        }
                        if (key in cells) return@forEachIndexed
                        cells[key] = cell(tile.cell, size, file.columns, cols, resizable, taken, at, problems)
                    }
                }
            }
        }

        applying = true
        try {
            for ((spec, page) in widgets) if (layout.page(spec.file.name, Screen.MAIN) != page) engine.moveToPage(WidgetItem(spec), page, Screen.MAIN)
            shortcuts.replace(apps, folders)
            engine.setHomeTiles(androidWidgets, stacks)
            engine.settleUnreferenced(placed, leftOutWidgetsStay)
            for ((key, cell) in cells) if (cell == null) layout.clearCell(key, Screen.MAIN) else layout.set(key, cell, Screen.MAIN)
            layout.save()
        } finally {
            applying = false
        }
        return gone
    }

    private fun sizeOf(
        key: String,
        screen: Screen,
        specs: Map<String, WidgetSpec>,
        cols: Int,
    ): Pair<Int, Int> = layout.cell(key, screen)?.let { it.w to it.h } ?: specs[key]?.size ?: (cols / 2 to 3)

    private fun cell(
        cell: Cell?,
        size: Pair<Int, Int>,
        from: Int,
        to: Int,
        resizable: Boolean,
        taken: MutableList<Cell>,
        at: String,
        problems: MutableList<String>,
    ): Cell? {
        val c = cell?.let { rescaled(it, size, from, to, resizable) }
        return when {
            c == null -> null
            c.x + c.w > to -> null.also { problems += "$at: off the grid's $to columns; it took the first free spot" }
            taken.any { it.overlaps(c) } -> null.also { problems += "$at: overlaps a tile before it; it took the first free spot" }
            else -> c.also { taken += it }
        }
    }

    private fun rescaled(
        c: Cell,
        size: Pair<Int, Int>,
        from: Int,
        to: Int,
        resizable: Boolean,
    ): Cell {
        val sized = if (!resizable) c.copy(w = 1, h = 1) else if (c.w <= 0 || c.h <= 0) c.copy(w = size.first, h = size.second) else c
        return sized.rescaled(from, to)
    }

    private fun fileKey(key: String): String {
        if (!key.startsWith(APP)) return key
        val app = key.removePrefix(APP)
        if ('@' in app) return app
        val pkg = app.substringBefore('/')
        val drawer = runtime.androidApps.apps.filter { it.profile == null && it.component.packageName == pkg }
        return if (drawer.size == 1 && drawer[0].key == app) pkg else app
    }

    private fun shortcutKey(name: String): String? {
        val n = name.trim()
        if (PREFIXES.any { n.startsWith(it) }) return n
        if ('/' in n) return APP + n
        runtime.androidApps.apps.firstOrNull { it.profile == null && it.component.packageName == n }?.let { return APP + it.key }
        return shortcuts.items.firstOrNull { it.key.startsWith(APP) && it.profile == null && it.component?.packageName == n }?.key
    }

    private fun newShortcut(key: String): Shortcut? =
        when {
            key.startsWith(APP) -> runtime.androidApps.apps.firstOrNull { APP + it.key == key }?.let { Shortcut(key, 1, it.label, component = it.component, profile = it.profile) }
            key.startsWith(LINUX) -> runtime.linuxApps.apps.firstOrNull { LINUX + it.id == key }?.let { Shortcut(key, 1, it.name, linux = it) }
            key.startsWith(OWL) -> engine.specs.app(key.removePrefix(OWL))?.let { Shortcut(key, 1, it.name, owl = it.file.name) }
            key.startsWith(SHORTCUT) ->
                runtime.androidApps.shortcuts.firstOrNull { SHORTCUT + it.key == key }?.let {
                    Shortcut(key, 1, it.label, profile = it.profile, androidShortcut = it.ref)
                }
            key == STORE_APP -> Shortcut(key, 1, runtime.looks.storeLabel)
            else -> null
        }

    companion object {
        const val FILE = "layout.toml"
        const val ERRORS = "errors.txt"

        const val GUEST_DIR = ".config/omalauncher/home"

        const val WRITTEN = "home_layout_written"
        private const val MISSING = " isn't in widgets/; left out"
        private const val APP = "app:"
        private const val LINUX = "linux:"
        private const val OWL = "owl:"
        private const val SHORTCUT = "shortcut:"
        private val PREFIXES = listOf(APP, LINUX, OWL, SHORTCUT, STORE_APP)
        private const val TAG = "HomeStore"
        private const val CHANGED_PROBLEM = "$FILE changed outside the launcher; that version is now the newest revision, so undo steps back from it"
        private const val BUSY_PROBLEM = "$FILE is being saved; try undo or redo again in a moment"
        private const val UNAVAILABLE_PROBLEM = "$FILE's history can't be read or its revision is missing; undo and redo are off until it is fixed"
        private val MOVE_PROBLEMS = setOf(CHANGED_PROBLEM, BUSY_PROBLEM, UNAVAILABLE_PROBLEM)
    }
}
