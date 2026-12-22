package dev.omalauncher.ui.home

import androidx.annotation.StringRes
import dev.omalauncher.R

internal enum class TileKind(
    @StringRes val label: Int,
) {
    Widget(R.string.tile_kind_widget),
    AndroidWidget(R.string.tile_kind_android_widget),
    Stack(R.string.tile_kind_stack),
    App(R.string.tile_kind_app),
}

internal enum class TileAction {
    Edit,
    EditByVoice,
    Rename,
    Look,
    Stack,
    PinTemporary,
    DismissTemporary,
    MakeTemporary,
    QuickView,
    QuickViewFull,
    Share,
    Configure,
    Together,
    TogglePause,
    Usage,
    Permissions,
    ColdReload,
    Remove,
}

internal data class TileFacts(
    val kind: TileKind,
    val title: String?,
    val size: Pair<Int, Int>?,
    val file: String?,
    val spec: Boolean,
    val agent: Boolean = false,
    val voice: Boolean = false,
    val temporary: Boolean = false,
    val canBeTemporary: Boolean = false,
    val paused: Boolean = false,
    val screen: Boolean = false,
    val quickView: Boolean = false,
    val configurable: Boolean = false,
    val look: Boolean = false,
    val pair: Boolean = false,
    val together: Boolean = false,
)

internal data class TileSheet(
    val quick: List<TileAction>,
    val rows: List<TileAction>,
    val maintenance: List<TileAction>,
    val remove: List<TileAction>,
)

internal fun TileFacts.kindLabel(): Int = if (temporary) R.string.tile_kind_temporary else kind.label

internal fun tileSheet(facts: TileFacts): TileSheet {
    val quick =
        buildList {
            if (facts.spec) add(TileAction.Edit)
            if (facts.spec && facts.voice) add(TileAction.EditByVoice)
            if (facts.spec) add(TileAction.Rename)
            if (facts.look) add(TileAction.Look)
        }
    val rows =
        buildList {
            if (facts.kind == TileKind.Widget || facts.kind == TileKind.AndroidWidget) add(TileAction.Stack)
            if (facts.spec && facts.temporary) {
                add(TileAction.PinTemporary)
                add(TileAction.DismissTemporary)
            } else if (facts.spec && facts.canBeTemporary) {
                add(TileAction.MakeTemporary)
            }
            if (facts.spec && facts.screen) add(if (facts.quickView) TileAction.QuickView else TileAction.QuickViewFull)
            if (facts.spec && !facts.agent) add(TileAction.Share)
            if (facts.configurable) add(TileAction.Configure)
            if (facts.pair) add(TileAction.Together)
        }
    val maintenance =
        if (facts.spec) {
            listOf(TileAction.TogglePause, TileAction.Usage, TileAction.Permissions, TileAction.ColdReload)
        } else {
            emptyList()
        }
    return TileSheet(quick, rows, maintenance, listOf(TileAction.Remove))
}

internal fun TileAction.label(facts: TileFacts): Int =
    when (this) {
        TileAction.Edit -> R.string.home_edit
        TileAction.EditByVoice -> R.string.home_edit_by_voice
        TileAction.Rename -> R.string.files_rename
        TileAction.Look -> R.string.home_look
        TileAction.Stack -> R.string.home_stack
        TileAction.PinTemporary -> R.string.home_temporary_pin
        TileAction.DismissTemporary -> R.string.home_temporary_dismiss
        TileAction.MakeTemporary -> R.string.home_temporary
        TileAction.QuickView -> R.string.home_quick_view
        TileAction.QuickViewFull -> R.string.home_quick_view_full
        TileAction.Share -> R.string.home_share
        TileAction.Configure -> R.string.home_android_widget_configure
        TileAction.Together -> if (facts.together) R.string.home_folder_apart else R.string.home_folder_together
        TileAction.TogglePause -> if (facts.paused) R.string.home_widget_resume else R.string.home_widget_pause
        TileAction.Usage -> R.string.home_widget_usage
        TileAction.Permissions -> R.string.home_widget_permissions
        TileAction.ColdReload -> R.string.home_widget_reload
        TileAction.Remove -> R.string.home_remove
    }
