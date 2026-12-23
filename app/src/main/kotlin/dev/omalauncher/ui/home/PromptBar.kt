package dev.omalauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.omalauncher.linux.AgentPrompt
import kotlinx.coroutines.launch
import dev.omalauncher.jobs.AttachmentSource
import dev.omalauncher.system.DragDropStaging
import dev.omalauncher.system.DragDropValidator
import dev.omalauncher.system.DragEventExtractor
import dev.omalauncher.system.DragGrantHandle
import dev.omalauncher.system.DropItem
import dev.omalauncher.system.DropProposal
import dev.omalauncher.system.DropSourceKind
import dev.omalauncher.system.DropTargetKind
import dev.omalauncher.system.DropTargetSpec
import dev.omalauncher.system.StagedDropFile
import dev.omalauncher.ui.DropPreviewDialog
import dev.omalauncher.ui.dropTargetHighlight
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.DragEvent
import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import dev.omalauncher.ui.kit.ActionChip
import dev.omalauncher.ui.kit.Icon
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import dev.omalauncher.search.SearchUrls
import dev.omalauncher.search.PromptTarget
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.kit.IconButton
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.AGENT_ENTRY
import dev.omalauncher.linux.Agent
import dev.omalauncher.search.EnterAction
import dev.omalauncher.search.EnterFallback
import dev.omalauncher.search.InputModeKind
import dev.omalauncher.search.InputModeParser
import dev.omalauncher.search.PendingConfirmedJob
import dev.omalauncher.search.PromptDispatch
import dev.omalauncher.search.PromptSubmitController
import dev.omalauncher.search.SubmitOutcome
import dev.omalauncher.search.SearchTarget
import dev.omalauncher.system.openUrl
import dev.omalauncher.theme.Style
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.ColorFilter
import dev.omalauncher.system.hasPermission
import dev.omalauncher.ui.ClearTextButton
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Divider
import dev.omalauncher.ui.kit.Menu
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.MenuPicture
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.color
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.keyActivated
import dev.omalauncher.SettingsPage
import dev.omalauncher.ui.kit.glassLight
import dev.omalauncher.terminal.WhenDone
import dev.omalauncher.voice.Speech
import dev.omalauncher.apps.recentApps
import dev.omalauncher.ui.rememberPixelPainter

enum class PromptRequest { Type, Send, Listen, Release }

val PromptBarHeight = 48.dp

@Composable
internal fun PromptBar(
    runtime: Runtime,
    state: LauncherState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val speech = remember { Speech(context.applicationContext) }
    DisposableEffect(speech) { onDispose { speech.cancel() } }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current
    val text = state.query
    val target = state.promptTarget
    val mode = target as? InputModeKind
    val webTemplate = LauncherStyle.searchWebEngine
    val aiTemplate = LauncherStyle.searchAiEngine
    val aiReady = SearchUrls.isTemplate(aiTemplate)
    var engineFor by remember { mutableStateOf<String?>(null) }
    var choosingTarget by remember { mutableStateOf(false) }
    val explicitOnly = LauncherStyle.searchExplicitOnly
    var focused by remember { mutableStateOf(false) }
    val panelShown by remember(state) { derivedStateOf { state.drawer.value > 0.01f } }
    val filesEnabled = "files" in LauncherStyle.searchSources
    LaunchedEffect(panelShown, filesEnabled, runtime.phoneFolders.changes) {
        if (panelShown && filesEnabled) runtime.fileSearchIndex.refreshIfStale()
    }
    val agent = runtime.agents.default
    val linux = linuxPhase(runtime) == LinuxPhase.Installed
    val fallback = PromptDispatch.fallback(LauncherStyle.style[Style.SEARCH_INPUT_MODE], agentReady = linux && agent != null, aiReady = aiReady)
    val opensVoice = rememberOpensVoice(runtime, agent, linux)
    val scope = rememberCoroutineScope()
    var pendingAttachments by remember { mutableStateOf<List<StagedDropFile>>(emptyList()) }
    var dropHover by remember { mutableStateOf<DropProposal?>(null) }
    var pendingDrop by remember { mutableStateOf<Triple<DropProposal, List<DropItem>, DragGrantHandle?>?>(null) }

    fun clearAttachments(deleteFiles: Boolean) {
        if (deleteFiles) {
            pendingAttachments.forEach { it.stagedFile.parentFile?.let(DragDropStaging::cleanSession) }
        }
        pendingAttachments = emptyList()
    }

    fun offerLinux() {
        focusManager.clearFocus()
        keyboard?.hide()
        state.closeNow()
        state.show(SettingsPage.Linux)
    }

    val submitController = remember { PromptSubmitController() }
    var pendingConfirmedJob by remember { mutableStateOf<PendingConfirmedJob?>(null) }

    fun clearConfirmedJob() {
        submitController.clear()
        pendingConfirmedJob = null
    }

    fun confirmJob(
        jobId: String,
        digest: String,
        payload: String,
    ) {
        pendingConfirmedJob = submitController.confirmJob(jobId, digest, payload)
    }

    fun clearBar() {
        clearConfirmedJob()
        state.resetPrompt()
        runtime.drafts.clearPromptDraft()
        clearAttachments(deleteFiles = true)
        focusManager.clearFocus()
        keyboard?.hide()
        state.closeNow()
    }

    fun dispatchOrdinaryAgent(p: String): Boolean {
        val project = runtime.projectStore.selected()
        val validatedProject =
            if (project != null) {
                runtime.projectStore.validateForLaunch(project.id).getOrElse {
                    state.show(SettingsPage.Agents)
                    return false
                }
            } else {
                null
            }
        val preferredBin = validatedProject?.preferredAgent?.let { bin -> runtime.agents.installed.firstOrNull { it.bin == bin } }
        val target = preferredBin ?: runtime.agents.default
        if (target == null) {
            state.query = p
            state.show(SettingsPage.Agents)
            return false
        }
        runtime.runAgentInTerminal(
            target,
            AgentPrompt(p, workdir = validatedProject?.workdir),
            validatedProject?.name ?: target.name,
            dev.omalauncher.jobs.RunSource.PROMPT,
            validatedProject?.id,
        )
        return true
    }

    fun send(prompt: String) {
        submitController.submit(
            prompt = prompt,
            isLinuxReady = { runtime.isLinuxRunning },
            findJob = runtime.jobStore::find,
            digestOf = dev.omalauncher.jobs.JobToml::digest,
            whenLinux = { onReady, onCancelled ->
                runtime.whenLinux(
                    run = onReady,
                    unavailable = {
                        onCancelled()
                        offerLinux()
                    },
                    dropped = onCancelled,
                )
            },
            startJob = { spec -> runtime.jobRunner.startJob(spec, source = dev.omalauncher.jobs.RunSource.PROMPT) },
            startGenericAgent = ::dispatchOrdinaryAgent,
            onClear = ::clearBar,
        )
        pendingConfirmedJob = submitController.pendingConfirmedJob
    }

    fun sendBackground(prompt: String) {
        val p = prompt.trim()
        if (p.isEmpty()) return
        if (!linux) return runtime.whenLinux({ sendBackground(p) }, unavailable = ::offerLinux)
        val project = runtime.projectStore.selected()
        val validatedProject =
            if (project != null) {
                runtime.projectStore.validateForLaunch(project.id).getOrElse {
                    state.show(SettingsPage.Agents)
                    return
                }
            } else {
                null
            }
        val preferredBin = validatedProject?.preferredAgent?.let { bin -> runtime.agents.installed.firstOrNull { it.bin == bin } }
        val target = preferredBin ?: runtime.agents.default
        if (target == null) {
            state.query = p
            state.show(SettingsPage.Agents)
            return
        }
        val attachments = pendingAttachments.map { AttachmentSource(it.originalName, it.mime) { it.stagedFile.inputStream() } }
        runtime.jobRunner.startRun(
            source = dev.omalauncher.jobs.RunSource.PROMPT,
            agent = target.bin,
            projectId = validatedProject?.id,
            prompt = p,
            mode = dev.omalauncher.jobs.JobMode.ASK,
            stageChanges = validatedProject != null,
            attachments = attachments,
            title = dev.omalauncher.jobs.JobSpec.titleFromPrompt(p),
        )
        clearAttachments(deleteFiles = true)
        clearBar()
    }

    fun runTerminal(cmd: String) {
        val c = cmd.trim()
        if (c.isEmpty()) return
        if (!linux) return offerLinux()
        runtime.terminal(c, c.substringBefore(' '), whenDone = WhenDone.KEEP)
        clearBar()
    }

    fun drawer() = if (panelShown && target == PromptTarget.Drawer) runtime.widgets.drawerPanel()?.let { runtime.widgets.panelInstance(it)?.second } else null

    fun selectTarget(selected: PromptTarget) {
        clearConfirmedJob()
        state.targetOverride = selected
        focus.requestFocus()
        keyboard?.show()
    }

    fun openInBrowser(url: String) {
        if (context.openUrl(url)) {
            clearBar()
        } else {
            Toast.makeText(context, resources.getString(R.string.store_no_browser, url), Toast.LENGTH_SHORT).show()
        }
    }

    fun openTarget(
        target: SearchTarget,
        query: String,
    ) {
        if (runtime.searchTargets.open(target, query)) {
            clearBar()
        } else {
            Toast.makeText(context, resources.getString(R.string.search_app_refused, target.name), Toast.LENGTH_SHORT).show()
        }
    }

    fun openTemplate(
        template: String,
        query: String,
    ): Boolean {
        val url = SearchUrls.buildWebSearchUrl(template, query) ?: return false
        val target = runtime.searchTargets.withLink(template)
        if (target != null) openTarget(target, query) else openInBrowser(url)
        return true
    }

    fun searchWeb(query: String) {
        if (!openTemplate(LauncherStyle.searchWebEngine, query)) engineFor = query
    }

    fun submitWeb() {
        runtime.searchTargets.find(text)?.let { return openTarget(it.target, it.query) }
        val address = SearchUrls.detectUrl(text)
        if (address != null) openInBrowser(address) else searchWeb(text)
    }

    fun submitAi() {
        openTemplate(aiTemplate, text)
    }

    val searchFromResult by rememberUpdatedState(::searchWeb)
    DisposableEffect(runtime) {
        val search: (String) -> Unit = { searchFromResult(it) }
        runtime.webSearch = search
        onDispose { if (runtime.webSearch === search) runtime.webSearch = null }
    }

    val entries =
        if (mode != null && panelShown) {
            if (pendingConfirmedJob != null && mode == InputModeKind.AGENT) emptyList()
            else rememberModeEntries(mode, text.trim(), runtime, state, linux, context, ::send, ::runTerminal, ::confirmJob, ::clearBar)
        } else {
            emptyList()
        }

    val hint = if (text.isBlank()) null else drawer()?.enterHint()
    val drawerEnter = PromptDispatch.drawerEnter(text, hint, fallback)
    val actionable = PromptDispatch.canSubmit(target, text, drawerEnter, entries.isNotEmpty())
    val webEnter = target == PromptTarget.Drawer && drawerEnter == EnterAction.WEB
    val askEnter = target == PromptTarget.Drawer && drawerEnter == EnterAction.PANEL && hint?.startsWith(PromptDispatch.ASK_MARK) != false

    fun submit() {
        if (!actionable) return
        when (target) {
            PromptTarget.Background -> sendBackground(text)
            InputModeKind.AGENT -> send(text)
            InputModeKind.TERMINAL -> runTerminal(text)
            is InputModeKind -> entries.firstOrNull()?.run?.invoke()
            PromptTarget.Drawer -> {
                if (drawerEnter == EnterAction.WEB) return submitWeb()
                if (drawerEnter == EnterAction.AI) return submitAi()
                val handled = drawer()?.submit(text) == true
                when (PromptDispatch.decideSubmit(text, null, explicitOnly, handled)) {
                    SubmitOutcome.HANDLED_BY_DRAWER -> state.query = ""
                    SubmitOutcome.SEND_TO_AGENT ->
                        when (fallback) {
                            EnterFallback.WEB -> submitWeb()
                            EnterFallback.AI -> submitAi()
                            else -> send(InputModeParser.parseLeadingToken(text).body)
                        }
                    else -> {}
                }
            }
        }
    }

    fun drawerKey(key: String) = drawer()?.key(key) == true

    val look = PromptBarLook.of(drawer())

    var agentsOpen by remember { mutableStateOf(false) }

    fun manageAgents() = if (linux) state.show(SettingsPage.Agents) else offerLinux()

    var sendWhenDone by remember { mutableStateOf(false) }

    fun listen(hold: Boolean) {
        focusManager.clearFocus()
        keyboard?.hide()
        sendWhenDone = hold && !explicitOnly && ((target == PromptTarget.Drawer && fallback == EnterFallback.ASK) || target == InputModeKind.AGENT)
        val typed = text
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        speech.start(hold) { heard ->
            clearConfirmedJob()
            val full = listOf(typed, heard).filter { it.isNotBlank() }.joinToString(" ") { it.trim() }
            if (PromptDispatch.allowVoiceAutoSend(explicitOnly, hold = sendWhenDone, cancelled = false, heard = heard)) send(full) else state.query = full
        }
    }

    // A press that had to ask Android for the mic first can't still be held.
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) listen(hold = false)
        }

    fun talk(hold: Boolean) {
        if (!linux) return offerLinux()
        if (context.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            listen(hold)
        } else {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun tapMic() {
        val talker = agent?.takeIf { linux && runtime.voice.opensFor(it) && (target == PromptTarget.Drawer || target == InputModeKind.AGENT) } ?: return talk(hold = false)
        runtime.voice.prefer(talker)
        runtime.openVoice()
    }

    LaunchedEffect(state.promptRequest) {
        when (state.promptRequest) {
            PromptRequest.Type -> {
                focus.requestFocus()
                keyboard?.show()
            }
            PromptRequest.Send -> send(text)
            PromptRequest.Listen -> tapMic()
            PromptRequest.Release -> {
                focusManager.clearFocus()
                keyboard?.hide()
            }
            null -> {}
        }
        state.promptRequest = null
    }
    val drawerTypes = runtime.widgets.drawerPanel()?.let { runtime.widgets.panelInstance(it) }?.second?.program?.keyboard != false
    LaunchedEffect(panelShown) {
        // Wait for the drawer to settle before focus can raise the keyboard.
        if (panelShown) {
            snapshotFlow { state.drawer.value >= 1f && !state.drawer.isRunning }.first { it }
            if (speech.listening) return@LaunchedEffect
            focus.requestFocus()
            if (drawerTypes) keyboard?.show() else keyboard?.hide()
        } else if (focused) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
    LaunchedEffect(panelShown, mode, text) {
        if (!panelShown || mode != InputModeKind.AGENT || (pendingConfirmedJob != null && text != pendingConfirmedJob?.displayText)) {
            clearConfirmedJob()
        }
    }
    BackHandler(enabled = speech.listening) { speech.cancel() }

    val listening = speech.listening
    val level = remember { Animatable(0f) }
    LaunchedEffect(speech, listening) {
        snapshotFlow { if (listening) speech.level else 0f }.collectLatest { level.animateTo(it) }
    }
    var frame by remember { mutableIntStateOf(0) }
    val gap = with(LocalDensity.current) { HomeGap.roundToPx() }
    val edge = with(LocalDensity.current) { EdgeGap.roundToPx() }
    LaunchedEffect(frame, panelShown, gap, edge) { if (frame > 0 && !panelShown) state.barHeight = frame + gap + edge }
    Column(
        modifier
            .fillMaxWidth()
            // Compose's focus search passes over home's tiles from the bar: the pages span the whole screen, under the bar too.
            .focusProperties { if (!panelShown && !(LauncherStyle.recentApps && recentApps(runtime, 1).isNotEmpty())) up = state.homeEntry }
            .pointerInput(Unit) {
                detectTapGestures {
                    focus.requestFocus()
                    keyboard?.show()
                }
            }.padding(start = EdgeGap, top = HomeGap, end = EdgeGap, bottom = EdgeGap),
    ) {
        speech.error?.takeIf { !listening }?.let {
            Text(
                it,
                Modifier
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints)
                        layout(p.width, 0) { p.placeRelative(0, -p.height) }
                    }.framed(line = FrameLine.None, fill = FrameFill.Background, radius = 0.dp)
                    .clickable { speech.error = null }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                tone = TextTone.Danger,
                size = TextSize.Small,
                verbatim = true,
            )
        }
        if (panelShown && !listening && text.isNotBlank() && PromptDispatch.showsMatches(target)) {
            if (LauncherStyle.style[Style.SEARCH_APPS]) AppTargetRow(runtime) { openTarget(it, text) }
            SearchActions(
                query = text.trim(),
                provider = SearchUrls.nameOf(webTemplate, SearchUrls.ENGINES),
                webEnter = webEnter,
                askEnter = askEnter,
                aiEnter = target == PromptTarget.Drawer && drawerEnter == EnterAction.AI,
                aiProvider = SearchUrls.nameOf(aiTemplate, SearchUrls.AI_ENGINES),
                onWeb = ::submitWeb,
                onAi = if (aiReady) ::submitAi else null,
                onAsk = if (linux && agent != null) ({ send(text) }) else null,
            )
        }
        if (panelShown && mode != null && !listening) {
            androidx.compose.runtime.key(mode, text) {
                PromptModePanel(mode, text, entries, runtime, linux, pendingConfirmedJob) { state.show(SettingsPage.StyleSearch) }
            }
        }
        Box(Modifier.onSizeChanged { frame = it.height }) {
            val dropTarget =
                remember(context, linux, agent) {
                    object : DragAndDropTarget {
                        private fun evaluate(event: DragEvent): Triple<DropSourceKind, List<DropItem>, DropProposal> {
                            val kind = DragEventExtractor.sourceKind(event)
                            val items = DragEventExtractor.extractItems(event, context.contentResolver)
                            val targetSpec =
                                if (kind == DropSourceKind.EXTERNAL_TEXT && items.size == 1) {
                                    DropTargetSpec("search", DropTargetKind.SEARCH)
                                } else {
                                    DropTargetSpec("agent-project", DropTargetKind.AGENT_PROJECT)
                                }
                            return Triple(kind, items, DragDropValidator.propose(kind, items, targetSpec))
                        }

                        override fun onEntered(event: DragAndDropEvent) {
                            dropHover = evaluate(event.toAndroidDragEvent()).third
                        }

                        override fun onMoved(event: DragAndDropEvent) {
                            dropHover = evaluate(event.toAndroidDragEvent()).third
                        }

                        override fun onExited(event: DragAndDropEvent) {
                            dropHover = null
                        }

                        override fun onEnded(event: DragAndDropEvent) {
                            dropHover = null
                        }

                        override fun onDrop(event: DragAndDropEvent): Boolean {
                            dropHover = null
                            val androidEvent = event.toAndroidDragEvent()
                            val (_, items, proposal) = evaluate(androidEvent)
                            if (!proposal.accepted) return false
                            val activity =
                                generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                                    .filterIsInstance<Activity>()
                                    .firstOrNull()
                            val grant = DragEventExtractor.acquireGrant(activity, androidEvent)
                            pendingDrop = Triple(proposal, items, grant)
                            return true
                        }
                    }
                }
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = PromptBarHeight)
                    .dragAndDropTarget(
                        shouldStartDragAndDrop = { !DragEventExtractor.isInternalTileMove(it.toAndroidDragEvent()) },
                        target = dropTarget,
                    )
                    .dropTargetHighlight(dropHover)
                    .then(look.surface(listening || focused))
                    .padding(start = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val label =
                    when (target) {
                        PromptTarget.Drawer ->
                            when (drawerEnter) {
                                EnterAction.WEB -> stringResource(R.string.prompt_web)
                                EnterAction.AI -> stringResource(R.string.prompt_ai)
                                EnterAction.PANEL -> hint?.removePrefix("▸ ")?.removePrefix("⏎ ")
                                EnterAction.NONE -> null
                            } ?: stringResource(R.string.files_search)
                        PromptTarget.Background -> stringResource(R.string.prompt_background)
                        InputModeKind.AGENT -> agent?.bin ?: stringResource(R.string.prompt_agent)
                        is InputModeKind -> stringResource(modeLabelRes(target))
                    }
                val targetInteraction = remember { MutableInteractionSource() }
                Row(
                    Modifier.widthIn(max = 120.dp).heightIn(min = PromptBarHeight)
                        .glassLight(targetInteraction)
                        .clickable(interactionSource = targetInteraction, indication = LocalIndication.current, enabled = !listening) { choosingTarget = true }
                        .padding(start = 4.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                        .framed(line = FrameLine.None, fill = look.tint, radius = UiLook.current.controlCorners)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(UiLook.current.label(label, verbatim = true), Modifier.weight(1f, fill = false), style = look.style(look.accent, TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Symbol(if (choosingTarget) Glyph.ChevronUp else Glyph.ChevronDown, look.muted, Modifier.padding(start = 4.dp))
                }
                val shown = if (listening) speech.text else text
                BasicTextField(
                    value = if (listening) TextFieldValue(shown, TextRange(shown.length)) else state.prompt,
                    onValueChange = {
                        if (!listening) {
                            val (nextMode, nextText) =
                                if (target == PromptTarget.Background) mode to it.text
                                else InputModeParser.detectTypedPrefix(text, it.text, mode)
                            if (nextMode != InputModeKind.AGENT || nextText != pendingConfirmedJob?.displayText) {
                                clearConfirmedJob()
                            }
                            if (nextMode != null) state.targetOverride = nextMode
                            if (nextText == it.text) state.prompt = it else state.query = nextText
                        }
                        speech.error = null
                    },
                    readOnly = listening,
                    maxLines = 5,
                    textStyle = look.style(if (listening) look.accent else look.text, TextSize.Item),
                    cursorBrush = SolidColor(look.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, showKeyboardOnFocus = drawerTypes),
                    keyboardActions = KeyboardActions(onSend = { submit() }),
                    modifier =
                        Modifier
                            .weight(1f)
                            .focusRequester(focus)
                            .onFocusChanged {
                                focused = it.isFocused
                                if (it.isFocused && !panelShown) state.open()
                            }
                            // The soft keyboard would otherwise keep Esc to itself.
                            .onInterceptKeyBeforeSoftKeyboard { e ->
                                if (e.key != Key.Escape || !panelShown) return@onInterceptKeyBeforeSoftKeyboard false
                                if (e.type == KeyEventType.KeyUp) {
                                    clearConfirmedJob()
                                    focusManager.clearFocus()
                                    state.close()
                                }
                                true
                            }
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                val oneLine = '\n' !in text
                                when {
                                    e.key == Key.Backspace && text.isEmpty() && state.targetOverride != null -> {
                                        state.targetOverride = null
                                        clearConfirmedJob()
                                    }
                                    e.key == Key.Enter && !e.isShiftPressed -> submit()
                                    text.isEmpty() && panelShown && (e.key == Key.Tab || e.key == Key.DirectionUp) ->
                                        focusManager.moveFocus(if (e.key == Key.Tab && e.isShiftPressed) FocusDirection.Previous else FocusDirection.Up)
                                    text.isEmpty() && e.key == Key.DirectionRight -> focusManager.moveFocus(FocusDirection.Right)
                                    e.key == Key.Tab -> return@onPreviewKeyEvent drawerKey(if (e.isShiftPressed) "shift-tab" else "tab")
                                    e.key == Key.DirectionUp && oneLine -> return@onPreviewKeyEvent drawerKey("up")
                                    e.key == Key.DirectionDown && oneLine -> return@onPreviewKeyEvent drawerKey("down")
                                    else -> return@onPreviewKeyEvent false
                                }
                                true
                            },
                    decorationBox = { inner ->
                        Box(Modifier.padding(vertical = 12.dp)) {
                            if (shown.isEmpty()) {
                                val placeholder =
                                    when {
                                        listening -> stringResource(R.string.prompt_listening)
                                        target == PromptTarget.Background || mode == InputModeKind.AGENT -> stringResource(R.string.run_prompt_label)
                                        mode == InputModeKind.CALCULATOR -> "12 * 8"
                                        mode == InputModeKind.TERMINAL -> "pwd"
                                        mode != null -> stringResource(R.string.files_search)
                                        explicitOnly -> stringResource(R.string.prompt_hint_explicit)
                                        else -> stringResource(R.string.prompt_apps_web)
                                    }
                                BasicText(UiLook.current.label(placeholder, verbatim = true), style = look.style(look.muted, TextSize.Body), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            inner()
                        }
                    },
                )
                if (pendingAttachments.isNotEmpty()) {
                    Box(
                        Modifier
                            .clickable { clearAttachments(deleteFiles = true) }
                            .padding(horizontal = 6.dp, vertical = 12.dp),
                    ) {
                        BasicText("+${pendingAttachments.size}", style = look.style(look.accent, TextSize.Small))
                    }
                }
                if (text.isNotEmpty() && !listening) {
                    ClearTextButton(look.muted) {
                        state.query = ""
                        clearConfirmedJob()
                    }
                    if (actionable && text.isNotBlank()) {
                        IconButton(
                            if (webEnter) Icons.Search else Icons.Play,
                            label,
                            ::submit,
                            Modifier.size(PromptBarHeight),
                            tint = look.accent,
                        )
                    }
                } else {
                    MicButton(
                        color = look.text,
                        listening = listening,
                        voice = opensVoice && (target == PromptTarget.Drawer || target == InputModeKind.AGENT),
                        onTap = { if (speech.listening) speech.stop() else tapMic() },
                        onHold = { talk(hold = true) },
                        onRelease = { if (speech.listening) speech.stop() },
                        onCancel = {
                            speech.cancel()
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                    )
                }
            }
            val menuGap = with(LocalDensity.current) { 6.dp.roundToPx() }
            val position = remember(menuGap) { AboveAnchor(menuGap) }
            if (choosingTarget) {
                TargetMenu(
                    target, runtime, text, position,
                    onSelect = ::selectTarget,
                    onAgents = { if (agent == null) manageAgents() else agentsOpen = true },
                    onDismiss = { choosingTarget = false },
                )
            }
            if (agentsOpen) {
                AgentsMenu(
                    runtime,
                    onDismiss = { agentsOpen = false },
                    onManage = ::manageAgents,
                    onChosen = { selectTarget(if (target == PromptTarget.Background) target else InputModeKind.AGENT) },
                )
            }
            engineFor?.let { query ->
                Menu(
                    entries = SearchUrls.ENGINES.map { engine ->
                        MenuEntry.Item(
                            engine.name,
                            onClick = {
                                runtime.style.update { it.with(Style.SEARCH_WEB_ENGINE, engine.template) }
                                openTemplate(engine.template, query)
                            },
                            verbatim = true,
                        )
                    },
                    position = position,
                    onDismiss = { engineFor = null },
                )
            }
            if (listening) {
                val accent = look.accent
                Box(
                    Modifier.matchParentSize().drawBehind {
                        val h = 3.dp.toPx()
                        drawRect(accent, Offset(0f, size.height - h), Size(size.width * (0.05f + 0.95f * level.value), h))
                    },
                )
            }
        }
        pendingDrop?.let { (proposal, items, grant) ->
            DropPreviewDialog(
                proposal = proposal,
                onConfirm = {
                    pendingDrop = null
                    when (proposal.action) {
                        dev.omalauncher.system.DropActionKind.FILL_SEARCH -> {
                            grant?.release()
                            val droppedText = (items.firstOrNull() as? DropItem.Text)?.text.orEmpty()
                            if (droppedText.isNotEmpty()) {
                                clearConfirmedJob()
                                state.query = droppedText
                                runtime.drafts.savePromptDraft(droppedText, droppedText.length, droppedText.length)
                                focus.requestFocus()
                            }
                        }
                        dev.omalauncher.system.DropActionKind.ATTACH_TO_AGENT -> {
                            val uris = items.filterIsInstance<DropItem.UriItem>()
                            if (uris.isNotEmpty()) {
                                val title = resources.getString(R.string.drop_importing)
                                scope.launch {
                                    val res = runtime.dragDrop.importUris(uris, context.contentResolver, grant, title)
                                    res.onSuccess { staged ->
                                        pendingAttachments = pendingAttachments + staged
                                        selectTarget(PromptTarget.Background)
                                    }
                                }
                            } else {
                                grant?.release()
                            }
                        }
                        else -> grant?.release()
                    }
                },
                onCancel = {
                    pendingDrop = null
                    grant?.release()
                },
            )
        }
    }
}

@Composable
private fun SearchActions(
    query: String,
    provider: String?,
    webEnter: Boolean,
    askEnter: Boolean,
    aiEnter: Boolean,
    aiProvider: String?,
    onWeb: () -> Unit,
    onAi: (() -> Unit)?,
    onAsk: (() -> Unit)?,
) {
    val radius = UiLook.current.controlCorners
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ActionChip(
            onClick = onWeb,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            line = if (webEnter) FrameLine.Accent else FrameLine.None,
            radius = radius,
        ) {
            Icon(Icons.Search, null, Modifier.size(18.dp), tone = TextTone.Accent)
            Column(Modifier.weight(1f)) {
                Text(provider ?: stringResource(R.string.prompt_web), size = TextSize.Small, tone = TextTone.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
                Text(query, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
            }
            if (webEnter) Text("⏎", tone = TextTone.Accent, size = TextSize.Item)
        }
        if (onAi != null) SideAction(aiProvider ?: stringResource(R.string.prompt_ai), aiEnter, onAi)
        if (onAsk != null) SideAction(stringResource(R.string.prompt_enter_ask).removePrefix("⏎ "), askEnter, onAsk)
    }
}

@Composable
private fun SideAction(
    label: String,
    enter: Boolean,
    onClick: () -> Unit,
) {
    ActionChip(
        onClick = onClick,
        modifier = Modifier.widthIn(max = 110.dp).heightIn(min = 48.dp),
        line = if (enter) FrameLine.Accent else FrameLine.None,
        radius = UiLook.current.controlCorners,
    ) {
        Text(label, Modifier.weight(1f, fill = false), maxLines = 1, size = TextSize.Body, overflow = TextOverflow.Ellipsis)
        if (enter) Text("⏎", tone = TextTone.Accent, size = TextSize.Item)
    }
}

@Composable
private fun TargetMenu(
    target: PromptTarget,
    runtime: Runtime,
    text: String,
    position: PopupPositionProvider,
    onSelect: (PromptTarget) -> Unit,
    onAgents: () -> Unit,
    onDismiss: () -> Unit,
) {
    val entries = mutableListOf<MenuEntry>()
    val agent = runtime.agents.default
    val mode = target as? InputModeKind
    if ((mode == InputModeKind.AGENT || mode == InputModeKind.TERMINAL) && text.isNotBlank()) {
        entries += MenuEntry.Item(stringResource(R.string.prompt_mode_save), { savePromptScenario(runtime, mode, text) })
        entries += MenuEntry.Separator
    }
    entries += MenuEntry.Item(
        stringResource(R.string.files_search),
        { onSelect(PromptTarget.Drawer) },
        current = target == PromptTarget.Drawer,
    )
    entries += MenuEntry.Item(
        stringResource(R.string.prompt_mode_agent),
        { onSelect(InputModeKind.AGENT) },
        glyph = "@",
        sublabel = agent?.name,
        current = target == InputModeKind.AGENT,
    )
    if (agent != null) {
        entries += MenuEntry.Item(stringResource(R.string.prompt_background), { onSelect(PromptTarget.Background) }, sublabel = agent.name, current = target == PromptTarget.Background)
    }
    entries += MenuEntry.Separator
    entries += MenuEntry.Item(
        stringResource(R.string.prompt_mode_terminal),
        { onSelect(InputModeKind.TERMINAL) },
        glyph = InputModeKind.TERMINAL.token.toString(),
        current = target == InputModeKind.TERMINAL,
    )
    if (mode == InputModeKind.SCENARIO || runtime.savedScenarios.list().isNotEmpty()) {
        entries += MenuEntry.Item(
            stringResource(R.string.prompt_mode_scenario),
            { onSelect(InputModeKind.SCENARIO) },
            glyph = InputModeKind.SCENARIO.token.toString(),
            current = mode == InputModeKind.SCENARIO,
        )
    }
    entries += MenuEntry.Separator
    entries += MenuEntry.Item(stringResource(R.string.prompt_manage_agents).trim(), onAgents)
    Menu(entries = entries, onDismiss = onDismiss, position = position, minWidth = 230.dp)
}

private const val HOLD_MILLIS = 250L

@Composable
private fun MicButton(
    color: Color,
    listening: Boolean,
    voice: Boolean,
    onTap: () -> Unit,
    onHold: () -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
) {
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)
    val cancel by rememberUpdatedState(onCancel)
    val label = stringResource(if (listening) R.string.voice_stop else if (voice) R.string.activity_voice else R.string.permissions_mic)
    Box(
        Modifier
            .size(PromptBarHeight)
            .framed(line = FrameLine.None, fill = if (listening) FrameFill.Danger else FrameFill.Clear, radius = 0.dp)
            .semantics {
                contentDescription = label
                role = Role.Button
                onClick {
                    tap()
                    true
                }
            }
            .keyActivated({ tap() }, null, ring = true)
            .pointerInput(Unit) {
                val slop = 64.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val early =
                        withTimeoutOrNull<Boolean>(HOLD_MILLIS) {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                                if (change.isConsumed) return@withTimeoutOrNull false
                                if (!change.pressed) return@withTimeoutOrNull true
                                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull false
                            }
                            @Suppress("UNREACHABLE_CODE")
                            false
                        }
                    when (early) {
                        true -> tap()
                        false -> return@awaitEachGesture
                        null -> {
                            hold()
                            var cancelled = false
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) {
                                    if (!cancelled) release()
                                    break
                                }
                                val p = change.position
                                val outside = p.x < -slop || p.y < -slop || p.x > size.width + slop || p.y > size.height + slop
                                if (outside && !cancelled) {
                                    cancelled = true
                                    cancel()
                                }
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { if (voice && !listening) VoiceIcon(color) else MicIcon(if (listening) TextTone.Background.color() else color) }
}

@Composable
internal fun VoiceIcon(tone: TextTone) = VoiceIcon(tone.color())

@Composable
private fun VoiceIcon(color: Color) {
    if (LauncherStyle.pixelIcons) return Image(rememberPixelPainter("voice"), null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(color))
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 24f
        // x and half-height of each bar, as in art/icons/voice.svg.
        for ((x, h) in listOf(4.5f to 2f, 8.25f to 5f, 12f to 8.5f, 15.75f to 5f, 19.5f to 2f)) {
            drawLine(color, androidx.compose.ui.geometry.Offset(x * u, (12f - h) * u), androidx.compose.ui.geometry.Offset(x * u, (12f + h) * u), 2.4f * u, StrokeCap.Round)
        }
    }
}

@Composable
internal fun MicIcon(tone: TextTone) = MicIcon(tone.color())

@Composable
private fun MicIcon(color: Color) {
    if (LauncherStyle.pixelIcons) return Image(rememberPixelPainter("mic"), null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(color))
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 24f
        val stroke = Stroke(2 * u, cap = StrokeCap.Round)
        drawRoundRect(
            color,
            topLeft = androidx.compose.ui.geometry.Offset(9f * u, 2f * u),
            size = androidx.compose.ui.geometry.Size(6f * u, 12f * u),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f * u),
            style = stroke,
        )
        drawArc(
            color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(5f * u, 7f * u),
            size = androidx.compose.ui.geometry.Size(14f * u, 11f * u),
            style = stroke,
        )
        drawPath(
            Path().apply {
                moveTo(12f * u, 18f * u)
                lineTo(12f * u, 22f * u)
                moveTo(8f * u, 22f * u)
                lineTo(16f * u, 22f * u)
            },
            color,
            style = stroke,
        )
    }
}

@Composable
private fun AgentsMenu(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onManage: () -> Unit,
    onChosen: () -> Unit,
) {
    val store = runtime.agents
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val selected = store.installed.firstOrNull { it.bin == store.default?.bin }
    Menu(
        entries =
            store.installed.map { agent ->
                val picture = runtime.linuxApps.icon(AGENT_ENTRY + agent.bin, LauncherStyle.monochromeIcons)
                MenuEntry.Item(
                    label = agent.name,
                    onClick = {
                        store.choose(agent)
                        onChosen()
                    },
                    sublabel = agent.bin,
                    current = agent == selected,
                    leading = { MenuPicture(picture) },
                    verbatim = true,
                )
            },
        onDismiss = onDismiss,
        position = remember(gap) { AboveAnchor(gap) },
        minWidth = 200.dp,
        markerColumn = true,
        footer = {
            Divider(Modifier.padding(vertical = 4.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDismiss()
                        onManage()
                    }.padding(horizontal = 10.dp, vertical = 10.dp),
            ) { Text(stringResource(R.string.prompt_manage_agents), tone = TextTone.Muted) }
        },
    )
}

private class AboveAnchor(
    private val gap: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ) = IntOffset(
        (if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width).coerceAtMost(windowSize.width - popupContentSize.width).coerceAtLeast(0),
        (anchorBounds.top - popupContentSize.height - gap).coerceAtLeast(0),
    )
}

@Composable
internal fun rememberOpensVoice(
    runtime: Runtime,
    agent: Agent?,
    linux: Boolean,
): Boolean {
    val recognizer by rememberRecognizer()
    return linux && runtime.voice.talksTo(agent) && recognizer
}

private var recognizerFound = false

/** Asking means package manager calls; a recognizer may have been installed or picked meanwhile. */
@Composable
internal fun rememberRecognizer(): State<Boolean> {
    val context = LocalContext.current.applicationContext
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    return produceState(recognizerFound, resumes) {
        value = withContext(Dispatchers.IO) { Speech.available(context) }
        recognizerFound = value
    }
}
