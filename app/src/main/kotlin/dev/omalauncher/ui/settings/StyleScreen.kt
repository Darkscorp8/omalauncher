package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.ReadingWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.UiLook
import dev.omalauncher.theme.NavigationLayout
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.kit.NavigationGroup
import dev.omalauncher.ui.kit.NavigationItem
import dev.omalauncher.ui.kit.Note

@Composable
fun StyleScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onPage: (SettingsPage) -> Unit,
) {
    val linux = runtime.bootstrap.state.collectAsState().value == LinuxState.Installed
    OverlayPanel(stringResource(R.string.style_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        val tiled = UiLook.current.navigation == NavigationLayout.Tiles
        val appearance =
            listOf(
                NavigationItem(stringResource(R.string.style_page_look), Icons.Palette, runtime.themes.current?.title) { onPage(SettingsPage.StyleLook) },
                NavigationItem(stringResource(R.string.style_home_screen), Icons.Layers) { onPage(SettingsPage.StyleHome) },
            )
        val shortcuts =
            listOf(
                NavigationItem(stringResource(R.string.style_page_tiles), Icons.Widget) { onPage(SettingsPage.StyleTiles) },
                NavigationItem(stringResource(R.string.style_icons), Icons.App) { onPage(SettingsPage.StyleIcons) },
                NavigationItem(stringResource(R.string.style_text), Icons.Title) { onPage(SettingsPage.StyleText) },
                NavigationItem(stringResource(R.string.style_page_animation), Icons.Play) { onPage(SettingsPage.StyleAnimation) },
            )
        val tools =
            listOfNotNull(
                NavigationItem(stringResource(R.string.style_search_section), Icons.Search) { onPage(SettingsPage.StyleSearch) },
                if (linux) NavigationItem(stringResource(R.string.style_terminal), Icons.TextFile) { onPage(SettingsPage.StyleTerminal) } else null,
                NavigationItem(stringResource(R.string.style_page_bars), Icons.Panel) { onPage(SettingsPage.StyleBars) },
            )
        LazyColumn(contentPadding = LocalPanelScrollEnd.current, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tiled) {
                item { NavigationGroup(appearance, allowPairs = false) }
                item { NavigationGroup(shortcuts) }
            } else {
                item { NavigationGroup(appearance + shortcuts) }
            }
            item { NavigationGroup(tools, allowPairs = false) }
            if (linux) {
                item {
                    Note(stringResource(R.string.style_more_settings, "~/${StyleStore.GUEST_DIR}/defaults.toml"), verbatim = true)
                }
            }
        }
    }
}
