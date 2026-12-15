package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleTest {
    @Test
    fun parsesAndFormatsManualOnceAndEvery() {
        assertEquals(JobSchedule.Manual, Schedule.parse("").getOrThrow())
        assertEquals(JobSchedule.Manual, Schedule.parse("manual").getOrThrow())

        val once = Schedule.parse("once(2026-12-15T08:00:00Z)").getOrThrow() as JobSchedule.Once
        assertEquals(Instant.parse("2026-12-15T08:00:00Z").toEpochMilli(), once.atMs)
        assertEquals(once.atMs, Schedule.next(once, once.atMs - 1000))
        assertNull(Schedule.next(once, once.atMs))

        val every = Schedule.parse("@every 6h").getOrThrow() as JobSchedule.Every
        assertEquals(6 * 3_600_000L, every.intervalMs)
        assertEquals("@every 6h", Schedule.format(every))
        assertEquals(1_000L + 6 * 3_600_000L, Schedule.next(every, 1_000L))
    }

    @Test
    fun rejectsSubMinuteEveryAndBadCron() {
        assertTrue(Schedule.parse("@every 30s").isFailure)
        assertTrue(Schedule.parse("* * *").isFailure)
        assertTrue(Schedule.parse("60 * * * *").isFailure)
        assertTrue(Schedule.parse("* 24 * * *").isFailure)
    }

    @Test
    fun weekdayCronSkipsWeekendsAndRespectsZone() {
        val zone = ZoneId.of("UTC")
        val cron = Schedule.parse("0 8 * * mon-fri").getOrThrow()
        val fridayAfter = ZonedDateTime.of(2026, 12, 18, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        val next = Schedule.next(cron, fridayAfter, zone)!!
        val nextZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(next), zone)
        assertEquals(2026, nextZdt.year)
        assertEquals(12, nextZdt.monthValue)
        assertEquals(21, nextZdt.dayOfMonth)
        assertEquals(8, nextZdt.hour)
        assertEquals(0, nextZdt.minute)
    }

    @Test
    fun handlesDstSpringForwardAndFallBack() {
        val zone = ZoneId.of("America/New_York")
        val cron = Schedule.parse("30 2 * * *").getOrThrow()
        val beforeSpring = ZonedDateTime.of(2026, 3, 8, 1, 0, 0, 0, zone).toInstant().toEpochMilli()
        val springNext = Schedule.next(cron, beforeSpring, zone)
        assertNotNull(springNext)
        val springZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(springNext!!), zone)
        assertEquals(9, springZdt.dayOfMonth)
        assertEquals(2, springZdt.hour)
        assertEquals(30, springZdt.minute)

        val beforeFall = ZonedDateTime.of(2026, 11, 1, 0, 30, 0, 0, zone).toInstant().toEpochMilli()
        val fallNext = Schedule.next(cron, beforeFall, zone)!!
        val fallZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(fallNext), zone)
        assertEquals(1, fallZdt.dayOfMonth)
        assertEquals(2, fallZdt.hour)
        assertEquals(30, fallZdt.minute)
    }
}
