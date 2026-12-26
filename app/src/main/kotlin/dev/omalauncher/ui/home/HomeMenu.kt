package dev.omalauncher.ui.home

import dev.omalauncher.ui.kit.ButtonRow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.FrameFill
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.theme.LookChoice
import dev.omalauncher.theme.LookPresets
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.UiLook
import dev.omalauncher.theme.newLookPrompt
import dev.omalauncher.ui.BelowAnchorStart
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.kit.Chip
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Icon
import dev.omalauncher.ui.kit.IconButton
import dev.omalauncher.ui.kit.Menu
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.NavRow
import dev.omalauncher.ui.kit.Scrim
import dev.omalauncher.ui.kit.SectionHeader
import dev.omalauncher.ui.kit.Surface
import dev.omalauncher.ui.kit.SwitchRow
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.settings.ThemeStrip
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.newOwlPrompt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal enum class HomeMenuEntry {
    Undo,
    Redo,
    Settings,
    Widget,
    App,
    Panel,
    Wallpaper,
    Look,
    Workspaces,
    Widgets,
    Lock,
    Themes,
    Looks,
    Customize,
}

internal fun homeMenuEntries(
    canUndo: Boolean,
    canRedo: Boolean,
): List<HomeMenuEntry> =
    listOfNotNull(
        HomeMenuEntry.Undo.takeIf { canUndo },
        HomeMenuEntry.Redo.takeIf { canRedo },
        HomeMenuEntry.Settings,
        HomeMenuEntry.Widget,
        HomeMenuEntry.App,
        HomeMenuEntry.Panel,
        HomeMenuEntry.Wallpaper,
        HomeMenuEntry.Look,
        HomeMenuEntry.Workspaces,
        HomeMenuEntry.Widgets,
        HomeMenuEntry.Lock,
        HomeMenuEntry.Themes,
        HomeMenuEntry.Looks,
        HomeMenuEntry.Customize,
    )

private class CreateKind(
    val entry: HomeMenuEntry,
    val label: Int,
    val agentTitle: Int,
    val icon: Painter,
    val prompt: () -> AgentPrompt,
)

@Composable
fun HomeMenu(
    runtime: Runtime,
    state: LauncherState,
) {
    val open = state.homeMenuOpen
    var kept by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(MENU_AHEAD_MS)
        snapshotFlow { state.homeMoving() }.first { !it }
        kept = true
    }
    if (!open && !kept) return
    fun pickedIndex() = runtime.themes.choices.indexOfFirst { it.name == runtime.themes.picked }.coerceAtLeast(0)
    val themes = rememberLazyListState(pickedIndex())
    LaunchedEffect(open) {
        if (!open || !kept) return@LaunchedEffect
        if (runtime.themes.loaded) runtime.themes.rescan()
        themes.scrollToItem(pickedIndex())
    }
    val context = LocalContext.current
    val looks by produceState(emptyList<LookChoice>(), open, runtime.themes.picked) {
        if (open) LookPresets.listing(context, runtime.themes.picked).collect { value = it }
    }
    val engine = runtime.widgets
    val agent = runtime.agents.default
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    LaunchedEffect(open) { if (!open) creating = false }
    val lock = engine.home.lock
    val canUndo = remember(open, lock.locked) { engine.home.canUndo }
    val canRedo = remember(open, lock.locked) { engine.home.canRedo }
    val shown = homeMenuEntries(canUndo, canRedo)
    val ui = UiLook.current
    val lookChoice = runtime.style.style[Style.UI_LOOK]
    val selectedLook = LookPresets.selectedChoice(lookChoice, looks)
    val updatesPending = (runtime.updates.pending?.count ?: 0) > 0
    val widgetCount = engine.specs.count { it.kind == OwlKind.Widget }
    val activeWorkspace = runtime.workspaces.active()
    val creates =
        listOf(
            CreateKind(HomeMenuEntry.Widget, R.string.home_create_widget, R.string.agent_title_new_widget, Icons.Widget) { newOwlPrompt(OwlKind.Widget) },
            CreateKind(HomeMenuEntry.App, R.string.home_create_app, R.string.agent_title_new_app, Icons.App) { newOwlPrompt(OwlKind.App) },
            CreateKind(HomeMenuEntry.Panel, R.string.home_create_panel, R.string.agent_title_new_panel, Icons.Panel) { newOwlPrompt(OwlKind.Panel) },
            CreateKind(HomeMenuEntry.Wallpaper, R.string.home_create_wallpaper, R.string.agent_title_new_wallpaper, Icons.Image) { newOwlPrompt(OwlKind.Wallpaper) },
            CreateKind(HomeMenuEntry.Look, R.string.home_create_look, R.string.agent_title_new_look, Icons.Tune, ::newLookPrompt),
        )

    fun pickTheme(theme: dev.omalauncher.theme.BundledTheme) {
        runtime.themes.pick(theme)
        scope.launch {
            if (runtime.themes.complete) runtime.themes.applyPicked() else runtime.themes.fetchPicked()
            runtime.systemWallpaper.push(runtime.themes.background, replaceLive = false)
        }
    }

    fun pickLook(choice: String) {
        runtime.style.update { it.with(Style.UI_LOOK, choice) }
    }

    MenuOverlay(open, onDismiss = { state.homeMenuOpen = false }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.home_menu_title),
                Modifier.weight(1f).padding(start = 4.dp),
                size = TextSize.Item,
            )
            if (HomeMenuEntry.Undo in shown) {
                IconButton(
                    icon = Icons.Undo,
                    description = stringResource(R.string.home_undo_edit),
                    onClick = {
                        state.homeMenuOpen = false
                        engine.home.undo()
                    },
                    tone = TextTone.Foreground,
                )
            }
            if (HomeMenuEntry.Redo in shown) {
                IconButton(
                    icon = Icons.Redo,
                    description = stringResource(R.string.home_redo_edit),
                    onClick = {
                        state.homeMenuOpen = false
                        engine.home.redo()
                    },
                    tone = TextTone.Foreground,
                )
            }
            if (HomeMenuEntry.Settings in shown) {
                IconButton(
                    icon = Icons.Gear,
                    description = stringResource(R.string.home_settings),
                    onClick = {
                        state.homeMenuOpen = false
                        state.show()
                    },
                    tone = TextTone.Accent,
                    badge = updatesPending,
                )
            }
        }
        Group {
            Box {
                NavRow(
                    label = createWithLabel(agent?.name),
                    onClick = { creating = !creating },
                    verbatim = true,
                )
                if (creating) {
                    Menu(
                        entries =
                            creates.filter { it.entry in shown }.map { kind ->
                                val windowTitle = stringResource(kind.agentTitle)
                                MenuEntry.Item(
                                    label = stringResource(kind.label),
                                    onClick = {
                                        state.homeMenuOpen = false
                                        runtime.whenLinux({ state.withAgent(runtime, windowTitle, kind.prompt) }, unavailable = { state.show(SettingsPage.Linux) })
                                    },
                                    leading = { Icon(kind.icon, null, Modifier.size(20.dp), tone = TextTone.Accent) },
                                )
                            },
                        onDismiss = { creating = false },
                        position = BelowAnchorStart,
                    )
                }
            }
            if (HomeMenuEntry.Workspaces in shown) {
                NavRow(
                    label = stringResource(R.string.home_workspaces),
                    value = activeWorkspace.name,
                    onClick = {
                        state.homeMenuOpen = false
                        state.show(SettingsPage.Workspaces)
                    },
                )
            }
            if (HomeMenuEntry.Widgets in shown) {
                NavRow(
                    label = stringResource(R.string.widgets_title),
                    value = widgetCount.toString(),
                    onClick = {
                        state.homeMenuOpen = false
                        state.catalogOpen = true
                    },
                )
            }
            if (HomeMenuEntry.Lock in shown) {
                SwitchRow(
                    label = stringResource(R.string.home_lock),
                    checked = lock.locked,
                    onCheckedChange = { locked ->
                        state.homeMenuOpen = false
                        state.editing = null
                        lock.set(locked)
                    },
                    onLabel = stringResource(R.string.kit_on),
                    offLabel = stringResource(R.string.kit_off),
                )
            }
        }
        if (HomeMenuEntry.Themes in shown) {
            Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                ThemeStrip(
                    runtime.themes,
                    gutter = 20.dp,
                    onPick = ::pickTheme,
                    listState = themes,
                    onBrowse = {
                        state.homeMenuOpen = false
                        state.show(SettingsPage.Themes)
                    },
                )
            }
        }
        if (HomeMenuEntry.Looks in shown) {
            SectionHeader(stringResource(R.string.home_look))
            ButtonRow {
                for (choice in looks) {
                    Chip(
                        label = choice.name,
                        selected = choice.choice == selectedLook,
                        onClick = { pickLook(choice.choice) },
                        toggle = false,
                        verbatim = true,
                    )
                }
            }
            looks.firstOrNull { it.choice == selectedLook }?.let { Note(stringResource(it.from.label)) }
        }
        if (HomeMenuEntry.Customize in shown) {
            Group {
                NavRow(
                    label = stringResource(R.string.look_customize),
                    onClick = {
                        state.homeMenuOpen = false
                        state.show(SettingsPage.Style)
                    },
                )
            }
        }
    }
}

@Composable
private fun MenuOverlay(
    open: Boolean,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Scrim(
        Modifier
            .placedWhile { open }
            .focusProperties { canFocus = false }
            .clickable(onClick = onDismiss),
    ) {
        Surface(
            Modifier
                .align(Alignment.Center)
                .widthIn(min = 240.dp, max = 360.dp)
                .clickable(enabled = false) {}
                .then(if (open) Modifier.holdsKeys() else Modifier),
        ) {
            Column(Modifier.padding(8.dp)) { content() }
        }
    }
}

private const val MENU_AHEAD_MS = 3_000L

@Composable
internal fun EditBar(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .framed(FrameLine.Accent, 2.dp, FrameFill.Background)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}
