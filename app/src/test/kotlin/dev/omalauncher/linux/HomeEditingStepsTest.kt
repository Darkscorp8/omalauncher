package dev.omalauncher.linux

import dev.omalauncher.upgrade.StepJournal
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HomeEditingStepsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun aStepThatHasNotRunNamesTheHomeFilesItWillRewriteAndARunStepNamesNone() {
        assertEquals(listOf(MISE_GLOBAL_CONFIG), HomeEditingSteps.pending(tmp.root))
        StepJournal(File(tmp.root, HomeEditingSteps.JOURNAL)).mark(HomeEditingSteps.OPENCODE_NPM_OPTIONS)
        assertEquals(emptyList<String>(), HomeEditingSteps.pending(tmp.root))
    }
}
