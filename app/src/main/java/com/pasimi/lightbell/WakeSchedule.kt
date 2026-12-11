package com.pasimi.lightbell

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime

internal fun nextWakeTime(
    now: ZonedDateTime,
    hour: Int,
    minute: Int,
    repeatDays: Set<DayOfWeek>,
    lastRunDate: LocalDate? = null
): ZonedDateTime = generateSequence(now.toLocalDate()) { it.plusDays(1) }
    .filter { it != lastRunDate && (repeatDays.isEmpty() || it.dayOfWeek in repeatDays) }
    .map { it.atTime(hour, minute).atZone(now.zone) }
    .first { it.isAfter(now) }
