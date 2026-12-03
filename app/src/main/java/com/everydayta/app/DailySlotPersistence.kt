package com.everydayta.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.Instant

fun Store.dailyScheduleHistory(id: Long): List<DailyScheduleVersion> {
    val versions=mutableListOf<DailyScheduleVersion>()
    readableDatabase.rawQuery(
        "SELECT effective_day,schedule,times_json FROM tracker_schedule_history WHERE tracker_id=? ORDER BY effective_day",
        arrayOf(id.toString())
    ).use { c -> while(c.moveToNext()) {
        val array=JSONArray(c.getString(2))
        versions+=DailyScheduleVersion(LocalDate.parse(c.getString(0)),
            RecordingSchedule.decode(c.getString(1)),
            (0 until array.length()).map { LocalTime.parse(array.getString(it)) })
    }}
    return versions
}

/** Each row permanently identifies a date and clock time; not a slot index. */
fun Store.timedObservations(id:Long):List<TimedObservation> {
    val rows=mutableListOf<TimedObservation>()
    readableDatabase.rawQuery(
        "SELECT day,time,score,recorded_at FROM daily_timed_scores WHERE tracker_id=? ORDER BY day,time",
        arrayOf(id.toString())
    ).use { c -> while(c.moveToNext()) rows+=TimedObservation(
        LocalDate.parse(c.getString(0)),LocalTime.parse(c.getString(1)),c.getInt(2),c.getString(3)) }
    return rows
}

fun Store.multiSelectionObservations(id:Long):List<MultiSelectionObservation> {
    val rows=mutableListOf<MultiSelectionObservation>()
    readableDatabase.rawQuery(
        "SELECT day,time,item_index,recorded_at FROM tracker_multi_entries WHERE tracker_id=? ORDER BY day,time,item_index",
        arrayOf(id.toString())
    ).use { c -> while(c.moveToNext()) rows += MultiSelectionObservation(
        LocalDate.parse(c.getString(0)), LocalTime.parse(c.getString(1)), c.getInt(2), c.getString(3)) }
    return rows
}

internal fun Store.putTimedObservation(id:Long, day:LocalDate,time:LocalTime,score:Int?, recordedAt:String? = null) {
    if (score==null) writableDatabase.delete("daily_timed_scores",
        "tracker_id=? AND day=? AND time=?",arrayOf(id.toString(),day.toString(),time.toString()))
    else writableDatabase.insertWithOnConflict("daily_timed_scores",null,ContentValues().apply {
        put("tracker_id",id);put("day",day.toString());put("time",time.toString());put("score",score)
        put("recorded_at",recordedAt ?: Instant.now().toString())
    },SQLiteDatabase.CONFLICT_REPLACE)
}

/** Existing consumers use date + display slot. Resolve the slot from that day's schedule. */
fun Store.dailySlotScores(id: Long): Map<OccurrenceKey,Int> {
    val tracker=trackers().firstOrNull {it.id==id} ?: return emptyMap()
    val out=mutableMapOf<OccurrenceKey,Int>()
    timedObservations(id).forEach { obs ->
        val slot=tracker.timesOn(obs.date).indexOf(obs.time)
        if(slot>=0) out[OccurrenceKey(obs.date,slot)]=obs.score
    }
    return out
}

fun Store.recordDailySlot(id:Long,date:LocalDate,slot:Int,score:Int?) {
    val t=trackers().firstOrNull {it.id==id} ?: error("Unknown tracker")
    require(!t.hasCourse) { "This is a fixed course, not a daily tracker" }
    require(t.selectionMode == SelectionMode.ONE) { "Use multi-select entry for this tracker" }
    val times=t.timesOn(date)
    require(slot in times.indices) { "Unscheduled daily time" }
    require(!t.paused) { "Resume this tracker before recording entries" }
    require(dateEntryAllowed(date,LocalDate.now(),t.allowPastEntries,t.allowFutureEntries)) {
        "Entry is disabled for this date in tracker settings"
    }
    require(score==null || (score in 1..t.labels.size && score - 1 !in t.retiredLabelIndices)) {
        "That tracked item is retired; restore it in Edit to record it again"
    }
    putTimedObservation(id,date,times[slot],score)
}

/** Correct an observation made under an earlier same-day schedule without
 * reinterpreting its actual time as one of the new slots. */
fun Store.recordHistoricalTime(id:Long,date:LocalDate,time:LocalTime,score:Int?) {
    val tracker=trackers().firstOrNull {it.id==id} ?: error("Unknown tracker")
    require(!tracker.hasCourse && !tracker.paused) { "This tracker cannot be edited" }
    require(tracker.selectionMode == SelectionMode.ONE) { "Use multi-select entry for this tracker" }
    require(dateEntryAllowed(date,LocalDate.now(),tracker.allowPastEntries,tracker.allowFutureEntries)) {
        "Entry is disabled for this date"
    }
    require(score==null || (score in 1..tracker.labels.size && score - 1 !in tracker.retiredLabelIndices)) {
        "That tracked item is retired; restore it in Edit to record it again"
    }
    require(timedObservations(id).any {it.date==date && it.time==time}) {
        "Historical observation no longer exists"
    }
    putTimedObservation(id,date,time,score)
}

internal fun parseDailySlotBackup(o:JSONObject,times:List<LocalTime>,labelCount:Int):
    List<Pair<OccurrenceKey,Int>> {
    val array=o.optJSONArray("slotEntries") ?: return emptyList()
    require(array.length()<=200_000) { "Too many daily slot entries" }
    val used=mutableSetOf<OccurrenceKey>()
    return (0 until array.length()).map { index ->
        val entry=array.getJSONObject(index)
        val day=LocalDate.parse(entry.getString("day"))
        val slot=entry.getInt("slot");val score=entry.getInt("score")
        require(slot in 1 until times.size && score in 1..labelCount) { "Invalid daily slot score" }
        val key=OccurrenceKey(day,slot)
        require(used.add(key)) { "Duplicate daily slot score" }
        key to score
    }
}

fun dailyTimesFromBackup(o:JSONObject):List<LocalTime> {
    val array=o.optJSONArray("dailyTimes") ?: return emptyList()
    val times=(0 until array.length()).map{LocalTime.parse(array.getString(it))}
    if(times.isNotEmpty()) DailySlotRules.validate(times)
    require(times.isEmpty() || times.first()==LocalTime.of(o.getInt("hour"),o.getInt("minute"))) {
        "First daily time must match reminder time"
    }
    return times
}

fun parseMultiSelectionBackup(o:JSONObject,labelCount:Int):List<MultiSelectionObservation> {
    val a=o.optJSONArray("multiEntries") ?: return emptyList()
    require(a.length()<=200_000) { "Too many multi-select entries" }
    val keys=mutableSetOf<Triple<LocalDate,LocalTime,Int>>()
    val rows=(0 until a.length()).map { index ->
        val e=a.getJSONObject(index)
        val day=LocalDate.parse(e.getString("day"))
        val time=LocalTime.parse(e.getString("time"))
        val itemIndex=e.getInt("itemIndex")
        val recordedAt=e.optString("recordedAt", "")
        require(day.toString()==e.getString("day") && time.toString()==e.getString("time") &&
            itemIndex in 0 until labelCount &&
            (recordedAt.isEmpty() || runCatching { Instant.parse(recordedAt) }.isSuccess)) {
            "Invalid multi-select entry"
        }
        require(keys.add(Triple(day,time,itemIndex))) { "Duplicate multi-select entry" }
        MultiSelectionObservation(day,time,itemIndex,recordedAt)
    }
    require(rows.groupingBy { it.date to it.time }.eachCount().values.all {
        it <= SelectionMode.MAX_ITEMS_PER_OCCURRENCE
    }) { "Too many selected items in one occurrence" }
    return rows
}

internal fun Store.restoreMultiSelections(id:Long,records:List<MultiSelectionObservation>) {
    val tracker=trackers().first { it.id==id }
    require(tracker.selectionMode == SelectionMode.MULTIPLE || records.isEmpty()) {
        "Multi-select records require a multi-select tracker"
    }
    records.forEach { row ->
        writableDatabase.insertOrThrow("tracker_multi_entries",null,ContentValues().apply {
            put("tracker_id",id);put("day",row.date.toString());put("time",row.time.toString())
            put("item_index",row.itemIndex);put("recorded_at",row.recordedAt.ifEmpty { Instant.now().toString() })
        })
    }
}

internal fun Store.restoreDailySlots(id:Long,records:List<Pair<OccurrenceKey,Int>>) {
    val tracker=trackers().first { it.id==id }
    records.forEach { (key,score) ->
        val time=tracker.timesOn(key.date).getOrNull(key.slot)
            ?: error("Legacy backup has an invalid recorded slot")
        putTimedObservation(id,key.date,time,score)
    }
}

/** v11 backups preserve historical schedule snapshots and ad-hoc timed entries. */
fun parseTimedBackup(o:JSONObject,labels:Int):List<TimedObservation> {
    val a=o.optJSONArray("timedEntries") ?: return emptyList()
    require(a.length()<=200_000) { "Too many timed entries" }
    val keys=mutableSetOf<Pair<LocalDate,LocalTime>>()
    return (0 until a.length()).map { index ->
        val e=a.getJSONObject(index)
        val row=TimedObservation(LocalDate.parse(e.getString("day")),
            LocalTime.parse(e.getString("time")),e.getInt("score"),e.optString("recordedAt", ""))
        require(row.score in 1..labels && keys.add(row.date to row.time) &&
            (row.recordedAt.isEmpty() || runCatching { Instant.parse(row.recordedAt) }.isSuccess)) {
            "Invalid or duplicate timed score"
        }
        row
    }
}

fun parseScheduleHistoryBackup(o:JSONObject):List<DailyScheduleVersion> {
    val a=o.optJSONArray("scheduleHistory") ?: return emptyList()
    require(a.length() in 1..200) { "Invalid schedule history" }
    val entries=(0 until a.length()).map { index ->
        val e=a.getJSONObject(index)
        val times=e.getJSONArray("times")
        DailyScheduleVersion(LocalDate.parse(e.getString("effectiveFrom")),
            RecordingSchedule.decode(e.getString("schedule")),
            (0 until times.length()).map {LocalTime.parse(times.getString(it))})
    }
    require(entries==entries.sortedBy{it.effectiveFrom} &&
        entries.map{it.effectiveFrom}.distinct().size==entries.size &&
        entries.first().effectiveFrom==LocalDate.of(1,1,1)) { "Invalid schedule history ordering" }
    return entries
}

internal fun Store.restoreTimedData(id:Long,versions:List<DailyScheduleVersion>,rows:List<TimedObservation>) {
    writableDatabase.delete("tracker_schedule_history","tracker_id=?",arrayOf(id.toString()))
    versions.forEach { v -> writableDatabase.execSQL(
        "INSERT INTO tracker_schedule_history VALUES(?,?,?,?)",
        arrayOf(id,v.effectiveFrom.toString(),v.schedule.encode(),JSONArray(v.times.map{it.toString()}).toString())) }
    rows.forEach { row -> putTimedObservation(id,row.date,row.time,row.score,row.recordedAt) }
}

fun Store.dailySlotsCsv(id:Long):String=trackerCsv(id)
