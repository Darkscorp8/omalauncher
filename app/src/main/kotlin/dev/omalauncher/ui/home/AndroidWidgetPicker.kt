package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.Symbol
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.Palette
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
    var opened by remember { mutableStateOf(emptySet<Pair<String, Long?>>()) }
    var providers by remember { mutableStateOf<List<AndroidWidgetProvider>>(emptyList()) }

    LaunchedEffect(Unit) {
        providers =
            withContext(Dispatchers.IO) {
                runtime.androidWidgets.providers(runtime.widgets.layout.columns)
            }
    }

    val filtered =
        remember(providers, query) { providers.filter { it.matches(query) } }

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
                    items(grouped, key = { (k, _) -> "${k.first}:${k.second ?: 0L}" }) { (app, widgets) ->
                        val expanded = query.isNotBlank() || app in opened
                        AppWidgets(runtime, widgets, expanded, onToggle = { opened = if (app in opened) opened - app else opened + app }) { provider ->
                            state.pickingAndroidWidget = false
                            state.onAddAndroidWidget(provider, state.currentPage)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppWidgets(
    runtime: Runtime,
    widgets: List<AndroidWidgetProvider>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onPick: (AndroidWidgetProvider) -> Unit,
) {
    val first = widgets.first()
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(expanded, role = Role.Button) { onToggle() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppIcon(first, 36.dp)
                Column(Modifier.weight(1f)) {
                    Text(first.appLabel, size = TextSize.Item, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
                    if (first.profile != null) Text(stringResource(R.string.home_android_widget_work), tone = TextTone.Muted, size = TextSize.Small)
                }
                Text(widgets.size.toString(), tone = TextTone.Muted, size = TextSize.Item, verbatim = true)
                Symbol(if (expanded) Glyph.ChevronUp else Glyph.ChevronDown, Palette.muted)
            }
            if (expanded) {
                LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(widgets, key = { it.provider.flattenToShortString() }) { ProviderCard(runtime, it) { onPick(it) } }
                }
            }
        }
    }
}

@Composable
private fun ProviderCard(
    runtime: Runtime,
    provider: AndroidWidgetProvider,
    onPick: () -> Unit,
) {
    val (width, height) = naturalSize(provider.defaultSize)
    Column(
        Modifier.width((PreviewHeight * (width / height)).coerceIn(PreviewHeight, PreviewMaxWidth)).clickable(role = Role.Button, onClick = onPick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AndroidWidgetPreview(runtime.androidWidgets, provider, Modifier.fillMaxWidth().height(PreviewHeight))
        Text(provider.label, size = TextSize.Small, maxLines = 2, overflow = TextOverflow.Ellipsis, align = TextAlign.Center, verbatim = true)
        provider.description?.let { Text(it, tone = TextTone.Muted, size = TextSize.Small, maxLines = 3, overflow = TextOverflow.Ellipsis, align = TextAlign.Center, verbatim = true) }
        Text("${provider.defaultSize.first}×${provider.defaultSize.second}", tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
    }
}

private val PreviewHeight = 132.dp

private val PreviewMaxWidth = 260.dp
