package com.everydayta.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.LocalTime
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GroupCourseInstrumentedTest {
    private lateinit var context: Context
    private lateinit var db: Store
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("daygrid.db")
        db = Store(context)
    }
    @After fun close() { db.close(); context.deleteDatabase("daygrid.db") }

    private fun plan(start: LocalDate) = FixedCourse(start, listOf(
        CourseStage(15, "18 mg", listOf(LocalTime.of(8,0))),
        CourseStage(18, "27 mg", listOf(LocalTime.of(8,0), LocalTime.of(20,0))),
        CourseStage(5, "Follow-up", listOf(LocalTime.of(8,0), LocalTime.of(20,0)))
    ))

    @Test fun groupAmAndPmCheckinsSaveIndependentCourseOccurrences() {
        val today = LocalDate.now()
        val courseId = db.save(Tracker(0,"Course",ScaleSemantics.doneNotDoneLabels,0,8,0,false))
        val moodId = db.save(Tracker(0,"Mood",ScaleSemantics.likertLabels,0,8,0,false))
        db.saveFixedCourse(courseId,plan(today.minusDays(15)))
        val id = db.saveGroup(TrackerGroup(0,"Medication",8,0,false,listOf(courseId,moodId),
            reminderSlots=listOf(
                GroupReminderSlot("am","AM",8,0,true,listOf(courseId,moodId)),
                GroupReminderSlot("pm","PM",20,0,true,listOf(courseId))
            ),multipleReminders=true))
        val am = QuickCheckIn.current(db,id,"am",-1,today.toString())!!
        assertEquals(2,am.items.size)
        assertNotNull(am.items[0].occurrence)
        assertNull(am.items[1].occurrence)
        assertEquals("27 mg",am.items[0].occurrence!!.doseLabel)
        db.recordCourseDose(courseId,today,0,DoseStatus.NOT_TAKEN)
        assertEquals(1,QuickCheckIn.current(db,id,"am",-1,today.toString())!!.items.size)
        db.score(moodId,today,3)
        assertTrue(QuickCheckIn.current(db,id,"am",-1,today.toString())!!.items.isEmpty())
        assertEquals(1,QuickCheckIn.current(db,id,"pm",-1,today.toString())!!.items.size)
        db.recordCourseDose(courseId,today,1,DoseStatus.TAKEN)
        assertTrue(QuickCheckIn.current(db,id,"pm",-1,today.toString())!!.items.isEmpty())
        assertEquals(DoseStatus.NOT_TAKEN,db.courseRecords(courseId)[OccurrenceKey(today,0)]?.status)
        assertEquals(DoseStatus.TAKEN,db.courseRecords(courseId)[OccurrenceKey(today,1)]?.status)
    }

    @Test fun groupCourseCoveragePreventsSilentlyLosingEveningReminders() {
        val id = db.save(Tracker(0,"Course",ScaleSemantics.doneNotDoneLabels,0,8,0,false))
        db.saveFixedCourse(id,plan(LocalDate.now().minusDays(15)))
        try {
            db.saveGroup(TrackerGroup(0,"Medication",8,0,true,listOf(id)))
            fail("Single 08:00 group reminder does not cover 20:00 course entry")
        } catch (_: IllegalArgumentException) { }
        assertTrue(db.groups().isEmpty())
        // Old beta backups could contain a grouped course without dose-aligned slots.
        // Retain that configuration when importing rather than rejecting the whole backup.
        val legacyGroupId = db.saveGroup(TrackerGroup(0,"Old group",8,0,true,listOf(id)),
            allowIncompleteCourseSchedule = true)
        val backup = db.backup()
        db.validateBackup(backup)
        db.restore(backup)
        assertEquals(1,db.groups().size)
        assertEquals("Old group",db.groups().single().name)
        assertEquals(1,db.groups().single().trackerIds.size)
    }
    @Test fun backupRestorePreservesCourseMemberInTwoReminderSlots() {
        val today = LocalDate.now()
        val id = db.save(Tracker(0,"Course",ScaleSemantics.doneNotDoneLabels,0,8,0,false))
        db.saveFixedCourse(id,plan(today.minusDays(15)))
        db.saveGroup(TrackerGroup(0,"Medication",8,0,false,listOf(id),
            reminderSlots=listOf(
                GroupReminderSlot("am","AM",8,0,true,listOf(id)),
                GroupReminderSlot("pm","PM",20,0,true,listOf(id))
            ),multipleReminders=true))
        val json = db.backup()
        db.validateBackup(json)
        db.restore(json)
        val restored = db.trackers().single()
        val group = db.groups().single()
        assertEquals(restored.id,group.reminderSlots[0].trackerIds.single())
        assertEquals(restored.id,group.reminderSlots[1].trackerIds.single())
        assertEquals(2,db.fixedCourse(restored.id)!!.eventsOn(today).size)
    }

}
