package com.pasimi.lightbell

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class WakeScheduleTest {
    private val toronto = ZoneId.of("America/Toronto")

    @Test
    fun oneTimeAlarmMovesToTomorrowWhenTimeHasPassed() {
        val now = ZonedDateTime.of(2026, 12, 11, 8, 0, 0, 0, toronto)

        assertEquals(now.plusDays(1).withHour(7), nextWakeTime(now, 7, 0, emptySet()))
    }

    @Test
    fun weekdayAlarmRollsFromFridayToMondayDuringFridaySunrise() {
        val now = ZonedDateTime.of(2026, 12, 11, 6, 55, 0, 0, toronto)
        val weekdays = DayOfWeek.entries.take(5).toSet()

        assertEquals(
            now.plusDays(3).withHour(7).withMinute(0),
            nextWakeTime(now, 7, 0, weekdays, now.toLocalDate())
        )
    }

    @Test
    fun midnightSunriseSkipsTheWakeDateEvenIfRunStartsThePreviousDay() {
        val now = ZonedDateTime.of(2026, 12, 13, 23, 57, 0, 0, toronto)

        assertEquals(
            ZonedDateTime.of(2026, 12, 21, 0, 2, 0, 0, toronto),
            nextWakeTime(now, 0, 2, setOf(DayOfWeek.MONDAY), LocalDate.of(2026, 12, 14))
        )
    }

    @Test
    fun springGapMovesTheMissingTimeForwardByTheGap() {
        val now = ZonedDateTime.of(2026, 3, 7, 12, 0, 0, 0, toronto)

        assertEquals(
            ZonedDateTime.of(2026, 3, 8, 3, 30, 0, 0, toronto),
            nextWakeTime(now, 2, 30, setOf(DayOfWeek.SUNDAY))
        )
    }

    @Test
    fun fallOverlapUsesFirstOccurrenceOnly() {
        val repeatedTime = ZonedDateTime.of(2026, 11, 1, 1, 30, 0, 0, toronto)
        val now = repeatedTime.plusMinutes(15)
        val sundays = setOf(DayOfWeek.SUNDAY)

        assertEquals(repeatedTime, nextWakeTime(repeatedTime.minusMinutes(15), 1, 30, sundays))
        assertEquals(repeatedTime.plusWeeks(1), nextWakeTime(now, 1, 30, sundays))
    }

    @Test
    fun changingZonesKeepsTheChosenLocalTime() {
        val now = ZonedDateTime.of(2026, 12, 11, 12, 0, 0, 0, toronto)
        val vancouver = ZoneId.of("America/Vancouver")
        val saturdays = setOf(DayOfWeek.SATURDAY)

        assertEquals(
            nextWakeTime(now, 7, 0, saturdays).withZoneSameLocal(vancouver),
            nextWakeTime(now.withZoneSameInstant(vancouver), 7, 0, saturdays)
        )
    }
}
