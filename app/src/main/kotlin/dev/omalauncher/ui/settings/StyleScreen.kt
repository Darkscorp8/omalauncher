package dev.omalauncher.ui.settings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.ui.LabelRow
import dev.omalauncher.ui.Segments
import dev.omalauncher.ui.LocalPanelScrollEnd
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.ColorFilter
import dev.omalauncher.system.hasPermission
import dev.omalauncher.ui.SearchField
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.omalauncher.apps.IconPack
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.LauncherFont
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.TerminalFont
import dev.omalauncher.linux.TerminalText
import dev.omalauncher.terminal.TerminalLibrary
import dev.omalauncher.search.SearchUrls
import dev.omalauncher.theme.OmarchyTheme
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.SystemProblem
import dev.omalauncher.theme.SystemTarget
import dev.omalauncher.theme.SystemWallpaper
import dev.omalauncher.theme.ThemeDirs
import dev.omalauncher.theme.ThemeDownload
import dev.omalauncher.theme.ThemeStore
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.editWidgetPrompt
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BelowAnchorStart
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ChoicePopup
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.theme.Corners
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.LocalTileLook
import dev.omalauncher.theme.TileLook
import dev.omalauncher.ui.TextAlignEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.PanelPadding
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextDialog
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.bleed
import dev.omalauncher.graphics.Thumbnails
import dev.omalauncher.ui.frame
import dev.omalauncher.theme.hexColor
import dev.omalauncher.ui.home.IconBadge
import dev.omalauncher.ui.terminal.AsciiArt
import dev.omalauncher.ui.terminal.SplashLoop
import dev.omalauncher.ui.terminal.SplashThumbnail
import dev.omalauncher.ui.home.TileLabel
import dev.omalauncher.apps.familiarApps
import dev.omalauncher.apps.icons
import dev.omalauncher.apps.initials
import dev.omalauncher.ui.home.showsLabel
import dev.omalauncher.ui.home.tileFrame
import dev.omalauncher.ui.home.tileIconSize
import dev.omalauncher.ui.keyStepped
import dev.omalauncher.ui.menuLongPresses
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.tile

@Composable
fun StyleScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onBrowse: () -> Unit,
    onIcons: () -> Unit,
    onAgent: (title: String, prompt: () -> AgentPrompt) -> Unit,
) {
    val store = runtime.themes
    val scope = rememberCoroutineScope()
    RescanThemes(store)
    var installOpen by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<OmarchyTheme?>(null) }
    val linux by runtime.bootstrap.state.collectAsState()
    OverlayPanel(stringResource(R.string.style_title), onDismiss, scrollsUnderBars = true) {
        val style = runtime.style
        val draggedOpacity = remember { mutableStateOf<Double?>(null) }
        LazyColumn(contentPadding = LocalPanelScrollEnd.current) {
            item {
                ThemeSection(
                    store,
                    system = runtime.systemWallpaper,
                    onBrowse = onBrowse,
                    onInstall = {
                        store.clearInstallError()
                        installOpen = true
                    },
                    onRemove = { removing = it },
                )
            }
            store.current?.let { theme -> item { WallpaperSection(runtime, theme, onAgent) } }
            item { Heading(R.string.style_home_screen) }
            item { Flag(R.string.style_icons, R.string.style_monochrome, R.string.style_colored, style, Style.MONOCHROME_ICONS) }
            item { IconPackOption(style) }
            item { IconsOption(onIcons) }
            item { ChoiceOption(R.string.style_icons_drawer, Style.MONOCHROME_DRAWER, sameNames, style) }
            item { ChoiceOption(R.string.style_shape, Style.ICON_SHAPE, shapeNames, style) }
            item { Flag(R.string.style_backplate, R.string.style_on, R.string.style_off, style, Style.ICON_BACKPLATE) }
            item { ChoiceOption(R.string.style_home_labels, Style.HOME_LABELS, labelNames, style) }
            item { ChoiceOption(R.string.style_drawer_labels, Style.DRAWER_LABELS, labelNames, style) }
            item { ChoiceOption(R.string.style_launcher_icons, listOf(R.string.style_icons_smooth to Style.SMOOTH_ICONS, R.string.style_icons_pixel to Style.PIXEL_ICONS), Style.ICON_STYLE, style) }
            item { Flag(R.string.style_home_apps, R.string.style_boxed, R.string.style_icon_only, style, Style.APP_TILES) }
            item { Flag(R.string.style_recent_apps, R.string.style_shown, R.string.style_hidden, style, Style.RECENT_APPS) }
            if (style.style[Style.RECENT_APPS]) item { BarFileOption(runtime, onAgent, STRIP_TEXTS) }
            item { Flag(R.string.style_empty_page_left, R.string.style_shown, R.string.style_hidden, style, Style.EMPTY_PAGE_LEFT) }
            item { Flag(R.string.style_empty_page_right, R.string.style_shown, R.string.style_hidden, style, Style.EMPTY_PAGE_RIGHT) }
            item { Flag(R.string.style_parallax, R.string.style_on, R.string.style_off, style, Style.PARALLAX) }
            item { ChoiceOption(R.string.style_home_background, Style.HOME_BACKGROUND, homeBackgroundNames, style) }
            if (style.style[Style.HOME_BACKGROUND] == Style.BACKDROP_ANDROID) item { NumberSlider(R.string.style_background_dim, style, Style.HOME_BACKGROUND_DIM) }
            item { SystemSyncOption(runtime) }
            item { ChoiceOption(R.string.style_page_turn, Style.PAGE_TURN, listOf("flat" to R.string.style_page_turn_flat, "curl" to R.string.style_page_turn_curl).toMap(), style) }
            item { AnimationSection(style) }
            item { CountOption(R.string.style_columns, Style.COLUMNS, style) }
            item { Flag(R.string.style_pages, R.string.style_pages_one, R.string.style_pages_auto, style, Style.FORCE_SINGLE_PAGE) }
            item { Flag(R.string.style_cover_screen, R.string.style_cover_upright, R.string.style_cover_turned, style, Style.COVER_SCREEN) }
            item { Flag(R.string.style_unfolded, R.string.style_unfolded_own, R.string.style_unfolded_pages, style, Style.UNFOLDED_LAYOUT) }
            if (style.style[Style.UNFOLDED_LAYOUT]) item { CountOption(R.string.style_unfolded_columns, Style.UNFOLDED_COLUMNS, style) }
            item { Flag(R.string.style_landscape, R.string.style_unfolded_own, R.string.style_unfolded_pages, style, Style.LANDSCAPE_LAYOUT) }
            if (style.style[Style.LANDSCAPE_LAYOUT]) item { CountOption(R.string.style_landscape_columns, Style.LANDSCAPE_COLUMNS, style) }
            item { NumberOption(R.string.style_corners, Corners.entries.map { it.label to it.scale.toDouble() }, Style.CORNER_SCALE, style) }
            item { HomePreview(runtime, draggedOpacity.value) }
            item { SearchSection(style, onResetUsage = { runtime.usage.reset() }) }
            // Like Hyprland's gaps_in, gaps_out and border_size; the colors are in style.toml.
            item { Heading(R.string.style_widgets) }
            item { Stepper(R.string.style_gaps_in, style, Style.GAPS_IN) }
            item { Stepper(R.string.style_gaps_out, style, Style.GAPS_OUT) }
            item { Stepper(R.string.style_border_width, style, Style.TILE_BORDER_WIDTH) }
            item { NumberSlider(R.string.style_opacity, style, Style.TILE_OPACITY, draggedOpacity) }
            item { Flag(R.string.style_frosted_glass, R.string.style_on, R.string.style_off, style, Style.TILE_FROST) }
            item { WidgetPreview(draggedOpacity.value) }
            item { Heading(R.string.style_screens) }
            item { Flag(R.string.style_screens_frame, R.string.style_screens_wrap, R.string.style_screens_inset, style, Style.SCREEN_WRAP) }
            if (!style.style[Style.SCREEN_WRAP]) item { Stepper(R.string.style_gaps_out, style, Style.SCREEN_GAPS_OUT) }
            item { Stepper(R.string.style_border_width, style, Style.SCREEN_BORDER_WIDTH) }
            // keybar.owl reads these as gapsOut and borderWidth.
            item { Heading(R.string.style_keybar) }
            item { BarFileOption(runtime, onAgent, KEYBAR_TEXTS) }
            item { Stepper(R.string.style_gaps_out, style, Style.KEYBAR_GAPS_OUT) }
            item { Stepper(R.string.style_border_width, style, Style.KEYBAR_BORDER_WIDTH) }
            item { Heading(R.string.style_system_bars) }
            item { Flag(R.string.style_status_bar, R.string.style_shown, R.string.style_hidden, style, Style.STATUS_BAR_SHOWN) }
            item { Flag(R.string.style_bars_background, R.string.style_shown, R.string.style_hidden, style, Style.STATUS_BAR.framed, Style.NAVIGATION_BAR.framed) }
            item { Stepper(R.string.style_border_width, style, Style.STATUS_BAR.borderWidth, Style.NAVIGATION_BAR.borderWidth) }
            if (linux == LinuxState.Installed) {
                item { Heading(R.string.style_launcher_widgets) }
                item {
                    val fonts = listOf(Style.SYSTEM_FONT) + runtime.terminalFont.families
                    val systemFont = stringResource(R.string.style_system_font)
                    FontOption(fonts, style.style[Style.FONT], label = { if (it == Style.SYSTEM_FONT) systemFont else it }) { family ->
                        style.update { it.with(Style.FONT, family) }
                    }
                }
                item { TerminalSection(runtime.terminalFont, runtime.launcherFont, style, runtime.agents.default?.name) }
                item {
                    BasicText(
                        stringResource(R.string.style_more_settings, "~/${StyleStore.GUEST_DIR}/defaults.toml"),
                        Modifier.padding(top = 20.dp),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                }
            }
        }
        if (installOpen) {
            TextDialog(
                stringResource(R.string.style_install_theme),
                "",
                stringResource(R.string.style_install),
                hint = stringResource(R.string.style_install_hint),
                onDismiss = { installOpen = false },
            ) { url ->
                installOpen = false
                scope.launch { store.install(url) }
            }
        }
        removing?.let { theme ->
            val builtIn = theme.dirs.size > 1
            ConfirmDialog(
                stringResource(R.string.style_remove_theme_title, theme.title.lowercase()),
                stringResource(if (builtIn) R.string.style_remove_theme_builtin else R.string.style_remove_deleted),
                stringResource(R.string.style_remove),
                onDismiss = { removing = null },
            ) {
                removing = null
                scope.launch { store.remove(theme) }
            }
        }
    }
}

private class BarTexts(
    val file: String,
    val stockFile: String,
    @StringRes val label: Int,
    @StringRes val removed: Int,
    @StringRes val stock: Int,
    @StringRes val edited: Int,
    @StringRes val backToStock: Int,
    @StringRes val gone: Int,
    @StringRes val restoreTitle: Int,
    @StringRes val restoreMessage: Int,
)

private val KEYBAR_TEXTS =
    BarTexts(
        WidgetEngine.KEYBAR,
        WidgetEngine.STOCK_KEYBAR,
        R.string.style_keys,
        R.string.style_keybar_removed,
        R.string.style_keybar_stock,
        R.string.style_keybar_edited,
        R.string.style_keybar_back_to_stock,
        R.string.style_keybar_gone,
        R.string.style_keybar_restore_title,
        R.string.style_keybar_restore_message,
    )

private val STRIP_TEXTS =
    BarTexts(
        WidgetEngine.STRIP,
        WidgetEngine.STOCK_STRIP,
        R.string.style_strip,
        R.string.style_strip_removed,
        R.string.style_strip_stock,
        R.string.style_strip_edited,
        R.string.style_strip_back_to_stock,
        R.string.style_strip_gone,
        R.string.style_strip_restore_title,
        R.string.style_strip_restore_message,
    )

@Composable
private fun BarFileOption(
    runtime: Runtime,
    onAgent: (title: String, prompt: () -> AgentPrompt) -> Unit,
    texts: BarTexts,
) {
    val resources = LocalResources.current
    val spec = runtime.widgets.specs.firstOrNull { it.file.name == texts.file }
    val file = File(runtime.widgets.dir, texts.file)
    val stockFile = File(runtime.widgets.dir, texts.stockFile)
    val stock = remember(spec) { spec != null && runCatching { spec.file.readBytes().contentEquals(stockFile.readBytes()) }.getOrDefault(false) }
    val scope = rememberCoroutineScope()
    var restoring by remember { mutableStateOf(false) }
    val actions = listOfNotNull(BarAction.Edit.takeIf { spec != null }, BarAction.Stock.takeIf { !stock })

    fun restore() {
        scope.launch(Dispatchers.IO) { runCatching { stockFile.copyTo(file, overwrite = true) } }
    }
    DropdownOption(
        stringResource(texts.label),
        value = {
            BasicText(
                stringResource(
                    when {
                        spec == null -> texts.removed
                        spec.program == null -> R.string.style_keybar_errors
                        stock -> texts.stock
                        else -> texts.edited
                    },
                ),
                style = Mono.copy(color = if (spec != null && spec.program == null) Palette.red else Palette.foreground),
            )
        },
    ) { close ->
        val labels = mapOf(BarAction.Edit to stringResource(R.string.style_keybar_edit), BarAction.Stock to stringResource(texts.backToStock))
        ChoicePopup(actions, null, BelowAnchorStart, onDismiss = close, onPick = { action ->
            when (action) {
                BarAction.Edit -> spec?.let { onAgent(resources.getString(R.string.agent_title_edit, it.name)) { editWidgetPrompt(it) } }
                BarAction.Stock -> if (spec == null) restore() else restoring = true
            }
        }, label = { labels.getValue(it) })
    }
    OptionHint(if (spec == null) stringResource(texts.gone, file.name) else file.name)
    if (restoring) {
        ConfirmDialog(
            stringResource(texts.restoreTitle),
            stringResource(texts.restoreMessage),
            stringResource(R.string.style_replace),
            onDismiss = { restoring = false },
        ) {
            restoring = false
            restore()
        }
    }
}

private enum class BarAction {
    Edit,
    Stock,
}

@Composable
private fun ThemeSection(
    store: ThemeStore,
    system: SystemWallpaper,
    onBrowse: () -> Unit,
    onInstall: () -> Unit,
    onRemove: (OmarchyTheme) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val current = store.current
    Heading(R.string.style_theme) {
        BracketAction(stringResource(R.string.style_browse), Palette.accent, onClick = onBrowse)
        BracketAction(stringResource(R.string.style_install), Palette.accent, onClick = onInstall)
    }
    InstallStatus(store)
    if (!store.complete) {
        DownloadPrompt(store.download, partial = store.themes.isNotEmpty()) { scope.launch { store.ensureRelease() } }
        Spacer(Modifier.height(8.dp))
    }
    if (store.themes.isNotEmpty()) {
        val start = store.themes.indexOfFirst { it.name == current?.name }.coerceAtLeast(0)
        LazyRow(
            Modifier.bleed(PanelPadding),
            state = rememberLazyListState(start),
            contentPadding = PaddingValues(horizontal = PanelPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(store.themes, key = { it.name }) { theme ->
                ThemeCard(theme, selected = theme.name == current?.name, Modifier.width(160.dp)) {
                    scope.launch {
                        store.apply(theme)
                        system.push(store.background, replaceLive = false)
                    }
                }
            }
        }
    }
    if (current?.own != null) {
        val source = remember(current) { ThemeDirs.sourceOf(current) }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                source?.label ?: stringResource(R.string.style_own_theme),
                Modifier.weight(1f),
                style = Mono.copy(color = Palette.muted),
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (source != null) BracketAction(stringResource(R.string.style_update), Palette.accent) { scope.launch { store.update(current) } }
            BracketAction(stringResource(R.string.style_remove), Palette.red) { onRemove(current) }
        }
    }
}

@Composable
private fun TerminalSection(
    font: TerminalFont,
    launcherFont: LauncherFont,
    style: StyleStore,
    agent: String?,
) {
    LaunchedEffect(Unit) { font.refreshFamilies() }
    Heading(R.string.style_terminal)
    if (TerminalLibrary.available) {
        val foot = stringResource(R.string.style_terminal_foot)
        val own = stringResource(R.string.style_terminal_omaterminal)
        val selected = if (style.style[Style.TERMINAL_BUILT_IN]) own else foot
        DropdownOption(
            stringResource(R.string.style_terminal_opens_in),
            value = { BasicText(selected, Modifier.weight(1f, fill = false), style = Mono.copy(color = Palette.foreground), maxLines = 1) },
        ) { close ->
            ChoicePopup(listOf(foot, own), selected, BelowAnchorStart, onDismiss = close, onPick = { pick ->
                style.update { it.with(Style.TERMINAL_BUILT_IN, pick == own) }
            }, label = { it })
        }
        OptionHint(stringResource(R.string.style_terminal_built_in_hint), Modifier.padding(bottom = 4.dp))
        if (style.style[Style.TERMINAL_BUILT_IN]) SplashOption(style, agent ?: stringResource(R.string.prompt_agent))
    }
    FontOption(font.families, font.family) { family -> style.update { it.with(Style.TERMINAL_FONT, family) } }
    OptionHint(stringResource(R.string.style_terminal_hint), Modifier.padding(bottom = 4.dp))
    NumberOption(R.string.style_text, TerminalText.entries.map { it.label to it.em.toDouble() }, Style.TERMINAL_TEXT, style, unit = " dp")
    val metrics = LocalResources.current.displayMetrics
    val columns = font.columns(minOf(metrics.widthPixels, metrics.heightPixels))
    OptionHint(pluralStringResource(R.plurals.style_terminal_size, columns, TerminalFont.format(font.size).removeSuffix(".0"), columns), Modifier.padding(top = 2.dp))
    NumberSlider(R.string.style_terminal_opacity, style, Style.TERMINAL_OPACITY)
    OptionHint(stringResource(R.string.style_terminal_opacity_hint), Modifier.padding(bottom = 4.dp))
    Flag(R.string.style_keyboard_suggestions, R.string.style_on, R.string.style_off, style, Style.TERMINAL_SUGGESTIONS)
    OptionHint(stringResource(R.string.style_keyboard_suggestions_hint), Modifier.padding(bottom = 4.dp))
    Flag(R.string.style_keyboard_button, R.string.style_shown, R.string.style_hidden, style, Style.KEYBOARD_BUTTON)
    OptionHint(stringResource(R.string.style_keyboard_button_hint), Modifier.padding(bottom = 4.dp))
    Flag(R.string.style_primary_selection, R.string.style_on, R.string.style_off, style, Style.CLIPBOARD_PRIMARY)
    OptionHint(stringResource(R.string.style_primary_selection_hint), Modifier.padding(bottom = 4.dp))
    ChoiceOption(R.string.style_gamepad, Style.GAMEPAD, mapOf(Style.GAMEPAD_OFF to R.string.style_gamepad_off, Style.GAMEPAD_KEYBOARD to R.string.style_gamepad_keys), style)
    OptionHint(stringResource(R.string.style_gamepad_hint), Modifier.padding(bottom = 4.dp))
    ChoiceOption(R.string.style_external_display, Style.EXTERNAL_DISPLAY, mapOf(Style.EXTERNAL_DISPLAY_OFF to R.string.style_external_display_off, Style.EXTERNAL_DISPLAY_AUTO to R.string.style_external_display_auto), style)
    OptionHint(stringResource(R.string.style_external_display_hint), Modifier.padding(bottom = 4.dp))
    LeftToRight { TerminalPreview(font, launcherFont) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchSection(
    style: StyleStore,
    onResetUsage: () -> Unit,
) {
    val context = LocalContext.current
    val askContacts =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                style.update { s ->
                    val now = s[Style.SEARCH_SOURCES]
                    s.with(Style.SEARCH_SOURCES, Style.SEARCH_SOURCES.options.filter { it in now && it != "contacts" })
                }
            }
        }
    Heading(R.string.style_search_section)
    BasicText(stringResource(R.string.style_search_sources), Modifier.padding(top = 4.dp, bottom = 6.dp), style = Mono.copy(color = Palette.muted))
    val picked = style.style[Style.SEARCH_SOURCES]
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (id in Style.SEARCH_SOURCES.options) {
            val on = id in picked
            BasicText(
                text = stringResource(searchSourceLabel(id)),
                modifier =
                    Modifier
                        .frame(1.dp, if (on) Palette.accent else Palette.border, if (on) Palette.surface else Palette.background, radius = 10.dp)
                        .clickable {
                            val turningOn = !on
                            style.update { s ->
                                val now = s[Style.SEARCH_SOURCES]
                                s.with(Style.SEARCH_SOURCES, Style.SEARCH_SOURCES.options.filter { (it in now) != (it == id) })
                            }
                            if (turningOn && id == "contacts" && !context.hasPermission(Manifest.permission.READ_CONTACTS)) {
                                askContacts.launch(Manifest.permission.READ_CONTACTS)
                            }
                        }.padding(horizontal = 12.dp, vertical = 7.dp),
                style = Mono.copy(color = if (on) Palette.accent else Palette.muted, fontSize = TextSize.Small),
            )
        }
    }
    BasicText(
        stringResource(R.string.style_search_sources_note),
        Modifier.padding(top = 6.dp, bottom = 10.dp),
        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
    )
    BasicText(stringResource(R.string.style_search_web_engine), Modifier.padding(bottom = 6.dp), style = Mono.copy(color = Palette.muted))
    var engine by remember(style.style[Style.SEARCH_WEB_ENGINE]) { mutableStateOf(style.style[Style.SEARCH_WEB_ENGINE]) }
    FlowRow(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (preset in SearchUrls.ENGINES) {
            val on = engine.trim() == preset.template
            BasicText(
                text = preset.name,
                modifier =
                    Modifier
                        .frame(1.dp, if (on) Palette.accent else Palette.border, if (on) Palette.surface else Palette.background, radius = 10.dp)
                        .clickable {
                            engine = if (on) "" else preset.template
                            style.update { s -> s.with(Style.SEARCH_WEB_ENGINE, engine) }
                        }.padding(horizontal = 12.dp, vertical = 7.dp),
                style = Mono.copy(color = if (on) Palette.accent else Palette.muted, fontSize = TextSize.Small),
            )
        }
    }
    SearchField(
        query = engine,
        onChange = {
            engine = it
            style.update { s -> s.with(Style.SEARCH_WEB_ENGINE, it.trim()) }
        },
        onGo = {},
        placeholder = stringResource(R.string.style_search_web_engine_hint),
    )
    ChoiceOption(
        R.string.style_search_input_mode,
        Style.SEARCH_INPUT_MODE,
        mapOf(
            Style.INPUT_MODE_AUTO to R.string.style_search_input_auto,
            Style.INPUT_MODE_EXPLICIT to R.string.style_search_input_explicit,
        ),
        style,
    )
    var usageCleared by remember { mutableStateOf(false) }
    BasicText(
        text = stringResource(if (usageCleared) R.string.style_search_reset_usage_done else R.string.style_search_reset_usage),
        modifier =
            Modifier
                .padding(top = 8.dp)
                .frame(1.dp, Palette.border, Palette.background, radius = 10.dp)
                .clickable {
                    onResetUsage()
                    usageCleared = true
                }.padding(horizontal = 12.dp, vertical = 7.dp),
        style = Mono.copy(color = if (usageCleared) Palette.accent else Palette.foreground, fontSize = TextSize.Small),
    )
}

@StringRes
internal fun searchSourceLabel(id: String): Int =
    when (id) {
        "actions" -> R.string.search_source_actions
        "windows" -> R.string.search_source_windows
        "workspaces" -> R.string.search_source_workspaces
        "settings" -> R.string.search_source_settings
        "calculator" -> R.string.search_source_calculator
        "contacts" -> R.string.search_source_contacts
        "files" -> R.string.search_source_files
        "packages" -> R.string.search_source_packages
        "web" -> R.string.search_source_web
        else -> error("no chip label for search source \"$id\"")
    }

@Composable
private fun SplashOption(
    style: StyleStore,
    agent: String,
) {
    val picked = style.style[Style.TERMINAL_SPLASH]
    var previewing by remember { mutableStateOf<AsciiArt.Kind?>(null) }
    BasicText(stringResource(R.string.style_terminal_splash), Modifier.padding(top = 8.dp, bottom = 6.dp), style = Mono.copy(color = Palette.muted))
    LazyRow(Modifier.bleed(PanelPadding), contentPadding = PaddingValues(horizontal = PanelPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(AsciiArt.ALL, key = { it.name }) { kind ->
            val on = kind.name in picked
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                SplashThumbnail(
                    kind,
                    Modifier
                        .width(120.dp)
                        .aspectRatio(4f / 3f)
                        .graphicsLayer { alpha = if (on) 1f else 0.35f }
                        .frame(2.dp, if (on) Palette.accent else Palette.border, Palette.background, radius = 12.dp)
                        .clickable {
                            style.update { s ->
                                val now = s[Style.TERMINAL_SPLASH]
                                s.with(Style.TERMINAL_SPLASH, Style.TERMINAL_SPLASH.options.filter { (it in now) != (it == kind.name) })
                            }
                        },
                )
                BracketAction(stringResource(R.string.style_preview), Palette.accent) { previewing = kind }
            }
        }
    }
    previewing?.let { SplashFullScreen(it, agent) { previewing = null } }
}

@Composable
private fun SplashFullScreen(
    kind: AsciiArt.Kind,
    agent: String,
    close: () -> Unit,
) {
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Palette.background)
                .systemBarsPadding()
                .clickable(remember { MutableInteractionSource() }, null, onClick = close),
        ) {
            SplashLoop(agent, kind)
        }
    }
}

/** foot draws at its pixel size and pad, wraps at its columns, and has no ligatures; the built-in terminal has the same cells. */
@Composable
private fun TerminalPreview(
    font: TerminalFont,
    launcherFont: LauncherFont,
) {
    val family by produceState<FontFamily?>(null, font.family) { value = launcherFont.family(font.family) }
    val density = LocalDensity.current
    val style =
        TextStyle(
            fontFamily = family ?: FontFamily.Monospace,
            fontSize = with(density) { font.emPx.toSp() },
            color = Palette.foreground,
            fontFeatureSettings = "liga 0, calt 0",
        )
    val measurer = rememberTextMeasurer()
    PreviewLabel()
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .frame(2.dp, Palette.border, Palette.background, radius = 12.dp)
            .padding(with(density) { font.padPx.toDp() }),
    ) {
        val cell = remember(style) { measurer.measure("0".repeat(100), style).size.width / 100f }
        val columns = (constraints.maxWidth / cell).toInt().coerceAtLeast(1)
        val palette = Palette.current
        BasicText(remember(columns, palette) { previewText(columns) }, style = style, softWrap = false)
    }
}

@Composable
private fun HomePreview(
    runtime: Runtime,
    opacity: Double?,
) {
    val columns = runtime.style.style[Style.COLUMNS]
    val apps by remember(columns) { derivedStateOf { familiarApps(runtime, columns + 4) } }
    val mono = LauncherStyle.monochromeIcons
    val bare = LauncherStyle.bareAppIcons
    PreviewScreen(opacity) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HomeGap)) {
            for (i in 0 until columns) {
                val app = apps.getOrNull(i)
                PreviewApp(app?.label ?: stringResource(R.string.style_preview_app), app?.icons(runtime)?.let { if (mono) it.second else it.first }, Modifier.weight(1f).aspectRatio(1f))
            }
        }
        if (LauncherStyle.recentApps) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .then(if (bare) Modifier else Modifier.tile())
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (app in apps.drop(columns)) {
                    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                        PreviewIcon(app.label, app.icons(runtime).let { if (mono) it.second else it.first }, 30.dp, strip = true)
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(32.dp).tile())
    }
}

@Composable
private fun PreviewApp(
    label: String,
    icon: ImageBitmap?,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier.tileFrame(focused = false).padding(4.dp)) {
        val showLabel = showsLabel()
        val iconSize = tileIconSize(showLabel)
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            PreviewIcon(label, icon, iconSize)
            if (showLabel) TileLabel(label)
        }
    }
}

@Composable
private fun PreviewIcon(
    label: String,
    icon: ImageBitmap?,
    size: Dp,
    strip: Boolean = false,
) {
    val mono = LauncherStyle.monochromeIcons
    when {
        LauncherStyle.bareAppIcons && (mono || icon == null) ->
            IconBadge(size) {
                if (icon != null) {
                    Image(icon, null, Modifier.size(size * 0.75f), colorFilter = ColorFilter.tint(Palette.accent))
                } else {
                    BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Body))
                }
            }
        icon != null -> Image(icon, null, Modifier.size(size * if (mono && strip) 0.85f else 1f), colorFilter = if (mono) ColorFilter.tint(Palette.accent) else null)
        else -> BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Large))
    }
}

@Composable
private fun WidgetPreview(opacity: Double?) {
    PreviewScreen(opacity) {
        Box(Modifier.fillMaxWidth().height(40.dp).tile())
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(HomeGap)) {
            Box(Modifier.weight(1f).fillMaxHeight().tile())
            Box(Modifier.weight(1f).fillMaxHeight().tile(focused = true))
        }
    }
}

@Composable
private fun PreviewScreen(
    opacity: Double?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        OptionLabel(stringResource(R.string.style_preview))
        CompositionLocalProvider(LocalTileLook provides TileLook(opacity = opacity)) {
            Column(
                Modifier
                    .weight(1f)
                    .clip(LauncherStyle.shape(12.dp))
                    .background(Palette.surface)
                    .padding(EdgeGap),
                verticalArrangement = Arrangement.spacedBy(HomeGap),
                content = content,
            )
        }
    }
}

@Composable
private fun PreviewLabel() = BasicText(stringResource(R.string.style_preview), Modifier.padding(top = 12.dp, bottom = 4.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))

private class Run(
    val text: String,
    val color: String? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val background: String? = null,
)

private val PROMPT = listOf(Run("~", "green"), Run(" "), Run("❯", "blue"), Run(" "))

private val PREVIEW =
    listOf(
        PROMPT + Run("ls"),
        listOf(Run("Documents", "blue", bold = true), Run("  "), Run("Projects", "blue", bold = true), Run("  notes.md  "), Run("run.sh", "green")),
        PROMPT + Run("cat greet.py"),
        listOf(Run("def", "magenta"), Run(" "), Run("greet", "blue"), Run("(name):  "), Run("# 0O 1lI {} [] <=", "color8")),
        listOf(Run("    "), Run("\"\"\"Say hi, nicely.\"\"\"", "green", italic = true)),
        listOf(Run("    "), Run("return", "magenta"), Run(" "), Run("f\"hi {name}\"", "green")),
        PROMPT + Run("git status -s"),
        listOf(Run(" M", "red"), Run(" "), Run("greet.py", "cyan"), Run("  "), Run("??", "yellow"), Run(" "), Run("todo.txt", "cyan")),
        PROMPT + Run(" ", "background", background = "cursor"),
    )

private fun previewText(columns: Int) =
    buildAnnotatedString {
        PREVIEW.forEachIndexed { i, line ->
            if (i > 0) append('\n')
            var column = 0
            for (run in line) {
                val style =
                    SpanStyle(
                        color = run.color?.let(Palette::named) ?: Color.Unspecified,
                        fontWeight = if (run.bold) FontWeight.Bold else null,
                        fontStyle = if (run.italic) FontStyle.Italic else null,
                        background = run.background?.let(Palette::named) ?: Color.Unspecified,
                    )
                withStyle(style) {
                    for (c in run.text) {
                        if (column == columns) {
                            append('\n')
                            column = 0
                        }
                        append(c)
                        column++
                    }
                }
            }
        }
    }

@Composable
internal fun Heading(
    @StringRes text: Int,
    actions: @Composable RowScope.() -> Unit = {},
) {
    ActionsRow(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp), actions) {
        BasicText(stringResource(text), style = Mono.copy(color = Palette.accent), softWrap = false)
    }
}

@Composable
private fun IconPackOption(style: StyleStore) {
    val context = LocalContext.current
    val packs by produceState(emptyList<Pair<String, String>>()) { value = withContext(Dispatchers.IO) { IconPack.installed(context) } }
    val selected = style.style[Style.ICON_PACK]
    val none = stringResource(R.string.style_icon_pack_none)
    val names = packs.toMap()
    val options = listOf<String?>(null) + packs.map { it.first } + listOfNotNull(selected?.takeIf { it !in names })
    val label = { pkg: String? -> if (pkg == null) none else names[pkg] ?: pkg }
    DropdownOption(
        stringResource(R.string.style_icon_pack),
        value = { BasicText(label(selected), Modifier.weight(1f, fill = false), style = Mono.copy(color = Palette.foreground), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) { close ->
        ChoicePopup(options, selected, BelowAnchorStart, onDismiss = close, onPick = { pkg -> style.update { it.with(Style.ICON_PACK, pkg) } }, label = label)
    }
}

@Composable
private fun IconsOption(onIcons: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(stringResource(R.string.icons_row))
        BracketAction(stringResource(R.string.icons_title), Palette.accent, onClick = onIcons)
    }
}

private val sameNames = mapOf(Style.SAME to R.string.style_same, Style.ON to R.string.style_on, Style.OFF to R.string.style_off)

private val shapeNames =
    mapOf(
        Style.SHAPE_NONE to R.string.style_shape_none,
        "circle" to R.string.style_shape_circle,
        "squircle" to R.string.style_shape_squircle,
        "rounded" to R.string.style_shape_rounded,
    )

private val labelNames = mapOf(Style.AUTO to R.string.style_labels_auto, Style.ON to R.string.style_on, Style.OFF to R.string.style_off)

private val animationPresetNames =
    mapOf(
        "none" to R.string.style_off,
        "reveal" to R.string.style_animation_reveal,
        "scale" to R.string.style_animation_scale,
        "fade" to R.string.style_animation_fade,
    )

@Composable
private fun AnimationSection(style: StyleStore) {
    val options = Style.ANIMATION_PRESET.options
    val activePreset =
        style.style[Style.ANIMATION_PRESET].let {
            if (it == "none" && style.style[Style.APP_ANIMATION]) "reveal" else it
        }
    StyleOption(R.string.style_animation_preset, options.map { stringResource(animationPresetNames.getValue(it)) }, options.indexOf(activePreset)) { i ->
        val picked = options[i]
        style.update {
            it.with(Style.ANIMATION_PRESET, picked).with(Style.APP_ANIMATION, picked != "none")
        }
    }
    if (activePreset != "none") {
        NumberSlider(R.string.style_animation_speed, style, Style.ANIMATION_SPEED)
        NumberSlider(R.string.style_animation_radius, style, Style.ANIMATION_RADIUS)
        NumberSlider(R.string.style_animation_dim, style, Style.ANIMATION_DIM)
        if (android.os.Build.VERSION.SDK_INT >= 31) NumberSlider(R.string.style_animation_blur, style, Style.ANIMATION_BLUR)
        BasicText(
            stringResource(R.string.style_animation_foreign_note),
            Modifier.padding(bottom = 8.dp),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
    }
}

private val homeBackgroundNames =
    mapOf(Style.BACKDROP_THEME to R.string.style_background_theme, Style.BACKDROP_ANDROID to R.string.style_background_android)

private val syncChoices = listOf(emptySet<SystemTarget>(), setOf(SystemTarget.HOME), setOf(SystemTarget.LOCK), setOf(SystemTarget.HOME, SystemTarget.LOCK))

private val syncNames =
    mapOf(
        setOf(SystemTarget.HOME) to R.string.style_sync_for_home,
        setOf(SystemTarget.LOCK) to R.string.style_sync_for_lock,
        setOf(SystemTarget.HOME, SystemTarget.LOCK) to R.string.style_sync_for_both,
    )

@Composable
private fun SystemSyncOption(runtime: Runtime) {
    val system = runtime.systemWallpaper
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf<Set<SystemTarget>?>(null) }
    val labels = listOf(R.string.style_off, R.string.style_sync_home, R.string.style_sync_lock, R.string.style_sync_both)
    StyleOption(R.string.style_sync, labels.map { stringResource(it) }, syncChoices.indexOf(system.targets)) { i ->
        val chosen = syncChoices[i]
        if (chosen.all { it in system.targets }) system.choose(chosen) else confirming = chosen
    }
    system.problem?.let { problem ->
        BasicText(
            stringResource(
                when (problem) {
                    SystemProblem.UNREADABLE -> R.string.style_sync_unreadable
                    SystemProblem.NOT_ALLOWED -> R.string.style_sync_blocked
                    SystemProblem.FAILED -> R.string.style_sync_failed
                },
            ),
            Modifier.padding(bottom = 4.dp),
            style = Mono.copy(color = Palette.red, fontSize = TextSize.Small),
        )
    }
    confirming?.let { chosen ->
        ConfirmDialog(
            stringResource(R.string.style_sync_title),
            stringResource(R.string.style_sync_message, stringResource(syncNames.getValue(chosen))),
            stringResource(R.string.style_sync_confirm),
            onDismiss = { confirming = null },
        ) {
            confirming = null
            system.choose(chosen)
            scope.launch { system.push(runtime.themes.background, replaceLive = true) }
        }
    }
}

@Composable
private fun FontOption(
    families: List<String>,
    selected: String,
    label: (String) -> String = { it },
    onSelect: (String) -> Unit,
) {
    DropdownOption(
        stringResource(R.string.style_font),
        value = { BasicText(label(selected), Modifier.weight(1f, fill = false), style = Mono.copy(color = Palette.foreground), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) { close ->
        ChoicePopup(families, selected, BelowAnchorStart, onDismiss = close, onPick = onSelect, label = label)
    }
}

@Composable
private fun DropdownOption(
    label: String,
    value: @Composable RowScope.() -> Unit,
    popup: @Composable (close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(label)
        Box(Modifier.weight(1f, fill = false)) {
            Row(
                Modifier
                    .frame(1.dp, Palette.border, radius = 12.dp)
                    .clickable { open = !open }
                    .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                value()
                Symbol(if (open) Glyph.ChevronUp else Glyph.ChevronDown, Palette.muted, Modifier.padding(start = 6.dp))
            }
            if (open) popup { open = false }
        }
    }
}

private val LabelWidth = 104.dp

@Composable
internal fun OptionLabel(
    text: String,
    modifier: Modifier = Modifier,
) = BasicText(text, modifier.width(LabelWidth).padding(end = 8.dp), style = Mono.copy(color = Palette.muted))

@Composable
private fun OptionHint(
    text: String,
    modifier: Modifier = Modifier,
) = BasicText(text, modifier.padding(start = LabelWidth), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))

@Composable
private fun Stepper(
    @StringRes label: Int,
    style: StyleStore,
    vararg settings: Setting.Number,
) {
    val all = settings.toList()
    val setting = all.first()
    NumberStepper(
        stringResource(label),
        style.style[setting],
        setting.range,
        set = { v -> style.update { it.with(all) { s -> v.coerceIn(s.range) } } },
        reset = if (all.any { style.style[it] != it.default }) ({ style.update { it.with(all) { s -> s.default } } }) else null,
    )
    if (style.style.common(all) == null) OptionHint(stringResource(R.string.style_differ_step), Modifier.padding(bottom = 4.dp))
}

@Composable
internal fun NumberStepper(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    set: (Double) -> Unit,
    reset: (() -> Unit)?,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(label)
        val minus = remember { FocusRequester() }
        val plus = remember { FocusRequester() }
        LeftToRight {
            Row(Modifier.frame(1.dp, Palette.border, radius = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                val down = value > range.start
                val up = value < range.endInclusive
                BasicText(
                    "−",
                    Modifier
                        .focusRequester(minus)
                        .passesKeys(plus)
                        .clickable(enabled = down) { set(ceil(value - 1)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    style = Mono.copy(color = if (down) Palette.foreground else Palette.muted),
                )
                BasicText(Toml.format(value) + " dp", Modifier.widthIn(min = 64.dp), style = Mono.copy(textAlign = TextAlign.Center), softWrap = false)
                BasicText(
                    "+",
                    Modifier
                        .focusRequester(plus)
                        .passesKeys(minus)
                        .clickable(enabled = up) { set(floor(value + 1)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    style = Mono.copy(color = if (up) Palette.foreground else Palette.muted),
                )
            }
        }
        if (reset != null) BracketAction(stringResource(R.string.style_reset), Palette.muted, Modifier.passesKeys(minus, plus), onClick = reset)
    }
}

@Composable
private fun NumberSlider(
    @StringRes label: Int,
    style: StyleStore,
    setting: Setting.Number,
    dragged: MutableState<Double?> = remember { mutableStateOf(null) },
) = NumberSlider(
    stringResource(label),
    style.style[setting],
    setting.range,
    set = { v -> style.update { it.with(setting, v) } },
    reset = { style.update { it.with(setting, setting.default) } },
    dragged = dragged,
)

@Composable
internal fun NumberSlider(
    label: String,
    stored: Double,
    range: ClosedFloatingPointRange<Double>,
    set: (Double) -> Unit,
    reset: (() -> Unit)?,
    dragged: MutableState<Double?> = remember { mutableStateOf(null) },
) {
    val value = dragged.value ?: stored
    fun at(
        x: Float,
        width: Int,
    ): Double {
        val f = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        return Math.round((range.start + f * (range.endInclusive - range.start)) * 100) / 100.0
    }

    fun drop() {
        dragged.value?.let(set)
        dragged.value = null
    }
    val accent = Palette.accent
    val track = Palette.surface
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(label)
        Spacer(
            Modifier
                .weight(1f)
                .height(40.dp)
                .keyStepped(vertical = false) { by, fine ->
                    val span = range.endInclusive - range.start
                    val v = Math.round((value + by * span / (if (fine) 100 else 20)).coerceIn(range.start, range.endInclusive) * 100) / 100.0
                    if (v == value) return@keyStepped false
                    set(v)
                    true
                }.pointerInput(range) {
                    detectTapGestures { tap -> set(at(tap.x, size.width)) }
                }
                .pointerInput(range) {
                    detectHorizontalDragGestures(onDragEnd = ::drop, onDragCancel = ::drop) { change, _ ->
                        change.consume()
                        dragged.value = at(change.position.x, size.width)
                    }
                }.drawBehind {
                    val f = ((value - range.start) / (range.endInclusive - range.start)).toFloat().coerceIn(0f, 1f)
                    val line = 4.dp.toPx()
                    val thumbW = 10.dp.toPx()
                    val thumbH = 20.dp.toPx()
                    val cy = size.height / 2
                    drawRect(track, Offset(0f, cy - line / 2), Size(size.width, line))
                    drawRect(accent, Offset(0f, cy - line / 2), Size(size.width * f, line))
                    drawRoundRect(accent, Offset((size.width - thumbW) * f, cy - thumbH / 2), Size(thumbW, thumbH), CornerRadius(3.dp.toPx() * LauncherStyle.cornerScale))
                },
        )
        BasicText(Toml.format(value), Modifier.widthIn(min = 56.dp).padding(start = 12.dp), style = Mono.copy(textAlign = TextAlignEnd), softWrap = false)
        if (reset != null) BracketAction(stringResource(R.string.style_reset), Palette.muted, onClick = reset)
    }
}

@Composable
private fun Flag(
    @StringRes label: Int,
    @StringRes on: Int,
    @StringRes off: Int,
    style: StyleStore,
    vararg settings: Setting.Flag,
) {
    val all = settings.toList()
    val selected =
        when (style.style.common(all)) {
            true -> 0
            false -> 1
            null -> -1
        }
    StyleOption(label, listOf(stringResource(on), stringResource(off)), selected, stringResource(R.string.style_differ)) { i -> style.update { it.with(all) { i == 0 } } }
}

@Composable
private fun ChoiceOption(
    @StringRes label: Int,
    presets: List<Pair<Int, String>>,
    setting: Setting.Choice,
    style: StyleStore,
) {
    val value = style.style[setting]
    StyleOption(label, presets.map { stringResource(it.first) }, presets.indexOfFirst { it.second == value }, value) { i ->
        style.update { it.with(setting, presets[i].second) }
    }
}

@Composable
private fun NumberOption(
    @StringRes label: Int,
    presets: List<Pair<Int, Double>>,
    setting: Setting.Number,
    style: StyleStore,
    unit: String = "",
) {
    val value = style.style[setting]
    StyleOption(label, presets.map { stringResource(it.first) }, presets.indexOfFirst { it.second == value }, Toml.format(value) + unit) { i ->
        style.update { it.with(setting, presets[i].second) }
    }
}

@Composable
private fun ChoiceOption(
    @StringRes label: Int,
    setting: Setting.Choice,
    names: Map<String, Int>,
    style: StyleStore,
) {
    val options = setting.options
    StyleOption(label, options.map { stringResource(names.getValue(it)) }, options.indexOf(style.style[setting])) { i ->
        style.update { it.with(setting, options[i]) }
    }
}

@Composable
private fun CountOption(
    @StringRes label: Int,
    setting: Setting.Count,
    style: StyleStore,
) {
    val counts = setting.range.toList()
    StyleOption(label, counts.map(Int::toString), counts.indexOf(style.style[setting])) { i -> style.update { it.with(setting, counts[i]) } }
}

@Composable
private fun StyleOption(
    @StringRes label: Int,
    options: List<String>,
    selected: Int,
    custom: String? = null,
    onSelect: (Int) -> Unit,
) {
    LabelRow(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        label = { BasicText(stringResource(label), style = Mono.copy(color = Palette.muted)) },
    ) {
        Segments(options, selected, onSelect)
    }
    if (selected < 0 && custom != null) {
        BasicText(stringResource(R.string.style_custom, custom), Modifier.padding(bottom = 4.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
}

@Composable
private fun DownloadPrompt(
    state: ThemeDownload,
    partial: Boolean,
    onDownload: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText(
            stringResource(if (partial) R.string.style_themes_downloading else R.string.style_themes_not_installed),
            style = Mono,
        )
        when (state) {
            is ThemeDownload.Running -> BasicText(stringResource(R.string.style_downloading, state.megabytes), style = Mono.copy(color = Palette.accent))
            is ThemeDownload.Failed -> {
                BasicText(stringResource(R.string.style_failed, state.message), style = Mono.copy(color = Palette.red))
                BracketAction(stringResource(R.string.style_retry), Palette.accent, onClick = onDownload)
            }
            ThemeDownload.Idle -> BracketAction(stringResource(R.string.style_download_themes), Palette.accent, onClick = onDownload)
        }
    }
}

@Composable
private fun ThemeCard(
    theme: OmarchyTheme,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val bg = theme.colors["background"].toColor()
    Column(
        modifier
            .frame(2.dp, if (selected) Palette.accent else Palette.border, bg, radius = 12.dp)
            .clickable(onClick = onClick),
    ) {
        Thumbnail(theme.preview, selected = false, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f), onClick = null)
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(theme.title, Modifier.weight(1f), style = Mono.copy(color = theme.colors["foreground"].toColor(), fontSize = TextSize.Small), maxLines = 1)
            for (key in listOf("accent", "red", "green", "yellow")) {
                Box(Modifier.padding(start = 2.dp).size(8.dp).background(theme.colors[key].toColor()))
            }
        }
    }
}

@Composable
internal fun Thumbnail(
    file: File,
    selected: Boolean,
    modifier: Modifier,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier
            .frame(2.dp, if (selected) Palette.accent else Color.Transparent, Palette.surface, radius = 12.dp)
            .then(
                if (onClick == null) {
                    Modifier
                } else {
                    Modifier.then(onLongClick?.let { Modifier.menuLongPresses(it) } ?: Modifier).combinedClickable(
                        onClick = onClick,
                        onLongClick =
                            onLongClick?.let {
                                {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    it()
                                }
                            },
                    )
                },
            ),
    ) {
        FileImage(file, Modifier.fillMaxSize())
    }
}

@Composable
internal fun FileImage(
    file: File,
    modifier: Modifier,
) {
    val image by produceState(Thumbnails.cached(file.path, 480), file) {
        value = withContext(Dispatchers.IO) { Thumbnails.load(file.path, file, 480) }
    }
    image?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}

private fun String?.toColor(): Color = hexColor(this) ?: Color.Gray
