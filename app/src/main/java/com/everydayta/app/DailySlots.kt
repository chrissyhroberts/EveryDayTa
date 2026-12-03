package com.everydayta.app

import java.time.LocalDate
import java.time.LocalTime

/** An ordinary tracker can have 1–4 independent scores on each scheduled day.
 * Slot zero remains in the original entries table for backward compatibility.
 */
object DailySlotRules {
    fun times(configured: List<LocalTime>, hour: Int, minute: Int): List<LocalTime> =
        if (configured.isEmpty()) listOf(LocalTime.of(hour, minute)) else configured

    fun validate(times: List<LocalTime>) {
        require(times.size in 1..4) { "Choose between one and four daily times" }
        require(times == times.distinct().sorted()) { "Times must be distinct and in chronological order" }
    }

    /** Existing slots must keep their meaning when observations already exist. */
    fun remapRecordedSlots(before: List<LocalTime>, after: List<LocalTime>,
                           recorded: Set<Int>): Map<Int,Int>? {
        // Legacy single-score trackers may freely change their reminder time.
        if (before.size == 1 && after.size == 1) return recorded.associateWith { 0 }
        val remap = recorded.associateWith { old ->
            if (old in before.indices) after.indexOf(before[old]) else -1
        }
        return remap.takeIf { it.values.all { index -> index >= 0 } }
    }

    fun preservesRecordedSlots(before: List<LocalTime>, after: List<LocalTime>,
                               recorded: Set<Int>): Boolean =
        remapRecordedSlots(before, after, recorded) != null

    fun scoresForDay(day: LocalDate, times: List<LocalTime>, scores: Map<OccurrenceKey, Int>): List<Int?> =
        times.indices.map { scores[OccurrenceKey(day, it)] }
}

fun Tracker.recordingTimes(): List<LocalTime> = DailySlotRules.times(dailyTimes, hour, minute)
fun Tracker.hasMultipleDailyTimes(): Boolean = !hasCourse && (recordingTimes().size > 1 || scheduleHistory.size > 1 || scheduleHistory.any { it.times.size > 1 })
