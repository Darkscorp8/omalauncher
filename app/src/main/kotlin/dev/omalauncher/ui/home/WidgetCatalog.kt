package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.kit.Segmented
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.FileImage
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.MarketSource
import dev.omalauncher.widgets.MarketFileIndex
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.StackItem
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.android.AndroidWidgetProvider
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
        actions = { Button(stringResource(R.string.home_browse_store), onClick = { state.show(SettingsPage.Store) }, variant = ButtonVariant.Primary) },
        contentWidth = ReadingWidth,
        scrollsUnderBars = true,
    ) {
        Segmented(listOf(stringResource(R.string.widgets_tab_launcher), stringResource(R.string.widgets_tab_android)), tab, onSelect = { tab = it })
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
    val marketFiles = if (specs.isEmpty()) emptyList() else engine.markets.mapNotNull { market ->
        val installed = market.installed.toMap()
        if (installed.isEmpty()) null else market to MarketFileIndex(installed, market.entries)
    }
    val elsewhere by produceState(emptyMap<String, List<String>>(), engine.layout.pageStamp) { value = withContext(Dispatchers.IO) { otherWorkspaces(runtime) } }
    LaunchedEffect(Unit) { engine.markets.forEach { it.refreshIfStale() } }
    var deleting by remember { mutableStateOf<WidgetSpec?>(null) }
    val small = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)
    Text(stringResource(R.string.widgets_intro), tone = TextTone.Muted, size = TextSize.Small)
    if (specs.isEmpty()) Text(stringResource(R.string.widgets_none), tone = TextTone.Muted, size = TextSize.Small)
    for (spec in specs) {
        val name = spec.file.name
        val fromMarket = marketFiles.firstOrNull { (_, files) -> files.installedFrom(name) }
        val update = fromMarket?.let { (market, files) -> files.entryFor(name)?.takeIf(market::hasUpdate) }
        val off = engine.isOffHome(spec)
        val temporary = engine.isShownTemporary(spec)
        val details =
            listOfNotNull(
                standing(engine.homePageOf(spec), engine.layout.page(name, Screen.MAIN) == null, off, temporary),
                fromMarket?.let { (_, files) -> files.sourceOf(name)?.let { at -> MarketSource(at).host } ?: stringResource(R.string.widgets_from_store) },
                elsewhere[name]?.let { stringResource(R.string.widgets_in_workspaces, it.joinToString(", ")) },
            )
        val picture = engine.previewOf(spec)
        val drawn by produceState(false, picture) { value = withContext(Dispatchers.IO) { picture.isFile } }
        Pictured(if (drawn) { { FileImage(picture, it, ContentScale.Fit) } } else null) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ActionsRow(
                    actions = {
                        if (update != null) Button(stringResource(R.string.widgets_update), onClick = { state.show(SettingsPage.Store) }, variant = ButtonVariant.Primary)
                        if (!locked) {
                            if (off || temporary) Button(stringResource(R.string.widgets_place), onClick = { engine.placeOnHome(spec, if (spec.isFace) engine.newFacePage() else state.currentPage) }, variant = ButtonVariant.Primary)
                            if (off && engine.canBeTemporary(spec)) Button(stringResource(R.string.widgets_show_for_a_while), onClick = { state.choosingTemporary = spec }, variant = ButtonVariant.Primary)
                            if (!off && !temporary && !spec.isFace) Button(stringResource(R.string.home_look), onClick = { state.lookEditing = engine.stackOf(name)?.key ?: name }, variant = ButtonVariant.Primary)
                            if (!off) Button(stringResource(R.string.widgets_take_off), onClick = { engine.takeOffHome(spec) }, variant = ButtonVariant.Text)
                            Button(stringResource(R.string.widgets_delete), onClick = { deleting = spec }, variant = ButtonVariant.Danger)
                        }
                    },
                ) {
                    Text(spec.name, tone = TextTone.Foreground, size = TextSize.Item, verbatim = true)
                }
                BasicText(details.joinToString(" · "), style = small)
            }
        }
    }
    deleting?.let { spec ->
        Confirm(
            title = stringResource(R.string.widgets_delete_title, spec.name),
            message = stringResource(R.string.widgets_delete_message),
            confirm = stringResource(R.string.widgets_delete),
            onDismiss = { deleting = null },
            onConfirm = {
                engine.removeWidget(spec)
                deleting = null
            },
            danger = true,
            verbatim = true,
        )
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
    if (placed.isEmpty()) Text(stringResource(R.string.widgets_android_none), tone = TextTone.Muted, size = TextSize.Small)
    for ((item, stack) in placed) AndroidWidgetCard(runtime, state, item, stack, locked)
    if (!locked) Button(stringResource(R.string.widgets_android_add), onClick = { state.pickingAndroidWidget = true }, variant = ButtonVariant.Primary)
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
    val provider by produceState<AndroidWidgetProvider?>(null, item.provider, item.profile) {
        value = withContext(Dispatchers.IO) { runtime.androidWidgets.provider(item.provider, item.profile) }
    }
    Pictured(provider?.let { widget -> { AndroidWidgetPreview(runtime.androidWidgets, widget, it) } }) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ActionsRow(
                actions = {
                    if (runtime.androidWidgets.canConfigure(item.id)) {
                        Button(
                            stringResource(R.string.home_android_widget_configure),
                            onClick = {
                                state.catalogOpen = false
                                state.onConfigureAndroidWidget(item)
                            },
                            variant = ButtonVariant.Primary,
                        )
                    }
                    if (!locked) {
                        Button(stringResource(R.string.home_look), onClick = { state.lookEditing = stack?.key ?: item.key }, variant = ButtonVariant.Primary)
                        Button(stringResource(R.string.widgets_take_off), onClick = { runtime.widgets.takeOffHome(item) }, variant = ButtonVariant.Text)
                    }
                },
            ) {
                Text(label, tone = TextTone.Foreground, size = TextSize.Item, verbatim = true)
            }
            Text(
                listOf(provider?.appLabel ?: item.provider.packageName, if (stack != null) stringResource(R.string.widgets_in_stack, stack.page) else stringResource(R.string.widgets_on_page, item.page)).joinToString(" · "),
                tone = TextTone.Muted,
                size = TextSize.Small,
                verbatim = true,
            )
        }
    }
}

@Composable
private fun Pictured(
    picture: (@Composable (Modifier) -> Unit)?,
    content: @Composable () -> Unit,
) = Group(card = true) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        picture?.invoke(Modifier.size(PictureSize))
        Box(Modifier.weight(1f)) { content() }
    }
}

private val PictureSize = 88.dp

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
