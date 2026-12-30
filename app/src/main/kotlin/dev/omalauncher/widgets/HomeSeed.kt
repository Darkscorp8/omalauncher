package dev.omalauncher.widgets

import dev.omalauncher.apps.ShortcutRef
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import dev.omalauncher.upgrade.mapObjects
import org.json.JSONArray
import org.json.JSONObject

data class SeedItem(
    val item: AppItem,
    val page: Int,
    val folder: String? = null,
    val stack: String? = null,
)

class SavedCopies(
    val layout: String?,
    val items: String?,
    val folders: String?,
)

class HomeSeed(
    val mainColumns: Int = CLASSIC_COLUMNS,
    val ownColumns: Map<Screen, Int> = emptyMap(),
    val cells: Map<Screen, Map<String, Cell>> = emptyMap(),
    val pages: Map<Screen, Map<String, Int>> = emptyMap(),
    val items: List<SeedItem> = emptyList(),
    val folders: List<FolderEntry> = emptyList(),
) {
    companion object {
        val EMPTY = HomeSeed()

        private const val SAVED_VERSION = 1

        fun start(
            start: HomeAuthority.Start,
            file: String?,
            saved: SavedCopies,
        ): HomeSeed = start(start, file) { saved }

        fun start(
            start: HomeAuthority.Start,
            file: String?,
            saved: () -> SavedCopies,
        ): HomeSeed =
            when (start) {
                HomeAuthority.Start.Current -> fromText(file.orEmpty())
                HomeAuthority.Start.Missing, HomeAuthority.Start.Damaged -> EMPTY
                else -> fromSaved(saved())
            }

        fun fromText(text: String): HomeSeed = fromFile(HomeFile.decode(Toml.parse(text), CLASSIC_COLUMNS))

        fun fromSaved(saved: SavedCopies): HomeSeed {
            val layout = Versioned.read(saved.layout, SAVED_VERSION) as? JSONObject
            val items = Versioned.read(saved.items, SAVED_VERSION) as? JSONArray
            val folders = Versioned.read(saved.folders, SAVED_VERSION) as? JSONArray
            val main = layout?.let { savedColumns(it, Screen.MAIN) } ?: CLASSIC_COLUMNS
            val cells = HashMap<Screen, MutableMap<String, Cell>>()
            val pages = HashMap<Screen, MutableMap<String, Int>>()
            for (screen in Screen.entries) {
                cells[screen] = HashMap()
                pages[screen] = HashMap()
            }
            layout?.let { data ->
                for (screen in Screen.entries) {
                    val suffix = suffix(screen)
                    data.optJSONObject("cells$suffix")?.mapEntries { _, c -> Cell(c.getInt("x"), c.getInt("y"), c.getInt("w"), c.getInt("h")) }?.let(cells.getValue(screen)::putAll)
                    data.optJSONObject("pages$suffix")?.let { p -> for (k in p.keys()) pages.getValue(screen)[k] = p.optInt(k, 1) }
                }
            }
            return HomeSeed(
                mainColumns = main,
                ownColumns = Screen.entries.filter { it.ownColumns }.associateWith { s -> layout?.let { savedColumns(it, s) } ?: CLASSIC_COLUMNS },
                cells = cells,
                pages = pages,
                items = items?.mapObjects(::savedItem).orEmpty(),
                folders = folders?.mapObjects { FolderEntry(it.getString("key"), it.optInt("page", 1), it.optString("name").ifEmpty { null }) }.orEmpty(),
            )
        }

        private fun savedColumns(
            data: JSONObject,
            screen: Screen,
        ): Int {
            val main = data.optInt("columns", CLASSIC_COLUMNS).takeIf { it > 0 } ?: CLASSIC_COLUMNS
            return if (screen.ownColumns) data.optInt("columns${suffix(screen)}", main).takeIf { it > 0 } ?: main else main
        }

        private fun suffix(screen: Screen) = if (screen == Screen.MAIN) "" else "_${screen.key}"

        private fun savedItem(o: JSONObject): SeedItem {
            val linux =
                o.optJSONObject("linux")?.let {
                    LinuxApp(
                        name = it.getString("name"),
                        exec = it.getString("exec"),
                        terminal = it.optBoolean("terminal"),
                        id = it.getString("id"),
                        wmClass = it.optString("wmClass").ifEmpty { null },
                        icon = it.optString("icon").ifEmpty { null },
                    )
                }
            return SeedItem(
                item =
                    AppItem(
                        key = o.getString("key"),
                        label = o.getString("label"),
                        component = o.optString("component").ifEmpty { null },
                        profile = if (o.has("profile")) o.getLong("profile") else null,
                        linux = linux,
                        shortcut = o.optJSONObject("shortcut")?.let { ShortcutRef(it.getString("package"), it.getString("id")) },
                    ),
                page = o.optInt("page", 1),
                folder = o.optString("folder").ifEmpty { null },
            )
        }

        fun fromFile(decoded: HomeFile.Decoded): HomeSeed {
            val records = HomeSeedRecords(decoded.items)
            val main = walk(decoded.layout, records) { true }
            val onMain = main.pages.keys + main.items.map { it.item.key }
            val others = Screen.entries.filter { it != Screen.MAIN }.associateWith { s -> decoded.screens[s]?.let { walk(it, records) { key -> key in onMain } } }
            return HomeSeed(
                mainColumns = decoded.layout.columns,
                ownColumns = Screen.entries.filter { it.ownColumns }.associateWith { decoded.screens[it]?.columns ?: decoded.layout.columns },
                cells = mapOf(Screen.MAIN to main.cells) + others.mapValues { it.value?.cells.orEmpty() },
                pages = mapOf(Screen.MAIN to main.pages) + others.mapValues { it.value?.pages.orEmpty() },
                items = main.items,
                folders = main.folders,
            )
        }

        private class Walked(
            val pages: Map<String, Int>,
            val cells: Map<String, Cell>,
            val items: List<SeedItem>,
            val folders: List<FolderEntry>,
        )

        private fun walk(
            layout: HomeLayout,
            records: HomeSeedRecords,
            keep: (String) -> Boolean,
        ): Walked {
            val pages = HashMap<String, Int>()
            val cells = HashMap<String, Cell>()
            val items = ArrayList<SeedItem>()
            val folders = ArrayList<FolderEntry>()
            val taken = HashSet<String>()
            val numbers = HomeFile.numbers(layout.pages)
            layout.pages.forEachIndexed { i, entry ->
                val page = numbers[i]
                when (entry) {
                    is FacePage -> if (keep(entry.file) && taken.add(entry.file)) pages[entry.file] = page
                    is TilePage ->
                        for (tile in entry.tiles) {
                            when (tile) {
                                is WidgetTile ->
                                    if (keep(tile.file) && taken.add(tile.file)) {
                                        pages[tile.file] = page
                                        tile.cell?.takeIf { it.w > 0 && it.h > 0 }?.let { cells[tile.file] = it }
                                    }
                                is AppTile -> {
                                    val record = records.find(tile.app) ?: continue
                                    if (keep(record.key) && taken.add(record.key)) {
                                        place(record.key, page, tile.cell, pages, cells)
                                        items += SeedItem(record, page)
                                    }
                                }
                                is FolderTile -> {
                                    val members = tile.apps.mapNotNull { records.find(it) }.filter { keep(it.key) && it.key !in taken }.distinctBy { it.key }
                                    val first = members.firstOrNull() ?: continue
                                    val folder = "folder:" + first.key
                                    if (!taken.add(folder)) continue
                                    place(folder, page, tile.cell, pages, cells)
                                    folders += FolderEntry(folder, page, tile.name, together = tile.together)
                                    for (member in members) {
                                        taken += member.key
                                        items += SeedItem(member, page, folder)
                                    }
                                }
                                is AndroidWidgetTile -> {
                                    val key = androidWidgetKey(tile.id)
                                    if (keep(key) && taken.add(key)) {
                                        place(key, page, tile.cell, pages, cells)
                                    }
                                }
                                is StackTile -> {
                                    val key = stackKey(tile.id)
                                    if (keep(key) && taken.add(key)) {
                                        pages[key] = page
                                        tile.cell?.takeIf { it.w > 0 && it.h > 0 }?.let { cells[key] = it }
                                        for (sub in tile.tiles) {
                                            when (sub) {
                                                is WidgetTile -> taken += sub.file
                                                is AppTile -> {
                                                    val record = records.find(sub.app) ?: continue
                                                    if (taken.add(record.key)) items += SeedItem(record, page, stack = key)
                                                }
                                                is FolderTile -> {
                                                    val members = sub.apps.mapNotNull { records.find(it) }.filter { it.key !in taken }.distinctBy { it.key }
                                                    val first = members.firstOrNull() ?: continue
                                                    val folder = "folder:" + first.key
                                                    if (!taken.add(folder)) continue
                                                    folders += FolderEntry(folder, page, sub.name, stack = key, together = sub.together)
                                                    for (member in members) {
                                                        taken += member.key
                                                        items += SeedItem(member, page, folder, stack = key)
                                                    }
                                                }
                                                is AndroidWidgetTile -> taken += androidWidgetKey(sub.id)
                                                is StackTile -> {}
                                            }
                                        }
                                    }
                                }
                            }
                        }
                }
            }
            return Walked(pages, cells, items, folders)
        }

        private fun place(
            key: String,
            page: Int,
            cell: Cell?,
            pages: MutableMap<String, Int>,
            cells: MutableMap<String, Cell>,
        ) {
            pages[key] = page
            cell?.let { cells[key] = Cell(it.x, it.y, 1, 1) }
        }
    }
}

internal class HomeSeedRecords(private val records: List<AppItem>) {
    private val byKey by lazy(LazyThreadSafetyMode.NONE) {
        HashMap<String, AppItem>().apply {
            for (item in records) putIfAbsent(item.key, item)
        }
    }

    private val byPackage by lazy(LazyThreadSafetyMode.NONE) {
        HashMap<String, AppItem>().apply {
            for (item in records) {
                if (!item.key.startsWith("app:") || item.profile != null) continue
                val name = item.component?.substringBefore('/') ?: continue
                putIfAbsent(name, item)
            }
        }
    }

    private fun exact(key: String): AppItem? =
        if (records.size < INDEX_THRESHOLD) records.firstOrNull { it.key == key } else byKey[key]

    fun find(app: String): AppItem? =
        when {
            app.startsWith("app:") || app.startsWith("linux:") || app.startsWith("owl:") || app.startsWith("shortcut:") -> exact(app)
            '/' in app -> exact("app:$app")
            else -> byPackage[app]
        }

    private companion object {
        const val INDEX_THRESHOLD = 32
    }
}
