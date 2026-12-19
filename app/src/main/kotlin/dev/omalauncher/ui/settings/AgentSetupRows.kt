package dev.omalauncher.ui.settings

internal enum class AgentStatus { DEFAULT, INSTALLED, NOT_INSTALLED }

internal enum class AgentRowAction { OPEN, REMOVE, INSTALL }

internal enum class AgentDetailAction { MAKE_DEFAULT, LOG_IN }

internal data class AgentSetupRow(
    val status: AgentStatus,
    val actions: List<AgentRowAction>,
    val detailActions: List<AgentDetailAction>,
)

internal fun agentSetupRow(
    installed: Boolean,
    isDefault: Boolean,
): AgentSetupRow =
    when {
        !installed -> AgentSetupRow(AgentStatus.NOT_INSTALLED, listOf(AgentRowAction.INSTALL), emptyList())
        isDefault -> AgentSetupRow(AgentStatus.DEFAULT, listOf(AgentRowAction.OPEN, AgentRowAction.REMOVE), listOf(AgentDetailAction.LOG_IN))
        else ->
            AgentSetupRow(
                AgentStatus.INSTALLED,
                listOf(AgentRowAction.OPEN, AgentRowAction.REMOVE),
                listOf(AgentDetailAction.MAKE_DEFAULT, AgentDetailAction.LOG_IN),
            )
    }
