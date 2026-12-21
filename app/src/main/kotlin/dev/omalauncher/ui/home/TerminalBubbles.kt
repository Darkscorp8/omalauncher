package dev.omalauncher.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.system.TaskState
import dev.omalauncher.ui.bubble.BubbleEntry
import dev.omalauncher.ui.bubble.BubbleSize
import dev.omalauncher.ui.bubble.BubbleSource
import dev.omalauncher.ui.bubble.BubbleSpec
import dev.omalauncher.ui.bubble.BubbleSurface
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.terminal.TerminalWindows

internal enum class TerminalMark(
    val line: FrameLine,
) {
    Working(FrameLine.Accent),
    Waiting(FrameLine.Accent),
    Done(FrameLine.Muted),
    Failed(FrameLine.Danger),
    Plain(FrameLine.Border),
}

internal fun terminalMark(
    ended: Boolean,
    run: TaskState?,
): TerminalMark =
    when {
        ended -> if (run == TaskState.FAILED || run == TaskState.INTERRUPTED) TerminalMark.Failed else TerminalMark.Done
        run == TaskState.WAITING_FOR_USER -> TerminalMark.Waiting
        run == TaskState.QUEUED || run == TaskState.RUNNING -> TerminalMark.Working
        run == TaskState.FAILED || run == TaskState.INTERRUPTED -> TerminalMark.Failed
        run == null -> TerminalMark.Plain
        else -> TerminalMark.Done
    }

internal class TerminalBubbles(
    private val runtime: Runtime,
) : BubbleSource {
    private val tiles get() = runtime.terminals

    override fun entries(surface: BubbleSurface): List<BubbleEntry> = tiles.builtInTiles.keys.map { BubbleEntry(it, BubbleSize.SMALL) }

    @Composable
    override fun spec(
        id: String,
        surface: BubbleSurface,
    ): BubbleSpec? {
        val window = tiles.builtInTiles[id] ?: return null
        val pending = remember(id, window, window.hostGeneration) { tiles.pendingBuiltInAttemptId(id, window) }
        DisposableEffect(id, window, pending) {
            if (pending != null) runtime.acknowledgeBuiltInTileAttached(id, window, pending)
            onDispose {}
        }
        val tasks by runtime.taskCenter.tasks.collectAsState()
        val run = window.runId?.let { runId -> tasks.firstOrNull { it.id == JobRunner.taskId(runId) }?.state }
        val mark = terminalMark(window.ended, run)
        val home = surface == BubbleSurface.Home
        val expand = stringResource(R.string.home_terminal_expand)
        val peek: (@Composable () -> Unit)? = if (home && tiles.peeking == id) { { BuiltInTerminalPeek(runtime, tiles, id, window) } } else null
        return BubbleSpec(
            label = window.name,
            tapLabel = if (home) stringResource(R.string.home_terminal_peek) else expand,
            holdLabel = expand,
            onTap = { if (home) tiles.peeking = id.takeUnless { tiles.peeking == id } else open(id, window) },
            onHold = { open(id, window) },
            onDrop = {
                if (!home && !window.ended) runtime.openHomeTask()
                tiles.askToClose(id, window)
            },
            panel = peek,
            face = { pressed -> TerminalFace(runtime, window, mark, pressed) },
        )
    }

    private fun open(
        id: String,
        window: TerminalWindows.Window,
    ) {
        if (runtime.expandBuiltInTile(window)) return
        tiles.peeking = id
        runtime.openHomeTask()
    }
}

@Composable
private fun TerminalFace(
    runtime: Runtime,
    window: TerminalWindows.Window,
    mark: TerminalMark,
    pressed: Boolean,
) {
    val icon = remember(window) { runtime.iconNamed(window.agent?.name ?: window.name) }
    val shrink by animateFloatAsState(if (pressed) 0.9f else 1f, label = "press")
    Box(
        Modifier
            .fillMaxSize()
            .padding(4.dp)
            .graphicsLayer {
                scaleX = shrink
                scaleY = shrink
            }.framed(line = mark.line, width = if (mark == TerminalMark.Waiting) 3.dp else 2.dp, fill = FrameFill.Surface, radius = BubbleSize.SMALL / 2),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Image(icon, null, Modifier.size(30.dp).clip(CircleShape))
        } else {
            Text(window.name.take(1), tone = TextTone.Foreground, verbatim = true)
        }
        if (mark == TerminalMark.Waiting) {
            Box(Modifier.align(Alignment.TopEnd).size(12.dp).framed(FrameLine.None, fill = FrameFill.Accent, radius = 6.dp))
        }
    }
}
