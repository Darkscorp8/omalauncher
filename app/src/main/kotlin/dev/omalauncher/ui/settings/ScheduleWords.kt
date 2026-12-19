package dev.omalauncher.ui.settings

import android.content.res.Resources
import dev.omalauncher.R
import dev.omalauncher.jobs.TaskSchedule
import java.time.format.TextStyle
import java.util.Locale

internal interface ScheduleWordsText {
    fun byHand(): String

    fun everyMinutes(count: Int): String

    fun everyHours(count: Int): String

    fun daily(time: String): String

    fun weekly(
        days: String,
        time: String,
    ): String
}

internal class ResourceScheduleWords(
    private val resources: Resources,
) : ScheduleWordsText {
    override fun byHand(): String = resources.getString(R.string.tasks_by_hand)

    override fun everyMinutes(count: Int): String = resources.getString(R.string.tasks_when_every_minutes, count)

    override fun everyHours(count: Int): String = resources.getString(R.string.tasks_when_every_hours, count)

    override fun daily(time: String): String = resources.getString(R.string.tasks_when_daily, time)

    override fun weekly(
        days: String,
        time: String,
    ): String = resources.getString(R.string.tasks_when_weekly, days, time)
}

internal fun scheduleWords(
    schedule: TaskSchedule,
    text: ScheduleWordsText,
    locale: Locale = Locale.getDefault(),
): String =
    when (schedule) {
        TaskSchedule.ByHand -> text.byHand()
        is TaskSchedule.Every ->
            if (schedule.minutes % 60 == 0) text.everyHours(schedule.minutes / 60) else text.everyMinutes(schedule.minutes)
        is TaskSchedule.Daily -> text.daily(TaskSchedule.formatTime(schedule.time))
        is TaskSchedule.Weekly ->
            text.weekly(
                days = schedule.days.sortedBy { it.value }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) },
                time = TaskSchedule.formatTime(schedule.time),
            )
        is TaskSchedule.Other -> schedule.text
    }
