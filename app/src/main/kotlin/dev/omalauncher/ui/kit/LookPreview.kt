package dev.omalauncher.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.graphics.decodeForScreen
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
    val image by produceState<ImageBitmap?>(null, wallpaper, context) {
        value = null
        value = wallpaper?.let { withContext(Dispatchers.IO) { decodeForScreen(it, context)?.asImageBitmap() } }
    }
    val backdrop = remember(wallpaper) { Backdrop({ wallpaper }, { Backdrop.CENTERED }) }
    val shown = image
    Box(modifier.background(Palette.background).then(if (shown != null) Modifier.backdropImage(shown, backdrop) else Modifier)) {
        CompositionLocalProvider(LocalBackdrop provides backdrop) { content() }
    }
}

@Composable
internal fun LookPreview(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val look = UiLook.current
    Box(modifier.fillMaxWidth().padding(look.space(8.dp))) {
        Surface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(look.space(12.dp)), verticalArrangement = Arrangement.spacedBy(look.space(8.dp))) {
                Row(horizontalArrangement = Arrangement.spacedBy(look.space(8.dp))) {
                    Button(stringResource(R.string.kit_confirm), {}, variant = ButtonVariant.Primary)
                    Button(stringResource(R.string.kit_cancel), {}, variant = ButtonVariant.Secondary)
                    Button(stringResource(R.string.kit_reset), {}, variant = ButtonVariant.Text)
                    Button(stringResource(R.string.style_remove), {}, variant = ButtonVariant.Danger)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(look.space(8.dp))) {
                    Chip(stringResource(R.string.kit_on), selected = true, onClick = {})
                    Chip(stringResource(R.string.kit_off), selected = false, onClick = {})
                    Switch(true, {}, stringResource(R.string.kit_on), stringResource(R.string.kit_off))
                }
                if (!compact) {
                    Group {
                        NavRow(stringResource(R.string.style_theme), onClick = {}, value = stringResource(R.string.kit_on))
                        SwitchRow(
                            label = stringResource(R.string.style_frosted_glass),
                            checked = true,
                            onCheckedChange = {},
                            onLabel = stringResource(R.string.kit_on),
                            offLabel = stringResource(R.string.kit_off),
                        )
                    }
                    TextField(value = "", onValueChange = {}, placeholder = stringResource(R.string.style_look))
                }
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
