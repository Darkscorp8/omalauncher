package dev.omalauncher.backup

import dev.omalauncher.jobs.AlwaysAllowStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BackupCoverageTest {
    private val src = File("src")

    @Test
    fun alwaysAllowGrantsAreDeviceBoundAndNeverRestored() {
        val section = BackupSections.byId("agent-always-allow")
        assertEquals(Kind.DEVICE_BOUND, section?.kind)
        assertEquals(listOf(AlwaysAllowStore.FILE_NAME), section?.paths?.toList())
        assertFalse(RestoreTargets.allowed(Kind.DEVICE_BOUND, encrypted = true))
        assertFalse(RestoreTargets.allowed(Kind.DEVICE_BOUND, encrypted = false))
    }

    private data class Claim(
        val section: Section,
        val path: String,
    )

    private val claims = BackupSections.all.flatMap { section -> section.paths.map { Claim(section, it) } }

    @Test
    fun everyStoreTheAppWritesIsClaimedBySomeSection() {
        val unclaimed = stores().filter { store -> claims.none { covers(it.path, store) } }.sorted()
        assertTrue(
            "not claimed by a section in BackupSections: add it to a section (or declare it TRANSIENT) with its kind:\n" +
                unclaimed.joinToString("\n"),
            unclaimed.isEmpty(),
        )
    }

    @Test
    fun sectionsDoNotOverlap() {
        val problems = ArrayList<String>()
        for ((i, a) in claims.withIndex()) {
            for (b in claims.drop(i + 1)) {
                if (a.path == b.path) {
                    problems += "${a.section.id} and ${b.section.id} both claim ${a.path}"
                } else if (b.path.startsWith(a.path + "/")) {
                    unexcepted(b, a)?.let(problems::add)
                } else if (a.path.startsWith(b.path + "/")) {
                    unexcepted(a, b)?.let(problems::add)
                }
            }
        }
        assertTrue("overlapping sections:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun exceptionsLieInsideTheirSection() {
        val problems =
            BackupSections.all.flatMap { section ->
                section.except
                    .filterNot { e -> section.paths.any { p -> e == p || e.startsWith("$p/") } }
                    .map { "${section.id} excepts $it, which is outside its paths" }
            }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun sectionIdsAreUnique() {
        val repeated = BackupSections.all.groupBy { it.id }.filterValues { it.size > 1 }.keys
        assertTrue("repeated section ids: $repeated", repeated.isEmpty())
    }

    @Test
    fun keyKindsOnlyRefinePreferencesFiles() {
        val problems = BackupSections.all.filter { s -> s.keys.isNotEmpty() && s.paths.any { !it.startsWith("prefs/") } }.map { it.id }
        assertTrue("key kinds on a file that is not a preferences file: $problems", problems.isEmpty())
    }

    @Test
    fun theScanFindsTheStoresWeKnowAbout() {
        val found = stores()
        val known =
            listOf(
                "home",
                "widgets",
                "widget-state",
                "arch",
                "link",
                "voice",
                "voip-calls.json",
                "halloffame.txt",
                "launcher-managed.json",
                "managed.json",
                "prefs/launcher",
                "prefs/calls",
            )
        assertTrue("the scan found too little: missing ${known - found}", found.containsAll(known))
    }

    private fun unexcepted(
        inner: Claim,
        outer: Claim,
    ): String? =
        if (outer.section.except.any { inner.path == it || inner.path.startsWith("$it/") }) {
            null
        } else {
            "${inner.path} (${inner.section.id}) is inside ${outer.path} (${outer.section.id}), which does not except it"
        }

    private fun covers(
        path: String,
        store: String,
    ) = if (store.startsWith("prefs/")) path == store else path == store || path.startsWith("$store/")

    private fun stores(): Set<String> {
        val found = HashSet<String>()
        val files = sourceFiles()
        val texts = files.associateWith { it.readText() }
        val perFile = texts.mapValues { constants(it.value) }
        for (file in files) {
            val text = file.readText()
            fun resolve(identifier: String): String {
                val owner = identifier.substringBeforeLast('.', "")
                val name = identifier.substringAfterLast('.')
                val value =
                    if (owner.isEmpty()) {
                        perFile.getValue(file)[name] ?: singleValue(perFile.values, name)
                    } else {
                        singleValue(texts.filterValues { declares(it, owner) }.keys.map { perFile.getValue(it) }, name)
                    }
                return value ?: throw AssertionError("${file.path}: cannot resolve $identifier to a string")
            }
            for (match in PREFERENCES.findAll(text)) {
                val preferences = nameOf(match, ::resolve) ?: if (file.name == REGISTRY_OPENER) continue else throw AssertionError("${file.path}: unreadable preferences name")
                found += "prefs/$preferences"
            }
            for (match in FILES.findAll(text)) {
                val store = nameOf(match, ::resolve) ?: continue
                found += store.substringBefore('/')
            }
        }
        return found
    }

    private fun nameOf(
        match: MatchResult,
        resolve: (String) -> String,
    ): String? {
        match.groups[2]?.let { literal -> return TEMPLATE.replace(literal.value) { resolve(it.groupValues[1]) } }
        val identifier = match.groups[3]?.value ?: return null
        val last = identifier.substringAfterLast('.')
        if (last.first().isLowerCase()) return null
        return resolve(identifier)
    }

    private fun constants(text: String): Map<String, String> = CONSTANT.findAll(text).associate { it.groupValues[1] to it.groupValues[2] }

    private fun singleValue(
        scopes: Collection<Map<String, String>>,
        name: String,
    ): String? = scopes.mapNotNull { it[name] }.toSet().singleOrNull()

    private fun declares(
        text: String,
        owner: String,
    ) = Regex("""(class|object)\s+${Regex.escape(owner)}\b""").containsMatchIn(text)

    private fun sourceFiles(): List<File> =
        src.walkTopDown()
            .filter { f -> f.isFile && f.extension == "kt" && f.relativeTo(src).invariantSeparatorsPath.substringBefore('/') in SOURCE_SETS }
            .toList()

    private companion object {
        val SOURCE_SETS = setOf("main", "foss", "play", "debug")
        const val REGISTRY_OPENER = "BackupPreferences.kt"
        val PREFERENCES = Regex("""getSharedPreferences\(\s*("([^"]+)"|([\w.]+))""")
        val FILES = Regex("""filesDir\s*,\s*("([^"]+)"|([\w.]+))\s*[,)]""")
        val TEMPLATE = Regex("""\$\{?([A-Z_][A-Z0-9_]*)\}?""")
        val CONSTANT = Regex("""(?:val|var)\s+(\w+)\s*=\s*"([^"]+)"""")
    }
}
