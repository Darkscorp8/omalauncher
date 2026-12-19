package dev.omalauncher.ui.settings

import dev.omalauncher.R
import dev.omalauncher.linux.GuestGroup
import dev.omalauncher.linux.GuestNode
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.GuestProcesses
import dev.omalauncher.linux.GuestRef
import dev.omalauncher.linux.GuestSnapshot
import dev.omalauncher.linux.LeftOverGroup
import dev.omalauncher.linux.OwnedGroup
import dev.omalauncher.linux.ProcFs
import dev.omalauncher.linux.Subsystem
import dev.omalauncher.linux.UnknownOwnerGroup

internal sealed interface GroupLabel {
    data class AgentRun(
        val runId: String,
        val title: String?,
    ) : GroupLabel

    data object Terminal : GroupLabel

    data object Voice : GroupLabel

    data class Widget(
        val name: String?,
    ) : GroupLabel

    data class App(
        val name: String,
    ) : GroupLabel

    data class Launcher(
        val subsystem: Subsystem,
    ) : GroupLabel

    data object LeftOver : GroupLabel

    data object UnknownOwner : GroupLabel
}

internal data class ProcessRow(
    val ref: GuestRef,
    val command: String,
    val runningSeconds: Long?,
    val detached: Boolean,
    val depth: Int,
)

internal data class ProcessGroupRows(
    val label: GroupLabel,
    val source: GuestGroup,
    val rows: List<ProcessRow>,
)

internal data class ProcessReading(
    val snapshot: GuestSnapshot,
    val uptimeTicks: Long?,
    val ticksPerSecond: Long,
)

internal fun readProcesses(processes: GuestProcesses): ProcessReading =
    ProcessReading(processes.snapshot(), ProcFs.uptimeTicks(), ProcFs.clockTicksPerSecond)

internal fun countProcesses(snapshot: GuestSnapshot): Int = snapshot.groups.sumOf { group -> group.roots.sumOf { nodeCount(it) } }

private fun nodeCount(node: GuestNode): Int = 1 + node.children.sumOf { nodeCount(it) }

internal fun forRun(
    runId: String,
    terminalSessionId: String?,
    snapshot: GuestSnapshot,
): List<GuestGroup> =
    snapshot.groups.filter { group ->
        group is OwnedGroup &&
            (group.owner == GuestOwner.Run(runId) || (terminalSessionId != null && group.owner == GuestOwner.Terminal(terminalSessionId)))
    }

internal fun groupLabel(
    group: GuestGroup,
    titleOf: (String) -> String?,
    widgetNameOf: (String) -> String?,
): GroupLabel =
    when (group) {
        is OwnedGroup ->
            when (val owner = group.owner) {
                is GuestOwner.Run -> GroupLabel.AgentRun(owner.runId, titleOf(owner.runId))
                is GuestOwner.Terminal -> GroupLabel.Terminal
                is GuestOwner.Voice -> GroupLabel.Voice
                is GuestOwner.WidgetStream -> GroupLabel.Widget(widgetNameOf(owner.widgetId))
                is GuestOwner.WidgetAction -> GroupLabel.Widget(owner.widgetId?.let(widgetNameOf))
                is GuestOwner.AppWindow -> GroupLabel.App(owner.app)
                is GuestOwner.System -> GroupLabel.Launcher(owner.subsystem)
            }
        is UnknownOwnerGroup -> GroupLabel.UnknownOwner
        is LeftOverGroup -> GroupLabel.LeftOver
    }

internal fun processRows(
    group: GuestGroup,
    uptimeTicks: Long?,
    ticksPerSecond: Long,
): List<ProcessRow> {
    val rows = ArrayList<ProcessRow>()
    fun add(
        node: GuestNode,
        depth: Int,
    ) {
        val process = node.process
        val running = uptimeTicks?.let { (it - process.startTimeTicks).coerceAtLeast(0L) / ticksPerSecond }
        rows += ProcessRow(process.ref, process.command, running, node.detached, depth)
        for (child in node.children) add(child, depth + 1)
    }
    for (root in group.roots) add(root, depth = 0)
    return rows
}

internal fun processGroups(
    reading: ProcessReading,
    groups: List<GuestGroup>,
    titleOf: (String) -> String?,
    widgetNameOf: (String) -> String?,
): List<ProcessGroupRows> =
    groups.map { group ->
        ProcessGroupRows(
            label = groupLabel(group, titleOf, widgetNameOf),
            source = group,
            rows = processRows(group, reading.uptimeTicks, reading.ticksPerSecond),
        )
    }

internal fun Subsystem.labelRes(): Int =
    when (this) {
        Subsystem.SETUP -> R.string.processes_subsystem_setup
        Subsystem.COMPUTER_LINK -> R.string.processes_subsystem_computer_link
        Subsystem.DEVICE_SYNC -> R.string.processes_subsystem_device_sync
        Subsystem.PACKAGES -> R.string.processes_subsystem_packages
        Subsystem.DIAGNOSTICS -> R.string.processes_subsystem_diagnostics
        Subsystem.BACKUP -> R.string.processes_subsystem_backup
        Subsystem.AUDIO -> R.string.processes_subsystem_audio
        Subsystem.SESSION_BUS -> R.string.processes_subsystem_session_bus
        Subsystem.UPDATES -> R.string.processes_subsystem_updates
        Subsystem.AGENT_INSTALL -> R.string.processes_subsystem_agent_install
        Subsystem.GPU -> R.string.processes_subsystem_gpu
        Subsystem.FONTS -> R.string.processes_subsystem_fonts
        Subsystem.THEME -> R.string.processes_subsystem_theme
        Subsystem.TERMINAL_LOOK -> R.string.processes_subsystem_terminal_look
    }
