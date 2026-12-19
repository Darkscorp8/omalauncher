package dev.omalauncher.ui.settings

import dev.omalauncher.linux.GuestNode
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.GuestProcess
import dev.omalauncher.linux.GuestRef
import dev.omalauncher.linux.GuestSnapshot
import dev.omalauncher.linux.LeftOverGroup
import dev.omalauncher.linux.OwnedGroup
import dev.omalauncher.linux.Subsystem
import dev.omalauncher.linux.UnknownOwnerGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProcessRowsTest {
    private fun process(
        pid: Int,
        startTimeTicks: Long = 0L,
    ) = GuestProcess(
        pid = pid,
        ppid = 1,
        tracerPid = 10,
        command = "cmd $pid",
        state = "S",
        startTimeTicks = startTimeTicks,
        cpuTicks = 0L,
        rssKb = null,
    )

    private fun node(
        pid: Int,
        children: List<GuestNode> = emptyList(),
        detached: Boolean = false,
    ) = GuestNode(process(pid), detached, children)

    private fun owned(
        owner: GuestOwner,
        proot: Int,
        vararg roots: GuestNode,
    ) = OwnedGroup(owner, GuestRef(proot, 0L), roots.toList())

    private val snapshot =
        GuestSnapshot(
            listOf(
                owned(GuestOwner.Run("r1"), 10, node(101, listOf(node(102)))),
                owned(GuestOwner.Terminal("t1"), 11, node(111)),
                owned(GuestOwner.Run("r2"), 12, node(121)),
                owned(GuestOwner.System(Subsystem.SETUP), 13, node(131)),
                UnknownOwnerGroup(GuestRef(14, 0L), listOf(node(141))),
                LeftOverGroup(listOf(node(151), node(152))),
            ),
        )

    @Test
    fun forRunPicksTheRunsGroupAndItsTerminalWindowOnly() {
        assertEquals(listOf(10, 11), forRun("r1", "t1", snapshot).map { (it as OwnedGroup).proot.pid })
        assertEquals(listOf(10), forRun("r1", null, snapshot).map { (it as OwnedGroup).proot.pid })
        assertEquals(listOf(12), forRun("r2", "other", snapshot).map { (it as OwnedGroup).proot.pid })
    }

    @Test
    fun countIncludesChildrenLeftOverAndUnknownOwner() {
        assertEquals(8, countProcesses(snapshot))
        assertEquals(0, countProcesses(GuestSnapshot(emptyList())))
        assertEquals(1, countProcesses(GuestSnapshot(listOf(UnknownOwnerGroup(GuestRef(7, 0L), listOf(node(71)))))))
    }

    @Test
    fun everyOwnerTypeHasAGroupLabelKind() {
        val titles = mapOf("r1" to "fix the build")
        val widgets = mapOf("w1" to "weather")
        fun label(owner: GuestOwner) = groupLabel(owned(owner, 1, node(2)), titles::get, widgets::get)
        assertEquals(GroupLabel.AgentRun("r1", "fix the build"), label(GuestOwner.Run("r1")))
        assertEquals(GroupLabel.AgentRun("r9", null), label(GuestOwner.Run("r9")))
        assertEquals(GroupLabel.Terminal, label(GuestOwner.Terminal("t1")))
        assertEquals(GroupLabel.Voice, label(GuestOwner.Voice("v1")))
        assertEquals(GroupLabel.Widget("weather"), label(GuestOwner.WidgetStream("w1")))
        assertEquals(GroupLabel.Widget(null), label(GuestOwner.WidgetStream("gone")))
        assertEquals(GroupLabel.Widget("weather"), label(GuestOwner.WidgetAction("w1")))
        assertEquals(GroupLabel.Widget(null), label(GuestOwner.WidgetAction(null)))
        assertEquals(GroupLabel.App("foot"), label(GuestOwner.AppWindow("foot")))
        assertEquals(GroupLabel.Launcher(Subsystem.FONTS), label(GuestOwner.System(Subsystem.FONTS)))
        assertEquals(GroupLabel.UnknownOwner, groupLabel(UnknownOwnerGroup(GuestRef(1, 0L), listOf(node(2))), titles::get, widgets::get))
        assertEquals(GroupLabel.LeftOver, groupLabel(LeftOverGroup(listOf(node(2))), titles::get, widgets::get))
    }

    @Test
    fun runningTimeComesFromTheStartTickAndTheTickRate() {
        val group = owned(GuestOwner.Terminal("t1"), 11, GuestNode(process(5, startTimeTicks = 100L), detached = false, children = emptyList()))
        assertEquals(10L, processRows(group, uptimeTicks = 1100L, ticksPerSecond = 100L).single().runningSeconds)
        assertEquals(2L, processRows(group, uptimeTicks = 500L, ticksPerSecond = 200L).single().runningSeconds)
        assertNull(processRows(group, uptimeTicks = null, ticksPerSecond = 100L).single().runningSeconds)
    }

    @Test
    fun childrenAreIndentedAndADetachedRootIsMarked() {
        val group = owned(GuestOwner.Run("r1"), 10, GuestNode(process(1), detached = true, children = listOf(node(2, listOf(node(3))))))
        val rows = processRows(group, uptimeTicks = null, ticksPerSecond = 100L)
        assertEquals(listOf(1, 2, 3), rows.map { it.ref.pid })
        assertEquals(listOf(0, 1, 2), rows.map { it.depth })
        assertEquals(listOf(true, false, false), rows.map { it.detached })
    }

    @Test
    fun everySubsystemHasALabel() {
        for (subsystem in Subsystem.entries) assertNotNull(subsystem.name, subsystem.labelRes())
        assertEquals(Subsystem.entries.size, Subsystem.entries.map { it.labelRes() }.toSet().size)
    }
}
