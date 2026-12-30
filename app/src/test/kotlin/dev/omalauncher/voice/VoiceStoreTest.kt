package dev.omalauncher.voice

import dev.omalauncher.voice.VoiceSession.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class VoiceStoreTest {
    @get:Rule val temp = TemporaryFolder()

    private val dir by lazy { File(temp.root, "voice") }
    private val store by lazy { VoiceStore(dir) }

    private fun settingsFrom(text: String): VoiceStore.Settings {
        dir.mkdirs()
        File(dir, "settings.json").writeText(text)
        return store.settings()
    }

    @Test fun settingsComeBackAsSaved() {
        assertEquals(VoiceStore.Settings(), store.settings())
        val changed = VoiceStore.Settings("codex", approveAll = true, typing = true, "de", "anna", 1.5f, 2_000L, homeBubble = false)
        store.save(changed)
        store.awaitWrites()
        assertEquals(changed, store.settings())
    }

    @Test fun settingsOfOlderVersionsAndBrokenOnes() {
        assertEquals("de", settingsFrom("""{"language":"deu"}""").language)
        assertEquals(VoiceStore.Settings(agent = "claude"), settingsFrom("""{"agent":"claude","rate":9,"sendAfter":1234}"""))
        assertEquals(VoiceStore.Settings(), settingsFrom("{\"agent\":"))
    }

    @Test fun eachAgentHasItsOwnConversation() {
        val talk = listOf(Entry("you", "hi"), Entry("agent", "hello"))
        store.saveTranscript("claude", talk)
        store.saveSession("claude", "s1", busy = true)
        store.awaitWrites()
        assertEquals(talk, store.transcript("claude"))
        assertEquals("s1", store.session("claude")?.id)
        assertTrue(store.session("claude")!!.busy)
        assertEquals(emptyList<Entry>(), store.transcript("codex"))
        assertNull(store.session("codex"))
        store.dropSession("claude")
        store.awaitWrites()
        assertNull(store.session("claude"))
    }

    @Test fun onlyTheLastLinesAreKept() {
        val lines = List(VoiceStore.MAX_LINES + 5) { Entry("you", "$it") }
        store.saveTranscript("claude", lines)
        store.awaitWrites()
        assertEquals(lines.drop(5), store.transcript("claude"))
    }

    @Test fun thePreviousConversationIsReadAfterItsWritten() {
        assertNull(store.previous("claude"))
        store.savePrevious("claude", VoiceStore.Previous("s0", listOf(Entry("you", "before"))))
        val previous = store.previous("claude")!!
        assertEquals("s0", previous.id)
        assertEquals(listOf(Entry("you", "before")), previous.transcript)
        assertTrue(store.hasPrevious("claude"))
        store.dropPrevious("claude")
        store.awaitWrites()
        assertFalse(store.hasPrevious("claude"))
    }

    @Test fun oldImagesMakeRoom() {
        val source = temp.newFile("shot.PNG").apply { writeText("png") }
        val kept = List(VoiceStore.MAX_IMAGES + 3) { store.keepImage(source)!! }
        assertEquals("png", kept.last().extension)
        assertEquals(kept.takeLast(VoiceStore.MAX_IMAGES), kept.filter { it.isFile })
        assertNull(store.keepImage(File(temp.root, "gone.png")))
    }

    @Test fun deferredTranscriptSnapshotsAreTakenBeforeReturningAndWriterOrderIsPreserved() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val seen = AtomicReference<List<Entry>>()
        val seenSession = AtomicReference<String?>()
        store.afterWrites {
            entered.countDown()
            release.await()
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val live = MutableList(VoiceStore.MAX_LINES + 5) { Entry("you", "line $it") }
            val first = live.takeLast(VoiceStore.MAX_LINES)
            store.saveTranscript("codex", live)
            store.saveSession("codex", "first", busy = true)
            store.afterWrites {
                seen.set(store.transcript("codex"))
                seenSession.set(store.session("codex")?.id)
            }
            live.clear()
            live += Entry("agent", "second")
            store.saveTranscript("codex", live)
            store.savePrevious("codex", VoiceStore.Previous("previous", live))
            live[0] = Entry("agent", "changed after enqueue")
            store.dropSession("codex")
            release.countDown()
            store.awaitWrites()
            assertEquals(first, seen.get())
            assertEquals("first", seenSession.get())
            assertEquals(listOf(Entry("agent", "second")), store.transcript("codex"))
            assertEquals(listOf(Entry("agent", "second")), store.previous("codex")!!.transcript)
            assertEquals("previous", store.previous("codex")!!.id)
            assertNull(store.session("codex"))
            store.dropPrevious("codex")
            store.awaitWrites()
            assertNull(store.previous("codex"))
        } finally {
            release.countDown()
        }
    }

    @Test fun largeTranscriptAndPreviousFilesKeepOriginalSerializedBytes() {
        val lines = List(VoiceStore.MAX_LINES + 3) { i -> Entry(if (i % 2 == 0) "agent" else "you", "line $i: 猫🙂 <tag> \"\\ \n".repeat(100)) }
        val expected = VoiceFiles.encode(org.json.JSONArray(lines.takeLast(VoiceStore.MAX_LINES).map { json("who" to it.who, "text" to it.text) })).toByteArray()
        store.saveTranscript("codex", lines)
        store.savePrevious("codex", VoiceStore.Previous("old", lines))
        store.awaitWrites()
        org.junit.Assert.assertArrayEquals(expected, File(dir, "transcript-codex.json").readBytes())
        org.junit.Assert.assertArrayEquals(expected, File(dir, "previous-transcript-codex.json").readBytes())
        assertEquals(lines.takeLast(VoiceStore.MAX_LINES), store.transcript("codex"))
        assertEquals(lines.takeLast(VoiceStore.MAX_LINES), store.previous("codex")!!.transcript)
    }
}
