package dev.omalauncher.linux

import dev.omalauncher.OpenInLinuxActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.io.path.createTempDirectory

class LinuxAssociationsTest {
    @Test
    fun parseDesktopExecHandlesQuotesEscapesAndRejectsAmbiguousForms() {
        assertEquals(
            listOf("/usr/bin/my app", "--flag=100%%", "%U"),
            parseDesktopExec("\"/usr/bin/my app\" --flag=100%% %U"),
        )
        assertNull(parseDesktopExec(""))
        assertNull(parseDesktopExec("\"unclosed"))
        assertNull(parseDesktopExec("app %f %u"))
        assertNull(parseDesktopExec("app --file=%F"))
        assertNull(parseDesktopExec("app %z"))
        assertNull(parseDesktopExec("app \\"))
    }

    @Test
    fun buildExecArgvKeepsUnusualFilenamesAsDataAndRejectsShellWrappers() {
        val editor =
            LinuxApp(
                name = "Micro",
                exec = "micro",
                terminal = false,
                id = "micro",
                wmClass = null,
                icon = "micro-icon",
                rawExec = "micro %i %c %F",
            )
        val unusual = "/root/Downloads/weird \$(id) `uname`; 'name'.txt"
        assertEquals(
            listOf("micro", "--icon", "micro-icon", "Micro", unusual),
            buildExecArgv(editor, listOf(unusual), isUri = false),
        )

        val shellWrapped =
            LinuxApp(
                name = "Wrapped",
                exec = "sh -c 'foo'",
                terminal = false,
                id = "wrapped",
                wmClass = null,
                rawExec = "/bin/sh -c \"foo %f\"",
            )
        assertNull(buildExecArgv(shellWrapped, listOf("/root/Downloads/a.txt"), isUri = false))
        assertEquals(listOf("/bin/sh", "-c", "foo "), buildExecArgv(shellWrapped, emptyList(), isUri = false))

        assertNull(buildExecArgv(editor, listOf("relative/path.txt"), isUri = false))
        assertNull(buildExecArgv(editor, listOf("/root/Downloads/bad\nname.txt"), isUri = false))
        assertNull(buildExecArgv(editor, listOf("not a uri"), isUri = true))
        assertEquals(
            listOf("micro", "--icon", "micro-icon", "Micro", "https://example.com/a?x=1&y=2"),
            buildExecArgv(editor, listOf("https://example.com/a?x=1&y=2"), isUri = true),
        )
    }

    @Test
    fun schemeSupportIsSeparateFromFileMimeSupport() {
        val browser =
            LinuxApp(
                name = "Firefox",
                exec = "firefox",
                terminal = false,
                id = "firefox",
                wmClass = null,
                mimeTypes = listOf("x-scheme-handler/http", "x-scheme-handler/https", "text/html"),
            )
        val linkOnly =
            LinuxApp(
                name = "Magnet",
                exec = "qbittorrent",
                terminal = false,
                id = "org.qbittorrent.qBittorrent",
                wmClass = null,
                mimeTypes = listOf("x-scheme-handler/magnet"),
            )
        assertTrue(browser.supportsScheme("HTTPS"))
        assertFalse(browser.supportsScheme("magnet"))
        assertTrue(browser.hasFileMimeTypes)
        assertFalse(linkOnly.hasFileMimeTypes)
        assertFalse(linkOnly.supportsMime("*/*"))
        assertEquals(listOf(linkOnly), appsForScheme(listOf(browser, linkOnly), "magnet"))
    }

    @Test
    fun associationsStoreRoundTripsNormalizesResetsAndCapsPinnedShortcuts() {
        val dir = createTempDirectory("assoc-test").toFile()
        try {
            val file = dir.resolve(LinuxAssociationsStore.FILE_NAME)
            val store = LinuxAssociationsStore(file)
            store.setOpenWithEnabled(true)
            store.setLinkOpenEnabled(true)
            store.setPreferredAppForMime("Text/Plain; charset=utf-8", "org.gnome.TextEditor")
            store.setPreferredAppForScheme("HTTPS", "firefox")

            assertTrue(store.togglePinnedShortcut("app-1"))
            assertTrue(store.togglePinnedShortcut("app-2"))
            assertTrue(store.togglePinnedShortcut("app-3"))
            assertFalse(store.togglePinnedShortcut("app-4"))
            assertFalse(store.togglePinnedShortcut("app-2"))
            assertFalse("app-2" in store.pinnedShortcutIds)
            assertTrue(store.togglePinnedShortcut("app-4"))

            store.replacePinnedShortcutId("app-1", "org.example.App1")
            assertEquals(listOf("org.example.App1", "app-3", "app-4"), store.pinnedShortcutIds.toList())

            val reloaded = LinuxAssociationsStore(file)
            assertTrue(reloaded.openWithEnabled)
            assertTrue(reloaded.linkOpenEnabled)
            assertEquals("org.gnome.TextEditor", reloaded.preferredAppForMime("text/plain"))
            assertEquals("firefox", reloaded.preferredAppForScheme("https"))
            assertEquals(listOf("org.example.App1", "app-3", "app-4"), reloaded.pinnedShortcutIds.toList())

            reloaded.resetAssociations()
            assertNull(reloaded.preferredAppForMime("text/plain"))
            assertNull(reloaded.preferredAppForScheme("https"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resolveEffectiveMimeFallsBackPastGenericTypes() {
        assertEquals(
            "application/pdf",
            OpenInLinuxActivity.resolveEffectiveMime("application/octet-stream", "*/*", "report.pdf") { "application/pdf" },
        )
        assertEquals(
            "text/plain",
            OpenInLinuxActivity.resolveEffectiveMime("text/plain; charset=utf-8", "application/octet-stream", "notes.bin") { null },
        )
    }
}
