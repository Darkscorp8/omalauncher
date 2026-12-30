package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.random.Random

class HomeSeedRecordsTest {
    private fun reference(name: String, records: List<AppItem>) =
        when {
            listOf("app:", "linux:", "owl:", "shortcut:").any(name::startsWith) -> records.firstOrNull { it.key == name }
            '/' in name -> records.firstOrNull { it.key == "app:$name" }
            else -> records.firstOrNull { it.key.startsWith("app:") && it.profile == null && it.component?.substringBefore('/') == name }
        }

    @Test
    fun indexPreservesFirstRecordIdentityForEveryLegacyAndExplicitForm() {
        val random = Random(8437)
        repeat(100) {
            val names = listOf("", "a", "foo", "FOO", "abc:def", "app:x", "linux:foot", "owl:x", "shortcut:x", "p/.Main", "p/.Other", "p/.Main@10", "пакет/.Main", "/a", "a/b/c", "a/", "p")
            val records = List(random.nextInt(0, 150)) { i ->
                val key = listOf("", "app:", "linux:", "owl:", "shortcut:").random(random) + names.random(random)
                AppItem(key, "entry-$i", if (random.nextBoolean()) names.random(random) else null, if (random.nextBoolean()) null else 10L)
            }
            val index = HomeSeedRecords(records)
            for (name in names + records.flatMap { listOf(it.key, it.key.removePrefix("app:"), it.component.orEmpty()) }) {
                assertSame(name, reference(name, records), index.find(name))
            }
        }
    }

    @Test
    fun qualifiedDuplicateAndPersonalPackageAliasResolveIndependentlyAcrossScreens() {
        val work = AppItem("app:p/.Main@10", "Work", "p/.Main", profile = 10)
        val first = AppItem("app:p/.Main", "Personal1", "p/.Main")
        val duplicate = first.copy(label = "Duplicate")
        val other = AppItem("app:p/.Other", "Personal2", "p/.Other")
        val foot = AppItem("linux:foot", "Foot")
        val shortcut = AppItem("shortcut:c", "Shortcut")
        val records = listOf(work, first, duplicate, other, foot, shortcut)
        val main = HomeLayout(6, listOf(TilePage(listOf(
            FolderTile("Work", listOf("app:p/.Main@10", "p", "p/.Main", "missing")),
            StackTile("one", listOf(AppTile("linux:foot"), FolderTile("More", listOf("p/.Other", "shortcut:c")))),
        ))))
        val cover = HomeLayout(4, listOf(TilePage(listOf(AppTile("p"), AppTile("p/.Main@10"), AppTile("p/.Other"), AppTile("missing")))))
        val seed = HomeSeed.fromFile(HomeFile.Decoded(main, mapOf(Screen.COVER to cover), records, emptyList()))
        val folder = "folder:${work.key}"
        val stack = stackKey("one")
        assertEquals(listOf(
            SeedItem(work, 1, folder),
            SeedItem(first, 1, folder),
            SeedItem(foot, 1, stack = stack),
            SeedItem(other, 1, folder = "folder:${other.key}", stack = stack),
            SeedItem(shortcut, 1, folder = "folder:${other.key}", stack = stack),
        ), seed.items)
        assertEquals(mapOf(first.key to 1, work.key to 1, other.key to 1), seed.pages.getValue(Screen.COVER))
        assertEquals(2, seed.folders.size)
    }
}
