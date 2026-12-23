package dev.omalauncher.ui.home

import dev.omalauncher.actions.LauncherWord
import dev.omalauncher.apps.shortcutMenu

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Context
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import dev.omalauncher.ui.kit.LabelRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.system.Assistant
import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.system.Capabilities
import dev.omalauncher.system.Capability
import dev.omalauncher.system.CapabilityFact
import dev.omalauncher.system.CapabilityState
import dev.omalauncher.system.SystemAction
import dev.omalauncher.ui.ScreenAccessRow
import dev.omalauncher.R
import dev.omalauncher.SettingsPage
import dev.omalauncher.Runtime
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.GroupStyle
import dev.omalauncher.theme.UiLook
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.editWidgetPrompt
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import dev.omalauncher.ui.BelowAnchorEnd
import dev.omalauncher.ui.Glyph
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Menu
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.uiString
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp

enum class GestureSlot(
    val setting: Setting<String>,
    @StringRes val label: Int,
    @StringRes val nothing: Int?,
) {
    SWIPE_UP(Style.SWIPE_UP, R.string.gestures_swipe_up, null),
    SWIPE_DOWN(Style.SWIPE_DOWN, R.string.gestures_swipe_down, R.string.gestures_swipe_down_nothing),
    DOUBLE_TAP(Style.DOUBLE_TAP, R.string.gestures_double_tap, R.string.gestures_double_tap_nothing),
    TWO_FINGER_UP(Style.TWO_FINGER_UP, R.string.gestures_two_finger_up, R.string.gestures_gesture_nothing),
    TWO_FINGER_DOWN(Style.TWO_FINGER_DOWN, R.string.gestures_two_finger_down, R.string.gestures_gesture_nothing),
    TWO_FINGER_TAP(Style.TWO_FINGER_TAP, R.string.gestures_two_finger_tap, R.string.gestures_gesture_nothing),
    PINCH_IN(Style.PINCH_IN, R.string.gestures_pinch_in, R.string.gestures_gesture_nothing),
    PINCH_OUT(Style.PINCH_OUT, R.string.gestures_pinch_out, R.string.gestures_gesture_nothing),
    ASSISTANT(Style.ASSISTANT, R.string.gestures_assistant, R.string.gestures_gesture_nothing),
}

/** Kept in style.toml, so agents can set them too. */
class Gestures(
    internal val context: Context,
    private val style: StyleStore,
    private val capabilities: () -> Capabilities,
) {
    operator fun get(slot: GestureSlot): String = LauncherStyle.style[slot.setting]

    operator fun set(
        slot: GestureSlot,
        choice: String,
    ) = style.update { it.with(slot.setting, choice) }

    var swipeUp: String
        get() = this[GestureSlot.SWIPE_UP]
        set(choice) {
            this[GestureSlot.SWIPE_UP] = choice
        }

    var swipeDown: String
        get() = this[GestureSlot.SWIPE_DOWN]
        set(choice) {
            this[GestureSlot.SWIPE_DOWN] = choice
        }

    var doubleTap: String
        get() = this[GestureSlot.DOUBLE_TAP]
        set(choice) {
            this[GestureSlot.DOUBLE_TAP] = choice
        }

    val systemActionsFact: CapabilityFact get() = capabilities().read(Capability.SYSTEM_ACTIONS)

    val systemActionsOffered: Boolean get() = systemActionsFact.state != CapabilityState.UNSUPPORTED

    fun forget(panel: String) {
        for (slot in GestureSlot.entries) if (this[slot] == panel) set(slot, slot.setting.default)
    }

    companion object {
        const val NONE = GestureAction.NONE
        const val LOCK = GestureAction.LOCK
    }
}

internal fun Runtime.panelOf(choice: String) = choice.takeIf { it != Gestures.NONE }?.takeIf { widgets.panelInstance(it) != null }

@StringRes
internal fun systemActionLabel(action: SystemAction): Int =
    when (action) {
        SystemAction.SHADE -> R.string.gestures_shade
        SystemAction.QUICK_SETTINGS -> R.string.gestures_quick_settings
        SystemAction.RECENTS -> R.string.gestures_recents
        SystemAction.POWER -> R.string.gestures_power
    }

internal fun gestureText(
    context: Context,
    action: GestureAction,
    offered: Boolean,
    nameOf: (String) -> String?,
): String = gestureText(context, action, offered, nameOf) { null }

internal fun gestureText(
    context: Context,
    action: GestureAction,
    offered: Boolean,
    nameOf: (String) -> String?,
    nameOfAction: (String) -> String?,
): String {
    val text =
        when (action) {
            GestureAction.None -> context.getString(R.string.gestures_nothing)
            is GestureAction.Launcher ->
                when (val word = action.word) {
                    LauncherWord.Style -> context.getString(R.string.settings_style)
                    LauncherWord.Agents -> context.getString(R.string.settings_agents)
                    LauncherWord.Store -> context.getString(R.string.store_widgets_title)
                    LauncherWord.AppStore -> context.getString(R.string.store_apps_title)
                    LauncherWord.Linux -> context.getString(R.string.settings_linux)
                    LauncherWord.Drawer -> context.getString(R.string.gestures_app_drawer)
                    LauncherWord.Settings -> context.getString(R.string.settings_title)
                    LauncherWord.Activity -> context.getString(R.string.activity_title)
                    LauncherWord.Lock -> context.getString(R.string.gestures_lock)
                    LauncherWord.Workspaces -> context.getString(R.string.home_workspaces)
                    LauncherWord.Widgets -> context.getString(R.string.widgets_title)
                    LauncherWord.Voice -> context.getString(R.string.activity_voice)
                    is LauncherWord.Workspace -> word.id
                    is LauncherWord.Page -> context.getString(R.string.gestures_page_number, word.number)
                }
            is GestureAction.Device -> context.getString(systemActionLabel(action.action))
            is GestureAction.Panel -> nameOf(action.file) ?: action.file.removeSuffix(".owl")
            is GestureAction.QuickView -> context.getString(R.string.gestures_quick_view, nameOf(action.file) ?: action.file.removeSuffix(".owl"))
            is GestureAction.AppAction -> nameOfAction(action.opaqueId) ?: context.getString(R.string.gestures_action_unavailable, action.opaqueId)
        }
    return if (action.needsService && !offered) context.getString(R.string.gestures_not_in_build, text) else text
}

internal fun Runtime.gestureLabel(choice: String) =
    gestureText(
        gestures.context,
        GestureAction.of(choice),
        gestures.systemActionsOffered,
        nameOf = { file ->
            widgets.specs.firstOrNull { it.file.name == file }?.let(::panelName)
                ?: if (widgets.loaded) gestures.context.getString(R.string.gestures_missing, file) else null
        },
        nameOfAction = { id ->
            boundAppActions.get(id)?.takeIf { isBoundAppActionAvailable(id) }?.label?.let {
                gestures.context.getString(R.string.gestures_app_action, it)
            }
        },
    )

internal fun Runtime.panelName(spec: WidgetSpec) =
    if (spec.file.name == WidgetEngine.DRAWER && spec.name == widgets.specs.firstOrNull { it.file.name == WidgetEngine.STOCK_DRAWER }?.name) {
        gestures.context.getString(R.string.gestures_app_drawer)
    } else {
        spec.name
    }

internal fun Runtime.gestureProblems(): List<Pair<String, List<String>>> {
    val context = gestures.context
    val drawer =
        widgets.drawerPanel()?.let { if (it == WidgetEngine.STOCK_DRAWER) context.getString(R.string.gestures_stock_drawer) else gestureLabel(it) }
            ?: context.getString(R.string.gestures_nothing)
    val drawerShows = context.getString(R.string.gestures_drawer_shows, drawer)
    val meanwhile =
        linkedMapOf(gestures.swipeUp to drawerShows, WidgetEngine.DRAWER to drawerShows) +
            GestureSlot.entries.mapNotNull { slot -> slot.nothing?.let { gestures[slot] to context.getString(it) } }
    val panels =
        meanwhile.mapNotNull { (choice, what) ->
            val spec = widgets.panels().firstOrNull { it.file.name == choice && it.error != null } ?: return@mapNotNull null
            spec.file.name to listOf(context.getString(R.string.gestures_until_fixed, what, spec.error!!.lineSequence().first()))
        }
    val keys = widgets.specs.firstOrNull { it.file.name == WidgetEngine.KEYBAR && it.error != null }?.let { it.file.name to listOf(context.getString(R.string.gestures_keybar_until_fixed, it.error!!.lineSequence().first())) }
    val strip =
        widgets.specs.firstOrNull { it.file.name == WidgetEngine.STRIP && it.error != null && LauncherStyle.recentApps }
            ?.let { it.file.name to listOf(context.getString(R.string.gestures_strip_until_fixed, it.error!!.lineSequence().first())) }
    return panels + listOfNotNull(keys, strip)
}

internal fun Modifier.finishDrawerGestureAtRoot(state: LauncherState): Modifier =
    pointerInput(state) {
        var contact = 0L
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val finishedContact = ++contact
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
            } while (event.changes.any { it.pressed })
            state.finishDrawerGestureAtRoot { contact == finishedContact }
        }
    }

internal fun swipeCompletes(travel: Float, velocity: Float): Boolean =
    when {
        travel == 0f -> false
        velocity != 0f && (velocity < 0f) == (travel < 0f) && kotlin.math.abs(velocity) > 800f -> true
        else -> kotlin.math.abs(travel) > 0.1f
    }

internal fun shouldOpenDrawer(progress: Float, velocity: Float, lastDragUp: Boolean): Boolean =
    when {
        velocity < -800f -> true
        velocity > 800f -> false
        velocity == 0f && progress > 0.05f -> lastDragUp
        else -> progress > 0.2f
    }

@Composable
internal fun Modifier.drawerSwipe(
    state: LauncherState,
    enabled: Boolean = true,
): Modifier {
    val screenHeight = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    return draggable(
        orientation = Orientation.Vertical,
        enabled = enabled,
        state = rememberDraggableState { dy -> state.dragBy(-dy / screenHeight) },
        onDragStopped = { velocity -> state.settle(velocity) },
    )
}

private enum class HomeDrag { Undecided, Drawer, Pull, Action, Ignored }

private class DragTrack {
    var kind = HomeDrag.Undecided
    var travel = 0f
    var action: (() -> Unit)? = null
}

@Composable
internal fun Modifier.homeSwipe(
    runtime: Runtime,
    state: LauncherState,
    actions: LauncherActions,
    enabled: Boolean = true,
): Modifier {
    val gestures = runtime.gestures
    val drawerShown by remember(state) { derivedStateOf { state.drawer.value > 0f } }
    // Box is inline in Compose: reading whether the drawer shows here would recompose all of home each time it opens or closes.
    val drags = gestures.swipeUp != Gestures.NONE || gestures.swipeDown != Gestures.NONE || drawerShown
    val screenHeight = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val drag = remember { DragTrack() }
    // Compose drops a drag under way when its handler is replaced.
    return draggable(
        orientation = Orientation.Vertical,
        enabled = enabled && drags,
        state =
            rememberDraggableState { dy ->
                if (drag.kind == HomeDrag.Undecided && dy != 0f) {
                    val choice = GestureAction.of(if (dy < 0f) gestures.swipeUp else gestures.swipeDown)
                    drag.kind =
                        when {
                            state.drawer.value > 0f -> HomeDrag.Drawer
                            dy < 0f && choice.opensDrawer -> HomeDrag.Drawer
                            dy > 0f && runtime.panelOf(gestures.swipeDown) != null -> {
                                state.pulled = gestures.swipeDown
                                HomeDrag.Pull
                            }
                            else -> {
                                drag.action = actions.gesture(choice) { state.show(SettingsPage.Gestures) }
                                if (drag.action != null) HomeDrag.Action else HomeDrag.Ignored
                            }
                        }
                }
                when (drag.kind) {
                    HomeDrag.Drawer -> state.dragBy(-dy / screenHeight)
                    HomeDrag.Pull -> state.pullBy(dy / screenHeight)
                    HomeDrag.Action -> drag.travel += dy / screenHeight
                    else -> {}
                }
            },
        onDragStarted = {
            drag.kind = HomeDrag.Undecided
            drag.travel = 0f
            drag.action = null
            state.startPull()
        },
        onDragStopped = { velocity ->
            when (drag.kind) {
                HomeDrag.Drawer -> state.settle(velocity)
                HomeDrag.Pull -> state.settlePull(velocity)
                HomeDrag.Action -> if (swipeCompletes(drag.travel, velocity)) drag.action?.invoke()
                else -> {}
            }
            drag.kind = HomeDrag.Undecided
        },
    )
}

@Composable
internal fun Modifier.pullSwipe(state: LauncherState): Modifier {
    val screenHeight = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val pushToClose =
        remember(state, screenHeight) {
            object : NestedScrollConnection {
                override fun onPreScroll(
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput || available.y <= 0f || state.pull.value >= 1f) return Offset.Zero
                    state.pullBy(available.y / screenHeight)
                    return Offset(0f, available.y)
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput || available.y >= 0f) return Offset.Zero
                    if (state.pull.value >= 1f) state.startPull()
                    state.pullBy(available.y / screenHeight)
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (state.pull.value >= 1f) return Velocity.Zero
                    state.settlePull(available.y)
                    return available
                }
            }
        }
    return nestedScroll(pushToClose).draggable(
        orientation = Orientation.Vertical,
        state = rememberDraggableState { dy -> state.pullBy(dy / screenHeight) },
        onDragStarted = { state.startPull() },
        onDragStopped = { velocity -> state.settlePull(velocity) },
    )
}

@Composable
fun GesturesScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onAgent: (title: String, prompt: () -> AgentPrompt) -> Unit,
    onStore: () -> Unit,
    onShare: (WidgetSpec) -> Unit,
) {
    val gestures = runtime.gestures
    val choices = gestureChoices(runtime)
    val slots = GestureSlot.entries.filter { it != GestureSlot.ASSISTANT || Assistant.offered(gestures.context) }
    var pickingForSlot by remember { mutableStateOf<GestureSlot?>(null) }
    var rebindId by remember { mutableStateOf<String?>(null) }
    val service = gestures.systemActionsOffered && GestureSlot.entries.any { GestureAction.of(gestures[it]).needsService }
    OverlayPanel(stringResource(R.string.gestures_title), onDismiss, contentWidth = ReadingWidth) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            for ((index, slot) in slots.withIndex()) {
                if (index > 0) Spacer(Modifier.height(8.dp))
                val current = gestures[slot]
                val unlisted = runtime.gestureLabel(current).takeIf { GestureAction.of(current) !is GestureAction.Panel }
                GestureRow(stringResource(slot.label), choices, current, unlisted) { picked ->
                    if (picked == PICK_ACTION_VALUE) {
                        rebindId = null
                        pickingForSlot = slot
                    } else {
                        gestures[slot] = picked
                    }
                }
                val parsed = GestureAction.of(current)
                if (parsed is GestureAction.AppAction && !runtime.isBoundAppActionAvailable(parsed.opaqueId)) {
                    Row(Modifier.padding(start = 6.dp, top = 2.dp)) {
                        PanelAction(stringResource(R.string.gestures_reselect_action)) {
                            rebindId = parsed.opaqueId
                            pickingForSlot = slot
                        }
                    }
                }
                EditPanel(runtime, current, onAgent, onShare)
                if (slot == GestureSlot.ASSISTANT) AssistantNote()
            }
            if (service) {
                ScreenAccessRow(
                    stringResource(R.string.gestures_lock_on),
                    stringResource(R.string.gestures_lock_off),
                    stringResource(R.string.gestures_lock_why),
                    Modifier.padding(start = 6.dp, top = 2.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Button(stringResource(R.string.gestures_store), onStore, Modifier.padding(start = 6.dp), variant = ButtonVariant.Primary)
            Text(
                stringResource(R.string.gestures_hint),
                Modifier.padding(top = 12.dp, start = 14.dp, end = 14.dp),
                tone = TextTone.Muted,
                size = TextSize.Body,
            )
        }
    }
    val slot = pickingForSlot
    if (slot != null) {
        AppActionPickerDialog(
            runtime = runtime,
            onDismiss = { pickingForSlot = null },
            onPick = { app, shortcut ->
                val bound =
                    rebindId?.let { id ->
                        runtime.boundAppActions.rebind(id, app.profile, shortcut.ref.packageName, shortcut.ref.id, "${app.label}: ${shortcut.label}")
                    } ?: runtime.boundAppActions.bind(app.profile, shortcut.ref.packageName, shortcut.ref.id, "${app.label}: ${shortcut.label}")
                gestures[slot] = GestureAction.ACTION + bound.id
                pickingForSlot = null
            },
        )
    }
}

private const val PICK_ACTION_VALUE = "__pick_action__"

@Composable
private fun AppActionPickerDialog(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onPick: (dev.omalauncher.apps.AndroidApp, dev.omalauncher.apps.OfferedShortcut) -> Unit,
) {
    var selectedApp by remember { mutableStateOf<dev.omalauncher.apps.AndroidApp?>(null) }
    val apps = remember { runtime.androidApps.shownApps.filterNot { runtime.androidApps.paused(it.profile) } }
    OverlayPanel(stringResource(R.string.gestures_pick_action), { if (selectedApp != null) selectedApp = null else onDismiss() }, contentWidth = ReadingWidth) {
        val currentApp = selectedApp
        if (currentApp == null) {
            for (app in apps) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { selectedApp = app }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(app.spoken, tone = TextTone.Foreground, size = TextSize.Item, verbatim = true)
                }
            }
        } else {
            val (_, offered) = offeredShortcuts(currentApp.key) { shortcutMenu(runtime, currentApp, page = { 0 }) }
            for (s in offered.orEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPick(currentApp, s) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.label, tone = TextTone.Foreground, size = TextSize.Item, verbatim = true)
                }
            }
        }
    }
}

internal class GestureChoice(
    val value: String,
    val label: String,
    val offered: Boolean = true,
    val verbatim: Boolean = false,
)

@Composable
private fun gestureChoices(runtime: Runtime): List<GestureChoice> {
    val gestures = runtime.gestures
    val offered = gestures.systemActionsOffered
    val panels =
        runtime.widgets.panels().map { panel ->
            val name = runtime.panelName(panel)
            GestureChoice(panel.file.name, if (panel.program == null) uiString(R.string.gestures_has_errors, name) else name, verbatim = true)
        }
    return buildList {
        add(GestureChoice(GestureAction.NONE, stringResource(R.string.gestures_nothing)))
        addAll(panels)
        add(GestureChoice(GestureAction.LAUNCHER + LauncherWord.Widgets.wire, stringResource(R.string.widgets_title)))
        add(GestureChoice(GestureAction.LAUNCHER + LauncherWord.Voice.wire, stringResource(R.string.activity_voice)))
        add(GestureChoice(GestureAction.LAUNCHER + LauncherWord.Workspaces.wire, stringResource(R.string.home_workspaces)))
        for (ws in runtime.workspaces.list()) {
            add(GestureChoice(GestureAction.LAUNCHER + LauncherWord.Workspace(ws.id).wire, ws.name))
        }
        add(GestureChoice(GestureAction.LOCK, stringResource(R.string.gestures_lock), offered))
        for (action in SystemAction.entries) {
            add(GestureChoice(action.wire, stringResource(systemActionLabel(action)), offered))
        }
        for (spec in runtime.widgets.specs) {
            if (runtime.widgets.offersQuickView(spec)) add(GestureChoice(GestureAction.QUICK + spec.file.name, uiString(R.string.gestures_quick_view, runtime.panelName(spec)), verbatim = true))
        }
        for (bound in runtime.boundAppActions.list()) {
            if (runtime.isBoundAppActionAvailable(bound.id)) {
                add(GestureChoice(GestureAction.ACTION + bound.id, stringResource(R.string.gestures_app_action, bound.label)))
            }
        }
        add(GestureChoice(PICK_ACTION_VALUE, stringResource(R.string.gestures_pick_action)))
    }
}

@Composable
private fun EditPanel(
    runtime: Runtime,
    choice: String,
    onAgent: (title: String, prompt: () -> AgentPrompt) -> Unit,
    onShare: (WidgetSpec) -> Unit,
) {
    val spec = runtime.widgets.panels().firstOrNull { it.file.name == choice } ?: return
    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(spec.file.name, tone = TextTone.Muted, size = TextSize.Small, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val editTitle = stringResource(R.string.agent_title_edit, spec.name)
            PanelAction(stringResource(R.string.gestures_edit)) { onAgent(editTitle) { editWidgetPrompt(spec) } }
            PanelAction(stringResource(R.string.gestures_share)) { onShare(spec) }
        }
    }
}

@Composable
private fun PanelAction(
    label: String,
    onClick: () -> Unit,
) {
    Button(label, onClick, variant = ButtonVariant.Secondary)
}

@Composable
private fun AssistantNote() {
    val context = LocalContext.current
    var held by remember { mutableStateOf(Assistant.held(context)) }
    LifecycleResumeEffect(Unit) {
        held = Assistant.held(context)
        onPauseOrDispose {}
    }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(if (held) R.string.gestures_assistant_on else R.string.gestures_assistant_off),
            tone = if (held) TextTone.Positive else TextTone.Muted,
            size = TextSize.Small,
        )
        PanelAction(stringResource(R.string.gestures_assistant_choose)) { runCatching { context.startActivity(Assistant.settings()) } }
    }
}

@Composable
private fun GestureRow(
    label: String,
    choices: List<GestureChoice>,
    current: String,
    unlisted: String?,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val picked = choices.firstOrNull { it.value == current }
    val reason = stringResource(R.string.gestures_build_reason)
    val shown =
        when {
            picked == null -> unlisted ?: stringResource(R.string.gestures_missing, current)
            !picked.offered -> stringResource(R.string.gestures_not_in_build, picked.label)
            else -> picked.label
        }
    Group(card = true, onClick = { open = !open }) {
        LabelRow(
            modifier = Modifier.fillMaxWidth().heightIn(min = if (UiLook.current.groupStyle == GroupStyle.Lines) 48.dp else 24.dp),
            label = { Text(label, size = TextSize.Item) },
            control = {
                Box {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(shown, Modifier.weight(1f, fill = false), tone = TextTone.Accent, size = TextSize.Item, verbatim = true)
                        Symbol(if (open) Glyph.ChevronUp else Glyph.ChevronDown, TextTone.Muted, Modifier.padding(start = 4.dp))
                    }
                    if (open) {
                        Menu(
                            entries =
                                choices.map { choice ->
                                    MenuEntry.Item(
                                        label = choice.label,
                                        onClick = { onPick(choice.value) },
                                        sublabel = if (choice.offered) null else reason,
                                        current = choice == picked,
                                        enabled = choice.offered,
                                        verbatim = choice.verbatim,
                                    )
                                },
                            onDismiss = { open = false },
                            position = BelowAnchorEnd,
                            markerColumn = true,
                        )
                    }
                }
            },
        )
    }
}
