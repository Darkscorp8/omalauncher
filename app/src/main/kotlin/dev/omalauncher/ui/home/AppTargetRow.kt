package dev.omalauncher.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.appIconOf
import dev.omalauncher.search.SearchTarget
import dev.omalauncher.search.TargetKind
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.ActionChip
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone

@StringRes
internal fun targetKindLabel(kind: TargetKind): Int =
    when (kind) {
        TargetKind.SEARCH -> R.string.search_app_kind_search
        TargetKind.SEND -> R.string.search_app_kind_send
        TargetKind.PLACE -> R.string.search_app_kind_place
    }

@Composable
internal fun AppTargetRow(
    runtime: Runtime,
    onOpen: (SearchTarget) -> Unit,
) {
    val groups = remember(runtime.searchTargets.targets, runtime.androidApps.apps.toList(), runtime.style.style) { runtime.searchTargets.suggested() }
    if (groups.isEmpty()) return
    var all by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((kind, targets) in groups) {
            Text(stringResource(targetKindLabel(kind)), tone = TextTone.Muted, size = TextSize.Small)
            val shown = if (all || targets.size <= FIRST) targets else targets.take(FIRST)
            for (target in shown) TargetChip(runtime, target) { onOpen(target) }
            if (shown.size < targets.size) {
                ActionChip("+${targets.size - shown.size}", { all = true }, Modifier.heightIn(min = 48.dp), line = FrameLine.None, radius = UiLook.current.controlCorners, verbatim = true)
            }
        }
    }
}

@Composable
private fun TargetChip(
    runtime: Runtime,
    target: SearchTarget,
    onClick: () -> Unit,
) {
    val icon = runtime.searchTargets.appOf(target)?.let { appIconOf(runtime, "a:${it.key}", mono = false, requestIfMissing = true) }
    ActionChip(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
        line = FrameLine.None,
        radius = UiLook.current.controlCorners,
    ) {
        if (icon != null) Image(icon, null, Modifier.size(22.dp))
        Text(target.name, maxLines = 1, size = TextSize.Body, verbatim = true)
    }
}

private const val FIRST = 6
