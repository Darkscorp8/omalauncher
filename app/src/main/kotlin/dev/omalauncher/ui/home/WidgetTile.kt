package dev.omalauncher.ui.home

import androidx.compose.foundation.gestures.detectTapGestures
import dev.omalauncher.widgets.WidgetDependencies
import dev.omalauncher.widgets.WidgetEngine
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.widgets.WidgetHealth
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.render.WidgetContent
import dev.omalauncher.widgets.render.WidgetScreen
import dev.omalauncher.widgets.runtime.WidgetInstance
import dev.omalauncher.ui.BackTitle
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LocalScreenShape
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.PanelPadding
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.ActionChip
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.uiString
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.input.pointer.pointerInput
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.kit.screenBackground
import dev.omalauncher.ui.screenBorder
import dev.omalauncher.ui.tile
import dev.omalauncher.ui.tileHover
import dev.omalauncher.widgets.lang.text

@Composable
internal fun WidgetTile(
    spec: WidgetSpec,
    instance: WidgetInstance?,
    cells: Pair<Int, Int>?,
    focused: Boolean,
    modifier: Modifier,
    onTap: () -> Unit,
    needs: List<String>,
    install: WidgetDependencies.Install?,
    onInstall: () -> Unit,
    onFix: (String) -> Unit,
    recovery: WidgetRecovery,
    waitsForLinux: LinuxPhase? = null,
    onInstallLinux: () -> Unit = {},
    keyboard: Float = 0f,
) {
    val bare = spec.isFace && waitsForLinux == null && instance != null && needs.isEmpty()
    Box(
        modifier
            .then(
                when {
                    !bare -> Modifier.tile(focused)
                    focused -> Modifier.screenBorder(LauncherStyle.focusWidth, LauncherStyle.focusBorder, LocalScreenShape.current)
                    else -> Modifier
                },
            ).tileHover().pointerInput(spec) { detectTapGestures(onTap = { onTap() }) },
    ) {
        if (waitsForLinux != null) {
            if (waitsForLinux != LinuxPhase.Checking && waitsForLinux != LinuxPhase.Installed) {
                LinuxPlaceholder(spec.name, waitsForLinux, onInstallLinux)
            }
        } else if (instance != null && needs.isNotEmpty()) {
            LauncherDirection {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(spec.name, tone = TextTone.Muted, verbatim = true)
                Text(uiString(R.string.home_widget_needs, needs.joinToString(", ")), verbatim = true)
                when (install) {
                    WidgetDependencies.Install.Running -> Text(stringResource(R.string.home_installing), tone = TextTone.Accent)
                    is WidgetDependencies.Install.Failed -> {
                        Text(install.log.lines().lastOrNull { it.isNotBlank() }.orEmpty(), tone = TextTone.Danger, size = TextSize.Small, maxLines = 2, verbatim = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ActionChip(stringResource(R.string.home_retry), onInstall)
                            ActionChip(stringResource(R.string.home_fix_with_agent), { onFix(install.log) }, tone = TextTone.Muted, line = FrameLine.Muted)
                        }
                    }
                    null -> ActionChip(stringResource(R.string.home_install), onInstall)
                }
            }
            }
        } else if (instance != null && instance.stopped) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.home_widget_stopped), tone = TextTone.Danger)
                ActionChip(stringResource(R.string.home_retry), instance::resume)
            }
        } else if (instance == null) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(spec.file.name, tone = TextTone.Danger, verbatim = true)
                Text(spec.error.orEmpty(), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                RecoveryActions(recovery)
            }
        } else if (bare) {
            val top = if (instance.showsStatusBar()) WindowInsets.statusBars.union(WindowInsets.displayCutout) else WindowInsets.displayCutout
            val covered = top.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal).union(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
            WidgetContent(instance, Modifier.fillMaxSize(), cells, if (instance.program.edge) WindowInsets(0, 0, 0, 0) else covered)
            ScreenInset(instance, face = true, keyboard = keyboard)
            if (instance.program.edge) EdgeFaceInsets(instance, covered)
        } else {
            WidgetContent(instance, Modifier.fillMaxSize(), cells)
        }
        if (instance != null && recovery.health != WidgetHealth.RUNNING) {
            RecoveryBanner(spec, recovery, Modifier.align(Alignment.BottomStart))
        }
    }
}

@Composable
internal fun QuietTile(
    spec: WidgetSpec,
    instance: WidgetInstance,
    cells: Pair<Int, Int>,
    modifier: Modifier,
) = WidgetTile(
    spec = spec,
    instance = instance,
    cells = cells,
    focused = false,
    modifier = modifier,
    onTap = {},
    needs = emptyList(),
    install = null,
    onInstall = {},
    onFix = {},
    recovery = WidgetRecovery(health = WidgetHealth.RUNNING, restorable = false, edit = {}, retry = {}, restore = {}, disable = {}, tryOnce = {}),
)

internal class WidgetRecovery(
    val health: WidgetHealth,
    val restorable: Boolean,
    val edit: () -> Unit,
    val retry: () -> Unit,
    val restore: () -> Unit,
    val disable: () -> Unit,
    val tryOnce: () -> Unit,
)

@Composable
private fun RecoveryBanner(
    spec: WidgetSpec,
    recovery: WidgetRecovery,
    modifier: Modifier,
) {
    val message =
        if (recovery.health == WidgetHealth.STALE) {
            stringResource(R.string.home_widget_stale, spec.error.orEmpty().lineSequence().first())
        } else {
            stringResource(R.string.home_widget_stopped)
        }
    LauncherDirection {
        Column(
            modifier.fillMaxWidth().framed(line = FrameLine.None, fill = FrameFill.Glass, radius = 0.dp).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                message,
                tone = if (recovery.health == WidgetHealth.STALE) TextTone.Danger else TextTone.Muted,
                size = TextSize.Small,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                verbatim = true,
            )
            RecoveryActions(recovery)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecoveryActions(recovery: WidgetRecovery) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (recovery.health == WidgetHealth.QUARANTINED) {
            ActionChip(stringResource(R.string.home_widget_try), recovery.tryOnce)
        } else {
            ActionChip(stringResource(R.string.home_retry), recovery.retry)
            if (recovery.restorable) ActionChip(stringResource(R.string.home_widget_restore), recovery.restore)
            ActionChip(stringResource(R.string.home_widget_disable), recovery.disable, tone = TextTone.Muted, line = FrameLine.Muted)
        }
        ActionChip(stringResource(R.string.home_edit), recovery.edit, tone = TextTone.Muted, line = FrameLine.Muted)
    }
}

@Composable
private fun LinuxPlaceholder(
    name: String,
    phase: LinuxPhase,
    onInstall: () -> Unit,
) {
    val stopped = phase == LinuxPhase.Stopped
    LauncherDirection {
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(name, tone = TextTone.Muted, maxLines = 1, verbatim = true)
        Spacer(Modifier.weight(1f))
        Text(stringResource(if (stopped) R.string.home_widget_linux_stopped else R.string.home_widget_needs_linux), tone = TextTone.Accent)
        Text(
            stringResource(R.string.home_widget_needs_linux_text),
            tone = TextTone.Muted,
            size = TextSize.Small,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val button =
            when (phase) {
                LinuxPhase.Stopped -> R.string.home_start_linux
                LinuxPhase.Installing -> R.string.home_installing
                else -> R.string.home_install
            }
        ActionChip(stringResource(button), onInstall)
    }
    }
}

@Composable
internal fun OwlAppWindow(
    spec: WidgetSpec,
    instance: WidgetInstance,
    keys: @Composable () -> Unit = {},
) {
    val title = instance.program.screenTitle?.let { instance.eval(it, instance.root, "title").text() } ?: spec.name
    val up: (() -> Unit)? = if (instance.canGoUp()) { { instance.goUp() } } else null
    val statusBar = instance.showsStatusBar()
    var sides = WindowInsetsSides.Horizontal
    if (!instance.program.edge) sides += WindowInsetsSides.Bottom
    if (statusBar) sides += WindowInsetsSides.Top
    val insets = WindowInsets.safeDrawing.only(sides).union(WindowInsets.ime)
    Column(Modifier.fillMaxSize().screenBackground().windowInsetsPadding(insets)) {
        if (title.isNotEmpty()) Box(Modifier.padding(horizontal = PanelPadding, vertical = 8.dp)) { BackTitle(title, up) }
        WidgetScreen(instance, Modifier.weight(1f).fillMaxWidth())
        keys()
    }
    if (instance.program.edge) ScreenInset(instance)
    ScreenTop(instance, statusBar)
}

internal val LocalOffscreen = staticCompositionLocalOf { false }

@Composable
private fun EdgeFaceInsets(
    instance: WidgetInstance,
    covered: WindowInsets,
) {
    if (LocalOffscreen.current) return
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val top = with(density) { covered.getTop(density).toDp().value.toDouble() }
    val left = with(density) { covered.getLeft(density, direction).toDp().value.toDouble() }
    val right = with(density) { covered.getRight(density, direction).toDp().value.toDouble() }
    SideEffect {
        instance.setScreenTop(top)
        instance.setScreenSides(left, right)
    }
}

@Composable
private fun ScreenTop(
    instance: WidgetInstance,
    statusBar: Boolean,
) {
    if (LocalOffscreen.current) return
    val density = LocalDensity.current
    val covered = if (statusBar) 0 else WindowInsets.displayCutout.getTop(density)
    val dp = with(density) { covered.toDp().value.toDouble() }
    SideEffect { instance.setScreenTop(dp) }
}

@Composable
private fun ScreenInset(
    instance: WidgetInstance,
    face: Boolean = false,
    keyboard: Float = 0f,
) {
    if (LocalOffscreen.current) return
    val density = LocalDensity.current
    val covered =
        if (face) {
            maxOf(WindowInsets.navigationBars.getBottom(density).toFloat(), keyboard)
        } else {
            (WindowInsets.safeDrawing.getBottom(density) - WindowInsets.ime.getBottom(density)).coerceAtLeast(0).toFloat()
        }
    val dp = with(density) { covered.toDp().value.toDouble() }
    SideEffect { instance.setScreenInset(dp) }
}

internal fun screenTitle(
    spec: WidgetSpec,
    instance: WidgetInstance,
): String = instance.program.screenTitle?.let { instance.eval(it, instance.root, "title").text() } ?: spec.name

@Composable
internal fun WidgetScreenPanel(
    spec: WidgetSpec,
    instance: WidgetInstance,
    onDismiss: () -> Unit,
) {
    val title = screenTitle(spec, instance)
    OverlayPanel(title, onDismiss) {
        WidgetScreen(instance, Modifier.weight(1f).fillMaxWidth())
    }
}
