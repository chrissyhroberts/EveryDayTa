package com.everydayta.app

import java.time.LocalDate
import java.time.LocalTime

/** An independently scored, recurring daily entry owned by a group reminder time. */
data class GroupDailySlotEntry(val tracker: Tracker, val slot: Int)

fun groupDailySlotEntries(
    group: TrackerGroup, reminder: GroupReminderSlot, groups: List<TrackerGroup>,
    trackers: List<Tracker>, records: Map<Long,Map<OccurrenceKey,Int>>,
    day: LocalDate
): List<GroupDailySlotEntry> {
    if (group.paused || !reminder.enabled || groups.none { it.id == group.id } ||
        group.effectiveReminderSlots().none { it.id == reminder.id }) return emptyList()
    val ownerGroup=reminderOwnerGroupByTrackerId(groups)
    val current=LocalTime.of(reminder.hour,reminder.minute)
    return reminder.trackerIds.distinct().flatMap { id ->
        val t=trackers.firstOrNull { it.id==id && it.selectionMode == SelectionMode.ONE && it.hasMultipleDailyTimes() &&
            !it.paused && it.schedule.dueOn(day) && ownerGroup[id]==group.id }
        if (t == null) emptyList() else {
            val owningReminder=group.effectiveReminderSlots().firstOrNull { slot ->
                id in slot.trackerIds && slot.hour==reminder.hour && slot.minute==reminder.minute
            }
            if (owningReminder?.id != reminder.id) emptyList() else
                t.recordingTimes().indices.filter { t.recordingTimes()[it]==current &&
                    records[id]?.containsKey(OccurrenceKey(day,it))!=true }
                    .map { GroupDailySlotEntry(t,it) }
        }
    }
}

/** The group owns this tracker while disabled/paused too, so uncovered times must
 * be configured explicitly instead of generating hidden individual reminders. */
fun uncoveredGroupDailyTimes(t:Tracker,group:TrackerGroup):Set<LocalTime> {
    if(!t.hasMultipleDailyTimes()) return emptySet()
    val selected=group.effectiveReminderSlots().filter { t.id in it.trackerIds }
        .map { LocalTime.of(it.hour,it.minute) }.toSet()
    return t.recordingTimes().toSet()-selected
}
