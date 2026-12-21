package dev.omalauncher.ui.files

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.storage.PhoneStorage
import dev.omalauncher.storage.Progress
import dev.omalauncher.R
import dev.omalauncher.linux.GuestEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.Icons
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.PanelPadding
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Icon
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.MenuList
import dev.omalauncher.ui.kit.MenuRowSize
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.kit.menuPanel
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.uiString
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.bleed
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.menuLongPresses
import dev.omalauncher.storage.extension

@Composable
internal fun Breadcrumbs(
    path: String,
    onNavigate: (String) -> Unit,
) {
    val phone = path.startsWith(FilesFs.PHONE)
    val root = if (phone) FilesFs.PHONE + "/" else "/"
    val parts = path.removePrefix(FilesFs.PHONE).split('/').filter { it.isNotEmpty() }
    val crumbs = listOf((if (phone) stringResource(R.string.files_place_phone_folders) else "/") to root) + parts.indices.map { i -> parts[i] to root + parts.take(i + 1).joinToString("/") }
    val state = rememberLazyListState()
    LaunchedEffect(path) { state.scrollToItem(crumbs.lastIndex) }
    LeftToRight {
    LazyRow(
        Modifier.bleed(PanelPadding),
        state = state,
        contentPadding = PaddingValues(horizontal = PanelPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(crumbs.size) { i ->
            val (label, target) = crumbs[i]
            val last = i == crumbs.lastIndex
            if (i > 1 || (phone && i == 1)) Symbol(Glyph.ChevronRight, TextTone.Muted, Modifier.padding(horizontal = 2.dp))
            Text(
                label,
                Modifier.clip(LauncherStyle.shape(8.dp)).clickable(enabled = !last) { onNavigate(target) }.padding(horizontal = 6.dp, vertical = 6.dp),
                tone = if (last) TextTone.Accent else TextTone.Muted,
                verbatim = true,
            )
        }
    }
    }
}

@Composable
internal fun Places(
    path: String,
    phoneFolders: List<String>,
    exists: (String) -> Boolean,
    onNavigate: (String) -> Unit,
) {
    val linux by
        produceState(emptyList<Pair<Int, String>>(), path) {
            value =
                withContext(Dispatchers.IO) {
                    listOf(
                        R.string.files_home to "/root",
                        R.string.files_place_config to "/root/.config",
                        R.string.files_place_downloads to "/root/Downloads",
                        R.string.files_place_sdcard to PhoneStorage.GUEST,
                        R.string.files_place_system to "/",
                    )
                        .filter { exists(it.second) }
                }
        }
    val places =
        linux.map { (label, target) -> stringResource(label) to target } +
            (stringResource(R.string.files_place_phone_folders) to FilesFs.PHONE + "/") +
            phoneFolders.map { it to FilesFs.PHONE + "/" + it }
    LazyRow(Modifier.bleed(PanelPadding), contentPadding = PaddingValues(horizontal = PanelPadding - 8.dp)) {
        items(places) { (label, target) ->
            Button(label, { onNavigate(target) }, variant = if (path == target) ButtonVariant.Primary else ButtonVariant.Text, verbatim = true)
        }
    }
}

@Composable
internal fun FileRow(
    entry: GuestEntry,
    dates: FileDates,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    onDrag: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    Row(
        modifier
            .fillMaxWidth()
            .framed(
                line = if (selected) FrameLine.Accent else FrameLine.None,
                width = 2.dp,
                fill = if (selected) FrameFill.Tint else FrameFill.Surface,
                radius = 12.dp,
            )
            .menuLongPresses(onLongClick)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val dragMod =
            if (onDrag != null && !selected) {
                Modifier.pointerInput(entry.path) {
                    detectDragGestures { _, _ -> onDrag() }
                }
            } else {
                Modifier
            }
        Box(Modifier.size(24.dp).then(dragMod), contentAlignment = Alignment.Center) {
            if (selected) {
                Symbol(Glyph.Check, TextTone.Accent, fontSize = TextSize.Title)
            } else {
                val icon =
                    when {
                        entry.isDir -> Icons.Folder
                        isImage(entry.name) -> Icons.Image
                        extension(entry.name) in TEXT_EXTENSIONS -> Icons.TextFile
                        else -> Icons.File
                    }
                Icon(icon, null, Modifier.size(20.dp), tone = if (entry.isDir) TextTone.Accent else TextTone.Muted)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            BasicText(
                entry.name + if (entry.isLink) " ↗" else "",
                style = Mono.copy(fontSize = TextSize.Item),
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            val detail =
                if (entry.isDir) {
                    entry.children?.let { pluralStringResource(R.plurals.files_items, it, it) } ?: stringResource(R.string.files_folder)
                } else {
                    Formatter.formatShortFileSize(context, entry.size) + " · " + dates.format(entry.modified)
                }
            Text(detail, tone = TextTone.Muted, size = TextSize.Small, maxLines = 1)
        }
        if (entry.isDir) Symbol(Glyph.ChevronRight, TextTone.Accent, fontSize = TextSize.Title)
    }
}

@Composable
internal fun SelectionBar(
    modifier: Modifier,
    onSelectAll: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onDelete: () -> Unit,
    onRename: (() -> Unit)?,
    onShare: (() -> Unit)?,
    onOpenWith: (() -> Unit)?,
    onEdit: (() -> Unit)?,
) {
    var menu by remember { mutableStateOf(false) }
    BottomBar(modifier) {
        Button(stringResource(R.string.files_copy), onClick = onCopy, variant = ButtonVariant.Primary)
        Button(stringResource(R.string.files_cut), onClick = onCut, variant = ButtonVariant.Primary)
        Button(stringResource(R.string.files_delete), onClick = onDelete, variant = ButtonVariant.Danger)
        Spacer(Modifier.weight(1f))
        Box {
            Button(stringResource(R.string.files_more), onClick = { menu = true }, variant = ButtonVariant.Text)
            if (menu) {
                MenuPopup(
                    listOfNotNull(
                        stringResource(R.string.files_select_all) to onSelectAll,
                        onRename?.let { stringResource(R.string.files_rename) to it },
                        onEdit?.let { stringResource(R.string.files_edit) to it },
                        onOpenWith?.let { stringResource(R.string.files_open_with) to it },
                        onShare?.let { stringResource(R.string.files_share) to it },
                    ),
                    onDismiss = { menu = false },
                    alignment = Alignment.BottomEnd,
                )
            }
        }
    }
}

@Composable
internal fun PasteBar(
    modifier: Modifier,
    paste: FocusRequester,
    count: Int,
    cut: Boolean,
    onCancel: () -> Unit,
    onPaste: () -> Unit,
) {
    BottomBar(modifier) {
        Text(
            pluralStringResource(R.plurals.files_items, count, count),
            Modifier.weight(1f).padding(start = 6.dp),
            tone = TextTone.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Button(stringResource(R.string.files_cancel), onClick = onCancel, variant = ButtonVariant.Text)
        Button(stringResource(if (cut) R.string.files_move_here else R.string.files_paste_here), onPaste, modifier = Modifier.focusRequester(paste), variant = ButtonVariant.Primary)
    }
}

@Composable
internal fun TransferBar(
    modifier: Modifier,
    progress: Progress,
    onCancel: () -> Unit,
) {
    BottomBar(modifier) {
        Text(
            uiString(R.string.files_transfer_progress, progress.done, progress.total, progress.current.orEmpty()),
            Modifier.weight(1f).padding(start = 6.dp),
            tone = TextTone.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            verbatim = true,
        )
        Button(stringResource(R.string.files_cancel), onClick = onCancel, variant = ButtonVariant.Text)
    }
}

@Composable
private fun BottomBar(
    modifier: Modifier,
    content: @Composable FlowRowScope.() -> Unit,
) {
    Group(card = true, cardPadding = 6.dp, modifier = modifier.padding(top = 8.dp)) {
        FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@Composable
internal fun MenuPopup(
    items: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit,
    alignment: Alignment = Alignment.TopEnd,
) {
    Popup(alignment = alignment, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        LauncherDirection {
            Box(Modifier.holdsKeys()) {
                MenuList(
                    items.map { (label, action) -> MenuEntry.Item(label, action) },
                    onDismiss,
                    MenuRowSize(horizontal = 18.dp, vertical = 13.dp, text = TextSize.Item, glyph = TextSize.Item),
                    Modifier.menuPanel(UiLook.current, 200.dp),
                )
            }
        }
    }
}
