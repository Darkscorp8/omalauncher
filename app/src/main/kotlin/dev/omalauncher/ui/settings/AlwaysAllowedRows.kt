package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.AlwaysGrant
import dev.omalauncher.voice.Steps

internal sealed interface AlwaysKeyMeaning {
    data class Commands(val programs: List<String>) : AlwaysKeyMeaning

    data class ExactCommand(val command: String) : AlwaysKeyMeaning

    data class Tool(val name: String) : AlwaysKeyMeaning

    data class ActionKind(val kind: String) : AlwaysKeyMeaning

    data object FileChanges : AlwaysKeyMeaning

    data class Stored(val key: String) : AlwaysKeyMeaning
}

private const val BASH_PREFIX = Steps.ANY_ARGUMENTS
private const val ACP_PREFIX = "acp:"
private const val CODEX_FILE_CHANGE = "codex:fileChange"
private val TOOL_NAME = Regex("[A-Za-z][A-Za-z0-9_]*")

internal fun alwaysKeyMeaning(key: String): AlwaysKeyMeaning {
    val programs = key.removePrefix(BASH_PREFIX).split(' ').filter { it.isNotEmpty() }
    return when {
        key.startsWith(BASH_PREFIX) && programs.isNotEmpty() -> AlwaysKeyMeaning.Commands(programs)
        key.startsWith(Steps.EXACT_COMMAND) && key.length > Steps.EXACT_COMMAND.length -> AlwaysKeyMeaning.ExactCommand(key.removePrefix(Steps.EXACT_COMMAND))
        key.startsWith(ACP_PREFIX) && key.length > ACP_PREFIX.length -> AlwaysKeyMeaning.ActionKind(key.removePrefix(ACP_PREFIX))
        key == CODEX_FILE_CHANGE -> AlwaysKeyMeaning.FileChanges
        TOOL_NAME.matches(key) -> AlwaysKeyMeaning.Tool(key)
        else -> AlwaysKeyMeaning.Stored(key)
    }
}

internal data class AlwaysScope(
    val agent: String,
    val project: String,
    val keys: List<String>,
)

internal fun alwaysScopes(grants: List<AlwaysGrant>): List<AlwaysScope> =
    grants
        .groupBy { it.agent to it.project }
        .map { (scope, items) -> AlwaysScope(scope.first, scope.second, items.map { it.key }.sorted()) }
        .sortedWith(compareBy({ it.agent }, { it.project }))
