package dev.omalauncher.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.MenuStyle
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.BelowAnchorStart
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.kit.ActionSheet
import dev.omalauncher.ui.kit.InlineActionSheet
import dev.omalauncher.ui.kit.SheetItem
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.StackItem
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.app

internal fun HomeItem.editSpec(engine: WidgetEngine): WidgetSpec? = (this as? WidgetItem)?.spec ?: (this as? Shortcut)?.owl?.let(engine.specs::app)

internal fun tileFacts(
    item: HomeItem,
    runtime: Runtime,
    voice: Boolean,
): TileFacts {
    val engine = runtime.widgets
    val spec = item.editSpec(engine)
    val kind =
        when (item) {
            is WidgetItem -> TileKind.Widget
            is AndroidWidgetItem -> TileKind.AndroidWidget
            is StackItem -> TileKind.Stack
            else -> TileKind.App
        }
    return TileFacts(
        kind = kind,
        title =
            when (item) {
                is WidgetItem -> item.spec.name
                is AndroidWidgetItem -> item.label
                is Shortcut -> item.label
                else -> null
            },
        size = item.size.takeUnless { kind == TileKind.App },
        file = (item as? WidgetItem)?.spec?.file?.name,
        spec = spec != null,
        agent = spec?.let(engine::isAgentWidget) ?: false,
        voice = voice,
        temporary = spec?.let(engine::isShownTemporary) ?: false,
        canBeTemporary = spec?.let(engine::canBeTemporary) ?: false,
        paused = spec?.let { it.file.name in runtime.widgets.power.paused } ?: false,
        screen = spec?.let { it.program?.screen != null && engine.instance(it) != null } ?: false,
        quickView = spec?.let(engine::canQuickView) ?: false,
        configurable = (item as? AndroidWidgetItem)?.let { runtime.androidWidgets.canConfigure(it.id) } ?: false,
        look = engine.canHaveLook(item),
    )
}

@Composable
internal fun TileActionSheet(
    facts: TileFacts,
    onAction: (TileAction) -> Unit,
    onClose: () -> Unit,
) {
    val sheet = remember(facts) { tileSheet(facts) }
    val kind = stringResource(facts.kindLabel())
    val title = facts.title ?: kind
    val subtitle =
        listOfNotNull(
            kind.takeIf { facts.title != null },
            facts.size?.let { (w, h) -> "${w}×$h" },
            facts.file,
        ).joinToString(" · ").takeIf { it.isNotEmpty() }
    val more = stringResource(R.string.tile_maintenance, sheet.maintenance.size)
    val items =
        buildList<SheetItem> {
            for (action in sheet.quick) {
                add(SheetItem.Icon(action.icon(facts.paused), stringResource(action.label(facts.paused)), onClick = { onAction(action) }))
            }
            for (action in sheet.rows) {
                add(SheetItem.Action(stringResource(action.label(facts.paused)), { onAction(action) }, icon = action.icon(facts.paused)))
            }
            for (action in sheet.maintenance) {
                add(SheetItem.Action(stringResource(action.label(facts.paused)), { onAction(action) }, collapsed = true, icon = action.icon(facts.paused)))
            }
            for (action in sheet.remove) {
                add(SheetItem.Action(stringResource(action.label(facts.paused)), { onAction(action) }, danger = true, icon = action.icon(facts.paused)))
            }
        }
    if (UiLook.current.menuStyle == MenuStyle.Sheet) {
        ActionSheet(title, items, onDismiss = onClose, position = BelowAnchorStart, subtitle = subtitle, moreLabel = more, onClose = onClose, verbatim = true)
    } else {
        InlineActionSheet(title, items, subtitle = subtitle, moreLabel = more, onClose = onClose, verbatim = true)
    }
}

@Composable
private fun TileAction.icon(paused: Boolean): Painter =
    when (this) {
        TileAction.Edit -> Icons.Edit
        TileAction.EditByVoice -> Icons.Voice
        TileAction.Rename -> Icons.Title
        TileAction.Look -> Icons.Palette
        TileAction.Stack -> Icons.Layers
        TileAction.EditStack -> Icons.Edit
        TileAction.PinTemporary -> Icons.Pin
        TileAction.DismissTemporary -> Icons.Close
        TileAction.MakeTemporary -> Icons.Timer
        TileAction.QuickView -> Icons.Eye
        TileAction.QuickViewFull -> Icons.Fullscreen
        TileAction.Share -> Icons.Share
        TileAction.Configure -> Icons.Tune
        TileAction.TogglePause -> if (paused) Icons.Play else Icons.Pause
        TileAction.Usage -> Icons.Usage
        TileAction.Permissions -> Icons.Shield
        TileAction.ColdReload -> Icons.Restart
        TileAction.Remove -> Icons.Delete
    }
