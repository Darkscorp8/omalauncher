package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.AlwaysAllowStore
import dev.omalauncher.jobs.AlwaysGrant
import dev.omalauncher.voice.Steps
import org.junit.Assert.assertEquals
import org.junit.Test

class AlwaysAllowedRowsTest {
    @Test
    fun aBashKeyMeansItsPrograms() {
        assertEquals(
            AlwaysKeyMeaning.Commands(listOf("curl", "git")),
            alwaysKeyMeaning(Steps.commandKey("git pull && curl -s example.com")),
        )
    }

    @Test
    fun aToolKeyMeansItsTool() {
        assertEquals(AlwaysKeyMeaning.Tool("Write"), alwaysKeyMeaning(Steps.alwaysKey("Write", "")))
    }

    @Test
    fun anAcpKeyMeansItsActionKind() {
        assertEquals(AlwaysKeyMeaning.ActionKind("edit"), alwaysKeyMeaning("acp:edit"))
    }

    @Test
    fun aCommandAllowedExactlyIsShownWhole() {
        assertEquals(AlwaysKeyMeaning.ExactCommand("env FOO=1 make"), alwaysKeyMeaning(Steps.commandKey("env FOO=1 make")))
    }

    @Test
    fun aCodexFileChangeKeyMeansFileChanges() {
        assertEquals(AlwaysKeyMeaning.FileChanges, alwaysKeyMeaning("codex:fileChange"))
    }

    @Test
    fun aKeyWithoutAMeaningIsShownAsStored() {
        for (key in listOf("Bash:", "acp:", "question:12", "weird key!", "")) {
            assertEquals(AlwaysKeyMeaning.Stored(key), alwaysKeyMeaning(key))
        }
    }

    @Test
    fun grantsGroupPerAgentAndProjectWithTheirKeysSorted() {
        val grants =
            listOf(
                AlwaysGrant("codex", "p2", "codex:fileChange"),
                AlwaysGrant("claude", "p1", "Write"),
                AlwaysGrant("claude", "p1", "Bash:curl"),
                AlwaysGrant("claude", AlwaysAllowStore.NO_PROJECT, "Edit"),
            )
        assertEquals(
            listOf(
                AlwaysScope("claude", AlwaysAllowStore.NO_PROJECT, listOf("Edit")),
                AlwaysScope("claude", "p1", listOf("Bash:curl", "Write")),
                AlwaysScope("codex", "p2", listOf("codex:fileChange")),
            ),
            alwaysScopes(grants),
        )
    }

    @Test
    fun noGrantsMeansNoScopes() {
        assertEquals(emptyList<AlwaysScope>(), alwaysScopes(emptyList()))
    }
}
