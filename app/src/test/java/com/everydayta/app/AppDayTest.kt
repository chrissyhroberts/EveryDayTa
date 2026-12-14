package com.everydayta.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class AppDayTest {
    private val zone = ZoneId.of("Europe/London")

    @Test fun participantDayStaysOnPreviousDateBeforeThree() {
        assertEquals(
            LocalDate.of(2026, 12, 3),
            AppDay.forTime(ZonedDateTime.of(2026, 12, 4, 2, 59, 59, 0, zone))
        )
        assertEquals(
            LocalDate.of(2026, 12, 4),
            AppDay.forTime(ZonedDateTime.of(2026, 12, 4, 3, 0, 0, 0, zone))
        )
    }

    @Test fun earlyMorningScheduledTimeBelongsToThePreviousParticipantDay() {
        val day = LocalDate.of(2026, 12, 3)
        val scheduled = AppDay.scheduledAt(day, LocalTime.of(2, 30), zone)
        assertEquals(LocalDate.of(2026, 12, 4), scheduled.toLocalDate())
        assertEquals(day, AppDay.forTime(scheduled))
        assertTrue(AppDay.nextRollover(scheduled).isAfter(scheduled))
    }
}
