package dev.omalauncher.search

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class SearchTargetIndexTest {
    private data class App(val pkg: String, val activity: String, val profile: Long? = null, val label: String = activity) {
        val key get() = "$pkg/$activity@${profile ?: ""}"
    }

    private fun target(
        id: String,
        pkg: String? = id,
        kind: TargetKind = TargetKind.SEARCH,
        suggest: Boolean = true,
    ) = SearchTarget(id, id, kind, "https://example.com/{q}", null, pkg, null, listOf(id), emptyList(), suggest, "mine.toml")

    private class Fixture {
        var apps by mutableStateOf(emptyList<App>())
        var hidden by mutableStateOf(emptySet<String>())
        var targets by mutableStateOf(emptyList<SearchTarget>())
        var disabled by mutableStateOf(emptyList<String>())
        val scores = mutableStateMapOf<String, Double>()
        val reads = ArrayList<Pair<String, Long>>()
        var clockReads = 0
        var appReads = 0
        private val shown: List<App> by derivedStateOf { apps.filterNot { it.key in hidden } }
        val index = SearchTargetIndex(
            visibleApps = { appReads++; shown },
            primaryPackageOf = { it.pkg.takeIf { _ -> it.profile == null } },
            appUsageKey = { "a:${it.key}" },
            targets = { targets },
            disabled = { disabled },
            score = { key, at -> reads += key to at; scores[key] ?: 0.0 },
            clock = { ++clockReads; 1000L + clockReads },
        )

        fun ids(kind: TargetKind = TargetKind.SEARCH) = index.suggested[kind].orEmpty().map { it.id }
    }

    @Test
    fun visiblePrimaryActivityKeepsCurrentCatalogOrderAndNeverUsesAProfile() {
        val f = Fixture()
        val work = App("shop", "work", 12)
        val clone = App("shop", "clone", 13)
        val first = App("shop", "first")
        val next = App("shop", "next")
        val other = App("other", "main", 14)
        f.apps = listOf(work, clone, first, next, other)
        f.targets = listOf(target("shop"), target("other"))
        assertEquals(first, f.index.primaryApps["shop"])
        assertNull(f.index.primaryApps["other"])
        assertEquals(listOf("shop"), f.ids())

        f.hidden = setOf(first.key)
        assertEquals(next, f.index.primaryApps["shop"])
        f.hidden = setOf(first.key, next.key)
        assertFalse("shop" in f.index.primaryApps)
        assertTrue(f.ids().isEmpty())

        f.hidden = emptySet()
        f.apps = listOf(next, first, work, clone)
        assertEquals(next, f.index.primaryApps["shop"])
        assertEquals(listOf("shop"), f.ids())
        val localized = next.copy(label = "New language label")
        f.apps = listOf(localized, first, work, clone)
        assertEquals(localized, f.index.primaryApps["shop"])
    }

    @Test
    fun usageAndDisabledTargetsInvalidateTheRankedResultWithoutCatalogChanges() {
        val f = Fixture()
        val shop = App("shop", "main")
        val tube = App("tube", "main")
        f.apps = listOf(shop, tube)
        f.targets = listOf(target("shop"), target("tube"), target("web", null))
        assertEquals(listOf("shop", "tube", "web"), f.ids())

        f.scores["a:${tube.key}"] = 5.0
        assertEquals(listOf("tube", "shop", "web"), f.ids())
        f.scores[targetUsageKey(f.targets[2])] = 1.0
        assertEquals(listOf("web", "tube", "shop"), f.ids())
        f.disabled = listOf("tube")
        assertEquals(listOf("web", "shop"), f.ids())
        f.scores.clear()
        assertEquals(listOf("shop", "web"), f.ids())
        f.disabled = emptyList()
        f.targets = listOf(target("web", null), target("tube"), target("shop"))
        assertEquals(listOf("web", "tube", "shop"), f.ids())
    }

    @Test
    fun scoreIsReadOncePerEligibleTargetAndSharedAppWithOneClockAndNoWarmRecalculation() {
        val f = Fixture()
        val app = App("pkg", "second")
        f.apps = listOf(app)
        f.targets = listOf(target("a", "pkg"), target("b", "pkg"), target("off", "pkg"), target("web", null), target("not-installed", "absent"), target("not-suggested", "pkg", suggest = false))
        f.disabled = listOf("off")
        assertEquals(listOf("a", "b", "web"), f.ids())
        assertEquals(listOf("search-target:a", "a:${app.key}", "search-target:b", "search-target:web"), f.reads.map { it.first })
        assertEquals(setOf(1001L), f.reads.map { it.second }.toSet())
        assertEquals(1, f.clockReads)
        val appReads = f.appReads
        repeat(100) {
            assertEquals(app, f.index.primaryApps["pkg"])
            assertEquals(listOf("a", "b", "web"), f.ids())
        }
        assertEquals(4, f.reads.size)
        assertEquals(1, f.clockReads)
        assertEquals(appReads, f.appReads)
    }

    @Test
    fun actualShippedTargetsAndRandomizedTiesMatchTheFormerStableSortExactly() {
        val shipped = SearchTargets.load(listOf(SearchTargets.Source(SearchTargets.BUILT_IN_FILE, File("src/main/assets/search/builtin.toml").readText())))
        assertTrue(shipped.problems.isEmpty())
        val random = Random(652)
        repeat(100) {
            val targets = shipped.targets.shuffled(random)
            val installed = targets.mapNotNull { it.pkg }.filter { random.nextBoolean() }.toSet()
            val disabled = targets.filter { random.nextInt(4) == 0 }.map { it.id }
            val scores = targets.associate { it.id to random.nextInt(4).toDouble() }
            val expected = targets.filter { it.suggest && it.id !in disabled && it.reachable(installed::contains) }
                .sortedByDescending { scores.getValue(it.id) }
                .groupBy { it.kind }
                .toSortedMap()
            var calls = 0
            val actual = SearchTargets.suggested(targets, disabled, installed::contains) { calls++; scores.getValue(it.id) }
            assertEquals(expected, actual)
            assertEquals(expected.values.sumOf { it.size }, calls)
            assertEquals(expected.keys.toList(), actual.keys.toList())
        }
    }
}
