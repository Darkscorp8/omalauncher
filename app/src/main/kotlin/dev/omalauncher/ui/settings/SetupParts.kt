package dev.omalauncher.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.Stage
import kotlinx.coroutines.delay
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Checkbox
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.ProgressBar
import dev.omalauncher.ui.kit.ProgressTrack
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.takesPassedKeys

@Composable
internal fun AgentPicker(
    picked: List<String>,
    onToggle: (String) -> Unit,
) {
    Column {
        Label(stringResource(R.string.linux_agents_label))
        Text(stringResource(R.string.linux_agents_hint), Modifier.padding(top = 4.dp, bottom = 14.dp), tone = TextTone.Hint, size = TextSize.Small)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (agent in AGENTS) Choice(agent.name, stringResource(agent.description), agent.bin in picked) { onToggle(agent.bin) }
        }
    }
}

@Composable
internal fun Choice(
    title: String,
    description: String,
    on: Boolean,
    onToggle: () -> Unit,
) {
    val border by animateColorAsState(if (on) Palette.accent else Palette.border, label = "border")
    Row(
        Modifier
            .fillMaxWidth()
            .frame(if (on) 2.dp else 1.dp, border, if (on) Palette.accent.copy(alpha = 0.08f) else Palette.background, radius = 12.dp)
            .clickable(onClick = onToggle)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, tone = if (on) TextTone.Foreground else TextTone.Subtle, verbatim = true)
            Text(description, tone = TextTone.Hint, size = TextSize.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        Checkbox(on)
    }
}

@Composable
internal fun PrimaryButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .fillMaxWidth()
            .framed(line = FrameLine.None, fill = FrameFill.Accent, radius = 14.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(label, style = Mono.copy(color = Palette.background, fontSize = TextSize.Item, fontWeight = FontWeight.Bold))
    }
}

@Composable
internal fun LinuxProgress(
    state: LinuxState,
    agents: List<Agent>,
    onRetry: () -> Unit,
    onCancel: (() -> Unit)?,
) {
    val failed = state as? LinuxState.Failed
    val working = state as? LinuxState.Installing
    val current = working?.stage ?: failed?.stage ?: Stage.Download
    val log = working?.log ?: failed?.log.orEmpty()
    Text(
        stringResource(if (failed != null) R.string.linux_progress_stopped else R.string.linux_progress_title),
        tone = if (failed != null) TextTone.Danger else TextTone.Foreground,
        size = TextSize.Large,
    )
    Spacer(Modifier.height(24.dp))
    val stages = Stage.entries.filter { it != Stage.Agents || agents.isNotEmpty() }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        for (stage in stages) {
            val status =
                when {
                    stage.ordinal < current.ordinal -> StageStatus.Done
                    stage != current -> StageStatus.Pending
                    failed != null -> StageStatus.Failed
                    else -> StageStatus.Running
                }
            StageRow(
                label = if (stage == Stage.Agents) stringResource(R.string.linux_stage_agents_named, agents.joinToString { it.name }) else stringResource(stage.label),
                status = status,
                detail = working?.takeIf { stage == current }?.step ?: failed?.takeIf { stage == current }?.message,
                progress = working?.takeIf { stage == current }?.progress,
            )
        }
    }
    Spacer(Modifier.height(24.dp))
    if (failed != null) {
        PrimaryButton(stringResource(R.string.linux_try_again), Modifier.takesPassedKeys().passesKeys(), onRetry)
        Spacer(Modifier.height(16.dp))
    }
    if (onCancel != null) {
        Button(stringResource(R.string.linux_cancel_install), onCancel, Modifier.takesPassedKeys().passesKeys(), variant = ButtonVariant.Danger)
        Spacer(Modifier.height(16.dp))
    }
    LogTail(log, expandedByDefault = failed != null)
    if (failed == null) {
        Text(stringResource(R.string.linux_progress_background), Modifier.padding(top = 16.dp), tone = TextTone.Hint, size = TextSize.Small)
    }
}

internal enum class StageStatus { Done, Running, Failed, Pending }

@Composable
internal fun StageRow(
    label: String,
    status: StageStatus,
    detail: String?,
    progress: Float?,
) {
    Row {
        Box(Modifier.width(28.dp)) {
            when (status) {
                StageStatus.Done -> Symbol(Glyph.Check, TextTone.Positive)
                StageStatus.Running -> Spinner()
                StageStatus.Failed -> Symbol(Glyph.Close, TextTone.Danger)
                StageStatus.Pending -> BasicText("·", style = Mono.copy(color = Palette.border))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                label,
                tone = if (status == StageStatus.Pending || status == StageStatus.Done) TextTone.Hint else TextTone.Foreground,
            )
            if (detail != null && status != StageStatus.Done) {
                Text(
                    detail,
                    Modifier.padding(top = 4.dp),
                    tone = if (status == StageStatus.Failed) TextTone.Danger else TextTone.Hint,
                    size = TextSize.Small,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    verbatim = true,
                )
            }
            if (progress != null && status == StageStatus.Running) {
                val shown by animateFloatAsState(progress.coerceIn(0f, 1f), label = "progress")
                ProgressBar(shown, Modifier.padding(top = 8.dp), track = ProgressTrack.Surface)
            }
        }
    }
}

@Composable
private fun Spinner() {
    val frames = "⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏"
    var i by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(80)
            i = (i + 1) % frames.length
        }
    }
    Text(frames[i].toString(), tone = TextTone.Accent, weight = FontWeight.Bold, verbatim = true)
}

@Composable
private fun LogTail(
    log: List<String>,
    expandedByDefault: Boolean,
) {
    if (log.isEmpty()) return
    var expanded by remember(expandedByDefault) { mutableStateOf(expandedByDefault) }
    Column(
        Modifier
            .fillMaxWidth()
            .framed(line = FrameLine.Border, fill = FrameFill.Surface, radius = 10.dp)
            .clickable { expanded = !expanded }
            .padding(12.dp),
    ) {
        Row {
            Label(stringResource(R.string.linux_output))
            Spacer(Modifier.weight(1f))
            Text(stringResource(if (expanded) R.string.linux_output_less else R.string.linux_output_more), tone = TextTone.Accent, size = TextSize.Small)
        }
        Spacer(Modifier.height(6.dp))
        for (line in log.takeLast(if (expanded) 40 else 3)) {
            Text(line, tone = TextTone.Hint, size = TextSize.Small, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
        }
    }
}

@Composable
internal fun Label(text: String) {
    BasicText(text.uppercase(), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small, letterSpacing = 1.5.sp))
}

@Composable
internal fun Appear(
    index: Int,
    content: @Composable () -> Unit,
) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(120L + index * 110L)
        shown.animateTo(1f, tween(450))
    }
    Box(
        Modifier.graphicsLayer {
            alpha = shown.value
            translationY = (1f - shown.value) * 24.dp.toPx()
        },
    ) { content() }
}
