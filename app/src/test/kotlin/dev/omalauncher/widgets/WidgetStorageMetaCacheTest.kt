package dev.omalauncher.widgets

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WidgetStorageMetaCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test fun exactTextIdentityAndNamespaceAreRequiredForReuse() {
        val cache = ExactMetaCache<Any>(maxEntries = 2, maxChars = 10)
        val a = File("scope-a/meta.json")
        val b = File("scope-b/meta.json")
        val c = File("scope-c/meta.json")
        var parses = 0
        fun read(file: File, raw: String) = cache.get(file, raw) { parses++; Any() }
        val original = read(a, "Aa")!!
        assertSame(original, read(a, "Aa"))
        assertEquals(1, parses)
        assertEquals("Aa".hashCode(), "BB".hashCode())
        assertFalse(original === read(a, "BB"))
        assertFalse(read(a, "BB") === read(b, "BB"))
        assertEquals(3, parses)
        read(a, "BB")
        read(c, "CC")
        read(b, "BB")
        assertEquals(5, parses)
        cache.forget(b)
        read(b, "BB")
        assertEquals(6, parses)
        read(c, "x".repeat(11))
        read(c, "x".repeat(11))
        assertEquals(8, parses)
    }

    @Test fun invalidDataIsNeverCachedOrReturnedAsOldMetadata() {
        val cache = ExactMetaCache<Any>()
        val file = File("meta.json")
        val original = Any()
        assertSame(original, cache.get(file, "valid") { original })
        assertNull(cache.get(file, "broken") { null })
        assertNull(cache.get(file, "broken") { null })
        val restored = Any()
        assertSame(restored, cache.get(file, "valid") { restored })
    }

    @Test fun actualReadListAndInspectObserveSameLengthExternalEditAndDeletion() = runBlocking {
        val root = tmp.newFolder()
        val store = WidgetStorage(root)
        assertTrue(store.write("owner", "aa", "one", isJson = false).ok)
        val meta = File(root, "${WidgetStorage.DURABLE_DIR}/owner/meta.json")
        assertEquals("one", store.read("owner", "aa").text)
        assertEquals(listOf("aa"), store.listKeys("owner").keys)
        assertEquals(listOf("aa"), store.inspect("owner").durableKeys)
        val original = meta.readText()
        val modified = original.replace("\"key\":\"aa\"", "\"key\":\"bb\"")
        assertFalse(original == modified)
        assertEquals(original.length, modified.length)
        val timestamp = meta.lastModified()
        meta.writeText(modified)
        assertTrue(meta.setLastModified(timestamp))
        assertEquals(timestamp, meta.lastModified())
        assertEquals(WidgetStorage.STATUS_MISSING, store.read("owner", "aa").status)
        assertEquals(listOf("bb"), store.listKeys("owner").keys)
        assertEquals(listOf("bb"), store.inspect("owner").durableKeys)
        assertEquals("one", store.read("owner", "bb").text)
        val bad = modified.replace("\"widgetId\":\"owner\"", "\"widgetId\":\"other\"")
        assertEquals(modified.length, bad.length)
        assertFalse(modified == bad)
        meta.writeText(bad)
        assertEquals(WidgetStorage.STATUS_CORRUPT, store.read("owner", "bb").status)
        assertEquals(WidgetStorage.STATUS_CORRUPT, store.listKeys("owner").status)
        assertTrue(meta.delete())
        assertEquals(WidgetStorage.STATUS_MISSING, store.read("owner", "bb").status)
        assertTrue(store.inspect("owner").durableKeys.isEmpty())
        meta.writeText(original)
        assertEquals("one", store.read("owner", "aa").text)
    }

    @Test fun actualUpdatesClearAndPermissionChangesKeepScopeIsolated() = runBlocking {
        val granted = mutableSetOf("a", "b")
        val store = WidgetStorage(tmp.newFolder(), isGranted = { it in granted })
        val cache = WidgetStorage.Scope.CACHE
        assertEquals(1L, store.write("a", "key", "durable", isJson = false).version)
        assertTrue(store.write("a", "key", "cached", isJson = false, scope = cache).ok)
        assertTrue(store.write("b", "key", "other", isJson = false).ok)
        assertEquals("durable", store.read("a", "key").text)
        assertEquals("cached", store.read("a", "key", cache).text)
        assertEquals("other", store.read("b", "key").text)
        granted.remove("a")
        assertEquals(WidgetStorage.STATUS_DENIED, store.read("a", "key").status)
        assertEquals(WidgetStorage.STATUS_DENIED, store.listKeys("a").status)
        assertEquals("other", store.read("b", "key").text)
        granted.add("a")
        assertEquals(2L, store.write("a", "key", "next", isJson = false, expectedVersion = 1L).version)
        assertEquals(WidgetStorage.STATUS_CONFLICT, store.write("a", "key", "old", isJson = false, expectedVersion = 1L).status)
        assertEquals("next", store.read("a", "key").text)
        store.clearCache("a")
        assertEquals(WidgetStorage.STATUS_MISSING, store.read("a", "key", cache).status)
        assertTrue(store.delete("a", "key").ok)
        assertEquals(WidgetStorage.STATUS_MISSING, store.read("a", "key").status)
        assertEquals("other", store.read("b", "key").text)
        store.removeNamespace("a")
        assertTrue(store.inspect("a").durableKeys.isEmpty())
    }
}
