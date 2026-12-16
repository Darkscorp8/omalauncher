package dev.omalauncher.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.StackItem
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.render.LocalHomeCovered

@Composable
internal fun StackTile(
    item: StackItem,
    focused: Boolean,
    inert: Boolean,
    onActiveChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
    renderMember: @Composable (HomeItem, Modifier, Boolean) -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = item.activeIndex) { item.members.size.coerceAtLeast(1) }

    LaunchedEffect(item.activeIndex, item.members.size) {
        if (item.members.isNotEmpty() && pagerState.currentPage != item.activeIndex) {
            pagerState.scrollToPage(item.activeIndex)
        }
    }

    LaunchedEffect(pagerState, item.id, item.members.size) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            if (page in item.members.indices && page != item.activeIndex) {
                onActiveChanged(page)
            }
        }
    }

    val framed =
        if (focused) {
            modifier.frame(1.5.dp, Palette.accent)
        } else {
            modifier
        }

    val homeCovered = LocalHomeCovered.current
    Box(framed.fillMaxSize()) {
        if (item.members.isNotEmpty()) {
            VerticalPager(
                state = pagerState,
                userScrollEnabled = !inert && item.members.size > 1,
                beyondViewportPageCount = 1,
                key = { idx -> item.members.getOrNull(idx)?.key ?: idx },
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                val member = item.members.getOrNull(index) ?: return@VerticalPager
                val isActive = index == pagerState.currentPage && !pagerState.isScrollInProgress
                val memberCovered = remember(homeCovered, pagerState, index) { { homeCovered() || index != pagerState.currentPage } }
                CompositionLocalProvider(LocalHomeCovered provides memberCovered) {
                    renderMember(member, Modifier.fillMaxSize(), isActive)
                }
            }
        }
        if (item.members.size > 1) {
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                for (i in item.members.indices) {
                    val active = i == pagerState.currentPage
                    Box(
                        Modifier
                            .size(if (active) 6.dp else 4.dp)
                            .clip(CircleShape)
                            .background(if (active) Palette.accent else Palette.muted.copy(alpha = 0.55f)),
                    )
                }
            }
        }
    }
}

@Composable
internal fun StackMemberPicker(
    target: HomeItem,
    runtime: Runtime,
    onPickItem: (HomeItem) -> Unit,
    onPickAndroidWidget: () -> Unit,
    onDismiss: () -> Unit,
) {
    val engine = runtime.widgets
    val candidates =
        remember(target.key, engine.pages, engine.stacks.size, engine.androidWidgets.size, engine.specs.size) {
            engine.pages
                .flatMap(engine::itemsOn)
                .filter { it.key != target.key && it !is StackItem && !it.isFace }
        }
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.overlay)
            .focusProperties { canFocus = false }
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(min = 240.dp, max = 360.dp)
                .heightIn(max = 460.dp)
                .frame(2.dp, Palette.accent, Palette.background, radius = 20.dp)
                .clickable(enabled = false) {}
                .holdsKeys()
                .padding(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(
                    stringResource(R.string.home_stack_pick_title),
                    style = Mono.copy(color = Palette.accent, fontSize = TextSize.Title),
                    modifier = Modifier.weight(1f),
                )
                BracketAction(stringResource(R.string.home_news_close), Palette.muted, onClick = onDismiss)
            }
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onPickAndroidWidget)
                    .padding(vertical = 8.dp),
            ) {
                BasicText(
                    stringResource(R.string.home_stack_pick_android),
                    style = Mono.copy(color = Palette.accent, fontSize = TextSize.Item),
                )
            }
            if (candidates.isEmpty()) {
                BasicText(
                    stringResource(R.string.home_stack_pick_empty),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    modifier = Modifier.padding(vertical = 10.dp),
                )
            } else {
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(candidates, key = { it.key }) { candidate ->
                        val label =
                            when (candidate) {
                                is WidgetItem -> candidate.spec.name
                                is AndroidWidgetItem -> candidate.label ?: candidate.provider.shortClassName
                                is Shortcut -> runtime.shortcutLabel(candidate)
                                is Folder -> candidate.name ?: stringResource(R.string.home_folder)
                                is StackItem -> candidate.id
                            }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPickItem(candidate) }
                                .padding(vertical = 8.dp),
                        ) {
                            BasicText(
                                label,
                                style = Mono.copy(fontSize = TextSize.Item),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
