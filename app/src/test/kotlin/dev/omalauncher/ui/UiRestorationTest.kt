package dev.omalauncher.ui

import dev.omalauncher.system.FocusRegistry
import dev.omalauncher.system.InMemoryDrafts
import dev.omalauncher.system.RestoreEnvironment
import dev.omalauncher.system.RestoredDestination
import dev.omalauncher.system.ScrollAnchor
import dev.omalauncher.system.SurfaceKind
import dev.omalauncher.system.TextSelectionSnapshot
import dev.omalauncher.system.UiDestination
import dev.omalauncher.system.UiRestorer
import dev.omalauncher.system.UiSnapshot
import dev.omalauncher.system.UiSnapshotStore
import dev.omalauncher.system.WidgetTarget
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UiRestorationTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun queuedSnapshotsCoalesceAndClearWinsOverOlderSaves() {
        val store = UiSnapshotStore(File(temp.root, UiSnapshotStore.FILE_NAME))
        val queue = ArrayDeque<Runnable>()
        val writer = dev.omalauncher.system.UiSnapshotWriter(store, { queue.addLast(it) }) { throw it }
        writer.save(UiSnapshot(page = 1))
        writer.save(UiSnapshot(page = 2))
        assertNull(store.load())
        assertEquals(2, writer.load()?.page)
        queue.removeFirst().run()
        assertEquals(2, store.load()?.page)
        writer.save(UiSnapshot(page = 2, updatedAtMs = 3))
        assertTrue(queue.isEmpty())
        writer.save(UiSnapshot(page = 3))
        writer.clear()
        assertNull(writer.load())
        queue.removeFirst().run()
        assertNull(store.load())
        assertTrue(queue.isEmpty())
    }

    @Test
    fun versionedSnapshotRoundTripsEligibleFieldsAndExcludesCommandTextOnHome() {
        var now = 1_000L
        val file = File(temp.root, UiSnapshotStore.FILE_NAME)
        val store = UiSnapshotStore(file) { now }

        val drawerSnap =
            UiSnapshot(
                destination = UiDestination.DRAWER,
                page = 3,
                drawerQuery = "term",
                drawerSelection = TextSelectionSnapshot(1, 4),
                scroll = ScrollAnchor(key = "app:foot", index = 5, offset = 12),
                focusSurface = SurfaceKind.TEXT_FIELD,
            )
        store.save(drawerSnap)

        val loaded = store.load()
        assertNotNull(loaded)
        assertEquals(UiDestination.DRAWER, loaded!!.destination)
        assertEquals(3, loaded.page)
        assertEquals("term", loaded.drawerQuery)
        assertEquals(TextSelectionSnapshot(1, 4), loaded.drawerSelection)
        assertEquals(ScrollAnchor("app:foot", 5, 12), loaded.scroll)
        assertEquals(SurfaceKind.TEXT_FIELD, loaded.focusSurface)
        assertEquals(1_000L, loaded.updatedAtMs)

        now = 2_000L
        store.save(
            UiSnapshot(
                destination = UiDestination.HOME,
                page = 2,
                widgetId = "should-be-cleared",
                drawerQuery = "secret agent command",
                drawerSelection = TextSelectionSnapshot(0, 6),
            ),
        )
        val homeLoaded = store.load()!!
        assertEquals(UiDestination.HOME, homeLoaded.destination)
        assertEquals(2, homeLoaded.page)
        assertNull(homeLoaded.widgetId)
        assertEquals("", homeLoaded.drawerQuery)
        assertNull(homeLoaded.drawerSelection)

        store.clear()
        assertNull(store.load())
    }

    @Test
    fun incompatibleOrCorruptSnapshotIsIgnored() {
        val file = File(temp.root, UiSnapshotStore.FILE_NAME)
        val store = UiSnapshotStore(file)

        file.writeText("{not valid json")
        assertNull(store.load())

        file.writeText(Versioned.write(UiSnapshotStore.VERSION + 1, JSONObject().put("destination", "HOME")))
        assertNull(store.load())

        file.writeText(Versioned.write(UiSnapshotStore.VERSION, JSONObject().put("destination", "UNKNOWN_SCREEN")))
        assertNull(store.load())
    }

    @Test
    fun inMemoryDraftsExpireAndClearOnDismissal() {
        var now = 10_000L
        val drafts = InMemoryDrafts(clock = { now }, ttlMs = 5_000L)

        drafts.savePromptDraft("rm -rf /tmp/test", 3, 5)
        assertEquals("rm -rf /tmp/test", drafts.peekPromptDraft()?.text)
        assertEquals(3, drafts.peekPromptDraft()?.selectionStart)

        now = 16_000L
        assertNull(drafts.peekPromptDraft())

        drafts.saveEditorDraft("/root/secret.txt", "unsaved", 1, 4, 120, "saved")
        val taken = drafts.takeEditorDraft("/root/secret.txt")
        assertNotNull(taken)
        assertEquals("unsaved", taken!!.text)
        assertEquals(120, taken.scrollValue)
        assertNull(drafts.takeEditorDraft("/root/secret.txt"))

        drafts.savePromptDraft("hello", 0, 5)
        drafts.clearPromptDraft()
        assertNull(drafts.peekPromptDraft())
    }

    @Test
    fun restorerResolvesMissingWidgetsAndRemovedPagesToSafeParent() {
        val env =
            RestoreEnvironment(
                pages = listOf(1, 2),
                homePage = 1,
                widgets =
                    listOf(
                        WidgetTarget(id = "wid-1", fileName = "renamed.owl", hasScreen = true, canQuickView = false, page = 2),
                        WidgetTarget(id = "wid-2", fileName = "panel.owl", isPanel = true, page = 1),
                    ),
            )

        val resolvedRenamed =
            UiRestorer.resolve(
                UiSnapshot(destination = UiDestination.WIDGET_SCREEN, page = 2, widgetId = "wid-1"),
                env,
            )
        assertEquals(RestoredDestination.WidgetScreen(2, "renamed.owl", "wid-1"), resolvedRenamed)

        val resolvedMissingWidget =
            UiRestorer.resolve(
                UiSnapshot(destination = UiDestination.WIDGET_SCREEN, page = 9, widgetId = "gone"),
                env,
            )
        assertEquals(RestoredDestination.Home(1), resolvedMissingWidget)

        val resolvedFallbackFromQuickView =
            UiRestorer.resolve(
                UiSnapshot(destination = UiDestination.QUICK_VIEW, page = 2, widgetId = "wid-1"),
                env,
            )
        assertEquals(RestoredDestination.WidgetScreen(2, "renamed.owl", "wid-1"), resolvedFallbackFromQuickView)

        val resolvedPanel =
            UiRestorer.resolve(
                UiSnapshot(destination = UiDestination.PULLED_PANEL, page = 1, widgetId = "wid-2"),
                env,
            )
        assertEquals(RestoredDestination.PulledPanel(1, "panel.owl", "wid-2"), resolvedPanel)

        val resolvedConnections =
            UiRestorer.resolve(
                UiSnapshot(destination = UiDestination.WIDGET_CONNECTIONS, page = 1, widgetId = "wid-2"),
                env,
            )
        assertEquals(RestoredDestination.Connections(1, "panel.owl", "wid-2"), resolvedConnections)
    }

    @Test
    fun focusRestorationChecksOwnerExistenceAndEligibility() {
        val registry = FocusRegistry()
        val scopeId = Any()
        val scope = registry.scope(scopeId, displayId = 0)
        var eligible = true
        scope.recordTarget(
            id = "drawer-input",
            kind = SurfaceKind.TEXT_FIELD,
            isEligible = { eligible },
            requestFocus = { true },
        )

        val snap = UiSnapshot(destination = UiDestination.DRAWER, page = 1, focusSurface = SurfaceKind.TEXT_FIELD)
        val drawerDest = RestoredDestination.Drawer(1, "q", null, null)
        assertTrue(UiRestorer.canRestoreFocus(snap, drawerDest, registry, scopeId))

        eligible = false
        assertFalse(UiRestorer.canRestoreFocus(snap, drawerDest, registry, scopeId))

        eligible = true
        val panelDest = RestoredDestination.WidgetScreen(1, "w.owl", "wid-1")
        assertFalse(UiRestorer.canRestoreFocus(snap, panelDest, registry, scopeId))
    }
}
