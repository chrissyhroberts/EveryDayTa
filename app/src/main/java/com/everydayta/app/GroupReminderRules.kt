package com.everydayta.app

import java.time.LocalDate

/**
 * Membership, not notification enablement, owns a tracker reminder.
 *
 * A group remains the owner while paused or with its reminder switched off: neither state
 * can silently restart the member's personal reminder. A tracker without any group is
 * eligible for its own configured reminder.
 */
fun coveredIndividualTrackerIds(groups: List<TrackerGroup>): Set<Long> =
    groups.flatMapTo(mutableSetOf()) { it.trackerIds }

/** Shared by alarm registration and alarm delivery to avoid divergent suppression rules. */
fun individualReminderAllowed(tracker: Tracker, coveredByGroup: Boolean): Boolean =
    tracker.reminder && !tracker.paused && !tracker.hasCourse && tracker.selectionMode == SelectionMode.ONE &&
        !tracker.hasMultipleDailyTimes() && !coveredByGroup

/**
 * Assign one stable owner per tracker, using group creation order (database ID).
 *
 * Crucially, paused/disabled groups still participate in ownership. If a member is in two
 * groups, pausing the first must NOT transfer its reminder to the second. Ownership changes
 * only when group membership is explicitly edited or a group is deleted.
 */
fun reminderOwnerGroupByTrackerId(groups: List<TrackerGroup>): Map<Long, Long> {
    val owners = mutableMapOf<Long, Long>()
    groups.sortedBy { it.id }.forEach { group ->
        group.trackerIds.forEach { trackerId -> owners.putIfAbsent(trackerId, group.id) }
    }
    return owners
}

/** For group UI: only scheduled, incomplete members count as due. */
fun missingGroupTrackerCount(group: TrackerGroup, scores: Map<Long, Int>): Int =
    group.trackerIds.count { scores[it] == null }

fun missingGroupTrackerCount(group: TrackerGroup, trackers: List<Tracker>,
                             day: LocalDate, scores: Map<Long, Int>): Int =
    trackers.count { it.id in group.trackerIds && dueAndMissing(it, day, scores) }

/** Stable ownership is decided independently of pause and notification enablement. */
fun reminderOwnerSlotByTrackerId(group: TrackerGroup): Map<Long, String> {
    val owners = mutableMapOf<Long, String>()
    group.effectiveReminderSlots().forEach { slot ->
        slot.trackerIds.filter { it in group.trackerIds }.forEach { id ->
            owners.putIfAbsent(id, slot.id)
        }
    }
    return owners
}

/** Due, incomplete trackers owned by exactly this group AND this reminder slot. */
fun groupNotificationTrackerIds(group: TrackerGroup, slot: GroupReminderSlot,
                                allGroups: List<TrackerGroup>, trackers: List<Tracker>,
                                day: LocalDate, scores: Map<Long, Int>): Set<Long> {
    if (group.paused || !slot.enabled || allGroups.none { it.id == group.id } ||
        group.effectiveReminderSlots().none { it.id == slot.id }) return emptySet()
    val owners = reminderOwnerGroupByTrackerId(allGroups)
    val slotOwners = reminderOwnerSlotByTrackerId(group)
    return trackers.asSequence()
        .filter { owners[it.id] == group.id && slotOwners[it.id] == slot.id }
        .filter { it.selectionMode == SelectionMode.ONE && dueAndMissing(it, day, scores) }
        .mapTo(mutableSetOf()) { it.id }
}

/** Backwards-compatible union helper for the group UI. */
fun groupNotificationTrackerIds(group: TrackerGroup, allGroups: List<TrackerGroup>,
                                trackers: List<Tracker>, day: LocalDate,
                                scores: Map<Long, Int>): Set<Long> =
    group.effectiveReminderSlots().flatMapTo(mutableSetOf()) { slot ->
        groupNotificationTrackerIds(group, slot, allGroups, trackers, day, scores)
    }

/** Stable ownership is independent of group pause/reminder flags. */
fun coveredIndividualMeasureIds(groups:List<TrackerGroup>):Set<Long> =
    groups.flatMapTo(mutableSetOf()){it.measureIds}

fun groupMeasureEntries(group:TrackerGroup,slot:GroupReminderSlot,groups:List<TrackerGroup>,
                        measures:List<MeasureTracker>,completed:Map<Long,Set<java.time.LocalTime>>,
                        day:LocalDate):List<MeasureOccurrence> {
    if(group.paused || !slot.enabled || group !in groups ||
        group.effectiveReminderSlots().none{it.id==slot.id})return emptyList()
    val owners=mutableMapOf<Long,Long>()
    groups.sortedBy{it.id}.forEach{g->g.measureIds.forEach{id->owners.putIfAbsent(id,g.id)}}
    val at=java.time.LocalTime.of(slot.hour,slot.minute)
    return measures.asSequence().filter { it.id in slot.measureIds && it.id in group.measureIds &&
        owners[it.id]==group.id }.flatMap { measure ->
        measure.occurrencesOn(day).asSequence().filter{it.time==at && it.time !in completed[measure.id].orEmpty()}
    }.toList()
}

/** Check-in sequence independent of ordinary tracker numeric IDs. */
fun Store.groupMeasurePending(groupId:Long,slotId:String?):List<Pair<MeasureTracker,MeasureOccurrence>> {
    val groups=groups()
    val group=groups.firstOrNull{it.id==groupId}?:return emptyList()
    val slot=group.effectiveReminderSlots().firstOrNull{it.id==slotId}?:return emptyList()
    val measures=measureTrackers()
    val today=LocalDate.now()
    val records=slot.measureIds.associateWith{measureCompleted(it,today)}
    val due=groupMeasureEntries(group,slot,groups,measures,records,today)
    return due.mapNotNull{occ->measures.firstOrNull{it.id==occ.measureId}?.let {it to occ} }
}
