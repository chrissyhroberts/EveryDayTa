package com.everydayta.app

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class GroupCourseReminderRulesTest {
    private val start = LocalDate.of(2026, 10, 1)
    private val plan = FixedCourse(start, listOf(
        CourseStage(15, "18 mg", listOf(LocalTime.of(8, 0))),
        CourseStage(18, "27 mg", listOf(LocalTime.of(8, 0), LocalTime.of(20, 0))),
        CourseStage(7, "18 mg", listOf(LocalTime.of(8, 0))),
        CourseStage(5, "Follow-up", listOf(LocalTime.of(8, 0), LocalTime.of(14, 0), LocalTime.of(20, 0)))
    ))
    private val tracker = Tracker(1, "Course", ScaleSemantics.doneNotDoneLabels, 0, 8, 0,
        false, hasCourse = true)
    private val am = GroupReminderSlot("am", "AM", 8, 0, true, listOf(1))
    private val mid = GroupReminderSlot("mid", "Midday", 14, 0, true, listOf(1))
    private val pm = GroupReminderSlot("pm", "PM", 20, 0, true, listOf(1))
    private val group = TrackerGroup(1, "Medication", 8, 0, false, listOf(1),
        reminderSlots = listOf(am, mid, pm), multipleReminders = true)

    private fun pending(slot: GroupReminderSlot, date: LocalDate,
                        records: Map<OccurrenceKey, DoseRecord> = emptyMap(),
                        groups: List<TrackerGroup> = listOf(group)) =
        groupCourseEntries(groups.first(), slot, groups, listOf(tracker),
            mapOf(tracker.id to plan), mapOf(tracker.id to records), date)

    @Test fun supportsFourStagesAndAutomaticTransition() {
        assertEquals(4, plan.stages.size)
        assertEquals(1, plan.eventsOn(start.plusDays(14)).size)
        assertEquals(2, plan.eventsOn(start.plusDays(15)).size)
        assertEquals(1, plan.eventsOn(start.plusDays(33)).size)
        assertEquals(3, plan.eventsOn(start.plusDays(40)).size)
        assertEquals(0, plan.eventsOn(start.plusDays(45)).size)
    }

    @Test fun courseReceivesSeparateAmAndPmGroupReminders() {
        val day = start.plusDays(16)
        assertEquals(listOf(0), pending(am, day).map { it.occurrence.slot })
        assertEquals(listOf(1), pending(pm, day).map { it.occurrence.slot })
        assertTrue(pending(mid, day).isEmpty())
        assertTrue(pending(pm, start).isEmpty())
    }

    @Test fun recordedAmDoesNotSuppressPmAndRecordedNotTakenCounts() {
        val day = start.plusDays(16)
        val record = DoseRecord(DoseStatus.NOT_TAKEN, "2026-10-17T08:00:00Z")
        assertTrue(pending(am, day, mapOf(OccurrenceKey(day,0) to record)).isEmpty())
        assertEquals(1, pending(pm, day, mapOf(OccurrenceKey(day,0) to record)).size)
    }

    @Test fun aPausedOrDisabledGroupCannotGenerateHydraAlerts() {
        val paused = group.copy(paused = true)
        val other = TrackerGroup(2, "Other", 8, 0, true, listOf(1))
        assertEquals(1L, reminderOwnerGroupByTrackerId(listOf(paused, other))[1L])
        assertTrue(groupCourseEntries(paused, am, listOf(paused, other), listOf(tracker),
            mapOf(1L to plan), emptyMap(), start).isEmpty())
        assertTrue(groupCourseEntries(other, other.effectiveReminderSlots().first(),
            listOf(paused, other), listOf(tracker), mapOf(1L to plan), emptyMap(), start).isEmpty())
        val disabled = group.copy(reminderSlots = listOf(am.copy(enabled = false), mid, pm))
        assertTrue(groupCourseEntries(disabled, disabled.reminderSlots.first(),
            listOf(disabled), listOf(tracker), mapOf(1L to plan), emptyMap(), start).isEmpty())
        assertTrue(individualReminderAllowed(tracker, true).not())
    }

    @Test fun duplicateReminderTimesNeverCauseDuplicateCourseEntries() {
        val duplicate = group.copy(reminderSlots = listOf(am, am.copy(id = "also-am")))
        val first = duplicate.reminderSlots[0]
        val second = duplicate.reminderSlots[1]
        val entries = groupCourseEntries(duplicate, first, listOf(duplicate), listOf(tracker),
            mapOf(1L to plan), emptyMap(), start)
        assertEquals(1,entries.size)
        assertTrue(groupCourseEntries(duplicate, second, listOf(duplicate), listOf(tracker),
            mapOf(1L to plan), emptyMap(), start).isEmpty())
    }

    @Test fun stageTimeCoverageMustIncludeAllStages() {
        assertEquals(emptySet<LocalTime>(), uncoveredGroupCourseTimes(plan, group, 1L))
        assertEquals(setOf(LocalTime.of(14,0), LocalTime.of(20,0)),
            uncoveredGroupCourseTimes(plan, group.copy(reminderSlots = listOf(am)), 1L))
        assertEquals(emptySet<LocalTime>(), uncoveredGroupCourseTimes(
            plan.copy(remindersEnabled = false), group.copy(reminderSlots = listOf(am)), 1L))
    }

    @Test fun pausedOrStoppedCourseNeverBecomesDue() {
        assertTrue(groupCourseEntries(group, am, listOf(group), listOf(tracker.copy(paused=true)),
            mapOf(1L to plan), emptyMap(), start).isEmpty())
        assertTrue(groupCourseEntries(group, am, listOf(group), listOf(tracker),
            mapOf(1L to plan.copy(stoppedFrom=start.plusDays(15))),
            emptyMap(), start.plusDays(15)).isEmpty())
    }
}
