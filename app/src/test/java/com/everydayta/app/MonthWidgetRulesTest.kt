package com.everydayta.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.YearMonth

class MonthWidgetRulesTest {
    @Test fun mondayFirstMonthUsesFourRowsWhenPossible() {
        assertEquals(4, MonthWidgetRules.rowCount(YearMonth.of(2021, 2)))
    }
    @Test fun saturdayStarting31DayMonthNeedsSixRows() {
        assertEquals(6, MonthWidgetRules.rowCount(YearMonth.of(2026, 8)))
    }
    @Test fun october2026NeedsFiveRows() {
        assertEquals(5, MonthWidgetRules.rowCount(YearMonth.of(2026, 10)))
    }
}
