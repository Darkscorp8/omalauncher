package dev.omalauncher.ui.home

import dev.omalauncher.Runtime
import dev.omalauncher.system.ScreenLock
import dev.omalauncher.ui.settings.SettingsPage

internal sealed interface LauncherWord {
    val wire: String

    data object Style : LauncherWord {
        override val wire = "style"
    }

    data object Agents : LauncherWord {
        override val wire = "agents"
    }

    data object Store : LauncherWord {
        override val wire = "store"
    }

    data object AppStore : LauncherWord {
        override val wire = "store:apps"
    }

    data object Linux : LauncherWord {
        override val wire = "linux"
    }

    data object Drawer : LauncherWord {
        override val wire = "drawer"
    }

    data object Settings : LauncherWord {
        override val wire = "settings"
    }

    data object Activity : LauncherWord {
        override val wire = "activity"
    }

    data object Lock : LauncherWord {
        override val wire = "lock"
    }

    data object Workspaces : LauncherWord {
        override val wire = "workspaces"
    }

    data class Workspace(
        val id: String,
    ) : LauncherWord {
        override val wire get() = "workspace:$id"
    }

    data class Page(
        val number: Int,
    ) : LauncherWord {
        override val wire get() = "page:$number"
    }

    companion object {
        fun of(word: String): LauncherWord? =
            when (word) {
                "style", "themes" -> Style
                "agents" -> Agents
                "store" -> Store
                "store:apps" -> AppStore
                "linux" -> Linux
                "drawer" -> Drawer
                "settings" -> Settings
                "activity" -> Activity
                "lock" -> Lock
                "workspaces" -> Workspaces
                else ->
                    when {
                        word.startsWith("workspace:") -> word.removePrefix("workspace:").takeIf { it.isNotEmpty() }?.let(::Workspace)
                        word.startsWith("page:") -> word.removePrefix("page:").toIntOrNull()?.let(::Page)
                        else -> null
                    }
            }
    }
}

internal class LauncherActions(
    private val runtime: Runtime,
    private val state: LauncherState,
) {
    fun run(
        word: LauncherWord,
        onServiceOff: () -> Unit = { state.show(SettingsPage.Permissions) },
    ) {
        when (word) {
            LauncherWord.Style -> state.show(SettingsPage.Style)
            LauncherWord.Agents -> state.show(SettingsPage.Agents)
            LauncherWord.Store -> state.show(SettingsPage.Store)
            LauncherWord.AppStore -> state.show(SettingsPage.AppStore)
            LauncherWord.Linux -> state.show(SettingsPage.Linux)
            LauncherWord.Drawer -> state.open()
            LauncherWord.Settings -> state.show()
            LauncherWord.Activity -> state.show(SettingsPage.Activity)
            LauncherWord.Lock -> if (runtime.gestures.systemActionsOffered && !ScreenLock.lock()) onServiceOff()
            LauncherWord.Workspaces -> state.show(SettingsPage.Workspaces)
            is LauncherWord.Workspace -> runtime.switchWorkspaceFromOwl(word.id)
            is LauncherWord.Page -> {
                state.close()
                state.closePull()
                state.closeScreens()
                runtime.widgets.openScreen = null
                state.requestedPage = word.number
            }
        }
    }

    fun gesture(
        action: GestureAction,
        onServiceOff: () -> Unit,
    ): (() -> Unit)? =
        when {
            action == GestureAction.None -> null
            action.needsService && !runtime.gestures.systemActionsOffered -> null
            action is GestureAction.Launcher -> ({ run(action.word, onServiceOff) })
            action is GestureAction.Device -> ({ if (!ScreenLock.perform(action.action.globalAction)) onServiceOff() })
            action is GestureAction.Panel -> runtime.panelOf(action.file)?.let { file -> ({ state.openPull(file) }) }
            action is GestureAction.QuickView -> ({ runtime.widgets.previewFromGesture(action.file) })
            action is GestureAction.AppAction -> ({ runtime.runBoundAppAction(action.opaqueId) })
            else -> null
        }
}
