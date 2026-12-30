package dev.omalauncher.search

import dev.omalauncher.widgets.lang.LocaleSearchRules
import dev.omalauncher.widgets.lang.SearchCatalog
import dev.omalauncher.widgets.lang.TranslitRule
import dev.omalauncher.widgets.lang.firstRankedMatch
import dev.omalauncher.widgets.lang.rankMatches
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FileCatalogSnapshotTest {
    private val fileOrder = compareBy<IndexedFile> { it.name.length }.thenBy { it.name.lowercase() }
    private val names = listOf("Café", "now-playing", "Now Playing", "IMG_2025", "Телеграм", "Telegram", "Report", "Фото", "猫", "𝒜pp", "notes²", "!!!")
    private val queries = listOf("", "a", "cafe", "now playing", "now-playing", "img", "2025", "телеграм", "telegram", "ntktuhfv", "reprot", "фото", "猫", "𝒜pp", "!!!", "zzzzq")

    private fun files(count: Int): List<IndexedFile> {
        val random = Random(219)
        return List(count) { i ->
            IndexedFile("tree-${i % 3}", "doc-$i", names.random(random), "/folder/$i", i % 7 == 0)
        }
    }

    private fun fresh(files: List<IndexedFile>) = SearchCatalog(files, IndexedFile::name)

    private fun assertSameResults(expected: List<IndexedFile>, snapshot: FileCatalogSnapshot) {
        val direct = fresh(expected)
        for (q in queries) {
            assertEquals(rankMatches(direct, q), rankMatches(snapshot.catalog, q))
            assertEquals(firstRankedMatch(direct, q), firstRankedMatch(snapshot.catalog, q))
            for (limit in listOf(0, 1, 6, 12, 30)) {
                assertEquals(direct.bestMatches(q, limit, fileOrder) { it.tree != "tree-1" },
                    snapshot.catalog.bestMatches(q, limit, fileOrder) { it.tree != "tree-1" })
            }
        }
    }

    @Test fun identicalFilesReuseCatalogAcrossGenerationsAndPreserveCurrentMetadata() {
        val original = files(200)
        val first = FileCatalogSnapshot.build(-1, original, null) {}
        var checks = 0
        val rebuilt = FileCatalogSnapshot.build(17, original.map { it.copy() }, first) { checks++ }
        assertSame(first.catalog, rebuilt.catalog)
        assertEquals(17, rebuilt.generation)
        assertTrue(checks >= original.size)
        assertSameResults(original, rebuilt)
    }

    @Test fun changedNamesPathsTreesMetadataAndOrderMatchFullRebuildIncludingDuplicates() {
        val original = files(250) + IndexedFile("tree-1", "same", "Café", "/one", false) + IndexedFile("tree-2", "same", "Café", "/two", true)
        val first = FileCatalogSnapshot.build(0, original, null) {}
        val changed = original.mapIndexed { i, file ->
            when (i % 9) {
                0 -> file.copy(name = "renamed Café")
                1 -> file.copy(tree = "tree-2", path = "/moved/$i")
                2 -> file.copy(docId = "new-doc-$i", isDir = !file.isDir)
                else -> file.copy()
            }
        }.reversed().dropLast(7) + original[3].copy(path = "/duplicate")
        val second = FileCatalogSnapshot.build(1, changed, first) {}
        assertNotSame(first.catalog, second.catalog)
        assertSameResults(changed, second)
        assertSameResults(original, first)
        val small = changed.take(2)
        val fallback = FileCatalogSnapshot.build(2, small, second) {}
        assertSameResults(small, fallback)
        val empty = FileCatalogSnapshot.build(3, emptyList(), fallback) {}
        assertSameResults(emptyList(), empty)
    }

    @Test fun externalMutationOfInputListDoesNotCorruptAcceptedSnapshot() {
        val input = files(40).toMutableList()
        val original = input.toList()
        val accepted = FileCatalogSnapshot.build(1, input, null) {}
        input[0] = input[0].copy(name = "new name")
        input.removeAt(input.lastIndex)
        assertSameResults(original, accepted)
        val next = FileCatalogSnapshot.build(2, input, accepted) {}
        assertNotSame(accepted.catalog, next.catalog)
        assertSameResults(input, next)
    }

    @Test fun cancellationDuringEqualityOrRebuildDoesNotPublishPartialCatalog() {
        val original = files(120)
        val accepted = FileCatalogSnapshot.build(1, original, null) {}
        for (next in listOf(original.map { it.copy() }, original.map { it.copy(name = it.name + " new") })) {
            var checks = 0
            val cancelled = runCatching {
                FileCatalogSnapshot.build(2, next, accepted) {
                    if (++checks == 30) throw CancellationException("test")
                }
            }.exceptionOrNull()
            assertTrue(cancelled is CancellationException)
            assertSameResults(original, accepted)
        }
    }

    @Test fun equalFilesDoNotReuseCatalogAfterLocaleRulesChange() {
        val source = "zzstage14tokenq"
        val variant = "zzstage14variantq"
        val data = listOf(IndexedFile("tree-1", "doc", source, "/one", false))
        val before = FileCatalogSnapshot.build(0, data, null) {}
        assertTrue(rankMatches(before.catalog, variant).isEmpty())
        LocaleSearchRules.registerTranslit(object : TranslitRule {
            override val id = "file-catalog-stage14-test-rule"
            override fun variants(folded: String): List<String> = if (folded == source) listOf(variant) else emptyList()
        })
        val next = FileCatalogSnapshot.build(1, data, before) {}
        assertNotSame(before.catalog, next.catalog)
        assertEquals(rankMatches(fresh(data), variant), rankMatches(next.catalog, variant))
        assertEquals(400, rankMatches(next.catalog, variant).single().second)
    }
}
