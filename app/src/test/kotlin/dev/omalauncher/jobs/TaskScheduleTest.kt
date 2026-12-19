package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

class TaskScheduleTest {
    private val nine: LocalTime = LocalTime.of(9, 0)

    @Test
    fun aScheduleTextIsClassifiedAsTheFormTheEditorShows() {
        assertEquals(TaskSchedule.ByHand, TaskSchedule.of(""))
        assertEquals(TaskSchedule.ByHand, TaskSchedule.of("manual"))
        assertEquals(TaskSchedule.Every(30), TaskSchedule.of("@every 30m"))
        assertEquals(TaskSchedule.Every(120), TaskSchedule.of("@every 2h"))
        assertEquals(TaskSchedule.Every(1440), TaskSchedule.of("@every 1d"))
        assertEquals(TaskSchedule.Daily(nine), TaskSchedule.of("0 9 * * *"))
        assertEquals(TaskSchedule.Daily(LocalTime.MIDNIGHT), TaskSchedule.of("@daily"))
        assertEquals(TaskSchedule.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), nine), TaskSchedule.of("0 9 * * 1,3"))
        assertEquals(TaskSchedule.Weekly(setOf(DayOfWeek.SUNDAY), nine), TaskSchedule.of("0 9 * * 0"))
        assertEquals(TaskSchedule.Weekly(setOf(DayOfWeek.SUNDAY), nine), TaskSchedule.of("0 9 * * 7"))
    }

    @Test
    fun aScheduleTheEditorCannotShowIsKeptAsWritten() {
        for (text in listOf("@every 90s", "@hourly", "*/15 * * * *", "0 9 1 * *", "0 9 * 6 *", "0 9,12 * * *", "once(2026-01-01T09:00:00Z)", "not a schedule")) {
            assertEquals(text, TaskSchedule.Other(text), TaskSchedule.of(text))
            assertEquals(text, TaskSchedule.of(text).toText())
        }
    }

    @Test
    fun everyWritesMinutesOrHoursInTheGrammar() {
        assertEquals("@every 30m", TaskSchedule.Every(30).toText())
        assertEquals("@every 1h", TaskSchedule.Every(60).toText())
        assertEquals("@every 90m", TaskSchedule.Every(90).toText())
        assertEquals("0 9 * * *", TaskSchedule.Daily(nine).toText())
        assertEquals("30 9 * * 1,3", TaskSchedule.Weekly(setOf(DayOfWeek.WEDNESDAY, DayOfWeek.MONDAY), LocalTime.of(9, 30)).toText())
        assertEquals("0 9 * * 0,1,2,3,4,5,6", TaskSchedule.Weekly(DayOfWeek.entries.toSet(), nine).toText())
    }

    @Test
    fun everyShownFormSurvivesWritingAndReadingBackAndTheGrammar() {
        val shown =
            listOf(
                TaskSchedule.ByHand,
                TaskSchedule.Every(1),
                TaskSchedule.Every(30),
                TaskSchedule.Every(60),
                TaskSchedule.Every(90),
                TaskSchedule.Every(1440),
                TaskSchedule.Daily(LocalTime.MIDNIGHT),
                TaskSchedule.Daily(LocalTime.of(9, 5)),
                TaskSchedule.Daily(LocalTime.of(23, 59)),
                TaskSchedule.Weekly(setOf(DayOfWeek.MONDAY), nine),
                TaskSchedule.Weekly(setOf(DayOfWeek.SUNDAY), nine),
                TaskSchedule.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.SATURDAY), LocalTime.of(18, 30)),
                TaskSchedule.Weekly(DayOfWeek.entries.toSet(), nine),
            )
        for (form in shown) {
            assertEquals(form.toString(), form, TaskSchedule.of(form.toText()))
            val parsed = Schedule.parse(form.toText()).getOrThrow()
            assertEquals(form.toString(), parsed, Schedule.parse(Schedule.format(parsed)).getOrThrow())
        }
    }

    @Test
    fun anOtherTextParsesToTheSameScheduleAsItsOriginal() {
        for (text in listOf("@every 90s", "@hourly", "*/15 * * * *", "0 9 1 * *", "once(2026-01-01T09:00:00Z)")) {
            assertEquals(text, Schedule.parse(text).getOrThrow(), Schedule.parse(TaskSchedule.of(text).toText()).getOrThrow())
        }
    }

    @Test
    fun everyRejectsAnIntervalOutsideTheEditorsRange() {
        assertFails { TaskSchedule.Every(0) }
        assertFails { TaskSchedule.Every(1441) }
    }

    @Test
    fun aWeeklyScheduleNeedsADay() {
        assertFails { TaskSchedule.Weekly(emptySet(), nine) }
    }

    @Test
    fun clockTextIsHoursAndMinutes() {
        assertEquals(LocalTime.of(9, 0), TaskSchedule.parseTime("9:00"))
        assertEquals(LocalTime.of(9, 5), TaskSchedule.parseTime(" 09:05 "))
        assertEquals(LocalTime.of(23, 59), TaskSchedule.parseTime("23:59"))
        assertNull(TaskSchedule.parseTime("24:00"))
        assertNull(TaskSchedule.parseTime("9:60"))
        assertNull(TaskSchedule.parseTime("9"))
        assertNull(TaskSchedule.parseTime("9.30"))
        assertNull(TaskSchedule.parseTime(""))
        assertEquals("9:05", TaskSchedule.formatTime(LocalTime.of(9, 5)))
    }

    @Test
    fun exactAlarmsAreNeededOnlyForAnExactTimedTaskWhileExactModeIsOn() {
        assertTrue(needsExactAlarms(exact = true, timed = true, exactMode = true))
        assertFalse(needsExactAlarms(exact = false, timed = true, exactMode = true))
        assertFalse(needsExactAlarms(exact = true, timed = false, exactMode = true))
        assertFalse(needsExactAlarms(exact = true, timed = true, exactMode = false))
        assertTrue(TaskSchedule.Every(30).isTimed)
        assertFalse(TaskSchedule.ByHand.isTimed)
    }

    private fun assertFails(block: () -> Unit) {
        val failed = runCatching(block).isFailure
        assertTrue("expected an IllegalArgumentException", failed)
    }
}
