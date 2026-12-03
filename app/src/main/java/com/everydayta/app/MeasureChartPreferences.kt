package com.everydayta.app

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Display configuration is presentation metadata, never part of an observation. */
object MeasureChartPreferences {
    val formats = listOf("Line", "Points", "Bars", "Box")

    fun validFormat(format: String): Boolean = format in formats

    data class Range(val low: Double, val high: Double) {
        init { require(low.isFinite() && high.isFinite() && low < high) }
    }

    /**
     * Plot the entire configured range, whether the data occupy it or not.
     * For several variables sharing an axis, use the union of their configured ranges.
     * An unspecified endpoint falls back to the values of that variable, then a
     * safe default. Do not enlarge complete configured ranges to fit outliers:
     * historical out-of-range readings remain stored but are clipped on the plot.
     */
    fun range(variables: List<MeasureVariable>, values: Map<String, List<Double>>,
              rightAxis: Boolean, bars: Boolean = false): Range {
        val relevant = variables.filter { it.rightAxis == rightAxis }
        val samples = relevant.flatMap { values[it.id].orEmpty() }.filter { it.isFinite() }
        val observedLow = samples.minOrNull()
        val observedHigh = samples.maxOrNull()
        val lows = relevant.mapNotNull { v ->
            v.lower ?: values[v.id].orEmpty().filter { it.isFinite() }.minOrNull()
        }
        val highs = relevant.mapNotNull { v ->
            v.upper ?: values[v.id].orEmpty().filter { it.isFinite() }.maxOrNull()
        }
        var low = lows.minOrNull() ?: observedLow ?: -1.0
        var high = highs.maxOrNull() ?: observedHigh ?: 1.0
        // If the user configured the whole range, even a bar graph uses those endpoints.
        // Otherwise include the zero baseline where its endpoint was not specified.
        if (bars && relevant.none { it.lower != null }) low = min(low, 0.0)
        if (bars && relevant.none { it.upper != null }) high = max(high, 0.0)
        if (low >= high) {
            val pad = max(1.0, max(abs(low), abs(high)) * .1)
            val hasLower = relevant.any { it.lower != null }
            val hasUpper = relevant.any { it.upper != null }
            if (hasLower && !hasUpper) high = low + pad
            else if (hasUpper && !hasLower) low = high - pad
            else {
                val centre = (low + high) / 2
                low = centre - pad
                high = centre + pad
            }
        }
        return Range(low, high)
    }
}
