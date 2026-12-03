package com.everydayta.app

import org.junit.Assert.*
import org.junit.Test

class MeasurementModelTest {
    @Test fun negativeValuesAndBounds() {
        val v=MeasureVariable(label="Outdoor temperature",unit="°C",lower=-50.0,upper=50.0,step=.1)
        MeasurementRules.validateValue(v,-12.7)
        assertThrows(IllegalArgumentException::class.java) {MeasurementRules.validateValue(v,-50.1)}
        assertThrows(IllegalArgumentException::class.java) {MeasurementRules.validateValue(v,50.1)}
    }
    @Test fun noImplicitZeroOrIntegerClamping() {
        val v=MeasureVariable(label="Signed",step=.01)
        MeasurementRules.validateValue(v,-0.35)
        MeasurementRules.validateValue(v,0.0)
        assertThrows(IllegalArgumentException::class.java) {MeasurementRules.validateValue(v,Double.NaN)}
        assertThrows(IllegalArgumentException::class.java) {MeasurementRules.validateValue(v,Double.POSITIVE_INFINITY)}
        assertThrows(IllegalArgumentException::class.java) {MeasurementRules.validateValue(v.copy(kind=MeasureKind.INTEGER),1.5)}
    }
    @Test fun pairedObservationHasSharedEventIdentity() {
        val s=MeasureVariable(label="Top",unit="mmHg")
        val d=MeasureVariable(label="Bottom",unit="mmHg")
        val e=MeasureEvent(trackerId=1,observedAt="2026-10-25T08:30:00Z",values=mapOf(s.id to 124.0,d.id to 78.0))
        assertEquals(2,e.values.size)
        assertEquals(124.0,e.values.getValue(s.id),0.0)
        assertEquals(78.0,e.values.getValue(d.id),0.0)
        assertEquals(36,e.id.length)
    }
    @Test fun bmiExpression() {
        assertEquals(25.0,Formula.evaluate("v1 / (v2 ^ 2)",mapOf("v1" to 81.0,"v2" to 1.8)),1e-9)
    }
    @Test fun negativeExponentAndPrecedence() {
        assertEquals(-4.0,Formula.evaluate("-2^2",emptyMap()),0.0)
        assertEquals(.25,Formula.evaluate("2^-2",emptyMap()),0.0)
        assertEquals(14.0,Formula.evaluate("2 + 3*4",emptyMap()),0.0)
    }
    @Test fun badOrMaliciousFormulaRejected() {
        listOf("System.exit(0)","v9", "v1/(3-3)","2 + ","(2", "0/0").forEach { source ->
            assertThrows(IllegalArgumentException::class.java){Formula.evaluate(source,mapOf("v1" to 5.0))}
        }
    }
    @Test fun calculatedValuesUseVariableOrder() {
        val w=MeasureVariable(label="Weight",unit="kg")
        val h=MeasureVariable(label="Height",unit="m")
        val bmi=MeasureVariable(label="BMI",kind=MeasureKind.CALCULATED,expression="v1/(v2^2)")
        val tracker=MeasureTracker(name="Measures",variables=listOf(w,h,bmi))
        MeasurementRules.validate(tracker)
        assertEquals(25.0,MeasurementRules.calculated(tracker,mapOf(w.id to 81.0,h.id to 1.8))[bmi.id]!!,1e-9)
        assertFalse(MeasurementRules.calculated(tracker,mapOf(w.id to 81.0)).containsKey(bmi.id))
    }
    @Test fun cumulativeCounterHandlesDecrementAndReset() {
        val v=MeasureVariable(label="Birds",kind=MeasureKind.INTEGER)
        val dates=listOf("2026-10-25T08:00:00Z","2026-10-25T08:00:01Z","2026-10-25T08:00:02Z","2026-10-25T08:00:03Z")
        val events=listOf(MeasureEvent(trackerId=1,observedAt=dates[0],kind="DELTA",values=mapOf(v.id to 3.0)),
            MeasureEvent(trackerId=1,observedAt=dates[1],kind="DELTA",values=mapOf(v.id to -5.0)),
            MeasureEvent(trackerId=1,observedAt=dates[2],kind="RESET",values=emptyMap()),
            MeasureEvent(trackerId=1,observedAt=dates[3],kind="DELTA",values=mapOf(v.id to 2.0)))
        assertEquals(listOf(3.0,-2.0,0.0,2.0),MeasurementRules.projectCounter(MeasureMode.COUNTER_CUMULATIVE,events,v.id).map{it.second})
    }
    @Test fun crossSectionalCountNotAccumulated() {
        val v=MeasureVariable(label="Class A",kind=MeasureKind.INTEGER)
        val events=listOf(MeasureEvent(trackerId=1,observedAt="2026-10-25T08:00:00Z",kind="SNAPSHOT",values=mapOf(v.id to 7.0)),
            MeasureEvent(trackerId=1,observedAt="2026-10-25T09:00:00Z",kind="SNAPSHOT",values=mapOf(v.id to 4.0)))
        assertEquals(listOf(7.0,4.0),MeasurementRules.projectCounter(MeasureMode.COUNTER_SNAPSHOT,events,v.id).map{it.second})
    }
    @Test fun duplicateVariableNameRejected() {
        assertThrows(IllegalArgumentException::class.java) {MeasurementRules.validate(MeasureTracker(
            name="X",variables=listOf(MeasureVariable(label="Temp"),MeasureVariable(label="temp"))))}
    }
    @Test fun counterAcceptsOnlyWholeStep() {
        assertThrows(IllegalArgumentException::class.java) {MeasurementRules.validate(MeasureTracker(name="X",mode=MeasureMode.COUNTER_CUMULATIVE,
            variables=listOf(MeasureVariable(label="Total",kind=MeasureKind.INTEGER,step=.5))))}
    }
    @Test fun arbitraryUnitsAndBothAxes() {
        val t=MeasureTracker(name="Environment",variables=listOf(MeasureVariable(label="Temp",unit="°C",lower=-40.0),
            MeasureVariable(label="Humidity",unit="%",rightAxis=true)))
        MeasurementRules.validate(t)
        assertTrue(t.variables[1].rightAxis)
    }
}
