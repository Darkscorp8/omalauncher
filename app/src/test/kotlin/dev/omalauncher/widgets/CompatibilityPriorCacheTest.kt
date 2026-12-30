package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.PriorCompatibility
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class CompatibilityPriorCacheTest {
    private fun entry(name: String, status: String = "OK", sha: String = "a") =
        JSONObject().put("name", name).put("status", status).put("compilerLevel", 31)
            .put("sourceSha256", sha).put("dependencies", JSONObject().put("a", "A").put("b", "B"))

    private fun report(vararg entries: JSONObject, padding: String = "") =
        JSONObject().put("v", 1).put("data", JSONObject().put("entries", JSONArray(entries.toList())).put("padding", padding)).toString()

    private fun snapshot(value: PriorCompatibility?) =
        value?.let { listOf(it.sourceSha256, it.ok, it.compiler, it.dependencyDigests.toMap()) }

    private fun verify(store: CompatibilityStore, vararg names: String) {
        for (name in names) {
            assertEquals(snapshot(store.priorOutcomes()[name]), snapshot(store.priorOutcome(name)))
        }
    }

    private fun fixture(action: (File, CompatibilityStore) -> Unit) {
        val root = createTempDirectory("compat-prior").toFile()
        try {
            val file = File(root, "compat.json")
            action(file, CompatibilityStore(file))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun repeatedLookupMatchesFreshReadAndDuplicateLastEntryWins() = fixture { file, store ->
        file.writeText(report(entry("a.owl"), entry("b.owl", "COMPILE_ERROR"), entry("a.owl", "REGRESSION", "c"), JSONObject()))
        repeat(20) { verify(store, "a.owl", "b.owl", "missing.owl") }
        assertEquals("c", store.priorOutcome("a.owl")?.sourceSha256)
        assertEquals(false, store.priorOutcome("a.owl")?.ok)
    }

    @Test
    fun exactTextChangeWithSameLengthAndMtimeIsSeen() = fixture { file, store ->
        file.writeText(report(entry("a.owl", sha = "a")))
        val length = file.length()
        val stamp = file.lastModified()
        assertEquals("a", store.priorOutcome("a.owl")?.sourceSha256)
        file.writeText(report(entry("a.owl", sha = "z")))
        file.setLastModified(stamp)
        assertEquals(length, file.length())
        assertEquals(stamp, file.lastModified())
        assertEquals("z", store.priorOutcome("a.owl")?.sourceSha256)
    }

    @Test
    fun missingMalformedAndOversizeContentsNeverReturnStaleResults() = fixture { file, store ->
        val text = report(entry("a.owl"))
        file.writeText(text)
        verify(store, "a.owl")
        file.delete()
        assertNull(store.priorOutcome("a.owl"))
        file.writeText("not a versioned JSON document")
        assertNull(store.priorOutcome("a.owl"))
        file.writeText(report(entry("a.owl", sha = "big"), padding = "x".repeat(300 * 1024)))
        verify(store, "a.owl", "missing")
        file.writeText(text)
        assertEquals("a", store.priorOutcome("a.owl")?.sourceSha256)
    }

    @Test
    fun callerMutationNeverAffectsThePrivateCache() = fixture { file, store ->
        file.writeText(report(entry("a.owl")))
        val first = store.priorOutcome("a.owl")!!
        (first.dependencyDigests as MutableMap)["a"] = "modified"
        verify(store, "a.owl")
        assertEquals("A", store.priorOutcome("a.owl")?.dependencyDigests?.get("a"))
    }

    @Test
    fun storeRecordReplacesTheCachedPrior() = fixture { file, store ->
        file.writeText(report(entry("a.owl")))
        verify(store, "a.owl")
        val other = File(file.parentFile, "other.json")
        other.writeText(report(entry("a.owl", "REGRESSION", "new")))
        store.record(CompatibilityStore(other).read()!!)
        verify(store, "a.owl")
        assertEquals("new", store.priorOutcome("a.owl")?.sourceSha256)
    }
}
