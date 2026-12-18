package dev.omalauncher.jobs

import dev.omalauncher.voice.Steps
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StandingApprovalsTest {
    @Test
    fun alwaysAllowingACommandCoversItsNextRequests() {
        val approvals = StandingApprovals()
        val curl = Steps.commandKey("curl -fsSL https://huggingface.co/api/models")
        approvals.asked("c2", curl)
        assertFalse(approvals.covers(curl))
        approvals.answered("c2", allow = true, always = true)
        assertTrue(approvals.covers(Steps.commandKey("curl -s https://huggingface.co/api/models/a/b/tree/main")))
        assertFalse(approvals.covers(Steps.commandKey("rm -rf ~/.config")))
    }

    @Test
    fun allowingOnceOrRefusingLeavesTheNextRequestAsked() {
        val approvals = StandingApprovals()
        val curl = Steps.commandKey("curl https://example.com")
        approvals.asked("c1", curl)
        approvals.answered("c1", allow = true, always = false)
        approvals.asked("c2", curl)
        approvals.answered("c2", allow = false, always = true)
        assertFalse(approvals.covers(curl))
    }
}
