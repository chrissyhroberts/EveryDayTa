package com.everydayta.app

import java.time.YearMonth

/** ISO Monday-first month grid: 4, 5, or 6 rows. */
object MonthWidgetRules {
    fun rowCount(month: YearMonth): Int =
        (month.atDay(1).dayOfWeek.value - 1 + month.lengthOfMonth() + 6) / 7
}
