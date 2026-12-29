package dev.omalauncher.widgets

import dev.omalauncher.storage.ConfigTransaction
import dev.omalauncher.widgets.lang.CompatibilityStatus
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.sha256Hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class CompatibilityStoreTest {
    @Test
    fun checkDirectoryCoversAllKindsAndPersistsVersionedReport() {
        val root = createTempDirectory("compat-dir").toFile()
        try {
            val widgets = File(root, "widgets").apply { mkdirs() }
            val components = File(widgets, "components").apply { mkdirs() }
            File(components, "shared.owl").writeText(
                """
                export component SharedLabel(textValue) {
                    Text { text: textValue }
                }
                """.trimIndent(),
            )
            File(widgets, "ok.owl").writeText(
                """
                widget "ok" {
                    meta { owl: 32; mix: 1 }
                    import SharedLabel from "shared"
                    SharedLabel { textValue: "hello" }
                }
                """.trimIndent(),
            )
            File(widgets, ".stock-drawer.owl").writeText(
                """
                panel "drawer" {
                    meta { owl: 32; mix: 1 }
                    Text { text: "drawer" }
                }
                """.trimIndent(),
            )
            File(widgets, "my-app.owl").writeText("""app "app" { meta { owl: 32; mix: 1 } Text { text: "app" } }""")
            File(widgets, "my-face.owl").writeText("""face "face" { meta { owl: 32; mix: 1 } Text { text: "face" } }""")
            File(widgets, "my-keybar.owl").writeText("""keybar "kb" { meta { owl: 32; mix: 1 } Text { text: "kb" } }""")
            File(widgets, "my-strip.owl").writeText("""strip "st" { meta { owl: 32; mix: 1 } Text { text: "st" } }""")
            File(widgets, "broken.owl").writeText("""widget "broken" { meta { owl: ${Compiler.LEVEL + 1} } Text { text: "x" } }""")

            val store = CompatibilityStore(File(root, CompatibilityStore.FILE_NAME))
            val first = store.checkDirectory(widgets, components, "en", "owl ${Compiler.LEVEL}, launcher 55")
            assertFalse(first.ok)
            assertEquals(7, first.entries.size)
            assertEquals(CompatibilityStatus.UNSUPPORTED_LEVEL, first.entries.first { it.name == "broken.owl" }.status)
            assertTrue(first.entries.any { it.name == ".stock-drawer.owl" && it.status == CompatibilityStatus.OK })
            assertTrue(first.entries.any { it.name == "my-app.owl" && it.status == CompatibilityStatus.OK })
            assertTrue(first.entries.any { it.name == "my-face.owl" && it.status == CompatibilityStatus.OK })
            assertTrue(first.entries.any { it.name == "my-keybar.owl" && it.status == CompatibilityStatus.OK })
            assertTrue(first.entries.any { it.name == "my-strip.owl" && it.status == CompatibilityStatus.OK })

            val reloaded = store.read()
            assertNotNull(reloaded)
            assertEquals(7, reloaded!!.entries.size)

            File(widgets, "broken.owl").writeText("""widget "broken" { Text { bad_prop: 1 } }""")
            val firstAgain = store.checkDirectory(widgets, components, "en", "owl ${Compiler.LEVEL}, launcher 55")
            assertEquals(CompatibilityStatus.COMPILE_ERROR, firstAgain.entries.first { it.name == "broken.owl" }.status)

            val second = store.checkDirectory(widgets, components, "en", "owl ${Compiler.LEVEL}, launcher 56")
            assertEquals(CompatibilityStatus.PRE_EXISTING_FAILURE, second.entries.first { it.name == "broken.owl" }.status)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun compatibilityAndRuntimeUseTheSameSourceSnapshot() {
        val root = createTempDirectory("compat-snapshot").toFile()
        try {
            val widgets = File(root, "widgets").apply { mkdirs() }
            val components = File(widgets, "components").apply { mkdirs() }
            val a = File(widgets, "a.owl")
            val b = File(widgets, "b.owl")
            a.writeText("""widget "a" { Text { text: "first" } }""")
            b.writeText("""widget "b" { Text { text: "second" } }""")
            val store = CompatibilityStore(File(root, CompatibilityStore.FILE_NAME))
            val sources = SourceReads()
            val original = sources.source(a).bytes
            val prepared = HashMap<String, Program>()
            val calls = mutableListOf<String>()
            a.writeText("""widget "a" { Text { text: "edited" } }""")
            val first = store.checkDirectory(
                widgets, components, "en", Compiler.IDENTITY,
                sources = sources,
                onCompiled = { name, program -> prepared[name] = program; calls += name },
            )
            assertTrue(first.ok)
            assertEquals(listOf("a.owl", "b.owl"), calls)
            assertEquals(sha256Hex(original), first.entries[0].sourceSha256)
            assertEquals(first.entries[0].sourceSha256, prepared.getValue("a.owl").rootSourceSha256)
            calls.clear()
            val second = store.checkDirectory(
                widgets, components, "en", Compiler.IDENTITY,
                prepared = prepared,
                onCompiled = { name, program -> prepared[name] = program; calls += name },
            )
            assertTrue(second.ok)
            assertEquals(listOf("a.owl"), calls)
            assertEquals(sha256Hex(a.readBytes()), second.entries[0].sourceSha256)
            b.delete()
            calls.clear()
            val third = store.checkDirectory(widgets, components, "en", Compiler.IDENTITY, prepared = prepared, onCompiled = { name, _ -> calls += name })
            assertEquals(listOf("a.owl"), third.entries.map { it.name })
            assertEquals(listOf("a.owl"), store.read()!!.entries.map { it.name })
            assertTrue(calls.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun stagedTransactionBlocksBrokenWidgetAndBrokenModuleDependents() {
        val root = createTempDirectory("compat-tx").toFile()
        try {
            val widgets = File(root, "widgets").apply { mkdirs() }
            val components = File(widgets, "components").apply { mkdirs() }
            val tx = ConfigTransaction(File(root, "tx"), root)

            val modFile = File(components, "card.owl")
            val modOrig = """export component Card(title) { Text { text: title } }""".toByteArray()
            modFile.writeBytes(modOrig)

            val widgetFile = File(widgets, "home.owl")
            val widgetOrig =
                """
                widget "home" {
                    meta { owl: 32; mix: 1 }
                    import Card from "card"
                    Card { title: "ok" }
                }
                """.trimIndent().toByteArray()
            widgetFile.writeBytes(widgetOrig)

            val badWidget = """widget "home" { meta { owl: ${Compiler.LEVEL + 1} } Text { text: "nope" } }""".toByteArray()
            val outcome1 =
                tx.commit(listOf(ConfigTransaction.Edit(widgetFile, sha256Hex(widgetOrig), badWidget))) { staged ->
                    CompatibilityStore.validateStaged(widgets, components, staged, "en")
                }
            assertTrue(outcome1 is ConfigTransaction.Outcome.Refused)
            assertEquals(String(widgetOrig), widgetFile.readText())

            val badMod = """export component Card(otherName) { Text { text: otherName } }""".toByteArray()
            val outcome2 =
                tx.commit(listOf(ConfigTransaction.Edit(modFile, sha256Hex(modOrig), badMod))) { staged ->
                    CompatibilityStore.validateStaged(widgets, components, staged, "en")
                }
            assertTrue(outcome2 is ConfigTransaction.Outcome.Refused)
            assertEquals(String(modOrig), modFile.readText())
            assertEquals(String(widgetOrig), widgetFile.readText())
        } finally {
            root.deleteRecursively()
        }
    }
}
