package dev.omalauncher.theme

import java.io.File

/** Omarchy's colors.toml, mirroring the cascade in omarchy-theme-color. */
object ThemeColors {
    private const val HEX = "0123456789abcdef"

    private val LEGACY_ALIASES = listOf(
        "red" to "color1", "green" to "color2", "yellow" to "color3", "blue" to "color4", "magenta" to "color5", "cyan" to "color6",
        "bright_red" to "color9", "bright_green" to "color10", "bright_yellow" to "color11", "bright_blue" to "color12",
        "bright_magenta" to "color13", "bright_cyan" to "color14",
    )
    private val BRIGHT_ALIASES = listOf("red", "yellow", "green", "cyan", "blue", "magenta").map { "bright_$it" to it }
    private val ANSI_ALIASES = listOf(
        "background", "red", "green", "yellow", "blue", "magenta", "cyan", "foreground",
        "muted", "bright_red", "bright_green", "bright_yellow", "bright_blue", "bright_magenta",
        "bright_cyan", "bright_foreground",
    ).mapIndexed { n, key -> "color$n" to key }

    fun load(file: File): Map<String, String> = resolve(parse(file.readText()))

    fun parse(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (line in text.lineSequence()) {
            var at = 0
            while (at < line.length && paletteSpace(line[at])) at++
            val start = at
            while (at < line.length && paletteKey(line[at])) at++
            if (at == start) continue
            val keyEnd = at
            while (at < line.length && paletteSpace(line[at])) at++
            if (line.getOrNull(at) != '=') continue
            at++
            while (at < line.length && paletteSpace(line[at])) at++
            if (line.getOrNull(at) != '"') continue
            at++
            val end = line.indexOf('"', at)
            if (end < 0) continue
            out[line.substring(start, keyEnd)] = line.substring(at, end)
        }
        return when (out.size) {
            0 -> emptyMap()
            1 -> mapOf(out.entries.first().toPair())
            else -> out
        }
    }

    private fun paletteSpace(c: Char) =
        c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000b' || c == '\u000c'

    private fun paletteKey(c: Char) = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_'

    fun resolve(raw: Map<String, String>): Map<String, String> {
        val c = raw.toMutableMap()
        fun alias(
            key: String,
            from: String,
        ) {
            if (c[key].isNullOrEmpty()) c[from]?.let { c[key] = it }
        }
        fun default(
            key: String,
            value: () -> String?,
        ) {
            if (c[key].isNullOrEmpty()) value()?.let { c[key] = it }
        }

        default("background") { c["color0"] }
        default("foreground") { c["color7"] }
        // Legacy themes only define ANSI colorN.
        for ((key, from) in LEGACY_ALIASES) alias(key, from)
        alias("magenta", "purple")
        alias("bright_magenta", "bright_purple")

        default("light_foreground") { c["color7"] ?: c["foreground"] }
        default("bright_foreground") { c["color15"] ?: c["foreground"] }
        c["cursor"] = c["bright_foreground"] ?: c["foreground"] ?: "#ffffff"
        default("lighter_background") { c["color0"] ?: c["background"] }
        default("dark_foreground") { c["color8"] ?: c["foreground"] }
        default("muted") { c["color8"] ?: c["dark_foreground"] }
        default("selection") { c["selection_background"] ?: c["color8"] ?: c["color0"] ?: c["background"] }
        default("selection_background") { c["selection"] }
        default("selection_foreground") { c["bright_foreground"] }
        default("brown") { c["orange"]?.let { mix(it, "#000000", 0.5) } }
        default("dark_background") { c["background"]?.let { mix(it, "#000000", 0.25) } }
        default("darker_background") { c["background"]?.let { mix(it, "#000000", 0.5) } }
        for ((key, name) in BRIGHT_ALIASES) {
            default(key) { c[name]?.let { mix(it, "#ffffff", 0.2) } }
        }
        alias("purple", "magenta")
        alias("bright_purple", "bright_magenta")
        for ((key, from) in ANSI_ALIASES) alias(key, from)
        // theme_type is mode's older name: a theme may set either, and templates read both (Claude Code's base).
        alias("mode", "theme_type")
        default("mode") { if (luminance(c["background"] ?: "#000000") > 0.5) "light" else "dark" }
        c["theme_type"] = c.getValue("mode")
        return c
    }

    private val SECTION = Regex("""^\s*\[([^\]]*)]\s*$""")
    private val HEX_VALUE = Regex("""^(?:["'](?:0[xX]|#)?([0-9a-fA-F]{6})["'](?:\s*#.*)?|(?:0[xX])?([0-9a-fA-F]{6})(?:\s*#.*)?)$""")

    /** A theme older than colors.toml, as omarchy-theme-colors-from-alacritty reads it. */
    fun fromAlacritty(text: String): Map<String, String>? {
        val direct = HashMap<String, String>()
        val dotted = HashMap<String, String>()
        var section = ""
        for (line in text.lineSequence()) {
            if (line.trimStart().startsWith("[")) {
                section = SECTION.find(line)?.groupValues?.get(1) ?: ""
                continue
            }
            if (section.isEmpty()) continue
            val eq = line.indexOf('=').takeIf { it > 0 } ?: continue
            val key = line.substring(0, eq).trim()
            if (key.isEmpty() || key.startsWith("#")) continue
            val m = HEX_VALUE.find(line.substring(eq + 1).trim()) ?: continue
            val hex = "#" + (m.groupValues[1].ifEmpty { m.groupValues[2] }).lowercase()
            // `normal.black = …` under [colors] is colors.normal.black, below the section form.
            if (section == "colors" && '.' in key) dotted.putIfAbsent("$section.$key", hex) else direct.putIfAbsent("$section.$key", hex)
        }
        val all = dotted + direct
        val names = listOf("black", "red", "green", "yellow", "blue", "magenta", "cyan", "white")
        val normal = names.map { all["colors.normal.$it"] ?: return null }
        val bright = names.mapIndexed { i, n -> all["colors.bright.$n"] ?: normal[i] }
        val background = all["colors.primary.background"] ?: normal[0]
        val foreground = all["colors.primary.foreground"] ?: normal[7]
        val out = linkedMapOf("accent" to normal[4], "selection" to (all["colors.selection.background"] ?: foreground), "background" to background, "foreground" to foreground)
        val colors = listOf(background) + normal.subList(1, 7) + foreground + bright
        colors.forEachIndexed { i, c -> out["color$i"] = c }
        return out
    }

    fun mix(
        a: String,
        b: String,
        amount: Double,
    ): String {
        val x = rgb(a)
        val y = rgb(b)
        val out = IntArray(3) { i -> (x[i] * (1 - amount) + y[i] * amount + 0.5).toInt() }
        if (out.any { it !in 0..255 }) return "#%02x%02x%02x".format(out[0], out[1], out[2])
        return buildString(7) {
            append('#')
            for (v in out) {
                append(HEX[v ushr 4])
                append(HEX[v and 15])
            }
        }
    }

    fun rgb(hex: String): IntArray {
        val h = hex.removePrefix("#")
        return IntArray(3) { i -> h.substring(i * 2, i * 2 + 2).toInt(16) }
    }

    fun luminance(hex: String): Double = rgb(hex).let { (0.2126 * it[0] + 0.7152 * it[1] + 0.0722 * it[2]) / 255 }
}
