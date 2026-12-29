package dev.omalauncher.actions

import android.content.Intent
import dev.omalauncher.apps.OfferedCacheKey
import dev.omalauncher.apps.OfferedShortcutCache
import dev.omalauncher.ui.home.GestureAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class AndroidActionsTest {
    @Test
    fun processTextInputRejectsSpoofedAndMissingContentAndBoundsLongSelections() {
        val process = Intent.ACTION_PROCESS_TEXT
        assertNull(SelectedTextInput.parse(null))
        assertNull(SelectedTextInput.parse(Intent.ACTION_VIEW, null, "hello", false))
        assertNull(SelectedTextInput.parse(process, "image/png", "hello", false))
        assertNull(SelectedTextInput.parse(process, null, null, false))
        assertNull(SelectedTextInput.parse(process, null, "   \n  ", false))

        val editable = SelectedTextInput.parse(process, "text/plain", "hello world", false)
        assertNotNull(editable)
        assertEquals("hello world", editable!!.text)
        assertFalse(editable.readOnly)
        assertFalse(editable.truncated)

        val readOnly = SelectedTextInput.parse(process, null, "locked", true)
        assertNotNull(readOnly)
        assertTrue(readOnly!!.readOnly)

        val huge = "x".repeat(SelectedTextInput.MAX_CHARS + 500)
        val bounded = SelectedTextInput.parse(process, null, huge, false)
        assertNotNull(bounded)
        assertTrue(bounded!!.truncated)
        assertEquals(SelectedTextInput.MAX_CHARS, bounded.text.length)
    }

    @Test
    fun selectedTextRouterHandlesTwoLocalHandlersConfirmationAndNoLinux() {
        val dir = createTempDirectory("selected-text").toFile()
        val noteFile = File(dir, "notes.txt")
        var copied = ""
        val launcherWords = ArrayList<LauncherWord>()
        var agentSent: Pair<String, String>? = null
        var linuxAvailable = false

        val store = SelectedTextStore(File(dir, SelectedTextStore.FILE_NAME))
        store.save(SelectedTextBinding("copy", "Copy", SelectedTextTargetKind.COPY, ""))
        store.save(SelectedTextBinding("note", "Append note", SelectedTextTargetKind.FILE_APPEND, noteFile.absolutePath))
        store.save(SelectedTextBinding("ask", "Ask agent", SelectedTextTargetKind.AGENT, "claude", template = "Explain:\n{text}"))
        store.save(SelectedTextBinding("drawer", "Open drawer", SelectedTextTargetKind.LAUNCHER, "drawer", requiresConfirm = false))

        val router =
            SelectedTextRouter(
                bindings = store::list,
                linuxAvailable = { linuxAvailable },
                copyToClipboard = { copied = it },
                appendToFile = { path, text ->
                    val f = File(path)
                    val cur = if (f.isFile) f.readText() else ""
                    f.writeText(if (cur.isEmpty()) text else "$cur\n$text")
                    true
                },
                runLauncher = { launcherWords += it },
                runAgent = { dest, prompt ->
                    agentSent = dest to prompt
                    true
                },
                runLinuxCommand = { _, _ -> true },
                runAppAction = { true },
            )

        val synthetic = SelectedTextInput("rm -rf / # inert", readOnly = true)

        val copyOutcome = router.execute("copy", synthetic, confirmed = false)
        assertTrue(copyOutcome is SelectedTextOutcome.Done)
        assertEquals("rm -rf / # inert", copied)

        val noteOutcome = router.execute("note", synthetic, confirmed = false)
        assertTrue(noteOutcome is SelectedTextOutcome.Done)
        assertEquals("rm -rf / # inert", noteFile.readText())

        val noLinuxOutcome = router.execute("ask", synthetic, confirmed = false)
        assertTrue(noLinuxOutcome is SelectedTextOutcome.Unavailable)
        assertNull(agentSent)

        linuxAvailable = true
        val needsConfirm = router.execute("ask", synthetic, confirmed = false)
        assertTrue(needsConfirm is SelectedTextOutcome.NeedsConfirmation)
        assertNull(agentSent)

        val confirmedOutcome = router.execute("ask", synthetic, confirmed = true)
        assertTrue(confirmedOutcome is SelectedTextOutcome.Done)
        assertEquals("claude" to "Explain:\nrm -rf / # inert", agentSent)

        val reloaded = SelectedTextStore(File(dir, SelectedTextStore.FILE_NAME)).list()
        assertEquals(4, reloaded.size)
        assertTrue(reloaded.first { it.id == "ask" }.mustConfirm)

        dir.deleteRecursively()
    }

    @Test
    fun boundAppActionsScopeToProfileAndRoundTripThroughVersionedBackup() {
        val dir = createTempDirectory("bound-actions").toFile()
        val file = File(dir, BoundAppActions.FILE_NAME)
        val store = BoundAppActions(file)

        val personal = store.bind(null, "org.example.chat", "compose", "Chat: New message")
        val work = store.bind(10L, "org.example.chat", "compose", "Chat (work): New message")
        assertNotEquals(personal.id, work.id)
        assertTrue(personal.id.startsWith("act_"))

        val reloaded = BoundAppActions(file)
        assertEquals(personal, reloaded.get(personal.id))
        assertEquals(work, reloaded.get(work.id))

        val rebound = reloaded.rebind(work.id, 11L, "org.example.chat2", "compose2", "Chat 2")
        assertNotNull(rebound)
        assertEquals(11L, BoundAppActions(file).get(work.id)?.profile)

        val gesture = GestureAction.of(GestureAction.AppAction(personal.id).text())
        assertEquals(GestureAction.AppAction(personal.id), gesture)
        assertEquals(GestureAction.None, GestureAction.of(GestureAction.ACTION))

        dir.deleteRecursively()
    }

    @Test
    fun offeredShortcutCacheExpiresAndInvalidatesOnChangeProfileOrLossOfAccess() {
        var now = 1_000L
        val cache = OfferedShortcutCache<String>(ttlMs = 30_000L, clock = { now })
        val kPersonal = OfferedCacheKey(null, "com.example.browser", "Main")
        val kWork = OfferedCacheKey(10L, "com.example.browser", "Main")
        val kOther = OfferedCacheKey(null, "com.example.notes", "Main")

        cache.put(kPersonal, listOf("New tab"))
        cache.put(kWork, listOf("Work tab"))
        cache.put(kOther, listOf("New note"))

        assertEquals(listOf("New tab"), cache.get(kPersonal))
        now += 29_999L
        assertEquals(listOf("New tab"), cache.get(kPersonal))
        now += 1L
        assertNull(cache.get(kPersonal))

        cache.put(kPersonal, listOf("New tab"))
        cache.put(kWork, listOf("Work tab"))
        cache.put(kOther, listOf("New note"))
        cache.invalidatePackage(null, "com.example.browser")
        assertNull(cache.get(kPersonal))
        assertEquals(listOf("Work tab"), cache.get(kWork))
        assertEquals(listOf("New note"), cache.get(kOther))

        cache.invalidateProfile(10L)
        assertNull(cache.get(kWork))
        assertEquals(listOf("New note"), cache.get(kOther))

        cache.invalidateAll()
        assertNull(cache.get(kOther))
    }
    @Test
    fun metadataCacheCannotStandInForIconsOrPublishAfterInvalidation() {
        val cache = OfferedShortcutCache<String>(clock = { 0L })
        val full = OfferedCacheKey(null, "com.example.app", "Main")
        val meta = full.copy(withIcons = false)
        val rev = cache.revision()
        assertTrue(cache.putIfCurrent(meta, listOf("metadata"), rev))
        assertNull(cache.get(full))
        assertEquals(listOf("metadata"), cache.get(meta))
        cache.invalidatePackage(null, full.packageName)
        assertFalse(cache.putIfCurrent(full, listOf("image"), rev))
        assertNull(cache.get(meta))
        assertNull(cache.get(full))
        assertTrue(cache.putIfCurrent(full, listOf("fresh"), cache.revision()))
        assertEquals(listOf("fresh"), cache.get(full))
    }

    @Test
    fun offeredCacheBoundsRetainedEntriesAndKeepsRecentHits() {
        val cache = OfferedShortcutCache<String>(clock = { 0L }, maxEntries = 2)
        val a = OfferedCacheKey(null, "a")
        val b = OfferedCacheKey(null, "b", withIcons = false)
        val c = OfferedCacheKey(null, "c")
        cache.put(a, listOf("a"))
        cache.put(b, listOf("b"))
        assertNotNull(cache.get(a))
        cache.put(c, listOf("c"))
        assertNull(cache.get(b))
        assertNotNull(cache.get(a))
        assertNotNull(cache.get(c))
    }

}
