package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.fail
import org.junit.Test

class LauncherModulesTest {
    private val stock = "export component Hit(title, marked = false, onOpen) { Text { text: title; onTap: onOpen(title) } }\nexport fn twice(n) = n * 2"

    private fun modules(vararg files: Pair<String, String>): LauncherModules {
        val all = mapOf("launcher-stock/search" to stock) + files
        return LauncherModules(ModuleResolver { name -> all[name]?.let { ResolvedModule(name, "components/$name.owl", it) } })
    }

    private fun panel(mix: Int = 4) =
        "widget \"w\" {\n  meta { owl: 34; mix: $mix }\n  import Hit, twice from \"launcher/search\"\n  Hit { title: \"a${'$'}{twice(2)}\"; onOpen: open(value) }\n}"

    private fun reasonFor(own: String): String {
        val modules = modules("launcher/search" to own)
        val used = Compiler.compile(panel(), "en", modules)
        assertEquals(ResolvedModule("", "", stock).digest, used.dependencies["launcher/search"])
        return modules.rejections.getValue("launcher/search")
    }

    @Test fun withoutAnOwnFileTheLaunchersIsUsed() {
        val modules = modules()
        assertEquals(ResolvedModule("", "", stock).digest, Compiler.compile(panel(), "en", modules).dependencies["launcher/search"])
        assertTrue(modules.rejections.isEmpty())
    }

    @Test fun anOwnFileReplacesTheLaunchersForEveryWidget() {
        val own = "export component Hit(title, marked = false, big = true, onOpen) { Button { text: title; onTap: onOpen(title) } }\nexport fn twice(n) = n + n"
        val modules = modules("launcher/search" to own)
        assertEquals(ResolvedModule("", "", own).digest, Compiler.compile(panel(), "en", modules).dependencies["launcher/search"])
        assertTrue(modules.rejections.isEmpty())
    }

    @Test fun anOwnFileCanBuildOnTheLaunchers() {
        val own = "import Hit as Plain, twice as double from \"launcher-stock/search\"\nexport component Hit(title, marked = false, onOpen) { Column { Plain { title: title; onOpen: onOpen(value) } } }\nexport fn twice(n) = double(n)"
        val modules = modules("launcher/search" to own)
        val used = Compiler.compile(panel(), "en", modules)
        assertEquals(emptyMap<String, String>(), modules.rejections)
        assertEquals(ResolvedModule("", "", own).digest, used.dependencies["launcher/search"])
    }

    @Test fun anOwnFileThatDoesNotFitIsNotUsedAndSaysWhy() {
        val twice = "\nexport fn twice(n) = n * 2"
        assertTrue(reasonFor("export component Hit(title {").isNotEmpty())
        assertTrue(reasonFor("export component Hit(title, marked = false, onOpen) { Text { nope: 1 } }$twice").contains("nope"))
        assertTrue(reasonFor("export component Hit(title, marked = false, onOpen) { Text { text: title } }").contains("has to export 'twice'"))
        assertTrue(reasonFor("export component Hit(title, onOpen) { Text { text: title } }$twice").contains("has to take 'marked'"))
        assertTrue(reasonFor("export component Hit(title, marked = false, size, onOpen) { Text { text: title } }$twice").contains("needs a default for 'size'"))
        assertTrue(reasonFor("export component Hit(title, marked = false, onOpen) { Text { text: title } }\nexport fn twice(a, b) = a").contains("has to take 1 arguments"))
        assertTrue(reasonFor("import Hit from \"launcher/search\"\n$stock").isNotEmpty())
    }

    @Test fun aWidgetDeclaresTheMixTheModulesCameWith() {
        try {
            Compiler.compile(panel(mix = 3), "en", modules())
            fail("mix 3 has no launcher modules")
        } catch (e: CompileError) {
            assertTrue(e.message, e.message!!.contains("mix 4") || e.message!!.contains("mix: 4"))
        }
    }

    @Test fun theLaunchersOwnModulesFitTheirOwnContract() {
        for (name in listOf("search", "apps", "glance", "menu")) {
            val text = stockModules.resolve("launcher/$name")!!.text
            val copy =
                LauncherModules(
                    ModuleResolver { path -> if (path.substringAfter('/') == name) ResolvedModule(path, "components/$path.owl", text) else null },
                )
            copy.resolve("launcher/$name")
            assertEquals(emptyMap<String, String>(), copy.rejections)
        }
    }

    @Test fun cachedOverrideCannotOutliveAuthorizationOfItsChosenFile() {
        val root = createTempDirectory("owl-override-prepared").toFile()
        try {
            val components = File(root, "components").apply { mkdirs() }
            val stockFile = File(components, "launcher-stock/search.owl").apply { parentFile.mkdirs(); writeText(stock) }
            val ownText = stock.replace("n * 2", "n + n")
            val ownFile = File(components, "launcher/search.owl").apply { parentFile.mkdirs(); writeText(ownText) }
            val ownPayload = PreparedSourceBytes(ownFile.readBytes())
            val stockPayload = PreparedSourceBytes(stockFile.readBytes())
            val modules = LauncherModules.inPreparedFolder(components) { if (it == ownFile) ownPayload else stockPayload }
            assertEquals(ownPayload.digest, modules.resolve("launcher/search")!!.digest)
            ownFile.delete()
            val outside = File(root, "outside.owl").apply { writeText(ownText) }
            try {
                java.nio.file.Files.createSymbolicLink(ownFile.toPath(), outside.toPath())
            } catch (e: Exception) {
                org.junit.Assume.assumeNoException(e)
            }
            assertEquals(stockPayload.digest, modules.resolve("launcher/search")!!.digest)
            stockFile.delete()
            java.nio.file.Files.createSymbolicLink(stockFile.toPath(), outside.toPath())
            assertNull(modules.resolve("launcher/search"))
        } finally {
            root.deleteRecursively()
        }
    }
}
