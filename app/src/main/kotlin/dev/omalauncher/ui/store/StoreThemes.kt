package dev.omalauncher.ui.store

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.graphics.Thumbnails
import dev.omalauncher.graphics.decodeForScreen
import dev.omalauncher.system.openUrl
import dev.omalauncher.theme.CatalogDetails
import dev.omalauncher.theme.CatalogTheme
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.OmarchyTheme
import dev.omalauncher.theme.ThemeCatalog
import dev.omalauncher.theme.ThemeDirs
import dev.omalauncher.theme.ThemeError
import dev.omalauncher.theme.ThemeInstall
import dev.omalauncher.theme.ThemeSort
import dev.omalauncher.theme.ThemeStore
import dev.omalauncher.theme.hexColor
import dev.omalauncher.theme.sortThemes
import dev.omalauncher.theme.themeSortOrder
import dev.omalauncher.ui.LocalPanelBack
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.RefreshButton
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.ZoomableImage
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonRow
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Chip
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.SearchField
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.color
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.kit.uiString
import dev.omalauncher.widgets.lang.PreparedMatchQuery
import dev.omalauncher.search.rankedSearchRows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The community themes on themes.omarchy.org. */
@Composable
internal fun ThemeShelf(
    switch: @Composable () -> Unit,
    store: ThemeStore,
    onDismiss: () -> Unit,
) {
    val catalog = store.catalog
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(ThemeSort.LISTED) }
    var viewing by remember { mutableStateOf<CatalogTheme?>(null) }
    val grid = rememberLazyGridState()
    BackHandler(onBack = onDismiss)
    BackHandler(enabled = viewing != null) { viewing = null }
    LaunchedEffect(catalog) { catalog.refresh() }
    RescanThemes(store)
    val installedFrom by produceState(emptyMap<String, String>(), store.themes) {
        value =
            withContext(Dispatchers.IO) {
                store.themes.mapNotNull { t -> ThemeDirs.sourceOf(t)?.let { it.label.lowercase() to t.name } }.toMap()
            }
    }
    OverlayPanel(
        stringResource(R.string.store_theme_title),
        onDismiss,
        onBack = if (viewing != null) ({ viewing = null }) else LocalPanelBack.current,
        scrollsUnderBars = viewing == null,
        actions = {
            if (viewing == null) RefreshButton(catalog.loading) { scope.launch { catalog.refresh() } }
        },
    ) {
        viewing?.let { theme ->
            val installedAs = installedFrom[theme.repo.label.lowercase()]
            ThemePreview(
                store,
                theme,
                catalogStatus(store, theme, installedAs),
                installed = installedAs?.let { n -> store.themes.firstOrNull { it.name == n } },
                onInstall = {
                    store.clearInstallError()
                    scope.launch { store.install(theme.repo.url) }
                },
            )
            return@OverlayPanel
        }
        switch()
        val q = query.trim()
        val shown = if (q.isEmpty()) sortThemes(catalog.entries, sort) else {
            val matcher = PreparedMatchQuery(q)
            rankedSearchRows(catalog.entries, themeSortOrder(sort)) { maxOf(matcher.score(it.title), matcher.score(it.repo.label)) }
        }
        SearchField(query, { query = it }, onGo = { keyboard?.hide() }, placeholder = pluralStringResource(R.plurals.store_theme_search, catalog.entries.size, catalog.entries.size))
        Spacer(Modifier.height(8.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            modifier = Modifier.fillMaxSize(),
            state = grid,
            contentPadding = LocalPanelScrollEnd.current,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Text(
                        stringResource(R.string.store_theme_header),
                        Modifier.clickable { context.openUrl(ThemeCatalog.PAGE) },
                        tone = TextTone.Muted,
                        size = TextSize.Small,
                    )
                    Text(stringResource(R.string.store_theme_sort), tone = TextTone.Muted, size = TextSize.Small)
                    LazyRow(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(ThemeSort.entries.toList(), key = { it.name }) { option ->
                            Chip(option.label(), selected = option == sort, onClick = { sort = option })
                        }
                    }
                    InstallStatus(store)
                    when {
                        catalog.loading && catalog.entries.isEmpty() -> Text(stringResource(R.string.store_loading), tone = TextTone.Muted)
                        catalog.error != null && catalog.entries.isEmpty() -> Text(catalog.error?.let { uiString(R.string.store_theme_catalog_failed, it.text()) }.orEmpty(), tone = TextTone.Danger, verbatim = true)
                        catalog.entries.isNotEmpty() && shown.isEmpty() -> Text(uiString(R.string.store_no_match, query.trim()), tone = TextTone.Muted, verbatim = true)
                    }
                }
            }
            items(shown, key = { it.repo.label.lowercase() }) { theme ->
                val installedAs = installedFrom[theme.repo.label.lowercase()]
                CatalogCard(
                    store,
                    theme,
                    status = catalogStatus(store, theme, installedAs),
                ) { viewing = theme }
            }
        }
    }
}

@Composable
private fun ThemeSort.label() =
    stringResource(
        when (this) {
            ThemeSort.LISTED -> R.string.store_theme_sort_listed
            ThemeSort.NEWEST -> R.string.store_theme_sort_newest
            ThemeSort.RATING -> R.string.store_theme_sort_rating
        },
    )

@Composable
private fun catalogStatus(
    store: ThemeStore,
    theme: CatalogTheme,
    installedAs: String?,
): Pair<String, TextTone> =
    when {
        (store.installing as? ThemeInstall.Running)?.name == theme.repo.themeName -> stringResource(R.string.store_installing) to TextTone.Accent
        installedAs != null && installedAs == store.current?.name -> stringResource(R.string.store_theme_in_use) to TextTone.Positive
        installedAs != null -> stringResource(R.string.store_installed) to TextTone.Positive
        else -> theme.repo.label.removePrefix("github.com/") to TextTone.Muted
    }

@Composable
private fun ColumnScope.ThemePreview(
    store: ThemeStore,
    theme: CatalogTheme,
    status: Pair<String, TextTone>,
    installed: OmarchyTheme?,
    onInstall: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val details by produceState<CatalogDetails?>(null, theme) { value = store.catalog.details(theme) }
    var picked by remember(theme) { mutableStateOf<String?>(null) }
    val image by produceState<ImageBitmap?>(null, theme, picked) {
        value = null
        val file = (picked?.let { store.catalog.wallpaper(theme, it) } ?: if (picked == null) store.catalog.preview(theme) else null) ?: return@produceState
        value = withContext(Dispatchers.IO) { runCatching { decodeForScreen(file, context)?.asImageBitmap() }.getOrNull() }
    }
    BasicText(theme.title, style = Mono.copy(fontSize = TextSize.Title), maxLines = 1, overflow = TextOverflow.Ellipsis)
    BasicText(status.first, style = Mono.copy(color = status.second.color(), fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
    InstallStatus(store)
    Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .aspectRatio(image?.let { it.width.toFloat() / it.height } ?: (16f / 9f))
                .framed(line = FrameLine.None, fill = FrameFill.Surface, radius = 12.dp),
        ) {
            image?.let { ZoomableImage(it, theme.title, Modifier.fillMaxSize()) }
        }
    }
    PictureRow(store, theme, details?.wallpapers.orEmpty(), picked) { picked = it }
    ThemeDetails(details)
    if (installed == null) {
        val existing = store.themes.firstOrNull { it.name == theme.repo.themeName }
        val note =
            when {
                existing == null -> stringResource(R.string.store_theme_install_message, theme.repo.label)
                existing.own != null -> stringResource(R.string.store_theme_install_message_replaces, theme.repo.label, existing.title)
                else -> stringResource(R.string.store_theme_install_message_over, theme.repo.label, existing.title)
            }
        Text(note, Modifier.padding(bottom = 8.dp), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
    }
    ButtonRow(Modifier.fillMaxWidth(), align = Alignment.End) {
        Button(stringResource(R.string.store_theme_github), { context.openUrl("https://${theme.repo.label}") }, variant = ButtonVariant.Text)
        when {
            store.installing is ThemeInstall.Running || (installed != null && installed.name == store.current?.name) -> {}
            installed != null -> Button(stringResource(R.string.store_theme_use), { scope.launch { store.apply(installed) } }, variant = ButtonVariant.Primary)
            else -> Button(stringResource(R.string.store_install), onInstall, variant = ButtonVariant.Primary)
        }
    }
}

@Composable
private fun PictureRow(
    store: ThemeStore,
    theme: CatalogTheme,
    wallpapers: List<String>,
    picked: String?,
    onPick: (String?) -> Unit,
) {
    LazyRow(Modifier.fillMaxWidth().height(THUMB_HEIGHT), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item(key = "screenshot") { Thumb(picked == null, theme.thumb, { store.catalog.thumb(theme) }) { onPick(null) } }
        items(wallpapers, key = { it }) { path -> Thumb(picked == path, "${theme.repo.label}/$path", { store.catalog.wallpaper(theme, path) }) { onPick(path) } }
    }
}

private val THUMB_HEIGHT = 56.dp

@Composable
private fun Thumb(
    selected: Boolean,
    name: String,
    file: suspend () -> File?,
    onClick: () -> Unit,
) {
    val image = key(name) {
        val loaded by produceState(Thumbnails.cached(name, 200)) {
            val f = file()
            value =
                if (f == null) {
                    Thumbnails.forget(name, 200)
                    null
                } else {
                    withContext(Dispatchers.IO) { Thumbnails.load(name, f, 200) }
                }
        }
        loaded
    }
    Box(
        Modifier
            .height(THUMB_HEIGHT)
            .aspectRatio(16f / 9f)
            .framed(line = if (selected) FrameLine.Accent else FrameLine.Border, width = if (selected) 2.dp else 1.dp, fill = FrameFill.Surface, radius = 8.dp)
            .clip(LauncherStyle.shape(8.dp))
            .clickable(onClick = onClick),
    ) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
private fun ThemeDetails(details: CatalogDetails?) {
    val context = LocalContext.current
    val colors = details?.colors
    val background = hexColor(colors?.get("background"))
    // color0 is usually the background itself, which the strip already shows around them.
    val terminal = colors?.let { c -> (0..15).mapNotNull { hexColor(c["color$it"]) } }?.takeIf { it.size == 16 }?.let { if (it[0] == background) it.drop(1) else it }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .then(
                when {
                    terminal == null && details != null -> Modifier
                    background != null -> Modifier.framed(line = FrameLine.Border, fill = background, radius = 8.dp)
                    else -> Modifier.framed(line = FrameLine.Border, fill = FrameFill.Surface, radius = 8.dp)
                },
            )
            .padding(6.dp)
            .height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        val swatch = Modifier.weight(1f).fillMaxHeight().clip(LauncherStyle.shape(3.dp))
        if (terminal != null) {
            terminal.forEach { Box(swatch.background(it)) }
        } else if (details == null) {
            repeat(15) { Box(swatch.framed(line = FrameLine.Faint, radius = 3.dp)) }
        }
    }
    val words =
        listOfNotNull(
            colors?.let { stringResource(if (details.isLight) R.string.store_theme_light else R.string.store_theme_dark) },
            details?.wallpapers?.size?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.store_theme_wallpapers, it, it) },
            details?.bytes?.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) },
        )
    Text(words.joinToString(" · ").ifEmpty { " " }, Modifier.padding(top = 4.dp, bottom = 8.dp), tone = TextTone.Muted, size = TextSize.Small, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
}

@Composable
private fun CatalogCard(
    store: ThemeStore,
    theme: CatalogTheme,
    status: Pair<String, TextTone>,
    onClick: () -> Unit,
) {
    val image = key(theme.thumb) {
        val loaded by produceState(Thumbnails.cached(theme.thumb, 400)) {
            val file = store.catalog.thumb(theme)
            value =
                if (file == null) {
                    Thumbnails.forget(theme.thumb, 400)
                    null
                } else {
                    withContext(Dispatchers.IO) { Thumbnails.load(theme.thumb, file, 400) }
                }
        }
        loaded
    }
    Column(
        Modifier
            .fillMaxWidth()
            .framed(line = FrameLine.Border, radius = 12.dp)
            .clickable(onClick = onClick)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .framed(line = FrameLine.None, fill = FrameFill.Surface, radius = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            image?.let { Image(it, theme.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        BasicText(theme.title, style = Mono.copy(fontSize = TextSize.Body), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText(status.first, style = Mono.copy(color = status.second.color(), fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun InstallStatus(store: ThemeStore) {
    when (val state = store.installing) {
        is ThemeInstall.Running -> Text(stringResource(R.string.store_theme_installing, state.name, state.megabytes), tone = TextTone.Accent, verbatim = true)
        is ThemeInstall.Failed -> Text(stringResource(R.string.store_install_failed, state.error.text()), Modifier.clickable { store.clearInstallError() }, tone = TextTone.Danger, verbatim = true)
        ThemeInstall.Idle -> {}
    }
}

@Composable
private fun ThemeError.text() = reason?.let { if (detail.isEmpty()) stringResource(it) else stringResource(it, detail) } ?: detail

@Composable
internal fun RescanThemes(store: ThemeStore) {
    LaunchedEffect(store) { if (store.loaded) store.rescan() }
}
