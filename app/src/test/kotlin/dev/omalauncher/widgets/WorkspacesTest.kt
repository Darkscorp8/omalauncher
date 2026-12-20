package dev.omalauncher.widgets

import dev.omalauncher.search.WorkspaceSearchSource
import dev.omalauncher.storage.ConfigTransaction
import dev.omalauncher.ui.home.GestureAction
import dev.omalauncher.actions.LauncherWord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkspacesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun layoutSample(
        title: String,
        androidWidgetId: String? = null,
        extraKey: String? = null,
    ): String =
        buildString {
            appendLine("version = 2")
            appendLine("columns = 6")
            if (extraKey != null) appendLine("custom_note = \"$extraKey\"")
            appendLine("[[page]]")
            if (androidWidgetId != null) {
                appendLine("tiles = [{ widget = \"$title.owl\" }, { androidwidget = \"$androidWidgetId\", provider = \"com.example/.Widget\" }]")
            } else {
                appendLine("tiles = [{ widget = \"$title.owl\" }]")
            }
            appendLine("[landscape]")
            appendLine("columns = 8")
            appendLine("[[landscape.page]]")
            appendLine("tiles = [{ widget = \"$title.owl\" }]")
        }

    private fun newStore(root: File = temp.newFolder()): Pair<WorkspaceStore, File> {
        val homeDir = File(root, "home").apply { mkdirs() }
        val layoutFile = File(homeDir, "layout.toml")
        val tx = ConfigTransaction(File(root, "config-transaction"), root)
        val wsDir = File(root, "workspaces")
        return WorkspaceStore(wsDir, layoutFile, tx) to layoutFile
    }

    @Test
    fun adoptsExistingLayoutWithoutRewritingIt() {
        val root = temp.newFolder()
        val homeDir = File(root, "home").apply { mkdirs() }
        val layoutFile = File(homeDir, "layout.toml")
        val original = layoutSample("clock", extraKey = "keep-me")
        layoutFile.writeText(original)
        val tx = ConfigTransaction(File(root, "config-transaction"), root)

        val store = WorkspaceStore(File(root, "workspaces"), layoutFile, tx)

        assertEquals(original, layoutFile.readText())
        assertEquals(1, store.list().size)
        assertEquals(WorkspaceStore.DEFAULT_ID, store.active().id)
    }

    @Test
    fun createCloneRenamePreviewAndDeleteWithUndo() {
        val (store, layoutFile) = newStore()
        val initialText = layoutSample("clock", androidWidgetId = "aw-1", extraKey = "user-key")
        layoutFile.writeText(initialText)

        val dev = store.createFromCurrent("Development", initialText, activePage = 2).getOrThrow()
        assertEquals("development", dev.id)
        assertEquals(2, store.list().size)

        val cloned = store.clone(dev.id, "Dev Clone", initialText).getOrThrow()
        assertEquals(3, store.list().size)

        val renamed = store.rename(cloned.id, "Work").getOrThrow()
        assertEquals("Work", renamed.name)

        val preview = store.preview(renamed.id, initialText, knownWidgets = setOf("clock.owl"), knownApps = emptySet())
        assertNotNull(preview)
        assertEquals(1, preview!!.pages)
        assertEquals(listOf("clock.owl"), preview.widgets)
        assertEquals(1, preview.androidWidgetCount)
        assertTrue(Screen.LANDSCAPE in preview.screens)
        assertTrue(preview.problems.isEmpty())

        store.delete(renamed.id, initialText).getOrThrow()
        assertEquals(2, store.list().size)
        assertTrue(store.hasUndoDelete())

        store.undoDelete().getOrThrow()
        assertEquals(3, store.list().size)
        assertFalse(store.hasUndoDelete())
    }

    @Test
    fun transactionalSwitchPreservesInactiveAndroidWidgetIdsAndRollsBackOnInvalid() {
        val (store, layoutFile) = newStore()
        val defaultText = layoutSample("clock", androidWidgetId = "aw-default", extraKey = "k1")
        layoutFile.writeText(defaultText)

        val carText = layoutSample("maps", androidWidgetId = "aw-car", extraKey = "k2")
        val car = store.createFromCurrent("Car", carText, activePage = 1).getOrThrow()

        assertEquals(setOf("aw-car"), store.allInactiveAndroidWidgetIds())

        var appliedText: String? = null
        val res =
            store.switchTo(car.id, defaultText, outgoingActivePage = 3) { incoming ->
                appliedText = incoming
                true
            }
        assertTrue(res is WorkspaceSwitchResult.Success)
        assertEquals(carText, appliedText)
        assertEquals(carText, layoutFile.readText())
        assertEquals(car.id, store.active().id)
        assertEquals(setOf("aw-default"), store.allInactiveAndroidWidgetIds())
        assertEquals(3, store.find(WorkspaceStore.DEFAULT_ID)?.activePage)

        store.layoutFileFor(WorkspaceStore.DEFAULT_ID).writeText("broken = [")
        val failed = store.switchTo(WorkspaceStore.DEFAULT_ID, carText, outgoingActivePage = 1) { true }
        assertTrue(failed is WorkspaceSwitchResult.Failed)
        assertEquals(car.id, store.active().id)
        assertEquals(carText, layoutFile.readText())
    }

    @Test
    fun hardwareRulesRespectManualOverrideAndRestoreOnDetach() {
        val (store, layoutFile) = newStore()
        val defaultText = layoutSample("clock")
        layoutFile.writeText(defaultText)
        val desk = store.createFromCurrent("Desk", layoutSample("terminal")).getOrThrow()

        val rule = store.addRule(desk.id, WorkspaceRuleKind.EXTERNAL_DISPLAY, "HDMI").getOrThrow()
        assertEquals(rule.id, store.previewRuleMatch(listOf("HDMI-1"), emptyList())?.id)

        val onConnect = store.evaluateHardwareChange(listOf("HDMI-1"), emptyList())
        assertTrue(onConnect is AutoSwitchDecision.SwitchTo)
        assertEquals(desk.id, (onConnect as AutoSwitchDecision.SwitchTo).workspaceId)
        store.switchTo(desk.id, defaultText, 1, manual = false) { true }

        val onDetach = store.evaluateHardwareChange(emptyList(), emptyList())
        assertTrue(onDetach is AutoSwitchDecision.SwitchTo)
        assertEquals(WorkspaceStore.DEFAULT_ID, (onDetach as AutoSwitchDecision.SwitchTo).workspaceId)
        assertTrue(onDetach.isRestore)
        store.switchTo(WorkspaceStore.DEFAULT_ID, layoutSample("terminal"), 1, manual = false) { true }

        store.evaluateHardwareChange(listOf("HDMI-1"), emptyList())
        store.switchTo(desk.id, defaultText, 1, manual = false) { true }
        store.switchTo(WorkspaceStore.DEFAULT_ID, layoutSample("terminal"), 1, manual = true) { true }
        assertTrue(store.isManualOverride())
        assertEquals(AutoSwitchDecision.None, store.evaluateHardwareChange(listOf("HDMI-1"), emptyList()))
        assertEquals(AutoSwitchDecision.None, store.evaluateHardwareChange(emptyList(), emptyList()))
        assertFalse(store.isManualOverride())
    }

    @Test
    fun aVersionOneSessionFileWithAStoredSessionIdStillReads() {
        val file = File(temp.newFolder(), WorkspaceSessionStore.FILE_NAME)
        WorkspaceSessionStore(file, bootToken = "boot-1").recordProject("default", "proj-1", "Omalauncher", "/root/omalauncher", "claude")
        val old = file.readText().replace("\"v\":3", "\"v\":1").replace("\"agentBin\":\"claude\"", "\"agentBin\":\"claude\",\"sessionId\":\"s-1\"")
        assertTrue(old.contains("\"v\":1") && old.contains("sessionId"))
        file.writeText(old)

        assertTrue(WorkspaceSessionStore(file, bootToken = "boot-2").hasPendingAfterRestart())
    }

    @Test
    fun sessionRestoreTracksRestartAndResolvesAvailabilityWithoutShellHistory() {
        val root = temp.newFolder()
        val file = File(root, WorkspaceSessionStore.FILE_NAME)
        val firstSession = WorkspaceSessionStore(file, bootToken = "boot-1")
        assertFalse(firstSession.hasPendingAfterRestart())

        firstSession.recordProject("default", "proj-1", "Omalauncher", "/root/omalauncher", "claude")
        firstSession.recordLinuxApp("default", "firefox.desktop", "Firefox", listOf("/root/doc.pdf"))
        firstSession.recordDirectory("default", "/root/notes")
        firstSession.recordEditorFile("default", "/root/notes/todo.md")

        val restarted = WorkspaceSessionStore(file, bootToken = "boot-2")
        assertTrue(restarted.hasPendingAfterRestart())

        val resolved =
            restarted.resolveAll(
                validateProject = { pid -> if (pid == "proj-1") true to null else false to "missing" },
                checkLinuxApp = { _, _ -> Triple(true, true, null) },
                checkPathExists = { it == "/root/notes" },
            )
        assertEquals(4, resolved.size)
        assertTrue(resolved[0].available)
        assertTrue(resolved[1].available && resolved[1].alreadyOpen)
        assertTrue(resolved[2].available)
        assertFalse(resolved[3].available)
        assertNull(resolved[0].candidate.workdir?.takeIf { it.contains("history") })

        restarted.markHandledForSession()
        assertFalse(restarted.hasPendingAfterRestart())
    }

    @Test
    fun sessionRestoreDropsAndroidAppsSavedByAnOlderVersion() {
        val file = File(temp.newFolder(), WorkspaceSessionStore.FILE_NAME)
        file.writeText(
            """{"v":2,"data":{"bootToken":"boot-1","items":[""" +
                """{"id":"android:default:com.example/.Main@0","kind":"app","label":"Example","workspaceId":"default","androidPackage":"com.example","androidComponent":"com.example/.Main","profile":0,"recordedAtMs":1},""" +
                """{"id":"linux:default:firefox.desktop","kind":"app","label":"Firefox","workspaceId":"default","linuxDesktopId":"firefox.desktop","recordedAtMs":2}""" +
                """]}}""",
        )

        val restarted = WorkspaceSessionStore(file, bootToken = "boot-2")

        assertEquals(listOf("Firefox"), restarted.candidates().map { it.label })
        assertTrue(restarted.hasPendingAfterRestart())
    }

    @Test
    fun workspaceSearchAndLauncherWordsWork() = runBlocking {
        val (store, layoutFile) = newStore()
        layoutFile.writeText(layoutSample("clock"))
        store.createFromCurrent("Development", layoutSample("code")).getOrThrow()

        var switchedTo: String? = null
        val source = WorkspaceSearchSource({ store.list() }, { store.active().id }) { switchedTo = it }
        val hits = source.query("dev")
        assertEquals(1, hits.size)
        hits[0].onOpen()
        assertEquals("development", switchedTo)

        assertEquals(LauncherWord.Workspaces, LauncherWord.of("workspaces"))
        assertEquals(LauncherWord.Workspace("development"), LauncherWord.of("workspace:development"))
        assertEquals("launcher:workspace:development", GestureAction.Launcher(LauncherWord.Workspace("development")).text())
    }
}
