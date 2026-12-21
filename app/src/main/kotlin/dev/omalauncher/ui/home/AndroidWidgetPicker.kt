package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.screenBackground
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.SearchField
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.android.AndroidWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AndroidWidgetPicker(
    runtime: Runtime,
    state: LauncherState,
) {
    if (!state.pickingAndroidWidget) return
    BackHandler { state.pickingAndroidWidget = false }

    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var providers by remember { mutableStateOf<List<AndroidWidgetProvider>>(emptyList()) }

    LaunchedEffect(Unit) {
        providers =
            withContext(Dispatchers.IO) {
                runtime.androidWidgets.providers(runtime.widgets.layout.columns)
            }
    }

    val filtered =
        remember(providers, query) {
            val q = query.trim().lowercase()
            if (q.isEmpty()) {
                providers
            } else {
                providers.filter {
                    q in it.appLabel.lowercase() || q in it.label.lowercase() || q in it.provider.packageName.lowercase()
                }
            }
        }

    val grouped =
        remember(filtered) {
            filtered.groupBy { it.appLabel to it.profile }.entries.toList()
        }

    Box(
        Modifier
            .fillMaxSize()
            .screenBackground(alpha = 0.94f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {}
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
            SearchField(
                query = query,
                onChange = { query = it },
                onGo = {
                    val first = filtered.firstOrNull() ?: return@SearchField
                    state.pickingAndroidWidget = false
                    state.onAddAndroidWidget(first, state.currentPage)
                },
                placeholder = stringResource(R.string.home_android_widget_search),
            )
            Spacer(Modifier.height(14.dp))
            if (grouped.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.home_android_widget_empty), tone = TextTone.Muted)
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(grouped, key = { (k, _) -> "${k.first}:${k.second ?: 0L}" }) { (groupKey, items) ->
                        val (appLabel, profile) = groupKey
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .framed(FrameLine.Border, 1.dp, FrameFill.Surface, radius = 16.dp, fillAlpha = 0.7f)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    appLabel,
                                    tone = TextTone.Accent,
                                    size = TextSize.Item,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                    verbatim = true,
                                )
                                if (profile != null) {
                                    Text(
                                        stringResource(R.string.home_android_widget_work),
                                        tone = TextTone.Muted,
                                        size = TextSize.Small,
                                    )
                                }
                            }
                            for (provider in items) {
                                ProviderRow(provider) {
                                    state.pickingAndroidWidget = false
                                    state.onAddAndroidWidget(provider, state.currentPage)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderRow(
    provider: AndroidWidgetProvider,
    onPick: () -> Unit,
) {
    val context = LocalContext.current
    var preview by remember(provider.provider, provider.profile) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(provider.provider, provider.profile) {
        preview =
            withContext(Dispatchers.IO) {
                provider.loadPreview(context)?.let { d ->
                    runCatching { d.toBitmap().asImageBitmap() }.getOrNull()
                }
            }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onPick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val bmp = preview
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = provider.label,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(64.dp).heightIn(max = 64.dp),
            )
        } else {
            Box(Modifier.size(64.dp).framed(radius = 16.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                provider.label,
                style = Mono.copy(fontSize = TextSize.Item),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                "${provider.defaultSize.first}×${provider.defaultSize.second}",
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        }
    }
}
