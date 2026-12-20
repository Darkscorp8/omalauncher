package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.StackItem
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.render.LocalHomeCovered
import kotlinx.coroutines.launch

@Composable
internal fun StackTile(
    item: StackItem,
    focused: Boolean,
    inert: Boolean,
    onActiveChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
    renderMember: @Composable (HomeItem, Modifier, Boolean) -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = item.activeIndex) { item.members.size.coerceAtLeast(1) }

    LaunchedEffect(item.activeIndex, item.members.size) {
        if (item.members.isNotEmpty() && pagerState.currentPage != item.activeIndex) {
            pagerState.scrollToPage(item.activeIndex)
        }
    }

    LaunchedEffect(pagerState, item.id, item.members.size) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            if (page in item.members.indices && page != item.activeIndex) {
                onActiveChanged(page)
            }
        }
    }

    val framed =
        if (focused) {
            modifier.framed(line = FrameLine.Accent, width = 1.5.dp, radius = 16.dp)
        } else {
            modifier
        }

    val homeCovered = LocalHomeCovered.current
    val scope = rememberCoroutineScope()
    var switching by remember { mutableStateOf(false) }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.isScrollInProgress }.collectLatest { scrolling ->
            if (scrolling) {
                switching = true
            } else {
                delay(DOTS_LINGER_MS)
                switching = false
            }
        }
    }
    val dotsShown = switching || focused
    val dotsAlpha by animateFloatAsState(if (dotsShown) 1f else 0f, label = "stack dots")
    Box(framed.fillMaxSize()) {
        if (item.members.isNotEmpty()) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !inert && item.members.size > 1,
                beyondViewportPageCount = 1,
                key = { idx -> item.members.getOrNull(idx)?.key ?: idx },
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                val member = item.members.getOrNull(index) ?: return@HorizontalPager
                val isActive = index == pagerState.currentPage && !pagerState.isScrollInProgress
                val memberCovered = remember(homeCovered, pagerState, index) { { homeCovered() || index != pagerState.currentPage } }
                CompositionLocalProvider(LocalHomeCovered provides memberCovered) {
                    renderMember(member, Modifier.fillMaxSize(), isActive)
                }
            }
        }
        if (item.members.size > 1 && dotsAlpha > 0f) {
            Row(
                Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = dotsAlpha },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (i in item.members.indices) {
                    val active = i == pagerState.currentPage
                    Box(
                        Modifier
                            .clickable(enabled = !inert && dotsShown) { scope.launch { pagerState.animateScrollToPage(i) } }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(if (active) 6.dp else 4.dp)
                                .clip(CircleShape)
                                .background(if (active) Palette.accent else Palette.muted.copy(alpha = 0.55f)),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun StackMemberPicker(
    target: HomeItem,
    runtime: Runtime,
    onPickItem: (HomeItem) -> Unit,
    onPickAndroidWidget: () -> Unit,
    onDismiss: () -> Unit,
) {
    val engine = runtime.widgets
    val candidates =
        remember(target.key, engine.pages, engine.stacks.size, engine.androidWidgets.size, engine.specs.size) {
            engine.pages
                .flatMap(engine::itemsOn)
                .filter { it.key != target.key && it !is StackItem && !it.isFace }
                .map { it to false } +
                engine.offHome().filter { !it.isFace }.map { WidgetItem(it) to true }
        }
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .framed(line = FrameLine.None, fill = FrameFill.Overlay, radius = 0.dp)
            .focusProperties { canFocus = false }
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(min = 240.dp, max = 360.dp)
                .heightIn(max = 460.dp)
                .framed(line = FrameLine.Accent, width = 2.dp, fill = FrameFill.Background, radius = 20.dp)
                .clickable(enabled = false) {}
                .holdsKeys()
                .padding(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.home_stack_pick_title),
                    tone = TextTone.Accent,
                    size = TextSize.Title,
                    modifier = Modifier.weight(1f),
                )
                Button(stringResource(R.string.home_news_close), onClick = onDismiss, variant = ButtonVariant.Text)
            }
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onPickAndroidWidget)
                    .padding(vertical = 8.dp),
            ) {
                Text(stringResource(R.string.home_stack_pick_android), tone = TextTone.Accent, size = TextSize.Item)
            }
            if (candidates.isEmpty()) {
                Text(
                    stringResource(R.string.home_stack_pick_empty),
                    modifier = Modifier.padding(vertical = 10.dp),
                    tone = TextTone.Muted,
                    size = TextSize.Small,
                )
            } else {
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(candidates, key = { it.first.key }) { (candidate, off) ->
                        val label = memberLabel(runtime, candidate).let { if (off) "$it · ${stringResource(R.string.widgets_off_home)}" else it }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPickItem(candidate) }
                                .padding(vertical = 8.dp),
                        ) {
                            BasicText(
                                label,
                                style = Mono.copy(fontSize = TextSize.Item),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun memberLabel(
    runtime: Runtime,
    item: HomeItem,
): String =
    when (item) {
        is WidgetItem -> item.spec.name
        is AndroidWidgetItem -> item.label ?: item.provider.shortClassName.removePrefix(".")
        is Shortcut -> runtime.shortcutLabel(item)
        is Folder -> item.name ?: stringResource(R.string.home_folder)
        is StackItem -> item.id
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StackEditor(
    runtime: Runtime,
    state: LauncherState,
) {
    val id = state.stackEditing ?: return
    val engine = runtime.widgets
    val stack = engine.stacks.firstOrNull { it.id == id }
    LaunchedEffect(stack == null) { if (stack == null) state.stackEditing = null }
    if (stack == null) return
    BackHandler { state.stackEditing = null }
    OverlayPanel(stringResource(R.string.home_stack_edit), { state.stackEditing = null }, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.home_stack_edit_intro), tone = TextTone.Muted, size = TextSize.Small)
            stack.members.forEachIndexed { index, member ->
                key(member.key) {
                    Group(card = true) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            ActionsRow(
                                actions = {
                                    if (index > 0) Button("\u2191", onClick = { engine.moveInStack(id, index, index - 1) }, variant = ButtonVariant.Primary)
                                    if (index < stack.members.lastIndex) Button("\u2193", onClick = { engine.moveInStack(id, index, index + 1) }, variant = ButtonVariant.Primary)
                                },
                            ) {
                                Text(memberLabel(runtime, member), tone = TextTone.Foreground, size = TextSize.Item, verbatim = true)
                            }
                            if (index == stack.activeIndex) Text(stringResource(R.string.home_stack_shown), tone = TextTone.Muted, size = TextSize.Small)
                            FlowRow(Modifier.fillMaxWidth()) {
                                if (index != stack.activeIndex) Button(stringResource(R.string.home_stack_show), onClick = { engine.setStackActive(id, index) }, variant = ButtonVariant.Primary)
                                if (member is AndroidWidgetItem && runtime.androidWidgets.canConfigure(member.id)) {
                                    Button(stringResource(R.string.home_android_widget_configure), onClick = { state.onConfigureAndroidWidget(member) }, variant = ButtonVariant.Primary)
                                }
                                Button(stringResource(R.string.home_stack_unstack), onClick = { engine.unstackMember(id, index) }, variant = ButtonVariant.Text)
                                Button(stringResource(R.string.widgets_take_off), onClick = { engine.removeFromStack(id, index) }, variant = ButtonVariant.Danger)
                            }
                        }
                    }
                }
            }
            Button(stringResource(R.string.home_stack_add), onClick = { state.stackTarget = stack }, variant = ButtonVariant.Primary)
        }
    }
}

private const val DOTS_LINGER_MS = 1_500L
