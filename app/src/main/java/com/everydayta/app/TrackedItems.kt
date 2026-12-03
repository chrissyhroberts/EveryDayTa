package com.everydayta.app

import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** A named entity within a tracker (for example Jeff, Woofy or Muriel). */
data class TrackedItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val effectiveFrom: LocalDate = LocalDate.now(),
    val retiredOn: LocalDate? = null,
    val schedule: RecordingSchedule = RecordingSchedule.DAILY,
    val times: List<LocalTime> = listOf(LocalTime.of(20, 0)),
    val reminder: Boolean = false
) {
    fun activeOn(date: LocalDate): Boolean = date >= effectiveFrom && (retiredOn == null || date < retiredOn)
    fun dueOn(date: LocalDate): Boolean = activeOn(date) && schedule.dueOn(date)
}

object TrackedItemRules {
    fun validate(items: List<TrackedItem>) {
        require(items.size in 1..100) { "Add between 1 and 100 tracked items" }
        val ids = mutableSetOf<String>()
        val names = mutableSetOf<String>()
        items.forEach { item ->
            require(UUID.fromString(item.id).toString() == item.id && ids.add(item.id)) { "Tracked item IDs must be unique UUIDs" }
            require(item.name.isNotBlank() && item.name.length <= 120) { "Tracked item names are required" }
            require(names.add(item.name.trim().lowercase())) { "Tracked item names must be distinct" }
            item.schedule.validate()
            require(item.times.size in 1..4 && item.times == item.times.distinct().sorted()) { "Use 1–4 distinct item times" }
            require(item.retiredOn == null || item.retiredOn >= item.effectiveFrom) { "Retirement cannot precede the start date" }
        }
    }
}
