package com.everydayta.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class TrackedItemsTest {
    @Test fun itemsAreIndependentAndEffectiveDated() {
        val day = LocalDate.of(2026, 11, 18)
        val jeff = TrackedItem(name="Jeff", effectiveFrom=day, times=listOf(LocalTime.of(9, 0)))
        val woofy = TrackedItem(name="Woofy", effectiveFrom=day, times=listOf(LocalTime.of(9, 0)))
        val retired = woofy.copy(retiredOn=day.plusDays(1))
        val tracker = MeasureTracker(name="Dogs fed", variables=listOf(MeasureVariable(label="Fed", kind=MeasureKind.INTEGER)), items=listOf(jeff, retired))
        assertEquals(2, tracker.itemOccurrencesOn(day).size)
        assertEquals(1, tracker.itemOccurrencesOn(day.plusDays(1)).size)
        assertTrue(tracker.itemOccurrencesOn(day.plusDays(1)).single().itemId == jeff.id)
    }

    @Test fun duplicateNamesAndInvalidRetirementAreRejected() {
        val start=LocalDate.of(2026, 1, 1)
        val a=TrackedItem(name="Jeff", effectiveFrom=start)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            TrackedItemRules.validate(listOf(a, a.copy(id=java.util.UUID.randomUUID().toString(), name="jeff")))
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            TrackedItemRules.validate(listOf(a.copy(retiredOn=start.minusDays(1))))
        }
    }
}
