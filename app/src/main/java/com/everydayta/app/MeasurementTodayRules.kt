package com.everydayta.app

import java.time.LocalDate

/** A measurement without a schedule is still an active tracker and belongs on
 * Today. "Show all" only needs to reveal scheduled measurements not due today.
 */
object MeasurementTodayRules {
    fun visible(measures: List<MeasureTracker>, day: LocalDate, showAll: Boolean): List<MeasureTracker> {
        val active = measures.filterNot { it.paused }
        val visible = active.filter { showAll || !it.scheduled || it.schedule.dueOn(day) }
        // Scheduled-due first, ad-hoc second, scheduled-not-due (Show all) last.
        return visible.sortedWith(compareBy<MeasureTracker> {
            when {
                it.scheduled && it.schedule.dueOn(day) -> 0
                !it.scheduled -> 1
                else -> 2
            }
        }.thenBy { it.name.lowercase() })
    }
}
