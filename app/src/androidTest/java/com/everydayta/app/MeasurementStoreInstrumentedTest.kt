package com.everydayta.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class MeasurementStoreInstrumentedTest {
    private lateinit var context:Context
    private lateinit var store:Store
    @Before fun setup() {
        context=ApplicationProvider.getApplicationContext()
        context.deleteDatabase("daygrid.db")
        store=Store(context)
    }
    @After fun clean(){store.close();context.deleteDatabase("daygrid.db")}

    @Test fun pairedMeasurementsAreTidyAndPreserveNegativeValues() {
        val a=MeasureVariable(label="Temperature",unit="°C",lower=-40.0,step=.1)
        val b=MeasureVariable(label="Humidity",unit="%",lower=0.0,upper=100.0,rightAxis=true)
        val id=store.saveMeasureTracker(MeasureTracker(name="Environment",variables=listOf(a,b)))
        store.recordMeasurement(MeasureEvent(trackerId=id,observedAt="2026-10-25T08:30:00Z",
            values=mapOf(a.id to -2.4,b.id to 70.0)))
        val events=store.measureEvents(id)
        assertEquals(1,events.size)
        assertEquals(2,events.single().values.size)
        val csv=store.measurementCsv()
        assertEquals(3,csv.trim().lines().size) // header + exactly two variable rows
        assertTrue(csv.contains("-2.4"))
        assertTrue(csv.contains("70.0"))
    }

    @Test fun measuredDataSurvivesJsonAndExistingTrackers() {
        val dailyId=store.save(Tracker(0,"Mood",ScaleSemantics.likertLabels,0,9,0,false))
        store.score(dailyId,java.time.LocalDate.now(),4)
        val v=MeasureVariable(label="Weight",unit="kg",step=.1)
        val measureId=store.saveMeasureTracker(MeasureTracker(name="Weight",variables=listOf(v)))
        store.recordMeasurement(MeasureEvent(trackerId=measureId,observedAt="2026-10-25T08:00:00Z",
            values=mapOf(v.id to 71.2)))
        val backup=store.backup()
        assertTrue(backup.contains("everydayta-v12"))
        store.restore(backup)
        assertEquals(4,store.entries(store.trackers().single().id)[java.time.LocalDate.now()])
        val restored=store.measureTrackers().single()
        assertEquals("Weight",restored.name)
        assertEquals(71.2,store.measureEvents(restored.id).single().values[v.id]!!,0.0)
    }

    @Test fun resetCounterEmitsZeroAndDoesNotEraseHistory() {
        val v=MeasureVariable(label="A",kind=MeasureKind.INTEGER)
        val id=store.saveMeasureTracker(MeasureTracker(name="Counts",mode=MeasureMode.COUNTER_CUMULATIVE,
            variables=listOf(v)))
        store.recordMeasurement(MeasureEvent(trackerId=id,observedAt="2026-10-25T08:00:00Z",
            kind="DELTA",values=mapOf(v.id to 3.0)))
        store.recordMeasurement(MeasureEvent(trackerId=id,observedAt="2026-10-25T08:01:00Z",
            kind="RESET",values=emptyMap()))
        assertEquals(listOf(3.0,0.0),MeasurementRules.projectCounter(MeasureMode.COUNTER_CUMULATIVE,
            store.measureEvents(id),v.id).map{it.second})
        assertEquals(2,store.measureEvents(id).size)
    }

    @Test fun metadataAndAppendedVariablesDoNotRewriteEarlierEvents() {
        val a=MeasureVariable(label="Systolic",unit="mmHg",kind=MeasureKind.INTEGER)
        val id=store.saveMeasureTracker(MeasureTracker(name="BP",variables=listOf(a)))
        store.recordMeasurement(MeasureEvent(trackerId=id,observedAt="2026-10-25T08:00:00Z",
            values=mapOf(a.id to 124.0)))
        val before=store.measureEvents(id).single()
        val original=store.measureTrackers().single()
        val b=MeasureVariable(label="Diastolic",unit="mmHg",kind=MeasureKind.INTEGER)
        store.saveMeasureTracker(original.copy(name="Blood pressure",variables=listOf(a.copy(label="Top",rightAxis=true),b)))
        val updated=store.measureTrackers().single()
        assertEquals(2,updated.variables.size)
        assertEquals("Blood pressure",updated.name)
        assertEquals(before.values,store.measureEvents(id).single().values)
        assertThrows(IllegalArgumentException::class.java) {
            store.saveMeasureTracker(updated.copy(variables=listOf(updated.variables[0].copy(unit="kPa"),b)))
        }
    }
    @Test fun narrowingInputBoundsDoesNotInvalidateHistoricalBackup() {
        val v=MeasureVariable(label="Temperature",unit="C",lower=-100.0,upper=100.0)
        val id=store.saveMeasureTracker(MeasureTracker(name="Room",variables=listOf(v)))
        store.recordMeasurement(MeasureEvent(trackerId=id,observedAt="2026-10-25T08:00:00Z",
            values=mapOf(v.id to -15.0)))
        val existing=store.measureTrackers().single()
        store.saveMeasureTracker(existing.copy(variables=listOf(v.copy(lower=0.0))))
        val backup=store.backup()
        store.restore(backup)
        val restored=store.measureTrackers().single()
        assertEquals(0.0,restored.variables.single().lower!!,0.0)
        assertEquals(-15.0,store.measureEvents(restored.id).single().values[v.id]!!,0.0)
    }

    @Test fun chartStylePersistsWithBackupAndDoesNotAlterValues() {
        val variable=MeasureVariable(label="Voltage",unit="V",lower=-20.0,upper=20.0)
        val id=store.saveMeasureTracker(MeasureTracker(name="Supply",variables=listOf(variable)))
        store.recordMeasurement(MeasureEvent(trackerId=id,observedAt="2026-10-25T08:00:00Z",
            values=mapOf(variable.id to -7.5)))
        val original=store.measureTrackers().single()
        store.saveMeasureTracker(original.copy(chartStyle="Points"))
        assertEquals("Points",store.measureTrackers().single().chartStyle)
        assertEquals(-7.5,store.measureEvents(id).single().values.getValue(variable.id),0.0)
        val backup=store.backup()
        store.restore(backup)
        assertEquals("Points",store.measureTrackers().single().chartStyle)
        assertEquals(-7.5,store.measureEvents(store.measureTrackers().single().id)
            .single().values.getValue(variable.id),0.0)
    }

}
