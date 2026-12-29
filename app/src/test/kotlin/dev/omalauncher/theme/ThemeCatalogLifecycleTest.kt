package dev.omalauncher.theme

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ThemeCatalogLifecycleTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dirs by lazy { ThemeDirs(File(tmp.root, "builtin"), File(tmp.root, "user"), File(tmp.root, "backgrounds")) }

    private fun writeTheme(
        name: String,
        color: String = "#101010",
        root: File = dirs.builtIn,
    ) {
        File(root, "$name/colors.toml").apply {
            parentFile.mkdirs()
            writeText("background = \"$color\"\nforeground = \"#ffffff\"\n")
        }
    }

    @Test fun selectedRestoreFinishesBeforeTheFullCatalogAndMutationsWait() = runTest {
        repeat(120) { writeTheme("theme-$it") }
        writeTheme("theme-17", "#123456", dirs.user)
        val inventoryReleased = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        var current: OmarchyTheme? = null
        var inventory = emptyList<OmarchyTheme>()
        var settled = false
        val lifecycle = ThemeCatalogLifecycle<OmarchyTheme>(
            scope = backgroundScope,
            scan = {
                calls += "scan"
                inventoryReleased.await()
                dirs.scan()
            },
            publish = { inventory = it },
            settled = { settled = true },
            failed = { throw AssertionError(it) },
        )
        lifecycle.start(
            picked = { "theme-17" },
            selected = { calls += "selected:$it"; dirs.load(it) },
            restore = { current = it; calls += "restore" },
        )
        assertEquals("#123456", current?.colors?.get("background"))
        assertEquals(listOf("selected:theme-17", "restore"), calls)
        val mutation = async { lifecycle.awaitReady(); calls += "apply"; current = inventory.first { it.name == "theme-30" } }
        val guest = async { lifecycle.awaitStartupSuccess(); calls += "guest" }
        runCurrent()
        assertFalse(settled)
        assertFalse(mutation.isCompleted)
        assertFalse(guest.isCompleted)
        assertTrue(inventory.isEmpty())
        assertEquals(listOf("selected:theme-17", "restore", "scan"), calls)
        inventoryReleased.complete(Unit)
        mutation.await()
        guest.await()
        assertTrue(settled)
        assertEquals(120, inventory.size)
        assertEquals("theme-30", current?.name)
        assertEquals(listOf("selected:theme-17", "restore", "scan"), calls.take(3))
        assertEquals(setOf("apply", "guest"), calls.drop(3).toSet())
    }

    @Test fun changingThePickedNameDuringReadDiscardsTheStaleSelection() = runTest {
        writeTheme("first")
        writeTheme("second")
        var picked = "first"
        val blocked = CompletableDeferred<Unit>()
        val restored = mutableListOf<String?>()
        val lifecycle = ThemeCatalogLifecycle<OmarchyTheme>(
            scope = backgroundScope,
            scan = { dirs.scan() },
            publish = {},
            settled = {},
            failed = { throw AssertionError(it) },
        )
        val startup = launch {
            lifecycle.start(
                picked = { picked },
                selected = {
                    val theme = dirs.load(it)
                    if (it == "first") blocked.await()
                    theme
                },
                restore = { restored += it?.name },
            )
        }
        runCurrent()
        picked = "second"
        blocked.complete(Unit)
        startup.join()
        lifecycle.awaitReady()
        assertEquals(listOf("second"), restored)
    }

    @Test fun selectionDuringGuestRestoreIsAppliedOnlyAfterCatalogReadiness() = runTest {
        writeTheme("first")
        writeTheme("second")
        var picked = "first"
        var current: String? = null
        val rendering = CompletableDeferred<Unit>()
        val restored = mutableListOf<String?>()
        var inventory = emptyList<OmarchyTheme>()
        val lifecycle = ThemeCatalogLifecycle<OmarchyTheme>(
            scope = backgroundScope,
            scan = { dirs.scan() },
            publish = { inventory = it },
            settled = {},
            failed = { throw AssertionError(it) },
        )
        val startup = launch {
            lifecycle.start({ picked }, { dirs.load(it) }) {
                restored += it?.name
                current = it?.name
                rendering.await()
            }
        }
        runCurrent()
        assertEquals("first", current)
        picked = "second"
        val apply = launch {
            lifecycle.awaitReady()
            current = inventory.first { it.name == picked }.name
        }
        runCurrent()
        assertFalse(apply.isCompleted)
        rendering.complete(Unit)
        startup.join()
        apply.join()
        assertEquals(listOf("first"), restored)
        assertEquals("second", current)
    }

    @Test fun newerRefreshCannotPublishAnOlderMetadataSnapshot() = runTest {
        writeTheme("first")
        val blocked = CompletableDeferred<Unit>()
        var scans = 0
        val snapshots = mutableListOf<List<String>>()
        val lifecycle = ThemeCatalogLifecycle<OmarchyTheme>(
            scope = backgroundScope,
            scan = {
                val found = dirs.scan()
                if (++scans == 2) blocked.await()
                found
            },
            publish = { snapshots += it.map(OmarchyTheme::name) },
            settled = {},
            failed = { throw AssertionError(it) },
        )
        lifecycle.start({ "first" }, { dirs.load(it) }, {})
        runCurrent()
        lifecycle.awaitReady()
        val older = launch { lifecycle.refresh() }
        runCurrent()
        assertEquals(2, scans)
        writeTheme("new")
        val newer = launch { lifecycle.refresh() }
        runCurrent()
        assertEquals(2, scans)
        blocked.complete(Unit)
        older.join()
        newer.join()
        assertEquals(3, scans)
        assertEquals(listOf(listOf("first"), listOf("first", "new")), snapshots)
    }

    @Test fun catalogFailureAndOwnerCancellationReleaseReadinessWaiters() = runTest {
        val errors = mutableListOf<String>()
        var completed = 0
        val failed = ThemeCatalogLifecycle<String>(
            scope = backgroundScope,
            scan = { error("failed scan") },
            publish = {},
            settled = { completed++ },
            failed = { errors += it.message.orEmpty() },
        )
        failed.start({ "missing" }, { null }, {})
        runCurrent()
        failed.awaitReady()
        assertEquals("failed scan", runCatching { failed.awaitStartupSuccess() }.exceptionOrNull()?.message)
        assertEquals(listOf("failed scan"), errors)
        assertEquals(1, completed)

        val owner = CoroutineScope(coroutineContext + Job())
        val canceled = ThemeCatalogLifecycle<String>(
            scope = owner,
            scan = { CompletableDeferred<List<String>>().await() },
            publish = { error("published canceled scan") },
            settled = { completed++ },
            failed = { throw AssertionError(it) },
        )
        canceled.start({ "missing" }, { null }, {})
        runCurrent()
        owner.cancel()
        canceled.awaitReady()
        assertNotNull(runCatching { canceled.awaitStartupSuccess() }.exceptionOrNull())
        assertEquals(2, completed)
    }
}
