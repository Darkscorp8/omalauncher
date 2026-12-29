package dev.omalauncher.widgets.runtime

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.lang.Program
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal class WidgetFonts(
    private val program: Program,
    private val services: Services,
    private val report: (String) -> Unit,
    private val retract: (String) -> Unit,
) {
    private val fonts = mutableStateMapOf<String, FontFamily?>()
    private val problems = HashMap<String, String>()
    private val queue =
        FontRequestQueue(
            work = work,
            maxSources = MAX_FONTS,
            load = { src -> withContext(Dispatchers.IO) { load(src) } },
            settled = ::settled,
            exhausted = { report(LIMIT_MESSAGE) },
            retryDelay = { if (it is MissingFont) RETRY_MS else null },
        )

    var scope: CoroutineScope?
        get() = queue.scope
        set(value) { queue.scope = value }

    fun font(src: String): FontFamily? {
        queue.request(src)
        return fonts[src]
    }

    private fun settled(src: String, loaded: Result<FontFamily>) {
        val problem = loaded.exceptionOrNull()?.let { "font '$src' ${it.message ?: it}" }
        val previous = problems.remove(src)
        if (previous != null && previous != problem) retract(previous)
        if (problem != null) {
            problems[src] = problem
            if (problem != previous) report(problem)
        }
        fonts[src] = loaded.getOrNull()
    }

    fun revokeRemote() {
        if (queue.invalidate { it.startsWith("https://") }) retract(LIMIT_MESSAGE)
        fonts.keys.filter { it.startsWith("https://") }.forEach { fonts.remove(it) }
        problems.keys.filter { it.startsWith("https://") }.forEach { key -> problems.remove(key)?.let(retract) }
    }

    fun close() {
        queue.close()
        fonts.clear()
        problems.clear()
    }

    private class MissingFont(message: String) : IllegalStateException(message)

    private suspend fun load(src: String): FontFamily {
        val file =
            when {
                src.startsWith("asset:") -> program.asset(src.removePrefix("asset:"))?.let(::kept)
                src.startsWith("https://") -> services.remoteFile(src)
                else -> services.guestFile(src)?.takeIf { it.isFile }
            } ?: when {
                src.startsWith("asset:") -> throw IllegalStateException("couldn't be found")
                src.startsWith("https://") -> throw MissingFont("couldn't be downloaded")
                else -> throw MissingFont("couldn't be found")
            }
        val axis = fontWeightAxis(file)
        android.graphics.fonts.Font.Builder(file).build()
        // Compose picks a face per weight by fontWeight; one face alone it makes bold and italic itself.
        if (axis == null) return FontFamily(Font(file))
        val weights = (100..900 step 100).map { it.coerceIn(axis.first, axis.last) }.distinct()
        return FontFamily(weights.map { w -> Font(file, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w))) })
    }

    /** Android loads fonts from files. */
    private fun kept(bytes: ByteArray): File {
        val file = File(File(System.getProperty("java.io.tmpdir"), "owl-fonts").apply { mkdirs() }, sha256Hex(bytes))
        if (file.length() != bytes.size.toLong()) AtomicFiles.write(file, bytes)
        return file
    }

    private companion object {
        private const val MAX_FONTS = 8

        private const val LIMIT_MESSAGE = "a widget can use up to 8 fonts"
        private const val RETRY_MS = 60_000L
        private val work = FontWorkGate()
    }
}
