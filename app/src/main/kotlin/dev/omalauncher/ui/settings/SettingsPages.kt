package dev.omalauncher.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import dev.omalauncher.SettingsArg
import dev.omalauncher.SettingsPage
import dev.omalauncher.jobs.RunSource
import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.ui.kit.screenBackground
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.checkSecretsPrompt
import dev.omalauncher.widgets.publishWidgetPrompt
import dev.omalauncher.widgets.WidgetSpec
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.widgets.render.Backdrop
import dev.omalauncher.widgets.render.LocalBackdrop
import dev.omalauncher.ui.LocalPanelBack
import dev.omalauncher.ui.EffectFloor
import dev.omalauncher.ui.EffectQuality
import dev.omalauncher.ui.LocalEffectQuality
import dev.omalauncher.ui.rememberReduceMotion
import dev.omalauncher.ui.home.GesturesScreen
import dev.omalauncher.ui.home.PagesScreen
import dev.omalauncher.ui.store.ShareWidgetScreen
import dev.omalauncher.ui.store.StoreScreen
import dev.omalauncher.ui.settings.style.StyleSubPage
import dev.omalauncher.ui.settings.style.animationPage
import dev.omalauncher.ui.settings.style.barsPage
import dev.omalauncher.ui.settings.style.homeStylePage
import dev.omalauncher.ui.settings.style.iconsPage
import dev.omalauncher.ui.settings.style.lookEditorPage
import dev.omalauncher.ui.settings.style.lookPage
import dev.omalauncher.ui.settings.style.searchPage
import dev.omalauncher.ui.settings.style.terminalPage
import dev.omalauncher.ui.settings.style.textPage
import dev.omalauncher.ui.settings.style.tilesPage
import dev.omalauncher.ui.settings.style.rememberStyleEnv

fun SnapshotStateList<SettingsPage>.push(page: SettingsPage) {
    val at = indexOf(page)
    if (at >= 0) removeRange(at + 1, size) else add(page)
}

fun SnapshotStateList<SettingsPage>.pop(page: SettingsPage) {
    val at = indexOf(page)
    if (at >= 0) removeRange(at, size)
}

@Composable
fun SettingsPages(
    runtime: Runtime,
    stack: SnapshotStateList<SettingsPage>,
    homePage: Int,
    args: Map<String, String>,
    onClose: () -> Unit,
) {
    val close = { page: SettingsPage -> if (stack.indexOf(page) == 0) onClose() else stack.pop(page) }
    // Compose runs the back handlers added later first: the screens' own (a store page, a license).
    BackHandler(enabled = stack.isNotEmpty()) { close(stack.last()) }
    val backdrop = remember(runtime) { Backdrop({ runtime.themes.backdrop }, { Backdrop.CENTERED }) }
    val power by runtime.powerState.state.collectAsState()
    val tier = EffectFloor.of(runtime.widgets.power.choice, power.savingFrames).tier
    val quality = EffectQuality(tier, rememberReduceMotion())
    Box(Modifier.fillMaxSize().screenBackground()) {
        stack.toList().forEachIndexed { i, page ->
            key(page) {
                CompositionLocalProvider(
                    LocalBackdrop provides backdrop,
                    LocalEffectQuality provides quality,
                    LocalPanelBack provides if (i == 0) null else ({ close(page) }),
                ) {
                    SettingsPage(runtime, page, stack, homePage, args = if (i == 0) args else emptyMap(), onDismiss = { close(page) })
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(
    runtime: Runtime,
    page: SettingsPage,
    stack: SnapshotStateList<SettingsPage>,
    homePage: Int,
    args: Map<String, String>,
    onDismiss: () -> Unit,
) {
    val close = onDismiss
    val linuxInstalled = runtime.bootstrap.state.collectAsState().value == LinuxState.Installed && !runtime.linuxStopped

    fun agent(
        title: String,
        prompt: () -> AgentPrompt,
    ) {
        val agent = runtime.agents.default ?: return stack.push(SettingsPage.Agents)
        runtime.runAgentInTerminal(agent, prompt(), title, RunSource.PROMPT, projectId = null)
    }

    val styleEnv = rememberStyleEnv(runtime, { stack.push(it) }, ::agent)

    when (page) {
        SettingsPage.Settings ->
            SettingsScreen(
                runtime,
                onDismiss = close,
                onStyle = { stack.push(SettingsPage.Style) },
                onPages = { stack.push(SettingsPage.Pages) },
                onAgents = { stack.push(SettingsPage.Agents) },
                onPackages = { stack.push(SettingsPage.Packages) },
                onLinux = { stack.push(SettingsPage.Linux) },
                onLicenses = { stack.push(SettingsPage.Licenses) },
                onGestures = { stack.push(SettingsPage.Gestures) },
                onPermissions = { stack.push(SettingsPage.Permissions) },
                onBackup = { stack.push(SettingsPage.Backup) },
                onComputers = { stack.push(SettingsPage.Computers) },
                onHallOfFame = { stack.push(SettingsPage.HallOfFame) },
                onDiagnostics = { stack.push(SettingsPage.Diagnostics) },
                onCrashes = { stack.push(SettingsPage.Crashes) },
                onPrivacy = { stack.push(SettingsPage.Privacy) },
                onActivity = { stack.push(SettingsPage.Activity) },
                onTraffic = { stack.push(SettingsPage.Traffic) },
                onBridge = { stack.push(SettingsPage.Bridge) },
            )
        SettingsPage.Bridge -> NodeScreen(onDismiss = close)
        SettingsPage.Diagnostics ->
            DiagnosticsScreen(
                runtime,
                onDismiss = close,
                onOpenPermissions = { stack.push(SettingsPage.Permissions) },
                onOpenLinuxSettings = { stack.push(SettingsPage.Linux) },
                onOpenActivity = { stack.push(SettingsPage.Activity) },
            )
        SettingsPage.Activity -> ActivityScreen(runtime, onDismiss = close)
        SettingsPage.Crashes -> CrashesScreen(onDismiss = close)
        SettingsPage.Privacy -> PrivacyScreen(runtime, onDismiss = close)
        SettingsPage.Run ->
            RunScreen(runtime, jobId = args[SettingsArg.JOB], runId = args[SettingsArg.RUN].orEmpty(), nodeId = args[SettingsArg.NODE], onDismiss = close)
        SettingsPage.Task -> TaskScreen(runtime, jobId = args[SettingsArg.JOB], onDismiss = close)
        SettingsPage.Traffic -> TrafficScreen(runtime, onDismiss = close)
        SettingsPage.Processes -> ProcessesScreen(runtime, onDismiss = close)
        SettingsPage.Style -> StyleScreen(runtime, onDismiss = close, onPage = { stack.push(it) })
        SettingsPage.StyleLook -> StyleSubPage(lookPage, styleEnv, close)
        SettingsPage.StyleLookEditor -> StyleSubPage(lookEditorPage, styleEnv, close)
        SettingsPage.StyleHome -> StyleSubPage(homeStylePage, styleEnv, close)
        SettingsPage.StyleTiles -> StyleSubPage(tilesPage, styleEnv, close)
        SettingsPage.StyleIcons -> StyleSubPage(iconsPage, styleEnv, close)
        SettingsPage.StyleText -> StyleSubPage(textPage, styleEnv, close)
        SettingsPage.StyleAnimation -> StyleSubPage(animationPage, styleEnv, close)
        SettingsPage.StyleSearch -> StyleSubPage(searchPage, styleEnv, close)
        SettingsPage.StyleTerminal -> StyleSubPage(terminalPage, styleEnv, close)
        SettingsPage.StyleBars -> StyleSubPage(barsPage, styleEnv, close)
        SettingsPage.Icons -> IconsScreen(runtime, onDismiss = close)
        SettingsPage.Pages -> {
            var sharing by remember { mutableStateOf<WidgetSpec?>(null) }
            PagesScreen(runtime, onDismiss = close, onAgent = ::agent, onShare = { sharing = it })
            sharing?.let { spec -> ShareOwl(runtime, spec, ::agent) { sharing = null } }
        }
        SettingsPage.Workspaces -> dev.omalauncher.ui.home.WorkspacesScreen(runtime, onDismiss = close)
        SettingsPage.Themes -> StoreScreen(runtime.widgets, runtime.agents.installed, homePage, runtime.themes.picked, onDismiss = close, initialThemes = true, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures, themes = runtime.themes)
        SettingsPage.Agents ->
            if (!linuxInstalled) {
                LinuxScreen(runtime, onDismiss = close)
            } else {
                AgentsScreen(
                    runtime,
                    onDismiss = close,
                    onOpen = { agent ->
                        close()
                        runtime.runAgentInTerminal(agent, request = null, name = agent.name, source = RunSource.MANUAL, projectId = null)
                    },
                    initial =
                        initialAgentsSection(
                            requested = args[SettingsArg.AGENTS_SECTION],
                            hasAgents = runtime.agents.installed.isNotEmpty(),
                        ),
                )
            }
        SettingsPage.Store -> StoreScreen(runtime.widgets, runtime.agents.installed, homePage, runtime.themes.picked, onDismiss = close, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures, themes = runtime.themes)
        SettingsPage.FaceStore -> StoreScreen(runtime.widgets, runtime.agents.installed, homePage, runtime.themes.picked, onDismiss = close, initialKind = OwlKind.Face, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures, themes = runtime.themes)
        SettingsPage.AppStore -> StoreScreen(runtime.widgets, runtime.agents.installed, homePage, runtime.themes.picked, onDismiss = close, initialKind = OwlKind.App, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures, themes = runtime.themes)
        SettingsPage.PanelStore -> StoreScreen(runtime.widgets, runtime.agents.installed, homePage, runtime.themes.picked, onDismiss = close, initialKind = OwlKind.Panel, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures, themes = runtime.themes)
        SettingsPage.WallpaperStore -> StoreScreen(runtime.widgets, runtime.agents.installed, homePage, runtime.themes.picked, onDismiss = close, initialKind = OwlKind.Wallpaper, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures, themes = runtime.themes)
        SettingsPage.Packages -> PackagesScreen(runtime, onDismiss = close)
        SettingsPage.Linux -> LinuxScreen(runtime, onDismiss = close)
        SettingsPage.Licenses -> LicensesScreen(COMPONENTS, onDismiss = close)
        SettingsPage.Gestures -> {
            var sharing by remember { mutableStateOf<WidgetSpec?>(null) }
            GesturesScreen(runtime, onDismiss = close, onAgent = ::agent, onStore = { stack.push(SettingsPage.PanelStore) }, onShare = { sharing = it })
            sharing?.let { spec -> ShareOwl(runtime, spec, ::agent) { sharing = null } }
        }
        SettingsPage.Permissions -> PermissionsScreen(runtime, onDismiss = close)
        SettingsPage.Backup -> BackupScreen(runtime, onDismiss = close)
        SettingsPage.Computers -> LinkedComputersScreen(runtime, onDismiss = close, onLinux = { stack.push(SettingsPage.Linux) })
        SettingsPage.HallOfFame -> HallOfFameScreen(runtime.hallOfFame, onDismiss = close)
    }
}

@Composable
private fun ShareOwl(
    runtime: Runtime,
    spec: WidgetSpec,
    agent: (title: String, prompt: () -> AgentPrompt) -> Unit,
    onDone: () -> Unit,
) {
    val publishTitle = stringResource(R.string.agent_title_publish, spec.name)
    val checkTitle = stringResource(R.string.agent_title_check, spec.name)
    ShareWidgetScreen(
        spec,
        onPublish =
            if (runtime.widgets.isOwnWidget(spec)) {
                {
                    onDone()
                    agent(publishTitle) { publishWidgetPrompt(spec) }
                }
            } else {
                null
            },
        onCheck = {
            onDone()
            agent(checkTitle) { checkSecretsPrompt(spec) }
        },
        onDismiss = onDone,
    )
}
