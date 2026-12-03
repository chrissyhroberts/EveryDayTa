package com.everydayta.app

import android.content.ContentValues
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

data class ItemOccurrence(val trackerId: Long, val itemId: String, val date: LocalDate, val time: LocalTime)

fun MeasureTracker.itemOccurrencesOn(date: LocalDate): List<ItemOccurrence> = items.flatMap { item ->
    if (item.dueOn(date)) item.times.map { ItemOccurrence(id, item.id, date, it) } else emptyList()
}

fun Store.itemCompleted(trackerId: Long, itemId: String, date: LocalDate): Set<LocalTime> = buildSet {
    readableDatabase.rawQuery("SELECT time FROM measure_item_checkins WHERE tracker_id=? AND item_id=? AND day=?",
        arrayOf(trackerId.toString(), itemId, date.toString())).use { c -> while (c.moveToNext()) add(LocalTime.parse(c.getString(0))) }
}

fun Store.pendingItemOccurrences(tracker: MeasureTracker, date: LocalDate): List<ItemOccurrence> =
    tracker.itemOccurrencesOn(date).filter { it.time !in itemCompleted(it.trackerId, it.itemId, date) }

fun Store.completeItemOccurrence(occurrence: ItemOccurrence, eventId: String? = null) {
    val tracker=measureTrackers().firstOrNull { it.id == occurrence.trackerId } ?: error("Measurement no longer exists")
    val item=tracker.items.firstOrNull { it.id == occurrence.itemId } ?: error("Tracked item no longer exists")
    require(item.dueOn(occurrence.date) && occurrence.time in item.times) { "This item schedule has changed" }
    if (eventId != null) require(measureEvents(occurrence.trackerId).any { it.id == eventId }) { "Observation does not exist" }
    writableDatabase.insertOrThrow("measure_item_checkins", null, ContentValues().apply {
        put("tracker_id", occurrence.trackerId); put("item_id", occurrence.itemId); put("day", occurrence.date.toString())
        put("time", occurrence.time.toString()); put("recorded_at", Instant.now().toString())
        if (eventId == null) putNull("event_id") else put("event_id", eventId)
    })
}
