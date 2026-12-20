package dev.omalauncher.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.theme.MenuStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook

@Composable
internal fun LookPreview(modifier: Modifier = Modifier) {
    val look = UiLook.current
    Box(modifier.fillMaxWidth().background(Palette.background).padding(look.space(8.dp))) {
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
