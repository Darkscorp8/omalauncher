package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Test

class LinuxRequestsTest {
    @Test
    fun readyRunsTheWaitingRequestsInTheirOrder() {
        val requests = LinuxRequests()
        val ran = ArrayList<String>()
        requests.add(LinuxRequests.Request({ ran += "terminal" }, { ran += "dropped" }))
        requests.add(LinuxRequests.Request({ ran += "agent" }, { ran += "dropped" }))
        assertEquals(2, requests.size)
        requests.ready()
        assertEquals(listOf("terminal", "agent"), ran)
        assertEquals(0, requests.size)
    }

    @Test
    fun dropDiscardsEveryWaitingRequestAndNeverRunsIt() {
        val requests = LinuxRequests()
        val ran = ArrayList<String>()
        requests.add(LinuxRequests.Request({ ran += "run" }, { ran += "dropped" }))
        requests.add(LinuxRequests.Request({ ran += "run" }, { ran += "dropped" }))
        requests.drop()
        requests.ready()
        assertEquals(listOf("dropped", "dropped"), ran)
        assertEquals(0, requests.size)
    }

    @Test
    fun aRequestAddedAfterReadyWaitsForTheNextStart() {
        val requests = LinuxRequests()
        val ran = ArrayList<String>()
        requests.ready()
        requests.add(LinuxRequests.Request({ ran += "late" }, { ran += "dropped" }))
        assertEquals(emptyList<String>(), ran)
        requests.ready()
        assertEquals(listOf("late"), ran)
    }
}
