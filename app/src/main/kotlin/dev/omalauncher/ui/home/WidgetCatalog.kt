package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.Segments
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.StackItem
import dev.omalauncher.widgets.WidgetSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun WidgetCatalog(
    runtime: Runtime,
    state: LauncherState,
) {
    if (!state.catalogOpen) return
    BackHandler { state.catalogOpen = false }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val locked = runtime.widgets.home.lock.locked
    OverlayPanel(
        stringResource(R.string.widgets_title),
        { state.catalogOpen = false },
        actions = { BracketAction(stringResource(R.string.home_browse_store), Palette.accent) { state.show(SettingsPage.Store) } },
        contentWidth = ReadingWidth,
        scrollsUnderBars = true,
    ) {
        Segments(listOf(stringResource(R.string.widgets_tab_launcher), stringResource(R.string.widgets_tab_android)), tab) { tab = it }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 8.dp).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tab == 0) LauncherTab(runtime, state, locked) else AndroidTab(runtime, state, locked)
        }
    }
}

@Composable
private fun LauncherTab(
    runtime: Runtime,
    state: LauncherState,
    locked: Boolean,
) {
    val engine = runtime.widgets
    val specs = engine.specs.filter { engine.isHomeKind(it) && !engine.isTerminal(it) }.sortedBy { it.name.lowercase() }
    val elsewhere by produceState(emptyMap<String, List<String>>(), engine.layout.pageStamp) { value = withContext(Dispatchers.IO) { otherWorkspaces(runtime) } }
    LaunchedEffect(Unit) { engine.markets.forEach { it.refreshIfStale() } }
    var deleting by remember { mutableStateOf<WidgetSpec?>(null) }
    val small = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)
    BasicText(stringResource(R.string.widgets_intro), style = small)
    if (specs.isEmpty()) BasicText(stringResource(R.string.widgets_none), style = small)
    for (spec in specs) {
        val name = spec.file.name
        val market = engine.markets.firstOrNull { it.installedFrom(name) }
        val update = market?.entryFor(name)?.takeIf(market::hasUpdate)
        val off = engine.isOffHome(spec)
        val temporary = engine.isShownTemporary(spec)
        val details =
            listOfNotNull(
                standing(engine.homePageOf(spec), engine.layout.page(name, Screen.MAIN) == null, off, temporary),
                market?.let { stringResource(R.string.widgets_from_store) },
                elsewhere[name]?.let { stringResource(R.string.widgets_in_workspaces, it.joinToString(", ")) },
            )
        Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ActionsRow(
                actions = {
                    if (update != null) BracketAction(stringResource(R.string.widgets_update), Palette.accent) { state.show(SettingsPage.Store) }
                    if (!locked) {
                        if (off || temporary) BracketAction(stringResource(R.string.widgets_place), Palette.accent) { engine.placeOnHome(spec, if (spec.isFace) engine.newFacePage() else state.currentPage) }
                        if (off && engine.canBeTemporary(spec)) BracketAction(stringResource(R.string.widgets_show_for_a_while), Palette.accent) { state.choosingTemporary = spec }
                        if (!off && !temporary && !spec.isFace) BracketAction(stringResource(R.string.home_look), Palette.accent) { state.lookEditing = engine.stackOf(name)?.key ?: name }
                        if (!off) BracketAction(stringResource(R.string.widgets_take_off), Palette.muted) { engine.takeOffHome(spec) }
                        BracketAction(stringResource(R.string.widgets_delete), Palette.red) { deleting = spec }
                    }
                },
            ) {
                BasicText(spec.name, style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Item))
            }
            BasicText(details.joinToString(" · "), style = small)
        }
    }
    deleting?.let { spec ->
        ConfirmDialog(
            title = stringResource(R.string.widgets_delete_title, spec.name),
            message = stringResource(R.string.widgets_delete_message),
            confirm = stringResource(R.string.widgets_delete),
            onDismiss = { deleting = null },
        ) {
            engine.removeWidget(spec)
            deleting = null
        }
    }
}

@Composable
private fun standing(
    page: Int?,
    stacked: Boolean,
    off: Boolean,
    temporary: Boolean,
): String =
    when {
        temporary -> stringResource(R.string.widgets_for_a_while)
        off || page == null -> stringResource(R.string.widgets_off_home)
        stacked -> stringResource(R.string.widgets_in_stack, page)
        else -> stringResource(R.string.widgets_on_page, page)
    }

@Composable
private fun AndroidTab(
    runtime: Runtime,
    state: LauncherState,
    locked: Boolean,
) {
    val engine = runtime.widgets
    val placed = engine.placedAndroidWidgets()
    val small = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)
    if (placed.isEmpty()) BasicText(stringResource(R.string.widgets_android_none), style = small)
    for ((item, stack) in placed) AndroidWidgetCard(runtime, state, item, stack, locked)
    if (!locked) BracketAction(stringResource(R.string.widgets_android_add), Palette.accent) { state.pickingAndroidWidget = true }
}

@Composable
private fun AndroidWidgetCard(
    runtime: Runtime,
    state: LauncherState,
    item: AndroidWidgetItem,
    stack: StackItem?,
    locked: Boolean,
) {
    val label = item.label ?: item.provider.shortClassName.removePrefix(".")
    Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ActionsRow(
            actions = {
                if (runtime.androidWidgets.canConfigure(item.id)) {
                    BracketAction(stringResource(R.string.home_android_widget_configure), Palette.accent) {
                        state.catalogOpen = false
                        state.onConfigureAndroidWidget(item)
                    }
                }
                if (!locked) {
                    BracketAction(stringResource(R.string.home_look), Palette.accent) { state.lookEditing = stack?.key ?: item.key }
                    BracketAction(stringResource(R.string.widgets_take_off), Palette.muted) { runtime.widgets.takeOffHome(item) }
                }
            },
        ) {
            BasicText(label, style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Item))
        }
        BasicText(
            listOf(item.provider.packageName, if (stack != null) stringResource(R.string.widgets_in_stack, stack.page) else stringResource(R.string.widgets_on_page, item.page)).joinToString(" · "),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
    }
}

private fun otherWorkspaces(runtime: Runtime): Map<String, List<String>> {
    val active = runtime.workspaces.active().id
    val out = LinkedHashMap<String, MutableList<String>>()
    for (ws in runtime.workspaces.list()) {
        if (ws.id == active) continue
        val preview = runtime.workspaces.preview(ws.id, "") ?: continue
        for (file in preview.widgets) out.getOrPut(file) { ArrayList() } += ws.name
    }
    return out
}
