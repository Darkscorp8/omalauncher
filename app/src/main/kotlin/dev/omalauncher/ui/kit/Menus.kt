package dev.omalauncher.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.omalauncher.R
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.MenuStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys

private val MENU_BORDER = 2.dp

sealed interface MenuEntry {
    class Item(
        val label: String,
        val onClick: () -> Unit,
        val glyph: String? = null,
        val sublabel: String? = null,
        val current: Boolean = false,
        val enabled: Boolean = true,
        val danger: Boolean = false,
        val leading: (@Composable () -> Unit)? = null,
        val verbatim: Boolean = false,
    ) : MenuEntry

    object Separator : MenuEntry
}

internal fun List<MenuEntry>.hasCurrent(): Boolean = any { it is MenuEntry.Item && it.current }

@Composable
fun Menu(
    entries: List<MenuEntry>,
    onDismiss: () -> Unit,
    position: PopupPositionProvider,
    minWidth: Dp = 180.dp,
    markerColumn: Boolean = entries.hasCurrent(),
    header: @Composable ColumnScope.() -> Unit = {},
    footer: @Composable ColumnScope.() -> Unit = {},
) {
    val look = UiLook.current
    val selectedFocus = remember { FocusRequester() }
    MenuPopup(look, position, onDismiss, start = selectedFocus.takeIf { entries.hasCurrent() }, minWidth = minWidth) {
        header()
        MenuEntries(entries, onDismiss, markerColumn, selectedFocus, MenuRowSize.popup(look))
        footer()
    }
}

class MenuRowSize(
    val horizontal: Dp,
    val vertical: Dp,
    val text: TextUnit,
    val glyph: TextUnit,
) {
    companion object {
        fun popup(look: UiLook) =
            MenuRowSize(
                horizontal = look.space(10.dp),
                vertical = look.space(10.dp),
                text = look.textSize(TextSize.Body),
                glyph = look.textSize(TextSize.Item),
            )
    }
}

@Composable
fun MenuList(
    entries: List<MenuEntry>,
    onDismiss: () -> Unit,
    rows: MenuRowSize,
    modifier: Modifier = Modifier,
    header: @Composable ColumnScope.() -> Unit = {},
) {
    Column(modifier) {
        header()
        MenuEntries(entries, onDismiss, markerColumn = entries.hasCurrent(), selectedFocus = null, rows = rows)
    }
}

internal fun Modifier.menuPanel(minWidth: Dp): Modifier =
    width(IntrinsicSize.Max)
        .widthIn(min = minWidth)
        .framed(line = FrameLine.Accent, width = 2.dp, fill = FrameFill.Background, radius = 16.dp)
        .padding(vertical = 6.dp)

@Composable
private fun MenuEntries(
    entries: List<MenuEntry>,
    onDismiss: () -> Unit,
    markerColumn: Boolean,
    selectedFocus: FocusRequester?,
    rows: MenuRowSize,
) {
    for (entry in entries) {
        when (entry) {
            is MenuEntry.Item -> MenuRow(entry, markerColumn, onDismiss, selectedFocus.takeIf { entry.current }, rows)
            MenuEntry.Separator -> Divider(Modifier.padding(vertical = UiLook.current.space(4.dp)))
        }
    }
}

@Composable
private fun MenuRow(
    item: MenuEntry.Item,
    markerColumn: Boolean,
    onDismiss: () -> Unit,
    focus: FocusRequester?,
    rows: MenuRowSize,
) {
    val look = UiLook.current
    val color =
        when {
            item.current -> Palette.accent
            !item.enabled -> Palette.muted
            item.danger -> Palette.red
            else -> Palette.foreground
        }
    val text = Mono.copy(color = color, fontSize = rows.text)
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .then(
                if (item.enabled) {
                    Modifier.clickable {
                        onDismiss()
                        item.onClick()
                    }
                } else {
                    Modifier
                },
            ).padding(horizontal = rows.horizontal, vertical = rows.vertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (markerColumn) BasicText(if (item.current) "● " else "  ", style = Mono.copy(color = Palette.accent, fontSize = rows.text))
        item.glyph?.let { Symbol(it, color, Modifier.padding(end = rows.horizontal), rows.glyph) }
        item.leading?.let { Box(Modifier.padding(end = rows.horizontal)) { it() } }
        Column(Modifier.weight(1f)) {
            BasicText(look.label(item.label, item.verbatim), style = text)
            item.sublabel?.let { BasicText(look.label(it, item.verbatim), style = Mono.copy(color = Palette.muted, fontSize = look.textSize(TextSize.Small))) }
        }
    }
}

@Composable
internal fun MenuPicture(picture: ImageBitmap?) {
    Box(Modifier.size(24.dp)) {
        picture?.let { Icon(it, null, Modifier.size(24.dp), tone = if (LauncherStyle.monochromeIcons) TextTone.Accent else null) }
    }
}

sealed interface SheetItem {
    data class Icon(
        val icon: Painter,
        val label: String,
        val onClick: () -> Unit,
        val verbatim: Boolean = false,
    ) : SheetItem

    data class Action(
        val label: String,
        val onClick: () -> Unit,
        val group: String? = null,
        val value: String? = null,
        val collapsed: Boolean = false,
        val danger: Boolean = false,
        val opensPage: Boolean = false,
        val icon: Painter? = null,
        val verbatim: Boolean = false,
    ) : SheetItem
}

data class SheetGroup(
    val title: String?,
    val rows: List<SheetItem.Action>,
)

data class SheetLayout(
    val icons: List<SheetItem.Icon>,
    val groups: List<SheetGroup>,
    val more: List<SheetItem.Action>,
    val danger: List<SheetItem.Action>,
)

fun sheetLayout(items: List<SheetItem>): SheetLayout {
    val actions = items.filterIsInstance<SheetItem.Action>()
    val danger = actions.filter { it.danger }
    val plain = actions.filterNot { it.danger }
    val collapsed = plain.filter { it.collapsed }
    val groups = plain.filterNot { it.collapsed }.groupBy { it.group }.map { (title, rows) -> SheetGroup(title, rows) }
    return SheetLayout(
        icons = items.filterIsInstance<SheetItem.Icon>(),
        groups = groups,
        more = collapsed,
        danger = danger,
    )
}

@Composable
fun ActionSheet(
    title: String,
    items: List<SheetItem>,
    onDismiss: () -> Unit,
    position: PopupPositionProvider,
    subtitle: String? = null,
    minWidth: Dp = 240.dp,
    moreLabel: String = stringResource(R.string.kit_more),
    onClose: (() -> Unit)? = null,
    verbatim: Boolean = false,
) {
    MenuPopup(UiLook.current, position, onDismiss, start = null, minWidth = minWidth) {
        ActionSheetContent(title, items, subtitle = subtitle, moreLabel = moreLabel, onClose = onClose, verbatim = verbatim)
    }
}

@Composable
fun ActionSheetContent(
    title: String,
    items: List<SheetItem>,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    moreLabel: String = stringResource(R.string.kit_more),
    onClose: (() -> Unit)? = null,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    val layout = remember(items) { sheetLayout(items) }
    var moreOpen by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(look.space(6.dp))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                BasicText(look.label(title, verbatim), style = Mono.copy(color = Palette.foreground, fontSize = look.textSize(TextSize.Title)))
                subtitle?.let { BasicText(look.label(it, verbatim), style = Mono.copy(color = Palette.muted, fontSize = look.textSize(TextSize.Small))) }
            }
            onClose?.let { IconButton(Icons.Close, stringResource(R.string.kit_close), it, tone = TextTone.Muted) }
        }
        if (layout.icons.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top) {
                for (icon in layout.icons) QuickAction(icon)
            }
        }
        for (group in layout.groups) {
            Group(group.title) { for (row in group.rows) ActionRow(row) }
        }
        if (layout.more.isNotEmpty()) {
            Group {
                DisclosureRow(
                    label = moreLabel,
                    expanded = moreOpen,
                    onToggle = { moreOpen = !moreOpen },
                    content = { Group { for (row in layout.more) ActionRow(row) } },
                )
            }
        }
        for (row in layout.danger) DangerRow(row)
    }
}

@Composable
private fun QuickAction(icon: SheetItem.Icon) {
    val look = UiLook.current
    Column(
        Modifier
            .clickable(role = Role.Button, onClick = icon.onClick)
            .padding(horizontal = look.space(8.dp), vertical = look.space(6.dp)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        KitIcon(icon.icon, Palette.foreground)
        BasicText(look.label(icon.label, icon.verbatim), style = Mono.copy(color = Palette.foreground, fontSize = look.textSize(TextSize.Small)))
    }
}

@Composable
fun InlineActionSheet(
    title: String,
    items: List<SheetItem>,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    minWidth: Dp = 240.dp,
    moreLabel: String = stringResource(R.string.kit_more),
    onClose: (() -> Unit)? = null,
    verbatim: Boolean = false,
) {
    Column(
        modifier
            .width(IntrinsicSize.Max)
            .widthIn(min = minWidth)
            .menuFrame(UiLook.current)
            .padding(UiLook.current.space(4.dp)),
    ) {
        ActionSheetContent(title, items, subtitle = subtitle, moreLabel = moreLabel, onClose = onClose, verbatim = verbatim)
    }
}

@Composable
private fun ActionRow(row: SheetItem.Action) {
    NavRow(row.label, row.onClick, value = row.value, chevron = row.opensPage, icon = row.icon, verbatim = row.verbatim)
}

@Composable
private fun DangerRow(row: SheetItem.Action) {
    val look = UiLook.current
    Box(
        Modifier
            .fillMaxWidth()
            .frame(1.dp, Palette.red, radius = look.groupCorners, corners = look.cornerScale)
            .clickable(role = Role.Button, onClick = row.onClick)
            .padding(horizontal = look.space(14.dp), vertical = look.space(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            row.icon?.let { KitIcon(it, Palette.red, Modifier.padding(end = look.space(10.dp))) }
            BasicText(look.label(row.label, row.verbatim), style = Mono.copy(color = Palette.red, fontSize = look.textSize(TextSize.Item)))
        }
    }
}

@Composable
private fun MenuPopup(
    look: UiLook,
    position: PopupPositionProvider,
    onDismiss: () -> Unit,
    start: FocusRequester?,
    minWidth: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val properties = PopupProperties(focusable = true)
    if (look.menuStyle == MenuStyle.Sheet) {
        Popup(alignment = Alignment.BottomCenter, onDismissRequest = onDismiss, properties = properties) {
            LauncherDirection {
                Box(Modifier.fillMaxSize()) {
                    Scrim(Modifier.clickable(onClick = onDismiss), dim = look.menuDim) {}
                    Column(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .sheetFrame(look)
                            .safeDrawingPadding()
                            .holdsKeys(start)
                            .verticalScroll(rememberScrollState())
                            .padding(look.space(14.dp)),
                        content = content,
                    )
                }
            }
        }
    } else {
        Popup(popupPositionProvider = position, onDismissRequest = onDismiss, properties = properties) {
            // Android lays a popup window out left to right unless supportsRtl is set.
            LauncherDirection {
                Column(
                    Modifier
                        .width(IntrinsicSize.Max)
                        .widthIn(min = minWidth)
                        .menuFrame(look)
                        .holdsKeys(start)
                        .verticalScroll(rememberScrollState())
                        .padding(look.space(4.dp)),
                    content = content,
                )
            }
        }
    }
}

internal fun Modifier.menuFrame(look: UiLook): Modifier {
    val border = look.menuBorder
    return frame(
        width = if (border == null) 0.dp else MENU_BORDER,
        color = border ?: Color.Transparent,
        fill = Palette.background,
        radius = look.menuCorners,
        corners = look.cornerScale,
    )
}

private fun Modifier.sheetFrame(look: UiLook): Modifier {
    val radius = look.menuCorners * look.cornerScale
    val shape = RoundedCornerShape(topStart = radius, topEnd = radius)
    val border = look.menuBorder
    return clip(shape)
        .background(Palette.background, shape)
        .then(if (border == null) Modifier else Modifier.border(MENU_BORDER, border, shape))
}
