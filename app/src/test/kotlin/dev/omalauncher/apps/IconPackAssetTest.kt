package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Test
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.lang.reflect.Proxy
import kotlin.random.Random

class IconPackAssetTest {
    private class TrackingInput(private val failClose: Boolean = false) : ByteArrayInputStream(byteArrayOf(1, 2, 3)) {
        var closed = 0
        override fun close() {
            closed++
            super.close()
            if (failClose) error("cannot close asset")
        }
    }

    private fun parser(input: TrackingInput, fail: Boolean): XmlPullParser =
        Proxy.newProxyInstance(XmlPullParser::class.java.classLoader, arrayOf(XmlPullParser::class.java)) { _, method, args ->
            when (method.name) {
                "setInput" -> {
                    assertEquals(1, (args[0] as InputStream).read())
                    assertEquals(0, input.closed)
                    assertEquals(null, args[1])
                    if (fail) error("parser cannot read")
                    null
                }
                "next" -> XmlPullParser.END_DOCUMENT
                else -> error("unexpected call: ${method.name}")
            }
        } as XmlPullParser

    @Test
    fun parserConsumesOwnedStreamAndClosesAfterSuccessOrFailure() {
        for (fail in listOf(false, true)) {
            val input = TrackingInput()
            val map = linkedMapOf("old" to "unchanged")
            val result = runCatching { IconPack.readAssetFilter(input, map) { parser(input, fail) } }
            assertEquals(!fail, result.isSuccess)
            assertEquals(1, input.closed)
            assertEquals(mapOf("old" to "unchanged"), map)
        }
        val input = TrackingInput()
        assertEquals(true, runCatching { IconPack.readAssetFilter(input, HashMap()) { error("factory cannot start") } }.isFailure)
        assertEquals(1, input.closed)
    }

    @Test
    fun closeFailureIsPropagatedAndDoesNotHideParserFailure() {
        val input = TrackingInput(failClose = true)
        val failure = runCatching { IconPack.readAssetFilter(input, HashMap()) { parser(input, false) } }.exceptionOrNull()
        assertEquals("cannot close asset", failure?.message)
        assertEquals(1, input.closed)

        val both = TrackingInput(failClose = true)
        val primary = runCatching { IconPack.readAssetFilter(both, HashMap()) { parser(both, true) } }.exceptionOrNull()
        assertEquals("parser cannot read", primary?.message)
        assertEquals(listOf("cannot close asset"), primary?.suppressed?.map { it.message })
        assertEquals(1, both.closed)
    }

    @Test
    fun componentRangesMatchOriginalTrimPrefixSuffixAndSlashRules() {
        val random = Random(604)
        val chars = "abc./{} \t\r\n\u000b\u00a0\u2003é$:_"
        val pieces = listOf("", "/", "ComponentInfo{", "}", " / ", "pkg/.Main", "pkg/Class", ":LAUNCHER_ACTION_APP_DRAWER")
        repeat(10000) {
            val value = buildString {
                repeat(random.nextInt(1, 8)) {
                    if (random.nextBoolean()) append(pieces.random(random)) else repeat(random.nextInt(0, 10)) { append(chars.random(random)) }
                }
            }
            val inner = value.trim().removePrefix("ComponentInfo{").removeSuffix("}")
            val pkg = inner.substringBefore('/', "").trim()
            val cls = inner.substringAfter('/', "").trim()
            val expected = if (pkg.isEmpty() || cls.isEmpty()) null else pkg to if (cls.startsWith('.')) pkg + cls else cls
            assertEquals(value, expected, IconPack.appfilterComponent(value))
        }
    }
}
