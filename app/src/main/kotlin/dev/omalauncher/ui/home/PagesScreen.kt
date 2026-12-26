package dev.omalauncher.ui.home

import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.kit.ButtonRow
import dev.omalauncher.ui.kit.bracketsFlush
import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.ui.LocalPanelScrollEnd
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.editWidgetPrompt
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Mark
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.activateKeys
import dev.omalauncher.ui.keyStepped
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.omalauncher.ui.kit.framed

@Composable
internal fun PagesScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onAgent: (title: String, prompt: () -> AgentPrompt) -> Unit,
    onShare: (WidgetSpec) -> Unit,
) {
    val engine = runtime.widgets
    val pages = engine.pages
    val layoutLocked = engine.home.lock.locked
    // One state for good: the handles' gestures outlive compositions.
    var order by remember { mutableStateOf(pages) }
    var dragged by remember { mutableStateOf<Int?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Int, Int>() }
    var removing by remember { mutableStateOf<Int?>(null) }
    val haptics = LocalHapticFeedback.current
    val gap = with(LocalDensity.current) { RowGap.roundToPx() }
    val handles = remember { mutableStateMapOf<Int, FocusRequester>() }
    var grabbed by remember { mutableStateOf<Int?>(null) }
    var follow by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(follow) {
        val i = follow ?: return@LaunchedEffect
        withFrameNanos {}
        engine.pages.getOrNull(i)?.let { handles[it]?.requestFocus() }
        follow = null
    }
    OverlayPanel(stringResource(R.string.pages_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        Text(stringResource(R.string.pages_intro), tone = TextTone.Muted, size = TextSize.Small)
        Spacer(Modifier.height(12.dp))
    // Android can reopen settings on its own after the process died, without home, which starts the engine.
        if (!engine.loaded) {
            LaunchedEffect(Unit) { runtime.start() }
            Text(stringResource(R.string.pages_loading), tone = TextTone.Muted)
            return@OverlayPanel
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(RowGap)) {
            for (page in if (dragged == null) pages else order) {
                key(page) {
                    val handleFocus = remember { FocusRequester() }
                    DisposableEffect(page) {
                        handles[page] = handleFocus
                        onDispose { if (handles[page] === handleFocus) handles.remove(page) }
                    }
                    val lifted = dragged == page || grabbed != null && grabbed == pages.indexOf(page)
                    PageRow(
                        isHome = page == homePageIn(pages, LauncherStyle.homePage),
                        items = engine.itemsOn(page),
                        owner = engine.layout.owner(engine.itemsOn(page)) as? WidgetItem,
                        lifted = lifted,
                        onAgent = onAgent,
                        onShare = onShare,
                        locked = layoutLocked,
                        onRemove = { removing = page },
                        modifier =
                                Modifier
                                    .zIndex(if (lifted) 1f else 0f)
                                    .graphicsLayer { translationY = if (lifted) offset else 0f }
                                    .onSizeChanged { heights[page] = it.height },
                        handle =
                            if (layoutLocked) Modifier else Modifier
                                .focusRequester(handleFocus)
                                .onFocusChanged { if (!it.isFocused && follow == null && grabbed == engine.pages.indexOf(page)) grabbed = null }
                                .onKeyEvent { e ->
                                    val pick = e.key in activateKeys
                                    if (!pick && !(e.key == Key.Escape && grabbed != null)) return@onKeyEvent false
                                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) {
                                        val i = engine.pages.indexOf(page)
                                        grabbed = if (pick && grabbed != i) i else null
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    true
                                }.keyStepped(vertical = true) { by, _ ->
                                    val now = engine.pages
                                    val i = now.indexOf(page)
                                    if (grabbed != i) return@keyStepped false
                                    if (follow != null) return@keyStepped true
                                    val to = i + by
                                    if (i < 0 || to !in now.indices) return@keyStepped false
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    engine.arrangePages(now.toMutableList().apply { add(to, removeAt(i)) })
                                    grabbed = to
                                    follow = to
                                    true
                                }.pointerInput(page) {
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            order = engine.pages
                                            dragged = page
                                            offset = 0f
                                        },
                                        onVerticalDrag = { change, dy ->
                                            change.consume()
                                            offset += dy
                                            val i = order.indexOf(page)
                                            if (i < 0) return@detectVerticalDragGestures
                                            val next = order.getOrNull(i + 1)
                                            val prev = order.getOrNull(i - 1)
                                            val nextHeight = next?.let { heights[it] } ?: 0
                                            val prevHeight = prev?.let { heights[it] } ?: 0
                                            if (next != null && offset > nextHeight / 2f) {
                                                order = order.toMutableList().apply { add(i + 1, removeAt(i)) }
                                                offset -= nextHeight + gap
                                            } else if (prev != null && offset < -prevHeight / 2f) {
                                                order = order.toMutableList().apply { add(i - 1, removeAt(i)) }
                                                offset += prevHeight + gap
                                            }
                                        },
                                        onDragEnd = {
                                            dragged = null
                                            offset = 0f
                                            // Read now, not as composed: the drag outlives the composition it started in.
                                            if (order != engine.pages) engine.arrangePages(order)
                                        },
                                        onDragCancel = {
                                            dragged = null
                                            offset = 0f
                                        },
                                    )
                                },
                    )
                }
            }
        }
    }
    removing?.let { page ->
        val items = engine.itemsOn(page)
        val owner = engine.layout.owner(items) as? WidgetItem
        Confirm(
            title = if (owner != null) stringResource(R.string.pages_remove_named, owner.spec.name) else stringResource(R.string.pages_remove_page),
            message =
                if (owner != null) {
                    stringResource(R.string.pages_remove_face_message)
                } else {
                    stringResource(R.string.pages_remove_tiles_message, pageContents(items))
                },
            onDismiss = { removing = null },
            onConfirm = {
                removing = null
                engine.removePage(page)
            },
            confirm = stringResource(R.string.pages_remove),
            danger = true,
            verbatim = true,
        )
    }
}

private val RowGap = 8.dp

@Composable
private fun pageContents(items: List<HomeItem>): String {
    val widgets = items.filterIsInstance<WidgetItem>().map { it.spec.name }
    val apps = items.sumOf { if (it is Folder) it.apps.size else if (it is WidgetItem) 0 else 1 }
    val appCount = if (apps > 0) pluralStringResource(R.plurals.pages_apps, apps, apps) else null
    return (widgets + listOfNotNull(appCount)).joinToString(", ").ifEmpty { stringResource(R.string.pages_empty) }
}

@Composable
private fun PageRow(
    isHome: Boolean,
    items: List<HomeItem>,
    owner: WidgetItem?,
    lifted: Boolean,
    onAgent: (title: String, prompt: () -> AgentPrompt) -> Unit,
    onShare: (WidgetSpec) -> Unit,
    locked: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier,
    handle: Modifier,
) {
    Row(
        modifier
            .height(IntrinsicSize.Min)
            .framed(
                line = if (lifted) FrameLine.Accent else FrameLine.Border,
                width = if (lifted) 2.dp else 1.dp,
                fill = FrameFill.Background,
                radius = 12.dp,
            )
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(handle.width(56.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Mark("≡", "handle", if (lifted) TextTone.Accent else TextTone.Muted, fontSize = if (LauncherStyle.pixelIcons) 18.sp else 34.sp)
        }
        Spacer(Modifier.width(4.dp))
        Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val spec = owner?.spec
            Row(verticalAlignment = Alignment.Top) {
                BasicText(spec?.name ?: pageContents(items), Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        spec?.error != null -> stringResource(R.string.pages_doesnt_compile)
                        isHome -> stringResource(R.string.pages_home)
                        spec != null -> stringResource(R.string.pages_face)
                        else -> ""
                    },
                    tone = if (spec?.error != null) TextTone.Danger else TextTone.Muted,
                    size = TextSize.Small,
                )
            }
            ButtonRow(Modifier.bracketsFlush(UiLook.current)) {
                if (spec != null) {
                    val editTitle = stringResource(R.string.agent_title_edit, spec.name)
                    Button(stringResource(R.string.pages_edit), onClick = { onAgent(editTitle) { editWidgetPrompt(spec) } }, variant = ButtonVariant.Primary)
                    Button(stringResource(R.string.pages_share), onClick = { onShare(spec) }, variant = ButtonVariant.Primary)
                }
                if (!locked) Button(stringResource(R.string.pages_remove), onClick = onRemove, variant = ButtonVariant.Danger)
            }
        }
    }
}
