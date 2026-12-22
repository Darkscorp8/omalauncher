package dev.omalauncher.ui.kit

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KitPreviewCoverageTest {
    private val kit = File("src/main/kotlin/dev/omalauncher/ui/kit")
    private val preview = File("src/debug/kotlin/dev/omalauncher/ui/kit/KitPreviewActivity.kt")

    @Test
    fun everyPublicKitComposableIsInThePreview() {
        val text = preview.readText()
        val missing = publicComposables().filter { name -> name !in drawnInside && !Regex("""\b$name(\(| \{)""").containsMatchIn(text) }
        assertTrue(MESSAGE + missing.joinToString("\n") { "  $it" }, missing.isEmpty())
    }

    @Test
    fun drawnInsideListsOnlyPublicComposables() {
        val stale = drawnInside.keys - publicComposables()
        assertTrue("Remove from drawnInside, they are not public kit composables any more: $stale", stale.isEmpty())
    }

    private fun publicComposables(): Set<String> =
        kit.listFiles { file -> file.extension == "kt" }.orEmpty().flatMap { file ->
            file.readLines().zipWithNext().mapNotNull { (annotation, declaration) ->
                if (annotation.trim() == "@Composable") PUBLIC_FUN.find(declaration.trim())?.groupValues?.get(1) else null
            }
        }.toSet()

    private companion object {
        val PUBLIC_FUN = Regex("""^fun (?:Modifier\.)?(\w+)\(""")

        val drawnInside =
            mapOf(
                "DialogWindow" to "the window that Confirm and Input draw",
                "Scrim" to "the scrim of a sheet menu, drawn by Menu and ActionSheet when menus.style is sheet",
                "panelFrame" to "the modifier Surface applies to a panel",
                "screenPanel" to "the modifier that the home screen applies to its panels",
            )

        const val MESSAGE =
            "Public kit composables must be drawn in KitPreviewActivity (app/src/debug/.../ui/kit/KitPreviewActivity.kt), " +
                "so every state can be checked with the kit preview. Add the component to the preview in every state it has. " +
                "If another component on the preview draws it, add it to drawnInside with the reason. Not drawn yet:\n"
    }
}
