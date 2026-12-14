package com.everydayta.app

import android.content.ContentValues
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.Instant

internal object CourseCodec {
    fun encode(plan: FixedCourse): JSONObject = JSONObject()
        .put("start", plan.start.toString())
        .put("stoppedFrom", plan.stoppedFrom?.toString() ?: JSONObject.NULL)
        .put("remindersEnabled", plan.remindersEnabled)
        .put("stages", JSONArray().apply {
            plan.stages.forEach { stage -> put(JSONObject()
                .put("days", stage.days)
                .put("doseLabel", stage.doseLabel)
                .put("times", JSONArray(stage.times.map { it.toString() }))) }
        })

    fun decode(json: JSONObject): FixedCourse {
        val stages = json.getJSONArray("stages")
        require(stages.length() in 1..12)
        val plan = FixedCourse(
            start = LocalDate.parse(json.getString("start")),
            stages = (0 until stages.length()).map { index ->
                val stage = stages.getJSONObject(index)
                val times = stage.getJSONArray("times")
                CourseStage(stage.getInt("days"), stage.getString("doseLabel"),
                    (0 until times.length()).map { LocalTime.parse(times.getString(it)) })
            },
            stoppedFrom = if (json.isNull("stoppedFrom")) null else LocalDate.parse(json.getString("stoppedFrom")),
            remindersEnabled = json.optBoolean("remindersEnabled", true)
        )
        plan.validate()
        return plan
    }
}

/** Stable v1.1.0 course storage; original daily entries are never repurposed. */
fun Store.fixedCourse(id: Long): FixedCourse? = readableDatabase.rawQuery(
    "SELECT plan FROM fixed_courses WHERE tracker_id=?", arrayOf(id.toString())
).use { cursor -> if (cursor.moveToFirst()) CourseCodec.decode(JSONObject(cursor.getString(0))) else null }

fun Store.courseRecords(id: Long): Map<OccurrenceKey, DoseRecord> {
    val records = mutableMapOf<OccurrenceKey, DoseRecord>()
    readableDatabase.rawQuery(
        "SELECT day,slot,status,recorded_at FROM course_records WHERE tracker_id=? ORDER BY day,slot",
        arrayOf(id.toString())
    ).use { cursor ->
        while (cursor.moveToNext()) records[OccurrenceKey(LocalDate.parse(cursor.getString(0)), cursor.getInt(1))] =
            DoseRecord(DoseStatus.valueOf(cursor.getString(2)), cursor.getString(3))
    }
    return records
}

/** Create a course as a first-class tracker in one SQLite transaction.
 * An invalid schedule cannot leave a blank or misleading daily tracker behind.
 */
fun Store.createFixedCourse(name: String, plan: FixedCourse): Long {
    plan.validate()
    val clean = name.trim()
    require(clean.isNotEmpty() && clean.length <= 200) { "Choose a course name" }
    val db = writableDatabase
    db.beginTransaction()
    try {
        val id = save(Tracker(
            id = 0L, name = clean,
            labels = ScaleSemantics.doneNotDoneLabels,
            palette = 0, hour = 8, minute = 0, reminder = false,
            scaleType = ScaleSemantics.DONE_NOT_DONE
        ))
        saveFixedCourse(id, plan)
        db.setTransactionSuccessful()
        return id
    } finally {
        db.endTransaction()
    }
}

fun Store.saveFixedCourse(id: Long, plan: FixedCourse) {
    plan.validate()
    groups().filter { id in it.trackerIds }.forEach { group ->
        require(uncoveredGroupCourseTimes(plan, group, id).isEmpty()) {
            "The group ${group.name} needs reminder slots at each course time before this course can be saved"
        }
    }
    require(trackers().any { it.id == id }) { "Unknown tracker" }
    val previous = fixedCourse(id)
    val records = courseRecords(id)
    require(dailySlotScores(id).isEmpty()) { "A tracker with daily history cannot be converted into a fixed course; create a new tracker" }
    if (previous != null && records.isNotEmpty()) {
        require(previous.copy(stoppedFrom = null, remindersEnabled = plan.remindersEnabled) ==
            plan.copy(stoppedFrom = null)) {
            "A course with recorded doses cannot change its dates or stages; stop it and create a new course instead"
        }
    }
    if (plan.stoppedFrom != null) {
        require(records.keys.none { !it.date.isBefore(plan.stoppedFrom) }) {
            "Cannot stop a course before an already recorded occurrence"
        }
    }
    val values = ContentValues().apply { put("tracker_id", id);put("plan", CourseCodec.encode(plan).toString()) }
    writableDatabase.insertWithOnConflict("fixed_courses", null, values, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
}

fun Store.recordCourseDose(id: Long, date: LocalDate, slot: Int, status: DoseStatus?) {
    val tracker = trackers().firstOrNull { it.id == id } ?: error("Unknown tracker")
    require(!tracker.paused) { "Resume this tracker to record an entry" }
    require(dateEntryAllowed(date, AppDay.now(), tracker.allowPastEntries, false)) {
        "Course entries are disabled for this date"
    }
    val plan = fixedCourse(id) ?: error("No fixed course")
    require(plan.eventsOn(date).any { it.slot == slot }) { "No dose scheduled at this position on $date" }
    val db = writableDatabase
    val owner = !db.inTransaction()
    if (owner) db.beginTransaction()
    try {
        if (status == null) {
            db.delete("course_records", "tracker_id=? AND day=? AND slot=?",
                arrayOf(id.toString(), date.toString(), slot.toString()))
        } else {
            val values = ContentValues().apply {
                put("tracker_id", id); put("day", date.toString()); put("slot", slot)
                put("status", status.name); put("recorded_at", Instant.now().toString())
            }
            db.insertWithOnConflict("course_records", null, values,
                android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
        }
        if (owner) db.setTransactionSuccessful()
    } finally { if (owner) db.endTransaction() }
}

internal fun Store.restoreCourse(id: Long, plan: FixedCourse, records: List<Pair<OccurrenceKey, DoseRecord>>) {
    saveFixedCourse(id, plan)
    records.forEach { (key, record) ->
        require(plan.eventsOn(key.date).any { it.slot == key.slot }) { "Invalid scheduled occurrence in backup" }
        val values = ContentValues().apply {
            put("tracker_id", id);put("day", key.date.toString());put("slot", key.slot)
            put("status", record.status.name);put("recorded_at", record.recordedAt)
        }
        writableDatabase.insertOrThrow("course_records", null, values)
    }
}

internal fun parseCourseBackup(tracker: JSONObject): Pair<FixedCourse, List<Pair<OccurrenceKey, DoseRecord>>>? {
    if (!tracker.has("course")) return null
    val plan = CourseCodec.decode(tracker.getJSONObject("course"))
    val array = tracker.getJSONArray("doseEntries")
    require(array.length() <= 20_000) { "Too many recorded occurrences" }
    val seen = mutableSetOf<OccurrenceKey>()
    val records = (0 until array.length()).map { i ->
        val o = array.getJSONObject(i)
        val key = OccurrenceKey(LocalDate.parse(o.getString("day")), o.getInt("slot"))
        require(seen.add(key)) { "Duplicate recorded dose" }
        require(plan.eventsOn(key.date).any { it.slot == key.slot }) { "Dose outside the course schedule" }
        val status = DoseStatus.valueOf(o.getString("status"))
        val recordedAt = o.getString("recordedAt")
        Instant.parse(recordedAt)
        key to DoseRecord(status, recordedAt)
    }
    return plan to records
}

fun Store.courseCsv(id: Long): String = trackerCsv(id)
