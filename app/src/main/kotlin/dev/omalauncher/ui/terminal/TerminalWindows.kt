package dev.omalauncher.ui.terminal

import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.GuestPriorityController
import dev.omalauncher.linux.Proot
import dev.omalauncher.terminal.TerminalBackend
import dev.omalauncher.terminal.TerminalHandoff
import dev.omalauncher.terminal.TerminalHost
import dev.omalauncher.terminal.TerminalSession
import dev.omalauncher.terminal.TransferTicket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
    ) -> TerminalSession,
    private val faces: FacesByFamily<TerminalFaces>,
    private val guestPriority: GuestPriorityController? = null,
    private val handoff: TerminalHandoff? = null,
    private val post: (() -> Unit) -> Unit = mainThreadPost(),
) {
    class Window internal constructor(
        val id: String,
        val command: String?,
        val name: String,
        val agent: Agent?,
        val ownSize: Double?,
        val handoffId: String? = null,
    ) {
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

    private val open = LinkedHashMap<String, Window>()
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
    ): Window {
        val id = "$process-${next++}"
        val record = handoff?.register(TerminalBackend.BUILT_IN, name, ownSize, TerminalHost.Window(id, displayId = 0))
        return Window(id, command, name, agent, ownSize, record?.id).also {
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
            { guestPriority?.noteTerminalInput("term-win:${window.id}") },
        ).also { window.session = it }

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
        if (hid != null && handoff != null && !handoff.shouldCloseOnHostDestroy(hid, TerminalHost.Window(window.id, displayId), generation)) {
            return false
        }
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

    fun rollbackDisplayMove(ticket: TransferTicket) {
        handoff?.rollbackTransfer(ticket)
    }

    private fun end(
        window: Window,
        exitCode: Int,
    ) {
        if (window.ended) return
        window.ended = true
        open.remove(window.id)
        publishOpen()
        window.handoffId?.let { handoff?.markExited(it) }
        gone(window, exitCode.takeUnless { window.closedByUser })
        window.session?.close()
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
                startSession = { owner, command, cols, rows, cellWidth, cellHeight, onExit, onInput ->
                    TerminalSession.guest(proot, owner, command, cols, rows, cellWidth, cellHeight, onExit = onExit, onInput = onInput)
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
