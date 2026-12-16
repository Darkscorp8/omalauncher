package dev.omalauncher.ui.home

import android.widget.FrameLayout
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.omalauncher.R
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.android.AndroidWidgets
import dev.omalauncher.widgets.android.LauncherAppWidgetHostView

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AndroidWidgetTile(
    item: AndroidWidgetItem,
    androidWidgets: AndroidWidgets,
    providerInstalled: Boolean,
    focused: Boolean,
    inert: Boolean,
    onLongPress: () -> Unit,
    onRebind: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val version = androidWidgets.version
    val binding = remember(item.id, version) { androidWidgets.bindingFor(item.id) }
    val hostView =
        remember(item.id, binding?.appWidgetId, version) {
            androidWidgets.createView(item.id, item.provider, item.profile)
        }

    val framed =
        if (focused) {
            modifier.frame(1.5.dp, Palette.accent)
        } else {
            modifier
        }

    if (hostView != null) {
        BoxWithConstraints(framed.fillMaxSize()) {
            val widthDp = maxWidth.value
            val heightDp = maxHeight.value
            key(item.id, binding?.appWidgetId) {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (hostView.parent as? FrameLayout)?.removeView(hostView)
                            addView(
                                hostView,
                                FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        }
                    },
                    update = { container ->
                        val view = (container.getChildAt(0) as? LauncherAppWidgetHostView) ?: hostView
                        view.inert = inert
                        view.onLongPress = onLongPress
                        androidWidgets.updateViewSize(view, widthDp, heightDp)
                    },
                    onRelease = { container ->
                        container.removeAllViews()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    } else {
        Box(
            framed
                .fillMaxSize()
                .frame(1.dp, Palette.border, Palette.background.copy(alpha = 0.72f))
                .combinedClickable(onClick = {}, onLongClick = onLongPress)
                .padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BasicText(
                    item.label ?: item.provider.shortClassName,
                    style = Mono.copy(fontSize = TextSize.Item, textAlign = TextAlign.Center),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (providerInstalled) {
                    BracketAction(stringResource(R.string.home_android_widget_rebind), Palette.accent, onClick = onRebind)
                } else {
                    BasicText(
                        stringResource(R.string.home_android_widget_missing),
                        style = Mono.copy(fontSize = TextSize.Small, color = Palette.muted, textAlign = TextAlign.Center),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
