package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.omalauncher.R
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.screenBackground
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.render.LocalInputFocus
import dev.omalauncher.widgets.render.WidgetScreen
import dev.omalauncher.widgets.runtime.WidgetInstance

private const val MAX_WIDTH_DP = 360
private const val MAX_HEIGHT_DP = 480
private const val MARGIN_DP = 12
private const val GAP_DP = 8

internal fun quickViewSize(
    window: IntSize,
    maxWidth: Int,
    maxHeight: Int,
    margin: Int,
): IntSize =
    IntSize(
        width = minOf(window.width - 2 * margin, maxWidth).coerceAtLeast(0),
        height = minOf(window.height / 2, maxHeight).coerceAtLeast(0),
    )

internal fun quickViewOffset(
    anchor: IntRect,
    window: IntSize,
    content: IntSize,
    gap: Int,
    margin: Int,
): IntOffset {
    val left = anchor.left.coerceIn(margin, maxOf(margin, window.width - margin - content.width))
    val below = anchor.bottom + gap
    val above = anchor.top - gap - content.height
    val top =
        when {
            below + content.height <= window.height - margin -> below
            above >= margin -> above
            else -> below.coerceIn(margin, maxOf(margin, window.height - margin - content.height))
        }
    return IntOffset(left, top)
}

@Composable
internal fun QuickViewPopup(
    spec: WidgetSpec,
    instance: WidgetInstance,
    onClose: () -> Unit,
    onExpand: () -> Unit,
) {
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val margin = with(density) { MARGIN_DP.dp.roundToPx() }
    val gap = with(density) { GAP_DP.dp.roundToPx() }
    val content = remember(window, density) { quickViewSize(window, with(density) { MAX_WIDTH_DP.dp.roundToPx() }, with(density) { MAX_HEIGHT_DP.dp.roundToPx() }, margin) }
    val position =
        remember(gap, margin) {
            object : PopupPositionProvider {
                override fun calculatePosition(
                    anchorBounds: IntRect,
                    windowSize: IntSize,
                    layoutDirection: LayoutDirection,
                    popupContentSize: IntSize,
                ) = quickViewOffset(anchorBounds, windowSize, popupContentSize, gap, margin)
            }
        }
    val title = screenTitle(spec, instance)
    val close = stringResource(R.string.home_quick_view_close)
    Popup(popupPositionProvider = position, onDismissRequest = onClose, properties = PopupProperties(focusable = true)) {
        LauncherDirection {
            Column(
                Modifier
                    .size(with(density) { content.width.toDp() }, with(density) { content.height.toDp() })
                    .screenBackground()
                    .framed(FrameLine.Accent, 2.dp, FrameFill.Background, radius = 16.dp)
                    .padding(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(title, Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
                    Text(
                        stringResource(R.string.home_quick_view_full),
                        Modifier.clickable(onClick = onExpand).padding(horizontal = 6.dp, vertical = 4.dp),
                        tone = TextTone.Accent,
                        size = TextSize.Small,
                    )
                    Symbol(Glyph.Close, TextTone.Muted, Modifier.clickable(onClick = onClose).padding(6.dp).semantics { contentDescription = close })
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    CompositionLocalProvider(LocalInputFocus provides true) {
                        WidgetScreen(instance, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}
