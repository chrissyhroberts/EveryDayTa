package com.everydayta.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalTime

@RunWith(AndroidJUnit4::class)
class CourseInstrumentedTest {
    private lateinit var context: Context
    private lateinit var store: Store
    @Before fun setup() {
        context=ApplicationProvider.getApplicationContext()
        context.deleteDatabase("daygrid.db")
        store=Store(context)
    }
    @After fun teardown() {store.close();context.deleteDatabase("daygrid.db")}

    private fun example()=FixedCourse(LocalDate.of(2026,9,1),listOf(
        CourseStage(15,"18 mg",listOf(LocalTime.of(8,0))),
        CourseStage(18,"27 mg",listOf(LocalTime.of(8,0),LocalTime.of(20,0)))
    ))
    @Test fun stagesAndMultipleDosesHaveIndependentRecords() {
        val id=store.save(Tracker(0,"Example medicine",ScaleSemantics.doneNotDoneLabels,0,8,0,false))
        store.saveFixedCourse(id,example())
        val day1=LocalDate.of(2026,9,1)
        val day16=day1.plusDays(15)
        assertEquals(listOf("18 mg"),store.fixedCourse(id)!!.eventsOn(day1).map{it.doseLabel})
        assertEquals(listOf("27 mg","27 mg"),store.fixedCourse(id)!!.eventsOn(day16).map{it.doseLabel})
        store.recordCourseDose(id,day1,0,DoseStatus.TAKEN)
        store.recordCourseDose(id,day16,0,DoseStatus.NOT_TAKEN)
        store.recordCourseDose(id,day16,1,DoseStatus.TAKEN)
        assertEquals(3,store.courseRecords(id).size)
        assertEquals(DoseStatus.NOT_TAKEN,store.courseRecords(id)[OccurrenceKey(day16,0)]!!.status)
        assertEquals(DoseStatus.TAKEN,store.courseRecords(id)[OccurrenceKey(day16,1)]!!.status)
        assertTrue(store.entries(id).isEmpty())
        try{store.recordCourseDose(id,day1,1,DoseStatus.TAKEN);fail("No evening stage-one occurrence")}
        catch(_:IllegalArgumentException){}
    }

    @Test fun backupRestorePreservesPhaseSchedulesAndDoseOutcomes() {
        val id=store.save(Tracker(0,"Example medicine",ScaleSemantics.doneNotDoneLabels,0,8,0,false))
        store.saveFixedCourse(id,example())
        val day=LocalDate.of(2026,9,17)
        store.recordCourseDose(id,day,0,DoseStatus.SKIPPED)
        store.recordCourseDose(id,day,1,DoseStatus.TAKEN)
        val uuid=store.trackers().first().uuid
        val json=store.backup()
        assertTrue(json.contains("everydayta-v9"))
        store.validateBackup(json)
        store.restore(json)
        val restored=store.trackers().single()
        assertEquals(uuid,restored.uuid)
        assertTrue(restored.hasCourse)
        assertEquals(example(),store.fixedCourse(restored.id))
        assertEquals(DoseStatus.SKIPPED,store.courseRecords(restored.id)[OccurrenceKey(day,0)]!!.status)
        assertEquals(DoseStatus.TAKEN,store.courseRecords(restored.id)[OccurrenceKey(day,1)]!!.status)
    }

    @Test fun unsafeScheduleEditAndMalformedBackupDoNotDestroyHistory() {
        val id=store.save(Tracker(0,"Example medicine",ScaleSemantics.doneNotDoneLabels,0,8,0,false))
        store.saveFixedCourse(id,example())
        val day=LocalDate.of(2026,9,17)
        store.recordCourseDose(id,day,0,DoseStatus.TAKEN)
        try {store.saveFixedCourse(id,example().copy(stages=listOf(CourseStage(33,"Changed",listOf(LocalTime.of(8,0))))));fail()}
        catch(_:IllegalArgumentException){}
        try {store.saveFixedCourse(id,example().copy(stoppedFrom=day));fail()}
        catch(_:IllegalArgumentException){}
        val json=org.json.JSONObject(store.backup())
        json.getJSONArray("trackers").getJSONObject(0).getJSONArray("doseEntries").getJSONObject(0).put("slot",3)
        try {store.restore(json.toString());fail()}
        catch(_:Exception){}
        assertEquals(DoseStatus.TAKEN,store.courseRecords(id)[OccurrenceKey(day,0)]!!.status)
    }
    @Test fun dailyTrackersRemainCompatible() {
        val old=store.save(Tracker(0,"Mood",ScaleSemantics.likertLabels,0,20,0,false))
        val date=LocalDate.of(2026,9,1)
        store.score(old,date,3)
        val plan=example()
        val second=store.save(Tracker(0,"Example medicine",ScaleSemantics.doneNotDoneLabels,0,8,0,false))
        store.saveFixedCourse(second,plan)
        assertEquals(3,store.entries(old)[date])
        assertFalse(store.trackers().first {it.id==old}.hasCourse)
        assertTrue(store.trackers().first {it.id==second}.hasCourse)
        assertFalse(dueAndMissing(store.trackers().first {it.id==second},date, emptyMap()))
    }
    @Test fun directCourseCreationStoresOneTrackerAndMultipleStages() {
        val plan = example()
        val id = store.createFixedCourse("  Example medicine  ", plan)
        val newTracker = store.trackers().single()
        assertEquals(id, newTracker.id)
        assertEquals("Example medicine", newTracker.name)
        assertTrue(newTracker.hasCourse)
        assertFalse(newTracker.reminder) // Course times own reminders, not the daily tracker.
        assertEquals(ScaleSemantics.DONE_NOT_DONE, newTracker.scaleType)
        assertEquals(plan, store.fixedCourse(id))
        assertTrue(store.entries(id).isEmpty())
        assertEquals(1, store.fixedCourse(id)!!.eventsOn(plan.start).size)
        assertEquals(2, store.fixedCourse(id)!!.eventsOn(plan.start.plusDays(15)).size)
    }

    @Test fun directCourseCreationRejectsDuplicateNameWithoutOrphan() {
        store.createFixedCourse("Example medicine", example())
        val before = store.trackers().single().id
        try {
            store.createFixedCourse(" example MEDICINE ", example())
            fail("Expected duplicate-name rejection")
        } catch (_: IllegalArgumentException) { }
        assertEquals(listOf(before), store.trackers().map { it.id })
        assertEquals(example(), store.fixedCourse(before))
    }

    @Test fun invalidDirectCourseCreationDoesNotInsertTracker() {
        val invalid = example().copy(stages = listOf(
            CourseStage(8, "18 mg", listOf(LocalTime.of(20,0), LocalTime.of(8,0)))))
        try {
            store.createFixedCourse("Invalid course", invalid)
            fail("Expected invalid times to be rejected")
        } catch (_: IllegalArgumentException) { }
        assertTrue(store.trackers().isEmpty())
    }

}
