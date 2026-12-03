package com.everydayta.app

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class DailySlotRulesTest {
    private val am = LocalTime.of(8,0)
    private val noon = LocalTime.of(12,0)
    private val pm = LocalTime.of(20,0)

    @Test fun ordinaryTrackersDefaultToOneExistingTime() {
        assertEquals(listOf(pm), DailySlotRules.times(emptyList(),20,0))
    }

    @Test fun acceptsOneToFourChronologicallyOrderedUniqueTimes() {
        for(n in 1..4) DailySlotRules.validate(listOf(am,noon,LocalTime.of(16,0),pm).take(n))
        assertThrows(IllegalArgumentException::class.java) { DailySlotRules.validate(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { DailySlotRules.validate(listOf(am,am)) }
        assertThrows(IllegalArgumentException::class.java) { DailySlotRules.validate(listOf(pm,am)) }
        assertThrows(IllegalArgumentException::class.java) {
            DailySlotRules.validate(listOf(am,LocalTime.of(10,0),noon,LocalTime.of(15,0),pm))
        }
    }

    @Test fun allDailyScoresBelongToTheirOwnSlot() {
        val day=LocalDate.of(2026,10,25)
        val scoreBySlot=mapOf(OccurrenceKey(day,0) to 2,OccurrenceKey(day,2) to 5)
        assertEquals(listOf(2,null,5,null),DailySlotRules.scoresForDay(day,
            listOf(am,noon,LocalTime.of(16,0),pm),scoreBySlot))
    }

    @Test fun existingRecordedTimeCannotBeMovedOrRemoved() {
        assertTrue(DailySlotRules.preservesRecordedSlots(listOf(am),listOf(am,pm),setOf(0)))
        assertFalse(DailySlotRules.preservesRecordedSlots(listOf(am),listOf(noon,pm),setOf(0)))
        assertFalse(DailySlotRules.preservesRecordedSlots(listOf(am,pm),listOf(am),setOf(1)))
    }

    @Test fun insertingEarlierOrMiddleTimeMapsRecordedSlotByClockTime() {
        assertEquals(mapOf(0 to 1),DailySlotRules.remapRecordedSlots(
            listOf(pm),listOf(am,pm),setOf(0)))
        assertEquals(mapOf(1 to 2),DailySlotRules.remapRecordedSlots(
            listOf(am,pm),listOf(am,noon,pm),setOf(1)))
        assertNull(DailySlotRules.remapRecordedSlots(listOf(am,pm),listOf(am,noon),setOf(1)))
    }

    @Test fun twoAndThreeAndFourDailyTimesMatchCourseHeatmapShapes() {
        assertEquals(CourseCellRules.Shape.WHOLE,CourseCellRules.shape(1))
        assertEquals(CourseCellRules.Shape.TWO_TRIANGLES,CourseCellRules.shape(2))
        assertEquals(CourseCellRules.Shape.FOUR_QUADRANTS,CourseCellRules.shape(3))
        assertEquals(CourseCellRules.Shape.FOUR_QUADRANTS,CourseCellRules.shape(4))
        assertNull(CourseCellRules.slotAt(3,.75f,.75f))
    }

    @Test fun groupedMorningAndEveningHaveIndependentOwnership() {
        val tracker=Tracker(1,"Energy",ScaleSemantics.likertLabels,0,8,0,true,
            dailyTimes=listOf(am,pm))
        val first=GroupReminderSlot("morning","Morning",8,0,true,listOf(1))
        val second=GroupReminderSlot("evening","Evening",20,0,true,listOf(1))
        val group=TrackerGroup(1,"Daily health",8,0,true,listOf(1),
            reminderSlots=listOf(first,second),multipleReminders=true)
        val day=LocalDate.of(2026,10,25)
        assertEquals(listOf(0),groupDailySlotEntries(group,first,listOf(group),listOf(tracker),emptyMap(),day).map{it.slot})
        assertEquals(listOf(1),groupDailySlotEntries(group,second,listOf(group),listOf(tracker),emptyMap(),day).map{it.slot})
        assertEquals(listOf(1),groupDailySlotEntries(group,second,listOf(group),listOf(tracker),
            mapOf(1L to mapOf(OccurrenceKey(day,0) to 1)),day).map{it.slot})
        assertTrue(groupDailySlotEntries(group,first,listOf(group),listOf(tracker),
            mapOf(1L to mapOf(OccurrenceKey(day,0) to 1)),day).isEmpty())
        assertEquals(emptySet<LocalTime>(),uncoveredGroupDailyTimes(tracker,group))
    }

    @Test fun pausedOrDisabledGroupNeverTransfersIndividualOwnership() {
        val tracker=Tracker(1,"Mood",ScaleSemantics.likertLabels,0,8,0,true,
            dailyTimes=listOf(am,pm))
        val morning=GroupReminderSlot("am","AM",8,0,false,listOf(1))
        val group=TrackerGroup(1,"Daily",8,0,true,listOf(1),paused=true,
            reminderSlots=listOf(morning),multipleReminders=true)
        assertTrue(groupDailySlotEntries(group,morning,listOf(group),listOf(tracker),emptyMap(),LocalDate.now()).isEmpty())
        assertFalse(individualReminderAllowed(tracker, true))
        assertEquals(setOf(pm),uncoveredGroupDailyTimes(tracker,group))
    }
}
