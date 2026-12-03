package com.everydayta.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class MeasurementTodayRulesTest {
    private val day = LocalDate.of(2026, 10, 28)
    private fun measure(id: Long, name: String, scheduled: Boolean = false, paused: Boolean = false,
                        schedule: RecordingSchedule = RecordingSchedule.DAILY) = MeasureTracker(
        id = id, name = name, variables = listOf(MeasureVariable(label = "Reading")),
        scheduled = scheduled, paused = paused, schedule = schedule
    )

    @Test fun adHocMeasuresAreVisibleWithoutShowAll() {
        val measures = listOf(measure(1, "Humidity"), measure(2, "Temperature"))
        assertEquals(listOf(1L, 2L), MeasurementTodayRules.visible(measures, day, false).map { it.id })
    }

    @Test fun dueScheduledMeasurementsComeBeforeAdHoc() {
        val measures = listOf(measure(1, "Humidity"), measure(2, "Pressure", scheduled = true))
        assertEquals(listOf(2L, 1L), MeasurementTodayRules.visible(measures, day, false).map { it.id })
    }

    @Test fun notDueScheduledIsOnlyVisibleAfterShowAll() {
        val sunday = RecordingSchedule(kind = RecordingSchedule.Kind.WEEKDAYS, weekdays = setOf(7))
        val measures = listOf(measure(1, "Humidity"), measure(2, "Weight", true, schedule = sunday))
        assertEquals(listOf(1L), MeasurementTodayRules.visible(measures, day, false).map { it.id })
        assertEquals(listOf(1L, 2L), MeasurementTodayRules.visible(measures, day, true).map { it.id })
    }

    @Test fun pausedMeasuresStayHidden() {
        val measures = listOf(measure(1, "Humidity", paused = true), measure(2, "Pressure", true))
        assertEquals(listOf(2L), MeasurementTodayRules.visible(measures, day, true).map { it.id })
    }
}
