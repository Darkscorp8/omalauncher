package dev.omalauncher.ui.home

import dev.omalauncher.Runtime
import dev.omalauncher.actions.LauncherWord
import dev.omalauncher.ScreenAgent
import dev.omalauncher.SettingsPage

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
            LauncherWord.Lock -> if (runtime.gestures.systemActionsOffered && !ScreenAgent.lock()) onServiceOff()
            LauncherWord.Workspaces -> state.show(SettingsPage.Workspaces)
            LauncherWord.Widgets -> {
                state.close()
                state.closeScreens()
                state.catalogOpen = true
            }
            LauncherWord.Voice -> runtime.whenLinux(run = runtime::openVoice)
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
            action is GestureAction.Device -> ({ if (!ScreenAgent.perform(action.action.globalAction)) onServiceOff() })
            action is GestureAction.Panel -> runtime.panelOf(action.file)?.let { file -> ({ state.openPull(file) }) }
            action is GestureAction.QuickView -> ({ runtime.widgets.previewFromGesture(action.file) })
            action is GestureAction.AppAction -> ({ runtime.runBoundAppAction(action.opaqueId) })
            else -> null
        }
}
