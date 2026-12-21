package dev.omalauncher.linux

import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontStyle
import android.util.Log
import androidx.annotation.MainThread
import androidx.compose.ui.text.font.FontFamily
import dev.omalauncher.R
import dev.omalauncher.system.AccountingAccuracy
import dev.omalauncher.system.MemoryBudget
import dev.omalauncher.system.MemoryPool
import dev.omalauncher.system.PoolRole
import dev.omalauncher.system.ReclaimStage
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.LauncherStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

@MainThread
class LauncherFont(
    private val proot: Proot,
    private val style: StyleStore,
    private val resources: Resources,
) {
    private val cache = File(proot.filesDir, CACHE)

    private val uiCache = File(proot.filesDir, UI_CACHE)

    private val system: FontFamily by lazy {
        SYSTEM_MONO.takeIf { File(it).isFile }?.let { typeface(listOf(Face(400, false, it)), guestPaths = false, systemFallback = "monospace") }
            ?: FontFamily.Monospace
    }

    /**
     * noto_symbols.ttf is Noto Sans Symbols 2's Miscellaneous Technical and Dingbats (U+2300–23FF, U+2700–27BF) without
     * the characters that default to emoji, with Android monospace's ascent and descent (928/-244 of 1000); made with
     * fontTools; SIL OFL 1.1. Compose's FontFamily picks a face by weight and never falls back per character, so it's
     * one Android Typeface with fallbacks.
     */
    private val symbols by lazy { listOf(single(R.font.noto_symbols), single(R.font.nerd_symbols)) }

    private var shown: List<Face>? = null

    fun restore() {
        val family = style.style[Style.FONT]
        show(if (family == Style.SYSTEM_FONT) null else cached(family, cache), null)
    }

    suspend fun apply() {
        val family = style.style[Style.FONT]
        if (family == Style.SYSTEM_FONT) return show(null, null)
        val faces = withContext(Dispatchers.IO) { cached(family, cache) ?: find(family, monospace = true).also { save(family, it, cache) } }
        if (faces == shown) return
        val font = withContext(Dispatchers.IO) { load(faces, monospace = true) }
        if (style.style[Style.FONT] == family) show(faces, font)
    }

    suspend fun applyUi() {
        val family = style.style[Style.UI_FONT]
        if (family == Style.SAME) return showUi(null)
        val font = withContext(Dispatchers.IO) { uiFamily(family) }
        if (style.style[Style.UI_FONT] == family) showUi(font)
    }

    private fun uiFamily(family: String): FontFamily? {
        if (family in SYSTEM_FAMILIES) return build(symbols.first(), symbols.drop(1), systemFallback = family)
        val faces = cached(family, uiCache) ?: find(family, monospace = false).also { save(family, it, uiCache) }
        return load(faces, monospace = false)
    }

    private fun showUi(font: FontFamily?) {
        LauncherStyle.uiFont = font
    }

    private fun show(
        faces: List<Face>?,
        font: FontFamily?,
    ) {
        val built = font ?: faces?.let { load(it, monospace = true) }
        LauncherStyle.font = built ?: system
        shown = faces.takeIf { built != null }
    }

    fun forget() {
        show(null, null)
        cache.delete()
        uiCache.delete()
        synchronized(loaded) { loaded.clear() }
    }

    private val loaded = HashMap<String, FontFamily?>()

    fun register(budget: MemoryBudget) {
        budget.registerPool(
            object : MemoryPool {
                override val id = "fonts"
                override val role = PoolRole.CACHE
                override val accuracy = AccountingAccuracy.ESTIMATED
                override val stage = ReclaimStage.STAGE_1_OBSOLETE_AND_UNUSED

                override fun bytes(): Long = synchronized(loaded) { loaded.values.count { it != null } * ESTIMATED_FONT_BYTES }

                override fun entries(): Int = synchronized(loaded) { loaded.size }

                override fun reclaim(
                    targetBytes: Long,
                    aggressive: Boolean,
                ): Long =
                    synchronized(loaded) {
                        val before = loaded.values.count { it != null } * ESTIMATED_FONT_BYTES
                        loaded.clear()
                        before
                    }
            },
        )
    }

    suspend fun family(name: String): FontFamily? {
        synchronized(loaded) {
            if (name in loaded) return loaded[name]
        }
        return withContext(Dispatchers.IO) { load(cached(name, cache) ?: find(name, monospace = true), monospace = true) }.also {
            synchronized(loaded) { loaded[name] = it }
        }
    }

    private fun find(
        family: String,
        monospace: Boolean,
    ): List<Face> {
        val faces = mutableListOf<Face>()
        runCatching { proot.run("fc-list -f '%{weight}\\t%{slant}\\t%{file}\\n' " + shellQuote(pattern(family, monospace)), GuestOwner.System(Subsystem.FONTS)) { line -> parse(line)?.let(faces::addAll) } }
            .onFailure { Log.w(TAG, "can't list $family's files", it) }
        return faces.distinctBy { it.weight to it.italic }
    }

    private fun cached(
        family: String,
        file: File,
    ): List<Face>? {
        val lines = runCatching { file.readLines() }.getOrNull() ?: return null
        return cachedFaces(lines, family)?.takeIf { faces -> faces.all { proot.guestFile(it.path)?.isFile == true } }
    }

    private fun save(
        family: String,
        faces: List<Face>,
        file: File,
    ) {
        runCatching { file.writeText((listOf(family) + faces.map(Face::encode)).joinToString("\n", postfix = "\n")) }
            .onFailure { Log.w(TAG, "can't remember the font", it) }
    }

    private fun load(
        faces: List<Face>,
        monospace: Boolean,
    ): FontFamily? = typeface(faces, guestPaths = true, systemFallback = if (monospace) "monospace" else "sans-serif")

    private fun typeface(
        faces: List<Face>,
        guestPaths: Boolean,
        systemFallback: String,
    ): FontFamily? = faceFamily(faces, guestPaths)?.let { build(it, symbols, systemFallback) }

    private fun build(
        primary: android.graphics.fonts.FontFamily,
        fallbacks: List<android.graphics.fonts.FontFamily>,
        systemFallback: String,
    ): FontFamily? =
        runCatching {
            val typeface =
                Typeface.CustomFallbackBuilder(primary)
                    .apply { fallbacks.forEach(::addCustomFallback) }
                    .setSystemFallback(systemFallback)
                    .build()
            FontFamily(androidx.compose.ui.text.font.Typeface(typeface))
        }.onFailure { Log.w(TAG, "can't build the font", it) }.getOrNull()

    private fun faceFamily(
        faces: List<Face>,
        guestPaths: Boolean,
    ): android.graphics.fonts.FontFamily? {
        val fonts =
            faces.mapNotNull { face ->
                // Paths fontconfig in the guest gave, so read as the guest sees them.
                val file = (if (guestPaths) proot.guestFile(face.path) else File(face.path)) ?: return@mapNotNull null
                // A variable font's file is every weight; the axis picks this one, as Compose's Font(file) does.
                runCatching {
                    Font.Builder(file)
                        .setWeight(face.weight)
                        .setSlant(if (face.italic) FontStyle.FONT_SLANT_ITALIC else FontStyle.FONT_SLANT_UPRIGHT)
                        .setFontVariationSettings("'wght' ${face.weight}")
                        .build()
                }.getOrNull()
            }
        if (fonts.isEmpty()) return null
        return runCatching { android.graphics.fonts.FontFamily.Builder(fonts.first()).apply { fonts.drop(1).forEach(::addFont) }.build() }
            .onFailure { Log.w(TAG, "can't build the font", it) }
            .getOrNull()
    }

    private fun single(font: Int) = android.graphics.fonts.FontFamily.Builder(Font.Builder(resources, font).build()).build()

    data class Face(
        val weight: Int,
        val italic: Boolean,
        val path: String,
    ) {
        fun encode() = "$weight\t$italic\t$path"

        companion object {
            fun decode(line: String): Face? {
                val (weight, italic, path) = line.split('\t', limit = 3).takeIf { it.size == 3 } ?: return null
                return Face(weight.toIntOrNull() ?: return null, italic.toBooleanStrict(), path)
            }
        }
    }

    companion object {
        private const val TAG = "launcher-font"
        private const val ESTIMATED_FONT_BYTES = 256L * 1024L

        internal const val CACHE = "launcher-font"
        internal const val UI_CACHE = "launcher-ui-font"

        val SYSTEM_FAMILIES =
            listOf(
                "sans-serif", "sans-serif-thin", "sans-serif-light", "sans-serif-condensed", "sans-serif-condensed-light",
                "sans-serif-medium", "sans-serif-black", "sans-serif-smallcaps", "serif", "monospace", "cursive",
            )

        /** The file AOSP's fonts.xml names for "monospace". */
        private const val SYSTEM_MONO = "/system/fonts/DroidSansMono.ttf"

        /** fontconfig's weights and the CSS weights they are, thin to black. */
        private val WEIGHTS = listOf(0 to 100, 40 to 200, 50 to 300, 80 to 400, 100 to 500, 180 to 600, 200 to 700, 205 to 800, 210 to 900)

        /** Android reads TrueType and OpenType files; fontconfig also lists bitmap fonts. */
        private val READABLE = Regex("\\.(ttf|otf|ttc)$", RegexOption.IGNORE_CASE)

        /**
         * The faces one line of fc-list gives: `80\t0\t/usr/share/fonts/a.ttf`, or
         * for a variable font `[0 210]\t0\t...`, every weight in its range.
         */
        fun parse(line: String): List<Face>? {
            val (weight, slant, path) = line.split('\t', limit = 3).takeIf { it.size == 3 } ?: return null
            if (!READABLE.containsMatchIn(path)) return null
            val italic = (range(slant)?.first ?: return null) > 0
            val (low, high) = range(weight) ?: return null
            val weights =
                if (low == high) {
                    listOf(WEIGHTS.minBy { abs(it.first - low) }.second)
                } else {
                    WEIGHTS.filter { it.first in low..high }.map { it.second }
                }
            return weights.map { Face(it, italic, path) }
        }

        private fun range(value: String): Pair<Int, Int>? {
            val numbers = value.trim('[', ']', ' ').split(' ').map { it.toDoubleOrNull()?.toInt() ?: return null }
            return numbers.firstOrNull()?.let { it to numbers.last() }
        }

        /** fontconfig's pattern syntax gives `\`, `-`, `:` and `,` meanings; a family name keeps them literal. */
        fun escape(family: String) = family.replace(Regex("[\\\\:,\\-]")) { "\\" + it.value }

        fun pattern(
            family: String,
            monospace: Boolean,
        ) = (if (monospace) ":spacing=100" else "") + ":family=" + escape(family)

        fun cachedFaces(
            lines: List<String>,
            family: String,
        ): List<Face>? = if (lines.firstOrNull() != family) null else lines.drop(1).mapNotNull(Face::decode).takeIf { it.isNotEmpty() }
    }
}
