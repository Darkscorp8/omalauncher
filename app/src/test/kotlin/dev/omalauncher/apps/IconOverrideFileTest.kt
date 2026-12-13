package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class IconOverrideFileTest {
    private val stored = "0123456789abcdef0123456789abcdef.png"
    private val stored2 = "fedcba9876543210fedcba9876543210.png"
    private val stored3 = "00112233445566778899aabbccddeeff.png"
    private val images = setOf(stored, stored2)
    private val hasImage: (String) -> Boolean = { it in images }

    @Test fun readsImagesAndPackDrawables() {
        val file = IconOverrideFile.parse(
            """
            version = 1

            [[icon]]
            app = "com.example.mail/com.example.mail.Main"
            image = "$stored"

            [[icon]]
            app = "com.example.notes/.Notes"
            pack = "org.example.pack"
            drawable = "ic_notes"
            """.trimIndent(),
            hasImage,
        )
        assertEquals(IconOverride.Image(stored), file.lookup("com.example.mail/com.example.mail.Main"))
        assertEquals(IconOverride.FromPack("org.example.pack", "ic_notes"), file.lookup("com.example.notes/.Notes"))
        assertEquals(setOf(stored), file.imageNames())
        assertTrue(file.problems.isEmpty())
    }

    @Test fun anAbsentFileChangesNothing() {
        val file = IconOverrideFile.parse("", hasImage)
        assertNull(file.lookup("com.example.mail/com.example.mail.Main"))
        assertTrue(file.problems.isEmpty())
        assertTrue(file.imageNames().isEmpty())
        assertNull(IconOverrideFile.EMPTY.lookup("com.example.mail/com.example.mail.Main"))
    }

    @Test fun reportsEveryUnusableTableAndKeepsItInTheFile() {
        val file = IconOverrideFile.parse(
            """
            [[icon]]
            image = "$stored"

            [[icon]]
            app = "not a component"
            image = "$stored"

            [[icon]]
            app = "com.example.a/com.example.a.Main"
            image = "../escape.png"

            [[icon]]
            app = "com.example.b/com.example.b.Main"
            image = "$stored3"

            [[icon]]
            app = "com.example.c/com.example.c.Main"
            image = "$stored"
            pack = "org.example.pack"
            drawable = "ic"

            [[icon]]
            app = "com.example.d/com.example.d.Main"
            pack = "org.example.pack"

            [[icon]]
            app = "com.example.e/com.example.e.Main"
            pack = "not a package"
            drawable = "ic"
            """.trimIndent(),
            hasImage,
        )
        assertTrue(file.applied.isEmpty())
        assertEquals(
            listOf(
                "icon override #1: needs app = \"package/class\"",
                "icon override for not a component: app is not a package/class",
                "icon override for com.example.a/com.example.a.Main: image \"../escape.png\" is not an image the launcher stored",
                "icon override for com.example.b/com.example.b.Main: image \"$stored3\" is missing from icons/images",
                "icon override for com.example.c/com.example.c.Main: has both image and pack; give one",
                "icon override for com.example.d/com.example.d.Main: pack and drawable go together",
                "icon override for com.example.e/com.example.e.Main: pack \"not a package\" is not a package name",
            ),
            file.problems,
        )
        val rendered = file.render()
        assertTrue(rendered.contains("com.example.b/com.example.b.Main"))
        assertTrue(rendered.contains("com.example.d/com.example.d.Main"))
    }

    @Test fun theFirstOfTwoTablesForOneAppIsUsed() {
        val file = IconOverrideFile.parse(
            """
            [[icon]]
            app = "com.example.a/com.example.a.Main"
            image = "$stored"

            [[icon]]
            app = "com.example.a/com.example.a.Main"
            image = "$stored2"
            """.trimIndent(),
            hasImage,
        )
        assertEquals(IconOverride.Image(stored), file.lookup("com.example.a/com.example.a.Main"))
        assertEquals(listOf("icon override for com.example.a/com.example.a.Main: given twice; the first one is used"), file.problems)
    }

    @Test fun aNewerVersionIsNotReadOverSaved() {
        try {
            IconOverrideFile.parse("version = 2\n", hasImage)
            fail("a newer file must be refused")
        } catch (e: IconOverrideFile.NewerVersion) {
            assertEquals(2, e.version)
        }
    }

    @Test fun iconMustBeTables() {
        try {
            IconOverrideFile.parse("icon = \"x\"\n", hasImage)
            fail("icon must be tables")
        } catch (e: IconOverrideFile.Unreadable) {
            assertEquals("icon must be [[icon]] tables, one per app", e.message)
        }
    }

    @Test fun withReplacesOnlyTheGivenApp() {
        val key = "com.example.a/com.example.a.Main"
        val file = IconOverrideFile.parse("[[icon]]\napp = \"$key\"\nimage = \"$stored\"\n", hasImage)
            .with(key, IconOverride.Image(stored2))
        assertEquals(IconOverride.Image(stored2), file.lookup(key))
        assertEquals(setOf(stored2), file.imageNames())
    }

    @Test fun withKeepsUnusableTablesInTheFile() {
        val bad = "[[icon]]\napp = \"com.example.b/com.example.b.Main\"\nimage = \"$stored3\"\n"
        val file = IconOverrideFile.parse(bad, hasImage)
            .with("com.example.a/com.example.a.Main", IconOverride.Image(stored))
        val reparsed = IconOverrideFile.parse(file.render(), hasImage)
        assertEquals(IconOverride.Image(stored), reparsed.lookup("com.example.a/com.example.a.Main"))
        assertEquals(listOf("icon override for com.example.b/com.example.b.Main: image \"$stored3\" is missing from icons/images"), reparsed.problems)
    }

    @Test fun withoutRemovesTheApp() {
        val key = "com.example.a/com.example.a.Main"
        val file = IconOverrideFile.EMPTY.with(key, IconOverride.FromPack("org.example.pack", "ic")).without(key)
        assertNull(file.lookup(key))
        assertFalse(file.render().contains("[[icon]]"))
    }

    @Test fun rendersAndReadsBackPackEntries() {
        val key = "com.example.notes/.Notes"
        val written = IconOverrideFile.EMPTY
            .with(key, IconOverride.FromPack("org.example.pack", "ic_notes"))
            .with("com.example.mail/com.example.mail.Main", IconOverride.Image(stored))
        val read = IconOverrideFile.parse(written.render(), hasImage)
        assertEquals(IconOverride.FromPack("org.example.pack", "ic_notes"), read.lookup(key))
        assertEquals(IconOverride.Image(stored), read.lookup("com.example.mail/com.example.mail.Main"))
        assertTrue(read.problems.isEmpty())
    }

    @Test fun reportsAnAppThatIsNotInstalled() {
        val file = IconOverrideFile.EMPTY
            .with("com.example.gone/com.example.gone.Main", IconOverride.Image(stored))
            .with("com.example.here/com.example.here.Main", IconOverride.Image(stored))
        assertEquals(
            listOf("icon override for an app that isn't here: com.example.gone/com.example.gone.Main (kept in overrides.toml)"),
            file.absent(setOf("com.example.here/com.example.here.Main")),
        )
    }
}
