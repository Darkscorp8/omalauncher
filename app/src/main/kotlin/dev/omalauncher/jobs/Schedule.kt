package dev.omalauncher.jobs

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

sealed interface JobSchedule {
    data object Manual : JobSchedule

    data class Once(
        val atMs: Long,
    ) : JobSchedule

    data class Every(
        val intervalMs: Long,
        val anchorMs: Long = 0L,
    ) : JobSchedule

    data class Cron(
        val expression: String,
        val minutes: Set<Int>,
        val hours: Set<Int>,
        val daysOfMonth: Set<Int>,
        val months: Set<Int>,
        val daysOfWeek: Set<Int>,
        val domWildcard: Boolean,
        val dowWildcard: Boolean,
    ) : JobSchedule
}

object Schedule {
    private const val MIN_EVERY_MS = 60_000L
    private const val MAX_SEARCH_YEARS = 5L

    private val MONTH_NAMES =
        mapOf(
            "jan" to 1,
            "feb" to 2,
            "mar" to 3,
            "apr" to 4,
            "may" to 5,
            "jun" to 6,
            "jul" to 7,
            "aug" to 8,
            "sep" to 9,
            "oct" to 10,
            "nov" to 11,
            "dec" to 12,
        )

    private val DOW_NAMES =
        mapOf(
            "sun" to 0,
            "mon" to 1,
            "tue" to 2,
            "wed" to 3,
            "thu" to 4,
            "fri" to 5,
            "sat" to 6,
        )

    fun parse(raw: String): Result<JobSchedule> =
        runCatching {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.equals("manual", ignoreCase = true)) {
                return@runCatching JobSchedule.Manual
            }
            if (trimmed.startsWith("once", ignoreCase = true)) {
                val arg =
                    trimmed
                        .removePrefix("once")
                        .removePrefix("ONCE")
                        .trim()
                        .removeSurrounding("(", ")")
                        .trim()
                require(arg.isNotEmpty()) { "once requires a timestamp" }
                val ms =
                    arg.toLongOrNull()
                        ?: runCatching { Instant.parse(arg).toEpochMilli() }.getOrNull()
                        ?: throw IllegalArgumentException("invalid once timestamp: $arg")
                return@runCatching JobSchedule.Once(ms)
            }
            if (trimmed.startsWith("@every ", ignoreCase = true)) {
                val dur = trimmed.substring(7).trim()
                val ms = parseDuration(dur)
                require(ms >= MIN_EVERY_MS) { "@every interval must be at least 1m" }
                return@runCatching JobSchedule.Every(ms)
            }
            val expanded =
                when (trimmed.lowercase(Locale.ROOT)) {
                    "@hourly" -> "0 * * * *"
                    "@daily", "@midnight" -> "0 0 * * *"
                    "@weekly" -> "0 0 * * 0"
                    "@monthly" -> "0 0 1 * *"
                    else -> trimmed
                }
            val parts = expanded.split(Regex("\\s+"))
            require(parts.size == 5) { "expected 5 cron fields, got ${parts.size}" }
            val minutes = parseField(parts[0], 0, 59)
            val hours = parseField(parts[1], 0, 23)
            val dom = parseField(parts[2], 1, 31)
            val months = parseField(parts[3], 1, 12, MONTH_NAMES)
            val dow = parseField(parts[4], 0, 7, DOW_NAMES).map { if (it == 7) 0 else it }.toSet()
            JobSchedule.Cron(
                expression = expanded,
                minutes = minutes,
                hours = hours,
                daysOfMonth = dom,
                months = months,
                daysOfWeek = dow,
                domWildcard = parts[2] == "*",
                dowWildcard = parts[4] == "*",
            )
        }

    fun format(schedule: JobSchedule): String =
        when (schedule) {
            JobSchedule.Manual -> ""
            is JobSchedule.Once -> "once(${Instant.ofEpochMilli(schedule.atMs)})"
            is JobSchedule.Every -> "@every ${formatDuration(schedule.intervalMs)}"
            is JobSchedule.Cron -> schedule.expression
        }

    fun next(
        schedule: JobSchedule,
        afterMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long? =
        when (schedule) {
            JobSchedule.Manual -> null
            is JobSchedule.Once -> schedule.atMs.takeIf { it > afterMs }
            is JobSchedule.Every -> {
                val interval = schedule.intervalMs.coerceAtLeast(MIN_EVERY_MS)
                val anchor = schedule.anchorMs
                if (anchor > 0L) {
                    if (anchor > afterMs) anchor else anchor + ((afterMs - anchor) / interval + 1) * interval
                } else {
                    afterMs + interval
                }
            }
            is JobSchedule.Cron -> nextCron(schedule, afterMs, zone)
        }

    private fun nextCron(
        cron: JobSchedule.Cron,
        afterMs: Long,
        zone: ZoneId,
    ): Long? {
        val start =
            ZonedDateTime
                .ofInstant(Instant.ofEpochMilli(afterMs), zone)
                .withSecond(0)
                .withNano(0)
                .plusMinutes(1)
        val limit = start.plusYears(MAX_SEARCH_YEARS)
        var cur = start
        while (cur.isBefore(limit)) {
            if (cur.monthValue !in cron.months) {
                cur = cur.plusMonths(1).withDayOfMonth(1).withHour(0).withMinute(0)
                continue
            }
            val dow = cur.dayOfWeek.value % 7
            val domMatch = cur.dayOfMonth in cron.daysOfMonth
            val dowMatch = dow in cron.daysOfWeek
            val dayOk =
                when {
                    cron.domWildcard && cron.dowWildcard -> true
                    cron.domWildcard -> dowMatch
                    cron.dowWildcard -> domMatch
                    else -> domMatch || dowMatch
                }
            if (!dayOk) {
                cur = cur.plusDays(1).withHour(0).withMinute(0)
                continue
            }
            if (cur.hour !in cron.hours) {
                cur = cur.plusHours(1).withMinute(0)
                continue
            }
            if (cur.minute !in cron.minutes) {
                cur = cur.plusMinutes(1)
                continue
            }
            return cur.toInstant().toEpochMilli()
        }
        return null
    }

    private fun parseDuration(raw: String): Long {
        val m = Regex("^(\\d+)([smhd])$", RegexOption.IGNORE_CASE).matchEntire(raw)
            ?: throw IllegalArgumentException("invalid @every duration: $raw")
        val value = m.groupValues[1].toLong()
        require(value > 0) { "duration must be positive" }
        return when (m.groupValues[2].lowercase(Locale.ROOT)) {
            "s" -> value * 1_000L
            "m" -> value * 60_000L
            "h" -> value * 3_600_000L
            "d" -> value * 86_400_000L
            else -> throw IllegalArgumentException("invalid unit")
        }
    }

    private fun formatDuration(ms: Long): String =
        when {
            ms % 86_400_000L == 0L -> "${ms / 86_400_000L}d"
            ms % 3_600_000L == 0L -> "${ms / 3_600_000L}h"
            ms % 60_000L == 0L -> "${ms / 60_000L}m"
            else -> "${ms / 1_000L}s"
        }

    private fun parseField(
        token: String,
        min: Int,
        max: Int,
        names: Map<String, Int> = emptyMap(),
    ): Set<Int> {
        val out = LinkedHashSet<Int>()
        for (part in token.split(',')) {
            val slash = part.split('/')
            require(slash.size in 1..2) { "invalid cron token: $part" }
            val step = if (slash.size == 2) slash[1].toIntOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("invalid step in $part") else 1
            val rangePart = slash[0]
            val (start, end) =
                when {
                    rangePart == "*" -> min to max
                    '-' in rangePart -> {
                        val bounds = rangePart.split('-')
                        require(bounds.size == 2) { "invalid range: $rangePart" }
                        parseAtom(bounds[0], min, max, names) to parseAtom(bounds[1], min, max, names)
                    }
                    else -> {
                        val v = parseAtom(rangePart, min, max, names)
                        if (slash.size == 2) v to max else v to v
                    }
                }
            require(start <= end) { "range start > end in $part" }
            var v = start
            while (v <= end) {
                out += v
                v += step
            }
        }
        require(out.isNotEmpty()) { "empty cron field: $token" }
        return out
    }

    private fun parseAtom(
        raw: String,
        min: Int,
        max: Int,
        names: Map<String, Int>,
    ): Int {
        val lower = raw.trim().lowercase(Locale.ROOT)
        val v = names[lower] ?: lower.toIntOrNull() ?: throw IllegalArgumentException("invalid cron value: $raw")
        require(v in min..max) { "cron value $v out of range $min..$max" }
        return v
    }
}
