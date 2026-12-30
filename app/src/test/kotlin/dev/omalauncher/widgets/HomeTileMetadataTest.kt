package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTileMetadataTest {
    private val kinds = listOf("widget", "app", "folder", "androidwidget", "stack")

    private fun page(tile: Map<String, Any>, inStack: Boolean): Map<String, Any> {
        val element = if (inStack) mapOf("stack" to "outer", "tiles" to listOf(tile)) else tile
        return mapOf("version" to 3.0, "page" to listOf(mapOf("tiles" to listOf(element))))
    }

    @Test
    fun diagnosticForAmbiguousKindsUnchangedInBothContexts() {
        for (inStack in listOf(false, true)) {
            for (mask in 0 until (1 shl kinds.size)) {
                val t = kinds.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.associateWith { "name" }
                val message = "a tile is one of widget, app, folder, androidwidget or stack"
                val decoded = HomeFile.decode(page(t, inStack), 6)
                assertEquals(mask.toString(), Integer.bitCount(mask) != 1, decoded.problems.any { it.endsWith(message) })
            }
        }
    }

    @Test
    fun topAndStackKeySetsPreserveAllAcceptedAndRejectedFieldsInInputOrder() {
        val keys = listOf("x", "y", "w", "h", "look", "apps", "together", "provider", "profile", "label", "tiles", "active", "unknown", "glow")
        for (inStack in listOf(false, true)) {
            for (kind in kinds) {
                if (inStack && kind == "stack") continue
                val allowed =
                    setOf(kind, "x", "y", "w", "h") +
                        (if (!inStack && kind in listOf("widget", "androidwidget", "stack")) setOf("look") else emptySet()) +
                        when (kind) {
                            "folder" -> setOf("apps", "together")
                            "androidwidget" -> setOf("provider", "profile", "label")
                            "stack" -> setOf("tiles", "active")
                            else -> emptySet()
                        }
                val tile = linkedMapOf<String, Any>(kind to "name")
                for (key in keys) {
                    tile[key] = when (key) {
                        "x", "y" -> 0.0
                        "w", "h", "active", "profile" -> 1.0
                        "look" -> emptyMap<String, Any>()
                        "apps" -> listOf("a")
                        "together" -> true
                        "tiles" -> listOf(mapOf("widget" to "inside.owl"))
                        "provider" -> "pkg/.Widget"
                        else -> "some-value"
                    }
                }
                val decoded = HomeFile.decode(page(tile, inStack), 6)
                val prefix = if (inStack) "page 1, tile 1, tile 1: " else "page 1, tile 1: "
                val expected = keys.filterNot { it in allowed }.map { key ->
                    prefix + if (key == "look" && inStack) "a tile in a stack takes the stack's look; give the stack one" else "$key isn't a $kind tile's"
                }
                assertEquals("$kind stack=$inStack", expected, decoded.problems)
            }
        }
    }
}
