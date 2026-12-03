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
class DailySlotStoreInstrumentedTest {
    private lateinit var context:Context
    private lateinit var store:Store
    @Before fun setup() {
        context=ApplicationProvider.getApplicationContext()
        context.deleteDatabase("daygrid.db")
        store=Store(context)
    }
    @After fun cleanup() {store.close();context.deleteDatabase("daygrid.db")}
    @Test fun convertingOneScoreDailyTrackerPreservesOldScoreAndAddsIndependentSlots() {
        val date=LocalDate.now()
        val id=store.save(Tracker(0,"Mood",ScaleSemantics.likertLabels,0,8,0,false))
        store.score(id,date,2)
        store.save(store.trackers().single().copy(dailyTimes=listOf(LocalTime.of(8,0),LocalTime.of(20,0))))
        store.recordDailySlot(id,date,1,5)
        assertEquals(2,store.entries(id)[date])
        assertEquals(2,store.dailySlotScores(id)[OccurrenceKey(date,0)])
        assertEquals(5,store.dailySlotScores(id)[OccurrenceKey(date,1)])
        store.recordDailySlot(id,date,1,null)
        assertEquals(2,store.dailySlotScores(id)[OccurrenceKey(date,0)])
        assertNull(store.dailySlotScores(id)[OccurrenceKey(date,1)])
    }
    @Test fun insertingEarlierTimeKeepsOriginalObservationAtItsClockTime() {
        val date=LocalDate.now()
        val id=store.save(Tracker(0,"Sleep quality",ScaleSemantics.likertLabels,0,20,0,false))
        store.score(id,date,4)
        val original=store.trackers().single()
        store.save(original.copy(hour=8,minute=0,
            dailyTimes=listOf(LocalTime.of(8,0),LocalTime.of(20,0))))
        assertNull(store.entries(id)[date])
        assertNull(store.dailySlotScores(id)[OccurrenceKey(date,0)])
        assertEquals(4,store.dailySlotScores(id)[OccurrenceKey(date,1)])
        store.recordDailySlot(id,date,0,2)
        assertEquals(2,store.dailySlotScores(id)[OccurrenceKey(date,0)])
        assertEquals(4,store.dailySlotScores(id)[OccurrenceKey(date,1)])
    }

    @Test fun addingMiddleTimeRemapsRecordedEveningEntry() {
        val date=LocalDate.now()
        val first=LocalTime.of(8,0)
        val last=LocalTime.of(20,0)
        val id=store.save(Tracker(0,"Activity",ScaleSemantics.doneNotDoneLabels,0,8,0,false,
            dailyTimes=listOf(first,last)))
        store.recordDailySlot(id,date,1,2)
        store.save(store.trackers().single().copy(
            dailyTimes=listOf(first,LocalTime.NOON,last)))
        assertNull(store.dailySlotScores(id)[OccurrenceKey(date,1)])
        assertEquals(2,store.dailySlotScores(id)[OccurrenceKey(date,2)])
    }

    @Test fun backupsRoundTripThreeIndependentScoresAndTimes() {
        val date=LocalDate.now()
        val times=listOf(LocalTime.of(8,0),LocalTime.NOON,LocalTime.of(20,0))
        val id=store.save(Tracker(0,"Pain",ScaleSemantics.zeroToTenLabels,0,8,0,false,
            scaleType=ScaleSemantics.ZERO_TO_TEN,dailyTimes=times))
        store.recordDailySlot(id,date,0,1)
        store.recordDailySlot(id,date,1,7)
        store.recordDailySlot(id,date,2,11)
        val backup=store.backup()
        assertTrue(backup.contains("everydayta-v12"))
        store.restore(backup)
        val restored=store.trackers().single()
        assertEquals(times,restored.recordingTimes())
        assertEquals(listOf(1,7,11),restored.recordingTimes().indices.map {
            store.dailySlotScores(restored.id)[OccurrenceKey(date,it)] })
    }
    @Test fun adHocEditChangesTodayButPreservesRecordedOldSchedulesAndTimes() {
        val oldDay=LocalDate.now().minusDays(7)
        val today=LocalDate.now()
        val ten=LocalTime.of(10,0)
        val noon=LocalTime.of(12,0)
        val eighteen=LocalTime.of(18,0)
        val nineteen=LocalTime.of(19,0)
        val id=store.save(Tracker(0,"Routine",ScaleSemantics.zeroToTenLabels,0,10,0,false,
            scaleType=ScaleSemantics.ZERO_TO_TEN,dailyTimes=listOf(ten,nineteen)))
        store.recordDailySlot(id,oldDay,1,8)
        store.recordDailySlot(id,today,1,5)
        val changed=store.trackers().single().copy(
            schedule=RecordingSchedule(kind=RecordingSchedule.Kind.NTH_WEEKDAY,ordinal=2,weekday=3),
            dailyTimes=listOf(ten,noon,eighteen))
        store.save(changed)
        val updated=store.trackers().single()
        assertEquals(listOf(ten,nineteen),updated.timesOn(oldDay))
        assertEquals(listOf(ten,noon,eighteen),updated.timesOn(today))
        assertEquals(RecordingSchedule.Kind.DAILY,updated.scheduleOn(oldDay).kind)
        assertEquals(RecordingSchedule.Kind.NTH_WEEKDAY,updated.scheduleOn(today).kind)
        store.recordDailySlot(id,today,1,10)
        assertEquals(8,store.dailySlotScores(id)[OccurrenceKey(oldDay,1)])
        assertTrue(store.timedObservations(id).any{it.date==today && it.time==nineteen && it.score==5})
        assertTrue(store.timedObservations(id).any{it.date==today && it.time==noon && it.score==10})
        val csv=store.trackerCsv(id)
        assertTrue(csv.contains("\"19:00\""))
        assertTrue(csv.contains("\"12:00\""))
        val json=store.backup()
        store.restore(json)
        val restored=store.trackers().single()
        assertEquals(listOf(ten,nineteen),restored.timesOn(oldDay))
        assertEquals(listOf(ten,noon,eighteen),restored.timesOn(today))
        assertEquals(3,store.timedObservations(restored.id).size)
    }
    @Test fun editingScheduleTwiceInOneDayKeepsClockTimeObservations() {
        val today=LocalDate.now()
        val id=store.save(Tracker(0,"Energy",ScaleSemantics.likertLabels,0,8,0,false,
            dailyTimes=listOf(LocalTime.of(8,0),LocalTime.of(20,0))))
        store.recordDailySlot(id,today,1,5)
        val current=store.trackers().single()
        store.save(current.copy(hour=9,minute=0,dailyTimes=listOf(LocalTime.of(9,0))))
        store.save(store.trackers().single().copy(hour=10,minute=0,
            dailyTimes=listOf(LocalTime.of(10,0),LocalTime.of(12,0),LocalTime.of(18,0))))
        assertEquals(2,store.trackers().single().scheduleHistory.size)
        val original=store.timedObservations(id).single()
        assertEquals(LocalTime.of(20,0),original.time)
        assertEquals(5,original.score)
        store.recordDailySlot(id,today,2,3)
        assertEquals(2,store.timedObservations(id).size)
    }
}
