package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IconPackTest {
    @Test fun readsAppfilterComponents() {
        assertEquals("com.android.chrome" to "com.google.android.apps.chrome.Main", IconPack.appfilterComponent("ComponentInfo{com.android.chrome/com.google.android.apps.chrome.Main}"))
        // Short class names count from the package, as in the manifest.
        assertEquals("org.mozilla.firefox" to "org.mozilla.firefox.App", IconPack.appfilterComponent("ComponentInfo{org.mozilla.firefox/.App}"))
    }

    @Test fun skipsWhatIsNoComponent() {
        // Packs list placeholders like these for apps they haven't drawn yet.
        assertNull(IconPack.appfilterComponent("ComponentInfo{:LAUNCHER_ACTION_APP_DRAWER}"))
        assertNull(IconPack.appfilterComponent(""))
        assertNull(IconPack.appfilterComponent("ComponentInfo{com.example/}"))
    }

    @Test fun aComponentEntryBeatsThePackageEntry() {
        val filter = AppFilter(mapOf("com.example.mail" to "ic_mail_default", "com.example.mail/com.example.mail.Main" to "ic_mail"))
        assertEquals("ic_mail", filter.drawable("com.example.mail", "com.example.mail.Main"))
        assertEquals("ic_mail_default", filter.drawable("com.example.mail", "com.example.mail.Other"))
        assertNull(filter.drawable("com.example.other", "com.example.other.Main"))
    }

    @Test fun entriesAreTheComponentsOnly() {
        val filter = AppFilter(mapOf("com.example.mail" to "ic_mail_default", "com.example.mail/com.example.mail.Main" to "ic_mail"))
        assertEquals(listOf(PackEntry("com.example.mail", "com.example.mail.Main", "ic_mail")), filter.entries())
    }

    @Test fun coverSaysWhetherThePackDrawsTheApp() {
        assertEquals(Cover.NOT_IN_PACK, IconPack.coverOf(null) { true })
        assertEquals(Cover.COVERED, IconPack.coverOf("ic_mail") { it == "ic_mail" })
        assertEquals(Cover.FAILED, IconPack.coverOf("ic_mail") { false })
    }
}
