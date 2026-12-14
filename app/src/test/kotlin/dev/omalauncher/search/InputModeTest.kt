package dev.omalauncher.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputModeTest {
    @Test fun parsesAllSevenLeadingModeTokens() {
        val cases =
            listOf(
                "@claude fix" to (InputModeKind.AGENT to "claude fix"),
                "> ls -la" to (InputModeKind.TERMINAL to "ls -la"),
                "/settings" to (InputModeKind.ACTION to "settings"),
                "#notes" to (InputModeKind.FILES to "notes"),
                "= 2 + 2" to (InputModeKind.CALCULATOR to "2 + 2"),
                ":display" to (InputModeKind.SETTINGS to "display"),
                "!morning" to (InputModeKind.SCENARIO to "morning"),
            )
        for ((raw, expected) in cases) {
            val parsed = InputModeParser.parseLeadingToken(raw)
            assertEquals(expected.first, parsed.mode)
            assertEquals(expected.second, parsed.body)
            assertFalse(parsed.escaped)
        }
    }

    @Test fun escapesLiteralPrefixAndAvoidsMidStringCollisions() {
        val escapedPath = InputModeParser.parseLeadingToken("\\/etc/hosts")
        assertNull(escapedPath.mode)
        assertEquals("/etc/hosts", escapedPath.body)
        assertTrue(escapedPath.escaped)

        val escapedAt = InputModeParser.parseLeadingToken("\\@user")
        assertNull(escapedAt.mode)
        assertEquals("@user", escapedAt.body)
        assertTrue(escapedAt.escaped)

        val email = InputModeParser.parseLeadingToken("user@example.com")
        assertNull(email.mode)
        assertEquals("user@example.com", email.body)

        val url = InputModeParser.parseLeadingToken("https://example.com")
        assertNull(url.mode)
        assertEquals("https://example.com", url.body)

        val comparison = InputModeParser.parseLeadingToken("5 > 3")
        assertNull(comparison.mode)
        assertEquals("5 > 3", comparison.body)
    }

    @Test fun pastedContentStartsAsInertText() {
        val pastedCmd = InputModeParser.detectTypedPrefix("", "> rm -rf /tmp", null)
        assertNull(pastedCmd.first)
        assertEquals("> rm -rf /tmp", pastedCmd.second)

        val pastedPath = InputModeParser.detectTypedPrefix("", "/etc/hosts", null)
        assertNull(pastedPath.first)
        assertEquals("/etc/hosts", pastedPath.second)

        val typedPrefix = InputModeParser.detectTypedPrefix("", "@", null)
        assertEquals(InputModeKind.AGENT, typedPrefix.first)
        assertEquals("", typedPrefix.second)
    }

    @Test fun explicitOnlyEnforcedAtDispatchBoundary() {
        // Missing drawer in explicit-only mode never sends plain text to an agent.
        assertEquals(
            SubmitOutcome.BLOCKED_EXPLICIT_ONLY,
            PromptDispatch.decideSubmit("fix my wifi", mode = null, explicitOnly = true, drawerHandled = false),
        )
        // Auto mode still sends to agent when drawer did not handle it.
        assertEquals(
            SubmitOutcome.SEND_TO_AGENT,
            PromptDispatch.decideSubmit("fix my wifi", mode = null, explicitOnly = false, drawerHandled = false),
        )
        // Explicit @ mode handles the request even when explicitOnly is true.
        assertEquals(
            SubmitOutcome.HANDLED_BY_MODE,
            PromptDispatch.decideSubmit("fix my wifi", mode = InputModeKind.AGENT, explicitOnly = true, drawerHandled = false),
        )
        // Blank input never sends.
        assertEquals(
            SubmitOutcome.NOTHING,
            PromptDispatch.decideSubmit("   ", mode = null, explicitOnly = false, drawerHandled = false),
        )
    }

    @Test fun dictationNeverAutoSendsInExplicitModeOrWhenCancelled() {
        assertFalse(PromptDispatch.allowVoiceAutoSend(explicitOnly = true, hold = true, cancelled = false, heard = "hello"))
        assertFalse(PromptDispatch.allowVoiceAutoSend(explicitOnly = false, hold = true, cancelled = true, heard = "hello"))
        assertFalse(PromptDispatch.allowVoiceAutoSend(explicitOnly = false, hold = false, cancelled = false, heard = "hello"))
        assertFalse(PromptDispatch.allowVoiceAutoSend(explicitOnly = false, hold = true, cancelled = false, heard = ""))
        assertTrue(PromptDispatch.allowVoiceAutoSend(explicitOnly = false, hold = true, cancelled = false, heard = "hello"))
    }
}
