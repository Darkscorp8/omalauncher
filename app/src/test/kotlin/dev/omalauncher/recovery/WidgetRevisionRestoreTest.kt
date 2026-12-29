package dev.omalauncher.recovery

import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.lang.CompatibilityChecker
import dev.omalauncher.widgets.lang.CompatibilityTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class WidgetRevisionRestoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val good = "widget { meta { owl: 30 } Text { text: \"ready\" } }"
    private val bad = "widget { broken"
    private val id = "widget-id"
    private val file by lazy { File(tmp.root, "tile.owl").apply { writeText(bad) } }
    private val revisions by lazy { SourceRevisions(File(tmp.root, "revisions")).apply { record(id, good.toByteArray(), "compiler") } }

    @Test
    fun theRestoreDoesNotReturnBeforeCompatibilityAndExactPersistedVerification() = runTest {
        val validation = CompletableDeferred<Boolean>()
        val restore = async {
            restoreCompatibleRevision(
                revisions, id, file, sha256Hex(bad.toByteArray()), "compiler", StandardTestDispatcher(testScheduler),
                compatible = { bytes -> assertEquals(good, bytes.decodeToString()); validation.await() },
                stillCurrent = { true },
            )
        }
        runCurrent()
        assertFalse(restore.isCompleted)
        assertEquals(bad, file.readText())
        validation.complete(true)
        val revision = restore.await()
        assertNotNull(revision)
        assertEquals(good, file.readText())
        assertTrue(revisions.isRestored(id, file, revision!!))
        file.writeText("edited after restore")
        assertFalse(revisions.isRestored(id, file, revision))
    }

    @Test
    fun actualOwlCompilerAcceptsTheRestoredBytes() = runTest {
        val revision = restoreCompatibleRevision(
            revisions, id, file, sha256Hex(bad.toByteArray()), "compiler", StandardTestDispatcher(testScheduler),
            compatible = { CompatibilityChecker.check(listOf(CompatibilityTarget(file.name, it))).ok },
            stillCurrent = { true },
        )
        assertNotNull(revision)
        assertTrue(revisions.isRestored(id, file, revision!!))
    }

    @Test
    fun editsDuringCompatibilityCannotBeOverwritten() = runTest {
        val validation = CompletableDeferred<Boolean>()
        val restore = async {
            restoreCompatibleRevision(
                revisions, id, file, sha256Hex(bad.toByteArray()), "compiler", StandardTestDispatcher(testScheduler),
                compatible = { validation.await() },
                stillCurrent = { true },
            )
        }
        runCurrent()
        file.writeText("new user edition")
        validation.complete(true)
        assertNull(restore.await())
        assertEquals("new user edition", file.readText())
    }

    @Test
    fun cancellationWhileValidationWaitsLeavesTheSourceAndHistoryUntouched() = runTest {
        val validation = CompletableDeferred<Boolean>()
        val restore = async {
            restoreCompatibleRevision(
                revisions, id, file, sha256Hex(bad.toByteArray()), "compiler", StandardTestDispatcher(testScheduler),
                compatible = { validation.await() },
                stillCurrent = { true },
            )
        }
        runCurrent()
        restore.cancelAndJoin()
        validation.complete(true)
        runCurrent()
        assertEquals(bad, file.readText())
        assertEquals(1, revisions.list(id).size)
    }

    @Test
    fun incompatibleOrReplacedTargetDoesNotWriteEvenIfItsBytesMatch() = runTest {
        for ((compatible, current) in listOf(false to true, true to false)) {
            assertNull(restoreCompatibleRevision(
                revisions, id, file, sha256Hex(bad.toByteArray()), "compiler", StandardTestDispatcher(testScheduler),
                compatible = { compatible },
                stillCurrent = { current },
            ))
            assertEquals(bad, file.readText())
        }
    }

    @Test
    fun damagedArchivedBytesAreNotClaimedAsRestored() = runTest {
        val revision = revisions.latestUsable(id)!!
        File(File(revisions.dir, id), revision.digest + ".owl").writeText("damaged")
        assertNull(restoreCompatibleRevision(
            revisions, id, file, sha256Hex(bad.toByteArray()), "compiler", StandardTestDispatcher(testScheduler),
            compatible = { error("corrupt archive was passed to compiler") },
            stillCurrent = { true },
        ))
        assertEquals(bad, file.readText())
    }

    @Test
    fun compileGateWaitsForExactMatchingProgramAndRejectsStaleErrors() = runTest {
        val states = MutableStateFlow(RevisionCompilation(id, "old", false))
        val check = async { awaitRestoredCompilation(id, "target", states) }
        runCurrent()
        assertFalse(check.isCompleted)
        states.value = RevisionCompilation(id, "target", true)
        runCurrent()
        assertFalse(check.isCompleted)
        states.value = RevisionCompilation(id, "other", false)
        runCurrent()
        assertFalse(check.isCompleted)
        states.value = RevisionCompilation(id, "target", false)
        assertTrue(check.await())
    }

    @Test
    fun compileGateRejectsReplacementAndTimeout() = runTest {
        val states = MutableStateFlow(RevisionCompilation(id, "old", false))
        val replaced = async { awaitRestoredCompilation(id, "target", states) }
        runCurrent()
        states.value = RevisionCompilation("new-id", "target", false)
        assertFalse(replaced.await())
        states.value = RevisionCompilation(id, "old", false)
        val timed = async { awaitRestoredCompilation(id, "target", states, 500L) }
        advanceTimeBy(501L)
        assertFalse(timed.await())
    }
}
