package dev.omalauncher

import androidx.annotation.MainThread
import android.app.ActivityManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import androidx.core.net.toUri
import android.widget.Toast
import dev.omalauncher.backup.BackupRun
import dev.omalauncher.actions.BoundAppActions
import dev.omalauncher.actions.SelectedTextStore
import dev.omalauncher.backup.RestoreRun
import dev.omalauncher.dbus.DesktopPortalStore
import dev.omalauncher.dbus.LinuxNotificationsStore
import dev.omalauncher.jobs.AgentProject
import dev.omalauncher.jobs.AlwaysAllowStore
import dev.omalauncher.jobs.ConversationRun
import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.JobStore
import dev.omalauncher.jobs.ProjectStore
import dev.omalauncher.jobs.RunSource
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.linux.agentResumeTerminalCommand
import dev.omalauncher.linux.agentTerminalCommand
import dev.omalauncher.linux.newAgentSessionId
import dev.omalauncher.linux.GpuCapability
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.GuestPrioritySettings
import dev.omalauncher.linux.LinuxCapability
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.AgentStore
import dev.omalauncher.linux.AppRemoval
import dev.omalauncher.linux.AudioBridge
import dev.omalauncher.linux.Bootstrap
import dev.omalauncher.linux.EDIT_COMMAND
import dev.omalauncher.linux.FILES_COMMAND
import dev.omalauncher.linux.OMATERMINAL_COMMAND
import dev.omalauncher.linux.TERMINAL_COMMAND
import dev.omalauncher.linux.VOICE_COMMAND
import dev.omalauncher.linux.Gpu
import dev.omalauncher.linux.LinuxAssociationsStore
import dev.omalauncher.linux.LinuxRequests
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.linux.LinuxAppList
import dev.omalauncher.linux.LinuxDns
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.MissingApp
import dev.omalauncher.linux.MissingApps
import dev.omalauncher.linux.OpenBridge
import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.linux.ScreenCommands
import dev.omalauncher.system.Guard
import dev.omalauncher.system.Identity
import dev.omalauncher.system.ScreenApps
import dev.omalauncher.linux.ComputerLink
import dev.omalauncher.linux.DeviceSync
import dev.omalauncher.linux.Pacman
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.SessionBus
import dev.omalauncher.linux.StartupSettings
import dev.omalauncher.linux.SystemUpdates
import dev.omalauncher.net.TrafficPolicyStore
import dev.omalauncher.net.TrafficUsageStore
import dev.omalauncher.widgets.WorkspaceSessionStore
import dev.omalauncher.linux.LauncherFont
import dev.omalauncher.linux.TerminalFont
import dev.omalauncher.linux.bundledIcons
import dev.omalauncher.linux.defaultApps
import dev.omalauncher.linux.rootFlags
import dev.omalauncher.linux.matches
import dev.omalauncher.linux.run
import dev.omalauncher.linux.runArgv
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.SystemWallpaper
import dev.omalauncher.theme.ThemeStore
import dev.omalauncher.theme.WallpaperFile
import dev.omalauncher.theme.wallpaperProblems
import dev.omalauncher.ui.home.Gestures
import dev.omalauncher.ui.settings.AgentsSection
import dev.omalauncher.ui.settings.label
import dev.omalauncher.ui.settings.runResultText
import dev.omalauncher.ui.settings.text
import dev.omalauncher.ui.InputRouter
import dev.omalauncher.ui.KeyboardBridge
import dev.omalauncher.voice.Speaker
import dev.omalauncher.voice.SpeechCapability
import dev.omalauncher.voice.VoiceSession
import dev.omalauncher.ui.home.TerminalTiles
import dev.omalauncher.ui.bubble.Bubbles
import dev.omalauncher.ui.home.TerminalBubbles
import dev.omalauncher.ui.voice.VoiceBubbles
import dev.omalauncher.ui.terminal.FontFilesCache
import dev.omalauncher.ui.terminal.TerminalTasks
import dev.omalauncher.ui.terminal.TerminalWindows
import dev.omalauncher.terminal.WhenDone
import dev.omalauncher.ui.terminal.terminalEndedText
import dev.omalauncher.terminal.TerminalBackend
import dev.omalauncher.terminal.TerminalHandoff
import dev.omalauncher.terminal.TerminalHost
import dev.omalauncher.terminal.TerminalLibrary
import dev.omalauncher.ui.WindowManager
import dev.omalauncher.ui.STORE_BAG_SVG
import dev.omalauncher.graphics.bitmapMask
import dev.omalauncher.theme.Palette
import dev.omalauncher.graphics.decodeImageIcon
import dev.omalauncher.graphics.decodeSvgIcon
import dev.omalauncher.ui.storeSvg
import dev.omalauncher.upgrade.Provisioner
import dev.omalauncher.system.Capabilities
import dev.omalauncher.system.Capability
import dev.omalauncher.system.WallpaperCapability
import dev.omalauncher.system.ExternalDisplayCapability
import dev.omalauncher.system.PermissionCapability
import dev.omalauncher.system.PowerState
import dev.omalauncher.system.ScreenLockCapability
import dev.omalauncher.system.collectWaylandOutputs
import dev.omalauncher.system.findLaunchDisplayId
import dev.omalauncher.system.isDisplayAvailable
import dev.omalauncher.wayland.AndroidClipboard
import dev.omalauncher.wayland.GuestImages
import dev.omalauncher.wayland.WaylandServer
import dev.omalauncher.wayland.XdgToplevel
import dev.omalauncher.widgets.render.ShaderGuard
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.runtime.SystemPanels
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.app
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.runtime.AirPodsCapability
import dev.omalauncher.widgets.runtime.Dictation
import dev.omalauncher.widgets.runtime.PhoneLocation
import dev.omalauncher.widgets.runtime.StepCounter
import dev.omalauncher.widgets.runtime.PhoneCalendar
import dev.omalauncher.widgets.runtime.NotificationDots
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import dev.omalauncher.apps.AndroidAppCatalog
import dev.omalauncher.apps.AppUsage
import dev.omalauncher.apps.IconLook
import dev.omalauncher.apps.IconOverrides
import dev.omalauncher.apps.IconPacks
import dev.omalauncher.apps.androidAppKey
import dev.omalauncher.apps.androidShortcutKey
import dev.omalauncher.graphics.PixelIcons
import dev.omalauncher.graphics.pixelTile
import dev.omalauncher.linux.LinuxAppCatalog
import dev.omalauncher.recovery.Recovery
import dev.omalauncher.search.AppActionsSearchSource
import dev.omalauncher.search.AnswersSearchSource
import dev.omalauncher.search.CalculatorSearchSource
import dev.omalauncher.search.LocalCalc
import dev.omalauncher.search.LocalNames
import dev.omalauncher.search.SuggestSearchSource
import dev.omalauncher.search.onlineAnswers
import dev.omalauncher.search.ContactsSearchSource
import dev.omalauncher.search.FileSearchIndex
import dev.omalauncher.search.FilesSearchSource
import dev.omalauncher.search.PackagesSearchSource
import dev.omalauncher.search.SavedScenarios
import dev.omalauncher.search.SearchAliases
import dev.omalauncher.search.SearchEngine
import dev.omalauncher.search.SearchTargetStore
import dev.omalauncher.search.TargetSearchSource
import dev.omalauncher.search.SettingsSearchSource
import dev.omalauncher.search.WebSearchSource
import dev.omalauncher.search.WindowSearchSource
import dev.omalauncher.backup.Backup
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.storage.LocalSide
import dev.omalauncher.storage.PhoneFolders
import dev.omalauncher.storage.PhoneSide
import dev.omalauncher.storage.Transfer
import dev.omalauncher.storage.TransferJournal
import dev.omalauncher.system.LauncherShortcuts
import dev.omalauncher.system.MemoryBudget
import dev.omalauncher.system.NotifyBubble
import dev.omalauncher.system.SystemBubbleSupport
import dev.omalauncher.system.shareTargets
import dev.omalauncher.system.shortcut
import dev.omalauncher.system.systemBubbleSupport
import dev.omalauncher.system.ResourceLedger
import dev.omalauncher.system.InMemoryDrafts
import dev.omalauncher.system.UiSnapshotStore
import dev.omalauncher.theme.LauncherStyle

class Runtime(
    private val context: Context,
    val recovery: Recovery,
) {
    val style = StyleStore(context)
    val proot = Proot(context)
    val guestPrioritySettings = GuestPrioritySettings(File(context.filesDir, GuestPrioritySettings.FILE_NAME))
    val guestPriority = dev.omalauncher.linux.GuestPriorityController(guestPrioritySettings)
    val wm = WindowManager()
    val focus = dev.omalauncher.system.FocusOwners.registry
    val uiRestoration =
        dev.omalauncher.system.UiSnapshotWriter(
            UiSnapshotStore(File(context.filesDir, UiSnapshotStore.FILE_NAME)),
            Executors.newSingleThreadExecutor { Thread(it, "ui-state").apply { isDaemon = true } },
        ) { Log.w(TAG, "cannot save home state", it) }
    val drafts = InMemoryDrafts()
    val dragDrop by lazy {
        dev.omalauncher.system.DragDropImporter(
            dev.omalauncher.system.DragDropStaging.stagingRoot(context.cacheDir),
            taskCenter,
        ).also { it.cleanupStale() }
    }
    val server = WaylandServer(proot.waylandSocket.path, wm, primaryAllowed = { style.style[Style.CLIPBOARD_PRIMARY] }).also { wm.server = it }
    val powerState = PowerState(context)
    private val guestImages = GuestImages(context, File(proot.tmpDir, "clipboard"), proot::guestPath)
    val keyboard = KeyboardBridge(wm, guestImages) { style.style[Style.GAMEPAD] == Style.GAMEPAD_KEYBOARD }
    val inputRouter =
        InputRouter(focus, keyboard).also { router ->
            context.getSystemService(android.hardware.input.InputManager::class.java)?.let {
                InputRouter.registerDeviceListener(it, router)
            }
        }
    val resources = ResourceLedger()
    val memory = MemoryBudget().also {
        dev.omalauncher.widgets.render.FrostCache.register(it)
        dev.omalauncher.ui.terminal.GlyphAtlas.register(it)
    }
    val terminals = TerminalTiles(this)

    val bubbles by lazy { Bubbles(listOf(VoiceBubbles(this), TerminalBubbles(this))) }
    val terminalFont = TerminalFont(proot, style)
    val launcherFont = LauncherFont(proot, style, context.resources).also {
        it.restore()
        it.register(memory)
    }
    val gestures = Gestures(context, style) { capabilities }
    val linuxApps = LinuxAppCatalog(context, proot)
    val iconPacks = IconPacks(context)
    val iconOverrides = IconOverrides(context, iconPacks)
    val androidApps = AndroidAppCatalog(context, iconOverrides, iconPacks).also { it.register(memory) }
    val usage = AppUsage(context)
    val trafficPolicyStore = TrafficPolicyStore(File(context.filesDir, TrafficPolicyStore.FILE_NAME))
    val trafficUsageStore = TrafficUsageStore(File(context.filesDir, TrafficUsageStore.FILE_NAME))
    val trafficAdmission = dev.omalauncher.system.Admission("traffic", slots = 4, reserved = 1, maxDeferred = 32, agingNanos = 5_000_000_000L)
    val deferredTransfers = dev.omalauncher.net.DeferredTransferQueue(admission = trafficAdmission)
    val trafficPolicy =
        dev.omalauncher.net.TrafficPolicyEngine(
            policyStore = trafficPolicyStore,
            usageStore = trafficUsageStore,
            deferredQueue = deferredTransfers,
            snapshotProvider = { widgets.connectivitySnapshot() },
        )
    val themes = ThemeStore(context, proot, style, isLinux = { linux }, onConfigChanged = ::syncGuest, trafficPolicy = trafficPolicy)
    val systemWallpaper = SystemWallpaper(context, File(context.filesDir, SystemWallpaper.FILE))
    private val audio by lazy { AudioBridge(proot, onPlayingChanged = { guestPriority.setAudioActive(it) }) }
    private val sessionBus by lazy { SessionBus(proot) }
    val linuxNotifications = LinuxNotificationsStore(File(context.filesDir, LinuxNotificationsStore.FILE_NAME))
    val desktopPortal =
        DesktopPortalStore(File(context.filesDir, DesktopPortalStore.FILE_NAME)).also {
            proot.portalEnabled = it.enabled
        }
    val linuxAssociations = LinuxAssociationsStore(File(context.filesDir, LinuxAssociationsStore.FILE_NAME))
    private val dbusNotifications by lazy {
        dev.omalauncher.dbus.DbusNotificationsAdapter(
            context = context,
            busFile = File(proot.runtimeDir, "bus"),
            rootfs = { proot.rootfs },
            isEnabled = { linuxNotifications.enabled },
            isMuted = linuxNotifications::isMuted,
            onTapApp = ::openNotificationTarget,
        )
    }
    val dbusPortal by lazy {
        dev.omalauncher.dbus.DbusPortalAdapter(
            context = context,
            busFile = File(proot.runtimeDir, "bus"),
            runtimeDir = proot.runtimeDir,
            guestRuntimeDir = Proot.GUEST_RUNTIME_DIR,
            isEnabled = { desktopPortal.enabled },
            currentSettings = ::portalSettingsSnapshot,
            isMuted = linuxNotifications::isMuted,
            onTapApp = ::openNotificationTarget,
        )
    }
    private val openBridge by lazy {
        OpenBridge(
            context,
            proot,
            onOpenFiles = ::openFiles,
            onOpenVoice = ::openVoice,
            onOpenTerminal = { scope.launch { openOmaterminal() } },
            onEdit = ::edit,
        )
    }
    val agents = AgentStore(proot, text = { id, arg -> context.getString(id, arg) }, onChanged = ::syncGuest)
    val pacman = Pacman(context, proot)
    val widgets = WidgetEngine(context, proot, this, recovery)
    val androidWidgets = dev.omalauncher.widgets.android.AndroidWidgets(context, widgets)
    private val processBootToken = java.util.UUID.randomUUID().toString()
    val workspaces by lazy {
        dev.omalauncher.widgets.WorkspaceStore(
            dir = dev.omalauncher.storage.LauncherData.workspacesDir(context),
            layoutFile = widgets.home.layoutFile,
            transaction = widgets.transactions,
        ).also { store ->
            widgets.preservedAndroidWidgetIds = { store.allInactiveAndroidWidgetIds() }
        }
    }
    val workspaceSession by lazy {
        dev.omalauncher.widgets.WorkspaceSessionStore(
            file = File(dev.omalauncher.storage.LauncherData.workspacesDir(context), WorkspaceSessionStore.FILE_NAME),
            bootToken = processBootToken,
        )
    }
    var currentHomePage: () -> Int = { 1 }
    var onWorkspacePageRestored: (Int) -> Unit = {}
    private var workspaceRuleJob: kotlinx.coroutines.Job? = null
    val missingApps = MissingApps(LinuxAppList(context.filesDir), pacman) { widgets.missing.values.flatten() }

    internal val shaderGuard by lazy { ShaderGuard.of(context) }

    val dictation = Dictation(context)

    val location = PhoneLocation(context)

    val calendar = PhoneCalendar(context)

    val steps = StepCounter(context)

    val phoneFolders = PhoneFolders(context)

    val fileSearchIndex = FileSearchIndex(File(context.filesDir, FileSearchIndex.FILE_NAME), phoneFolders)

    val searchAliases = SearchAliases(File(context.filesDir, SearchAliases.FILE_NAME))

    val savedScenarios = SavedScenarios(File(context.filesDir, SavedScenarios.FILE_NAME))

    val selectedTextActions = SelectedTextStore(File(context.filesDir, SelectedTextStore.FILE_NAME))

    val boundAppActions = BoundAppActions(File(context.filesDir, BoundAppActions.FILE_NAME))

    val identity = Identity.of(context)
    val searchTargets = SearchTargetStore(context, style, { androidApps.shownApps }, usage)

    var webSearch: ((String) -> Unit)? = null

    @Volatile
    private var calcFor: Pair<java.util.Locale, LocalCalc>? = null

    internal val localCalc: LocalCalc
        get() {
            val locale = context.resources.configuration.locales[0]
            calcFor?.takeIf { it.first == locale }?.let { return it.second }
            return LocalCalc(LocalNames.decimalComma(locale), LocalNames.units(locale)).also { calcFor = locale to it }
        }

    val searchEngine by lazy {
        SearchEngine(
            label = context::getString,
            sources = listOf(
                TargetSearchSource(searchTargets),
                AppActionsSearchSource(
                    apps = { androidApps.shownApps },
                    isPaused = androidApps::paused,
                    canListShortcuts = { androidApps.listsShortcuts },
                    loadOffered = androidApps::offered,
                    openShortcut = { s -> androidApps.openIfAvailable(s.ref, androidApps.apps.firstOrNull { it.user == s.user }?.profile) },
                ),
                CalculatorSearchSource(context) { localCalc },
                WindowSearchSource(wm),
                dev.omalauncher.search.WorkspaceSearchSource(
                    listWorkspaces = { workspaces.list() },
                    activeId = { workspaces.active().id },
                    onSwitch = { id -> switchWorkspace(id, manual = true) },
                ),
                SettingsSearchSource(context, SystemPanels(context)) { openSettings(it) },
                ContactsSearchSource(context),
                FilesSearchSource(context, fileSearchIndex),
                AnswersSearchSource(context, onlineAnswers),
                SuggestSearchSource({ context.resources.configuration.locales[0] }, onlineAnswers) { webSearch?.invoke(it) },
                PackagesSearchSource(pacman, { linux }) { pkg ->
                    terminal("sudo pacman -S $pkg", pkg)
                },
                WebSearchSource(context, { style.style[Style.SEARCH_WEB_ENGINE] }) { webSearch?.invoke(it) },
            ),
        )
    }

    val transfer = Transfer(TransferJournal(File(context.filesDir, "transfers")))

    val linuxDocuments =
        dev.omalauncher.storage.LinuxDocuments(context.filesDir) { _, oldDocs ->
            dev.omalauncher.storage.LinuxDocumentsProvider.notifyRootsAndRevoke(context, oldDocs)
        }

    val taskCenter =
        dev.omalauncher.system.TaskCenter(
            whenConfirmed = { approve -> scope.launch(start = CoroutineStart.UNDISPATCHED) { if (identity.passes(Guard.AGENTS)) approve() } },
        )

    val projectStore by lazy {
        dev.omalauncher.jobs.ProjectStore(
            file = File(context.filesDir, ProjectStore.FILE_NAME),
            resolveGuestFile = { path -> proot.guestFile(path) },
        )
    }

    private val loadedJobs by lazy {
        val store = JobStore(
            jobsDir = dev.omalauncher.storage.LauncherData.jobsDir(context),
            runsDir = dev.omalauncher.storage.LauncherData.privateRunsDir(context),
            stateFile = File(context.filesDir, JobStore.STATE_FILE),
            runFileWriter = Executors.newSingleThreadExecutor { Thread(it, "job-store-write").apply { isDaemon = true } },
        )
        val interrupted = store.markInterruptedOnStartup()
        observeJobs(store)
        store to interrupted
    }

    val jobStore: JobStore get() = loadedJobs.first

    internal val scheduledJobs by lazy {
        val interrupted = loadedJobs.second
        if (interrupted.isNotEmpty()) jobRunner.publishInterrupted(interrupted)
        jobCoordinator.also { it.reconcile() }
    }

    val alwaysAllow by lazy {
        AlwaysAllowStore(File(context.filesDir, AlwaysAllowStore.FILE_NAME))
    }

    fun deleteProject(id: String): Boolean {
        alwaysAllow.revokeAll(project = id)
        return projectStore.delete(id)
    }

    val jobRunner by lazy {
        dev.omalauncher.jobs.JobRunner(
            store = jobStore,
            taskCenter = taskCenter,
            linkExecutor = dev.omalauncher.jobs.LinkExecutor(proot, alwaysAllow, guestPriority = guestPriority),
            terminalExecutor = dev.omalauncher.jobs.TerminalExecutor(proot, guestPriority = guestPriority),
            strings =
                dev.omalauncher.jobs.JobRunnerStrings(
                    allowLabel = context.getString(R.string.voice_allow),
                    alwaysAllowLabel = context.getString(R.string.voice_always),
                    allowAllLabel = context.getString(R.string.voice_allow_all),
                    denyLabel = context.getString(R.string.voice_deny),
                    resumeLabel = context.getString(R.string.jobs_resume),
                    eventText = { event -> event.text(context.resources) },
                    approvalNeededDetail = { summary -> context.getString(R.string.jobs_review_detail, summary) },
                    modeLabel = { mode -> context.getString(mode.label()) },
                    interruptedSummary = context.getString(R.string.jobs_interrupted),
                    queuedDetail = context.getString(R.string.tasks_state_queued),
                    cancelledDetail = context.getString(R.string.tasks_state_cancelled),
                    resultText = { agent, status, failure -> runResultText(agent, status, failure, context.resources) },
                ),
            defaultAgent = { agents.default?.bin ?: "claude" },
            linuxStopped = { proot.stopped },
            onOpenJob = { jobId, runId ->
                when {
                    runId != null -> openRun(jobId, runId)
                    jobId != null -> openTask(jobId)
                    else -> openSettings(SettingsPage.Agents, args = mapOf(SettingsArg.AGENTS_SECTION to AgentsSection.TASKS.name))
                }
            },
            openResumedTerminal = { resume -> showConversation(resume.conversation, resume.command, resume.name, resume.agent) },
            whenLinuxReady = { run, dropped ->
                whenLinux(
                    run = run,
                    unavailable = {
                        openSettings(SettingsPage.Linux)
                        dropped()
                    },
                    dropped = dropped,
                )
            },
            projectStore = projectStore,
            resolveGuestFile = { path -> proot.guestFile(path) },
            onAuditDecision = { op, decision, reason ->
                bridgeConsent.recordExternalDecision(op, decision, reason)
            },
            trafficPolicy = trafficPolicy,
            guestPriority = guestPriority,
            thermalSaving = { powerState.state.value.savingFrames },
            onProjectSession = { project, agentBin ->
                workspaceSession.recordProject(workspaces.active().id, project.id, project.name, project.workdir, agentBin)
            },
        )
    }

    val jobCoordinator by lazy {
        dev.omalauncher.jobs.JobCoordinator(
            store = jobStore,
            runner = jobRunner,
            backend = dev.omalauncher.jobs.AndroidJobScheduleBackend(context.applicationContext),
        )
    }

    val bridgeConsent by lazy { dev.omalauncher.linux.BridgeConsent(context.filesDir).also { it.load() } }

    val automationTokens by lazy { dev.omalauncher.linux.AutomationTokens(context.filesDir).also { it.load() } }

    val mcpConnector = dev.omalauncher.linux.McpConnector(File(proot.rootfs, "root")) { agents.installed.map { it.bin }.toSet() }

    private var linuxServiceWanted = false

    private val taskNotifier by lazy {
        dev.omalauncher.system.TaskNotifier(
            asksWhoApproves = { identity.guards(Guard.AGENTS) },
            center = taskCenter,
            hub = dev.omalauncher.system.Notify.hub,
            backend = dev.omalauncher.system.AndroidNotifyBackend(context.applicationContext),
            strings =
                dev.omalauncher.system.TaskNotifierStrings(
                    channelOngoing = context.getString(R.string.tasks_channel_ongoing),
                    channelAttention = context.getString(R.string.tasks_channel_attention),
                    channelDone = context.getString(R.string.tasks_channel_done),
                    stopLabel = context.getString(R.string.tasks_stop),
                    openLabel = context.getString(R.string.tasks_open),
                    summaryTitle = { n -> context.getString(R.string.tasks_summary, n) },
                    stateQueued = context.getString(R.string.tasks_state_queued),
                    stateRunning = context.getString(R.string.tasks_state_running),
                    stateWaiting = context.getString(R.string.tasks_state_waiting),
                    stateDone = context.getString(R.string.tasks_state_done),
                    stateFailed = context.getString(R.string.tasks_state_failed),
                    stateCancelled = context.getString(R.string.tasks_state_cancelled),
                    stateInterrupted = context.getString(R.string.tasks_state_interrupted),
                    ranLateSuffix = context.getString(R.string.tasks_ran_late),
                    reminderText = { text -> context.getString(R.string.tasks_reminder, text) },
                ),
            onOpenActivity = { openSettings(SettingsPage.Activity) },
        )
    }
    val backup by lazy { Backup(context, proot, pacman) }

    /** `omalauncher` in the guest; `phone` is its old name. */
    val screenApps by lazy { ScreenApps(context) { identity.passes(Guard.AGENTS) } }

    private val screenCommands by lazy {
        ScreenCommands(ScreenAgent.declared(context), { ScreenAgent.control }, screenApps, save = { path, png ->
            proot.guestFile(path)?.takeIf { it.parentFile?.isDirectory == true }?.let { file ->
                runCatching { file.writeBytes(png) }.getOrNull()?.let { proot.guestFs.normalize(path) }
            }
        })
    }

    private val phoneBridge by lazy { PhoneBridge(context, proot, location, calendar, steps, { widgets.airpods }, { widgets.surroundings }, phoneFolders, transfer, capabilities, { computerLink }, { deviceSync }, { screenCommands }, scope, taskCenter, bridgeConsent, { jobStore }, { jobRunner }, { jobCoordinator }, { androidApps.shownApps }) }

    /** Computers linked through the Omarchy plugin, over SSH to the guest. */
    val computerLink: ComputerLink by lazy { ComputerLink(context, proot, widgets, themes, scope, { deviceSync.devices.isNotEmpty() }).also { it.onPauseChanged = { deviceSync.pauseChanged() } } }

    private val deviceSyncLazy = lazy { DeviceSync(context, proot, { computerLink.phoneId }, { computerLink.paused }, scope) }
    val deviceSync: DeviceSync by deviceSyncLazy

    fun deviceSyncActive(): Boolean = deviceSyncLazy.isInitialized() && deviceSync.isWanted

    val speaker = Speaker(context)

    private val voiceSession = lazy { VoiceSession(context, proot, agents, speaker, jobRunner, jobStore, alwaysAllow, projectStore) { identity.passes(Guard.AGENTS) } }
    val voice by voiceSession
    val canTalk get() = agents.installed.any(::talksTo) && dev.omalauncher.voice.Speech.available(context)

    fun talksTo(agent: Agent?) = agent != null && agent.bin in dev.omalauncher.voice.VOICE_LINKS

    init {
        agents.release = { agent -> voiceSession.isInitialized() && voice.release(agent.bin) }
    }
    val updates = SystemUpdates(proot, pacman, agents)

    val launcherUpdates = LauncherUpdates(context)

    val announcements = dev.omalauncher.net.Announcements(context)
    val gitHubStars = dev.omalauncher.net.GitHubStars(context)
    val hallOfFame = dev.omalauncher.ui.settings.HallOfFamePosts(context)
    val gpu = Gpu(context, proot, pacman)

    private val dns by lazy { LinuxDns(context, proot.rootfs) }

    private val launcherFiles = Provisioner(proot.filesDir, LauncherData.LAUNCHER_MANIFEST, listOf(widgets::managed, style::managed, searchTargets::managed))

    private val provisioner: Provisioner =
        Provisioner(
            proot.filesDir,
            LauncherData.GUEST_MANIFEST,
            listOf(
                { defaultApps(proot.applications, omaterminal = TerminalLibrary.available) },
                { rootFlags(proot.home) },
                { bundledIcons(context, proot.home) },
                { openBridge.managed() },
                { phoneBridge.managed() },
                { computerLink.managed() },
                { deviceSync.managed() },
                proot::managed,
                pacman::managed,
                agents::managed,
                themes::managed,
                widgets::guestManaged,
                { dev.omalauncher.dbus.portalManagedFiles(proot.rootfs, desktopPortal.enabled) },
            ),
        )
    val bootstrap = Bootstrap(context, proot, agents, pacman, provisioner, isPortalWanted = { desktopPortal.enabled }, trafficPolicy = trafficPolicy)

    val capabilities: Capabilities by lazy {
        Capabilities(
            mapOf(
                Capability.LINUX to LinuxCapability(bootstrap, { linuxStopped }, snapshotFlow { linuxStopped }),
                Capability.GPU to GpuCapability(gpu),
                Capability.SPEECH to SpeechCapability(context),
                Capability.EXTERNAL_DISPLAY to ExternalDisplayCapability(context),
                Capability.AIRPODS to AirPodsCapability(context, widgets.airpods),
                Capability.LOCATION to PermissionCapability(context, Capability.LOCATION),
                Capability.CALENDAR to PermissionCapability(context, Capability.CALENDAR),
                Capability.CALLS to PermissionCapability(context, Capability.CALLS),
                Capability.SMS to PermissionCapability(context, Capability.SMS),
                Capability.SYSTEM_ACTIONS to ScreenLockCapability(context),
                Capability.WALLPAPER to WallpaperCapability(context),
            ),
        )
    }

    val backups by lazy { BackupRun(context, proot, scope, installed = { bootstrap.isInstalled }, running = { linuxRunning && !linuxStopped }) }

    val restore by lazy { RestoreRun(context, proot, pacman, scope, installed = { bootstrap.isInstalled }, managed = provisioner::isManaged, onRestoreBlocked = widgets::setRestoreBlocked) }

    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> Log.e(TAG, "background job failed", e) })

    val terminalHandoff = TerminalHandoff()

    val terminalWindows = TerminalWindows.forProot(proot, scope, FontFilesCache { File(context.cacheDir, "terminal-fonts") }, guestPriority, terminalHandoff)

    init {
        scope.launch(Dispatchers.IO) {
            transfer.reconcile(listOf(LocalSide, PhoneSide(phoneFolders))).forEach { Log.w(TAG, it) }
        }
        scope.launch {
            powerState.state.collect {
                server.setFramesSaving(it.savingFrames)
                guestPriority.onThermalChanged(it.savingFrames)
            }
        }
        scope.launch { focus.changes.collect { guestPriority.onFocusChanged(it) } }
        scope.launch { snapshotFlow { wm.appWindows.size }.collect { guestPriority.setVisibleLinuxWindows(it) } }
    }
    private var started = false
    private var prepared = false

    private val prefs = LauncherData.prefs(context)

    /** Installs from before Linux was optional count as done. */
    var launcherReady by mutableStateOf(prefs.getBoolean(SETUP_DONE, false) || bootstrap.wanted)
        private set

    private var linux by mutableStateOf(false)
    val isLinuxRunning: Boolean get() = linux
    val isLinuxInstalled: Boolean get() = linux

    val linuxRunning get() = linux

    var linuxStarting by mutableStateOf(false)
        private set

    private var linuxJob: Job? = null

    val startup = StartupSettings(File(context.filesDir, "startup.json"))

    private val linuxRequests = LinuxRequests()

    var linuxStopped by mutableStateOf(prefs.getBoolean(LINUX_STOPPED, false))
        private set

    private fun saveStopped(stopped: Boolean) {
        linuxStopped = stopped
        prefs.edit { putBoolean(LINUX_STOPPED, stopped) }
    }

    private suspend fun reportWallpaperProblems() {
        var known = emptyList<String>()
        snapshotFlow { Triple(style.style, themes.current, widgets.specs.toList()) to style.errors }
            .collectLatest { (inputs, errors) ->
                val (style, theme, specs) = inputs
                if (theme == null || specs.isEmpty()) return@collectLatest
                val files = specs.associate { it.file.name to WallpaperFile(it.kind, it.program != null) }
                val problems = withContext(Dispatchers.IO) { wallpaperProblems(style, theme.name, files) { theme.backgroundNamed(it) != null } }
                val solved = known - problems.toSet()
                known = problems
                if (solved.isNotEmpty()) this.style.solved(solved)
                (problems - errors.toSet()).forEach(this.style::report)
            }
    }

    private fun observeJobs(store: JobStore) {
        store.onApprovalNeeded = { spec ->
            val resolved = jobRunner.resolveAgent(spec.agent)
            val agentBin = resolved?.bin ?: spec.agent
            val agentName = resolved?.name ?: spec.agent
            val taskId = "job-approval:${spec.id}"
            taskCenter.upsert(
                dev.omalauncher.system.TaskRecord(
                    id = taskId,
                    kind = dev.omalauncher.system.TaskKind.AGENT_RUN,
                    title = context.getString(R.string.jobs_awaiting_approval),
                    state = dev.omalauncher.system.TaskState.WAITING_FOR_USER,
                    detail = context.getString(R.string.jobs_approval_prompt, agentName, spec.title, spec.schedule.ifEmpty { "manual" }),
                    startedAtMs = System.currentTimeMillis(),
                    actions =
                        listOf(
                            dev.omalauncher.system.TaskAction("approve", context.getString(R.string.jobs_approve), approves = true),
                            dev.omalauncher.system.TaskAction("delete", context.getString(R.string.jobs_delete)),
                        ),
                ),
                dev.omalauncher.system.TaskCallbacks(
                    onOpen = { openTask(spec.id) },
                    onAction = { actionId ->
                        when (actionId) {
                            "approve" -> {
                                jobStore.approve(spec.id, agentBin, spec.mode, expectedDigest = dev.omalauncher.jobs.JobToml.digest(spec))
                                taskCenter.remove(taskId)
                                jobCoordinator.reconcile()
                            }
                            "delete" -> {
                                jobStore.delete(spec.id)
                                taskCenter.remove(taskId)
                                jobCoordinator.reconcile()
                            }
                        }
                    },
                ),
            )
        }
        store.onChanged = { jobCoordinator.reconcile(recoverMissed = false) }
        store.startWatching()
    }

    init {
        proot.stopped = linuxStopped
        scope.launch {
            withContext(Dispatchers.IO) { jobStore }
            scheduledJobs
        }
        taskCenter.addListener { tasks, evicted ->
            taskNotifier.sync(tasks, evicted)
            syncServiceOwners()
        }
        dev.omalauncher.system.TaskProducers(
            context = context,
            center = taskCenter,
            bootstrap = bootstrap,
            updates = updates,
            agents = agents,
            pacman = pacman,
            gpu = gpu,
            backups = backups,
            themes = themes,
            scope = scope,
            onOpenLinux = { openSettings(SettingsPage.Linux) },
            onOpenAgents = { openSettings(SettingsPage.Agents, args = mapOf(SettingsArg.AGENTS_SECTION to AgentsSection.SETUP.name)) },
            onOpenPackages = { openSettings(SettingsPage.Packages) },
            onOpenVoice = ::openVoice,
            onOpenBackup = { openSettings(SettingsPage.Backup) },
        ).start()
        val terminalTasks =
            TerminalTasks(
                center = taskCenter,
                open = ::openTerminalWindow,
                stop = { stopTerminal(it.id) },
                bubbleClosed = { LauncherShortcuts.removeConversation(context, it) },
                endedText = { code -> terminalEndedText(context, code) },
            )
        scope.launch(Dispatchers.Main) { terminalWindows.states.collect(terminalTasks::sync) }
        dev.omalauncher.system.LauncherShortcuts.publish(context)
        // Saved, so removing Linux later doesn't bring the first-run screen back.
        if (launcherReady) prefs.edit { putBoolean(SETUP_DONE, true) }
        scope.launch(Dispatchers.Main) {
            val store = withContext(Dispatchers.IO) { projectStore }
            combine(
                store.projects,
                store.selectedProjectId,
                snapshotFlow { if (bootstrap.wanted) agents.installed to agents.default else emptyList<Agent>() to null },
                snapshotFlow { linuxApps.icons },
            ) { projects, selected, (installed, default), _ -> shareTargets(projects, selected, installed, default) }
                .collect { targets ->
                    LauncherShortcuts.publishShares(
                        context,
                        targets.mapIndexed { rank, target ->
                            val agent = agents.installed.firstOrNull { it.bin == target.agent }
                            target.shortcut(context, rank, agent?.let { iconNamed(it.name) }?.asAndroidBitmap())
                        },
                    )
                }
        }
        // Android's share sheet lists Linux only while it's installed; ShareInActivity's alias starts off
        scope.launch {
            bootstrap.state.collect { state ->
                when (state) {
                    LinuxState.Installed -> {
                        ShareInActivity.listedInShareSheet(context, true, desktopPortal.shareInSheet)
                        OpenInLinuxActivity.listedInOpenWith(context, true, linuxAssociations.openWithEnabled, linuxAssociations.linkOpenEnabled)
                    }
                    LinuxState.NotInstalled, LinuxState.Removing -> {
                        ShareInActivity.listedInShareSheet(context, false, false)
                        OpenInLinuxActivity.listedInOpenWith(context, false, false, false)
                    }
                    else -> Unit
                }
            }
        }
        themes.loadPalette()
        style.onExternalChange = { old, new ->
            val changed = new.changed(old)
            if (Style.THEME.key in changed || Style.BACKGROUND.key in changed) scope.launch { themes.followStyle() }
        }
        scope.launch {
            snapshotFlow { style.style[Style.TERMINAL_FONT] to style.style[Style.TERMINAL_TEXT] }.drop(1).collect { terminalFont.write() }
        }
        scope.launch {
            snapshotFlow { style.style[Style.FONT] }.drop(1).collect { launcherFont.apply() }
        }
        scope.launch {
            snapshotFlow { style.style[Style.UI_FONT] }.collect { launcherFont.applyUi() }
        }
        scope.launch {
            snapshotFlow { style.style[Style.HOME_BACKGROUND] }.drop(1).collect { themes.refreshWallpaper() }
        }
        scope.launch { reportWallpaperProblems() }
        androidApps.visibleIcons = { widgets.visibleShortcuts().mapNotNullTo(HashSet(), ::androidKeyOf) }
        androidApps.iconsFirst = {
            usage.recent.take(20).filter { it.startsWith("a:") }.mapTo(HashSet()) { it.substringAfter(':') } + widgets.shortcuts.items.mapNotNull(::androidKeyOf)
        }
        androidApps.iconPack = style.style[Style.ICON_PACK]
        scope.launch {
            snapshotFlow { style.style[Style.ICON_PACK] }.drop(1).collect { androidApps.iconPack = it }
        }
        androidApps.iconLook = IconLook.of(style.style)
        scope.launch {
            snapshotFlow { IconLook.of(style.style) }.drop(1).collect { androidApps.iconLook = it }
        }
        iconOverrides.onChanged = { keys -> androidApps.overridesChanged(keys) }
        iconOverrides.start()
        androidApps.start()
        keyboard.onShortcut = { code ->
            when (code) {
                KeyEvent.KEYCODE_ENTER -> true.also { terminal(null, "Terminal") }
                KeyEvent.KEYCODE_W -> wm.focused?.let { wm.close(it) } != null
                else -> false
            }
        }
        wm.created = { window -> if (followsTerminalFont(window.appId)) terminalFont.track(window) }
        wm.focusGained = { window -> wm.zoom(window, terminalFont.catchUp(window)) }
        wm.openAppWindow = { handle ->
            // Recents shows the activity's manifest label, not the task description's: hence the aliases in the manifest.
            val window = wm.windowByHandle(handle)
            val name = window?.let { displayName(it.appId, it.title) }
            openWindowTask(name, agentOf(window?.appId.orEmpty(), name), "omarchy://window/$handle")
        }
    }

    private fun openWindowTask(
        name: String?,
        agent: Agent?,
        uri: String,
        targetDisplayId: Int? = null,
    ) {
        val activity =
            when (name) {
                "Terminal" -> "TerminalWindow"
                OMATERMINAL_COMMAND -> "OmaterminalWindow"
                "btop" -> "BtopWindow"
                else -> agent?.windowAlias ?: "LinuxWindowActivity"
            }
        val key =
            pendingLinuxLaunch?.takeIf { System.currentTimeMillis() - it.second in 0..5_000L }?.also { pendingLinuxLaunch = null }?.first
                ?: name?.let { n -> linuxApps.apps.firstOrNull { it.name == n }?.let { "l:${it.id}" } }
        val transition = androidApps.openAnimation.transitionFor(style.style, key, dev.omalauncher.system.animatorsOff(context.contentResolver))
        val intent =
            Intent()
                .setClassName(context, "dev.omalauncher.$activity")
                .setData(uri.toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        val launchDisplayId =
            targetDisplayId ?: if (style.style[Style.EXTERNAL_DISPLAY] == Style.EXTERNAL_DISPLAY_AUTO) {
                findLaunchDisplayId(context, intent)
            } else {
                null
            }
        InstantActivity.startInstantly(
            context,
            intent,
            transition,
            launchDisplayId,
        )
    }

    fun isDisplayAvailable(displayId: Int): Boolean =
        dev.omalauncher.system.isDisplayAvailable(context, displayId)

    fun openExpandedTerminal(
        name: String,
        handle: String,
        targetDisplayId: Int,
    ) {
        openWindowTask(name, agentOf("", name), "omarchy://window/$handle", targetDisplayId)
    }

    fun moveTerminalWindowToDisplay(
        window: TerminalWindows.Window,
        targetDisplayId: Int,
    ): Boolean {
        if (window.ended || window.displayId == targetDisplayId) return false
        val ticket =
            terminalWindows.beginDisplayMove(window, targetDisplayId) { id ->
                isDisplayAvailable(context, id)
            } ?: return false
        val oldEnd = window.onEnd
        val opened =
            runCatching {
                openWindowTask(window.name, window.agent, "omarchy://${TerminalWindows.HOST}/${window.id}", targetDisplayId)
            }.isSuccess
        if (!opened) {
            terminalWindows.rollbackDisplayMove(ticket)
            return false
        }
        if (!terminalWindows.commitDisplayMove(window, ticket)) return false
        if (oldEnd !== null) oldEnd.invoke()
        return true
    }

    private data class PendingWindowExpand(
        val tileId: String,
        val window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        val ticket: dev.omalauncher.terminal.TransferTicket,
        val wasActive: Boolean,
        val oldView: dev.omalauncher.ui.terminal.NativeTerminalView?,
    )

    private val pendingWindowExpands = HashMap<String, PendingWindowExpand>()

    fun openHomeTask() {
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        context.startActivity(intent)
    }

    fun returnTerminalWindowToTile(
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        tileId: String = window.originTileId ?: "built-in-${window.id}",
    ): Boolean {
        if (window.ended || window.session == null) return false
        val ticket = terminalWindows.beginTileTransfer(window, tileId) ?: return false
        val oldEnd = window.onEnd
        if (!terminals.stageBuiltInTransfer(tileId, window, ticket, oldEnd)) {
            terminalWindows.rollbackDisplayMove(ticket)
            return false
        }
        val opened = runCatching { openHomeTask() }.isSuccess
        if (!opened) {
            terminals.failBuiltInTransfer(tileId, window, ticket.attemptId)
            terminalWindows.rollbackDisplayMove(ticket)
            window.onEnd = oldEnd
            return false
        }
        return true
    }

    fun acknowledgeBuiltInTileAttached(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        attemptId: Long,
    ): Boolean {
        val pending = terminals.takePendingBuiltInTransfer(tileId, window, attemptId) ?: return false
        if (!terminalWindows.commitTileTransfer(window, pending.ticket)) {
            terminals.detachBuiltIn(tileId, window)
            window.onEnd = pending.oldEnd
            terminalWindows.rollbackDisplayMove(pending.ticket)
            return false
        }
        window.onEnd = { terminals.finishBuiltIn(tileId, window) }
        pending.oldEnd?.invoke()
        return true
    }

    fun failBuiltInTileTransfer(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        attemptId: Long,
    ): Boolean {
        val pending = terminals.failBuiltInTransfer(tileId, window, attemptId) ?: return false
        terminalWindows.rollbackDisplayMove(pending.ticket)
        window.onEnd = pending.oldEnd
        return true
    }

    fun expandBuiltInTile(
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        targetDisplayId: Int = 0,
    ): Boolean {
        val tileId = window.originTileId ?: return false
        if (window.ended || window.session == null) return false
        val wasActive = terminals.activeBuiltIn?.second === window
        val oldView = terminals.activeBuiltInViewFor(tileId, window)
        val ticket = terminalWindows.beginDisplayMove(window, targetDisplayId, ::isDisplayAvailable) ?: return false
        if (wasActive) terminals.deactivate()
        window.pendingExpandAttemptId = ticket.attemptId
        pendingWindowExpands[window.id] = PendingWindowExpand(tileId, window, ticket, wasActive, oldView)
        val opened =
            runCatching {
                openWindowTask(window.name, window.agent, "omarchy://${dev.omalauncher.ui.terminal.TerminalWindows.HOST}/${window.id}", targetDisplayId)
            }.isSuccess
        if (!opened) {
            pendingWindowExpands.remove(window.id)
            window.pendingExpandAttemptId = null
            terminalWindows.rollbackDisplayMove(ticket)
            if (wasActive) terminals.activateBuiltIn(tileId, window, oldView)
            return false
        }
        return true
    }

    fun acknowledgeTerminalWindowAttached(
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        attemptId: Long,
    ): Boolean {
        val pending = pendingWindowExpands[window.id] ?: return false
        if (pending.window !== window || pending.ticket.attemptId != attemptId) return false
        pendingWindowExpands.remove(window.id)
        if (window.pendingExpandAttemptId == attemptId) window.pendingExpandAttemptId = null
        if (!terminalWindows.commitDisplayMove(window, pending.ticket)) {
            terminalWindows.rollbackDisplayMove(pending.ticket)
            if (pending.wasActive) terminals.activateBuiltIn(pending.tileId, window, pending.oldView)
            return false
        }
        terminals.detachBuiltIn(pending.tileId, window)
        return true
    }

    fun failTerminalWindowAttach(
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        attemptId: Long,
    ): Boolean {
        val pending = pendingWindowExpands[window.id] ?: return false
        if (pending.window !== window || pending.ticket.attemptId != attemptId) return false
        pendingWindowExpands.remove(window.id)
        if (window.pendingExpandAttemptId == attemptId) window.pendingExpandAttemptId = null
        terminalWindows.rollbackDisplayMove(pending.ticket)
        if (pending.wasActive) terminals.activateBuiltIn(pending.tileId, window, pending.oldView)
        return true
    }

    fun start() {
        if (started) return
        started = true
        if (ScreenAgent.declared(context) && !ScreenAgent.enabled(context)) screenApps.forget()
        scope.launch {
            withContext(Dispatchers.IO) {
                restore.recoverNow()
                launcherFiles.sync()
                agents.load()
            }
            widgets.start()
            themes.load()
            style.start()
            searchTargets.start(scope)
            if (bootstrap.wanted) scope.launch { linuxApps.refresh(); publishLinuxShortcuts() } else linuxApps.listed = true
            if (launcherReady) scope.launch { themes.ensureReleaseRetrying() }
            when {
                !bootstrap.wanted -> bootstrap.run()
                (linuxStopped || startup.linuxOnDemand) && bootstrap.installedWithoutStart() -> Unit
                else -> {
                    if (linuxStopped) {
                        saveStopped(false)
                        proot.stopped = false
                    }
                    runLinux { bootstrap.run() }
                }
            }
        }
    }

    fun finishWelcome() {
        prefs.edit { putBoolean(SETUP_DONE, true) }
        launcherReady = true
        scope.launch { themes.ensureReleaseRetrying() }
    }

    fun installLinux(agents: List<Agent>) = runLinux { bootstrap.install(agents) }

    fun retryLinux() = if (linuxStopped) startLinux() else runLinux { bootstrap.run() }

    fun cancelLinux() {
        val install = linuxJob
        if (!bootstrap.cancel()) return
        linuxJob =
            scope.launch {
                install?.cancel()
                withContext(Dispatchers.IO) { proot.killAll() }
                install?.join()
                bootstrap.remove()
                setService(false)
            }
    }

    private fun runLinux(work: suspend () -> Unit) {
        if (linuxJob?.isActive == true) return
        linuxJob = scope.launch { withService(work) }
    }

    private suspend fun withService(work: suspend () -> Unit) {
        setService(true)
        linuxStarting = true
        try {
            withContext(Dispatchers.IO) {
                if (!prepared) {
                    proot.prepare()
                    prepared = true
                }
            }
            work()
            if (bootstrap.isInstalled) {
                onLinuxReady()
            } else {
                setService(false)
                linuxRequests.drop()
            }
        } finally {
            linuxStarting = false
        }
    }

    fun startOnDemand() {
        if (linux || linuxStopped || !bootstrap.isInstalled) return
        runLinux { bootstrap.run() }
    }

    fun whenLinux(
        run: () -> Unit,
        unavailable: () -> Unit = { openSettings(SettingsPage.Linux) },
        dropped: () -> Unit = {},
    ) {
        when {
            linux -> run()
            linuxStopped || !bootstrap.isInstalled -> unavailable()
            else -> {
                linuxRequests.add(LinuxRequests.Request(run, dropped))
                startOnDemand()
            }
        }
    }

    fun stopLinux() {
        if (linuxStopped || !bootstrap.isInstalled) return
        saveStopped(true)
        linuxRequests.drop()
        val before = linuxJob
        linuxJob =
            scope.launch {
                before?.join()
                linux = false
                widgets.linuxChanged(false)
                audio.stop()
                dbusNotifications.stop()
                dbusPortal.stop()
                sessionBus.stop()
                computerLink.linuxChanged(false)
                deviceSync.linuxChanged(false)
                withContext(Dispatchers.IO) {
                    proot.stop()
                    guestPriority.onLinuxStopped()
                }
                terminals.closeAll()
                terminalHandoff.onLinuxStopped()
                setService(false)
            }
    }

    fun startLinux() {
        if (!linuxStopped) return
        saveStopped(false)
        val before = linuxJob
        linuxJob =
            scope.launch {
                before?.join()
                proot.stopped = false
                withService { bootstrap.run() }
            }
    }

    fun removeLinux() {
        if (!bootstrap.isInstalled || linuxJob?.isActive == true) return
        linuxJob =
            scope.launch {
                linux = false
                launcherFont.forget()
                widgets.linuxChanged(false)
                audio.stop()
                dbusNotifications.stop()
                dbusPortal.stop()
                sessionBus.stop()
                computerLink.linuxChanged(false)
                deviceSync.linuxChanged(false)
                withContext(Dispatchers.IO) { proot.killAll() }
                bootstrap.remove()
                withContext(Dispatchers.IO) {
                    linuxDocuments.rotateInstallation()
                    updates.forget()
                    agents.load()
                }
                gpu.turnOff()
                linuxApps.clear()
                setService(false)
                saveStopped(false)
                proot.stopped = false
            }
    }

    private fun setService(on: Boolean) {
        linuxServiceWanted = on
        syncServiceOwners()
    }

    private fun syncServiceOwners() {
        val desired = LinkedHashSet<String>()
        if (linuxServiceWanted) desired.add("linux")
        desired.addAll(taskCenter.activeForegroundOwners())
        // Android 12+ refuses a foreground service started from the background; the work then goes on without it.
        runCatching { LinuxService.syncOwners(context, desired) }.onFailure { Log.w(TAG, "cannot start the service", it) }
    }

    private fun syncGuest() {
        if (linux) {
            provisioner.sync()
            dbusPortal.notifyThemeChanged()
        }
    }

    private var servicesStarted = false

    private suspend fun onLinuxReady() {
        if (linux) return
        if (!servicesStarted) {
            servicesStarted = true
            updateOutput()
            val clipboard = AndroidClipboard(context, guestImages, server::clipboardChanged)
            synchronized(server) { server.selection.system = clipboard }
            context.registerComponentCallbacks(
                object : ComponentCallbacks {
                    override fun onConfigurationChanged(newConfig: Configuration) = updateOutput()

                    @Deprecated("Deprecated in Java")
                    override fun onLowMemory() = Unit
                },
            )
            context.getSystemService(DisplayManager::class.java)?.registerDisplayListener(
                object : DisplayManager.DisplayListener {
                    override fun onDisplayAdded(displayId: Int) = updateOutput()

                    override fun onDisplayRemoved(displayId: Int) = updateOutput()

                    override fun onDisplayChanged(displayId: Int) = updateOutput()
                },
                Handler(Looper.getMainLooper()),
            )
            context.getSystemService(android.media.AudioManager::class.java)?.registerAudioDeviceCallback(
                object : android.media.AudioDeviceCallback() {
                    override fun onAudioDevicesAdded(addedDevices: Array<out android.media.AudioDeviceInfo>?) {
                        scheduleWorkspaceRuleEvaluation()
                    }

                    override fun onAudioDevicesRemoved(removedDevices: Array<out android.media.AudioDeviceInfo>?) {
                        scheduleWorkspaceRuleEvaluation()
                    }
                },
                Handler(Looper.getMainLooper()),
            )
            withContext(Dispatchers.IO) {
                server.start()
                proot.procShim.start()
                openBridge.start()
                phoneBridge.start()
                dns.start()
            }
        } else {
            terminalFont.write()
        }
        linux = true
        scope.launch { launcherFont.apply() }
        scope.launch { launcherFont.applyUi() }
        scope.launch { refreshApps() }
        themes.renderGuest()
        withContext(Dispatchers.IO) {
            provisioner.sync()
            restore.applyWaiting()
            audio.start()
            sessionBus.start()
            dbusNotifications.start()
            dbusPortal.start()
            synchronized(server) { server.input.setKeymap(proot.keymap.path) }
            agents.load()
        }
        widgets.linuxChanged(true)
        computerLink.linuxChanged(true)
        deviceSync.linuxChanged(true)
        refreshApps()
        withContext(Dispatchers.IO) { updates.load() }
        scope.launch {
            bootstrap.runBacklog()
            updates.check()
        }
        scope.launch { gpu.recheck() }
        linuxRequests.ready()
    }

    fun setGpu(on: Boolean) {
        if (!linux) return
        if (on) scope.launch { gpu.turnOn() } else gpu.turnOff()
    }

    fun checkUpdates() {
        if (linux) scope.launch { updates.check(force = true) }
        launcherUpdates.check(force = true)
    }

    fun updateSystem() {
        scope.launch {
            updates.updateAll()
            refreshApps()
        }
    }

    private var knownDisplayIds: Set<Int> = setOf(0)

    private fun updateOutput() {
        val outputs = collectWaylandOutputs(context)
        server.syncOutputs(outputs)
        val currentIds = outputs.mapTo(HashSet()) { it.displayId }
        wm.outputsChanged(currentIds)
        val removedIds = knownDisplayIds - currentIds
        knownDisplayIds = currentIds
        for (removed in removedIds) {
            for ((record, fallbackHost) in terminalHandoff.onDisplayRemoved(removed, 0)) {
                when (record.backend) {
                    TerminalBackend.WAYLAND -> {
                        val term = terminals.byHandoffId(record.id) ?: continue
                        when (fallbackHost) {
                            is TerminalHost.Tile -> terminals.returnToTile(term)
                            is TerminalHost.Window -> terminals.moveToDisplay(term, fallbackHost.displayId)
                            is TerminalHost.Bubble -> Unit
                        }
                    }
                    TerminalBackend.BUILT_IN -> {
                        val win = terminalWindows.byHandoffId(record.id) ?: continue
                        when (fallbackHost) {
                            is TerminalHost.Tile -> returnTerminalWindowToTile(win, fallbackHost.tileId)
                            is TerminalHost.Window -> moveTerminalWindowToDisplay(win, fallbackHost.displayId)
                            is TerminalHost.Bubble -> Unit
                        }
                    }
                }
            }
        }
        val metrics = context.resources.displayMetrics
        val scale = outputScale()
        terminalFont.update(metrics.density, context.resources.configuration.fontScale, scale, metrics.widthPixels)
        scheduleWorkspaceRuleEvaluation()
    }

    fun switchWorkspace(
        idOrName: String,
        manual: Boolean = true,
    ): dev.omalauncher.widgets.WorkspaceSwitchResult {
        val target =
            workspaces.find(idOrName)
                ?: return dev.omalauncher.widgets.WorkspaceSwitchResult.Failed(listOf("workspace not found: $idOrName"))
        if (!widgets.home.settled()) {
            return dev.omalauncher.widgets.WorkspaceSwitchResult.Failed(listOf("home layout is being saved"))
        }
        val result =
            workspaces.switchTo(
                targetId = target.id,
                outgoingLayoutText = widgets.home.currentLayoutText(),
                outgoingActivePage = currentHomePage(),
                manual = manual,
            ) { incoming ->
                widgets.home.applyWorkspaceLayout(incoming)
            }
        if (result is dev.omalauncher.widgets.WorkspaceSwitchResult.Success) {
            onWorkspacePageRestored(result.activePage)
        }
        return result
    }

    fun switchWorkspaceFromOwl(idOrName: String): Boolean {
        val target = workspaces.find(idOrName) ?: return false
        if (target.id == workspaces.active().id) return false
        if (workspaces.isManualOverride()) return false
        return switchWorkspace(target.id, manual = false) is dev.omalauncher.widgets.WorkspaceSwitchResult.Success
    }

    fun connectedExternalDisplayNames(): List<String> {
        val dm = context.getSystemService(DisplayManager::class.java) ?: return emptyList()
        return dm.displays
            .filter {
                it.displayId != android.view.Display.DEFAULT_DISPLAY &&
                    it.isValid &&
                    (it.flags and android.view.Display.FLAG_PRIVATE) == 0 &&
                    it.state != android.view.Display.STATE_OFF
            }.map { it.name?.takeIf { n -> n.isNotBlank() } ?: "Display ${it.displayId}" }
    }

    fun connectedAudioDeviceNames(): List<String> {
        val am = context.getSystemService(android.media.AudioManager::class.java) ?: return emptyList()
        return am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
            .filter {
                it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                    it.type == android.media.AudioDeviceInfo.TYPE_USB_DEVICE ||
                    it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET ||
                    it.type == android.media.AudioDeviceInfo.TYPE_HDMI ||
                    it.type == android.media.AudioDeviceInfo.TYPE_DOCK
            }.mapNotNull { d -> d.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() } }
            .distinct()
    }

    fun scheduleWorkspaceRuleEvaluation() {
        if (!widgets.loaded || workspaces.rules.value.isEmpty()) return
        workspaceRuleJob?.cancel()
        workspaceRuleJob =
            scope.launch(Dispatchers.Main) {
                kotlinx.coroutines.delay(800L)
                when (val decision = workspaces.evaluateHardwareChange(connectedExternalDisplayNames(), connectedAudioDeviceNames())) {
                    is dev.omalauncher.widgets.AutoSwitchDecision.SwitchTo -> switchWorkspace(decision.workspaceId, manual = false)
                    dev.omalauncher.widgets.AutoSwitchDecision.None -> Unit
                }
            }
    }

    fun resolveSessionRestoreCandidates(): List<dev.omalauncher.widgets.ResolvedRestoreItem> =
        workspaceSession.resolveAll(
            workspaceId = null,
            validateProject = { pid ->
                val res = projectStore.validateForLaunch(pid)
                if (res.isFailure) {
                    false to (res.exceptionOrNull()?.message ?: "unavailable")
                } else {
                    true to null
                }
            },
            checkLinuxApp = { desktopId, _ ->
                if (!linux) {
                    Triple(false, false, "Linux is not running")
                } else {
                    val app = linuxApps.apps.firstOrNull { it.id == desktopId || it.matches(desktopId) }
                    if (app == null) {
                        Triple(false, false, "app not installed")
                    } else {
                        val open = findMatchingWindow(app) != null
                        Triple(true, open, null)
                    }
                }
            },
            checkPathExists = { path ->
                if (path.startsWith("/")) {
                    linux && proot.guestFile(path)?.exists() == true
                } else {
                    File(path).exists()
                }
            },
        )

    fun reopenRestoreItems(items: List<dev.omalauncher.widgets.ResolvedRestoreItem>) {
        for (item in items) {
            if (!item.available) continue
            val c = item.candidate
            when (c.kind) {
                dev.omalauncher.widgets.RestoreItemKind.PROJECT -> {
                    val pid = c.projectId ?: continue
                    val p = projectStore.validateForLaunch(pid).getOrNull() ?: continue
                    val agent = agents.installed.firstOrNull { it.bin == (c.agentBin ?: p.preferredAgent) } ?: agents.default
                    val sessionId = agent?.let { projectStore.latestSession(p.id, it.bin, jobStore) }
                    val resumeCmd =
                        if (agent != null && sessionId != null) agentResumeTerminalCommand(agent, sessionId, p.workdir) else null
                    if (agent != null && sessionId != null && resumeCmd != null) {
                        resumeAgentConversation(agent, p, sessionId, resumeCmd, p.name)
                    } else {
                        terminal("cd ${shellQuote(p.workdir)} && exec ${'$'}SHELL", p.name, agent, whenDone = WhenDone.CLOSE)
                    }
                }
                dev.omalauncher.widgets.RestoreItemKind.APP -> {
                    val desktopId = c.linuxDesktopId ?: continue
                    val app = linuxApps.apps.firstOrNull { it.id == desktopId || it.matches(desktopId) } ?: continue
                    if (c.guestPaths.isNotEmpty()) launch(app, c.guestPaths) else launch(app)
                }
                dev.omalauncher.widgets.RestoreItemKind.DIRECTORY -> c.path?.let { openFiles(it) }
                dev.omalauncher.widgets.RestoreItemKind.EDITOR_FILE -> c.path?.let { edit(it) }
            }
        }
        workspaceSession.markHandledForSession()
    }

    /** wl_output scales are integers. */
    private fun outputScale() =
        context.resources.displayMetrics.density
            .toInt()
            .coerceIn(1, 4)

    fun retryUpdates() {
        if (linux) scope.launch { bootstrap.runBacklog() }
    }

    private var screens = 0

    fun screenStarted() {
        if (screens++ == 0) proot.procShim.setActive(true)
        if (linux) scope.launch { updates.check() }
    }

    fun screenStopped() {
        screens = (screens - 1).coerceAtLeast(0)
        if (screens == 0) proot.procShim.setActive(false)
    }

    val appsListed get() = androidApps.listed && linuxApps.listed && widgets.allLoaded

    fun installMissing(apps: List<MissingApp>) {
        scope.launch {
            missingApps.install(apps)
            widgets.recheckDependencies()
            refreshApps()
        }
    }

    suspend fun refreshApps() {
        if (linux) {
            linuxApps.refresh()
            publishLinuxShortcuts()
        }
    }

    fun uninstall(
        app: LinuxApp,
        removal: AppRemoval,
    ) {
        val sameRemoval = linuxApps.removals.filterValues { it == removal }.keys + app.id
        scope.launch {
            val removed =
                when (removal) {
                    is AppRemoval.Package -> pacman.remove(removal.name)
                    is AppRemoval.Program -> withContext(Dispatchers.IO) { removal.file.delete() }
                    is AppRemoval.Entry -> withContext(Dispatchers.IO) { removal.file.delete() }
                }
            refreshApps()
            if (!removed) {
                Toast.makeText(context, context.getString(R.string.linux_app_uninstall_failed, app.name), Toast.LENGTH_LONG).show()
                return@launch
            }
            val listed = linuxApps.apps.mapTo(HashSet()) { it.id }
            for (id in sameRemoval - listed) widgets.shortcuts.removeLinux(id)
        }
    }

    fun shortcutIcon(
        shortcut: Shortcut,
        mono: Boolean,
    ): ImageBitmap? {
        if (shortcut.isStore) return storeIcon(mono)
        androidKeyOf(shortcut)?.let { return androidApps.icon(it, mono) }
        shortcut.owl?.let { file -> return widgets.specs.app(file)?.let { owlIcon(it, mono) } }
        val id = shortcut.linux?.id ?: return null
        return linuxApps.icon(id, mono)
    }

    val storeLabel get() = context.getString(R.string.store_apps_title)

    private data class StoreLook(
        val accent: Int,
        val plate: Int,
        val mark: Int,
        val pixel: Boolean,
    )

    private var storeIcons by mutableStateOf<Pair<StoreLook, Pair<ImageBitmap, ImageBitmap>>?>(null)

    private var storeIconsAsked: StoreLook? = null

    @MainThread
    fun storeIcon(mono: Boolean): ImageBitmap? {
        val drawn = storeIcons
        val wanted = StoreLook(Palette.accent.toArgb(), Palette.surface.toArgb(), (Palette.named("bright_magenta") ?: Palette.accent).toArgb(), LauncherStyle.pixelIcons)
        if (drawn?.first != wanted && storeIconsAsked != wanted) {
            storeIconsAsked = wanted
            scope.launch {
                val icons = withContext(Dispatchers.Default) { drawStoreIcons(wanted) } ?: return@launch
                if (storeIconsAsked == wanted) storeIcons = wanted to icons
            }
        }
        val icons = drawn?.second ?: return null
        return if (mono) icons.second else icons.first
    }

    private fun drawStoreIcons(look: StoreLook): Pair<ImageBitmap, ImageBitmap>? {
        val size = (52 * context.resources.displayMetrics.density).toInt()
        if (look.pixel) {
            val tile = pixelTile(PixelIcons.named(context, "app-store") ?: return null, size, look.plate, mapOf('m' to look.accent, 'k' to look.mark))
            return tile.asImageBitmap() to bitmapMask(tile).asImageBitmap()
        }
        val icon = decodeSvgIcon(storeSvg(look.plate), size, look.accent) ?: return null
        val bag = decodeSvgIcon(STORE_BAG_SVG, size, look.accent) ?: return null
        return icon.asImageBitmap() to bitmapMask(bag).asImageBitmap()
    }

    private val owlIcons = mutableStateMapOf<Pair<String, Int>, Pair<ImageBitmap, ImageBitmap>>()

    private val owlIconsAsked = ConcurrentHashMap.newKeySet<Pair<String, Int>>()

    fun owlIcon(
        spec: WidgetSpec,
        mono: Boolean,
    ): ImageBitmap? {
        val program = spec.program ?: return null
        val key = program.iconKey ?: return null
        val accent = Palette.accent.toArgb()
        val drawn =
            owlIcons[key to accent] ?: run {
                if (owlIconsAsked.add(key to accent)) {
                    scope.launch {
                        val icon = withContext(Dispatchers.Default) { drawOwlIcon(program, accent) } ?: return@launch
                        owlIcons[key to accent] = icon
                        owlIcons.keys.removeAll { it.first == key && it.second != accent }
                        owlIconsAsked.removeAll { it.first == key && it.second != accent }
                    }
                }
                owlIcons.entries.firstOrNull { it.key.first == key }?.value
            }
        return if (mono) drawn?.second else drawn?.first
    }

    suspend fun drawOwlIcons(specs: List<WidgetSpec>) {
        val accent = Palette.accent.toArgb()
        val programs = specs.mapNotNull { it.program }.filter { p -> p.iconKey.let { it != null && owlIconsAsked.add(it to accent) } }
        val drawn = withContext(Dispatchers.Default) { programs.map { p -> async { p.iconKey!! to drawOwlIcon(p, accent) } }.awaitAll() }
        for ((key, icon) in drawn) if (icon != null) owlIcons[key to accent] = icon
    }

    private fun drawOwlIcon(
        program: Program,
        accent: Int,
    ): Pair<ImageBitmap, ImageBitmap>? {
        val size = (52 * context.resources.displayMetrics.density).toInt()
        val image = program.iconImage
        val bmp = if (image != null) decodeImageIcon(image, size) else decodeSvgIcon(program.icon!!, size, accent)
        return bmp?.let { it.asImageBitmap() to bitmapMask(it).asImageBitmap() }
    }

    fun shortcutLabel(shortcut: Shortcut) =
        storeLabel.takeIf { shortcut.isStore }
            ?: androidKeyOf(shortcut)?.let { androidApps.labels[it] }
            ?: shortcut.owl?.let { widgets.specs.app(it)?.name }
            ?: shortcut.label

    fun hasDot(shortcut: Shortcut) =
        shortcut.component?.let { NotificationDots.has(it.packageName, shortcut.profile) }
            ?: shortcut.androidShortcut?.let { NotificationDots.has(it.packageName, shortcut.profile, it.id) }
            ?: false

    private fun androidKeyOf(shortcut: Shortcut) =
        shortcut.component?.let { androidApps.pinned(it, shortcut.profile)?.key ?: androidAppKey(it, shortcut.profile) }
            ?: shortcut.androidShortcut?.let { androidShortcutKey(it, shortcut.profile) }

    private val launchedNames = ConcurrentHashMap<String, String>()
    @Volatile private var pendingLinuxLaunch: Pair<String, Long>? = null

    private val launchedAgents = ConcurrentHashMap<String, Agent>()

    private fun followsTerminalFont(appId: String) =
        when {
            appId == "foot" -> true
            launchedNames.containsKey(appId) -> !terminalFont.hasOwnSize(appId)
            appId.startsWith(TerminalTiles.APP_ID_PREFIX) -> !terminals.hasOwnFont(appId)
            else -> false
        }

    fun terminal(
        command: String?,
        name: String,
        agent: Agent? = null,
        builtIn: Boolean = builtInTerminal,
        whenDone: WhenDone = if (command == null) WhenDone.CLOSE else WhenDone.KEEP_FAILED,
    ) {
        val runs = if (command == null || whenDone == WhenDone.CLOSE) null else agent ?: agentRunBy(command, name)
        if (command == null || runs == null) {
            openTerminal(command, name, agent, builtIn, whenDone)
            return
        }
        whenLinux(
            run = {
                val conversation =
                    jobRunner.openConversation(
                        source = RunSource.MANUAL,
                        agentBin = runs.bin,
                        projectId = null,
                        workdir = null,
                        prompt = "",
                        mode = JobMode.ASK,
                        sessionId = null,
                    )
                showConversation(conversation, command, name, runs, builtIn, whenDone)
            },
            unavailable = { openSettings(SettingsPage.Linux) },
        )
    }

    private fun agentRunBy(
        command: String,
        name: String,
    ): Agent? = AGENTS.firstOrNull { it.name == name || it.bin == command.trim().substringBefore(' ') }

    private fun openTerminal(
        command: String?,
        name: String,
        agent: Agent?,
        builtIn: Boolean,
        whenDone: WhenDone,
        runId: String? = null,
        onExit: () -> Unit = {},
    ): TerminalWindows.Window? {
        if (!linux) {
            whenLinux(
                run = { openTerminal(command, name, agent, builtIn, whenDone, runId, onExit) },
                unavailable = {
                    openSettings(SettingsPage.Linux)
                    onExit()
                },
                dropped = onExit,
            )
            return null
        }
        if (builtIn) {
            val runs = agent ?: AGENTS.firstOrNull { it.name == name }
            val window = terminalWindows.add(command, name, runs, terminalFont.sizeOf(command), whenDone, runId)
            openWindowTask(name, runs, "omarchy://${TerminalWindows.HOST}/${window.id}")
            return window
        }
        val slug = if (agent == null || agent.name == name) name else "${agent.bin} $name"
        val appId = "omarchy." + slug.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        launchedNames[appId] = name
        if (agent != null) launchedAgents[appId] = agent
        val args = command?.let { " -e bash -c " + shellQuote(if (whenDone == WhenDone.KEEP) "$it; exec bash" else it) }.orEmpty()
        launch("foot --app-id=$appId${terminalFont.optionFor(appId, command)}$args", GuestOwner.AppWindow("foot"), onExit)
        return null
    }

    fun runAgentInTerminal(
        agent: Agent,
        request: AgentPrompt?,
        name: String,
        source: RunSource,
        projectId: String?,
    ) {
        whenLinux({
            val sessionId = newAgentSessionId(agent.bin)
            val conversation =
                jobRunner.openConversation(
                    source = source,
                    agentBin = agent.bin,
                    projectId = projectId,
                    workdir = request?.workdir,
                    prompt = request?.prompt.orEmpty(),
                    mode = if (request?.readOnly == true) JobMode.READ_ONLY else JobMode.ASK,
                    sessionId = sessionId,
                )
            showConversation(conversation, agentTerminalCommand(agent, request, sessionId), name, agent)
        })
    }

    private fun showConversation(
        conversation: ConversationRun,
        command: String,
        name: String,
        agent: Agent,
        builtIn: Boolean = builtInTerminal,
        whenDone: WhenDone = WhenDone.KEEP_FAILED,
    ) {
        openTerminal(command, name, agent, builtIn, whenDone, conversation.runId, onExit = { conversation.terminalEnded(null) })?.let { window ->
            conversation.attachTerminal(window.id)
            window.onGone = { exitCode -> conversation.terminalEnded(exitCode) }
        }
    }

    private fun resumeAgentConversation(
        agent: Agent,
        project: AgentProject,
        sessionId: String,
        command: String,
        name: String,
    ) {
        whenLinux({
            val conversation =
                jobRunner.openConversation(
                    source = RunSource.MANUAL,
                    agentBin = agent.bin,
                    projectId = project.id,
                    workdir = project.workdir,
                    prompt = "",
                    mode = JobMode.ASK,
                    sessionId = sessionId,
                )
            showConversation(conversation, command, name, agent)
        })
    }

    val builtInTerminal get() = style.style[Style.TERMINAL_BUILT_IN] && TerminalLibrary.available

    val linuxWindowShown = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun opensBuiltInTerminal(app: LinuxApp) =
        linux && if (app.exec == OMATERMINAL_COMMAND) TerminalLibrary.available else builtInTerminal && (app.terminal || app.exec == TERMINAL_COMMAND)

    private fun openOmaterminal() = terminal(null, OMATERMINAL_COMMAND, builtIn = TerminalLibrary.available)

    fun open(shortcut: Shortcut) {
        shortcut.linux?.let { pinned -> launch(linuxApps.apps.firstOrNull { it.id == pinned.id } ?: pinned) }
        shortcut.component?.let { c ->
            androidApps.pinned(c, shortcut.profile)?.let(androidApps::open) ?: androidApps.open(c, shortcut.profile)
        }
        shortcut.androidShortcut?.let { androidApps.open(it, shortcut.profile) }
        shortcut.owl?.let(::openOwlApp)
        if (shortcut.isStore) openAppStore()
    }

    fun pairOf(item: HomeItem): Pair<Shortcut, Shortcut>? = (item as? Folder)?.pair?.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2 }

    fun openTogether(
        first: Shortcut,
        second: Shortcut,
    ) {
        val beside = second.component ?: return open(first)
        open(first)
        scope.launch {
            withTimeoutOrNull(FIRST_APP_SHOWS_MS) { snapshotFlow { widgets.visible }.first { !it } }
            androidApps.openBeside(beside)
        }
    }

    fun runBoundAppAction(opaqueId: String): Boolean {
        val bound = boundAppActions.get(opaqueId) ?: return false
        return androidApps.openIfAvailable(dev.omalauncher.apps.ShortcutRef(bound.packageName, bound.shortcutId), bound.profile)
    }

    fun isBoundAppActionAvailable(opaqueId: String): Boolean {
        val bound = boundAppActions.get(opaqueId) ?: return false
        return androidApps.isShortcutAvailable(dev.omalauncher.apps.ShortcutRef(bound.packageName, bound.shortcutId), bound.profile)
    }

    fun appendSelectedTextToFile(
        path: String,
        text: String,
    ): Boolean {
        val target =
            if (path.startsWith("/")) {
                if (linux) proot.guestFile(path) else null
            } else {
                File(context.filesDir, path)
            } ?: return false
        val root = if (path.startsWith("/")) proot.guestFile("/") else context.filesDir
        if (root != null && !target.canonicalPath.startsWith(root.canonicalPath + File.separator)) return false
        return runCatching {
            val existing = if (target.isFile) target.readText() else ""
            val updated = if (existing.isEmpty()) text else if (existing.endsWith("\n")) "$existing$text" else "$existing\n$text"
            dev.omalauncher.storage.AtomicFiles.write(target, updated.toByteArray())
            true
        }.getOrDefault(false)
    }

    fun launch(app: LinuxApp) {
        pendingLinuxLaunch = "l:${app.id}" to System.currentTimeMillis()
        if (app.exec == FILES_COMMAND) return openFiles()
        if (app.exec == EDIT_COMMAND) return edit()
        if (app.exec == VOICE_COMMAND) return openVoice()
        workspaceSession.recordLinuxApp(workspaces.active().id, app.id, app.name)
        if (app.exec == OMATERMINAL_COMMAND) return openOmaterminal()
        if (app.terminal) return terminal(app.exec, app.name)
        if (app.exec == TERMINAL_COMMAND && builtInTerminal) return terminal(null, app.name)
        // Single-instance apps exit on a second launch, showing nothing. Quickshell apps (App Finder) all share the
        // app_id org.quickshell; their window title is their name.
        findMatchingWindow(app)?.let { if (bringToFront(it)) return }
        launchApp(app.exec, GuestOwner.AppWindow(app.name))
    }

    fun launch(
        app: LinuxApp,
        guestPaths: List<String>,
        isUri: Boolean = false,
    ) {
        if (guestPaths.isEmpty()) return launch(app)
        val argv = dev.omalauncher.linux.buildExecArgv(app, guestPaths, isUri = isUri)
        if (argv == null) {
            Log.w(TAG, "rejected invalid launch arguments for ${app.id}")
            return
        }
        pendingLinuxLaunch = "l:${app.id}" to System.currentTimeMillis()
        workspaceSession.recordLinuxApp(workspaces.active().id, app.id, app.name, guestPaths)
        if (app.terminal) {
            terminal(argv.joinToString(" ") { shellQuote(it) }, app.name)
            return
        }
        val existing = findMatchingWindow(app)
        launchApp(argv, GuestOwner.AppWindow(app.name))
        if (existing != null) bringToFront(existing)
    }

    private fun findMatchingWindow(app: LinuxApp): XdgToplevel? =
        wm.appWindows.firstOrNull { (it.appId.isNotEmpty() && app.matches(it.appId)) || it.title.equals(app.name, ignoreCase = true) }

    private fun bringToFront(window: XdgToplevel): Boolean {
        val handle = wm.handleOf(window) ?: return false
        return bringToFront(handle)
    }

    private fun bringToFront(handle: String): Boolean {
        val task =
            context.getSystemService(ActivityManager::class.java).appTasks.firstOrNull {
                runCatching { it.taskInfo?.baseIntent?.data?.lastPathSegment }.getOrNull() == handle
            } ?: return false
        return runCatching { task.moveToFront() }.isSuccess
    }

    fun setLinuxNotificationsEnabled(on: Boolean) {
        linuxNotifications.setEnabled(on)
        if (!linux) return
        if (on) dbusNotifications.start() else dbusNotifications.stop()
    }

    fun setDesktopPortalEnabled(on: Boolean) {
        desktopPortal.setEnabled(on)
        proot.portalEnabled = on
        if (!linux) return
        scope.launch(Dispatchers.IO) {
            provisioner.sync()
            if (on) {
                dbusPortal.start()
                if (!bootstrap.isPortalInstalled()) {
                    pacman.install(dev.omalauncher.linux.Package(name = "xdg-desktop-portal", version = "", description = "", repo = "extra", installed = false))
                }
            } else {
                dbusPortal.stop()
            }
        }
    }

    fun setShareInSheetEnabled(on: Boolean) {
        desktopPortal.setShareInSheet(on)
        if (bootstrap.isInstalled) {
            ShareInActivity.listedInShareSheet(context, true, on)
        }
    }

    fun setOpenWithEnabled(on: Boolean) {
        linuxAssociations.setOpenWithEnabled(on)
        if (bootstrap.isInstalled) {
            OpenInLinuxActivity.listedInOpenWith(context, true, on, linuxAssociations.linkOpenEnabled)
        }
    }

    fun setLinkOpenEnabled(on: Boolean) {
        linuxAssociations.setLinkOpenEnabled(on)
        if (bootstrap.isInstalled) {
            OpenInLinuxActivity.listedInOpenWith(context, true, linuxAssociations.openWithEnabled, on)
        }
    }

    fun resetLinuxAssociations() {
        linuxAssociations.resetAssociations()
    }

    fun togglePinnedLinuxShortcut(appId: String): Boolean {
        val added = linuxAssociations.togglePinnedShortcut(appId)
        publishLinuxShortcuts()
        return added
    }

    fun publishLinuxShortcuts() {
        val apps = linuxApps.apps
        val resolved =
            linuxAssociations.pinnedShortcutIds.mapNotNull { id ->
                val exact = apps.firstOrNull { it.id == id }
                val match =
                    exact
                        ?: apps.filter { it.matches(id) }.singleOrNull()?.also {
                            linuxAssociations.replacePinnedShortcutId(id, it.id)
                        }
                match?.let { it to linuxApps.icons[it.id]?.asAndroidBitmap() }
            }
        dev.omalauncher.system.LauncherShortcuts.publish(context, resolved)
    }

    fun launchPinnedLinuxApp(desktopId: String): Boolean {
        val apps = linuxApps.apps
        val exact = apps.firstOrNull { it.id == desktopId }
        val match =
            exact ?: apps.filter { it.matches(desktopId) }.singleOrNull()?.also {
                linuxAssociations.replacePinnedShortcutId(desktopId, it.id)
                publishLinuxShortcuts()
            } ?: return false
        launch(match)
        return true
    }

    private fun portalSettingsSnapshot(): dev.omalauncher.dbus.PortalSettingsSnapshot {
        val theme = themes.current
        val dark = !(theme?.isLight ?: false)
        val accent = theme?.colors?.get("accent") ?: theme?.colors?.get("blue")
        return dev.omalauncher.dbus.PortalSettingsSnapshot.fromHex(accent, dark)
    }

    private fun openNotificationTarget(target: dev.omalauncher.dbus.NotificationTarget) {
        val apps = linuxApps.apps
        val match =
            target.desktopEntry?.let { entry ->
                apps.firstOrNull { it.matches(entry) || it.name.equals(entry, ignoreCase = true) }
            } ?: target.appName.takeIf { it.isNotBlank() }?.let { name ->
                apps.firstOrNull { it.matches(name) || it.name.equals(name, ignoreCase = true) }
            }
        if (match != null) {
            launch(match)
            return
        }
        val open =
            wm.appWindows.firstOrNull { w ->
                (target.desktopEntry != null && w.appId.equals(target.desktopEntry, ignoreCase = true)) ||
                    (target.appName.isNotBlank() && (w.appId.equals(target.appName, ignoreCase = true) || w.title.equals(target.appName, ignoreCase = true)))
            }
        if (open != null && bringToFront(open)) return
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
    }

    fun displayName(
        appId: String,
        title: String,
    ): String {
        launchedNames[appId]?.let { return it }
        linuxApps.apps.firstOrNull { it.matches(appId) }?.let { return it.name }
        return title.ifEmpty { appId.ifEmpty { context.getString(R.string.home_linux_window) } }
    }

    fun agentOf(
        appId: String,
        name: String?,
    ): Agent? = launchedAgents[appId] ?: AGENTS.firstOrNull { it.name == name }

    fun iconNamed(name: String): ImageBitmap? = linuxApps.apps.firstOrNull { it.name == name }?.let { linuxApps.icon(it.id, mono = false) }

    fun openSettings(
        page: SettingsPage = SettingsPage.Settings,
        homePage: Int? = null,
        args: Map<String, String> = emptyMap(),
    ) {
        InstantActivity.startInstantly(context, SettingsActivity.intent(context, page, homePage, args))
    }

    fun openTask(jobId: String?) = openSettings(SettingsPage.Task, args = buildMap { jobId?.let { put(SettingsArg.JOB, it) } })

    fun openRun(
        jobId: String?,
        runId: String,
        nodeId: String? = null,
    ) = openSettings(
        SettingsPage.Run,
        args = buildMap {
            jobId?.let { put(SettingsArg.JOB, it) }
            put(SettingsArg.RUN, runId)
            nodeId?.let { put(SettingsArg.NODE, it) }
        },
    )

    fun openProcesses() = openSettings(SettingsPage.Processes)

    fun stopRun(
        runId: String,
        terminalSessionId: String?,
    ) {
        if (jobRunner.isRunnerOwned(runId)) {
            jobRunner.cancelRun(runId)
        } else {
            terminalSessionId?.let { stopTerminal(it) }
        }
    }

    fun stopTerminal(windowId: String) {
        terminalWindows[windowId]?.let { terminalWindows.close(it) }
        scope.launch(Dispatchers.IO) {
            proot.guestProcesses.groupRef(GuestOwner.Terminal(windowId))?.let { proot.guestProcesses.stop(it) }
        }
    }

    fun terminalMinimizer(window: TerminalWindows.Window): (() -> Unit)? =
        when {
            window.ended || window.minimized -> null
            style.style[Style.TERMINAL_BUBBLES] == Style.TERMINAL_BUBBLES_OFF -> null
            else -> ({ minimizeTerminalWindow(window) })
        }

    private fun minimizeTerminalWindow(window: TerminalWindows.Window) {
        val system = style.style[Style.TERMINAL_BUBBLES] == Style.TERMINAL_BUBBLES_SYSTEM && systemBubbleSupport(context) == SystemBubbleSupport.READY
        if (!system || window.session == null || !bubbleTerminalWindow(window)) returnTerminalWindowToTile(window)
    }

    private fun bubbleTerminalWindow(window: TerminalWindows.Window): Boolean {
        val bubble =
            NotifyBubble(
                shortcutId = "terminal:${window.id}",
                label = window.name,
                uri = terminalUri(window),
                icon = {
                    iconNamed(window.agent?.name ?: window.name)?.asAndroidBitmap()
                        ?: taskIcon(window.name, Palette.background.toArgb(), Palette.accent.toArgb())
                },
                onGone = { terminalWindows.bubbleGone(window) },
            )
        val shown = window.onEnd
        if (!terminalWindows.minimize(window, bubble)) return false
        shown?.invoke()
        return true
    }

    fun restoreTerminalWindow(window: TerminalWindows.Window) {
        val shown = window.onEnd
        if (!terminalWindows.restore(window)) return
        openWindowTask(window.name, window.agent, terminalUri(window))
        shown?.invoke()
    }

    private fun terminalUri(window: TerminalWindows.Window) = "omarchy://${TerminalWindows.HOST}/${window.id}"

    fun openTerminalWindow(window: TerminalWindows.Window) {
        if (window.minimized) return restoreTerminalWindow(window)
        val tileId = terminals.builtInTiles.entries.firstOrNull { it.value === window }?.key
        when {
            tileId == null -> if (!bringToFront(window.id)) openWindowTask(window.name, window.agent, "omarchy://${TerminalWindows.HOST}/${window.id}")
            !expandBuiltInTile(window) -> {
                terminals.peeking = tileId
                openHomeTask()
            }
        }
    }

    fun openAppStore() = openSettings(SettingsPage.AppStore, widgets.activePage)

    fun openOwlApp(name: String) {
        if (!widgets.isApp(name)) return
        val transition = androidApps.openAnimation.transitionFor(style.style, "o:$name", dev.omalauncher.system.animatorsOff(context.contentResolver))
        InstantActivity.startInstantly(context, OwlAppActivity.intent(context, name), transition)
    }

    fun openVoice() {
        InstantActivity.startInstantly(context, Intent(context, VoiceActivity::class.java))
    }

    fun backToVoice() {
        InstantActivity.startInstantly(context, VoiceActivity.back(context))
    }

    fun editByVoice(spec: WidgetSpec) {
        InstantActivity.startInstantly(context, VoiceActivity.edit(context, spec.file.name))
    }

    fun openFiles(path: String? = null) {
        if (!path.isNullOrBlank()) workspaceSession.recordDirectory(workspaces.active().id, path)
        InstantActivity.startInstantly(context, Intent(context, FilesActivity::class.java).putExtra(FilesActivity.EXTRA_PATH, path))
    }

    fun edit(
        path: String? = null,
        done: String? = null,
    ) {
        if (!path.isNullOrBlank()) workspaceSession.recordEditorFile(workspaces.active().id, path)
        InstantActivity.startInstantly(context, EditorActivity.intent(context, path, done))
    }

    fun launch(
        command: String,
        owner: GuestOwner,
        onExit: () -> Unit = {},
    ) = start(command, owner, keepChildren = false, onExit)

    /** Some apps' commands only start the app and exit. */
    fun launchApp(
        command: String,
        owner: GuestOwner,
    ) = start(command, owner, keepChildren = true) {}

    fun launchApp(
        argv: List<String>,
        owner: GuestOwner,
    ) = startGuest(argv.joinToString(" "), keepChildren = true, onExit = {}) { onLine ->
        proot.runArgv(argv, owner, keepChildren = true, onLine = onLine)
    }

    private fun start(
        command: String,
        owner: GuestOwner,
        keepChildren: Boolean,
        onExit: () -> Unit,
    ) = startGuest(command, keepChildren, onExit) { onLine ->
        proot.run("exec $command", owner, keepChildren, onLine)
    }

    private fun startGuest(
        label: String,
        keepChildren: Boolean,
        onExit: () -> Unit,
        runBlock: ((String) -> Unit) -> Int,
    ) {
        if (!linux) {
            return whenLinux(
                run = { startGuest(label, keepChildren, onExit, runBlock) },
                unavailable = {
                    openSettings(SettingsPage.Linux)
                    onExit()
                },
                dropped = onExit,
            )
        }
        val name = LogText.command(label)
        Log.i(TAG, "launch: $name")
        thread(name = "guest-launch", isDaemon = true) {
            var lines = 0
            val code =
                runCatching {
                    runBlock {
                        lines++
                        if (BuildConfig.DEBUG) Log.i(TAG, "[${label.take(24)}] $it")
                    }
                }.getOrElse { -1 }
            Log.i(TAG, "exited $code: $name, $lines lines of output")
            onExit()
        }
    }

    companion object {
        private const val TAG = "runtime"
        private const val SETUP_DONE = "setup_done"
        private const val LINUX_STOPPED = "linux_stopped"
        private const val FIRST_APP_SHOWS_MS = 3_000L
    }
}
