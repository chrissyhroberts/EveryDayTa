package com.everydayta.app

import java.time.LocalDate
import java.time.LocalTime

/** A scheduled, incomplete course occurrence assigned to this group's reminder time. */
data class GroupCourseEntry(val tracker: Tracker, val occurrence: ScheduledOccurrence)

/**
 * A course can be assigned to several group reminder slots (AM and PM), unlike a
 * daily-score tracker. Each occurrence belongs to one time-matched slot. The first
 * matching slot retains ownership even if it is disabled, avoiding the hydra effect.
 * No notification is sent early or at a different time from the recorded schedule.
 */
fun groupCourseEntries(
    group: TrackerGroup,
    slot: GroupReminderSlot,
    groups: List<TrackerGroup>,
    trackers: List<Tracker>,
    plans: Map<Long, FixedCourse>,
    records: Map<Long, Map<OccurrenceKey, DoseRecord>>,
    day: LocalDate
): List<GroupCourseEntry> {
    if (group.paused || !slot.enabled || groups.none { it.id == group.id } ||
        group.effectiveReminderSlots().none { it.id == slot.id }) return emptyList()
    val owningGroup = reminderOwnerGroupByTrackerId(groups)
    val slotTime = LocalTime.of(slot.hour, slot.minute)
    return slot.trackerIds.distinct().flatMap { trackerId ->
        val tracker = trackers.firstOrNull { it.id == trackerId && !it.paused && it.hasCourse }
        val plan = plans[trackerId]
        if (tracker == null || plan?.remindersEnabled != true || owningGroup[trackerId] != group.id) {
            emptyList()
        } else {
            // Slot identity is stable across pause and enable/disable transitions.
            val owner = group.effectiveReminderSlots().firstOrNull { candidate ->
                trackerId in candidate.trackerIds &&
                    candidate.hour == slot.hour && candidate.minute == slot.minute
            }
            if (owner?.id != slot.id) emptyList()
            else plan.eventsOn(day)
                .filter { it.time == slotTime &&
                    records[trackerId]?.containsKey(OccurrenceKey(day, it.slot)) != true }
                .map { GroupCourseEntry(tracker, it) }
        }
    }
}

/** Every distinct stage time must have a matching group slot for this tracker. */
fun uncoveredGroupCourseTimes(
    plan: FixedCourse, group: TrackerGroup, trackerId: Long
): Set<LocalTime> {
    if (!plan.remindersEnabled) return emptySet()
    val available = group.effectiveReminderSlots()
        .filter { trackerId in it.trackerIds }
        .map { LocalTime.of(it.hour, it.minute) }.toSet()
    return plan.stages.flatMap { it.times }.toSet() - available
}
