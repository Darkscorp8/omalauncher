package dev.omalauncher.widgets.android

import android.appwidget.AppWidgetProviderInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AndroidWidgetIdsTest {
    @Rule @JvmField
    val tmp = TemporaryFolder()

    @Test fun bindAndPersistAcrossReload() {
        val file = File(tmp.root, AndroidWidgetIds.FILE_NAME)
        val store = AndroidWidgetIds(file)
        store.addPending(11)
        assertEquals(setOf(11), store.pendingIds())

        val prev = store.bind("aw-1", 11, "com.example/.Clock", 10L)
        assertNull(prev)
        assertTrue(store.pendingIds().isEmpty())

        val reloaded = AndroidWidgetIds(file)
        assertEquals(AndroidWidgetBinding(11, "com.example/.Clock", 10L), reloaded.binding("aw-1"))
    }

    @Test fun reconcileDropsStaleMismatchedAndPendingIds() {
        val file = File(tmp.root, AndroidWidgetIds.FILE_NAME)
        val store = AndroidWidgetIds(file)
        store.bind("aw-valid", 1, "com.example/.Valid", null)
        store.bind("aw-missing-host", 2, "com.example/.MissingHost", null)
        store.bind("aw-wrong-provider", 3, "com.example/.Old", null)
        store.bind("aw-removed-layout", 4, "com.example/.Removed", null)
        store.addPending(5)

        val orphaned =
            store.reconcile(
                hostIds = setOf(1, 3, 4, 5, 6),
                boundInfo = { id ->
                    when (id) {
                        1 -> BoundWidgetInfo("com.example/.Valid", null)
                        3 -> BoundWidgetInfo("com.example/.Other", null)
                        4 -> BoundWidgetInfo("com.example/.Removed", null)
                        5 -> BoundWidgetInfo("com.example/.Pending", null)
                        6 -> BoundWidgetInfo("com.example/.Stray", null)
                        else -> null
                    }
                },
                activePlacements = setOf("aw-valid", "aw-missing-host", "aw-wrong-provider"),
            )

        assertEquals(setOf(3, 4, 5, 6), orphaned.toSet())
        val reloaded = AndroidWidgetIds(file)
        assertEquals(AndroidWidgetBinding(1, "com.example/.Valid", null), reloaded.binding("aw-valid"))
        assertNull(reloaded.binding("aw-missing-host"))
        assertNull(reloaded.binding("aw-wrong-provider"))
        assertNull(reloaded.binding("aw-removed-layout"))
        assertTrue(reloaded.pendingIds().isEmpty())
    }

    @Test fun computeSizingRespectsTargetCellsAndResizeModes() {
        val none = AndroidWidgets.computeSizing(140, 140, 70, 70, AppWidgetProviderInfo.RESIZE_NONE, 2, 2, 6)
        assertEquals(2 to 2, none.defaultSize)
        assertEquals(2 to 2, none.minSize)
        assertEquals(false, none.resizable)

        val both = AndroidWidgets.computeSizing(200, 140, 70, 70, AppWidgetProviderInfo.RESIZE_BOTH, 3, 2, 6)
        assertEquals(3 to 2, both.defaultSize)
        assertEquals(1 to 1, both.minSize)
        assertEquals(true, both.resizable)
    }
}
