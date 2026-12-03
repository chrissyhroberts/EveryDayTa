package com.everydayta.app

import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** A course is one tracker with one or more consecutive, finite stages.
 * Daily observations remain in the existing entries table; a course uses separate
 * occurrence-level observations so AM and PM are never mistaken for one record.
 */
data class CourseStage(
    val days: Int,
    val doseLabel: String,
    val times: List<LocalTime>
)

data class FixedCourse(
    val start: LocalDate,
    val stages: List<CourseStage>,
    /** First day on which no further occurrences are scheduled. */
    val stoppedFrom: LocalDate? = null,
    val remindersEnabled: Boolean = true
) {
    val end: LocalDate get() = start.plusDays(stages.sumOf { it.days }.toLong() - 1)
    fun validate() {
        require(stages.isNotEmpty() && stages.size <= 12) { "A course needs 1–12 stages" }
        require(stages.all { it.days in 1..365 && it.doseLabel.isNotBlank() && it.doseLabel.length <= 100 })
        require(stages.sumOf { it.days } <= 3650) { "The course is too long" }
        stages.forEach { stage ->
            require(stage.times.size in 1..4) { "Choose 1–4 times per day" }
            require(stage.times == stage.times.distinct().sorted()) { "Times must be unique and in order" }
        }
        require(stoppedFrom == null || !stoppedFrom.isBefore(start)) { "Stop date cannot precede start" }
    }
    fun stageAt(date: LocalDate): IndexedStage? {
        if (date.isBefore(start) || date.isAfter(end) || (stoppedFrom != null && !date.isBefore(stoppedFrom))) return null
        val dayIndex = ChronoUnit.DAYS.between(start, date).toInt()
        var offset = 0
        stages.forEachIndexed { index, stage ->
            if (dayIndex < offset + stage.days) return IndexedStage(index, stage, dayIndex - offset + 1)
            offset += stage.days
        }
        return null
    }
    fun eventsOn(date: LocalDate): List<ScheduledOccurrence> {
        val phase = stageAt(date) ?: return emptyList()
        return phase.stage.times.mapIndexed { index, time ->
            ScheduledOccurrence(date, index, phase.index, time, phase.stage.doseLabel)
        }
    }
    fun nextEventAfter(afterDate: LocalDate, afterTime: LocalTime, slot: Int): ScheduledOccurrence? {
        var day = if (afterDate.isBefore(start)) start else afterDate
        while (!day.isAfter(end)) {
            val occurrence = eventsOn(day).getOrNull(slot)
            if (occurrence != null && (day.isAfter(afterDate) || occurrence.time.isAfter(afterTime))) return occurrence
            day = day.plusDays(1)
        }
        return null
    }
}

data class IndexedStage(val index: Int, val stage: CourseStage, val dayWithinStage: Int)
data class ScheduledOccurrence(val date: LocalDate, val slot: Int, val stage: Int, val time: LocalTime, val doseLabel: String)
data class OccurrenceKey(val date: LocalDate, val slot: Int)
enum class DoseStatus { TAKEN, NOT_TAKEN, SKIPPED }

data class DoseRecord(val status: DoseStatus, val recordedAt: String)

/** Display semantics for a single heatmap cell. Order is never recomputed from recorded data. */
object CourseCellRules {
    enum class Shape { EMPTY, WHOLE, TWO_TRIANGLES, FOUR_QUADRANTS }
    fun shape(count: Int): Shape = when(count) {
        0 -> Shape.EMPTY
        1 -> Shape.WHOLE
        2 -> Shape.TWO_TRIANGLES
        3, 4 -> Shape.FOUR_QUADRANTS
        else -> error("Maximum four occurrences per day")
    }
    fun slotAt(count: Int, x: Float, y: Float): Int? {
        require(x in 0f..1f && y in 0f..1f)
        return when (shape(count)) {
            Shape.EMPTY -> null
            Shape.WHOLE -> 0
            // AM is the top-left half, PM the bottom-right half.
            Shape.TWO_TRIANGLES -> if (x+y < 1f) 0 else 1
            Shape.FOUR_QUADRANTS -> {
                val index = (if (y < .5f) 0 else 2) + (if (x < .5f) 0 else 1)
                index.takeIf { it < count }
            }
        }
    }
}
