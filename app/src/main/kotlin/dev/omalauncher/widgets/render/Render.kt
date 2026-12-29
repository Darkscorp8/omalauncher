package dev.omalauncher.widgets.render

import android.os.Build
import android.os.SystemClock
import android.view.Display
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.PressGestureScope
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.modifier.modifierLocalConsumer
import androidx.compose.ui.modifier.modifierLocalOf
import androidx.compose.ui.modifier.modifierLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.omalauncher.App
import dev.omalauncher.R
import dev.omalauncher.graphics.PixelPainter
import dev.omalauncher.system.DragGrantHandle
import dev.omalauncher.system.DropItem
import dev.omalauncher.system.DropProposal
import dev.omalauncher.system.DropTargetKind
import dev.omalauncher.system.DropTargetSpec
import dev.omalauncher.system.traced
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.CornerMaskOverlap
import dev.omalauncher.ui.DropPreviewDialog
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LocalScreenShape
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.NerdSymbols
import dev.omalauncher.ui.RepeatDelay
import dev.omalauncher.ui.RepeatInterval
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.activateKeys
import dev.omalauncher.ui.androidDropTarget
import dev.omalauncher.ui.dropTargetHighlight
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.home.TerminalTiles
import dev.omalauncher.ui.keyActivated
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.SectionHeader
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.screenRing
import dev.omalauncher.widgets.lang.Action
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.Env
import dev.omalauncher.widgets.lang.Gradient
import dev.omalauncher.widgets.lang.KeyedListDiffer
import dev.omalauncher.widgets.lang.KeyedListSnapshot
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.MAX_FPS
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.lang.num
import dev.omalauncher.widgets.lang.text
import dev.omalauncher.widgets.lang.textOrNull
import dev.omalauncher.widgets.runtime.MainTurnLimit
import dev.omalauncher.widgets.runtime.OwlProfiler
import dev.omalauncher.widgets.runtime.PicturePainter
import dev.omalauncher.widgets.runtime.RasterPainter
import dev.omalauncher.widgets.runtime.SampleKind
import dev.omalauncher.widgets.runtime.WidgetImage
import dev.omalauncher.widgets.runtime.WidgetInstance
import dev.omalauncher.widgets.runtime.drawAnimated
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

val LocalHomeCovered = staticCompositionLocalOf<() -> Boolean> { { false } }

private val LocalScreenHidden = staticCompositionLocalOf<() -> Boolean> { { false } }

val LocalInputFocus = staticCompositionLocalOf { false }

/** A menu's window takes focus, which hides the keyboard. */
val LocalMenuOpened = staticCompositionLocalOf<() -> Unit> { {} }

val LocalHomeTiles = staticCompositionLocalOf<TerminalTiles?> { null }

internal val LocalForKey = staticCompositionLocalOf<String?> { null }

internal val LocalForRowFocus = staticCompositionLocalOf<((Boolean) -> Unit)?> { null }

internal fun rowNodeKey(
    inst: WidgetInstance,
    node: WNode,
    forKey: String?,
): String? {
    val base = inst.nodeKey(node) ?: return null
    return if (forKey != null) "$base[$forKey]" else base
}

@Composable
fun WidgetContent(
    inst: WidgetInstance,
    modifier: Modifier = Modifier,
    cells: Pair<Int, Int>? = null,
    insets: WindowInsets? = null,
) {
    val program = inst.program
    if (inst.stopped) return StoppedWidget(inst, if (insets != null) modifier.windowInsetsPadding(insets) else modifier)
    SideEffect { inst.setTile(cells?.first, cells?.second, null, null) }
    ScreenRadius(inst)
    val density = LocalDensity.current.density
    val homeCovered = LocalHomeCovered.current
    val covered = remember(inst, homeCovered) { { homeCovered() || inst.screenShowing } }
    if (program.animated) FrameClock(inst, covered)
    val bg = program.background
    OwnDirection(program.rtl) {
        Box(modifier, propagateMinConstraints = true) {
            Column(
                Modifier
                    .onSizeChanged { inst.setTile(null, null, (it.width / density).toDouble(), (it.height / density).toDouble()) }
                    .then(
                        if (bg != null) {
                            Modifier.drawBehind {
                                when (val v = inst.eval(bg, inst.root, "background")) {
                                    is Gradient -> if (program.level >= 10) drawRect(backgroundBrush(v, size, inst))
                                    else -> Builtins.argb(v, inst)?.let { drawRect(Color(it)) }
                                }
                            }
                        } else {
                            Modifier
                        },
                    )
                    .then(if (insets != null) Modifier.windowInsetsPadding(insets) else Modifier)
                    .padding(inset(program.padding))
                    .layout { measurable, constraints ->
                        if (!OwlProfiler.enabled) {
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                        } else {
                            val started = System.nanoTime()
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, placeable.height) {
                                placeable.place(0, 0)
                                OwlProfiler.recordDuration(program.name, program.sourceDigest, SampleKind.LAYOUT, null, null, System.nanoTime() - started)
                            }
                        }
                    },
            ) {
                CompositionLocalProvider(LocalLongPress provides program.isFace, LocalRipple provides program.isFace) {
                    Nodes(program.root, inst.root, inst, this)
                }
            }
            AccessRequest(inst, Modifier.align(Alignment.BottomCenter).wrapContentHeight(Alignment.Bottom))
        }
    }
}

@Composable
private fun StoppedWidget(
    inst: WidgetInstance,
    modifier: Modifier,
) = LauncherDirection {
    Column(modifier.verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(inst.program.name, tone = TextTone.Danger, verbatim = true)
        Note(MainTurnLimit.MESSAGE, verbatim = true)
        if (inst.program.kind != OwlKind.Wallpaper) Button(stringResource(R.string.home_retry), onClick = { inst.resume() })
    }
}

@Composable
fun WallpaperContent(inst: WidgetInstance) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        inst.setScreen(maxWidth.value.toDouble(), maxHeight.value.toDouble())
        CompositionLocalProvider(LocalAccessRequests provides null) { WidgetContent(inst, Modifier.fillMaxSize()) }
    }
}

@Composable
private fun ScreenRadius(inst: WidgetInstance) {
    val dp = with(LocalDensity.current) { LocalScreenShape.current.radius.toDp().value.toDouble() }
    SideEffect { inst.setScreenRadius(dp) }
}

@Composable
private fun OwnDirection(
    rtl: Boolean,
    content: @Composable () -> Unit,
) = CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr, content = content)

val LocalLongPress = staticCompositionLocalOf { false }

private val LocalRipple = staticCompositionLocalOf { false }

private val LocalHug = staticCompositionLocalOf { false }

/** Since owl 11; before, a Column's first Text took all the width the Row had left. */
internal fun columnHugs(
    level: Int,
    sized: Boolean,
    inRow: Boolean,
    inHuggingColumn: Boolean,
) = level >= 11 && !sized && (inRow || inHuggingColumn)

class LongPressClaim {
    @Volatile var at = 0L
        private set

    fun claim() {
        at = android.os.SystemClock.uptimeMillis()
    }
}

val LocalLongPressClaim = staticCompositionLocalOf<LongPressClaim?> { null }

private class LongPressTarget(
    val run: (Offset) -> Unit,
) {
    var coordinates: LayoutCoordinates? = null

    fun runFrom(
        child: LayoutCoordinates?,
        at: Offset,
    ) {
        val own = coordinates?.takeIf { it.isAttached } ?: return
        if (child?.isAttached == true) run(own.localPositionOf(child, at))
    }
}

private class PlacedAt {
    var coordinates: LayoutCoordinates? = null
}

private val ParentLongPress = modifierLocalOf<LongPressTarget?> { null }

internal val WidgetMono get() = Mono.copy(fontFamily = LauncherStyle.font, fontSize = WIDGET_TEXT_SIZE, textAlign = TextAlign.Unspecified)

private val WIDGET_TEXT_SIZE = 13.sp

@Composable
fun WidgetScreen(
    inst: WidgetInstance,
    modifier: Modifier = Modifier,
    hidden: () -> Boolean = { false },
) {
    DisposableEffect(inst) {
        inst.screenMounted(true)
        onDispose { inst.screenMounted(false) }
    }
    CompositionLocalProvider(LocalScreenHidden provides hidden) { ScreenNodes(inst, modifier, Modifier.fillMaxSize(), ripple = true) }
}

@Composable
fun WidgetKeybar(
    inst: WidgetInstance,
    modifier: Modifier = Modifier,
) = ScreenNodes(inst, modifier, Modifier.fillMaxWidth(), ripple = false, keys = true)

@Composable
fun WidgetStrip(
    inst: WidgetInstance,
    vertical: Boolean,
    modifier: Modifier = Modifier,
) = ScreenNodes(inst, modifier, if (vertical) Modifier.fillMaxHeight() else Modifier.fillMaxWidth(), ripple = true)

@Composable
private fun ScreenNodes(
    inst: WidgetInstance,
    modifier: Modifier,
    column: Modifier,
    ripple: Boolean,
    keys: Boolean = false,
) {
    val nodes = inst.program.screen ?: return
    if (inst.stopped) return StoppedWidget(inst, modifier)
    ScreenRadius(inst)
    if (inst.program.animated) FrameClock(inst, LocalScreenHidden.current)
    OwnDirection(inst.program.rtl && !keys) {
        BoxWithConstraints(modifier) {
            inst.setScreen(maxWidth.value.toDouble(), maxHeight.value.toDouble())
            Column(column) {
                CompositionLocalProvider(LocalLongPress provides true, LocalRipple provides ripple) {
                    Nodes(nodes, inst.root, inst, this)
                }
            }
            AccessRequest(inst, Modifier.align(Alignment.TopCenter))
        }
    }
}

private class WidgetFrameTarget(
    private val inst: WidgetInstance,
) : FrameTarget {
    override val runsEachFrame: Boolean get() = inst.runsEachFrame
    override val slow: Boolean get() = inst.slow
    override var timeRead: Boolean
        get() = inst.timeRead
        set(value) {
            inst.timeRead = value
        }

    var rate = inst.frameRate()

    override fun frameRate(): Double = rate

    override fun startClock(systemNanos: Long) = inst.startClock(systemNanos)

    override fun holdClock() = inst.holdClock()

    override fun onFrame(
        timeSeconds: Double,
        dtSeconds: Double,
    ) {
        inst.time = timeSeconds
        traced("widget.frame") { inst.frame(dtSeconds) }
    }
}

/** On a 120 Hz screen, twice [MAX_FPS] costs twice the battery for motion that looks the same. */
@Composable
private fun FrameClock(
    inst: WidgetInstance,
    covered: () -> Boolean,
) {
    val view = LocalView.current
    val display = view.display
    val displayId = display?.displayId ?: Display.DEFAULT_DISPLAY
    val refreshHz = display?.refreshRate ?: 60f
    LaunchedEffect(inst, covered, displayId) {
        val clock = coroutineContext[MonotonicFrameClock] ?: return@LaunchedEffect
        val target = WidgetFrameTarget(inst)
        val consumer = FrameConsumer(target, covered)
        val lease = DisplayFrameCoordinators.acquire(displayId, clock, refreshHz)
        val coordinator = lease.coordinator
        fun updateRate(rate: Double) {
            if (target.rate == rate) return
            target.rate = rate
            coordinator.targetRateChanged(consumer)
        }
        try {
            launch { snapshotFlow { inst.frameRate() }.collect { updateRate(it) } }
            while (true) {
                if (covered()) {
                    coordinator.unregister(consumer)
                    snapshotFlow { covered() }.first { !it }
                }
                if (consumer.unread >= 3 && !inst.runsEachFrame) {
                    coordinator.unregister(consumer)
                    inst.awaitTimeRead()
                    consumer.unread = 0
                }
                if (inst.standsStill) {
                    coordinator.unregister(consumer)
                    snapshotFlow { inst.standsStill }.first { !it }
                    updateRate(inst.frameRate())
                }
                suspendCancellableCoroutine<Unit> { cont ->
                    consumer.onPark = {
                        if (cont.isActive) cont.resume(Unit)
                    }
                    coordinator.register(consumer)
                }
            }
        } finally {
            consumer.onPark = null
            coordinator.unregister(consumer)
            lease.close()
        }
    }
}

@Composable
private fun Nodes(
    nodes: List<WNode>,
    env: Env,
    inst: WidgetInstance,
    parent: Any?,
) {
    for (node in nodes) Node(node, env, inst, parent)
}

@Composable
private fun Node(
    node: WNode,
    env: Env,
    inst: WidgetInstance,
    parent: Any?,
) {
    when (node) {
        is WNode.Element -> Element(node, env, inst, parent)
        is WNode.If -> {
            val cond by remember(node, env) { derivedStateOf { inst.eval(node.cond, env, "if").truthy } }
            Nodes(if (cond) node.then else node.orElse, env, inst, parent)
        }
        is WNode.For -> {
            val outerForKey = LocalForKey.current
            val forPrefix = inst.nodeKey(node)
            val focusManager = LocalFocusManager.current
            val focusedRow = remember(node, env) { arrayOfNulls<String>(1) }
            val list by remember(node, env) { derivedStateOf(structuralEqualityPolicy()) { inst.eval(node.list, env, "for") } }
            val holder = remember(node, env) { arrayOfNulls<KeyedListSnapshot>(1) }
            val diff by remember(node, env) {
                derivedStateOf {
                    val items = Builtins.iterable(list)
                    if (node.key == null) {
                        val raw = List(items.size) { it.toString() }
                        dev.omalauncher.widgets.lang.DiffResult(
                            dev.omalauncher.widgets.lang.DiffKind.REPLACE,
                            KeyedListSnapshot(items, raw, raw, null),
                            emptySet(),
                        )
                    } else {
                        KeyedListDiffer.update(
                            holder[0],
                            items,
                            node.keyPurity,
                            "",
                        ) { i, v -> inst.eval(node.key!!, env.child(v, Num(i.toDouble())), "for key").toString() }.also {
                            holder[0] = it.snapshot
                        }
                    }
                }
            }
            LaunchedEffect(diff) {
                if (diff.removedKeys.isNotEmpty()) {
                    if (forPrefix != null) inst.releaseForRows(forPrefix, diff.removedKeys)
                    val cur = focusedRow[0]
                    if (cur != null && cur in diff.removedKeys) {
                        focusedRow[0] = null
                        focusManager.clearFocus()
                    }
                }
            }
            val snapshot = diff.snapshot
            snapshot.items.forEachIndexed { i, v ->
                val rk = snapshot.resolvedKeys[i]
                val scopedKey = outerForKey?.let { "$it/$rk" } ?: rk
                key(rk) {
                    val item = rememberUpdatedState(v)
                    val index = rememberUpdatedState(i)
                    val child = remember(env) { env.childLazy(arrayOf<() -> Value>({ item.value }, { Num(index.value.toDouble()) })) }
                    CompositionLocalProvider(
                        LocalForKey provides scopedKey,
                        LocalForRowFocus provides { hasFocus ->
                            if (hasFocus) focusedRow[0] = rk else if (focusedRow[0] == rk) focusedRow[0] = null
                        },
                    ) {
                        Nodes(node.body, child, inst, parent)
                    }
                }
            }
        }
        is WNode.Lets -> {
            val frame =
                remember(node, env) {
                    lateinit var f: Env
                    val states = node.values.map { ev -> derivedStateOf(structuralEqualityPolicy()) { inst.eval(ev, f, "let") } }
                    f = env.childLazy(Array(states.size) { i -> { states[i].value } })
                    f
                }
            Nodes(node.children, frame, inst, parent)
        }
        is WNode.Use -> {
            val inner =
                remember(node, env) {
                    val where = "${node.component} parameter"
                    Env(inst, inst.root, Array(node.args.size) { i -> { inst.eval(node.args[i], env, where) } }, node.callSite)
                }
            if (node.wrapper.isEmpty()) {
                Nodes(node.body, inner, inst, parent)
            } else {
                val wrapper = remember(node) { WNode.Element("Box", node.wrapper, emptyMap(), emptyMap(), emptyList(), node.pos) }
                val p = remember(wrapper, env) { Props(wrapper, env, inst) }
                if (p.has("visible") && p.observe("visible")?.truthy == false) return
                Box(common(p, parent)) { Nodes(node.body, inner, inst, this) }
            }
        }
        is WNode.Draw -> {}
    }
}

private val SIZING = setOf("width", "height", "size", "fill", "weight")

/** Compose can't represent a bigger one in a scrolling Column, and fails the layout. */
private const val MAX_DP = 4000.0

private const val STOPPED_MS = 40L

/** Compose throws on a negative or NaN padding. */
private fun inset(n: Double) = (if (n >= 0) n.coerceAtMost(MAX_DP) else 0.0).dp

private sealed interface Slice {
    class One(
        val node: WNode,
    ) : Slice

    class Many(
        val node: WNode.For,
        val items: List<Value>,
        val keys: List<String>,
        val removedKeys: Set<String> = emptySet(),
    ) : Slice
}

/** Two keys the same crash a lazy list. */
internal fun lazyKeys(
    at: Int,
    bases: List<String>,
): List<String> {
    val seen = HashSet<String>(bases.size * 2)
    return bases.map { b ->
        val base = "$at:$b"
        var k = base
        var n = 0
        while (!seen.add(k)) k = base + "#" + ++n
        k
    }
}

@Composable
private fun forSlice(
    node: WNode.For,
    at: Int,
    env: Env,
    inst: WidgetInstance,
): Slice.Many {
    val list = remember(node, env) { derivedStateOf(structuralEqualityPolicy()) { inst.eval(node.list, env, "for") } }
    val holder = remember(node, env, at) { arrayOfNulls<KeyedListSnapshot>(1) }
    val slice by remember(node, env, at) {
        derivedStateOf {
            val items = Builtins.iterable(list.value)
            if (node.key == null) {
                val keys = List(items.size) { "$at:$it" }
                Slice.Many(node, items, keys)
            } else {
                val res =
                    KeyedListDiffer.update(
                        holder[0],
                        items,
                        node.keyPurity,
                        "$at:",
                    ) { i, v -> inst.eval(node.key!!, env.child(v, Num(i.toDouble())), "for key").toString() }
                holder[0] = res.snapshot
                Slice.Many(node, res.snapshot.items, res.snapshot.resolvedKeys, res.removedKeys)
            }
        }
    }
    return slice
}

@Composable
private fun ForItem(
    node: WNode.For,
    value: Value,
    index: Int,
    rowKey: String,
    onRowFocus: (Boolean) -> Unit,
    env: Env,
    inst: WidgetInstance,
) {
    val outerForKey = LocalForKey.current
    val scopedKey = outerForKey?.let { "$it/$rowKey" } ?: rowKey
    val item = rememberUpdatedState(value)
    val i = rememberUpdatedState(index)
    val child = remember(env) { env.childLazy(arrayOf<() -> Value>({ item.value }, { Num(i.value.toDouble()) })) }
    CompositionLocalProvider(
        LocalForKey provides scopedKey,
        LocalForRowFocus provides onRowFocus,
    ) {
        if (node.body.size == 1) Node(node.body[0], child, inst, null) else Column { Nodes(node.body, child, inst, this) }
    }
}

/** Compose can't measure a lazy list with no height to fill, as inside a scrolling Column. */
@Composable
private fun LazyNodes(
    nodes: List<WNode>,
    env: Env,
    inst: WidgetInstance,
    modifier: Modifier,
    columns: GridColumns?,
    justify: Arrangement.Vertical?,
    alignment: Alignment.Horizontal,
    gap: androidx.compose.ui.unit.Dp,
    reverse: Boolean,
    scrollToItem: Int? = null,
    parentKey: String? = null,
) {
    val arrangement = justify ?: Arrangement.spacedBy(gap, if (reverse) Alignment.Bottom else Alignment.Top)
    val slices = nodes.mapIndexed { at, n -> if (n is WNode.For) forSlice(n, at, env, inst) else Slice.One(n) }
    val focusManager = LocalFocusManager.current
    val focusedRows = remember(nodes, env) { arrayOfNulls<String>(nodes.size) }
    LaunchedEffect(slices) {
        var clearFocus = false
        slices.forEachIndexed { at, slice ->
            if (slice is Slice.Many && slice.removedKeys.isNotEmpty()) {
                val prefix = inst.nodeKey(slice.node)
                if (prefix != null) inst.releaseForRows(prefix, slice.removedKeys)
                val cur = focusedRows[at]
                if (cur != null && cur in slice.removedKeys) {
                    focusedRows[at] = null
                    clearFocus = true
                }
            }
        }
        if (clearFocus) focusManager.clearFocus()
    }
    val listState = if (parentKey != null) remember(inst, parentKey) { inst.lazyListState(parentKey) } else rememberLazyListState()
    val gridState = if (parentKey != null) remember(inst, parentKey) { inst.lazyGridState(parentKey) } else rememberLazyGridState()
    val hidden = LocalScreenHidden.current
    LaunchedEffect(scrollToItem) {
        if (scrollToItem != null && scrollToItem >= 0) listState.animateScrollToItem(scrollToItem)
    }
    LaunchedEffect(hidden) {
        snapshotFlow { hidden() }.collect {
            if (it) {
                listState.scrollToItem(0)
                gridState.scrollToItem(0)
            }
        }
    }
    if (reverse) {
        val keys = slices.map { (it as? Slice.Many)?.keys }
        LaunchedEffect(keys) {
            listState.scrollToItem(0)
            gridState.scrollToItem(0)
        }
    }
    BoxWithConstraints(modifier, propagateMinConstraints = true) {
        when {
            !constraints.hasBoundedHeight && columns == null ->
                Column(verticalArrangement = arrangement, horizontalAlignment = alignment) { Nodes(nodes, env, inst, this) }
            !constraints.hasBoundedHeight -> Grid(Modifier, columns!!, gap) { Nodes(nodes, env, inst, null) }
            columns != null && !constraints.hasBoundedWidth ->
                Grid(Modifier.scrolls(rememberScrollState()), columns, gap) { Nodes(nodes, env, inst, null) }
            columns == null ->
                LazyColumn(state = listState, verticalArrangement = arrangement, horizontalAlignment = alignment, reverseLayout = reverse) {
                    slices.forEachIndexed { at, slice ->
                        when (slice) {
                            is Slice.One -> item(key = "$at") { Node(slice.node, env, inst, null) }
                            is Slice.Many -> items(slice.items.size, key = { slice.keys[it] }) { i ->
                                val rk = slice.keys[i]
                                ForItem(slice.node, slice.items[i], i, rk, { hasFocus ->
                                    if (hasFocus) focusedRows[at] = rk else if (focusedRows[at] == rk) focusedRows[at] = null
                                }, env, inst)
                            }
                        }
                    }
                }
            else ->
                LazyVerticalGrid(GridCells.Fixed(with(LocalDensity.current) { columns.count(constraints.maxWidth, 0, gap.roundToPx(), this) }), state = gridState, verticalArrangement = arrangement, horizontalArrangement = Arrangement.spacedBy(gap), reverseLayout = reverse) {
                    slices.forEachIndexed { at, slice ->
                        when (slice) {
                            is Slice.One -> item(key = "$at") { Node(slice.node, env, inst, null) }
                            is Slice.Many -> items(slice.items.size, key = { slice.keys[it] }) { i ->
                                val rk = slice.keys[i]
                                ForItem(slice.node, slice.items[i], i, rk, { hasFocus ->
                                    if (hasFocus) focusedRows[at] = rk else if (focusedRows[at] == rk) focusedRows[at] = null
                                }, env, inst)
                            }
                        }
                    }
                }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Element(
    el: WNode.Element,
    env: Env,
    inst: WidgetInstance,
    parent: Any?,
) {
    val p = remember(el, env) { Props(el, env, inst) }
    if (p.has("visible") && p.observe("visible")?.truthy == false) return
    val mod = common(p, if (el.kind == "Popup") null else parent)
    val sized = SIZING.any { p.has(it) }
    val pull = el.handlers["onPull"]?.let { pullToRefresh(it, env, inst) } ?: Modifier
    when (el.kind) {
        "Column" -> {
            val gap = (p.observe("gap")?.num() ?: 4.0).dp
            val arrangement = vertical(p.observe("justify")?.toString(), gap)
            val alignment =
                when (p.observe("align")?.toString()) {
                    "center" -> Alignment.CenterHorizontally
                    "end" -> Alignment.End
                    else -> Alignment.Start
                }
            if (p.observe("lazy")?.truthy == true) {
                LazyNodes(
                    el.children, env, inst, mod.then(pull), null, arrangement.takeIf { p.has("justify") }, alignment, gap, p.observe("reverse")?.truthy == true,
                    (p.observe("scroll") as? Num)?.v?.takeIf { it.isFinite() }?.toInt(),
                    parentKey = rowNodeKey(inst, el, LocalForKey.current),
                )
            } else {
                val hug = columnHugs(inst.program.level, sized, parent is RowScope, parent is ColumnScope && LocalHug.current)
                val scrollKey = rowNodeKey(inst, el, LocalForKey.current)
                val scrollState = if (p.observe("scroll")?.truthy == true) {
                    if (scrollKey != null) remember(inst, scrollKey) { inst.scrollState(scrollKey) } else rememberScrollState()
                } else null
                HoldingPopups(el, mod, env, inst) { m, children ->
                    Column(
                        m.then(pull).then(if (scrollState != null) Modifier.scrolls(scrollState) else Modifier),
                        verticalArrangement = arrangement,
                        horizontalAlignment = alignment,
                    ) { CompositionLocalProvider(LocalHug provides hug) { Nodes(children, env, inst, this) } }
                }
            }
        }
        "Row", "Flow" -> {
            val gap = (p.observe("gap")?.num() ?: 8.0).dp
            val vertical =
                when (p.observe("align")?.toString()) {
                    "top", "start" -> Alignment.Top
                    "bottom", "end" -> Alignment.Bottom
                    else -> Alignment.CenterVertically
                }
            val arr = horizontal(p.observe("justify")?.toString(), gap)
            HoldingPopups(el, mod, env, inst) { m, children ->
                if (el.kind == "Flow" || p.observe("wrap")?.truthy == true) {
                    FlowRow(m, horizontalArrangement = arr, verticalArrangement = Arrangement.spacedBy(gap), itemVerticalAlignment = vertical) {
                        Nodes(children, env, inst, this)
                    }
                } else {
                    val scrollKey = rowNodeKey(inst, el, LocalForKey.current)
                    val scroll = if (p.observe("scroll")?.truthy == true) {
                        val s = if (scrollKey != null) remember(inst, scrollKey) { inst.scrollState(scrollKey) } else rememberScrollState()
                        Modifier.scrolls(s, sideways = true)
                    } else Modifier
                    Row(m.then(scroll), horizontalArrangement = arr, verticalAlignment = vertical) { Nodes(children, env, inst, this) }
                }
            }
        }
        "Box" -> Box(mod, contentAlignment = boxAlign(p.observe("align")?.toString())) { Nodes(el.children, env, inst, this) }
        "Popup" -> PopupNode(el, p, mod, env, inst)
        "Grid" -> {
            val least = p.observe("cell")?.num()?.dp
            val columns = GridColumns((p.observe("columns")?.num() ?: if (least == null) 2.0 else 12.0).toInt().coerceIn(1, 12), least)
            val gap = inset(p.observe("gap")?.num() ?: 6.0)
            if (p.observe("lazy")?.truthy == true) {
                LazyNodes(el.children, env, inst, mod.then(pull), columns, null, Alignment.Start, gap, p.observe("reverse")?.truthy == true, parentKey = rowNodeKey(inst, el, LocalForKey.current))
            } else {
                Grid(mod, columns, gap) { Nodes(el.children, env, inst, null) }
            }
        }
        "Text" -> TextNode(p, mod, parent is RowScope && inst.program.level >= 10 || parent is ColumnScope && LocalHug.current)
        "Button" -> if (p.has("variant")) ButtonVariantNode(p, mod) else BorderedButton(p, mod)
        "Chip" -> ChipNode(p, mod)
        "Switch" -> SwitchNode(p, mod)
        "Section" -> SectionHeader(p.observe("text")?.text().orEmpty(), mod, verbatim = true)
        "Group" ->
            HoldingPopups(el, mod, env, inst) { m, children ->
                Group(title = p.observe("title").textOrNull(), modifier = m, verbatim = true) { Nodes(children, env, inst, null) }
            }
        "Progress" -> {
            val value = p.float("value", 0f)
            val max = p.float("max", 100f)
            val color = p.color("color") { Palette.themeAccent }
            val track = p.color("track") { Palette.surface }
            Spacer(
                mod.then(if (sized) Modifier else Modifier.fillMaxWidth().height(8.dp)).drawBehind {
                    drawRect(track())
                    val f = (value() / max().coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
                    drawRect(color(), size = Size(size.width * f, size.height))
                },
            )
        }
        "Ring" -> {
            val value = p.float("value", 0f)
            val max = p.float("max", 1f)
            val thickness = p.float("thickness", 6f)
            val start = p.float("start", 0f)
            val sweep = p.float("sweep", 360f)
            val color = p.color("color") { Palette.themeAccent }
            val track = p.color("track") { Palette.surface }
            Spacer(
                mod.then(if (sized) Modifier else Modifier.size(64.dp)).drawBehind {
                    val t = thickness().dp.toPx()
                    val d = min(size.width, size.height) - t
                    val topLeft = Offset((size.width - d) / 2, (size.height - d) / 2)
                    val arc = Size(d, d)
                    drawArc(track(), start() - 90f, sweep(), false, topLeft, arc, style = Stroke(t, cap = StrokeCap.Round))
                    val f = (value() / max().coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
                    if (f > 0f) drawArc(color(), start() - 90f, sweep() * f, false, topLeft, arc, style = Stroke(t, cap = StrokeCap.Round))
                },
            )
        }
        "Sparkline" -> {
            val color = p.color("color") { Palette.themeAccent }
            val thickness = p.float("thickness", 2f)
            Spacer(
                mod.then(if (sized) Modifier else Modifier.fillMaxWidth().height(48.dp)).drawBehind {
                    val points = Builtins.iterable(p.now("values") ?: return@drawBehind).mapNotNull { it.num()?.toFloat() }
                    if (points.size < 2) return@drawBehind
                    val lo = p.now("min")?.num()?.toFloat() ?: 0f
                    val hi = p.now("max")?.num()?.toFloat() ?: (lo + (points.max() - lo) * 1.15f).coerceAtLeast(lo + 1f)
                    val path = Path()
                    points.forEachIndexed { i, v ->
                        val x = size.width * i / (points.size - 1)
                        val y = size.height * (1 - ((v - lo) / (hi - lo)).coerceIn(0f, 1f))
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    val c = color()
                    val fill = p.now("area")
                    if (fill != null && fill.truthy) {
                        val area = Path().apply {
                            addPath(path)
                            lineTo(size.width, size.height)
                            lineTo(0f, size.height)
                            close()
                        }
                        drawPath(area, p.color(fill) ?: c.copy(alpha = 0.2f))
                    }
                    drawPath(path, c, style = Stroke(thickness().dp.toPx(), cap = StrokeCap.Round))
                },
            )
        }
        "Image" -> {
            val src = p.observe("src").textOrNull().orEmpty()
            DisposableEffect(inst, src) {
                inst.imageShown(src, true)
                onDispose { inst.imageShown(src, false) }
            }
            val box = remember { mutableStateOf(IntSize.Zero) }
            val sized = mod.onSizeChanged { box.value = it }
            val image =
                if (src.startsWith("media:")) {
                    remember(src) {
                        derivedStateOf(referentialEqualityPolicy()) {
                            inst.updates.intValue
                            inst.image(src, IntSize.Zero)
                        }
                    }.value
                } else {
                    inst.image(src, box.value)
                }
            val scale =
                when (p.observe("fit")?.toString()) {
                    "cover" -> ContentScale.Crop
                    "fill" -> ContentScale.FillBounds
                    else -> ContentScale.Fit
                }
            when (image) {
                is WidgetImage.Raster -> {
                    val tint = p.observe("tint")?.let { p.color(it) } ?: Palette.foreground.takeIf { image.bitmap.config == ImageBitmapConfig.Alpha8 }
                    Image(remember(image) { RasterPainter(image) }, p.observe("label")?.toString(), sized, contentScale = scale, colorFilter = tint?.let { ColorFilter.tint(it) })
                }
                is WidgetImage.Pixels -> {
                    val tint = p.observe("tint")?.let { p.color(it) } ?: Palette.foreground
                    Image(remember(image.art) { PixelPainter(image.art) }, p.observe("label")?.toString(), mod, contentScale = scale, colorFilter = ColorFilter.tint(tint))
                }
                is WidgetImage.Vector -> {
                    val tint = p.observe("tint")?.let { p.color(it) }
                    Image(remember(image) { PicturePainter(image) }, p.observe("label")?.toString(), sized, contentScale = scale, colorFilter = tint?.let { ColorFilter.tint(it) })
                }
                is WidgetImage.Animated -> {
                    val tint = p.observe("tint")?.let { p.color(it) }
                    AnimatedWidgetImage(image, p.observe("label")?.toString(), sized, scale, tint)
                }
                null -> {}
            }
        }
        "Canvas" -> CanvasNode(p, mod.then(if (sized) Modifier else Modifier.fillMaxSize()))
        "Shader" -> {
            val m = mod.then(if (sized) Modifier else Modifier.fillMaxSize())
            if (Build.VERSION.SDK_INT >= 33) {
                ShaderNode(p, m)
            } else {
                val fallback = p.color("fallback") { Palette.surface }
                Spacer(m.drawBehind { drawRect(fallback()) })
            }
        }
        "Spacer" -> Spacer(mod)
        "Slider" -> SliderNode(p, mod, sized)
        "Input" -> InputNode(p, mod, sized)
        "Terminal" -> {
            val command = p.observe("command")
            val fontSize = p.observe("fontSize")?.num()
            if (command != Null) {
                val termKey = inst.terminalKey(el)
                val term = remember(inst, termKey, command, fontSize, inst.permissionGeneration) { inst.terminal(termKey, command?.toString(), fontSize) }
                if (term != null) {
                    TerminalView(term, mod.then(if (sized) Modifier else Modifier.fillMaxSize()))
                } else {
                    PermissionBlockedNode(mod.then(if (sized) Modifier else Modifier.fillMaxSize()))
                }
            }
        }
        "Browser" -> {
            val url = p.observe("url")?.takeIf { it != Null }?.toString()
            // Script off unless the node asks: it's what makes a page able to do anything on its own.
            val js = p.observe("js")?.truthy == true
            // A NaN or negative zoom throws as the page's text size is worked out.
            val zoom = p.observe("zoom")?.num()?.takeIf { it.isFinite() && it > 0 } ?: 1.0
            if (url != null) {
                val browserKey = inst.browserKey(el)
                val page = remember(inst, browserKey, url, js, zoom, inst.permissionGeneration) { inst.browser(browserKey, url, js, zoom) }
                if (page != null) {
                    BrowserView(
                        page,
                        mod.then(if (sized) Modifier else Modifier.fillMaxSize()),
                        onTitle = el.handlers["onTitle"]?.let { a -> { v: String -> a.run(p.env, listOf(Str(v))) } },
                        onNavigate = el.handlers["onNavigate"]?.let { a -> { v: String -> a.run(p.env, listOf(Str(v))) } },
                        onProgress = el.handlers["onProgress"]?.let { a -> { v: Double -> a.run(p.env, listOf(Num(v))) } },
                    )
                } else {
                    PermissionBlockedNode(mod.then(if (sized) Modifier else Modifier.fillMaxSize()))
                }
            }
        }
    }
}

@Composable
private fun BorderedButton(
    p: Props,
    mod: Modifier,
) {
    val color = p.color("color") { Palette.accent }
    val radius = p.float("radius", 8f * LauncherStyle.cornerScale)
    Box(
        mod
            .drawBehind {
                val w = 1.dp.toPx()
                val r = CornerRadius(radius().dp.toPx())
                drawRoundRect(color(), Offset(w / 2, w / 2), Size(size.width - w, size.height - w), r, style = Stroke(w))
            }.padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(p.observe("text")?.text().orEmpty(), style = WidgetMono, maxLines = 1, overflow = TextOverflow.Ellipsis, color = ColorProducer { color() })
    }
}

@Composable
private fun PermissionBlockedNode(modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        BasicText(
            androidx.compose.ui.res.stringResource(dev.omalauncher.R.string.widgets_permission_blocked),
            style = dev.omalauncher.ui.Mono.copy(color = Palette.muted, fontSize = dev.omalauncher.ui.TextSize.Small),
        )
    }
}

private fun vertical(
    justify: String?,
    gap: androidx.compose.ui.unit.Dp,
): Arrangement.Vertical =
    when (justify) {
        "center" -> Arrangement.spacedBy(gap, Alignment.CenterVertically)
        "end" -> Arrangement.spacedBy(gap, Alignment.Bottom)
        "spaceBetween" -> Arrangement.SpaceBetween
        "spaceAround" -> Arrangement.SpaceAround
        "spaceEvenly" -> Arrangement.SpaceEvenly
        else -> Arrangement.spacedBy(gap)
    }

private fun horizontal(
    justify: String?,
    gap: androidx.compose.ui.unit.Dp,
): Arrangement.Horizontal =
    when (justify) {
        "center" -> Arrangement.spacedBy(gap, Alignment.CenterHorizontally)
        "end" -> Arrangement.spacedBy(gap, Alignment.End)
        "spaceBetween" -> Arrangement.SpaceBetween
        "spaceAround" -> Arrangement.SpaceAround
        "spaceEvenly" -> Arrangement.SpaceEvenly
        else -> Arrangement.spacedBy(gap)
    }

private fun boxAlign(a: String?) =
    when (a) {
        "center" -> Alignment.Center
        "top" -> Alignment.TopCenter
        "bottom" -> Alignment.BottomCenter
        "start" -> Alignment.CenterStart
        "end" -> Alignment.CenterEnd
        "topEnd" -> Alignment.TopEnd
        "bottomStart" -> Alignment.BottomStart
        "bottomEnd" -> Alignment.BottomEnd
        else -> Alignment.TopStart
    }

/** Compose throws on a scroll measured with no limit, as inside something that already scrolls the same way (Play, 1.4.0). */
private fun Modifier.scrolls(
    state: ScrollState,
    sideways: Boolean = false,
): Modifier =
    layout { measurable, constraints ->
        val bounded =
            when {
                sideways && !constraints.hasBoundedWidth ->
                    Constraints.fitPrioritizingHeight(constraints.minWidth, UNBOUNDED_PX, constraints.minHeight, constraints.maxHeight)
                !sideways && !constraints.hasBoundedHeight ->
                    Constraints.fitPrioritizingWidth(constraints.minWidth, constraints.maxWidth, constraints.minHeight, UNBOUNDED_PX)
                else -> constraints
            }
        val placeable = measurable.measure(bounded)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }.then(if (sideways) Modifier.horizontalScroll(state) else Modifier.verticalScroll(state))

/** Small enough to fit a Constraints next to any screen's other side. */
private const val UNBOUNDED_PX = 1 shl 17

internal class GridColumns(
    private val most: Int,
    private val least: androidx.compose.ui.unit.Dp? = null,
) {
    fun count(
        maxWidth: Int,
        windowWidth: Int,
        gap: Int,
        density: Density,
    ): Int {
        val cell = with(density) { least?.roundToPx() }?.coerceAtLeast(1) ?: return most
        return ((gridRoom(maxWidth, windowWidth) + gap) / (cell + gap)).coerceIn(1, most)
    }
}

private fun gridRoom(
    maxWidth: Int,
    windowWidth: Int,
): Int = (if (maxWidth != Constraints.Infinity) maxWidth else windowWidth.takeIf { it > 0 } ?: UNBOUNDED_PX).coerceAtMost(UNBOUNDED_PX)

internal fun gridCell(
    maxWidth: Int,
    windowWidth: Int,
    columns: Int,
    gap: Int,
): Int = ((gridRoom(maxWidth, windowWidth) - gap * (columns - 1)) / columns).coerceAtLeast(0)

internal fun gridWidth(
    minWidth: Int,
    maxWidth: Int,
    columns: Int,
    gap: Int,
    cell: Int,
): Int = if (maxWidth == Constraints.Infinity) (cell * columns + gap * (columns - 1)).coerceAtMost(UNBOUNDED_PX).coerceAtLeast(minWidth) else maxWidth

private fun padding(v: Value?): PaddingValues? {
    val n = v?.num()
    if (n != null) return PaddingValues(inset(n))
    val l = (v as? Lst)?.items?.map { inset(it.num() ?: 0.0) } ?: return null
    return when (l.size) {
        2 -> PaddingValues(horizontal = l[0], vertical = l[1])
        4 -> PaddingValues(l[0], l[1], l[2], l[3])
        else -> null
    }
}

@Composable
private fun common(
    p: Props,
    parent: Any?,
): Modifier {
    var m: Modifier = Modifier
    val held = remember { mutableStateOf(false) }
    p.observe("weight")?.num()?.toFloat()?.takeIf { it > 0f }?.let { w ->
        m =
            when (parent) {
                is RowScope -> with(parent) { m.weight(w) }
                is ColumnScope -> with(parent) { m.weight(w) }
                else -> m
            }
    }
    when (val fill = p.observe("fill")) {
        null -> {}
        is Str -> m = if (fill.v == "height") m.fillMaxHeight() else m.fillMaxWidth()
        else -> if (fill.truthy) m = m.fillMaxSize()
    }
    p.observe("size")?.num()?.let { m = m.size(it.coerceAtMost(MAX_DP).dp) }
    p.observe("width")?.num()?.let { m = m.width(it.coerceAtMost(MAX_DP).dp) }
    p.observe("height")?.num()?.let { m = m.height(it.coerceAtMost(MAX_DP).dp) }
    if (p.has("offset")) {
        val offset = p.offset(held)
        m =
            m.absoluteOffset {
                val o = offset()
                IntOffset((o.x * density).toInt(), (o.y * density).toInt())
            }
    }
    val followsScreen = p.has("radius") && p.followsScreen()
    val screenShape = LocalScreenShape.current
    val hasLayer = p.has("opacity") || p.has("rotation") || p.has("scale") || p.has("clip")
    if (hasLayer) {
        val opacity = p.float("opacity", 1f)
        val rotation = p.float("rotation", 0f)
        val scale = p.float("scale", 1f)
        val clip = p.observe("clip")?.truthy == true
        // A shape with a negative or NaN corner throws when it's laid out (Play, 0.13.0).
        val radius = p.observe("radius")?.num()?.takeIf { it > 0 }?.coerceAtMost(MAX_DP) ?: 0.0
        m =
            m.graphicsLayer {
                alpha = opacity().coerceIn(0f, 1f)
                rotationZ = rotation()
                scale().let {
                    scaleX = it
                    scaleY = it
                }
                if (clip) {
                    this.clip = true
                    shape = if (followsScreen) screenShape else RoundedCornerShape(radius.dp)
                }
            }
    }
    if (p.has("frost")) m = m.frost(p, p.float("radius", if (p.has("border")) 8f * LauncherStyle.cornerScale else 0f))
    if (p.has("background") || p.has("border")) {
        val bg = p.color("background") { Color.Transparent }
        val borderColor = p.color("borderColor") { Palette.border }
        val border = p.float("border", 0f)
        val radius = p.float("radius", if (p.has("border")) 8f * LauncherStyle.cornerScale else 0f)
        val gradients = p.inst.program.level >= 10 && p.has("background") && "background" !in p.el.animations
        m =
            if (followsScreen) {
                m.drawWithCache {
                    val outline = Path().apply { addOutline(screenShape.createOutline(size, layoutDirection, this@drawWithCache)) }
                    var ringWidth = 0f
                    var ring: Path? = null
                    onDrawBehind {
                        if (gradients) {
                            when (val v = p.now("background")) {
                                is Gradient -> drawPath(outline, backgroundBrush(v, size, p.inst))
                                else -> p.color(v)?.let { drawPath(outline, it) }
                            }
                        } else {
                            drawPath(outline, bg())
                        }
                        val w = border().dp.toPx()
                        if (w != ringWidth) {
                            ringWidth = w
                            ring = screenRing(size, w, CornerMaskOverlap.toPx(), screenShape, this)
                        }
                        ring?.let { drawPath(it, borderColor()) }
                    }
                }
            } else {
                m.drawBehind {
                    val r = CornerRadius(radius().dp.toPx())
                    if (gradients) {
                        when (val v = p.now("background")) {
                            is Gradient -> drawRoundRect(backgroundBrush(v, size, p.inst), cornerRadius = r)
                            else -> p.color(v)?.let { drawRoundRect(it, cornerRadius = r) }
                        }
                    } else {
                        drawRoundRect(bg(), cornerRadius = r)
                    }
                    val w = border().dp.toPx()
                    if (w > 0f) drawRoundRect(borderColor(), Offset(w / 2, w / 2), Size(size.width - w, size.height - w), r, style = Stroke(w))
                }
            }
    }
    m = m.then(handlers(p, held))
    padding(p.observe("padding"))?.let { m = m.padding(it) }
    return m
}

@Composable
private fun handlers(
    p: Props,
    held: MutableState<Boolean>,
): Modifier {
    val el = p.el
    if (el.handlers.isEmpty()) return Modifier
    val density = LocalDensity.current.density
    var m: Modifier = Modifier
    fun fire(
        a: Action,
        vararg v: Float,
    ) = a.run(p.env, v.map { Num((it / density).toDouble()) })
    val tap = el.handlers["onTap"]
    val long = el.handlers["onLongPress"]?.takeIf { LocalLongPress.current }
    val haptics = LocalHapticFeedback.current
    val claim = LocalLongPressClaim.current
    if (tap != null || long != null) {
        var parentTarget by remember { mutableStateOf<LongPressTarget?>(null) }
        val placed = remember { PlacedAt() }
        val hold: ((Offset) -> Unit)? =
            if (long != null) {
                { o -> fire(long, o.x, o.y) }
            } else {
                parentTarget?.let { target -> { o -> target.runFrom(placed.coordinates, o) } }
            }
        if (long != null) {
            val target = remember(el, p.env, density) { LongPressTarget { o -> fire(long, o.x, o.y) } }
            m = m.modifierLocalProvider(ParentLongPress) { target }.onPlaced { target.coordinates = it }
        } else {
            m = m.modifierLocalConsumer { parentTarget = ParentLongPress.current }.onPlaced { placed.coordinates = it }
        }
        val presses = remember { MutableInteractionSource() }
        val ripple = LocalRipple.current && p.observe("ripple")?.truthy != false
        if (ripple) m = m.ripple(presses, p.float("radius", rippleRadius(p)))
        m =
            m.pointerInput(el, p.env, long != null, parentTarget, ripple) {
                detectTapGestures(
                    onPress = { o -> if (ripple) press(presses, o) },
                    onLongPress =
                        hold?.let { run ->
                            { o ->
                                claim?.claim()
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                run(o)
                            }
                        },
                    onTap = tap?.let { a -> { o -> fire(a, o.x, o.y) } },
                )
            }.then(keyFocus(p, tap, hold) { a, x, y -> fire(a, x, y) })
    }
    el.handlers["onDrag"]?.let { a ->
        val end = el.handlers["onDragEnd"]
        val axis = p.now("drag")?.toString()
        m =
            m.pointerInput(el, p.env, axis) {
                val velocity = VelocityTracker()
                var travelled = Offset.Zero
                var lastMove = 0L
                val start: (Offset) -> Unit = {
                    held.value = true
                    velocity.resetTracking()
                    travelled = Offset.Zero
                }
                fun move(
                    change: PointerInputChange,
                    dx: Float,
                    dy: Float,
                ) {
                    change.consume()
                    travelled += Offset(dx, dy)
                    lastMove = change.uptimeMillis
                    velocity.addPosition(change.uptimeMillis, travelled)
                    fire(a, dx, dy, change.position.x, change.position.y)
                }
                fun ended(cancelled: Boolean) {
                    held.value = false
                    // The velocity tracker only sees moves: a finger that stopped before it lifted would keep its last speed.
                    val still = SystemClock.uptimeMillis() - lastMove > STOPPED_MS
                    val v = if (cancelled || still) Velocity.Zero else velocity.calculateVelocity()
                    end?.let { fire(it, v.x, v.y) }
                }
                when (axis) {
                    "horizontal" -> detectHorizontalDragGestures(start, { ended(false) }, { ended(true) }) { change, dx -> move(change, dx, 0f) }
                    "vertical" -> detectVerticalDragGestures(start, { ended(false) }, { ended(true) }) { change, dy -> move(change, 0f, dy) }
                    else -> detectDragGestures(start, { ended(false) }, { ended(true) }) { change, drag -> move(change, drag.x, drag.y) }
                }
            }
    }
    el.handlers["onTouch"]?.let { a ->
        m =
            m.pointerInput(el, p.env) {
                val starts = HashMap<Long, Offset>()
                fun dp(v: Float) = Num((v / density).toDouble())
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val had = starts.isNotEmpty()
                            val touches = ArrayList<Value>(event.changes.size)
                            for (c in event.changes) {
                                if (!c.pressed) {
                                    starts.remove(c.id.value)
                                    continue
                                }
                                val start = starts.getOrPut(c.id.value) { c.position }
                                if (c.positionChanged()) c.consume()
                                touches += Obj(mapOf("id" to Num(c.id.value.toDouble()), "x" to dp(c.position.x), "y" to dp(c.position.y), "startX" to dp(start.x), "startY" to dp(start.y)))
                            }
                            if (touches.isEmpty() && !had) continue
                            a.run(p.env, listOf(Lst(touches)))
                        }
                    }
                } finally {
                    if (starts.isNotEmpty()) a.run(p.env, listOf(Lst(emptyList())))
                }
            }
    }
    val press = el.handlers["onPress"]
    val release = el.handlers["onRelease"]
    el.handlers["onDrop"]?.let { dropHandler ->
        val acceptedRaw = p.now("drop")
        val accepted =
            when (acceptedRaw) {
                is Lst -> acceptedRaw.items.mapNotNull { it.toString().takeIf { s -> s.isNotBlank() } }
                is Str -> listOf(acceptedRaw.toString())
                else -> emptyList()
            }
        val context = LocalContext.current
        val resources = androidx.compose.ui.platform.LocalResources.current
        val scope = rememberCoroutineScope()
        var dropHover by remember { mutableStateOf<DropProposal?>(null) }
        var pendingDrop by remember { mutableStateOf<Triple<DropProposal, List<DropItem>, DragGrantHandle?>?>(null) }
        m =
            m.androidDropTarget(
                spec = DropTargetSpec(p.inst.widgetId, DropTargetKind.WIDGET, acceptedMimes = accepted),
                enabled = accepted.isNotEmpty(),
                onHover = { dropHover = it },
                onDropAccepted = { proposal, items, grant -> pendingDrop = Triple(proposal, items, grant) },
            ).dropTargetHighlight(dropHover)
        pendingDrop?.let { (proposal, items, grant) ->
            Dialog(
                onDismissRequest = {
                    pendingDrop = null
                    grant?.release()
                },
            ) {
                DropPreviewDialog(
                    proposal = proposal,
                    onConfirm = {
                        pendingDrop = null
                        val first = items.firstOrNull()
                        when (first) {
                            is DropItem.Text -> {
                                grant?.release()
                                dropHandler.run(
                                    p.env,
                                    listOf(Obj(mapOf("kind" to Str("text"), "text" to Str(first.text), "mime" to Str(first.mime)))),
                                )
                            }
                            is DropItem.AppIcon -> {
                                grant?.release()
                                dropHandler.run(
                                    p.env,
                                    listOf(
                                        Obj(
                                            mapOf(
                                                "kind" to Str("app"),
                                                "name" to Str(first.label),
                                                "mime" to Str(first.mime),
                                                "app" to Obj(mapOf("package" to Str(first.packageName), "label" to Str(first.label), "user" to Num(first.userId.toDouble()))),
                                            ),
                                        ),
                                    ),
                                )
                            }
                            is DropItem.UriItem -> {
                                val uris = items.filterIsInstance<DropItem.UriItem>()
                                val runtime = (context.applicationContext as? App)?.runtime
                                if (runtime == null) {
                                    grant?.release()
                                } else {
                                    val title = resources.getString(R.string.drop_importing)
                                    scope.launch {
                                        val res = runtime.dragDrop.importUris(uris, context.contentResolver, grant, title)
                                        res.onSuccess { staged ->
                                            val firstFile = staged.firstOrNull()
                                            val fileList =
                                                Lst(
                                                    staged.map {
                                                        Obj(
                                                            mapOf(
                                                                "name" to Str(it.originalName),
                                                                "path" to Str(it.stagedFile.absolutePath),
                                                                "mime" to Str(it.mime.orEmpty()),
                                                                "bytes" to Num(it.bytes.toDouble()),
                                                            ),
                                                        )
                                                    },
                                                )
                                            dropHandler.run(
                                                p.env,
                                                listOf(
                                                    Obj(
                                                        mapOf(
                                                            "kind" to Str("file"),
                                                            "name" to Str(firstFile?.originalName.orEmpty()),
                                                            "mime" to Str(firstFile?.mime.orEmpty()),
                                                            "bytes" to Num((firstFile?.bytes ?: 0L).toDouble()),
                                                            "files" to fileList,
                                                        ),
                                                    ),
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                            else -> grant?.release()
                        }
                    },
                    onCancel = {
                        pendingDrop = null
                        grant?.release()
                    },
                )
            }
        }
    }
    if (press != null || release != null) {
        if (tap == null && long == null) m = m.then(keyPressed(p, press, release))
        m =
            m.pointerInput(el, p.env) {
                coroutineScope {
                    val scope = this
                    awaitEachGesture {
                        val at = awaitFirstDown(requireUnconsumed = false).position
                        val repeating =
                            press?.let { a ->
                                fun run(n: Int) = a.run(p.env, listOf(Num((at.x / density).toDouble()), Num((at.y / density).toDouble()), Num(n.toDouble())))
                                run(0)
                                if (p.now("repeats")?.truthy != true) return@let null
                                scope.launch {
                                    delay(RepeatDelay)
                                    var n = 1
                                    while (true) {
                                        run(n++)
                                        delay(RepeatInterval)
                                    }
                                }
                            }
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            repeating?.cancel()
                            release?.run(p.env, emptyList())
                        }
                    }
                }
            }
    }
    return m
}

private suspend fun PressGestureScope.press(
    presses: MutableInteractionSource,
    at: Offset,
) {
    val early = withTimeoutOrNull(PRESS_DELAY_MS) { tryAwaitRelease() }
    if (early == false) return
    val press = PressInteraction.Press(at)
    presses.emit(press)
    val released = early ?: tryAwaitRelease()
    presses.emit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
}

private const val PRESS_DELAY_MS = 64L

@Composable
private fun rippleRadius(p: Props): Float =
    when {
        p.el.kind == "Chip" -> UiLook.current.chipCorners.value
        p.el.kind == "Switch" -> UiLook.current.controlCorners.value
        p.el.kind == "Button" && p.has("variant") -> UiLook.current.buttonCorners.value
        p.el.kind == "Button" || p.has("border") -> 8f * LauncherStyle.cornerScale
        else -> 0f
    }

@Composable
private fun keyPressed(
    p: Props,
    press: Action?,
    release: Action?,
): Modifier {
    val density = LocalDensity.current.density
    val rowFocus = LocalForRowFocus.current
    val bounds = remember { mutableStateOf(IntSize.Zero) }
    val held = remember { booleanArrayOf(false, false) }
    fun run(n: Int) =
        press?.run(p.env, listOf(Num((bounds.value.width / 2f / density).toDouble()), Num((bounds.value.height / 2f / density).toDouble()), Num(n.toDouble())))
    fun letGo() {
        if (!held[1]) return
        held[1] = false
        release?.run(p.env, emptyList())
    }
    return Modifier
        .onSizeChanged { bounds.value = it }
        .onFocusChanged {
            held[0] = it.isFocused
            rowFocus?.invoke(it.isFocused)
            if (!it.isFocused) letGo()
        }.onPreviewKeyEvent { e ->
            if (e.key !in activateKeys || !held[0]) return@onPreviewKeyEvent false
            when (e.type) {
                KeyEventType.KeyDown -> {
                    val n = e.nativeKeyEvent.repeatCount
                    if (n == 0) {
                        held[1] = true
                        run(0)
                    } else if (held[1] && p.now("repeats")?.truthy == true) {
                        run(n)
                    }
                }
                KeyEventType.KeyUp -> letGo()
            }
            true
        }.then(keyFocus(p, null, null) { _, _, _ -> })
}

@Composable
private fun keyFocus(
    p: Props,
    tap: Action?,
    hold: ((Offset) -> Unit)?,
    fire: (Action, Float, Float) -> Unit,
): Modifier {
    val haptics = LocalHapticFeedback.current
    val claim = LocalLongPressClaim.current
    val bounds = remember { mutableStateOf(IntSize.Zero) }
    val radius = p.float("radius", (if (p.has("border")) 8f else 4f) * LauncherStyle.cornerScale)
    val rowFocus = LocalForRowFocus.current
    fun at(a: Action) = fire(a, bounds.value.width / 2f, bounds.value.height / 2f)
    return Modifier
        .onSizeChanged { bounds.value = it }
        .onFocusChanged { rowFocus?.invoke(it.isFocused) }
        .keyActivated(
            onTap = tap?.let { { at(it) } },
            onLongPress =
                hold?.let { run ->
                    {
                        claim?.claim()
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        run(Offset(bounds.value.width / 2f, bounds.value.height / 2f))
                    }
                },
            ring = true,
            radius = radius,
        )
}

internal fun backgroundBrush(
    g: Gradient,
    size: Size,
    inst: WidgetInstance,
): Brush {
    val colors = g.colors.map { Color(Builtins.argb(it, inst) ?: 0) }
    val c = g.coords
    return if (g.radial) {
        Brush.radialGradient(colors, Offset(c[0] * size.width, c[1] * size.height), (c[2] * max(size.width, size.height)).coerceAtLeast(0.01f))
    } else {
        Brush.linearGradient(colors, Offset(c[0] * size.width, c[1] * size.height), Offset(c[2] * size.width, c[3] * size.height))
    }
}

internal fun spans(
    v: Value,
    inst: WidgetInstance,
): AnnotatedString =
    buildAnnotatedString {
        for (piece in Builtins.iterable(v)) {
            val f = (piece as? Obj)?.fields
            if (f == null) {
                append(piece.spanText())
                continue
            }
            val style =
                SpanStyle(
                    color = f["color"]?.let { c -> Builtins.argb(c, inst)?.let(::Color) } ?: Color.Unspecified,
                    fontFamily = f["font"]?.let { fontFamily(it, inst) },
                    fontSize = textUnit(f["fontSize"]) ?: androidx.compose.ui.unit.TextUnit.Unspecified,
                    fontWeight = weight(f["fontWeight"]) ?: if (f["bold"]?.truthy == true) FontWeight.Bold else null,
                    fontStyle = if (f["italic"]?.truthy == true) FontStyle.Italic else null,
                    letterSpacing = textUnit(f["letterSpacing"]) ?: androidx.compose.ui.unit.TextUnit.Unspecified,
                )
            withStyle(style) { append(f["text"]?.spanText().orEmpty()) }
        }
    }

private fun Value.spanText() = if (this is Str) v else text()

internal fun fontFamily(
    v: Value?,
    inst: WidgetInstance,
): FontFamily =
    when (val name = v.textOrNull()) {
        null, "mono" -> LauncherStyle.font
        "sans" -> FontFamily.SansSerif
        "serif" -> FontFamily.Serif
        "icon" -> NerdSymbols
        LauncherStyle.style[Style.UI_FONT] -> LauncherStyle.uiFont ?: LauncherStyle.font
        else -> if (inst.program.level >= 10) inst.font(name) ?: LauncherStyle.font else LauncherStyle.font
    }

internal fun weight(v: Value?) = v?.num()?.takeIf { it.isFinite() }?.let { FontWeight(it.toInt().coerceIn(1, 1000)) }

/** Compose throws on a NaN size or spacing as text is laid out. */
internal fun textUnit(v: Value?) = v?.num()?.takeIf { it.isFinite() }?.coerceIn(-1000.0, 1000.0)?.sp

@Composable
private fun TextNode(
    p: Props,
    mod: Modifier,
    hug: Boolean,
) {
    val style = p.observe("style")?.toString()
    val size =
        when (style) {
            "huge" -> 44.sp
            "title" -> 20.sp
            "small", "label" -> 11.sp
            else -> WIDGET_TEXT_SIZE
        }
    val defaultColor: () -> Color = if (style == "muted" || style == "label") ({ Palette.themeMuted }) else ({ Palette.foreground })
    val color = p.color("color", defaultColor)
    val rtl = p.inst.program.rtl
    val textStyle =
        TextStyle(
            fontFamily = fontFamily(p.observe("font"), p.inst),
            fontSize = textUnit(p.observe("fontSize")) ?: size,
            fontWeight = weight(p.observe("fontWeight")) ?: if (p.observe("bold")?.truthy == true) FontWeight.Bold else null,
            letterSpacing = textUnit(p.observe("letterSpacing")) ?: androidx.compose.ui.unit.TextUnit.Unspecified,
            fontStyle = if (p.observe("italic")?.truthy == true) FontStyle.Italic else null,
            textAlign =
                when (p.observe("align")?.toString()) {
                    "center" -> TextAlign.Center
                    "end" -> if (rtl) TextAlign.Left else TextAlign.End
                    else -> if (rtl) TextAlign.Right else TextAlign.Start
                },
            textDirection = if (rtl) TextDirection.Content else TextDirection.Unspecified,
        )
    val pieces = p.observe("spans")
    val maxLines = p.observe("maxLines")?.num()?.toInt()?.coerceAtLeast(1) ?: if (style == "huge" || style == "title") 1 else Int.MAX_VALUE
    BasicText(
        if (pieces != null) spans(pieces, p.inst) else AnnotatedString(p.observe("text")?.text().orEmpty()),
        if (p.has("width") || p.has("weight") || p.has("fill") || hug) mod else mod.fillMaxWidth(),
        style = textStyle,
        maxLines = maxLines,
        minLines = p.observe("minLines")?.num()?.toInt()?.coerceIn(1, maxLines) ?: 1,
        overflow = TextOverflow.Ellipsis,
        color = ColorProducer { color() },
    )
}

@Composable
private fun HoldingPopups(
    el: WNode.Element,
    mod: Modifier,
    env: Env,
    inst: WidgetInstance,
    content: @Composable (Modifier, List<WNode>) -> Unit,
) {
    val popups = el.children.filter { it is WNode.Element && it.kind == "Popup" }
    if (popups.isEmpty()) return content(mod, el.children)
    Box(mod, propagateMinConstraints = true) {
        content(Modifier, el.children - popups.toSet())
        Nodes(popups, env, inst, null)
    }
}

@Composable
private fun PopupNode(
    el: WNode.Element,
    p: Props,
    mod: Modifier,
    env: Env,
    inst: WidgetInstance,
) {
    val above = p.observe("position")?.toString() == "above"
    val position = remember(above) { NextToAnchor(above) }
    val framed = p.has("background") || p.has("border")
    val opened = LocalMenuOpened.current
    LaunchedEffect(Unit) { opened() }
    Popup(
        popupPositionProvider = position,
        onDismissRequest = { el.handlers["onDismiss"]?.run(env, emptyList()) },
        properties = PopupProperties(focusable = true),
    ) {
        val gap = (p.observe("gap")?.num() ?: 4.0).dp
        val align =
            when (p.observe("align")?.toString()) {
                "center" -> Alignment.CenterHorizontally
                "end" -> Alignment.End
                else -> Alignment.Start
            }
        // Android lays out a popup's window left to right whatever the widget runs.
        OwnDirection(inst.program.rtl) {
            CompositionLocalProvider(LocalLongPress provides true) {
                Column(
                    (if (framed) mod else Modifier.frame(2.dp, Palette.themeAccent, Palette.background).then(mod).then(if (p.has("padding")) Modifier else Modifier.padding(4.dp))).holdsKeys(),
                    verticalArrangement = Arrangement.spacedBy(gap),
                    horizontalAlignment = align,
                ) { Nodes(el.children, env, inst, this) }
            }
        }
    }
}

private class NextToAnchor(
    val above: Boolean,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val h = popupContentSize.height
        val up = anchorBounds.top - h
        val down = anchorBounds.bottom
        val y = if (above) (if (up >= 0 || down + h > windowSize.height) up else down) else (if (down + h <= windowSize.height || up < 0) down else up)
        return IntOffset(
            (if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width).coerceAtMost(windowSize.width - popupContentSize.width).coerceAtLeast(0),
            y.coerceAtMost(windowSize.height - h).coerceAtLeast(0),
        )
    }
}

@Composable
internal fun rememberSeen(): MutableState<Boolean> = remember { mutableStateOf(false) }

internal fun Modifier.tracksSeen(seen: MutableState<Boolean>) = onGloballyPositioned { seen.value = it.boundsInWindow().let { b -> b.width > 0f && b.height > 0f } }

@Composable
internal fun playsWhile(seen: Boolean): Boolean {
    var started by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        started = true
        onStopOrDispose { started = false }
    }
    val homeCovered = LocalHomeCovered.current
    val covered by remember(homeCovered) { derivedStateOf { homeCovered() } }
    return seen && started && !covered
}

@Composable
private fun AnimatedWidgetImage(
    image: WidgetImage.Animated,
    label: String?,
    modifier: Modifier,
    contentScale: ContentScale,
    tint: Color?,
) {
    val seen = rememberSeen()
    val playing = playsWhile(seen.value)
    DisposableEffect(image, playing) {
        if (playing) image.setPlaying(true)
        onDispose { if (playing) image.setPlaying(false) }
    }

    val filter = remember(tint) { tint?.let { android.graphics.PorterDuffColorFilter(it.toArgb(), android.graphics.PorterDuff.Mode.SRC_IN) } }
    val semantic =
        if (label != null) {
            Modifier.semantics {
                contentDescription = label
                role = Role.Image
            }
        } else {
            Modifier
        }

    Spacer(
        modifier
            .then(semantic)
            .clipToBounds()
            .tracksSeen(seen)
            .drawBehind {
                val srcSize = Size(image.width.toFloat(), image.height.toFloat())
                if (srcSize.width <= 0f || srcSize.height <= 0f || size.width <= 0f || size.height <= 0f) return@drawBehind
                val factor = contentScale.computeScaleFactor(srcSize, size)
                val w = srcSize.width * factor.scaleX
                val h = srcSize.height * factor.scaleY
                drawIntoCanvas { drawAnimated(it.nativeCanvas, image, (size.width - w) / 2f, (size.height - h) / 2f, w, h, filter) }
            },
    )
}

@Composable
private fun Grid(
    modifier: Modifier,
    wanted: GridColumns,
    gap: androidx.compose.ui.unit.Dp,
    content: @Composable () -> Unit,
) {
    val windowWidth = LocalWindowInfo.current.containerSize.width
    Layout(content, modifier) { measurables, constraints ->
        val g = gap.roundToPx()
        val columns = wanted.count(constraints.maxWidth, windowWidth, g, this)
        val cell = gridCell(constraints.maxWidth, windowWidth, columns, g)
        val placeables = measurables.map { it.measure(Constraints.fitPrioritizingWidth(0, cell, 0, Constraints.Infinity)) }
        val width = gridWidth(constraints.minWidth, constraints.maxWidth, columns, g, cell)
        val rows = placeables.chunked(columns)
        val heights = rows.map { r -> r.maxOf { it.height } }
        val height = (heights.sum() + g * (rows.size - 1).coerceAtLeast(0)).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var y = 0
            rows.forEachIndexed { ri, r ->
                r.forEachIndexed { ci, pl -> pl.placeRelative(ci * (cell + g), y) }
                y += heights[ri] + g
            }
        }
    }
}
