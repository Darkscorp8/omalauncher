package dev.omalauncher.ui.home

import dev.omalauncher.actions.LauncherWord
import dev.omalauncher.system.SystemAction
import dev.omalauncher.theme.Style

internal sealed interface GestureAction {
    data object None : GestureAction

    data class Launcher(
        val word: LauncherWord,
    ) : GestureAction

    data class Device(
        val action: SystemAction,
    ) : GestureAction

    data class Panel(
        val file: String,
    ) : GestureAction

    data class QuickView(
        val file: String,
    ) : GestureAction

    data class AppAction(
        val opaqueId: String,
    ) : GestureAction

    val needsService: Boolean
        get() = this is Device || this is Launcher && word == LauncherWord.Lock

    val opensDrawer: Boolean
        get() = this is Panel || this is Launcher && word == LauncherWord.Drawer

    fun text(): String =
        when (this) {
            None -> NONE
            is Launcher -> if (word == LauncherWord.Lock) LOCK else "$LAUNCHER${word.wire}"
            is Device -> action.wire
            is Panel -> file
            is QuickView -> QUICK + file
            is AppAction -> ACTION + opaqueId
        }

    companion object {
        const val NONE = Style.GESTURE_NONE
        const val LOCK = "lock"
        const val LAUNCHER = "launcher:"
        const val QUICK = "quick:"
        const val ACTION = "action:"

        fun of(text: String): GestureAction =
            when {
                text == NONE -> None
                text == LOCK -> Launcher(LauncherWord.Lock)
                text.startsWith(LAUNCHER) -> LauncherWord.of(text.removePrefix(LAUNCHER))?.let(::Launcher) ?: None
                text.startsWith(QUICK) -> text.removePrefix(QUICK).takeIf { it.isNotEmpty() }?.let(::QuickView) ?: None
                text.startsWith(ACTION) -> text.removePrefix(ACTION).takeIf { it.isNotEmpty() }?.let(::AppAction) ?: None
                else -> SystemAction.named(text)?.let(::Device) ?: Panel(text)
            }
    }
}
