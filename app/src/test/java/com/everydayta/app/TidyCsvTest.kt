package com.everydayta.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class TidyCsvTest {
    @Test fun scoreExportUsesCurrentTrackedItemName() {
        val tracker = Tracker(
            id = 1L,
            name = "Medication",
            labels = listOf("20 mg", "30 mg", "New item 3"),
            palette = 0,
            hour = 8,
            minute = 0,
            reminder = false,
            itemNames = listOf("Morning dose", "Evening dose", "Rescue dose")
        )

        val csv = TidyCsv.score(tracker, LocalDate.of(2026, 12, 2), LocalTime.of(8, 0), 2)

        assertTrue(csv.contains("\"Evening dose\""))
        assertTrue(!csv.contains("\"30 mg\""))
    }

    @Test fun multiScoreExportUsesItsOwnEntryTypeAndCurrentItemName() {
        val tracker = Tracker(
            id = 1L,
            name = "Symptoms",
            labels = listOf("A", "B", "C"),
            palette = 0,
            hour = 8,
            minute = 0,
            reminder = false,
            itemNames = listOf("Headache", "Nausea", "Fatigue"),
            selectionMode = SelectionMode.MULTIPLE
        )

        val csv = TidyCsv.multiScore(tracker, LocalDate.of(2026, 12, 2), LocalTime.of(8, 0), 3)
        assertTrue(csv.contains(",\"multi_score\","))
        assertTrue(csv.contains(",\"Fatigue\",\"3\","))
    }
}
