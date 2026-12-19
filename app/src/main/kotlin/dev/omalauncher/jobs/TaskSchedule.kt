package dev.omalauncher.jobs

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed interface TaskSchedule {
    fun toText(): String

    val isTimed: Boolean get() = this !is ByHand

    data object ByHand : TaskSchedule {
        override fun toText(): String = ""
    }

    data class Every(
        val minutes: Int,
    ) : TaskSchedule {
        init {
            require(minutes in MIN_MINUTES..MAX_MINUTES) { "every: $minutes minutes is out of range" }
        }

        override fun toText(): String = if (minutes % 60 == 0) "@every ${minutes / 60}h" else "@every ${minutes}m"
    }

    data class Daily(
        val time: LocalTime,
    ) : TaskSchedule {
        override fun toText(): String = "${time.minute} ${time.hour} * * *"
    }

    data class Weekly(
        val days: Set<DayOfWeek>,
        val time: LocalTime,
    ) : TaskSchedule {
        init {
            require(days.isNotEmpty()) { "weekly needs at least one day" }
        }

        override fun toText(): String = "${time.minute} ${time.hour} * * " + days.map { it.cronValue() }.sorted().joinToString(",")
    }

    data class Other(
        val text: String,
    ) : TaskSchedule {
        override fun toText(): String = text
    }

    companion object {
        const val MIN_MINUTES = 1
        const val MAX_MINUTES = 24 * 60
        private const val MINUTE_MS = 60_000L
        private val CLOCK = Regex("""(\d{1,2}):(\d{2})""")
        private val CLOCK_FORMAT = DateTimeFormatter.ofPattern("H:mm", Locale.ROOT)

        fun of(text: String): TaskSchedule {
            val schedule = Schedule.parse(text).getOrNull() ?: return Other(text)
            return when (schedule) {
                JobSchedule.Manual -> ByHand
                is JobSchedule.Every -> everyMinutesOf(schedule.intervalMs)?.let { TaskSchedule.Every(it) } ?: Other(text)
                is JobSchedule.Cron -> cronOf(schedule) ?: Other(text)
                is JobSchedule.Once -> Other(text)
            }
        }

        fun parseTime(text: String): LocalTime? {
            val match = CLOCK.matchEntire(text.trim()) ?: return null
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            return if (hour in 0..23 && minute in 0..59) LocalTime.of(hour, minute) else null
        }

        fun formatTime(time: LocalTime): String = time.format(CLOCK_FORMAT)

        private fun everyMinutesOf(intervalMs: Long): Int? {
            if (intervalMs % MINUTE_MS != 0L) return null
            val minutes = intervalMs / MINUTE_MS
            return if (minutes >= MIN_MINUTES && minutes <= MAX_MINUTES) minutes.toInt() else null
        }

        private fun cronOf(cron: JobSchedule.Cron): TaskSchedule? {
            val minute = cron.minutes.singleOrNull() ?: return null
            val hour = cron.hours.singleOrNull() ?: return null
            if (!cron.domWildcard || cron.months.size != 12) return null
            val time = LocalTime.of(hour, minute)
            if (cron.dowWildcard) return TaskSchedule.Daily(time)
            return TaskSchedule.Weekly(cron.daysOfWeek.map { cronDay(it) }.toSet(), time)
        }

        private fun cronDay(value: Int): DayOfWeek = if (value == 0) DayOfWeek.SUNDAY else DayOfWeek.of(value)
    }
}

private fun DayOfWeek.cronValue(): Int = value % 7

fun needsExactAlarms(
    exact: Boolean,
    timed: Boolean,
    exactMode: Boolean,
): Boolean = exact && timed && exactMode
