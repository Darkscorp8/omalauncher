package dev.omalauncher.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.newOwlPrompt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.SettingsPage
import dev.omalauncher.ui.settings.ThemeStrip

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditBar(content: @Composable () -> Unit) {
    FlowRow(
        Modifier
            .frame(2.dp, Palette.accent, Palette.background)
            .padding(horizontal = 4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
internal fun EditAction(
    label: String,
    color: androidx.compose.ui.graphics.Color = Palette.foreground,
    onClick: () -> Unit,
) {
    Box(Modifier.clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp)) {
        BasicText(label, style = Mono.copy(color = color, fontSize = TextSize.Body), softWrap = false)
    }
}

@Composable
internal fun VoiceEditAction(onClick: () -> Unit) {
    val label = stringResource(R.string.home_edit_by_voice)
    Box(
        Modifier
            .clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) { VoiceIcon(Palette.foreground) }
}

@OptIn(ExperimentalLayoutApi::class)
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
    val engine = runtime.widgets
    val agent = runtime.agents.default
    val linux = linuxPhase(runtime) == LinuxPhase.Installed
    val scope = rememberCoroutineScope()

    fun pickTheme(theme: dev.omalauncher.theme.BundledTheme) {
        runtime.themes.pick(theme)
        scope.launch {
            if (runtime.themes.complete) runtime.themes.applyPicked() else runtime.themes.fetchPicked()
            runtime.systemWallpaper.push(runtime.themes.background, replaceLive = false)
        }
    }
    Menu(open, onDismiss = { state.homeMenuOpen = false }) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp, top = 10.dp)) {
                BasicText(createWithLabel(agent?.name), style = Mono.copy(fontSize = TextSize.Item))
                FlowRow(Modifier.offset(x = (-8).dp)) {
                    val kinds: List<Triple<Int, Int, () -> AgentPrompt>> =
                        listOf(
                            Triple(R.string.home_create_widget, R.string.agent_title_new_widget) { newOwlPrompt(OwlKind.Widget) },
                            Triple(R.string.home_create_app, R.string.agent_title_new_app) { newOwlPrompt(OwlKind.App) },
                            Triple(R.string.home_create_panel, R.string.agent_title_new_panel) { newOwlPrompt(OwlKind.Panel) },
                            Triple(R.string.home_create_wallpaper, R.string.agent_title_new_wallpaper) { newOwlPrompt(OwlKind.Wallpaper) },
                        )
                    for ((title, agentTitle, command) in kinds) {
                        val windowTitle = stringResource(agentTitle)
                        BracketAction(stringResource(title), Palette.accent) {
                            state.homeMenuOpen = false
                            runtime.whenLinux({ state.withAgent(runtime, windowTitle, command) }, unavailable = { state.show(SettingsPage.Linux) })
                        }
                    }
                }
            }
            SettingsButton(runtime) {
                state.homeMenuOpen = false
                state.show()
            }
        }
        MenuItem(stringResource(R.string.home_browse_store)) {
            state.homeMenuOpen = false
            state.show(SettingsPage.Store)
        }
        val activeWorkspace = runtime.workspaces.active()
        MenuItem("${stringResource(R.string.home_workspaces)} (${activeWorkspace.name})") {
            state.homeMenuOpen = false
            state.show(SettingsPage.Workspaces)
        }
        val lock = engine.home.lock
        if (!lock.locked) {
            MenuItem(stringResource(R.string.home_android_widgets)) {
                state.homeMenuOpen = false
                state.pickingAndroidWidget = true
            }
        }
        for (spec in engine.hiddenTemporary()) {
            MenuItem(stringResource(R.string.home_temporary_show, spec.name)) {
                state.homeMenuOpen = false
                state.choosingTemporary = spec
            }
        }
        if (!lock.locked) {
            MenuItem(stringResource(R.string.home_undo_edit)) {
                state.homeMenuOpen = false
                engine.home.undo()
            }
            MenuItem(stringResource(R.string.home_redo_edit)) {
                state.homeMenuOpen = false
                engine.home.redo()
            }
        }
        MenuItem(stringResource(if (lock.locked) R.string.home_unlock else R.string.home_lock)) {
            state.homeMenuOpen = false
            state.editing = null
            lock.set(!lock.locked)
        }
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
}

@Composable
private fun Menu(
    open: Boolean,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .placedWhile { open }
            .fillMaxSize()
            .background(Palette.overlay)
            .focusProperties { canFocus = false }
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(min = 240.dp, max = 360.dp)
                .frame(2.dp, Palette.accent, Palette.background, radius = 20.dp)
                .clickable(enabled = false) {}
                .then(if (open) Modifier.holdsKeys() else Modifier)
                .padding(8.dp),
        ) { content() }
    }
}

@Composable
private fun MenuItem(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) { BasicText(label, style = Mono.copy(fontSize = TextSize.Item)) }
}

private const val MENU_AHEAD_MS = 3_000L
