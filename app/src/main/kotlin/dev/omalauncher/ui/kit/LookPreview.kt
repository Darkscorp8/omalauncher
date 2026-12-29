package dev.omalauncher.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.SettingsPage
import dev.omalauncher.ui.Icons
import dev.omalauncher.graphics.screenDecodeSide
import dev.omalauncher.graphics.sharedScreenRaster
import dev.omalauncher.theme.MenuStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook
import dev.omalauncher.widgets.render.Backdrop
import dev.omalauncher.widgets.render.LocalBackdrop
import dev.omalauncher.widgets.render.backdropImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun PreviewBackdrop(
    wallpaper: File?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val context = LocalContext.current
    LocalConfiguration.current
    val side = screenDecodeSide(context)
    val image by produceState<ImageBitmap?>(null, wallpaper, context, side) {
        value = null
        value = wallpaper?.let { withContext(Dispatchers.IO) { sharedScreenRaster(it, side)?.asImageBitmap() } }
    }
    val backdrop = remember(wallpaper) { Backdrop({ wallpaper }, { Backdrop.CENTERED }) }
    val shown = image
    Box(modifier.clip(UiLook.current.shape(18.dp)).background(Palette.background).then(if (shown != null) Modifier.backdropImage(shown, backdrop) else Modifier)) {
        CompositionLocalProvider(LocalBackdrop provides backdrop) { content() }
    }
}

@Composable
internal fun LookPreview(
    modifier: Modifier = Modifier,
    onPage: (SettingsPage) -> Unit,
    compact: Boolean = false,
) {
    val look = UiLook.current
    var enabled by remember { mutableStateOf(true) }
    var sample by remember { mutableStateOf("") }
    val gap = Arrangement.spacedBy(look.space(8.dp))
    Box(modifier.fillMaxWidth().padding(look.space(10.dp))) {
        Surface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(look.space(12.dp)), verticalArrangement = gap) {
                NavigationGroup(
                    listOf(
                        NavigationItem(stringResource(R.string.style_icons), Icons.App) { onPage(SettingsPage.StyleIcons) },
                        NavigationItem(stringResource(R.string.style_search_section), Icons.Search) { onPage(SettingsPage.StyleSearch) },
                    ),
                )
                Group {
                    SwitchRow(
                        label = stringResource(R.string.style_recent_apps),
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        onLabel = stringResource(R.string.kit_on),
                        offLabel = stringResource(R.string.kit_off),
                    )
                }
                if (compact) return@Column
                FlowRow(horizontalArrangement = gap, verticalArrangement = gap) {
                    Button(stringResource(R.string.kit_confirm), { enabled = true }, variant = ButtonVariant.Primary)
                    Button(stringResource(R.string.kit_cancel), { enabled = false })
                    Button(
                        stringResource(R.string.kit_reset),
                        {
                            enabled = true
                            sample = ""
                        },
                        variant = ButtonVariant.Text,
                    )
                    Button(stringResource(R.string.style_remove), { sample = "" }, variant = ButtonVariant.Danger)
                }
                FlowRow(horizontalArrangement = gap, verticalArrangement = gap) {
                    Chip(stringResource(R.string.kit_on), selected = enabled, onClick = { enabled = true })
                    Chip(stringResource(R.string.kit_off), selected = !enabled, onClick = { enabled = false })
                }
                TextField(value = sample, onValueChange = { sample = it }, placeholder = stringResource(R.string.style_look))
                if (look.menuStyle == MenuStyle.Sheet) {
                    InlineActionSheet(
                        title = stringResource(R.string.style_look),
                        items =
                            listOf(
                                SheetItem.Action(stringResource(R.string.style_theme), onClick = {}),
                                SheetItem.Action(stringResource(R.string.style_remove), onClick = {}, danger = true),
                            ),
                    )
                } else {
                    Column(Modifier.menuFrame(look).padding(look.space(4.dp))) {
                        MenuList(
                            entries =
                                listOf(
                                    MenuEntry.Item(stringResource(R.string.style_theme), onClick = {}, current = true),
                                    MenuEntry.Item(stringResource(R.string.style_look), onClick = {}),
                                ),
                            onDismiss = {},
                            rows = MenuRowSize.popup(look),
                        )
                    }
                }
            }
        }
    }
}
