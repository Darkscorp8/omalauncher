package dev.omalauncher.widgets.runtime

import android.database.Cursor
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.Instant
import java.util.Calendar
import java.util.Locale
import java.util.Random
import java.util.TimeZone

internal fun baselineCalendarValues(cursor: Cursor, now: Long, max: Int): List<Value> {
    val rows = ArrayList<Triple<Long, Long, Value>>()
    cursor.use { cursor ->
        while (cursor.moveToNext()) {
            val eventId = cursor.getLong(0)
            val begin = cursor.getLong(1)
            val allDay = cursor.getInt(5) != 0
            val start = if (allDay) here(begin) else begin
            val end = if (allDay) here(cursor.getLong(2)) else cursor.getLong(2)
            if (end <= now) continue
            rows += Triple(start, end, Obj(
                mapOf(
                    "id" to Str("$eventId-$begin"),
                    "eventId" to Num(eventId.toDouble()),
                    "title" to Str(cursor.getString(3) ?: ""),
                    "start" to Num(start / 1000.0),
                    "end" to Num(end / 1000.0),
                    "allDay" to bool(allDay),
                    "calendar" to Str(cursor.getString(6) ?: ""),
                    "color" to Str("#%06x".format(cursor.getInt(7) and 0xffffff)),
                    "location" to Str(cursor.getString(4) ?: ""),
                ),
            ))
        }
    }
    return rows.sortedWith(compareBy({ it.first }, { it.second })).take(max).map { it.third }
}

private fun here(utc: Long): Long {
    val d = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utc }
    return Calendar.getInstance().apply {
        clear()
        set(d.get(Calendar.YEAR), d.get(Calendar.MONTH), d.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}

internal class CalendarFixtureCursor(
    private val rows: List<Array<Any?>>,
    private val reads: MutableList<String>? = null,
    private val deniedAt: Pair<Int, Int>? = null,
) {
    private var row = -1
    val cursor: Cursor = Proxy.newProxyInstance(
        Cursor::class.java.classLoader, arrayOf(Cursor::class.java),
    ) { _, method, args ->
        when (method.name) {
            "moveToNext" -> {
                row++
                reads?.add("next:$row")
                row < rows.size
            }
            "getLong", "getInt", "getString" -> {
                val field = args[0] as Int
                reads?.add("${method.name}:$row:$field")
                if (deniedAt?.first == row && deniedAt?.second == field) throw SecurityException("grant revoked")
                rows[row][field]
            }
            "close" -> reads?.add("close")
            else -> error("unexpected Cursor.${method.name}")
        }
    } as Cursor
}

internal fun calendarFixture(count: Int, seed: Long, start: Long, includePast: Boolean): List<Array<Any?>> {
    val random = Random(seed)
    val day = 86_400_000L
    return List(count) { i ->
        val allDay = i % 13 == 0
        val begin = start + (if (includePast) random.nextInt(10) - 2 else random.nextInt(10)) * day + if (allDay) 0 else random.nextInt(8) * 3_600_000L
        val end = begin + if (allDay) day else (random.nextInt(3) + 1) * 3_600_000L
        arrayOf(
            i.toLong(), begin, end, "event $i".takeUnless { i % 3 == 0 }, "location $i".takeUnless { i % 5 == 0 },
            if (allDay) 1 else 0, "calendar $i".takeUnless { i % 7 == 0 }, random.nextInt(),
        )
    }
}

class PhoneCalendarRowsTest {
    private fun compare(rows: List<Array<Any?>>, now: Long, max: Int) {
        val before = ArrayList<String>()
        val after = ArrayList<String>()
        val a = CalendarFixtureCursor(rows, before).cursor
        val b = CalendarFixtureCursor(rows, after).cursor
        if (max >= 0) {
            assertEquals(baselineCalendarValues(a, now, max), calendarValues(b.use { readCalendarRows(it, now) }, max))
        } else {
            val x = assertThrows(IllegalArgumentException::class.java) { baselineCalendarValues(a, now, max) }
            val y = assertThrows(IllegalArgumentException::class.java) { calendarValues(b.use { readCalendarRows(it, now) }, max) }
            assertEquals(x.message, y.message)
        }
        assertEquals(before, after)
    }

    @Test
    fun agreesWithOldRowsAndReadOrderAcrossTimeZonesLocalesAndCaps() {
        val originalZone = TimeZone.getDefault()
        val originalLocale = Locale.getDefault()
        val start = Instant.parse("2024-03-10T00:00:00Z").toEpochMilli()
        try {
            for (zone in listOf("UTC", "America/New_York", "Europe/Berlin", "Pacific/Auckland", "Asia/Manila")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                for (locale in listOf(Locale.US, Locale.forLanguageTag("ar"), Locale.forLanguageTag("th"))) {
                    Locale.setDefault(locale)
                    val rows = calendarFixture(270, 7301L, start, includePast = true)
                    for (cap in listOf(-1, 0, 1, 10, 100, 1000)) compare(rows, start, cap)
                    compare(emptyList(), start, 100)
                }
            }
        } finally {
            TimeZone.setDefault(originalZone)
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun keepsStableTiesAndExcludesEventsEndingExactlyNow() {
        val now = 0L
        val rows = listOf<Array<Any?>>(
            arrayOf(11L, 0L, 2L, null, null, 0, null, -1),
            arrayOf(22L, 0L, 2L, "", "", 0, "", 0),
            arrayOf(33L, -2L, now, "ended", null, 0, null, 1),
            arrayOf(Long.MAX_VALUE, 0L, 1L, "earlier end", "", 0, "other", Int.MIN_VALUE),
            arrayOf(44L, 0L, 2L, null, null, 0, null, 0xff00ff),
        )
        compare(rows, now, 100)
        compare(rows, now, 2)
        val result = calendarValues(CalendarFixtureCursor(rows).cursor.use { readCalendarRows(it, now) }, 2)
        assertEquals(listOf(Str("${Long.MAX_VALUE}-0"), Str("11-0")), result.map { (it as Obj).fields["id"] })
    }

    @Test
    fun allDayEventsUseLocalMidnightsAcrossBothDstBoundaries() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            for ((day, hours) in listOf("2024-03-10" to 23, "2024-11-03" to 25)) {
                val start = Instant.parse("${day}T00:00:00Z").toEpochMilli()
                val end = start + 86_400_000L
                val rows = listOf<Array<Any?>>(arrayOf(1L, start, end, "all day", null, 1, null, 0))
                compare(rows, start - 1L, 100)
                val fields = (calendarValues(CalendarFixtureCursor(rows).cursor.use { readCalendarRows(it, start - 1L) }, 100).single() as Obj).fields
                val localStart = (fields.getValue("start") as Num).v
                val localEnd = (fields.getValue("end") as Num).v
                assertEquals(hours * 3600.0, localEnd - localStart, 0.0)
            }
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun stillReadsDiscardedRowsAndReportsProviderGrantRevocation() {
        val rows = calendarFixture(12, 1L, 86_400_000L, includePast = false)
        val before = ArrayList<String>()
        val after = ArrayList<String>()
        val deniedAt = 11 to 4
        val a = CalendarFixtureCursor(rows, before, deniedAt).cursor
        val b = CalendarFixtureCursor(rows, after, deniedAt).cursor
        assertThrows(SecurityException::class.java) { baselineCalendarValues(a, 0L, 1) }
        assertThrows(SecurityException::class.java) { calendarValues(b.use { readCalendarRows(it, 0L) }, 1) }
        assertEquals(before, after)
    }
}
