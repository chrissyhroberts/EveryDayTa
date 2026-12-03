package com.everydayta.app

import java.time.LocalDate
import java.time.LocalTime

/** The user edits today's schedule ad hoc. Historic snapshots are not future programmes. */
data class DailyScheduleVersion(
    val effectiveFrom: LocalDate,
    val schedule: RecordingSchedule,
    val times: List<LocalTime>
) {
    init { schedule.validate(); DailySlotRules.validate(times) }
}

data class TimedObservation(val date: LocalDate, val time: LocalTime, val score: Int, val recordedAt: String = "")

/** One selected item in a multi-select occurrence. The item index is stable; its
 * current display name is resolved from the tracker at render time. */
data class MultiSelectionObservation(
    val date: LocalDate,
    val time: LocalTime,
    val itemIndex: Int,
    val recordedAt: String = ""
)

/** Current tracker settings are used if this is a newly created or legacy in-memory Tracker. */
fun Tracker.scheduleOn(date: LocalDate): RecordingSchedule = scheduleHistory
    .lastOrNull { !it.effectiveFrom.isAfter(date) }?.schedule ?: schedule

fun Tracker.timesOn(date: LocalDate): List<LocalTime> = scheduleHistory
    .lastOrNull { !it.effectiveFrom.isAfter(date) }?.times ?: recordingTimes()

fun Tracker.dueOn(date: LocalDate): Boolean = scheduleOn(date).dueOn(date)

/** Decide whether a change is meaningful, without inspecting or rewriting observations. */
fun DailyScheduleVersion.matches(tracker: Tracker): Boolean =
    schedule == tracker.schedule && times == tracker.recordingTimes()
