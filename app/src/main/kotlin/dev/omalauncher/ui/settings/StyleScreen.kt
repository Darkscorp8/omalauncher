package dev.omalauncher.ui.settings

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.NavRow
import dev.omalauncher.ui.kit.Note

@Composable
fun StyleScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onPage: (SettingsPage) -> Unit,
) {
    val linux = runtime.bootstrap.state.collectAsState().value == LinuxState.Installed
    OverlayPanel(stringResource(R.string.style_title), onDismiss, scrollsUnderBars = true) {
        LazyColumn(contentPadding = LocalPanelScrollEnd.current) {
            item {
                Group {
                    NavRow(stringResource(R.string.style_page_look), onClick = { onPage(SettingsPage.StyleLook) })
                    NavRow(stringResource(R.string.style_home_screen), onClick = { onPage(SettingsPage.StyleHome) })
                    NavRow(stringResource(R.string.style_page_tiles), onClick = { onPage(SettingsPage.StyleTiles) })
                    NavRow(stringResource(R.string.style_icons), onClick = { onPage(SettingsPage.StyleIcons) })
                    NavRow(stringResource(R.string.style_text), onClick = { onPage(SettingsPage.StyleText) })
                    NavRow(stringResource(R.string.style_page_animation), onClick = { onPage(SettingsPage.StyleAnimation) })
                    NavRow(stringResource(R.string.style_search_section), onClick = { onPage(SettingsPage.StyleSearch) })
                    if (linux) NavRow(stringResource(R.string.style_terminal), onClick = { onPage(SettingsPage.StyleTerminal) })
                    NavRow(stringResource(R.string.style_page_bars), onClick = { onPage(SettingsPage.StyleBars) })
                }
            }
            if (linux) {
                item {
                    Note(stringResource(R.string.style_more_settings, "~/${StyleStore.GUEST_DIR}/defaults.toml"), verbatim = true)
                }
            }
        }
    }
}
