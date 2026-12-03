package com.everydayta.app

import org.junit.Assert.*
import org.junit.Test

class ChartPreferencesTest {
    @Test fun chartUsesExactConfiguredBounds() {
        val temp=MeasureVariable(label="Temperature",lower=-40.0,upper=60.0)
        val readings=mapOf(temp.id to listOf(18.0,21.0,22.0))
        assertEquals(MeasureChartPreferences.Range(-40.0,60.0),
            MeasureChartPreferences.range(listOf(temp),readings,false))
        assertEquals(MeasureChartPreferences.Range(-40.0,60.0),
            MeasureChartPreferences.range(listOf(temp),readings,false,bars=true))
    }

    @Test fun separateAxesHaveSeparateConfiguredBounds() {
        val t=MeasureVariable(label="Temp",lower=-10.0,upper=50.0)
        val h=MeasureVariable(label="Humidity",lower=0.0,upper=100.0,rightAxis=true)
        val defs=listOf(t,h)
        val readings=mapOf(t.id to listOf(19.0,22.0),h.id to listOf(40.0,55.0))
        assertEquals(MeasureChartPreferences.Range(-10.0,50.0),MeasureChartPreferences.range(defs,readings,false))
        assertEquals(MeasureChartPreferences.Range(0.0,100.0),MeasureChartPreferences.range(defs,readings,true))
    }

    @Test fun variablesSharingAxisUseUnionOfConfiguredBounds() {
        val a=MeasureVariable(label="A",lower=70.0,upper=200.0)
        val b=MeasureVariable(label="B",lower=40.0,upper=120.0)
        assertEquals(MeasureChartPreferences.Range(40.0,200.0),
            MeasureChartPreferences.range(listOf(a,b),emptyMap(),false))
    }

    @Test fun historyOutsideNewLimitsDoesNotChangeAxis() {
        val v=MeasureVariable(label="A",lower=0.0,upper=10.0)
        assertEquals(MeasureChartPreferences.Range(0.0,10.0),
            MeasureChartPreferences.range(listOf(v),mapOf(v.id to listOf(-20.0,100.0)),false))
    }

    @Test fun partialRangesHandleNoObservations() {
        val v=MeasureVariable(label="A",lower=200.0)
        val bounds=MeasureChartPreferences.range(listOf(v),emptyMap(),false)
        assertEquals(200.0,bounds.low,0.0)
        assertTrue(bounds.high>200.0)
    }

    @Test fun formatsAreValidatedWithoutChangingObservations() {
        val v=MeasureVariable(label="Value")
        MeasureChartPreferences.formats.forEach { format ->
            MeasurementRules.validate(MeasureTracker(name="Example",variables=listOf(v),chartStyle=format))
        }
        assertFalse(MeasureChartPreferences.validFormat("Pie"))
    }
}
