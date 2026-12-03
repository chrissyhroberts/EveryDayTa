package com.everydayta.app

import android.content.ContentValues
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.Instant
import java.util.UUID

/** Schedules define requested observations; actual measurements retain their own timestamps.
 * Multiple revisions are retained to explain earlier collection expectations. */
data class MeasurementScheduleRevision(
    val effectiveDate: LocalDate,
    val enabled: Boolean,
    val schedule: RecordingSchedule,
    val times: List<LocalTime>
)

fun encodeMeasurementTimes(times: List<LocalTime>): String =
    JSONArray(times.map { it.toString() }).toString()

fun parseMeasurementTimes(raw: String): List<LocalTime> {
    val array = JSONArray(raw)
    require(array.length() in 1..4) { "Schedule must have one to four times" }
    return (0 until array.length()).map { LocalTime.parse(array.getString(it)) }.also {
        require(it == it.sorted() && it.distinct().size == it.size) { "Times must be distinct and sorted" }
    }
}

/** A due occurrence is not an actual observed-at timestamp. */
data class MeasureOccurrence(val measureId: Long, val date: LocalDate, val time: LocalTime)

fun MeasureTracker.occurrencesOn(date: LocalDate): List<MeasureOccurrence> =
    if (!scheduled || paused || !schedule.dueOn(date)) emptyList()
    else dailyTimes.map { MeasureOccurrence(id,date,it) }

/** Track completion independently: a measurement at 10:06 should remain an actual 10:06
 * observation, while satisfying the scheduled 10:00 check-in it was recorded against. */
fun Store.measureCompleted(measureId: Long, date: LocalDate): Set<LocalTime> = buildSet {
    readableDatabase.rawQuery("SELECT time FROM measure_checkins WHERE tracker_id=? AND day=?",
        arrayOf(measureId.toString(), date.toString())).use { c ->
        while(c.moveToNext()) add(LocalTime.parse(c.getString(0)))
    }
}

fun Store.pendingMeasureOccurrences(measure: MeasureTracker, date: LocalDate): List<MeasureOccurrence> {
    val completed = measureCompleted(measure.id,date)
    return measure.occurrencesOn(date).filter { it.time !in completed }
}

/** Explicit acknowledgement without falsifying an actual measurement value. */
fun Store.completeMeasurementOccurrence(occurrence: MeasureOccurrence, eventId: String? = null) {
    val current=measureTrackers().firstOrNull { it.id==occurrence.measureId }
        ?: error("Measurement no longer exists")
    require(occurrence in current.occurrencesOn(occurrence.date)) { "This schedule has changed" }
    if (eventId != null) {
        require(measureEvents(occurrence.measureId).any { it.id==eventId }) { "Observation does not exist" }
    }
    val db=writableDatabase
    db.insertOrThrow("measure_checkins",null,ContentValues().apply {
        put("tracker_id",occurrence.measureId);put("day",occurrence.date.toString())
        put("time",occurrence.time.toString());put("recorded_at",Instant.now().toString())
        if(eventId==null)putNull("event_id") else put("event_id",eventId)
    })
}

fun Store.measureScheduleHistory(id:Long):JSONArray=JSONArray().apply {
    readableDatabase.rawQuery("SELECT effective_date,enabled,schedule,times FROM measure_schedule_history WHERE tracker_id=? ORDER BY effective_date",
        arrayOf(id.toString())).use { c ->
        while(c.moveToNext())put(JSONObject().put("date",c.getString(0)).put("enabled",c.getInt(1)!=0)
            .put("schedule",c.getString(2)).put("times",JSONArray(c.getString(3))))
    }
}
fun decodeMeasureScheduleHistory(array:JSONArray):List<MeasurementScheduleRevision> {
    require(array.length()<=5000) { "Too many schedule revisions" }
    return (0 until array.length()).map { index ->
        val o=array.getJSONObject(index)
        MeasurementScheduleRevision(LocalDate.parse(o.getString("date")),o.getBoolean("enabled"),
            RecordingSchedule.decode(o.getString("schedule")),parseMeasurementTimes(o.getJSONArray("times").toString()))
    }.also { require(it.map(MeasurementScheduleRevision::effectiveDate).distinct().size==it.size) }
}
fun Store.restoreMeasureScheduleHistory(id:Long,history:List<MeasurementScheduleRevision>) {
    writableDatabase.delete("measure_schedule_history","tracker_id=?",arrayOf(id.toString()))
    history.forEach { r ->
        writableDatabase.insertOrThrow("measure_schedule_history",null,ContentValues().apply {
            put("tracker_id",id);put("effective_date",r.effectiveDate.toString())
            put("schedule",r.schedule.encode());put("times",encodeMeasurementTimes(r.times))
            put("enabled",if(r.enabled)1 else 0)
        })
    }
}

/** Completion rows survive a later schedule edit; no assumption about clinical semantics. */
fun Store.measureCheckins(id:Long):JSONArray=JSONArray().apply {
    readableDatabase.rawQuery("SELECT day,time,recorded_at,event_id FROM measure_checkins WHERE tracker_id=? ORDER BY day,time",
        arrayOf(id.toString())).use { c ->
        while(c.moveToNext())put(JSONObject().put("day",c.getString(0)).put("time",c.getString(1))
            .put("recordedAt",c.getString(2)).put("eventId",if(c.isNull(3))JSONObject.NULL else c.getString(3)))
    }
}
fun Store.restoreMeasureCheckins(id:Long, array:JSONArray,knownEventIds:Set<String>) {
    require(array.length()<=500_000) { "Too many scheduled check-ins" }
    (0 until array.length()).forEach { index ->
        val o=array.getJSONObject(index)
        val day=LocalDate.parse(o.getString("day"))
        val time=LocalTime.parse(o.getString("time"))
        val recorded=Instant.parse(o.getString("recordedAt"))
        val eventId=if(o.isNull("eventId")) null else o.getString("eventId")
        require(eventId==null || eventId in knownEventIds) { "Missing referenced measurement event" }
        writableDatabase.insertOrThrow("measure_checkins",null,ContentValues().apply {
            put("tracker_id",id);put("day",day.toString());put("time",time.toString())
            put("recorded_at",recorded.toString());if(eventId==null)putNull("event_id") else put("event_id",eventId)
        })
    }
}
