package dev.omalauncher.widgets.lang

import java.net.URLEncoder
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.time.temporal.TemporalQueries
import java.util.Base64
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.random.Random

class Args(
    val args: List<Value>,
    val host: Host?,
) {
    val size get() = args.size

    operator fun get(i: Int): Value = args.getOrElse(i) { Null }

    fun num(i: Int): Double = get(i).let { if (it is Num) it.v else it.num() ?: 0.0 }

    fun num(
        i: Int,
        default: Double,
    ): Double = if (i < args.size) get(i).let { if (it is Num) it.v else it.num() ?: default } else default

    fun int(
        i: Int,
        default: Int,
    ): Int = if (i < args.size) get(i).num()?.toInt() ?: default else default

    fun str(i: Int): String = get(i).let { if (it == Null) "" else it.toString() }

    fun list(i: Int): List<Value> =
        when (val v = get(i)) {
            is Lst -> v.items
            is Obj -> v.fields.values.toList()
            Null -> emptyList()
            else -> listOf(v)
        }

    fun fn(i: Int): Fn = get(i) as? Fn ?: throw WidgetError("argument ${i + 1} must be a function like x => x.name")

    fun tick(n: Int) = host?.budget?.tick(n)
}

class Builtin(
    val min: Int,
    val max: Int,
    val pure: Boolean = true,
    val impl: (Args) -> Value,
) {
    fun strict() = Builtin(min, max, pure) { a -> if (a[0] == Null) Null else impl(a) }
}

object Builtins {
    const val MAX_LIST = 1000

    val theme =
        setOf(
            "accent", "background", "foreground", "muted", "surface", "border",
            "red", "green", "yellow", "blue", "magenta", "cyan", "orange", "purple", "brown", "white", "black",
            "bright_red", "bright_green", "bright_yellow", "bright_blue", "bright_magenta", "bright_cyan",
            "bright_foreground", "dark_foreground", "lighter_background", "dark_background", "selection", "cursor",
        ) + (0..15).map { "color$it" }

    val constants = mapOf("pi" to Num(PI), "transparent" to Col(null, 0))

    val actions = mapOf("terminal" to 1..2, "app" to 1..1, "run" to 1..1, "post" to 1..3, "url" to 1..1, "launcher" to 1..1, "refresh" to 0..1, "media" to 1..2, "androidApp" to 1..1, "copy" to 1..1, "notify" to 1..2, "notifyCancel" to 1..1, "volume" to 1..2, "notification" to 1..5, "screen" to 0..0, "close" to 0..0, "torch" to 1..1, "dnd" to 1..1, "share" to 1..1, "haptic" to 0..1, "sound" to 1..1, "open" to 1..1, "ask" to 1..2, "appAction" to 2..2, "appShortcut" to 1..1, "workApps" to 1..1, "shortcuts" to 1..1, "send" to 2..2, "emit" to 1..2, "pressKey" to 1..1, "typeText" to 1..1, "latch" to 1..2, "settings" to 1..1, "pickImages" to 0..0, "pickImage" to 0..0, "speech" to 1..1, "web" to 1..1, "location" to 1..1, "airpods" to 1..2, "calendar" to 1..2, "calls" to 1..2, "paste" to 0..0, "sms" to 1..3, "storage" to 1..4, "webSearch" to 1..2, "steps" to 1..1, "act" to 1..2)

    private fun lst(items: List<Value>) = Lst(capped(items))

    private fun capped(items: List<Value>) = if (items.size > MAX_LIST) items.subList(0, MAX_LIST) else items

    private fun entriesOf(o: Obj): List<Value> =
        if (o.fields.size <= MAX_LIST) o.fields.map { (k, v) -> Obj(mapOf("key" to Str(k), "value" to v)) }
        else o.fields.asSequence().take(MAX_LIST).map { (k, v) -> Obj(mapOf("key" to Str(k), "value" to v)) }.toList()

    private fun keysOf(o: Obj): List<Value> =
        if (o.fields.size <= MAX_LIST) o.fields.keys.map(::Str)
        else o.fields.keys.asSequence().take(MAX_LIST).map(::Str).toList()

    private fun valuesOf(o: Obj): List<Value> =
        if (o.fields.size <= MAX_LIST) o.fields.values.toList()
        else o.fields.values.take(MAX_LIST)

    fun iterable(v: Value): List<Value> =
        when (v) {
            is Lst -> capped(v.items)
            is Obj -> capped(entriesOf(v))
            else -> emptyList()
        }

    private fun n(d: Double) = Num(d)

    private fun math(f: (Double) -> Double) = Builtin(1, 1) { a -> n(f(a.num(0))) }.strict()

    private fun compare(
        a: Value,
        b: Value,
    ): Int {
        val x = a.num()
        val y = b.num()
        // Double.compareTo orders -0.0 below 0.0.
        return if (x != null && y != null) (x + 0.0).compareTo(y + 0.0) else a.toString().compareTo(b.toString())
    }

    fun argb(
        v: Value,
        host: Host?,
    ): Int? =
        when (v) {
            is Col -> (v.theme?.let { host?.theme(it) } ?: v.argb).let { withAlpha(it, v.alpha) }
            is Str -> if (v.v.startsWith("#")) parseHex(v.v) else host?.theme(v.v)
            else -> null
        }

    fun withAlpha(
        argb: Int,
        alpha: Float,
    ): Int = if (alpha >= 1f) argb else ((((argb ushr 24) and 0xff) * alpha).toInt() shl 24) or (argb and 0xffffff)

    fun color(
        v: Value,
        host: Host?,
    ): Col? =
        when (v) {
            is Col -> v
            is Str -> if (v.v.startsWith("#")) parseHex(v.v)?.let { Col(null, it) } else if (v.v in theme) Col(v.v, 0xff888888.toInt()) else null
            else -> null
        }

    private fun rgb(
        r: Double,
        g: Double,
        b: Double,
        a: Double,
    ): Col {
        fun c(x: Double) = (x.coerceIn(0.0, 255.0) + 0.5).toInt()
        return Col(null, (c(a * 255) shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b))
    }

    private fun hsl(
        h: Double,
        s: Double,
        l: Double,
        a: Double,
    ): Col {
        val hh = ((h % 360) + 360) % 360 / 60
        val c = (1 - kotlin.math.abs(2 * l - 1)) * s
        val x = c * (1 - kotlin.math.abs(hh % 2 - 1))
        val (r, g, b) =
            when (hh.toInt()) {
                0 -> Triple(c, x, 0.0)
                1 -> Triple(x, c, 0.0)
                2 -> Triple(0.0, c, x)
                3 -> Triple(0.0, x, c)
                4 -> Triple(x, 0.0, c)
                else -> Triple(c, 0.0, x)
            }
        val m = l - c / 2
        return rgb((r + m) * 255, (g + m) * 255, (b + m) * 255, a)
    }

    private fun gradient(
        radial: Boolean,
        a: Args,
        coords: Int,
    ): Gradient {
        val colors = a.list(coords).mapNotNull { color(it, a.host) }
        if (colors.size < 2) throw WidgetError("a gradient needs at least two colors")
        return Gradient(radial, (0 until coords).map { a.num(it).toFloat() }, colors)
    }

    private val regexCache = HashMap<String, Regex>()

    private val WHITESPACE = Regex("\\s+")

    private fun regex(p: String) =
        synchronized(regexCache) {
            if (regexCache.size >= 256) regexCache.clear()
            regexCache.getOrPut(p) { Regex(p) }
        }

    /** Android's regex engine (ICU, native) can't be interrupted or given a deadline; `(.*a){20}b` backtracks for minutes on 25 characters. */
    private val regexThreads =
        Executors.newCachedThreadPool { r ->
            Thread(r, "owl-regex").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }

    private const val REGEX_MS = 500L

    private val slowPatterns = Collections.synchronizedSet(HashSet<String>())

    private fun <T> matching(
        p: String,
        budget: Budget?,
        block: (Regex) -> T,
    ): T {
        val slow = "the pattern \"$p\" takes too long: a repeated group with a repeat inside, like (a+)+ or (.*x){5}, or .* " +
            "several times over long text, tries ever more ways to match; it's off until the launcher restarts"
        val many = "match() and matchAll() take too long in all in one update; match fewer or shorter texts"
        if (p in slowPatterns) throw WidgetError(slow)
        val own = TimeUnit.MILLISECONDS.toNanos(REGEX_MS)
        val wait = minOf(own, budget?.regexLeft() ?: own)
        if (wait <= 0) throw WidgetError(many)
        val r = regex(p)
        val started = System.nanoTime()
        val task = regexThreads.submit(Callable { block(r) })
        try {
            return task.get(wait, TimeUnit.NANOSECONDS)
        } catch (e: TimeoutException) {
            if (wait < own) throw WidgetError(many)
            slowPatterns.add(p)
            throw WidgetError(slow)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } finally {
            budget?.regexSpent(System.nanoTime() - started)
        }
    }

    private val timeFormats = HashMap<String, DateTimeFormatter>()

    private var timeFormatsLocale: Locale? = null

    private fun timeFormat(
        pattern: String,
        language: String,
    ): DateTimeFormatter {
        val default = Locale.getDefault()
        return synchronized(timeFormats) {
            if (default != timeFormatsLocale) {
                timeFormats.clear()
                timeFormatsLocale = default
            }
            timeFormats.getOrPut(if (language == "") pattern else "$pattern\u0000$language") {
                val locale = if (language == "") default else Locale.forLanguageTag(language)
                DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(locale)
            }
        }
    }

    private fun zone(v: Value): ZoneId =
        if (v == Null || v.toString() == "") {
            ZoneId.systemDefault()
        } else {
            runCatching { ZoneId.of(v.toString()) }.getOrElse { throw WidgetError("unknown time zone '$v'; use a name like \"Europe/Berlin\" or an offset like \"+02:00\"") }
        }

    private fun fmtTime(
        seconds: Double,
        pattern: String,
        zone: ZoneId,
        language: String,
    ): String {
        val at = Instant.ofEpochMilli((seconds * 1000).toLong()).atZone(zone)
        return runCatching { timeFormat(pattern, language).format(at) }.getOrElse { throw WidgetError("bad time pattern '$pattern'") }
    }

    private val isoTime = Regex("(\\d{4})-(\\d{2})-(\\d{2})(?:[T ](\\d{2}):(\\d{2})(?::(\\d{2})(?:[.,](\\d{1,9}))?)?)? ?(Z|[+-]\\d{2}(?::?\\d{2})?)?", RegexOption.IGNORE_CASE)

    /** iCalendar's basic form: 20261017, 20261017T1004, 20261017T100405Z. */
    private val basicTime = Regex("(\\d{4})(\\d{2})(\\d{2})(?:T(\\d{2})(\\d{2})(\\d{2})?)?(Z)?", RegexOption.IGNORE_CASE)

    /** java.time's RFC_1123_DATE_TIME only reads GMT and offsets, not these zone names RFC 822 dates (RSS feeds) use. */
    private val rfc822Zones = mapOf("UT" to "+0000", "UTC" to "+0000", "Z" to "+0000", "EST" to "-0500", "EDT" to "-0400", "CST" to "-0600", "CDT" to "-0500", "MST" to "-0700", "MDT" to "-0600", "PST" to "-0800", "PDT" to "-0700")

    private fun parseTime(
        text: String,
        pattern: String,
        zone: ZoneId,
    ): Value {
        val s = text.trim()
        if (pattern != "") {
            // Dates come from APIs and feeds, which name months and days in English whatever the phone's language.
            val f = runCatching { timeFormat(pattern, "en") }.getOrElse { throw WidgetError("bad time pattern '$pattern'") }
            val t = runCatching { f.parse(s) }.getOrNull() ?: return Null
            val today = LocalDate.now(zone)
            val date =
                t.query(TemporalQueries.localDate())
                    ?: if (t.isSupported(ChronoField.MONTH_OF_YEAR) && t.isSupported(ChronoField.DAY_OF_MONTH)) {
                        runCatching { today.withMonth(t.get(ChronoField.MONTH_OF_YEAR)).withDayOfMonth(t.get(ChronoField.DAY_OF_MONTH)) }.getOrNull() ?: return Null
                    } else {
                        today
                    }
            val time = t.query(TemporalQueries.localTime()) ?: LocalTime.MIDNIGHT
            return epoch(ZonedDateTime.of(date, time, t.query(TemporalQueries.zone()) ?: zone))
        }
        val iso = isoTime.matchEntire(s)
        val m = iso ?: basicTime.matchEntire(s)
        if (m != null) {
            val g = m.groupValues
            fun part(i: Int) = g[i].toIntOrNull() ?: 0
            val nanos = if (iso != null && g[7] != "") g[7].padEnd(9, '0').toInt() else 0
            val offset = g.last().uppercase()
            val at = runCatching { LocalDateTime.of(part(1), part(2), part(3), part(4), part(5), part(6), nanos) }.getOrNull() ?: return Null
            // ZoneOffset reads Z, +02, +0200 and +02:00.
            return epoch(at.atZone(if (offset == "") zone else runCatching { ZoneOffset.of(offset) }.getOrNull() ?: return Null))
        }
        val named = s.substringAfterLast(' ')
        val rfc = rfc822Zones[named.uppercase()]?.let { s.dropLast(named.length) + it } ?: s
        return runCatching { epoch(ZonedDateTime.parse(rfc, DateTimeFormatter.RFC_1123_DATE_TIME)) }.getOrDefault(Null)
    }

    private fun epoch(t: ZonedDateTime) = n(t.toEpochSecond() + t.nano / 1e9)

    private fun fmtAgo(seconds: Double): String {
        val s = kotlin.math.abs(seconds)
        val short =
            when {
                s < 60 -> return "now"
                s < 3600 -> "${(s / 60).toLong()}m"
                s < 86400 -> "${(s / 3600).toLong()}h"
                s < 7 * 86400 -> "${(s / 86400).toLong()}d"
                s < 365 * 86400 -> "${(s / (7 * 86400)).toLong()}w"
                else -> "${(s / (365 * 86400)).toLong()}y"
            }
        return if (seconds < 0) "in $short" else short
    }

    private val compactUnits = listOf("", "k", "M", "B", "T")

    private fun fmtNum(
        x: Double,
        digits: Int?,
        compact: Boolean,
        sign: Boolean,
    ): String {
        if (x.isNaN() || x.isInfinite()) return Num(x).toString()
        val locale = Locale.getDefault()
        fun digitsFor(v: Double) = digits?.coerceIn(0, 10) ?: if (compact && kotlin.math.abs(v) < 10) 1 else 0

        fun shown(
            v: Double,
            d: Int,
        ) = Math.round(kotlin.math.abs(v) * Math.pow(10.0, d.toDouble())) / Math.pow(10.0, d.toDouble())
        var v = x
        var unit = 0
        var d = digitsFor(v)
        while (compact && unit < compactUnits.size - 1 && shown(v, d) >= 1000) {
            v /= 1000
            unit++
            d = digitsFor(v)
        }
        if (kotlin.math.abs(v) < 0.5 / Math.pow(10.0, d.toDouble())) v = 0.0
        var s = String.format(locale, if (compact) "%.${d}f" else "%,.${d}f", v)
        if (compact && digits == null && d > 0) {
            // Arabic writes ١٫٠.
            val symbols = DecimalFormatSymbols.getInstance(locale)
            s = s.trimEnd(symbols.zeroDigit).trimEnd(symbols.decimalSeparator)
        }
        return (if (sign && v > 0) "+" else "") + s + compactUnits[unit]
    }

    private const val HASH_START = -2128831035
    private const val HASH_PRIME = 0x01000193

    private fun hashValue(start: Int, value: Value): Int {
        var h = start
        if (value is Num) {
            val v = value.v
            if (v >= -999.0 && v <= 999.0 && v == v.toInt().toDouble()) {
                var n = v.toInt()
                if (n < 0) {
                    h = (h xor '-'.code) * HASH_PRIME
                    n = -n
                }
                if (n >= 100) {
                    h = (h xor ('0'.code + n / 100)) * HASH_PRIME
                    h = (h xor ('0'.code + n / 10 % 10)) * HASH_PRIME
                } else if (n >= 10) {
                    h = (h xor ('0'.code + n / 10)) * HASH_PRIME
                }
                return (h xor ('0'.code + n % 10)) * HASH_PRIME
            }
        }
        for (c in value.toString()) h = (h xor c.code) * HASH_PRIME
        return h
    }

    /** FNV-1a, finished with murmur3's mix. */
    private fun hashFinish(start: Int): Double {
        var h = start
        h = h xor (h ushr 16)
        h *= 0x85ebca6b.toInt()
        h = h xor (h ushr 13)
        h *= 0xc2b2ae35.toInt()
        h = h xor (h ushr 16)
        return (h.toLong() and 0xffffffffL) / 4294967296.0
    }

    private fun hash(values: List<Value>): Double {
        var h = HASH_START
        values.forEachIndexed { i, v ->
            if (i > 0) h *= HASH_PRIME
            h = hashValue(h, v)
        }
        return hashFinish(h)
    }

    internal fun hashOne(a: Value): Value = Num(hashFinish(hashValue(HASH_START, a)))

    internal fun hashTwo(a: Value, b: Value): Value =
        Num(hashFinish(hashValue(hashValue(HASH_START, a) * HASH_PRIME, b)))

    internal fun hashThree(a: Value, b: Value, c: Value): Value =
        Num(hashFinish(hashValue(hashValue(hashValue(HASH_START, a) * HASH_PRIME, b) * HASH_PRIME, c)))

    private fun flatten(
        items: List<Value>,
        depth: Int,
    ): List<Value> {
        if (depth <= 0) return if (items.size > MAX_LIST) items.take(MAX_LIST) else items
        val out = ArrayList<Value>()
        fun append(values: List<Value>, remainingDepth: Int) {
            for (value in values) {
                if (remainingDepth > 0 && value is Lst) append(value.items, remainingDepth - 1) else out.add(value)
                if (out.size == MAX_LIST) return
            }
        }
        append(items, depth)
        return out
    }

    private fun lines(text: String): Value =
        if (text.length < MAX_LIST) lst(text.lines().filter { it.isNotBlank() }.map(::Str))
        else Lst(text.lineSequence().filter { it.isNotBlank() }.take(MAX_LIST).map(::Str).toList())

    private fun words(text: String): Value {
        val trimmed = text.trim()
        return if (trimmed.length < MAX_LIST) lst(trimmed.split(WHITESPACE).filter { it.isNotEmpty() }.map(::Str))
        else Lst(WHITESPACE.splitToSequence(trimmed).filter { it.isNotEmpty() }.take(MAX_LIST).map(::Str).toList())
    }

    private fun split(text: String, delimiter: String): Value =
        if (text.length < MAX_LIST) lst(text.split(delimiter).map(::Str))
        else Lst(text.splitToSequence(delimiter).take(MAX_LIST).map(::Str).toList())

    private fun edited(
        v: Value,
        key: Value,
        to: Value?,
    ): Value =
        when (v) {
            is Lst -> {
                val i = key.num()?.toInt()?.let { if (it < 0) v.items.size + it else it }
                if (i == null || i !in v.items.indices) {
                    v
                } else if (to == null) {
                    Lst(v.items.filterIndexed { j, _ -> j != i })
                } else {
                    Lst(v.items.toMutableList().also { it[i] = to })
                }
            }
            is Obj -> Obj(LinkedHashMap(v.fields).also { if (to == null) it.remove(key.toString()) else it[key.toString()] = to })
            Null -> if (to == null) Null else Obj(mapOf(key.toString() to to))
            else -> v
        }

    private fun shuffle(
        items: List<Value>,
        next: () -> Double,
    ): List<Value> {
        val out = items.toMutableList()
        for (i in out.size - 1 downTo 1) {
            val j = (next() * (i + 1)).toInt()
            out[i] = out[j].also { out[j] = out[i] }
        }
        return out
    }

    /** mulberry32: the same seed shuffles the same way here and in the Quickshell runtime. */
    private fun seeded(seed: Value): () -> Double {
        var state = (hash(listOf(seed)) * 4294967296.0).toLong().toInt()
        return {
            state += 0x6d2b79f5
            var t = state
            t = (t xor (t ushr 15)) * (t or 1)
            t = t xor (t + (t xor (t ushr 7)) * (t or 61))
            ((t xor (t ushr 14)).toLong() and 0xffffffffL) / 4294967296.0
        }
    }

    /** Same table as omarchy's weather panel Model.js: wttr.in weatherCode to Nerd Font nf-weather glyph. */
    private fun weatherIcon(
        code: Int,
        night: Boolean,
    ): String =
        when (code) {
            113 -> if (night) "\ue32b" else "\ue30d"
            116 -> if (night) "\ue32e" else "\ue302"
            143, 248, 260 -> if (night) "\ue346" else "\ue313"
            176, 263, 353 -> if (night) "\ue333" else "\ue308"
            179, 227, 230, 323, 326, 368 -> if (night) "\ue327" else "\ue30a"
            182, 185, 281, 284, 311, 314, 317, 320, 350, 362, 365, 374, 377 -> "\ue3ad"
            200, 386, 389, 392, 395 -> "\ue31d"
            266, 293, 296, 299, 302, 305, 308, 356, 359 -> "\ue318"
            329, 332, 335, 338, 371 -> "\ue31a"
            else -> "\ue33d"
        }

    private fun fixed(
        x: Double,
        digits: Int,
    ) = String.format(Locale.ROOT, "%.${digits.coerceIn(0, 10)}f", x)

    // From 2^52 up a double has no fraction left to round, and roundToLong stops at Long.MAX_VALUE.
    private fun roundTo(
        x: Double,
        digits: Int,
    ): Double {
        val p = Math.pow(10.0, digits.toDouble())
        val v = x * p
        return if (v.isNaN()) Double.NaN else if (Math.abs(v) >= 4503599627370496.0) x else v.roundToLong() / p
    }

    fun interface Num1 {
        fun of(x: Double): Double
    }

    fun interface Num2 {
        fun of(
            x: Double,
            y: Double,
        ): Double
    }

    fun interface Num3 {
        fun of(
            x: Double,
            y: Double,
            z: Double,
        ): Double
    }

    /* For number arguments each gives exactly what its entry in [all] gives, or NaN, and NaN in always gives NaN out (see Ev.fast). */
    val numeric1: Map<String, Num1> =
        mapOf(
            "floor" to Num1 { floor(it) },
            "ceil" to Num1 { Math.ceil(it) },
            "abs" to Num1 { Math.abs(it) },
            "sqrt" to Num1 { Math.sqrt(it) },
            "sin" to Num1 { Math.sin(it) },
            "cos" to Num1 { Math.cos(it) },
            "tan" to Num1 { Math.tan(it) },
            "rad" to Num1 { Math.toRadians(it) },
            "deg" to Num1 { Math.toDegrees(it) },
            "sign" to Num1 { Math.signum(it) },
            "asin" to Num1 { Math.asin(it) },
            "acos" to Num1 { Math.acos(it) },
            "round" to Num1 { roundTo(it, 0) },
        )

    val numeric2: Map<String, Num2> =
        mapOf(
            // Math.pow(NaN, 0) is 1.
            "pow" to Num2 { x, y -> if (x.isNaN() || y.isNaN()) Double.NaN else Math.pow(x, y) },
            "atan2" to Num2 { x, y -> Math.atan2(x, y) },
            "round" to
                Num2 { x, d -> if (x.isNaN() || d.isNaN()) Double.NaN else roundTo(x, d.toInt()) },
        )

    val numeric3: Map<String, Num3> =
        mapOf(
            "clamp" to Num3 { x, lo, hi -> if (x.isNaN() || lo.isNaN() || hi.isNaN()) Double.NaN else x.coerceIn(lo, hi.coerceAtLeast(lo)) },
            "lerp" to Num3 { x, y, t -> x + (y - x) * t },
        )

    internal val mapBuiltin = Builtin(2, 2) { a ->
        val f = a.fn(1)
        val l = a.list(0)
        a.tick(l.size)
        lst(l.mapIndexed { i, v -> f.callIndexed(v, i) })
    }

    internal fun lenOne(v: Value): Value =
        n(
            when (v) {
                is Lst -> v.items.size
                is Obj -> v.fields.size
                is Str -> v.v.length
                else -> 0
            }.toDouble(),
        )

    private fun alphaColor(c: Col, opacity: Double): Value =
        c.copy(alpha = c.alpha * opacity.toFloat().coerceIn(0f, 1f))

    internal fun alphaTwo(v: Value, opacity: Value, host: Host?): Value {
        val c = color(v, host) ?: throw WidgetError("alpha() needs a color")
        return alphaColor(c, if (opacity is Num) opacity.v else opacity.num() ?: 0.0)
    }

    private fun mixColors(x: Int, y: Int, t: Double): Value {
        fun ch(shift: Int) = ((x ushr shift and 0xff) * (1 - t) + (y ushr shift and 0xff) * t + 0.5).toInt() shl shift
        return Col(null, ch(24) or ch(16) or ch(8) or ch(0))
    }

    internal fun mixThree(first: Value, second: Value, amount: Value, host: Host?): Value {
        val x = argb(first, host) ?: throw WidgetError("mix() needs colors")
        val y = argb(second, host) ?: throw WidgetError("mix() needs colors")
        val t = (if (amount is Num) amount.v else amount.num() ?: 0.0).coerceIn(0.0, 1.0)
        return mixColors(x, y, t)
    }

    internal val lenBuiltin = Builtin(1, 1) { a -> lenOne(a[0]) }
    internal val alphaBuiltin = Builtin(2, 2) { a ->
        val c = color(a[0], a.host) ?: throw WidgetError("alpha() needs a color")
        alphaColor(c, a.num(1))
    }
    internal val mixBuiltin = Builtin(3, 3, pure = false) { a ->
        val x = argb(a[0], a.host) ?: throw WidgetError("mix() needs colors")
        val y = argb(a[1], a.host) ?: throw WidgetError("mix() needs colors")
        mixColors(x, y, a.num(2).coerceIn(0.0, 1.0))
    }

    val all: Map<String, Builtin> =
        mapOf(
            "min" to Builtin(1, 16) { a -> if (a.size == 1) a.list(0).mapNotNull { it.num() }.minOrNull()?.let(::n) ?: Null else n(a.args.minOf { it.num() ?: Double.MAX_VALUE }) },
            "max" to Builtin(1, 16) { a -> if (a.size == 1) a.list(0).mapNotNull { it.num() }.maxOrNull()?.let(::n) ?: Null else n(a.args.maxOf { it.num() ?: -Double.MAX_VALUE }) },
            "clamp" to Builtin(3, 3) { a -> n(a.num(0).coerceIn(a.num(1), a.num(2).coerceAtLeast(a.num(1)))) },
            "lerp" to Builtin(3, 3) { a -> n(a.num(0) + (a.num(1) - a.num(0)) * a.num(2)) },
            "round" to
                Builtin(1, 2) { a -> n(roundTo(a.num(0), a.int(1, 0)).also { require(!it.isNaN()) { "Cannot round NaN value." } }) }.strict(),
            "floor" to math(::floor),
            "ceil" to math(Math::ceil),
            "abs" to math(Math::abs),
            "sqrt" to math(Math::sqrt),
            "sin" to math(Math::sin),
            "cos" to math(Math::cos),
            "tan" to math(Math::tan),
            "rad" to math(Math::toRadians),
            "deg" to math(Math::toDegrees),
            "sign" to math(Math::signum),
            "asin" to math(Math::asin),
            "acos" to math(Math::acos),
            "pow" to Builtin(2, 2) { a -> n(Math.pow(a.num(0), a.num(1))) }.strict(),
            "atan2" to Builtin(2, 2) { a -> n(Math.atan2(a.num(0), a.num(1))) },
            "num" to Builtin(1, 2) { a -> a[0].num()?.let(::n) ?: if (a.size > 1) a[1] else Null },
            "int" to Builtin(1, 1) { a -> a[0].num()?.let { n(it.toLong().toDouble()) } ?: Null }.strict(),
            "str" to Builtin(1, 1) { a -> Str(a.str(0)) },
            "len" to lenBuiltin,
            "trim" to Builtin(1, 1) { a -> Str(a.str(0).trim()) },
            "upper" to Builtin(1, 1) { a -> Str(a.str(0).uppercase()) },
            "capitalize" to Builtin(1, 1) { a -> Str(a.str(0).replaceFirstChar { it.titlecase() }) }.strict(),
            "lower" to Builtin(1, 1) { a -> Str(a.str(0).lowercase()) },
            "lines" to Builtin(1, 1) { a -> lines(a.str(0)) },
            "words" to Builtin(1, 1) { a -> words(a.str(0)) },
            "split" to Builtin(2, 2) { a -> split(a.str(0), a.str(1)) },
            "join" to
                Builtin(1, 2) { a ->
                    val sep = if (a.size > 1) a.str(1) else ""
                    val out = StringBuilder()
                    a.list(0).forEachIndexed { i, x ->
                        if (i > 0) out.append(sep)
                        out.append(if (x is Str) x.v else x.toString())
                        checkText(out.length)
                    }
                    Str(out.toString())
                },
            "replace" to
                Builtin(3, 3) { a ->
                    val s = a.str(0)
                    val from = a.str(1)
                    val to = a.str(2)
                    if (to.length > from.length && from.isNotEmpty()) checkText(s.length / from.length * to.length + s.length)
                    Str(s.replace(from, to))
                },
            "sh" to Builtin(1, 1) { a -> Str(shQuote(a[0].let { if (it == Null) "" else it.text() })) },
            "enc" to Builtin(1, 1) { a -> Str(urlEncode(a[0].let { if (it == Null) "" else it.text() })) },
            "startsWith" to Builtin(2, 2) { a -> bool(a.str(0).startsWith(a.str(1))) },
            "endsWith" to Builtin(2, 2) { a -> bool(a.str(0).endsWith(a.str(1))) },
            "contains" to
                Builtin(2, 2) { a ->
                    bool(
                        when (val v = a[0]) {
                            is Lst -> a[1] in v.items
                            is Obj -> a.str(1) in v.fields
                            else -> a.str(0).contains(a.str(1))
                        },
                    )
                },
            "sub" to
                Builtin(2, 3) { a ->
                    val s = a.str(0)
                    val from = a.int(1, 0).let { if (it < 0) s.length + it else it }.coerceIn(0, s.length)
                    val to = a.int(2, s.length).let { if (it < 0) s.length + it else it }.coerceIn(from, s.length)
                    Str(s.substring(from, to))
                },
            "pad" to
                Builtin(2, 3) { a ->
                    val w = a.int(1, 0).coerceIn(-MAX_LIST, MAX_LIST)
                    val c = a.str(2).firstOrNull() ?: ' '
                    Str(if (w >= 0) a.str(0).padStart(w, c) else a.str(0).padEnd(-w, c))
                }.strict(),
            "fixed" to Builtin(2, 2) { a -> Str(fixed(a.num(0), a.int(1, 0))) }.strict(),
            "fmtBytes" to
                Builtin(1, 1) { a ->
                    var v = a.num(0)
                    var unit = 0
                    val units = listOf("B", "K", "M", "G", "T", "P")
                    while (kotlin.math.abs(v) >= 1024 && unit < units.size - 1) {
                        v /= 1024
                        unit++
                    }
                    Str(if (unit == 0) "${v.toLong()}B" else fixed(v, if (v < 10) 1 else 0) + units[unit])
                }.strict(),
            "fmtDuration" to
                Builtin(1, 1) { a ->
                    val s = a.num(0).toLong().coerceAtLeast(0)
                    val d = s / 86400
                    val h = s % 86400 / 3600
                    val m = s % 3600 / 60
                    Str(
                        when {
                            d > 0 -> "${d}d ${h}h"
                            h > 0 -> "${h}h ${m}m"
                            m > 0 -> "${m}m ${s % 60}s"
                            else -> "${s}s"
                        },
                    )
                }.strict(),
            "fmtTime" to Builtin(2, 4) { a -> if (!a.num(0).isFinite()) Null else Str(fmtTime(a.num(0), a.str(1), zone(a[2]), a.str(3))) }.strict(),
            "parseTime" to Builtin(1, 3, pure = false) { a -> parseTime(a.str(0), a.str(1), zone(a[2])) }.strict(),
            "fmtAgo" to Builtin(2, 2) { a -> if (a[1] == Null) Null else Str(fmtAgo(a.num(1) - a.num(0))) }.strict(),
            "fmtNum" to
                Builtin(1, 2, pure = false) { a ->
                    if (!a.num(0).isFinite()) return@Builtin Null
                    when (val o = a[1]) {
                        is Obj -> Str(fmtNum(a.num(0), o.fields["digits"]?.num()?.toInt(), o.fields["compact"]?.truthy == true, o.fields["sign"]?.truthy == true))
                        Null -> Str(fmtNum(a.num(0), null, false, false))
                        else -> Str(fmtNum(a.num(0), o.num()?.toInt() ?: throw WidgetError("fmtNum takes a number of digits or a map like {compact: true}"), false, false))
                    }
                }.strict(),
            "weatherIcon" to Builtin(1, 2) { a -> Str(weatherIcon(a.int(0, 0), a[1].truthy)) },
            "match" to
                Builtin(2, 2) { a ->
                    val text = a.str(0)
                    matching(a.str(1), a.host?.budget) { r -> r.find(text)?.let { m -> if (m.groupValues.size > 1) lst(m.groupValues.drop(1).map(::Str)) else Str(m.value) } } ?: Null
                },
            "matchAll" to
                Builtin(2, 2) { a ->
                    val text = a.str(0)
                    lst(matching(a.str(1), a.host?.budget) { r -> r.findAll(text).take(MAX_LIST).map { m -> if (m.groupValues.size > 1) Lst(m.groupValues.drop(1).map(::Str)) else Str(m.value) }.toList() })
                },
            "parseJson" to Builtin(1, 1) { a -> Json.parseOrText(a.str(0)) },
            "toBase64" to Builtin(1, 1) { a -> Str(Base64.getEncoder().encodeToString(a.str(0).toByteArray())) },
            "fromBase64" to
                Builtin(1, 1) { a ->
                    val s = a.str(0).filterNot { it.isWhitespace() }.replace('-', '+').replace('_', '/').trimEnd('=')
                    runCatching { Str(String(Base64.getDecoder().decode(s.padEnd((s.length + 3) / 4 * 4, '=')), Charsets.UTF_8)) }.getOrDefault(Null)
                },
            "range" to
                Builtin(1, 3) { a ->
                    val (from, to) = if (a.size == 1) 0.0 to a.num(0) else a.num(0) to a.num(1)
                    val step = a.num(2, 1.0).takeIf { it != 0.0 } ?: 1.0
                    val out = ArrayList<Value>()
                    var x = from
                    while ((step > 0 && x < to || step < 0 && x > to) && out.size < MAX_LIST) {
                        out += n(x)
                        x += step
                    }
                    Lst(out)
                },
            "map" to mapBuiltin,
            "filter" to
                Builtin(2, 2) { a ->
                    val f = a.fn(1)
                    val l = a.list(0)
                    a.tick(l.size)
                    lst(l.filterIndexed { i, v -> f.callIndexed(v, i).truthy })
                },
            "find" to Builtin(2, 2) { a -> a.fn(1).let { f -> a.list(0).firstOrNull { f.callOne(it).truthy } ?: Null } },
            "any" to Builtin(2, 2) { a -> a.fn(1).let { f -> bool(a.list(0).any { f.callOne(it).truthy }) } },
            "all" to Builtin(2, 2) { a -> a.fn(1).let { f -> bool(a.list(0).all { f.callOne(it).truthy }) } },
            "count" to Builtin(1, 2) { a -> n(if (a.size > 1) a.fn(1).let { f -> a.list(0).count { f.callOne(it).truthy } }.toDouble() else a.list(0).size.toDouble()) },
            "sum" to Builtin(1, 2) { a -> n(if (a.size > 1) a.fn(1).let { f -> a.list(0).sumOf { f.callOne(it).num() ?: 0.0 } } else a.list(0).sumOf { it.num() ?: 0.0 }) },
            "avg" to
                Builtin(1, 2) { a ->
                    val l = a.list(0)
                    val f = if (a.size > 1) a.fn(1) else null
                    if (l.isEmpty()) Null else n(l.sumOf { (f?.callOne(it) ?: it).num() ?: 0.0 } / l.size)
                },
            "sort" to Builtin(1, 1) { a -> lst(a.list(0).sortedWith(::compare)) },
            "sortBy" to
                Builtin(2, 2) { a ->
                    val f = a.fn(1)
                    val l = a.list(0)
                    a.tick(l.size * 4)
                    lst(l.map { it to f.callOne(it) }.sortedWith { x, y -> compare(x.second, y.second) }.map { it.first })
                },
            "reverse" to Builtin(1, 1) { a -> lst(a.list(0).reversed()) },
            "take" to Builtin(2, 2) { a -> a.int(1, 0).let { k -> if (a[0] is Str) Str(a.str(0).take(k.coerceAtLeast(0))) else lst(a.list(0).take(k.coerceAtLeast(0))) } },
            "drop" to Builtin(2, 2) { a -> a.int(1, 0).let { k -> if (a[0] is Str) Str(a.str(0).drop(k.coerceAtLeast(0))) else lst(a.list(0).drop(k.coerceAtLeast(0))) } },
            "first" to Builtin(1, 1) { a -> a.list(0).firstOrNull() ?: Null },
            "last" to Builtin(1, 1) { a -> a.list(0).lastOrNull() ?: Null },
            "indexOf" to Builtin(2, 2) { a -> n(a.list(0).indexOf(a[1]).toDouble()) },
            "unique" to Builtin(1, 1) { a -> lst(a.list(0).distinct()) },
            "chunk" to
                Builtin(2, 2) { a ->
                    val l = a.list(0)
                    a.tick(l.size)
                    lst(l.chunked(a.int(1, 1).coerceAtLeast(1)) { Lst(it.toList()) })
                },
            "rank" to
                Builtin(2, 2) { a ->
                    val l = a.list(0)
                    a.tick(l.size * 4)
                    val catalog = rankCatalogFor(l)
                    lst(rankItems(catalog, a.str(1)) { ((rankField(it, "score")?.num() ?: 0.0) * 10).toInt() })
                },
            "strongMatch" to
                Builtin(2, 2) { a ->
                    val item = a.args[0]
                    val q = a.str(1)
                    val s = matchScore(rankName(item), q, rankAliases(item))
                    bool(isStrongMatch(s, q))
                },
            "calc" to
                Builtin(1, 1) { a ->
                    val r = Calc.evaluate(a.str(0)) ?: return@Builtin Null
                    Obj(
                        mapOf(
                            "value" to n(r.value),
                            "text" to Str(r.text),
                            "unit" to (r.unit?.let(::Str) ?: Null),
                        ),
                    )
                },
            "flatten" to
                Builtin(1, 2) { a ->
                    val l = a.list(0)
                    a.tick(l.size)
                    lst(flatten(l, a.int(1, 1).coerceAtMost(64)))
                },
            "shuffle" to
                Builtin(1, 2, pure = false) { a ->
                    val l = a.list(0)
                    a.tick(l.size)
                    lst(shuffle(l, if (a.size > 1) seeded(a[1]) else Random.Default::nextDouble))
                },
            "random" to
                Builtin(0, 2, pure = false) { a ->
                    val r = Random.Default.nextDouble()
                    when (a.size) {
                        0 -> n(r)
                        1 -> n(floor(r * floor(a.num(0)).coerceAtLeast(0.0)))
                        else -> {
                            val lo = Math.ceil(minOf(a.num(0), a.num(1)))
                            val hi = floor(maxOf(a.num(0), a.num(1)))
                            n(if (hi < lo) lo else lo + floor(r * (hi - lo + 1)))
                        }
                    }
                },
            "lang" to Builtin(0, 0) { Str(phoneLanguage()) },
            "hash" to Builtin(1, 16) { a -> n(hash(a.args)) },
            "keys" to Builtin(1, 1) { a -> (a[0] as? Obj)?.let { o -> lst(keysOf(o)) } ?: Lst(emptyList()) },
            "values" to Builtin(1, 1) { a -> (a[0] as? Obj)?.let { o -> lst(valuesOf(o)) } ?: Lst(emptyList()) },
            "entries" to Builtin(1, 1) { a -> (a[0] as? Obj)?.let { lst(entriesOf(it)) } ?: Lst(emptyList()) },
            "get" to Builtin(2, 3) { a -> member(a[0], a.str(1)).takeIf { it != Null } ?: a[2] },
            "set" to Builtin(3, 3) { a -> edited(a[0], a[1], a[2]) },
            "remove" to Builtin(2, 2) { a -> edited(a[0], a[1], null) },
            "merge" to
                Builtin(1, 16) { a ->
                    val out = LinkedHashMap<String, Value>()
                    a.args.forEach { (it as? Obj)?.let { o -> out.putAll(o.fields) } }
                    Obj(out)
                },
            "reduce" to
                Builtin(3, 3) { a ->
                    val f = a.fn(1)
                    val l = a.list(0)
                    a.tick(l.size)
                    var acc = a[2]
                    l.forEachIndexed { i, v -> acc = f.callFold(acc, v, i) }
                    acc
                },
            "scan" to
                Builtin(3, 3) { a ->
                    val f = a.fn(1)
                    val l = a.list(0)
                    a.tick(l.size)
                    var acc = a[2]
                    lst(l.mapIndexed { i, v -> f.callFold(acc, v, i).also { acc = it } })
                },
            "groupBy" to
                Builtin(2, 2) { a ->
                    val f = a.fn(1)
                    val l = a.list(0)
                    a.tick(l.size)
                    val out = LinkedHashMap<String, ArrayList<Value>>()
                    l.forEach { v -> out.getOrPut(f.callOne(v).toString()) { ArrayList() } += v }
                    Obj(out.mapValues { Lst(it.value) })
                },
            "toJson" to Builtin(1, 1) { a -> Str(Json.write(a[0], MAX_TEXT) ?: throw WidgetError("toJson takes numbers, text, lists and maps, not colors or functions")) },
            "rgb" to Builtin(3, 4) { a -> rgb(a.num(0), a.num(1), a.num(2), a.num(3, 1.0)) },
            "hsl" to Builtin(3, 4) { a -> hsl(a.num(0), a.num(1), a.num(2), a.num(3, 1.0)) },
            "alpha" to alphaBuiltin,
            "mix" to mixBuiltin,
            "spring" to Builtin(0, 2) { a -> Obj(mapOf("type" to Str("spring"), "damping" to n(a.num(0, 0.6)), "stiffness" to n(a.num(1, 300.0)))) },
            "tween" to Builtin(0, 2) { a -> Obj(mapOf("type" to Str("tween"), "duration" to n(a.num(0, 0.3)), "easing" to Str(if (a.size > 1) a.str(1) else "ease"))) },
            "linear" to Builtin(5, 5) { a -> gradient(false, a, 4) },
            "radial" to Builtin(4, 4) { a -> gradient(true, a, 3) },
        ) +
            Meshes.builtins

    fun member(
        v: Value,
        name: String,
    ): Value =
        when (v) {
            is Obj -> v.fields[name] ?: Null
            is Lst -> name.toIntOrNull()?.let { v.items.getOrNull(if (it < 0) v.items.size + it else it) } ?: if (name == "length") Num(v.items.size.toDouble()) else Null
            is Str -> if (name == "length") Num(v.v.length.toDouble()) else Null
            else -> Null
        }

    fun index(
        v: Value,
        i: Value,
    ): Value =
        when (v) {
            is Lst -> {
                val k = if (i is Num) i.v.toInt() else i.num()?.toInt() ?: return Null
                v.items.getOrNull(if (k < 0) v.items.size + k else k) ?: Null
            }
            is Obj -> v.fields[i.toString()] ?: Null
            is Str -> i.num()?.toInt()?.let { v.v.getOrNull(if (it < 0) v.v.length + it else it)?.toString()?.let(::Str) } ?: Null
            else -> Null
        }

    private fun concat(a: List<Value>, b: List<Value>): Lst {
        if (a.javaClass == ArrayList::class.java && b.javaClass == ArrayList::class.java && a.size.toLong() + b.size in (MAX_LIST * 8).toLong()..Int.MAX_VALUE.toLong()) {
            val out = ArrayList<Value>(MAX_LIST)
            for (i in 0 until minOf(a.size, MAX_LIST)) out.add(a[i])
            for (i in 0 until minOf(b.size, MAX_LIST - out.size)) out.add(b[i])
            return Lst(out.subList(0, MAX_LIST))
        }
        return lst(a + b)
    }

    fun operator(op: String): (Value, Value) -> Value =
        when (op) {
            "+" -> { a, b ->
                when {
                    a is Num && b is Num -> Num(a.v + b.v)
                    a is Lst && b is Lst -> concat(a.items, b.items)
                    a is Str || b is Str -> {
                        val x = if (a is Str) a.v else a.text()
                        val y = if (b is Str) b.v else b.text()
                        checkText(x.length + y.length)
                        Str(x + y)
                    }
                    else -> {
                        val x = a.num()
                        val y = b.num()
                        if (x != null && y != null) Num(x + y) else Null
                    }
                }
            }
            "-" -> arithmetic { x, y -> x - y }
            "*" -> arithmetic { x, y -> x * y }
            "/" -> arithmetic { x, y -> if (y == 0.0) 0.0 else x / y }
            "%" -> arithmetic { x, y -> if (y == 0.0) 0.0 else ((x % y) + y) % y }
            "==" -> { a, b -> bool(equal(a, b)) }
            "!=" -> { a, b -> bool(!equal(a, b)) }
            "<" -> comparison { it < 0 }
            "<=" -> comparison { it <= 0 }
            ">" -> comparison { it > 0 }
            ">=" -> comparison { it >= 0 }
            else -> throw WidgetError("unknown operator $op")
        }

    private inline fun arithmetic(crossinline f: (Double, Double) -> Double): (Value, Value) -> Value =
        { a, b ->
            if (a is Num && b is Num) {
                Num(f(a.v, b.v))
            } else {
                val x = a.num()
                val y = b.num()
                if (x == null || y == null) Null else Num(f(x, y))
            }
        }

    private inline fun comparison(crossinline f: (Int) -> Boolean): (Value, Value) -> Value =
        { a, b ->
            when {
                // Double.compareTo puts NaN above everything.
                a is Num && b is Num -> if (a.v.isNaN() || b.v.isNaN()) FALSE else bool(f((a.v + 0.0).compareTo(b.v + 0.0)))
                a == Null || b == Null -> FALSE
                a.num()?.isNaN() == true || b.num()?.isNaN() == true -> FALSE
                else -> bool(f(compare(a, b)))
            }
        }

    private fun equal(
        a: Value,
        b: Value,
    ): Boolean {
        if (a == b) return true
        if (a is Num && b is Str || a is Str && b is Num) return a.num() != null && a.num() == b.num()
        return false
    }
}

private fun rankField(
    v: Value,
    name: String,
) = (v as? Obj)?.fields?.get(name)

private fun rankName(v: Value) = (if (v is Obj) rankField(v, "name") else v).textOrNull().orEmpty()

private fun rankAliases(v: Value): List<String> {
    if (v !is Obj) return emptyList()
    val single = rankField(v, "alias").textOrNull()
    val many = (rankField(v, "aliases") as? Lst)?.items?.mapNotNull { it.textOrNull() }.orEmpty()
    return if (single != null) listOf(single) + many else many
}

@Volatile
private var cachedRankCatalog: Pair<List<Value>, SearchCatalog<Value>>? = null

private fun rankCatalogFor(list: List<Value>): SearchCatalog<Value> {
    val cached = cachedRankCatalog
    if (cached != null && cached.first === list && cached.second.hasCurrentRules) return cached.second
    val catalog = cached?.second?.refresh(list, ::rankName, ::rankAliases) ?: SearchCatalog.reusable(list, ::rankName, ::rankAliases)
    cachedRankCatalog = list to catalog
    return catalog
}

/** bash reads it back as one word, exactly [s]. */
fun shQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

fun urlEncode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

/** Java's older code for Indonesian, in, is id here. */
fun phoneLanguage(): String = Locale.getDefault().toLanguageTag().substringBefore('-').lowercase()

internal const val TRADITIONAL_CHINESE = "zht"

private val TRADITIONAL_CHINESE_REGIONS = setOf("TW", "HK", "MO")

fun textsLanguage(locale: Locale = Locale.getDefault()): String {
    val traditional = locale.language == "zh" && (locale.script == "Hant" || locale.script == "" && locale.country in TRADITIONAL_CHINESE_REGIONS)
    return if (traditional) TRADITIONAL_CHINESE else phoneLanguage()
}
