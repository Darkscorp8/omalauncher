package dev.omalauncher.storage

import dev.omalauncher.ui.files.FilesFs
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneFoldersTest {
    @Test fun aGrantedFolderOpensAsTheGrant() {
        val grants = listOf("Pictures" to "Pictures", "Download/X" to "X", "Pictures/Trips" to "Trips")
        assertEquals("phone:/Pictures", FilesFs.viaGrant("/sdcard/Pictures", grants))
        assertEquals("phone:/Pictures/Screenshots/a b", FilesFs.viaGrant("/sdcard/Pictures/Screenshots/a b", grants))
        assertEquals("the innermost grant", "phone:/Trips/2026", FilesFs.viaGrant("/sdcard/Pictures/Trips/2026", grants))
        assertEquals("phone:/X", FilesFs.viaGrant("/sdcard/Download/X", grants))
    }

    @Test fun otherPathsStayWhereTheyAre() {
        val grants = listOf("Pictures" to "Pictures", "Download/X" to "X", "" to "whole storage")
        for (path in listOf("/sdcard", "/sdcard/DCIM", "/sdcard/Picturesque", "/sdcard/Download", "/root/sdcard/Pictures", "phone:/Pictures")) {
            assertEquals(path, null, FilesFs.viaGrant(path, grants))
        }
    }

    @Test fun storagePathsOnlyForTheSharedStorage() {
        val own = "com.android.externalstorage.documents"
        assertEquals("Pictures", storagePathOf(own, "primary:Pictures"))
        assertEquals("Download/X", storagePathOf(own, "primary:Download/X"))
        assertEquals("a memory card", null, storagePathOf(own, "1234-ABCD:Pictures"))
        assertEquals("a cloud drive", null, storagePathOf("com.google.android.apps.docs.storage", "primary:Pictures"))
    }
}
