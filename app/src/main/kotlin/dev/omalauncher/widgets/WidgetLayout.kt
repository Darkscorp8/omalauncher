package dev.omalauncher.widgets

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.omalauncher.theme.TileLook

data class Cell(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
) {
    val right get() = x + w
    val bottom get() = y + h

    fun overlaps(o: Cell) = x < o.right && o.x < right && y < o.bottom && o.y < bottom

    fun rescaled(
        from: Int,
        to: Int,
        minWidth: Int = 1,
    ): Cell {
        if (from == to) return this
        val x = x * to / from
        // A tile in layout.toml can start past its own columns, so x can be at or past the new edge.
        val w = maxOf((w * to / from).coerceIn(1, (to - x).coerceAtLeast(1)), minWidth.coerceAtMost(to))
        return copy(x = x.coerceAtMost(to - w), w = w)
    }
}

const val FACE_PAGE = 0

fun isFacePage(page: Int) = page <= FACE_PAGE

/** A saved layout that doesn't say its columns has this many. */
const val CLASSIC_COLUMNS = 6

/** [key] names it in saved data and in layout.toml's `[cover]`, `[unfolded]` and `[landscape]` sections. */
enum class Screen(
    val key: String,
    val ownColumns: Boolean = false,
) {
    MAIN("main"),
    COVER("cover"),
    UNFOLDED("unfolded", ownColumns = true),
    LANDSCAPE("landscape", ownColumns = true),
    ;

    fun fromMain(page: Int) = if (this == UNFOLDED && page >= 1) (page + 1) / 2 else page
}

fun seedUnfolded(
    main: List<Triple<String, Int, Cell?>>,
    mainColumns: Int,
    columns: Int,
    minWidth: (String) -> Int,
): Map<String, Pair<Int, Cell?>> =
    seedFrom(main, Screen.UNFOLDED) { key, page, cell -> cell.shiftedBy(if (page % 2 == 0) mainColumns else 0).rescaled(2 * mainColumns, columns, minWidth(key)) }

fun seedLandscape(
    main: List<Triple<String, Int, Cell?>>,
    mainColumns: Int,
    columns: Int,
    minWidth: (String) -> Int,
): Map<String, Pair<Int, Cell?>> = seedFrom(main, Screen.LANDSCAPE) { key, _, cell -> cell.rescaled(mainColumns, columns, minWidth(key)) }

private fun Cell.shiftedBy(columns: Int) = copy(x = x + columns)

private fun seedFrom(
    main: List<Triple<String, Int, Cell?>>,
    screen: Screen,
    place: (key: String, page: Int, Cell) -> Cell,
): Map<String, Pair<Int, Cell?>> {
    val kept = HashMap<Int, MutableList<Cell>>()
    return main.associate { (key, page, cell) ->
        val to = screen.fromMain(page)
        val placed =
            cell
                ?.takeIf { page >= 1 }
                ?.let { place(key, page, it) }
                ?.takeIf { c -> kept[to].orEmpty().none { it.overlaps(c) } }
                ?.also { kept.getOrPut(to) { ArrayList() } += it }
        key to (to to placed)
    }
}

internal fun <V> MutableMap<String, V>.renameKey(
    from: String,
    to: String,
) {
    val value = remove(from) ?: return
    put(to, value)
}

class WidgetLayout(
    context: Context,
    initial: HomeSeed,
) : FileKeyed {
    private val prefs = context.getSharedPreferences("widget_grid", Context.MODE_PRIVATE)
    private val cellsOf = Screen.entries.associateWith { screen -> mutableStateMapOf<String, Cell>().apply { putAll(initial.cells[screen].orEmpty()) } }
    private val pagesOf =
        Screen.entries.associateWith { screen -> java.util.concurrent.ConcurrentHashMap<String, Int>().apply { putAll(initial.pages[screen].orEmpty()) } }

    var screen: Screen by mutableStateOf(Screen.MAIN)
        private set

    var pageStamp by mutableIntStateOf(0)
        private set

    private val cells get() = cellsOf.getValue(screen)
    private val pages get() = pagesOf.getValue(screen)

    fun has(screen: Screen) = cellsOf.getValue(screen).isNotEmpty() || pagesOf.getValue(screen).isNotEmpty()

    fun show(screen: Screen) {
        if (screen == this.screen) return
        this.screen = screen
        pageStamp++
    }

    fun reset(screen: Screen) {
        cellsOf.getValue(screen).clear()
        pagesOf.getValue(screen).clear()
        pageStamp++
        save()
    }

    private val columnsBy = Screen.entries.filter { it.ownColumns }.associateWith { screen -> mutableIntStateOf(initial.ownColumns[screen] ?: initial.mainColumns) }
    private var mainColumns by mutableIntStateOf(initial.mainColumns)

    fun columnsOf(screen: Screen) = columnsBy[screen]?.intValue ?: mainColumns

    val columns get() = columnsOf(screen)

    fun seed(
        screen: Screen,
        seed: Map<String, Pair<Int, Cell?>>,
    ) {
        val cells = cellsOf.getValue(screen)
        val pages = pagesOf.getValue(screen)
        for ((key, at) in seed) {
            pages[key] = at.first
            at.second?.let { cells[key] = it }
        }
        pageStamp++
        save()
    }

    fun regrid(
        to: Int,
        tiles: List<List<HomeItem>>,
        screen: Screen = Screen.MAIN,
    ) {
        val from = columnsOf(screen)
        if (to == from) return
        val minWidth = tiles.flatten().associate { it.key to it.minSize.first }
        val on = Screen.entries.filter { if (screen.ownColumns) it == screen else !it.ownColumns }
        for (s in on) {
            val screenCells = cellsOf.getValue(s)
            for ((key, c) in screenCells.toMap()) screenCells[key] = c.rescaled(from, to, minWidth[key] ?: 1)
        }
        columnsBy[screen]?.let { it.intValue = to } ?: run { mainColumns = to }
        val cells = cellsOf.getValue(screen)
        for (items in tiles) {
            val kept = ArrayList<Cell>()
            for (item in items) {
                val c = cells[item.key]?.let { if (item.resizable) it else it.copy(w = 1, h = 1) } ?: continue
                if (kept.any { it.overlaps(c) }) cells.remove(item.key) else kept += c
            }
        }
        save()
    }

    fun page(
        name: String,
        screen: Screen = this.screen,
    ): Int? = pagesOf.getValue(screen)[name]

    fun chosenPage(
        name: String,
        screen: Screen = this.screen,
    ): Int? = pagesOf.getValue(screen)[name] ?: if (screen == Screen.MAIN) null else pagesOf.getValue(Screen.MAIN)[name]?.let(screen::fromMain)

    fun pageOn(
        name: String,
        filePage: Int,
        screen: Screen = this.screen,
    ): Int = chosenPage(name, screen) ?: screen.fromMain(filePage)

    fun setPage(
        name: String,
        page: Int,
        screen: Screen = this.screen,
    ) {
        pagesOf.getValue(screen)[name] = page
        pageStamp++
        save()
    }

    fun cell(
        name: String,
        screen: Screen = this.screen,
    ) = cellsOf.getValue(screen)[name]

    private val looks = mutableStateMapOf<String, TileLook>()

    fun look(name: String): TileLook = looks[name] ?: TileLook.NONE

    fun setLook(
        name: String,
        look: TileLook,
    ) {
        if (look(name) == look) return
        if (look.isEmpty) looks.remove(name) else looks[name] = look
        save()
    }

    fun setLooks(all: Map<String, TileLook>) {
        if (looks.toMap() == all) return
        looks.clear()
        looks.putAll(all)
    }

    fun set(
        name: String,
        cell: Cell,
        screen: Screen = this.screen,
    ) {
        val cells = cellsOf.getValue(screen)
        if (cells[name] != cell) cells[name] = cell
    }

    fun portraitRows(size: String) = prefs.getInt(PORTRAIT_ROWS + size, 0).takeIf { it > 0 }

    fun setPortraitRows(
        size: String,
        rows: Int,
    ) {
        if (portraitRows(size) != rows) prefs.edit { putInt(PORTRAIT_ROWS + size, rows) }
    }

    var grid: Pair<Int, Int>? = null
        private set

    fun owner(items: List<HomeItem>): HomeItem? {
        val face = items.filter { it.isFace }.sortedBy { !pages.containsKey(it.key) }.firstOrNull() ?: return null
        return face.takeIf { items.none { !it.isFace && cells[it.key] != null } }
    }

    /** Never rewrites saved cells: a page made small for a while (keyboard, rotation) must not destroy the user's layout. */
    fun place(
        items: List<HomeItem>,
        cols: Int,
        rows: Int,
    ): List<HomeItem> {
        grid = cols to rows
        val owner = owner(items)
        if (owner != null) return items.filter { it.key != owner.key }
        var changed = false
        val homeless = ArrayList<HomeItem>()
        for (item in items) {
            if (item.isFace) {
                homeless += item
                continue
            }
            if (cells[item.key] != null) continue
            val spot = freeSpot(item, items, cols, rows)
            if (spot == null) {
                homeless += item
                continue
            }
            cells[item.key] = spot
            changed = true
        }
        if (changed) save()
        return homeless
    }

    fun claim(
        item: HomeItem,
        others: List<HomeItem>,
    ): Boolean {
        val (cols, rows) = grid ?: return false
        val rest = others.filter { it.key != item.key }
        if (item.isFace) return rest.isEmpty()
        if (rest.any { it.isFace }) return false
        place(rest, cols, rows)
        cells[item.key] = freeSpot(item, others, cols, rows) ?: return false
        save()
        return true
    }

    fun pageWithRoom(
        item: HomeItem,
        pages: List<Int>,
        itemsOn: (Int) -> List<HomeItem>,
    ): Int? {
        if (grid == null) return null
        if (claim(item, itemsOn(item.page))) return item.page
        return pages.firstOrNull { it > item.page && claim(item, itemsOn(it)) } ?: ((pages.maxOrNull() ?: 1) + 1)
    }

    fun temporarySpots(
        temporary: List<HomeItem>,
        items: List<HomeItem>,
    ): List<Pair<HomeItem, Cell?>> {
        val (cols, rows) = grid ?: return temporary.map { it to null }
        val taken = items.mapNotNullTo(ArrayList()) { other -> cells[other.key]?.let { if (other.resizable) it else it.copy(w = 1, h = 1) } }
        return temporary.map { item ->
            val spot = firstFree(item, taken, cols, rows)
            spot?.let { taken += it }
            item to spot
        }
    }

    private fun freeSpot(
        item: HomeItem,
        items: List<HomeItem>,
        cols: Int,
        rows: Int,
    ): Cell? {
        // Shortcuts always show as 1x1, whatever an old saved cell says.
        val others = items.mapNotNull { other -> if (other.key == item.key) null else cells[other.key]?.let { if (other.resizable) it else it.copy(w = 1, h = 1) } }
        return firstFree(item, others, cols, rows)
    }

    private fun firstFree(
        item: HomeItem,
        others: List<Cell>,
        cols: Int,
        rows: Int,
    ): Cell? {
        val (pw, ph) = item.size ?: (cols / 2 to 3)
        val w = pw.coerceIn(1, cols)
        val h = ph.coerceIn(1, rows)
        for (y in 0..rows - h) for (x in 0..cols - w) {
            val c = Cell(x, y, w, h)
            if (others.none { it.overlaps(c) }) return c
        }
        return null
    }

    fun clearCell(
        name: String,
        screen: Screen = this.screen,
    ) {
        cellsOf.getValue(screen).remove(name)
    }

    fun forgetPage(
        name: String,
        screen: Screen = this.screen,
    ) {
        pagesOf.getValue(screen).remove(name)
        pageStamp++
        save()
    }

    fun remove(name: String) {
        for (c in cellsOf.values) c.remove(name)
        for (p in pagesOf.values) p.remove(name)
        looks.remove(name)
        pageStamp++
        save()
    }

    override fun renamed(
        from: String,
        to: String,
    ) {
        if (from == to) return
        for (screen in Screen.entries) {
            cellsOf.getValue(screen).renameKey(from, to)
            pagesOf.getValue(screen).renameKey(from, to)
        }
        looks.renameKey(from, to)
        pageStamp++
        save()
    }

    class Places(
        val keys: Set<String>,
        val cells: Map<Screen, Map<String, Cell>>,
        val pages: Map<Screen, Map<String, Int>>,
    )

    fun places(keys: Set<String>) =
        Places(
            keys,
            cellsOf.mapValues { (_, cells) -> cells.filterKeys { it in keys } },
            pagesOf.mapValues { (_, pages) -> pages.filterKeys { it in keys } },
        )

    fun putBack(places: Places) {
        for (screen in Screen.entries) {
            val cells = cellsOf.getValue(screen)
            val pages = pagesOf.getValue(screen)
            for (key in places.keys) {
                cells.remove(key)
                pages.remove(key)
            }
            cells.putAll(places.cells.getValue(screen))
            pages.putAll(places.pages.getValue(screen))
        }
        pageStamp++
        save()
    }

    @Volatile var geometry: Triple<Float, Float, Int>? = null

    @Volatile var pageSize: Pair<Int, Int>? = null

    @Volatile var turned = false

    fun tilePx(
        cells: Pair<Int, Int>,
        metrics: android.util.DisplayMetrics,
    ): Pair<Int, Int> {
        val (cellW, cellH, gap) =
            geometry ?: run {
                val gap = Math.round(6 * metrics.density)
                val cell = (metrics.widthPixels - gap) / columns.toFloat()
                Triple(cell, cell, gap)
            }
        val (across, down) = if (turned) cells.second to cells.first else cells
        return (across * cellW).toInt() - gap to (down * cellH).toInt() - gap
    }

    fun pagePx(metrics: android.util.DisplayMetrics) = pageSize ?: (metrics.widthPixels to (metrics.heightPixels * 0.8f).toInt())

    fun save() {
        onSave()
    }

    var onSave: () -> Unit = {}

    private companion object {
        const val PORTRAIT_ROWS = "portrait_rows_"
    }
}
