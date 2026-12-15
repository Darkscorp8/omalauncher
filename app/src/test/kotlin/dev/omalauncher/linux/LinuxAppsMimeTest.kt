package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxAppsMimeTest {
    @Test
    fun supportsExactWildcardAndParameterizedMimeTypes() {
        val viewer =
            LinuxApp(
                name = "Imv",
                exec = "imv",
                terminal = false,
                id = "imv",
                wmClass = null,
                mimeTypes = listOf("image/png", "image/jpeg", "text/*"),
            )
        assertTrue(viewer.supportsMime("image/png"))
        assertTrue(viewer.supportsMime("IMAGE/JPEG; charset=utf-8"))
        assertTrue(viewer.supportsMime("text/plain"))
        assertFalse(viewer.supportsMime("application/pdf"))

        val matching = appsForMime(listOf(viewer), "text/markdown")
        assertEquals(listOf(viewer), matching)
    }

    @Test
    fun buildExecCommandReplacesFieldCodesAndQuotesPaths() {
        val multi =
            LinuxApp(
                name = "GIMP",
                exec = "gimp",
                terminal = false,
                id = "gimp",
                wmClass = null,
                rawExec = "gimp %U",
            )
        assertEquals(
            "gimp '/root/Downloads/my photo.png' '/root/Downloads/it'\\''s.jpg'",
            buildExecCommand(multi, listOf("/root/Downloads/my photo.png", "/root/Downloads/it's.jpg")),
        )

        val single =
            LinuxApp(
                name = "Leafpad",
                exec = "leafpad",
                terminal = false,
                id = "leafpad",
                wmClass = null,
                rawExec = "leafpad %f",
            )
        assertEquals(
            "leafpad '/root/Downloads/a b.txt'",
            buildExecCommand(single, listOf("/root/Downloads/a b.txt", "/root/Downloads/second.txt")),
        )

        val noCode =
            LinuxApp(
                name = "Cat",
                exec = "cat",
                terminal = true,
                id = "cat",
                wmClass = null,
                rawExec = "cat",
            )
        assertEquals(
            "cat '/root/Downloads/report.pdf'",
            buildExecCommand(noCode, listOf("/root/Downloads/report.pdf")),
        )
    }
}
