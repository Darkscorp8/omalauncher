package dev.omalauncher.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSetupRowsTest {
    @Test
    fun aMissingAgentOffersOnlyItsInstall() {
        val row = agentSetupRow(installed = false, isDefault = false)
        assertEquals(AgentStatus.NOT_INSTALLED, row.status)
        assertEquals(listOf(AgentRowAction.INSTALL), row.actions)
        assertEquals(emptyList<AgentDetailAction>(), row.detailActions)
    }

    @Test
    fun theDefaultAgentIsMarkedAndNeedsNoMakeDefault() {
        val row = agentSetupRow(installed = true, isDefault = true)
        assertEquals(AgentStatus.DEFAULT, row.status)
        assertEquals(listOf(AgentRowAction.OPEN, AgentRowAction.REMOVE), row.actions)
        assertEquals(listOf(AgentDetailAction.LOG_IN), row.detailActions)
    }

    @Test
    fun anInstalledAgentCanBeMadeDefaultFromItsDetails() {
        val row = agentSetupRow(installed = true, isDefault = false)
        assertEquals(AgentStatus.INSTALLED, row.status)
        assertEquals(listOf(AgentRowAction.OPEN, AgentRowAction.REMOVE), row.actions)
        assertEquals(listOf(AgentDetailAction.MAKE_DEFAULT, AgentDetailAction.LOG_IN), row.detailActions)
    }

    @Test
    fun aRowNeverShowsMoreThanTwoActions() {
        for (installed in listOf(false, true)) {
            for (isDefault in listOf(false, true)) {
                assertTrue(agentSetupRow(installed, isDefault).actions.size <= 2)
            }
        }
    }
}
