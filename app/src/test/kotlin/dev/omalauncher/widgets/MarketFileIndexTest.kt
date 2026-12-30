package dev.omalauncher.widgets

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.Snapshot
import dev.omalauncher.widgets.market.CatalogEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.random.Random

class MarketFileIndexTest {
    private fun entry(id: String, source: String? = null, label: String = id) =
        CatalogEntry(id, label, "author", "1", "", "", "", "", null, emptyMap(), emptyList(), null, source = source)

    private fun record(id: String, file: String, source: String? = null, pages: List<String> = emptyList()) =
        Market.Installed(id, file, "1", emptyList(), emptyMap(), pages = pages.map { Market.PageFile(it, null) }, source = source)

    private fun verify(installed: Map<String, Market.Installed>, entries: List<CatalogEntry>, files: List<String>) {
        val index = MarketFileIndex(installed, entries)
        for (file in files) {
            assertEquals(file, installed.values.any { row -> row.files.any { it.file == file } }, index.installedFrom(file))
            assertEquals(file, installed.values.firstOrNull { row -> row.files.any { it.file == file } }?.source, index.sourceOf(file))
            assertSame(file, entries.firstOrNull { entry -> installed[entry.key]?.files?.any { it.file == file } == true }, index.entryFor(file))
        }
    }

    @Test
    fun catalogOrderAndInstalledOrderAreIndependentWithDuplicatesAndOrphans() {
        val a = record("author/a", "same.owl", pages = listOf("other.owl"))
        val b = record("author/b", "other.owl", source = "mirror.example", pages = listOf("same.owl"))
        val orphan = record("author/orphan", "orphan.owl", source = "old.example")
        val installed = linkedMapOf(a.key to a, b.key to b, orphan.key to orphan)
        val eb = entry(b.id, b.source)
        val ea = entry(a.id, a.source)
        val entries = listOf(eb, ea, eb.copy(name = "duplicate"), entry("author/missing"))
        val index = MarketFileIndex(installed, entries)
        assertNull(index.sourceOf("same.owl"))
        assertSame(eb, index.entryFor("same.owl"))
        assertEquals(true, index.installedFrom("orphan.owl"))
        assertNull(index.entryFor("orphan.owl"))
        verify(installed, entries, listOf("same.owl", "other.owl", "orphan.owl", "missing"))
    }

    @Test
    fun randomizedSnapshotsRetainFirstMatchesAcrossSourcesKeysAndPages() {
        val rng = Random(751)
        val files = List(50) { "f-$it.owl" }
        val sources = listOf(null, "mirror.a", "mirror.b")
        repeat(400) {
            val all = List(rng.nextInt(0, 120)) { i ->
                record("author/item${i%35}", files.random(rng), sources.random(rng), List(rng.nextInt(0, 5)) { files.random(rng) })
            }
            val installed = LinkedHashMap<String, Market.Installed>()
            for (row in all.shuffled(rng)) installed[row.key] = row
            val entries = List(rng.nextInt(0, 200)) { i -> entry("author/item${i%40}", sources.random(rng), "entry-$i") }
            verify(installed, entries, files + "missing.owl")
        }
    }

    @Test
    fun newComposeSnapshotRebuildUsesRenamedRemovedAndReorderedRecords() {
        val first = record("author/one", "one.owl", pages = listOf("page.owl"))
        val second = record("author/two", "two.owl", source = "other.example", pages = listOf("page.owl"))
        val map = mutableStateMapOf(first.key to first, second.key to second)
        val initialEntries = listOf(entry(first.id), entry(second.id, second.source))
        val before = map.toMap()
        val oldIndex = MarketFileIndex(before, initialEntries)
        Snapshot.withMutableSnapshot {
            map.remove(first.key)
            map[second.key] = second.copy(file = "renamed.owl", pages = listOf(Market.PageFile("one.owl", null)))
        }
        val after = map.toMap()
        verify(after, initialEntries.reversed(), listOf("one.owl", "two.owl", "renamed.owl", "page.owl"))
        assertEquals(true, oldIndex.installedFrom("page.owl"))
        val next = MarketFileIndex(after, initialEntries.reversed())
        assertEquals(false, next.installedFrom("page.owl"))
        assertEquals("other.example", next.sourceOf("one.owl"))
    }
}
