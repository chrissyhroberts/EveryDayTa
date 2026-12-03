package com.everydayta.app

import java.time.LocalDate
import java.time.LocalTime

/** A single long-format schema for every user-visible CSV export.
 * One row identifies exactly one recorded score/item or one scheduled course occurrence.
 * Blank score/status fields are missing values, never zeros or "not taken".
 */
object TidyCsv {
    const val HEADER = "tracker_uuid,tracker,date,slot,scheduled_time,entry_type,score,label,level_index,scale_type,dose_label,status,recorded_at\r\n"
    val columns = HEADER.trimEnd('\r', '\n').split(',')

    private fun quote(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""

    fun line(values: List<String>): String {
        require(values.size == columns.size) { "Wrong number of tidy CSV columns" }
        return values.joinToString(",", transform = ::quote) + "\r\n"
    }

    fun score(tracker: Tracker, day: LocalDate, time: LocalTime, level: Int,
              recordedAt: String = ""): String {
        // An ad-hoc schedule edit never changes the clock time of a saved observation.
        val slot=tracker.timesOn(day).indexOf(time)
        val label = tracker.itemNameAt(level - 1).ifEmpty {
            error("Recorded level is outside the tracker scale")
        }
        return line(listOf(tracker.uuid, tracker.name, day.toString(), (slot + 1).toString(),
            time.toString(), "daily_score", ScaleSemantics.displayScore(tracker.scaleType, level).toString(),
            label, level.toString(), tracker.scaleType, "", "", recordedAt))
    }

    fun multiScore(tracker: Tracker, day: LocalDate, time: LocalTime, level: Int,
                   recordedAt: String = ""): String {
        val slot=tracker.timesOn(day).indexOf(time)
        val label = tracker.itemNameAt(level - 1).ifEmpty {
            error("Recorded level is outside the tracker scale")
        }
        return line(listOf(tracker.uuid, tracker.name, day.toString(), (slot + 1).toString(),
            time.toString(), "multi_score", ScaleSemantics.displayScore(tracker.scaleType, level).toString(),
            label, level.toString(), tracker.scaleType, "", "", recordedAt))
    }

    fun course(tracker: Tracker, day: LocalDate, event: ScheduledOccurrence,
               record: DoseRecord?): String =
        line(listOf(tracker.uuid, tracker.name, day.toString(), (event.slot + 1).toString(),
            event.time.toString(), "fixed_course", "", "", "", "",
            event.doseLabel, record?.status?.name.orEmpty(), record?.recordedAt.orEmpty()))
}

/** Long-format rows, optionally restricted to a calendar year. */
fun Store.tidyRows(tracker: Tracker, year: Int? = null): String = buildString {
    val plan = fixedCourse(tracker.id)
    if (plan != null) {
        val records = courseRecords(tracker.id)
        val duration = plan.stages.sumOf { it.days }.toLong()
        for (offset in 0L until duration) {
            val date = plan.start.plusDays(offset)
            if (year != null && date.year != year) continue
            plan.eventsOn(date).forEach { event ->
                append(TidyCsv.course(tracker, date, event, records[OccurrenceKey(date, event.slot)]))
            }
        }
    } else {
        if (tracker.selectionMode == SelectionMode.MULTIPLE) {
            multiSelectionObservations(tracker.id).forEach { record ->
                if(year==null || record.date.year==year)
                    append(TidyCsv.multiScore(tracker,record.date,record.time,record.itemIndex + 1,record.recordedAt))
            }
        } else timedObservations(tracker.id).forEach { record ->
            if(year==null || record.date.year==year)
                append(TidyCsv.score(tracker,record.date,record.time,record.score,record.recordedAt))
        }
    }
}

fun Store.trackerCsv(id: Long, year: Int? = null): String {
    val tracker = trackers().first { it.id == id }
    return TidyCsv.HEADER + tidyRows(tracker, year)
}
