package dev.omalauncher.search

import dev.omalauncher.theme.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputModeTest {
    @Test fun onlyTheUniversalTargetShowsMatches() {
        assertTrue(PromptDispatch.showsMatches(PromptTarget.Drawer))
        for (target in InputModeKind.entries + PromptTarget.Background) assertFalse(PromptDispatch.showsMatches(target))
    }

    @Test fun theInputModeOnlyDecidesWhatEnterFallsBackTo() {
        assertEquals(EnterFallback.ASK, PromptDispatch.fallback(Style.INPUT_MODE_AUTO, agentReady = true, aiReady = true))
        assertEquals(EnterFallback.WEB, PromptDispatch.fallback(Style.INPUT_MODE_AUTO, agentReady = false, aiReady = true))
        assertEquals(EnterFallback.WEB, PromptDispatch.fallback(Style.INPUT_MODE_WEB, agentReady = true, aiReady = true))
        assertEquals(EnterFallback.AI, PromptDispatch.fallback(Style.INPUT_MODE_AI, agentReady = true, aiReady = true))
        assertEquals(EnterFallback.WEB, PromptDispatch.fallback(Style.INPUT_MODE_AI, agentReady = true, aiReady = false))
        assertEquals(EnterFallback.NONE, PromptDispatch.fallback(Style.INPUT_MODE_EXPLICIT, agentReady = false, aiReady = true))
    }

    @Test fun enterOpensAResultBeforeAnyFallback() {
        for (fallback in EnterFallback.entries) {
            assertEquals(EnterAction.PANEL, PromptDispatch.drawerEnter("tel", "▸ open", fallback))
            assertEquals(EnterAction.NONE, PromptDispatch.drawerEnter("  ", "▸ open", fallback))
        }
        assertEquals(EnterAction.PANEL, PromptDispatch.drawerEnter("why", "⏎ ask", EnterFallback.ASK))
        assertEquals(EnterAction.WEB, PromptDispatch.drawerEnter("why", "⏎ ask", EnterFallback.WEB))
        assertEquals(EnterAction.AI, PromptDispatch.drawerEnter("why", "⏎ ask", EnterFallback.AI))
        assertEquals(EnterAction.WEB, PromptDispatch.drawerEnter("why", "", EnterFallback.WEB))
        assertEquals(EnterAction.NONE, PromptDispatch.drawerEnter("why", "", EnterFallback.NONE))
        assertEquals(EnterAction.PANEL, PromptDispatch.drawerEnter("why", null, EnterFallback.WEB))
        assertEquals(EnterAction.NONE, PromptDispatch.drawerEnter("why", null, EnterFallback.NONE))
    }

    @Test fun completionsStayInTheirModeAndExcludeBoundJobsAndExactDuplicates() {
        val saved = listOf(
            SavedScenario("a", "a", ScenarioKind.AGENT, "Fix icons"),
            SavedScenario("b", "b", ScenarioKind.AGENT, "fix colors"),
            SavedScenario("c", "c", ScenarioKind.TERMINAL, "fix build"),
            SavedScenario("job-test", "job", ScenarioKind.AGENT, "fix job"),
            SavedScenario("digest", "bound", ScenarioKind.AGENT, "fix bound", jobDigest = "hash"),
            SavedScenario("d", "d", ScenarioKind.AGENT, "fix colors"),
        )
        assertEquals(listOf("d", "a"), PromptDispatch.suggestions(InputModeKind.AGENT, "fix", saved).map { it.id })
        assertTrue(PromptDispatch.suggestions(InputModeKind.AGENT, "fix colors", saved).isEmpty())
        assertEquals(listOf("c"), PromptDispatch.suggestions(InputModeKind.TERMINAL, "", saved).map { it.id })
        assertTrue(PromptDispatch.suggestions(InputModeKind.FILES, "", saved).isEmpty())
    }

    @Test fun enterRequiresAnActionForTheActiveTarget() {
        assertFalse(PromptDispatch.canSubmit(PromptTarget.Drawer, "draft", EnterAction.NONE, false))
        assertTrue(PromptDispatch.canSubmit(PromptTarget.Drawer, "draft", EnterAction.WEB, false))
        assertFalse(PromptDispatch.canSubmit(InputModeKind.FILES, "draft", EnterAction.PANEL, false))
        assertTrue(PromptDispatch.canSubmit(InputModeKind.FILES, "draft", EnterAction.NONE, true))
        assertFalse(PromptDispatch.canSubmit(InputModeKind.TERMINAL, "", EnterAction.PANEL, true))
    }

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
        assertEquals(
            SubmitOutcome.BLOCKED_EXPLICIT_ONLY,
            PromptDispatch.decideSubmit("fix my wifi", mode = null, explicitOnly = true, drawerHandled = false),
        )
        assertEquals(
            SubmitOutcome.SEND_TO_AGENT,
            PromptDispatch.decideSubmit("fix my wifi", mode = null, explicitOnly = false, drawerHandled = false),
        )
        assertEquals(
            SubmitOutcome.HANDLED_BY_MODE,
            PromptDispatch.decideSubmit("fix my wifi", mode = InputModeKind.AGENT, explicitOnly = true, drawerHandled = false),
        )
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
