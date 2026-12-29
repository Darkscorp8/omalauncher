package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class Sha256Test {
    @Test fun allByteValuesUseTheOldLowercaseEncoding() {
        val all = ByteArray(256) { it.toByte() }
        assertEquals(all.joinToString("") { "%02x".format(it) }, all.hex())
        assertEquals("", byteArrayOf().hex())
        val random = Random(42)
        repeat(100) {
            val bytes = random.nextBytes(random.nextInt(0, 513))
            assertEquals(bytes.joinToString("") { "%02x".format(it) }, bytes.hex())
        }
    }

    @Test fun knownDigestsStayIdentical() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", sha256Hex(byteArrayOf()))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256Hex("abc".toByteArray()))
    }
}
