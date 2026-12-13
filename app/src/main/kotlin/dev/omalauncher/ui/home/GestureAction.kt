package dev.omalauncher.ui.home

import dev.omalauncher.system.SystemAction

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

    val needsService: Boolean
        get() = this is Device || this is Launcher && word == LauncherWord.Lock

    fun text(): String =
        when (this) {
            None -> NONE
            is Launcher -> if (word == LauncherWord.Lock) LOCK else "$LAUNCHER${word.wire}"
            is Device -> action.wire
            is Panel -> file
        }

    companion object {
        const val NONE = "none"
        const val LOCK = "lock"
        const val LAUNCHER = "launcher:"

        fun of(text: String): GestureAction =
            when {
                text == NONE -> None
                text == LOCK -> Launcher(LauncherWord.Lock)
                text.startsWith(LAUNCHER) -> LauncherWord.of(text.removePrefix(LAUNCHER))?.let(::Launcher) ?: None
                else -> SystemAction.named(text)?.let(::Device) ?: Panel(text)
            }
    }
}
