package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.SyncedFile
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONObject
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class HomeHistoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 0L
    private val dir by lazy { File(tmp.root, "home-history") }
    private val widgets by lazy { File(tmp.root, "widgets").apply { mkdirs() } }
    private val homeFile by lazy { File(tmp.root, "layout.toml") }

    private fun store() = HomeHistory(dir, widgets) { ++now }

    private fun TestScope.saves(
        history: HomeHistory,
        layout: () -> String,
    ): SyncedFile {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return SyncedFile(homeFile, File(tmp.root, "errors.txt"), "home's layout", CoroutineScope(SupervisorJob() + dispatcher), dispatcher, layout)
            .apply { onWritten = { history.record(it) } }
    }

    private fun text(vararg pages: PageEntry, table: Map<String, Any> = emptyMap()) =
        Toml.write(HomeFile.encode(table, HomeLayout(CLASSIC_COLUMNS, pages.toList())), HomeFile.HEADER)

    private fun tile(name: String, x: Int, y: Int = 0) = WidgetTile(name, Cell(x, y, 1, 1))

    private fun HomeHistory.Step.text(): String = (this as HomeHistory.Step.To).text

    private fun contentOf(text: String) = sha256Hex(text.trimEnd().toByteArray())

    @Test
    fun aRevisionIsKeptOnceAndTheSameTextAgainIsNoEdit() {
        val s = store()
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        assertTrue(s.record(a))
        assertFalse(s.record(a))
        assertFalse(s.record("$a\n"))
        assertEquals(1, s.list.size)
    }

    @Test
    fun anEditAfterAStepBackDropsTheRedoRevisions() {
        val s = store()
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        val c = text(TilePage(listOf(tile("a.owl", 2))))
        val d = text(TilePage(listOf(tile("a.owl", 3))))
        s.record(a)
        s.record(b)
        s.record(c)
        s.seek(1)
        assertTrue(s.record(d))
        assertEquals(listOf(contentOf(a), contentOf(b), contentOf(d)), s.list.map { it.digest })
        assertEquals(HomeHistory.Step.None, s.step(1, d))
    }

    @Test
    fun aStepIsOfferedOnlyWhereARevisionWaits() {
        val s = store()
        assertFalse(s.canStep(-1))
        assertFalse(s.canStep(1))
        s.record(text(TilePage(listOf(tile("a.owl", 0)))))
        assertFalse(s.canStep(-1))
        s.record(text(TilePage(listOf(tile("a.owl", 1)))))
        assertTrue(s.canStep(-1))
        assertFalse(s.canStep(1))
        s.seek(0)
        assertFalse(s.canStep(-1))
        assertTrue(s.canStep(1))
    }

    @Test
    fun theCountCapDropsTheOldestRevisions() {
        val s = store()
        val texts = (0 until HomeHistory.MAX_ENTRIES + 10).map { text(TilePage(listOf(tile("w$it.owl", 0)))) }
        texts.forEach(s::record)
        assertEquals(HomeHistory.MAX_ENTRIES, s.list.size)
        assertEquals(contentOf(texts.last()), s.list.last().digest)
        assertEquals(contentOf(texts[10]), s.list.first().digest)
    }

    @Test
    fun theByteCapDropsTheOldestRevisionsAndKeepsTheNewest() {
        val s = store()
        val big = (0 until 5).map { i -> text(TilePage(listOf(tile("a.owl", 0))), table = mapOf("note" to "x".repeat(300_000) + i)) }
        big.forEach(s::record)
        assertTrue(s.list.sumOf { it.bytes } <= HomeHistory.MAX_BYTES)
        assertEquals(3, s.list.size)
        assertEquals(contentOf(big.last()), s.list.last().digest)
    }

    @Test
    fun theRevisionsAndWhereTheScreenIsSurviveARestart() {
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        store().apply {
            record(a)
            record(b)
            seek(0)
        }
        val reopened = store()
        assertEquals(0, reopened.current)
        assertEquals(b, reopened.step(1, a).text())
    }

    @Test
    fun unchangedStartupDoesNotDiscardAnOlderDamagedRevisionUntilItIsSelected() {
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        val c = text(TilePage(listOf(tile("a.owl", 2))))
        store().apply {
            record(a)
            record(b)
            record(c)
        }
        val damaged = File(dir, contentOf(b) + ".toml").apply { writeText("garbage") }
        val reopened = store()
        assertFalse(reopened.record(c))
        assertEquals(listOf(contentOf(a), contentOf(b), contentOf(c)), reopened.list.map { it.digest })
        assertTrue(damaged.exists())
        assertEquals(2, reopened.current)
        assertEquals(HomeHistory.Step.Unavailable, reopened.step(-1, c))
        assertEquals(listOf(contentOf(a), contentOf(c)), reopened.list.map { it.digest })
        assertEquals(1, reopened.current)
        assertFalse(damaged.exists())
        assertEquals(a, reopened.step(-1, c).text())
    }

    @Test
    fun aDamagedCurrentArchiveIsRebuiltFromTheLiveLayout() {
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        store().apply {
            record(a)
            record(b)
        }
        val damaged = File(dir, contentOf(b) + ".toml").apply { writeText("garbage") }
        val reopened = store()
        assertTrue(reopened.record(b))
        assertEquals(b, damaged.readText())
        assertEquals(listOf(contentOf(a), contentOf(b)), reopened.list.map { it.digest })
        assertEquals(a, reopened.step(-1, b).text())
    }

    @Test
    fun aValidSelectedTargetDoesNotVisitAnotherDamagedRevision() {
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        val c = text(TilePage(listOf(tile("a.owl", 2))))
        store().apply {
            record(a)
            record(b)
            record(c)
        }
        val damaged = File(dir, contentOf(a) + ".toml").apply { writeText("garbage") }
        val reopened = store()
        assertFalse(reopened.record(c))
        val selected = reopened.step(-1, c) as HomeHistory.Step.To
        assertEquals(1, selected.index)
        assertEquals(b, selected.text)
        reopened.seek(selected.index)
        assertEquals(1, reopened.current)
        assertTrue(damaged.exists())
        assertEquals(c, reopened.step(1, b).text())
    }

    @Test
    fun anUnreadableSelectedRevisionIsNotDropped() {
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        store().apply {
            record(a)
            record(b)
        }
        val blocked = File(dir, contentOf(a) + ".toml")
        assertTrue(blocked.delete())
        assertTrue(blocked.mkdir())
        val reopened = store()
        assertFalse(reopened.record(b))
        assertEquals(HomeHistory.Step.Unavailable, reopened.step(-1, b))
        assertEquals(listOf(contentOf(a), contentOf(b)), reopened.list.map { it.digest })
        assertEquals(1, reopened.current)
        assertTrue(blocked.delete())
        blocked.writeText(a)
        assertEquals(a, reopened.step(-1, b).text())
    }

    @Test
    fun firstChangedRecordingCleansKnownDamageButKeepsUnavailableRevisions() {
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        val c = text(TilePage(listOf(tile("a.owl", 2))))
        val d = text(TilePage(listOf(tile("a.owl", 3))))
        store().apply {
            record(a)
            record(b)
            record(c)
        }
        val blocked = File(dir, contentOf(a) + ".toml")
        assertTrue(blocked.delete())
        assertTrue(blocked.mkdir())
        val damaged = File(dir, contentOf(b) + ".toml").apply { writeText("garbage") }
        val reopened = store()
        assertTrue(reopened.record(d))
        assertEquals(listOf(contentOf(a), contentOf(c), contentOf(d)), reopened.list.map { it.digest })
        assertTrue(blocked.isDirectory)
        assertFalse(damaged.exists())
        assertEquals(c, reopened.step(-1, d).text())
    }

    @Test
    fun duplicateDamagedContentIsRemovedWithoutMovingTheSelectedCursorToAnotherEntry() {
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        val c = text(TilePage(listOf(tile("a.owl", 2))))
        val d = text(TilePage(listOf(tile("a.owl", 3))))
        store().apply {
            record(a)
            record(b)
            record(c)
            record(b)
            record(d)
        }
        File(dir, contentOf(b) + ".toml").writeText("garbage")
        val reopened = store()
        assertFalse(reopened.record(d))
        assertEquals(HomeHistory.Step.Unavailable, reopened.step(-1, d))
        assertEquals(listOf(contentOf(a), contentOf(c), contentOf(d)), reopened.list.map { it.digest })
        assertEquals(2, reopened.current)
        assertEquals(c, reopened.step(-1, d).text())
    }

    @Test
    fun invalidDigestRowsCannotReferOutsideHistoryAndDoNotShiftTheLiveCursor() {
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        val c = text(TilePage(listOf(tile("a.owl", 2))))
        store().apply {
            record(a)
            record(b)
            record(c)
            seek(1)
        }
        val index = File(dir, "index.json")
        val data = Versioned.read(index.readText(), HomeHistory.VERSION) as JSONObject
        data.getJSONArray("entries").getJSONObject(0).put("digest", "../outside")
        Versioned.writeFile(index, HomeHistory.VERSION, data)
        val outside = File(tmp.root, "outside.toml").apply { writeText("untouched") }
        val reopened = store()
        assertEquals(listOf(contentOf(b), contentOf(c)), reopened.list.map { it.digest })
        assertEquals(0, reopened.current)
        assertFalse(reopened.record(b))
        assertEquals(c, reopened.step(1, b).text())
        assertEquals("untouched", outside.readText())
        assertTrue(File(dir, contentOf(a) + ".toml").exists())
    }

    @Test
    fun temporarilyUnreadableIndexDoesNotOverwriteExistingHistory() {
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        store().apply {
            record(a)
            record(b)
        }
        val index = File(dir, "index.json")
        val saved = index.readText()
        assertTrue(index.delete())
        assertTrue(index.mkdir())
        val reopened = store()
        assertThrows(IOException::class.java) { reopened.record(b) }
        assertTrue(File(dir, contentOf(a) + ".toml").isFile)
        assertTrue(index.isDirectory)
        assertTrue(index.delete())
        index.writeText(saved)
        assertFalse(reopened.record(b))
        assertEquals(a, reopened.step(-1, b).text())
        assertEquals(saved, index.readText())
    }

    @Test
    fun aRevisionFileWithoutAnEntryIsRemovedAtStart() {
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        store().record(a)
        File(dir, "0".repeat(64) + ".toml").writeText("left by a crash")
        store()
        assertEquals(listOf("${contentOf(a)}.toml", "index.json"), dir.list()!!.sorted())
    }

    @Test
    fun aStepRefusesToOverwriteAFileChangedOutside() {
        val s = store()
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        s.record(a)
        s.record(b)
        assertEquals(HomeHistory.Step.Changed, s.step(-1, "a newer file by an agent\n"))
        assertEquals(HomeHistory.Step.Changed, s.step(-1, null))
        assertEquals(a, s.step(-1, b).text())
    }

    @Test
    fun aStepAfterARestartRefusesAFileEditedWhileTheAppWasClosed() {
        val a = text(TilePage(listOf(tile("a.owl", 0))))
        val b = text(TilePage(listOf(tile("a.owl", 1))))
        store().apply {
            record(a)
            record(b)
        }

        val reopened = store()
        assertEquals(HomeHistory.Step.Changed, reopened.step(-1, "edited by an agent while the app was closed\n"))
        assertEquals(HomeHistory.Step.Changed, reopened.step(-1, null))
        assertEquals(1, reopened.current)
        assertEquals(a, reopened.step(-1, b).text())
    }

    @Test
    fun anEntryKeepsTheDigestOfEachWidgetItNames() {
        File(widgets, "a.owl").writeText("source")
        val s = store()
        s.record(text(TilePage(listOf(tile("a.owl", 0), tile("gone.owl", 1)))))
        assertEquals(mapOf("a.owl" to sha256Hex("source".toByteArray()), "gone.owl" to ""), s.list.single().sources)
    }

    @Test
    fun aMultiItemMoveAndAPageDeletionUndoAndRedoAcrossARestart() {
        val before = text(TilePage(listOf(tile("a.owl", 0), tile("b.owl", 1))), TilePage(listOf(tile("c.owl", 0))), TilePage(listOf(tile("d.owl", 0))))
        val moved = text(TilePage(listOf(tile("a.owl", 3), tile("b.owl", 4))), TilePage(listOf(tile("c.owl", 0))), TilePage(listOf(tile("d.owl", 0))))
        val deleted = text(TilePage(listOf(tile("a.owl", 3), tile("b.owl", 4))), TilePage(listOf(tile("d.owl", 0))))
        store().apply {
            record(before)
            record(moved)
            record(deleted)
        }

        val reopened = store()
        val backOnce = reopened.step(-1, deleted)
        assertEquals(moved, backOnce.text())
        reopened.seek((backOnce as HomeHistory.Step.To).index)
        val backTwice = reopened.step(-1, moved) as HomeHistory.Step.To
        assertEquals(before, backTwice.text())
        val seed = HomeSeed.fromText(backTwice.text)
        assertEquals(Cell(0, 0, 1, 1), seed.cells.getValue(Screen.MAIN)["a.owl"])
        assertEquals(Cell(1, 0, 1, 1), seed.cells.getValue(Screen.MAIN)["b.owl"])
        assertEquals(2, seed.pages.getValue(Screen.MAIN)["c.owl"])

        reopened.seek(backTwice.index)
        val forward = reopened.step(1, before) as HomeHistory.Step.To
        assertEquals(moved, forward.text)
        reopened.seek(forward.index)
        val last = reopened.step(1, moved) as HomeHistory.Step.To
        assertEquals(deleted, last.text)
        reopened.seek(last.index)
        assertEquals(HomeHistory.Step.None, reopened.step(1, deleted))
        assertEquals(2, HomeSeed.fromText(deleted).pages.getValue(Screen.MAIN)["d.owl"])
    }

    @Test
    fun aMultiItemMoveInsideTheDebounceWindowIsOneUndoStepAcrossARestart() =
        runTest {
            val before = text(TilePage(listOf(tile("a.owl", 0), tile("b.owl", 1), tile("c.owl", 2))))
            val history = store()
            var shown = before
            val s = saves(history) { shown }
            s.create()
            shown = text(TilePage(listOf(tile("a.owl", 3), tile("b.owl", 1), tile("c.owl", 2))))
            s.save()
            advanceTimeBy(100)
            shown = text(TilePage(listOf(tile("a.owl", 3), tile("b.owl", 4), tile("c.owl", 2))))
            s.save()
            advanceTimeBy(100)
            shown = text(TilePage(listOf(tile("a.owl", 3), tile("b.owl", 4), tile("c.owl", 5))))
            s.save()
            advanceUntilIdle()
            val moved = shown
            assertEquals(listOf(contentOf(before), contentOf(moved)), history.list.map { it.digest })

            val back = history.step(-1, s.onDiskText()) as HomeHistory.Step.To
            assertEquals(before, back.text)
            assertTrue(s.replace(back.text))
            history.seek(back.index)
            shown = back.text
            assertEquals(before, homeFile.readText())

            val reopened = store()
            val afterRestart = saves(reopened) { shown }
            afterRestart.open()
            val forward = reopened.step(1, afterRestart.onDiskText()) as HomeHistory.Step.To
            assertEquals(moved, forward.text)
            assertTrue(afterRestart.replace(forward.text))
            reopened.seek(forward.index)
            assertEquals(moved, homeFile.readText())
        }

    @Test
    fun aPageDeletionInsideTheDebounceWindowIsOneUndoStepAcrossARestart() =
        runTest {
            val before = text(TilePage(listOf(tile("a.owl", 0))), TilePage(listOf(tile("c.owl", 0))), TilePage(listOf(tile("d.owl", 0))))
            val history = store()
            var shown = before
            val s = saves(history) { shown }
            s.create()
            shown = text(TilePage(listOf(tile("a.owl", 0))), TilePage(emptyList()), TilePage(listOf(tile("d.owl", 0))))
            s.save()
            advanceTimeBy(150)
            shown = text(TilePage(listOf(tile("a.owl", 0))), TilePage(listOf(tile("d.owl", 0))))
            s.save()
            advanceUntilIdle()
            val deleted = shown
            assertEquals(listOf(contentOf(before), contentOf(deleted)), history.list.map { it.digest })

            val back = history.step(-1, s.onDiskText()) as HomeHistory.Step.To
            assertEquals(before, back.text)
            assertTrue(s.replace(back.text))
            history.seek(back.index)
            shown = back.text

            val reopened = store()
            val afterRestart = saves(reopened) { shown }
            afterRestart.open()
            val forward = reopened.step(1, afterRestart.onDiskText()) as HomeHistory.Step.To
            assertEquals(deleted, forward.text)
            assertTrue(afterRestart.replace(forward.text))
            reopened.seek(forward.index)
            assertEquals(deleted, homeFile.readText())
        }

    @Test
    fun undoRightAfterAGestureTakesTheWholeGesture() =
        runTest {
            val before = text(TilePage(listOf(tile("a.owl", 0), tile("b.owl", 1))))
            val history = store()
            var shown = before
            val s = saves(history) { shown }
            s.create()
            shown = text(TilePage(listOf(tile("a.owl", 3), tile("b.owl", 1))))
            s.save()
            shown = text(TilePage(listOf(tile("a.owl", 3), tile("b.owl", 4))))
            s.save()
            assertTrue(s.flushNow())
            assertEquals(2, history.list.size)
            val back = history.step(-1, s.onDiskText()) as HomeHistory.Step.To
            assertEquals(before, back.text)
        }
}
