package dev.omalauncher.ui.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.Agent
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.kit.Segmented

enum class AgentsSection(
    @StringRes val label: Int,
) {
    NOW(R.string.agents_section_now),
    HISTORY(R.string.agents_section_history),
    TASKS(R.string.agents_section_tasks),
    SETUP(R.string.agents_section_setup),
}

internal fun initialAgentsSection(
    requested: String?,
    hasAgents: Boolean,
): AgentsSection =
    AgentsSection.entries.firstOrNull { it.name == requested }
        ?: if (hasAgents) AgentsSection.NOW else AgentsSection.SETUP

@Composable
fun AgentsScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onOpen: (Agent) -> Unit,
    initial: AgentsSection = AgentsSection.NOW,
) {
    var section by remember(initial) { mutableStateOf(initial) }
    OverlayPanel(stringResource(R.string.agents_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        Segmented(
            options = AgentsSection.entries.map { stringResource(it.label) },
            selected = section.ordinal,
            onSelect = { section = AgentsSection.entries[it] },
        )
        when (section) {
            AgentsSection.NOW -> AgentNowList(runtime)
            AgentsSection.HISTORY -> AgentHistoryList(runtime)
            AgentsSection.TASKS -> AgentTasksList(runtime)
            AgentsSection.SETUP -> AgentSetupList(runtime, onOpen)
        }
    }
}
