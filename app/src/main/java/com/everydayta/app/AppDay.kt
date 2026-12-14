package com.everydayta.app

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * EveryDayTa's participant-facing day runs from 03:00 to 02:59 local time.
 * Keeping this conversion in one place prevents the dashboard, notifications,
 * entry validation and sync timestamps from disagreeing around midnight.
 */
object AppDay {
    const val ROLLOVER_HOUR = 3
    private val rollover = LocalTime.of(ROLLOVER_HOUR, 0)

    fun now(zone: ZoneId = ZoneId.systemDefault()): LocalDate = forTime(ZonedDateTime.now(zone))

    fun forTime(time: ZonedDateTime): LocalDate =
        if (time.toLocalTime().isBefore(rollover)) time.toLocalDate().minusDays(1)
        else time.toLocalDate()

    /** Map an app-day label and scheduled clock time to its real calendar date. */
    fun scheduledDate(day: LocalDate, time: LocalTime): LocalDate =
        if (time.isBefore(rollover)) day.plusDays(1) else day

    fun scheduledAt(day: LocalDate, time: LocalTime, zone: ZoneId): ZonedDateTime =
        scheduledDate(day, time).atTime(time).atZone(zone)

    fun nextRollover(now: ZonedDateTime): ZonedDateTime =
        forTime(now).plusDays(1).atTime(rollover).atZone(now.zone)
}
