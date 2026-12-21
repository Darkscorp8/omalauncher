package dev.omalauncher.ui.bubble

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.voice.PixelBin
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun BubbleLayer(
    bubbles: Bubbles,
    modifier: Modifier = Modifier,
    keepClear: Dp = 0.dp,
) {
    val shown = bubbles.shown(BubbleSurface.Home)
    if (shown.isEmpty()) return
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val slop = LocalViewConfiguration.current.touchSlop
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val sides = shown.map { with(density) { it.entry.side.roundToPx() } }
        val tops = stack(shown.mapIndexed { i, b -> Stacked(sides[i], bubbles.place(b.entry.id)) }, height, with(density) { BubbleSize.GAP.roundToPx() })
        var dragging by remember { mutableStateOf<String?>(null) }
        var overBin by remember { mutableStateOf(false) }
        val bin = with(density) { BubbleSize.BIN.roundToPx() }
        val binX = (width - bin) / 2f
        val binY = (height - bin - with(density) { BIN_GAP.roundToPx() }).toFloat()
        LaunchedEffect(overBin) { if (overBin) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
        if (dragging != null) {
            val grow by animateFloatAsState(if (overBin) 1.25f else 1f, label = "bin")
            PixelBin(
                overBin,
                Modifier
                    .offset { IntOffset(binX.roundToInt(), binY.roundToInt()) }
                    .size(BubbleSize.BIN)
                    .graphicsLayer {
                        scaleX = grow
                        scaleY = grow
                    },
            )
        }
        shown.forEachIndexed { i, b ->
            val id = b.entry.id
            key(id) {
                val spec = b.source.spec(id, BubbleSurface.Home)
                if (spec != null) {
                    val side = sides[i]
                    val room = remember(width, height, side) { BubbleRoom(width, height, side) }
                    val targetX = room.edge(bubbles.place(id).right)
                    val targetY = tops[i]
                    val x = remember { Animatable(targetX) }
                    val y = remember { Animatable(targetY) }
                    val moving = dragging == id
                    LaunchedEffect(targetX, targetY, moving) {
                        if (moving) return@LaunchedEffect
                        launch { x.animateTo(targetX, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow)) }
                        launch { y.animateTo(targetY) }
                    }
                    spec.panel?.let { panel -> BubblePanel(y.value, side, height, keepClear, panel) }
                    val current by rememberUpdatedState(spec)
                    val touch = remember { BubbleTouch(slop) }
                    var pressed by remember { mutableStateOf(false) }
                    Box(
                        Modifier
                            .offset { IntOffset(x.value.roundToInt(), y.value.coerceIn(0f, room.bottom).roundToInt()) }
                            .size(b.entry.side)
                            .semantics {
                                contentDescription = spec.label
                                onClick(spec.tapLabel) {
                                    current.onTap()
                                    true
                                }
                                onLongClick(spec.holdLabel) {
                                    current.onHold()
                                    true
                                }
                            }.pointerInput(id, room) {
                                fun follow(change: PointerInputChange) {
                                    val by = change.positionChange()
                                    change.consume()
                                    val started = !touch.dragging
                                    val (nx, ny) = touch.move(by.x, by.y) ?: return
                                    if (started) {
                                        dragging = id
                                        pressed = false
                                    }
                                    val cx = nx.coerceIn(room.left, room.right)
                                    val cy = ny.coerceIn(0f, room.bottom)
                                    scope.launch {
                                        x.snapTo(cx)
                                        y.snapTo(cy)
                                    }
                                    overBin = room.reaches(cx, cy, binX + bin / 2f, binY + bin / 2f)
                                }
                                awaitEachGesture {
                                    val first = awaitFirstDown()
                                    first.consume()
                                    touch.down(x.value, y.value)
                                    pressed = true
                                    val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { untilUpOrDrag(first.id, touch, ::follow) }
                                    if (released == null && touch.hold()) {
                                        pressed = false
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        current.onHold()
                                    }
                                    if (released != true) untilUp(first.id, ::follow)
                                    pressed = false
                                    when (touch.up()) {
                                        BubbleRelease.Tapped -> current.onTap()
                                        BubbleRelease.Dragged -> {
                                            val drop = overBin
                                            overBin = false
                                            dragging = null
                                            if (drop) current.onDrop() else bubbles.settle(id, room.place(x.value, y.value))
                                        }
                                        BubbleRelease.Held, BubbleRelease.Cancelled -> Unit
                                    }
                                }
                            },
                    ) {
                        spec.face(pressed)
                    }
                }
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.untilUpOrDrag(
    pointer: PointerId,
    touch: BubbleTouch,
    follow: (PointerInputChange) -> Unit,
): Boolean {
    var released: Boolean? = null
    while (released == null) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == pointer }
        if (change == null || !change.pressed) {
            change?.consume()
            released = true
        } else {
            follow(change)
            if (touch.dragging) released = false
        }
    }
    return released
}

private suspend fun AwaitPointerEventScope.untilUp(
    pointer: PointerId,
    follow: (PointerInputChange) -> Unit,
) {
    var up = false
    while (!up) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == pointer }
        if (change == null || !change.pressed) {
            change?.consume()
            up = true
        } else {
            follow(change)
        }
    }
}

@Composable
private fun BubblePanel(
    bubbleTop: Float,
    side: Int,
    layerHeight: Int,
    keepClear: Dp,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().imePadding().padding(bottom = keepClear)) {
        val margin = with(density) { PANEL_MARGIN.toPx() }
        val gap = with(density) { BubbleSize.GAP.toPx() }
        val tall = minOf(constraints.maxHeight * PANEL_SHARE, with(density) { PANEL_MAX.toPx() })
        val below = bubbleTop + side / 2f < layerHeight / 2f
        val wanted = if (below) bubbleTop + side + gap else bubbleTop - gap - tall
        val top = wanted.coerceIn(0f, (constraints.maxHeight - tall).coerceAtLeast(0f))
        Box(
            Modifier
                .offset { IntOffset(margin.roundToInt(), top.roundToInt()) }
                .width(with(density) { (constraints.maxWidth - 2 * margin).coerceAtLeast(0f).toDp() })
                .height(with(density) { tall.toDp() }),
        ) {
            content()
        }
    }
}

internal val BIN_GAP = 24.dp
private val PANEL_MARGIN = 12.dp
private val PANEL_MAX = 420.dp
private const val PANEL_SHARE = 0.5f
