package dev.omalauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KitUsageTest {
    private val root = File("..").canonicalFile
    private val baselineFile = File("src/test/resources/kit-baseline.txt")

    @Test
    fun rawBuildingBlocksOnlyShrink() {
        val usages = KitUsage.scan(root)
        val counts = usages.mapValues { it.value.size }
        if (System.getenv("UPDATE_KIT_BASELINE") == "1") {
            baselineFile.writeText(KitBaseline.render(counts.filterValues { it > 0 }, baselineFile.readText()))
            return
        }
        val baseline = KitBaseline.parse(baselineFile.readText())
        val grown =
            counts.filter { (path, count) -> count > (baseline[path] ?: 0) }.map { (path, count) ->
                val listed = usages.getValue(path).joinToString("") { "\n    $path:${it.line}: ${it.block.label}, use ${it.block.kit}" }
                "$path: ${baseline[path] ?: 0} -> $count$listed"
            }
        assertTrue(GROWN + grown.joinToString("\n"), grown.isEmpty())
        val shrunk = baseline.filter { (path, count) -> (counts[path] ?: 0) < count }.keys
        assertTrue(SHRUNK + shrunk.joinToString("\n"), shrunk.isEmpty())
    }

    @Test
    fun baselineCommentsAreSkippedAndKept() {
        val text = "# data colour\n3 a/B.kt\n# canvas\n# second line\n1 c/D.kt\n"
        assertEquals(mapOf("a/B.kt" to 3, "c/D.kt" to 1), KitBaseline.parse(text))
        assertEquals(text, KitBaseline.render(mapOf("a/B.kt" to 3, "c/D.kt" to 1), text))
        assertEquals("# data colour\n2 a/B.kt\n", KitBaseline.render(mapOf("a/B.kt" to 2), text))
    }

    @Test
    fun countsEachRawBlock() {
        assertEquals(
            listOf(RawBlock.Bracket, RawBlock.Frame, RawBlock.Card, RawBlock.ChipOrSwitch),
            KitUsage.usages("BracketAction(\nModifier.frame(\n.card(\nprivate fun StoreChip(\n", inUi = false).map { it.block },
        )
    }

    @Test
    fun declarationsAreNotCounted() {
        assertEquals(
            emptyList<RawBlock>(),
            KitUsage.usages("fun BracketAction(\nfun Modifier.card(\nfun Modifier.frame(\nprivate fun Track(\n", inUi = false).map { it.block },
        )
    }

    @Test
    fun paletteCountsOnlyInUi() {
        assertEquals(listOf(RawBlock.Palette), KitUsage.usages("val c = Palette.accent\n", inUi = true).map { it.block })
        assertEquals(emptyList<RawBlock>(), KitUsage.usages("val c = Palette.accent\n", inUi = false).map { it.block })
    }

    @Test
    fun kitAndThemeAreNotCounted() {
        assertEquals(
            listOf(false, false, true, true),
            listOf(
                "app/src/main/kotlin/dev/omalauncher/ui/kit/Rows.kt",
                "app/src/main/kotlin/dev/omalauncher/theme/Style.kt",
                "app/src/main/kotlin/dev/omalauncher/ui/home/Home.kt",
                "app/src/foss/kotlin/dev/omalauncher/ui/Components.kt",
            ).map(KitUsage::isCounted),
        )
    }

    private companion object {
        const val GROWN =
            "Raw building blocks grew where a kit component belongs. Use the kit (ui/kit/): Button for BracketAction, " +
                "Surface for panels and popups, Group for cards and frames, Chip or Switch for chips and switches, and " +
                "UiLook plus Palette roles for colours that the kit does not draw yet. See AGENTS.md \"Build and test\".\n"
        const val SHRUNK =
            "Raw building blocks went away, good: lower the baseline with " +
                "UPDATE_KIT_BASELINE=1 ./gradlew :app:testFossDebugUnitTest --tests '*KitUsageTest*' --rerun\n"
    }
}

object KitBaseline {
    fun parse(text: String): Map<String, Int> =
        text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.associate { line ->
            val (count, path) = line.split(" ", limit = 2)
            path to count.toInt()
        }

    fun render(
        counts: Map<String, Int>,
        previous: String,
    ): String {
        val reasons = HashMap<String, List<String>>()
        var pending = emptyList<String>()
        for (line in previous.lines()) {
            when {
                line.startsWith("#") -> pending = pending + line
                line.isNotBlank() -> {
                    reasons[line.split(" ", limit = 2)[1]] = pending
                    pending = emptyList()
                }
            }
        }
        return counts.toSortedMap().entries.joinToString("") { (path, count) ->
            reasons[path].orEmpty().joinToString("") { "$it\n" } + "$count $path\n"
        }
    }
}

enum class RawBlock(val label: String, val kit: String, val pattern: Regex, val inUiOnly: Boolean = false) {
    Bracket("BracketAction(", "Button (ui/kit/Buttons.kt)", Regex("""(?<!fun )BracketAction\(""")),
    Frame(".frame(", "Surface (ui/kit/Surfaces.kt) for a panel, Group (ui/kit/Rows.kt) for rows", Regex("""(?<!fun Modifier)\.frame\(""")),
    Card(".card(", "Group (ui/kit/Rows.kt)", Regex("""(?<!fun Modifier)\.card\(""")),
    ChipOrSwitch("private fun ...Chip( or ...Switch(", "Chip or Switch (ui/kit/Choices.kt)", Regex("""private\s+fun\s+\w*(Chip|Switch)\(""")),
    Palette("Palette.<role>", "the kit component that draws the element, or a kit role through UiLook and Palette", Regex("""\bPalette\.\w+"""), inUiOnly = true),
}

object KitUsage {
    data class Usage(val line: Int, val block: RawBlock)

    private val sourceRoots = listOf("main", "foss", "play", "debug").map { "app/src/$it/kotlin/dev/omalauncher/" }

    fun isCounted(path: String): Boolean {
        val root = sourceRoots.firstOrNull { path.startsWith(it) } ?: return false
        val relative = path.removePrefix(root)
        return path.endsWith(".kt") && !relative.startsWith("ui/kit/") && !relative.startsWith("theme/")
    }

    fun scan(root: File): Map<String, List<Usage>> {
        val git = ProcessBuilder("git", "ls-files", "-z", "--cached", "--others", "--exclude-standard").directory(root).start()
        val paths = git.inputStream.bufferedReader().readText().split('\u0000').filter { it.isNotEmpty() }
        check(git.waitFor() == 0) { "git ls-files failed in $root" }
        return paths.filter { isCounted(it) && File(root, it).isFile }.associateWith { path ->
            val inUi = path.substringAfter("kotlin/dev/omalauncher/", "").startsWith("ui/")
            usages(File(root, path).readText(), inUi)
        }
    }

    fun usages(text: String, inUi: Boolean): List<Usage> =
        text.lines().withIndex().flatMap { (index, line) ->
            RawBlock.entries.filter { inUi || !it.inUiOnly }.flatMap { block ->
                block.pattern.findAll(line).map { Usage(index + 1, block) }
            }
        }
}
