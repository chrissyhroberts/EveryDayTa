package com.everydayta.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.LocalTime
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TidyCsvInstrumentedTest {
    private lateinit var context: Context
    private lateinit var store: Store
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("daygrid.db")
        store = Store(context)
    }
    @After fun cleanup() { store.close(); context.deleteDatabase("daygrid.db") }

    @Test fun fourDailySlotsExportAsFourRowsAndRoundTripWithOriginalSlots() {
        val date = LocalDate.now().minusDays(3)
        val times = listOf(LocalTime.of(8,0), LocalTime.of(12,0),
            LocalTime.of(16,0), LocalTime.of(20,0))
        val id = store.save(Tracker(0, "Pain", ScaleSemantics.zeroToTenLabels, 0,
            8, 0, false, scaleType = ScaleSemantics.ZERO_TO_TEN, dailyTimes = times))
        (0..3).forEach { store.recordDailySlot(id, date, it, it + 1) }
        val csv = store.csv()
        val lines = csv.trim().lines()
        assertEquals(5, lines.size)
        assertEquals(TidyCsv.columns, lines.first().split(','))
        assertTrue(lines[1].contains("\"08:00\""))
        assertTrue(lines[2].contains("\"12:00\""))
        assertTrue(lines[3].contains("\"16:00\""))
        assertTrue(lines[4].contains("\"20:00\""))
        assertEquals(4, store.previewCsv(csv).unchanged)
        store.recordDailySlot(id, date, 2, null)
        assertEquals(1, store.previewCsv(csv).inserted)
        assertEquals(4, store.importCsv(csv))
        assertEquals(listOf(1,2,3,4), (0..3).map { store.dailySlotScores(id)[OccurrenceKey(date,it)] })
        assertEquals(csv, store.trackerCsv(id))
    }

    @Test fun twoStageCourseIsRepresentedByOneRowPerScheduledOccurrence() {
        val date = LocalDate.now().minusDays(3)
        val plan = FixedCourse(date, listOf(
            CourseStage(1,"first", listOf(LocalTime.of(8,0))),
            CourseStage(1,"second", listOf(LocalTime.of(8,0),LocalTime.of(20,0)))))
        val id = store.createFixedCourse("Course", plan)
        store.recordCourseDose(id, date.plusDays(1), 1, DoseStatus.TAKEN)
        val csv = store.csv()
        val lines = csv.trim().lines()
        assertEquals(4, lines.size)
        assertTrue(lines[1].contains("\"first\""))
        assertTrue(lines[2].contains("\"second\""))
        assertTrue(lines[3].contains("\"TAKEN\""))
        assertTrue(lines[1].contains("\"fixed_course\""))
        try {
            store.previewCsv(csv)
            fail("Course import must never silently flatten dose data")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("JSON backup"))
        }
    }
}
