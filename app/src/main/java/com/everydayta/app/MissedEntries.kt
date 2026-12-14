package com.everydayta.app

import android.content.ContentValues
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

data class MissedOccurrence(
    val recordUuid: String,
    val trackerUuid: String,
    val day: LocalDate,
    val scheduledTime: LocalTime,
    val createdAt: Instant,
    val resolvedAt: Instant?
)

/** Durable local marker for a scheduled score that crossed the 03:00 boundary empty. */
class MissedOccurrenceRepository(private val store: Store) {
    fun mark(recordUuid: String, trackerUuid: String, day: LocalDate, time: LocalTime,
             now: Instant = Instant.now()): Boolean {
        return store.writableDatabase.insertWithOnConflict(
            "sync_missed_occurrences", null, ContentValues().apply {
                put("record_uuid", recordUuid)
                put("tracker_uuid", trackerUuid)
                put("day", day.toString())
                put("scheduled_time", time.toString())
                put("created_at", now.toString())
            }, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE
        ) != -1L
    }

    fun isUnresolved(recordUuid: String): Boolean = store.readableDatabase.rawQuery(
        "SELECT 1 FROM sync_missed_occurrences WHERE record_uuid=? AND resolved_at IS NULL",
        arrayOf(recordUuid)
    ).use { it.moveToFirst() }

    fun resolve(recordUuid: String, now: Instant = Instant.now()): Boolean =
        store.writableDatabase.update(
            "sync_missed_occurrences",
            ContentValues().apply { put("resolved_at", now.toString()) },
            "record_uuid=? AND resolved_at IS NULL",
            arrayOf(recordUuid)
        ) == 1

    fun unresolvedBetween(from: LocalDate, to: LocalDate): List<MissedOccurrence> {
        require(!to.isBefore(from)) { "Missed-entry range is invalid" }
        val result = mutableListOf<MissedOccurrence>()
        store.readableDatabase.rawQuery(
            "SELECT record_uuid,tracker_uuid,day,scheduled_time,created_at,resolved_at " +
                "FROM sync_missed_occurrences WHERE resolved_at IS NULL AND day>=? AND day<=? ORDER BY day,scheduled_time,tracker_uuid",
            arrayOf(from.toString(), to.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += MissedOccurrence(
                    cursor.getString(0), cursor.getString(1), LocalDate.parse(cursor.getString(2)),
                    LocalTime.parse(cursor.getString(3)), Instant.parse(cursor.getString(4)), null
                )
            }
        }
        return result
    }
}

object MissedEntryManager {
    fun eligible(tracker: Tracker): Boolean =
        tracker.missedReminders && !tracker.paused && !tracker.hasCourse &&
            tracker.selectionMode == SelectionMode.ONE

    /** Mark empty scheduled single-score occurrences; the sync coordinator
     * dispatches one durable miss for every configured time point. */
    fun markForDay(store: Store, day: LocalDate, now: Instant = Instant.now()): Int {
        val repository = MissedOccurrenceRepository(store)
        var marked = 0
        store.trackers().filter { eligible(it) && it.dueOn(day) }.forEach { tracker ->
            tracker.timesOn(day).forEach { time ->
                val recorded = store.timedObservations(tracker.id).any { it.date == day && it.time == time }
                if (!recorded) {
                    val recordUuid = SyncRecordKeys.trackerOccurrence(tracker.uuid, day, time)
                    if (repository.mark(recordUuid, tracker.uuid, day, time, now)) marked++
                }
            }
        }
        return marked
    }
}
