package dev.omalauncher.ui.terminal

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.R
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.GuestPriorityController
import dev.omalauncher.linux.Proot
import dev.omalauncher.system.NotifyBubble
import dev.omalauncher.terminal.TerminalBackend
import dev.omalauncher.terminal.TerminalHandoff
import dev.omalauncher.terminal.TerminalHost
import dev.omalauncher.terminal.TerminalSession
import dev.omalauncher.terminal.TerminalStatus
import dev.omalauncher.terminal.TransferTicket
import dev.omalauncher.terminal.VtEvent
import dev.omalauncher.terminal.WhenDone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

fun terminalEndedText(
    context: Context,
    exitCode: Int,
): String =
    if (exitCode == 0) context.getString(R.string.home_terminal_ended) else context.getString(R.string.home_terminal_ended_code, exitCode)

/** Android may make an activity again while it's in Recents: a window outlives that. */
@MainThread
class TerminalWindows internal constructor(
    private val startSession: (
        owner: GuestOwner,
        command: String?,
        cols: Int,
        rows: Int,
        cellWidth: Int,
        cellHeight: Int,
        onExit: (Int) -> Unit,
        onInput: () -> Unit,
        onSignal: (VtEvent) -> Unit,
    ) -> TerminalSession,
    private val faces: FacesByFamily<TerminalFaces>,
    private val guestPriority: GuestPriorityController? = null,
    private val handoff: TerminalHandoff? = null,
    private val post: (() -> Unit) -> Unit = mainThreadPost(),
) {
    class Window internal constructor(
        val id: String,
        command: String?,
        val name: String,
        val agent: Agent?,
        val ownSize: Double?,
        whenDone: WhenDone,
        val handoffId: String? = null,
    ) {
        var command: String? = command
            internal set

        var whenDone: WhenDone = whenDone
            internal set

        var status by mutableStateOf<TerminalStatus>(TerminalStatus.Working)
            internal set

        var kept by mutableStateOf(false)
            internal set

        var seen = false
            internal set

        var minimized by mutableStateOf(false)
            internal set

        var bubble: NotifyBubble? = null
            internal set

        internal var looked = false

        val signalsWaiting: Boolean get() = agent != null && whenDone != WhenDone.CLOSE

        var session: TerminalSession? = null
            internal set

        var ended by mutableStateOf(false)
            internal set

        var runId: String? = null
            internal set

        var closedByUser = false
            internal set

        var onEnd: (() -> Unit)? = null

        var onGone: ((exitCode: Int?) -> Unit)? = null

        var displayId: Int = 0
            internal set

        var hostGeneration: Long = 1L
            internal set

        var originTileId: String? = null
            internal set

        var pendingExpandAttemptId: Long? = null
            internal set
    }

    data class Snapshot(
        val window: Window,
        val status: TerminalStatus,
        val seen: Boolean,
        val minimized: Boolean = false,
        val bubble: NotifyBubble? = null,
    )

    private val open = LinkedHashMap<String, Window>()
    private val openStates = MutableStateFlow<List<Snapshot>>(emptyList())

    val states: StateFlow<List<Snapshot>> = openStates.asStateFlow()
    private val openWindows = MutableStateFlow<List<Window>>(emptyList())

    val windows: StateFlow<List<Window>> = openWindows.asStateFlow()

    /** Ids are per process, as WindowManager's handles: a Recents card from before a restart finds no window. */
    private val process = System.currentTimeMillis().toString(36)
    private var next = 0

    fun add(
        command: String?,
        name: String,
        agent: Agent?,
        ownSize: Double?,
        whenDone: WhenDone = if (command == null) WhenDone.CLOSE else WhenDone.KEEP_FAILED,
        runId: String? = null,
    ): Window {
        val id = "$process-${next++}"
        val record = handoff?.register(TerminalBackend.BUILT_IN, name, ownSize, TerminalHost.Window(id, displayId = 0))
        return Window(id, command, name, agent, ownSize, whenDone, record?.id).also {
            it.runId = runId
            if (record != null) it.hostGeneration = record.generation
            open[it.id] = it
            publishOpen()
        }
    }

    operator fun get(id: String?): Window? = open[id]

    fun byHandoffId(handoffId: String): Window? = open.values.firstOrNull { it.handoffId == handoffId }

    fun start(
        window: Window,
        cols: Int,
        rows: Int,
        cellWidth: Int,
        cellHeight: Int,
    ): TerminalSession =
        startSession(
            GuestOwner.Terminal(window.id),
            window.command,
            cols,
            rows,
            cellWidth,
            cellHeight,
            { code ->
                guestPriority?.clearTerminalInput("term-win:${window.id}")
                post { end(window, code) }
            },
            {
                guestPriority?.noteTerminalInput("term-win:${window.id}")
                if (window.status is TerminalStatus.Waiting) post { answered(window) }
            },
            { event -> post { signalled(window, event) } },
        ).also { window.session = it }

    fun look(
        window: Window,
        looking: Boolean,
    ) {
        window.looked = looking
        if (!looking || window.seen) return
        window.seen = true
        publishOpen()
    }

    private fun signalled(
        window: Window,
        event: VtEvent,
    ) {
        if (!window.signalsWaiting || window.ended) return
        when (event) {
            VtEvent.Bell -> if (window.status !is TerminalStatus.Waiting) change(window, TerminalStatus.Waiting(null))
            is VtEvent.Notify -> change(window, TerminalStatus.Waiting(event.body.ifBlank { event.title }.ifBlank { null }))
            is VtEvent.Copy -> Unit
        }
    }

    private fun answered(window: Window) {
        if (window.status is TerminalStatus.Waiting) change(window, TerminalStatus.Working)
    }

    private fun change(
        window: Window,
        status: TerminalStatus,
    ) {
        if (window.status == status) return
        window.status = status
        window.seen = window.looked
        publishOpen()
    }

    fun restart(
        window: Window,
        command: String?,
        whenDone: WhenDone,
    ) {
        if (!window.ended || open[window.id] !== window) return
        window.session?.close()
        window.session = null
        window.command = command
        window.whenDone = whenDone
        window.ended = false
        window.kept = false
        window.handoffId?.let { handoff?.revive(it) }
        change(window, TerminalStatus.Working)
    }

    /** Hangs its terminal up, as closing foot's window does. */
    fun close(window: Window) {
        if (open.remove(window.id) != null) publishOpen()
        guestPriority?.clearTerminalInput("term-win:${window.id}")
        window.handoffId?.let { handoff?.close(it) }
        val session = window.session
        if (session == null) {
            gone(window, null)
            return
        }
        if (!window.ended) window.closedByUser = true
        session.close()
    }

    fun closeIfHostMatches(
        window: Window,
        displayId: Int,
        generation: Long,
    ): Boolean {
        val hid = window.handoffId
        val hosted =
            when {
                window.ended -> window.hostGeneration == generation
                hid == null || handoff == null -> true
                else -> handoff.shouldCloseOnHostDestroy(hid, TerminalHost.Window(window.id, displayId), generation)
            }
        if (!hosted) return false
        close(window)
        return true
    }

    fun beginDisplayMove(
        window: Window,
        targetDisplayId: Int,
        isDestinationAvailable: (Int) -> Boolean,
    ): TransferTicket? {
        val hid = window.handoffId ?: return null
        val store = handoff ?: return null
        return store.beginTransfer(hid, TerminalHost.Window(window.id, targetDisplayId)) { host ->
            host is TerminalHost.Window && isDestinationAvailable(host.displayId)
        }
    }

    fun beginTileTransfer(
        window: Window,
        tileId: String,
    ): TransferTicket? {
        val hid = window.handoffId ?: return null
        val store = handoff ?: return null
        return store.beginTransfer(hid, TerminalHost.Tile(tileId))
    }

    fun commitTileTransfer(
        window: Window,
        ticket: TransferTicket,
    ): Boolean {
        val updated = handoff?.commitTransfer(ticket) ?: return false
        val dest = ticket.toHost as? TerminalHost.Tile ?: return false
        window.originTileId = dest.tileId
        window.hostGeneration = updated.generation
        return true
    }

    fun commitDisplayMove(
        window: Window,
        ticket: TransferTicket,
    ): Boolean {
        val updated = handoff?.commitTransfer(ticket) ?: return false
        val dest = ticket.toHost as? TerminalHost.Window ?: return false
        window.displayId = dest.displayId
        window.hostGeneration = updated.generation
        return true
    }

    fun minimize(
        window: Window,
        bubble: NotifyBubble,
    ): Boolean {
        val store = handoff ?: return false
        val ticket = window.handoffId?.let { store.beginTransfer(it, TerminalHost.Bubble(window.id)) } ?: return false
        window.hostGeneration = store.commitTransfer(ticket)?.generation ?: return false
        window.minimized = true
        window.bubble = bubble
        publishOpen()
        return true
    }

    fun bubbleGone(window: Window) {
        if (window.bubble == null) return
        window.bubble = null
        publishOpen()
    }

    fun restore(window: Window): Boolean {
        if (window.ended) {
            window.hostGeneration++
        } else {
            val ticket = beginDisplayMove(window, targetDisplayId = 0) { true } ?: return false
            if (!commitDisplayMove(window, ticket)) return false
        }
        window.minimized = false
        window.bubble = null
        publishOpen()
        return true
    }

    fun rollbackDisplayMove(ticket: TransferTicket) {
        handoff?.rollbackTransfer(ticket)
    }

    private fun end(
        window: Window,
        exitCode: Int,
    ) {
        if (window.ended) return
        window.ended = true
        window.kept = !window.closedByUser && window.whenDone.keeps(exitCode)
        if (window.kept) {
            change(window, TerminalStatus.Ended(exitCode))
        } else {
            open.remove(window.id)
            publishOpen()
        }
        window.handoffId?.let { handoff?.markExited(it) }
        gone(window, exitCode.takeUnless { window.closedByUser })
        if (!window.kept) window.session?.close()
        window.onEnd?.invoke()
    }

    private fun gone(
        window: Window,
        exitCode: Int?,
    ) {
        val notify = window.onGone ?: return
        window.onGone = null
        notify(exitCode)
    }

    private fun publishOpen() {
        openWindows.value = open.values.toList()
        openStates.value = open.values.map { Snapshot(it, it.status, it.seen, it.minimized, it.bubble) }
    }

    suspend fun faces(family: String): TerminalFaces = faces.get(family)

    companion object {
        /** `omarchy://terminal/<id>`; foot windows' is "window". */
        const val HOST = "terminal"

        private const val FONT_REFRESH_DELAY_MS = 5_000L

        fun forProot(
            proot: Proot,
            scope: CoroutineScope,
            fontFiles: FontFilesCache,
            guestPriority: GuestPriorityController?,
            handoff: TerminalHandoff?,
        ): TerminalWindows =
            TerminalWindows(
                startSession = { owner, command, cols, rows, cellWidth, cellHeight, onExit, onInput, onSignal ->
                    TerminalSession.guest(proot, owner, command, cols, rows, cellWidth, cellHeight, onExit = onExit, onInput = onInput, onSignal = onSignal)
                },
                faces = FacesByFamily(scope, Dispatchers.IO) { family -> loadFaces(proot, fontFiles, scope, family) },
                guestPriority = guestPriority,
                handoff = handoff,
            )

        @WorkerThread
        private fun loadFaces(
            proot: Proot,
            fontFiles: FontFilesCache,
            scope: CoroutineScope,
            family: String,
        ): FacesByFamily.Loaded<TerminalFaces> {
            val stamp = TerminalFaces.stamp(proot)
            val cached = fontFiles.read(family, stamp)?.takeIf { files -> files.all { it.isEmpty() || proot.hostFile(it).isFile } }
            if (cached != null) {
                val faces = TerminalFaces.build(proot, family, cached)
                if (faces !== TerminalFaces.Fallback) {
                    scope.launch(Dispatchers.IO) {
                        delay(FONT_REFRESH_DELAY_MS)
                        val files = TerminalFaces.ask(proot, family) ?: return@launch
                        val after = TerminalFaces.stamp(proot)
                        if (files != cached || after != stamp) fontFiles.write(family, after, files)
                    }
                    return FacesByFamily.Loaded(faces, answered = true)
                }
            }
            val files = TerminalFaces.ask(proot, family) ?: return FacesByFamily.Loaded(TerminalFaces.Fallback, answered = false)
            val faces = TerminalFaces.build(proot, family, files)
            if (faces !== TerminalFaces.Fallback) fontFiles.write(family, TerminalFaces.stamp(proot), files)
            return FacesByFamily.Loaded(faces, answered = true)
        }
    }
}

private fun mainThreadPost(): (() -> Unit) -> Unit {
    val handler = Handler(Looper.getMainLooper())
    return { action -> handler.post { action() } }
}
