package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Locale

private const val AT = "https://example.test"

class MarketSourcesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val published =
        listOf("index.json", "index.json.sig").associateWith { name ->
            requireNotNull(javaClass.getResourceAsStream("/signed-source/$name")).use { it.readBytes() }
        }

    private fun web(files: Map<String, ByteArray>): (String) -> ByteArray =
        { url -> files[url.removePrefix("$AT/")] ?: throw IOException("HTTP 404 for $url") }

    private fun sources() = MarketSources(folder.root.resolve("sources.json"))

    private fun MarketSources.read(
        source: MarketSource,
        files: Map<String, ByteArray>,
    ) = entries(source, "index.json", "widget", Locale.US, web(files))

    private fun keys() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun signed(
        keys: KeyPair,
        generated: String,
    ): Map<String, ByteArray> {
        val list = """{"format": 1, "generated": "$generated", "widgets": []}""".toByteArray()
        val signature =
            Signature.getInstance("SHA256withECDSA").run {
                initSign(keys.private)
                update(list)
                sign()
            }
        val encode = Base64.getEncoder()
        val sig = "${encode.encodeToString(keys.public.encoded)}\n${encode.encodeToString(signature)}\n"
        return mapOf("index.json" to list, "index.json.sig" to sig.toByteArray())
    }

    @Test
    fun whatOwlSimPublishesIsReadByItsSignature() {
        val sources = sources()
        val source = sources.probe("$AT/", null, web(published))
        assertTrue(source.key != null)
        sources.add(source)
        val entry = sources.read(source, published).single()
        assertEquals("probe/greeting", entry.id)
        assertEquals("$AT probe/greeting", entry.key)
        assertEquals("$AT/widgets/probe/greeting/widget.owl", entry.path)
        val kept = sources().apply { load() }.list.last()
        assertEquals(source.key, kept.key)
        assertEquals(1, kept.seen.size)
    }

    @Test
    fun aChangedListAndAnotherKeyAreRefused() {
        val sources = sources()
        val source = sources.probe(AT, null, web(published))
        val changed = published + ("index.json" to published.getValue("index.json") + ' '.code.toByte())
        assertThrows(IOException::class.java) { sources.read(source, changed) }
        assertThrows(IOException::class.java) { sources.read(source, published - "index.json.sig") }
        assertThrows(IOException::class.java) { sources.read(source, signed(keys(), "2030-01-01T00:00:00Z")) }
        assertThrows(IOException::class.java) { sources.probe(AT, "another", web(published)) }
    }

    @Test
    fun anOlderListThanOneSeenIsRefused() {
        val keys = keys()
        val sources = sources()
        val newer = signed(keys, "2026-12-28T10:00:00Z")
        val source = sources.probe(AT, null, web(newer))
        sources.add(source)
        sources.read(source, newer)
        assertThrows(IOException::class.java) { sources.read(sources.list.last(), signed(keys, "2026-12-27T10:00:00Z")) }
    }
}
