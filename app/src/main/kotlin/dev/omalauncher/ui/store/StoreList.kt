package dev.omalauncher.ui.store

import dev.omalauncher.ui.LocalPanelScrollEnd
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridPrefetchStrategy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.omalauncher.R
import dev.omalauncher.linux.Agent
import dev.omalauncher.widgets.Market
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.market.CatalogEntry
import kotlinx.coroutines.launch
import dev.omalauncher.ui.PanelPadding
import dev.omalauncher.ui.kit.SearchField
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Chip
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.uiString
import dev.omalauncher.widgets.lang.matchScore
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.bleed

@OptIn(ExperimentalFoundationApi::class)
internal class StoreFilter {
    var query by mutableStateOf("")
    var tab by mutableStateOf(ALL)
    val grid = LazyGridState(prefetchStrategy = LazyGridPrefetchStrategy())
}

internal fun Shelf(market: Market, faces: Market?, filter: StoreFilter): ShelfRows<Listed> =
    ShelfRows(
        allRows = { listed(market, faces) },
        entry = { it.e },
        key = { it.key },
        primary = { it.market === market },
        apps = market.kind == OwlKind.App,
        hasFaces = faces != null,
        installedVersion = { it.market.installedVersion(it.e)?.version },
        query = { filter.query },
        tab = { filter.tab },
    )

internal data class Listed(
    val market: Market,
    val e: CatalogEntry,
) {
    val key get() = "${market.kind.name}/${e.key}"

    val installed get() = market.installedVersion(e) != null

    val canInstall get() = e.supported && !installed

    val isDrawer get() = market.kind == OwlKind.Panel && e.category == "drawer"
}

internal fun companionsOf(
    engine: WidgetEngine,
    e: CatalogEntry,
) = e.goesWith.mapNotNull { c ->
    val market = engine.market(c.kind)
    market.entries.firstOrNull { it.id == c.id && it.source == e.source }?.let { Listed(market, it) }
}

@Composable
internal fun StoreList(
    engine: WidgetEngine,
    market: Market,
    faces: Market?,
    agents: List<Agent>,
    page: Int,
    theme: String?,
    filter: StoreFilter,
    shelf: ShelfRows<Listed>,
    ratingsOf: (Listed) -> Map<String, Double>,
    selected: String?,
    modifier: Modifier,
    onOpen: (Listed) -> Unit,
    onDismiss: () -> Unit,
    onOpenApp: (String) -> Unit,
) {
    val apps = market.kind == OwlKind.App
    val noun = stringResource(kindPlural(market.kind))
    val starsOf = { l: Listed -> StoreRating.average(ratingsOf(l).values) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    Column(modifier) {
        val all = shelf.all
        val tabs = shelf.tabs
        val updates = shelf.updates
        val q = filter.query.trim().lowercase()
        val featuring = shelf.featuring
        val featured = shelf.featured
        val shown = shelf.displayed
        val loading = market.loading || faces?.loading == true
        val error = market.error ?: faces?.error

        SearchField(filter.query, { filter.query = it }, onGo = { keyboard?.hide() }, placeholder = stringResource(R.string.store_search, all.size, noun))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.bleed(PanelPadding).horizontalScroll(rememberScrollState()).padding(horizontal = PanelPadding), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((name, n) in tabs) {
                val label = if (name == INSTALLED && updates > 0) stringResource(R.string.store_tab_updates, tabName(name), n, updates) else stringResource(R.string.store_tab, tabName(name), n)
                Chip(label, selected = filter.tab == name, onClick = { filter.tab = name }, highlighted = name == FULL_SCREEN, verbatim = true)
            }
        }
        Spacer(Modifier.height(10.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(if (apps) AppRowMinWidth else 150.dp),
            modifier = Modifier.fillMaxSize(),
            state = filter.grid,
            contentPadding = LocalPanelScrollEnd.current,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (market.kind == OwlKind.Widget && filter.tab == ALL && q.isEmpty()) {
                item(key = "builtin", span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Caption(stringResource(R.string.store_builtin))
                        Row(
                            Modifier.bleed(PanelPadding).horizontalScroll(rememberScrollState()).padding(horizontal = PanelPadding),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BuiltInEntry(stringResource(R.string.store_terminal), stringResource(R.string.store_terminal_details), added = false, page = page) {
                                scope.launch {
                                    engine.addTerminalWidget(page)
                                    onDismiss()
                                }
                            }
                            for (agent in agents) {
                                key(agent.bin) {
                                    BuiltInEntry(
                                        agent.name,
                                        stringResource(R.string.store_agent_details, agent.command),
                                        added = engine.hasAgentWidget(agent),
                                        page = page,
                                        verbatim = true,
                                    ) {
                                        scope.launch {
                                            engine.addAgentWidget(agent, page)
                                            onDismiss()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // A lazy grid keeps its first item in view: without the row there while the catalog loads, that would be
            // the caption below, with the row scrolled away above it once it came.
            if (featuring) {
                item(key = "featured", span = { GridItemSpan(maxLineSpan) }) {
                    if (featured.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Caption(stringResource(R.string.store_featured))
                        LazyRow(Modifier.bleed(PanelPadding), contentPadding = PaddingValues(horizontal = PanelPadding), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(featured, key = { it.key }) { l -> FeaturedCard(l.market, l.e, theme, engine.linux, starsOf(l), selected = l.key == selected) { onOpen(l) } }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
            item(key = "catalog", span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (engine.sources.list.any { it.on && it.named == null }) Caption(stringResource(R.string.store_reviewed, noun, Market.REPO), verbatim = true)
                    when {
                        loading && all.isEmpty() -> Text(stringResource(R.string.store_loading), tone = TextTone.Muted)
                        error != null && all.isEmpty() -> Text(error.resolve(), tone = TextTone.Danger, verbatim = true)
                        all.isEmpty() -> Text(stringResource(R.string.store_empty, noun), tone = TextTone.Muted)
                        shown.isEmpty() && q.isEmpty() && filter.tab == NEW -> Text(stringResource(R.string.store_no_new, noun), tone = TextTone.Muted)
                        shown.isEmpty() && q.isEmpty() && filter.tab == INSTALLED -> Text(stringResource(R.string.store_none_installed, noun), tone = TextTone.Muted)
                        shown.isEmpty() && q.isEmpty() && filter.tab == FULL_SCREEN ->
                            faces?.error?.let { Text(it.resolve(), tone = TextTone.Danger, verbatim = true) }
                                ?: Text(stringResource(R.string.store_loading), tone = TextTone.Muted)
                        shown.isEmpty() && q.isNotEmpty() -> Text(uiString(R.string.store_no_match, filter.query.trim()), tone = TextTone.Muted, verbatim = true)
                    }
                }
            }
            items(shown, key = { it.key }) { l ->
                if (apps) {
                    AppRow(l.market, l.e, engine.linux, starsOf(l), selected = l.key == selected, onOpen = { onOpen(l) }, onOpenApp = onOpenApp)
                } else if (filter.tab == FULL_SCREEN || market.kind == OwlKind.Panel || market.kind == OwlKind.Wallpaper) {
                    FullScreenCard(l.market, l.e, theme, engine.linux, starsOf(l), selected = l.key == selected) { onOpen(l) }
                } else {
                    Card(l.market, l.e, theme, engine.linux, starsOf(l), selected = l.key == selected) { onOpen(l) }
                }
            }
        }
    }
}

private fun listed(
    market: Market,
    faces: Market?,
): List<Listed> = market.entries.map { Listed(market, it) } + faces?.let { f -> f.entries.map { Listed(f, it) } }.orEmpty()

internal fun searchMatches(query: String, text: String): Boolean = matchScore(text, query) > 0

@Composable
private fun tabName(tab: String) =
    when (tab) {
        ALL -> stringResource(R.string.store_tab_all)
        NEW -> stringResource(R.string.store_tab_new)
        OTHER -> stringResource(R.string.store_category_other)
        INSTALLED -> stringResource(R.string.store_tab_installed)
        FULL_SCREEN -> stringResource(R.string.store_full_screen)
        else -> tab
    }

private val BuiltInWidth = 180.dp

@Composable
private fun BuiltInEntry(
    name: String,
    details: String,
    added: Boolean,
    page: Int,
    verbatim: Boolean = false,
    onAdd: () -> Unit,
) {
    Box(Modifier.width(BuiltInWidth)) {
        Group(
            card = true,
            cardPadding = 8.dp,
            selected = false,
            modifier = Modifier.clickable(enabled = !added, onClick = onAdd),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, size = TextSize.Body, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = verbatim)
                Text(details, tone = TextTone.Muted, size = TextSize.Small, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = verbatim)
                if (added) {
                    Text(stringResource(R.string.store_on_home), tone = TextTone.Positive, size = TextSize.Small, maxLines = 1)
                } else {
                    Text(stringResource(R.string.store_tap_to_add, page), tone = TextTone.Muted, size = TextSize.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
