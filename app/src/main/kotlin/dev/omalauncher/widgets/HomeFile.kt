package dev.omalauncher.widgets

import dev.omalauncher.apps.ShortcutRef
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.theme.TileLook

sealed interface Tile {
    val cell: Cell?
}

data class WidgetTile(
    val file: String,
    override val cell: Cell? = null,
    val look: TileLook = TileLook.NONE,
) : Tile

data class AppTile(
    val app: String,
    override val cell: Cell? = null,
) : Tile

data class FolderTile(
    val name: String?,
    val apps: List<String>,
    override val cell: Cell? = null,
    val together: Boolean = false,
) : Tile

data class AndroidWidgetTile(
    val id: String,
    val provider: String,
    val profile: Long? = null,
    val label: String? = null,
    override val cell: Cell? = null,
    val look: TileLook = TileLook.NONE,
) : Tile

data class StackTile(
    val id: String,
    val tiles: List<Tile>,
    val active: Int = 0,
    override val cell: Cell? = null,
    val look: TileLook = TileLook.NONE,
) : Tile

sealed interface PageEntry

data class FacePage(
    val file: String,
) : PageEntry

data class TilePage(
    val tiles: List<Tile>,
) : PageEntry

data class HomeLayout(
    val columns: Int,
    val pages: List<PageEntry>,
)

data class AppItem(
    val key: String,
    val label: String,
    val component: String? = null,
    val profile: Long? = null,
    val linux: LinuxApp? = null,
    val shortcut: ShortcutRef? = null,
)

/** Agents and the user edit layout.toml too: keys it doesn't know at the top are kept, as in style.toml. */
object HomeFile {
    const val VERSION = 3

    const val AUTHORITY_SINCE = 2

    private const val REFERENCES_SINCE = 3
    private const val VERSION_KEY = "version"
    private const val COLUMNS = "columns"
    private const val PAGE = "page"
    private const val ITEM = "item"
    private const val LOOK = "look"
    private const val TOGETHER = "together"

    private fun columnsKey(screen: Screen) = if (screen == Screen.MAIN) COLUMNS else "${screen.key}.$COLUMNS"

    private fun pageKey(screen: Screen) = if (screen == Screen.MAIN) PAGE else "${screen.key}.$PAGE"

    private val OWN = listOf(VERSION_KEY, ITEM) + Screen.entries.flatMap { listOf(columnsKey(it), pageKey(it)) }

    /** Wider than [dev.omalauncher.theme.Style.COLUMNS] takes: a newer launcher's file may say more. */
    private val COLUMN_RANGE = 1..20

    private val ITEM_KEYS = setOf("key", "label", "component", "profile", "linux", "shortcut")

    private val TILE_KINDS = listOf("widget", "app", "folder", "androidwidget", "stack")
    private val TOP_TILE_KEYS = TILE_KINDS.associateWith { kind -> knownTileKeys(kind, inStack = false) }
    private val STACK_TILE_KEYS = TILE_KINDS.associateWith { kind -> knownTileKeys(kind, inStack = true) }

    private fun lookable(kind: String) = kind == "widget" || kind == "androidwidget" || kind == "stack"

    private fun knownTileKeys(kind: String, inStack: Boolean): Set<String> =
        setOf(kind, "x", "y", "w", "h") +
            (if (lookable(kind) && !inStack) setOf(LOOK) else emptySet()) +
            when (kind) {
                "folder" -> setOf("apps", TOGETHER)
                "androidwidget" -> setOf("provider", "profile", "label")
                "stack" -> setOf("tiles", "active")
                else -> emptySet()
            }

    val HEADER =
        """
        |# Home's pages, left to right: a face, or tiles on a grid of `columns` columns (home.columns in
        |# ../style/style.toml sets the grid). Moving things on the phone rewrites this file, and home
        |# follows edits to it. A tile is { widget = "file.owl" }, { app = "…" }, { folder = "name", apps = [...] },
        |# { androidwidget = "id", provider = "pkg/class" } or { stack = "id", tiles = [...] }, at x, y (cells from the top left) and w, h wide and tall; without x and y it takes the first free spot.
        |# A folder of two Android apps with together = true opens both side by side.
        |# A widget, Android widget or stack may have a look = { glass, background, opacity, frost, border, border-width,
        |# shape, corners, padding }, its own glass; what it leaves out follows settings › style.
        |# A widget file left out is off home but stays installed (settings › widgets lists it), and a new
        |# one goes on home once, by its own page:, order: and size:; an app left out comes off home. An app is a package, "pkg/activity" (with "@profile" for a work
        |# profile's), "linux:<desktop id>", "owl:<file>" or "launcher:store", the app store. Each app on home
        |# has an [[item]] with its key, label and what launches it, so it stays on home while its app isn't
        |# installed; the launcher writes those.
        |# A foldable's cover screen has pages of its own under [cover], as [[cover.page]]; without them it
        |# starts from the pages above. With home.unfolded-layout, a Fold's inner screen has its own under
        |# [unfolded] (its columns home.unfolded-columns), starting from the pages above side by side.
        |# With home.landscape-layout, a screen wider than tall has its own under [landscape] (its columns
        |# home.landscape-columns), starting from the pages above.
        |# What couldn't be read is in errors.txt next to this file.
        |
        """.trimMargin()

    data class Decoded(
        val layout: HomeLayout,
        val screens: Map<Screen, HomeLayout>,
        val items: List<AppItem>,
        val problems: List<String>,
        val leftOutWidgetsStay: Boolean = false,
    ) {
        val looks: Map<String, TileLook>
            get() {
                val out = LinkedHashMap<String, TileLook>()
                for (screen in listOf(layout) + screens.values) {
                    for (page in screen.pages) {
                        if (page !is TilePage) continue
                        for (tile in page.tiles) {
                            val (key, look) =
                                when (tile) {
                                    is WidgetTile -> tile.file to tile.look
                                    is AndroidWidgetTile -> androidWidgetKey(tile.id) to tile.look
                                    is StackTile -> stackKey(tile.id) to tile.look
                                    is AppTile, is FolderTile -> continue
                                }
                            if (!look.isEmpty) out.putIfAbsent(key, look)
                        }
                    }
                }
                return out
            }
    }

    /**
     * Page numbers for [pages] in order, as [WidgetEngine.arrangePages] numbers them: the first page of tiles is
     * page 1, where home opens, the ones before it 0, -1, ... and the rest 2, 3, ....
     */
    fun numbers(pages: List<PageEntry>): List<Int> {
        val first = pages.indexOfFirst { it is TilePage }.let { if (it < 0) pages.size else it }
        return pages.indices.map { it - first + 1 }
    }

    fun snapshot(
        columns: Int,
        byPage: Map<Int, List<HomeItem>>,
        cellOf: (String) -> Cell?,
        fileKey: (String) -> String,
        lookOf: (String) -> TileLook = { TileLook.NONE },
    ): HomeLayout {
        val pages = ArrayList<PageEntry>()
        for (page in byPage.keys.sorted()) {
            val items = byPage.getValue(page)
            for (item in items) if (item is WidgetItem && item.isFace) pages += FacePage(item.key)
            val tiles =
                items
                    .filterNot { it.isFace }
                    .sortedWith(compareBy({ cellOf(it.key)?.y ?: Int.MAX_VALUE }, { cellOf(it.key)?.x ?: Int.MAX_VALUE }))
                    .map { item ->
                        val cell = cellOf(item.key)
                        when (item) {
                            is WidgetItem -> WidgetTile(item.key, cell, lookOf(item.key))
                            is Shortcut -> AppTile(fileKey(item.key), cell)
                            is Folder -> FolderTile(item.name, item.apps.map { fileKey(it.key) }, cell, item.together)
                            is AndroidWidgetItem ->
                                AndroidWidgetTile(
                                    id = item.id,
                                    provider = item.provider.flattenToShortString(),
                                    profile = item.profile,
                                    label = item.label,
                                    cell = cell,
                                    look = lookOf(item.key),
                                )
                            is StackItem ->
                                StackTile(
                                    id = item.id,
                                    tiles = item.members.map { memberToTile(it, fileKey) },
                                    active = item.activeIndex,
                                    cell = cell,
                                    look = lookOf(item.key),
                                )
                        }
                    }
            if (tiles.isNotEmpty()) pages += TilePage(tiles)
        }
        return HomeLayout(columns, pages)
    }

    private fun memberToTile(
        item: HomeItem,
        fileKey: (String) -> String,
    ): Tile =
        when (item) {
            is WidgetItem -> WidgetTile(item.key)
            is Shortcut -> AppTile(fileKey(item.key))
            is Folder -> FolderTile(item.name, item.apps.map { fileKey(it.key) }, together = item.together)
            is AndroidWidgetItem ->
                AndroidWidgetTile(
                    id = item.id,
                    provider = item.provider.flattenToShortString(),
                    profile = item.profile,
                    label = item.label,
                )
            is StackItem -> error("nested stack")
        }

    fun encode(
        table: Map<String, Any>,
        layout: HomeLayout,
        screens: Map<Screen, HomeLayout> = emptyMap(),
        items: List<AppItem> = emptyList(),
    ): LinkedHashMap<String, Any> {
        val out = LinkedHashMap<String, Any>()
        out[VERSION_KEY] = VERSION.toDouble()
        out[COLUMNS] = layout.columns.toDouble()
        for ((k, v) in table) if (k !in OWN) out[k] = v
        out[PAGE] = encodePages(layout)
        for ((screen, l) in screens) {
            if (screen == Screen.MAIN) continue
            out[columnsKey(screen)] = l.columns.toDouble()
            out[pageKey(screen)] = encodePages(l)
        }
        if (items.isNotEmpty()) out[ITEM] = items.map(::encodeItem)
        return out
    }

    private fun encodeItem(item: AppItem): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        out["key"] = item.key
        out["label"] = item.label
        item.component?.let { out["component"] = it }
        item.profile?.let { out["profile"] = it.toDouble() }
        item.linux?.let { l ->
            val linux = LinkedHashMap<String, Any>()
            linux["name"] = l.name
            linux["exec"] = l.exec
            linux["terminal"] = l.terminal
            linux["id"] = l.id
            l.wmClass?.let { linux["wm_class"] = it }
            l.icon?.let { linux["icon"] = it }
            out["linux"] = linux
        }
        item.shortcut?.let { s -> out["shortcut"] = linkedMapOf<String, Any>("package" to s.packageName, "id" to s.id) }
        return out
    }

    private fun items(
        raw: Any?,
        problems: MutableList<String>,
    ): List<AppItem> {
        val list =
            when (raw) {
                null -> return emptyList()
                is List<*> -> raw
                else -> {
                    problems += "$ITEM: write each app as [[item]]"
                    return emptyList()
                }
            }
        val out = ArrayList<AppItem>()
        list.forEachIndexed { i, t ->
            val where = "$ITEM ${i + 1}"
            val item = item(t, where, problems) ?: return@forEachIndexed
            if (out.any { it.key == item.key }) problems += "$where: ${item.key} is recorded already; the first record stands" else out += item
        }
        return out
    }

    private fun item(
        t: Any?,
        where: String,
        problems: MutableList<String>,
    ): AppItem? {
        if (t !is Map<*, *>) {
            problems += "$where: write an app as [[item]] with key = \"…\""
            return null
        }
        for (k in t.keys) if (k !in ITEM_KEYS) problems += "$where: $k isn't an item's"
        val key = (t["key"] as? String)?.takeIf { it.isNotBlank() }
        if (key == null) {
            problems += "$where: key takes an app's key in quotes"
            return null
        }
        val label = (t["label"] as? String)?.takeIf { it.isNotBlank() } ?: key
        val failed = problems.size
        val component = t["component"]?.let { c -> (c as? String).also { if (it == null) problems += "$where: component takes a component name in quotes" } }
        val profile =
            t["profile"]?.let { p ->
                (p as? Double)?.takeIf { it == Math.rint(it) }?.toLong().also { if (it == null) problems += "$where: profile takes a whole number" }
            }
        val linux =
            t["linux"]?.let { l ->
                (l as? Map<*, *>)?.let { linuxItem(it, where, problems) } ?: run {
                    problems += "$where: linux takes a table: linux = { name = \"…\", exec = \"…\", terminal = false, id = \"…\" }"
                    null
                }
            }
        val shortcut =
            t["shortcut"]?.let { s ->
                val m = s as? Map<*, *>
                val pkg = m?.get("package") as? String
                val id = m?.get("id") as? String
                if (pkg == null || id == null) {
                    problems += "$where: shortcut takes package and id in quotes"
                    null
                } else {
                    ShortcutRef(pkg, id)
                }
            }
        if (problems.size > failed) return null
        return AppItem(key, label, component, profile, linux, shortcut)
    }

    private fun linuxItem(
        l: Map<*, *>,
        where: String,
        problems: MutableList<String>,
    ): LinuxApp? {
        val name = l["name"] as? String
        val exec = l["exec"] as? String
        val id = l["id"] as? String
        val terminal = l["terminal"] as? Boolean
        if (name == null || exec == null || id == null || terminal == null) {
            problems += "$where: linux takes name, exec, id in quotes and terminal = true or false"
            return null
        }
        return LinuxApp(name, exec, terminal, id, l["wm_class"] as? String, l["icon"] as? String)
    }

    private fun encodePages(layout: HomeLayout) =
        layout.pages.map { page ->
            when (page) {
                is FacePage -> linkedMapOf<String, Any>("face" to page.file)
                is TilePage -> linkedMapOf<String, Any>("tiles" to page.tiles.map(::encodeTile))
            }
        }

    private fun encodeTile(tile: Tile): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        when (tile) {
            is WidgetTile -> out["widget"] = tile.file
            is AppTile -> out["app"] = tile.app
            is FolderTile -> out["folder"] = tile.name.orEmpty()
            is AndroidWidgetTile -> {
                out["androidwidget"] = tile.id
                out["provider"] = tile.provider
                tile.profile?.let { out["profile"] = it.toDouble() }
                tile.label?.let { out["label"] = it }
            }
            is StackTile -> {
                out["stack"] = tile.id
                if (tile.active != 0) out["active"] = tile.active.toDouble()
                out["tiles"] = tile.tiles.map(::encodeTile)
            }
        }
        tile.cell?.let { c ->
            out["x"] = c.x.toDouble()
            out["y"] = c.y.toDouble()
            if (tile is WidgetTile || tile is AndroidWidgetTile || tile is StackTile) {
                out["w"] = c.w.toDouble()
                out["h"] = c.h.toDouble()
            }
        }
        if (tile is FolderTile) {
            out["apps"] = tile.apps
            if (tile.together) out[TOGETHER] = true
        }
        val look =
            when (tile) {
                is WidgetTile -> tile.look
                is AndroidWidgetTile -> tile.look
                is StackTile -> tile.look
                is AppTile, is FolderTile -> TileLook.NONE
            }
        if (!look.isEmpty) out[LOOK] = TileLook.encode(look)
        return out
    }

    fun decode(
        table: Map<String, Any>,
        columns: Int,
        columnsOf: (Screen) -> Int = { columns },
    ): Decoded {
        val problems = ArrayList<String>()
        val screens = LinkedHashMap<Screen, HomeLayout>()
        for (screen in Screen.entries) {
            if (screen != Screen.MAIN && pageKey(screen) !in table && columnsKey(screen) !in table) continue
            screens[screen] = decodeScreen(table, screen, columnsOf(screen), problems)
        }
        val version = (table[VERSION_KEY] as? Double)?.toInt() ?: 0
        return Decoded(screens.getValue(Screen.MAIN), screens, items(table[ITEM], problems), problems, leftOutWidgetsStay = version < REFERENCES_SINCE)
    }

    private fun decodeScreen(
        table: Map<String, Any>,
        screen: Screen,
        columns: Int,
        problems: MutableList<String>,
    ): HomeLayout {
        val prefix = if (screen == Screen.MAIN) "" else "${screen.key}."
        val pageKey = pageKey(screen)
        val cols =
            when (val v = table[columnsKey(screen)]) {
                null -> columns
                else -> whole(v)?.takeIf { it in COLUMN_RANGE } ?: columns.also { problems += "$prefix$COLUMNS: takes a whole number of columns; reading the cells as on $columns" }
            }
        val raw =
            when (val v = table[pageKey]) {
                null -> emptyList()
                is List<*> -> v
                else -> emptyList<Any>().also { problems += "$pageKey: write each page as [[$pageKey]]" }
            }
        val pages = ArrayList<PageEntry>()
        raw.forEachIndexed { i, p ->
            val where = "$prefix${PAGE} ${i + 1}"
            if (p !is Map<*, *>) {
                problems += "$where: write each page as [[$pageKey]]"
                return@forEachIndexed
            }
            for (k in p.keys) if (k != "face" && k != "tiles") problems += "$where: $k isn't a page's; a page has a face or tiles"
            val face = p["face"]
            if (face != null) {
                if (face is String && face.isNotBlank()) pages += FacePage(face) else problems += "$where: face takes a widget file name in quotes"
            }
            val tiles = p["tiles"]
            if (tiles != null) {
                if (face != null) problems += "$where: a face fills its page; its tiles went on the next"
                if (tiles !is List<*>) {
                    problems += "$where: tiles takes a list, [ { widget = \"…\" }, … ]"
                } else {
                    val decoded = tiles.mapIndexedNotNull { j, t -> tile(t, "$where, tile ${j + 1}", problems) }
                    if (decoded.isNotEmpty()) pages += TilePage(decoded)
                }
            }
        }
        return HomeLayout(cols, pages)
    }

    private fun tile(
        t: Any?,
        where: String,
        problems: MutableList<String>,
        inStack: Boolean = false,
    ): Tile? {
        if (t !is Map<*, *>) {
            problems += "$where: write a tile as { widget = \"…\" }, { app = \"…\" }, { folder = \"…\", apps = [...] }, { androidwidget = \"…\", provider = \"…\" } or { stack = \"…\", tiles = [...] }"
            return null
        }
        val kind = TILE_KINDS.singleOrNull { it in t }
        if (kind == null) {
            problems += "$where: a tile is one of widget, app, folder, androidwidget or stack"
            return null
        }
        if (inStack && kind == "stack") {
            problems += "$where: a stack can't hold another stack"
            return null
        }
        val lookable = lookable(kind)
        val known = (if (inStack) STACK_TILE_KEYS else TOP_TILE_KEYS).getValue(kind)
        for (k in t.keys) {
            if (k in known) continue
            problems += if (k == LOOK && inStack) "$where: a tile in a stack takes the stack's look; give the stack one" else "$where: $k isn't a $kind tile's"
        }
        val name = t[kind] as? String
        if (name == null || (kind != "folder" && name.isBlank())) {
            problems += "$where: $kind takes a name in quotes"
            return null
        }
        val cell = if (inStack) null else cell(t, lookable, where, problems)
        val look =
            when (val l = t[LOOK]) {
                null -> TileLook.NONE
                is Map<*, *> -> if (lookable && !inStack) TileLook.decode(l, where, problems) else TileLook.NONE
                else -> TileLook.NONE.also { if (lookable && !inStack) problems += "$where: look takes a table, look = { opacity = 0.5, … }" }
            }
        return when (kind) {
            "widget" -> WidgetTile(name, cell, look)
            "app" -> AppTile(name, cell)
            "androidwidget" -> {
                val provider = (t["provider"] as? String)?.takeIf { it.isNotBlank() }
                if (provider == null) {
                    problems += "$where: androidwidget takes provider = \"pkg/class\""
                    return null
                }
                val profile =
                    t["profile"]?.let { p ->
                        whole(p)?.toLong().also { if (it == null) problems += "$where: profile takes a whole number" }
                    }
                val label = (t["label"] as? String)?.takeIf { it.isNotBlank() }
                AndroidWidgetTile(name, provider, profile, label, cell, look)
            }
            "stack" -> {
                val rawTiles = t["tiles"]
                val members =
                    when (rawTiles) {
                        null -> emptyList()
                        is List<*> -> rawTiles.mapIndexedNotNull { j, sub -> tile(sub, "$where, tile ${j + 1}", problems, inStack = true) }
                        else -> {
                            problems += "$where: tiles takes a list of tiles"
                            emptyList()
                        }
                    }
                val activeRaw =
                    t["active"]?.let { a ->
                        whole(a)?.takeIf { it >= 0 }.also { if (it == null) problems += "$where: active takes a whole number from 0" }
                    } ?: 0
                val active = if (members.isEmpty()) 0 else activeRaw.coerceIn(0, members.lastIndex)
                StackTile(name, members, active, cell, look)
            }
            else -> {
                val apps = (t["apps"] as? List<*>)?.filterIsInstance<String>()?.filter { it.isNotBlank() }.orEmpty()
                if (t["apps"] !is List<*> || apps.size != (t["apps"] as List<*>).size) problems += "$where: apps takes a list of apps in quotes"
                val together = t[TOGETHER]
                if (together != null && together !is Boolean) problems += "$where: together takes true or false"
                FolderTile(name.trim().ifEmpty { null }, apps, cell, together == true)
            }
        }
    }

    private fun cell(
        t: Map<*, *>,
        sized: Boolean,
        where: String,
        problems: MutableList<String>,
    ): Cell? {
        fun get(
            key: String,
            min: Int,
        ): Int? {
            val v = t[key] ?: return null
            return whole(v)?.takeIf { it >= min } ?: null.also { problems += "$where: $key takes a whole number from $min" }
        }
        val x = get("x", 0)
        val y = get("y", 0)
        val w = if (sized) get("w", 1) else null
        val h = if (sized) get("h", 1) else null
        if (x == null || y == null) {
            if ("x" in t || "y" in t || w != null || h != null) problems += "$where: x and y place it, both or neither; it took the first free spot"
            return null
        }
        if ((w == null) != (h == null)) problems += "$where: w and h size it, both or neither"
        return Cell(x, y, if (w != null && h != null) w else 0, if (w != null && h != null) h else 0)
    }

    private fun whole(v: Any) = (v as? Double)?.takeIf { it == Math.rint(it) && kotlin.math.abs(it) < 1e6 }?.toInt()
}
