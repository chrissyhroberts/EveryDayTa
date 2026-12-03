package com.everydayta.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** Real SQLite regression. Every created row is cleaned up; no wholesale restore. */
@RunWith(AndroidJUnit4::class)
class MeasurementScheduleInstrumentedTest {
    private val context:Context get()=ApplicationProvider.getApplicationContext()
    @Test fun twoDailyTimesRemainIndependentAndExportAsTidyObservations() {
        Store(context).use {db->
            val times=listOf(LocalTime.of(8,0),LocalTime.of(20,0))
            val def=MeasureTracker(name="MeasureScheduleTest_"+UUID.randomUUID(),
                variables=listOf(MeasureVariable(label="Value",lower=-20.0,upper=80.0)),
                scheduled=true,schedule=RecordingSchedule.DAILY,dailyTimes=times,reminder=false)
            val id=db.saveMeasureTracker(def)
            try {
                val today=LocalDate.now()
                assertEquals(2,db.pendingMeasureOccurrences(db.measureTrackers().first{it.id==id},today).size)
                val event=MeasureEvent(trackerId=id,observedAt=Instant.now().toString(),
                    values=mapOf(def.variables[0].id to -12.5))
                db.recordMeasurement(event)
                db.completeMeasurementOccurrence(MeasureOccurrence(id,today,times[0]),event.id)
                assertEquals(setOf(times[0]),db.measureCompleted(id,today))
                assertEquals(listOf(times[1]),db.pendingMeasureOccurrences(db.measureTrackers().first{it.id==id},today).map{it.time})
                val changed=db.measureTrackers().first{it.id==id}.copy(
                    schedule=RecordingSchedule(kind=RecordingSchedule.Kind.NTH_WEEKDAY,ordinal=2,weekday=3),
                    dailyTimes=listOf(LocalTime.of(10,0)))
                db.saveMeasureTracker(changed)
                assertEquals(-12.5,db.measureEvents(id).single().values[def.variables[0].id]!!,0.0)
                assertTrue(db.measureScheduleHistory(id).length()>=1)
                val serialized=db.measurementBackup()
                assertTrue(parseMeasurementBackup(serialized).any{it.definition.uuid==def.uuid && it.events.size==1})
            } finally {db.deleteMeasurementTracker(id)}
        }
    }

    @Test fun measurementsCanBeMembersOfReminderGroupsWithoutOrdinaryTrackers() {
        Store(context).use {db->
            val time=LocalTime.of(9,30)
            val def=MeasureTracker(name="MeasureGroupTest_"+UUID.randomUUID(),
                variables=listOf(MeasureVariable(label="Value")),scheduled=true,
                dailyTimes=listOf(time))
            val id=db.saveMeasureTracker(def)
            var groupId=0L
            try {
                groupId=db.saveGroup(TrackerGroup(0,"Vitals test",time.hour,time.minute,true,
                    emptyList(),measureIds=listOf(id)))
                val g=db.groups().single{it.id==groupId}
                assertEquals(listOf(id),g.measureIds)
                assertEquals(listOf(id),g.effectiveReminderSlots().single().measureIds)
                val due=db.groupMeasurePending(groupId,"legacy")
                assertEquals(1,due.size)
                assertEquals(id,due.single().first.id)
                db.saveGroup(g.copy(paused=true),allowIncompleteCourseSchedule=true)
                assertTrue(db.groupMeasurePending(groupId,"legacy").isEmpty())
            } finally {
                if(groupId>0)db.deleteGroup(groupId)
                db.deleteMeasurementTracker(id)
            }
        }
    }
}
