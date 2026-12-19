package dev.omalauncher.ui.terminal

import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import dev.omalauncher.linux.Agent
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
import kotlinx.coroutines.launch

/** Android may make an activity again while it's in Recents: a window outlives that. */
@MainThread
class TerminalWindows(
    private val proot: Proot,
    private val scope: CoroutineScope,
    private val fontFiles: FontFilesCache,
    private val guestPriority: GuestPriorityController? = null,
    private val handoff: TerminalHandoff? = null,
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

        var ended = false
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

    private val open = HashMap<String, Window>()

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
        TerminalSession
            .guest(
                proot,
                window.command,
                cols,
                rows,
                cellWidth,
                cellHeight,
                onExit = { code ->
                    guestPriority?.clearTerminalInput("term-win:${window.id}")
                    main.post { end(window, code) }
                },
                onInput = { guestPriority?.noteTerminalInput("term-win:${window.id}") },
            ).also { window.session = it }

    private val main = Handler(Looper.getMainLooper())

    /** Hangs its terminal up, as closing foot's window does. */
    fun close(window: Window) {
        open.remove(window.id)
        guestPriority?.clearTerminalInput("term-win:${window.id}")
        window.handoffId?.let { handoff?.close(it) }
        gone(window, null)
        window.session?.close()
    }

    fun kill(window: Window) {
        window.session?.kill()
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
        window.handoffId?.let { handoff?.markExited(it) }
        gone(window, exitCode)
        window.onEnd?.invoke() ?: window.session?.close()
    }

    private fun gone(
        window: Window,
        exitCode: Int?,
    ) {
        val notify = window.onGone ?: return
        window.onGone = null
        notify(exitCode)
    }

    private val faces = FacesByFamily(scope, Dispatchers.IO, ::loadFaces)

    suspend fun faces(family: String): TerminalFaces = faces.get(family)

    @WorkerThread
    private fun loadFaces(family: String): FacesByFamily.Loaded<TerminalFaces> {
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

    companion object {
        /** `omarchy://terminal/<id>`; foot windows' is "window". */
        const val HOST = "terminal"

        private const val FONT_REFRESH_DELAY_MS = 5_000L
    }
}
