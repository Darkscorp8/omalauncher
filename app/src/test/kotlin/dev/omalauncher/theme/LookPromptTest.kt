package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LookPromptTest {
    private val prompt = lookPromptText()

    @Test fun thePromptPointsAtDefaultsAndTheBuiltInExamples() {
        assertTrue(prompt.contains("~/${StyleStore.GUEST_DIR}/${StyleStore.DEFAULTS}"))
        assertTrue(prompt.contains("~/${StyleStore.GUEST_DIR}/${LookPresets.DIR}/${LookPresets.BUILT_IN_DIR}"))
        assertTrue(prompt.contains("soft.toml"))
    }

    @Test fun thePromptNamesTheFileToWriteAndHowItIsNamed() {
        assertTrue(prompt.contains("~/${StyleStore.GUEST_DIR}/${LookPresets.DIR}/<id>.toml"))
        assertTrue(prompt.contains("lower-case latin letters, digits, dots and dashes"))
    }

    @Test fun thePromptStatesTheRules() {
        assertTrue(prompt.contains("only look keys from defaults.toml"))
        assertTrue(prompt.contains("palette names (theme, background, foreground, accent, muted, red, green"))
        assertTrue(prompt.contains("\"#7aa2f7\""))
        assertTrue(prompt.contains("top-level name"))
        assertTrue(prompt.contains("description"))
    }

    @Test fun thePromptSaysWhereTheLaunchersErrorsGo() {
        assertTrue(prompt.contains("~/${StyleStore.GUEST_DIR}/${StyleStore.ERRORS}"))
    }

    @Test fun thePromptIsEnglish() {
        assertFalse(prompt.any { it in '\u0400'..'\u04FF' || it in '\u0600'..'\u06FF' || it in '\u3040'..'\u9FFF' })
    }

    @Test fun theJobRunsInTheStyleFolderOfTheGuestHome() {
        val job = newLookPrompt()
        assertEquals(lookPromptText(), job.prompt)
        assertEquals("${dev.omalauncher.linux.Proot.GUEST_HOME}/${StyleStore.GUEST_DIR}", job.workdir)
        assertFalse(job.readOnly)
    }
}
