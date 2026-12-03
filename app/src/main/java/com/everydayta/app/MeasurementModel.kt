package com.everydayta.app

import java.time.Instant
import java.time.LocalTime
import java.time.LocalDate
import java.util.UUID
import kotlin.math.pow

/** Domain model independent of medical conditions, sensor types, or units.
 * A grouped observation has one event ID with one typed value per variable.
 * No limit on number of observations per calendar day.
 */
enum class MeasureMode { NUMERIC, COUNTER_CUMULATIVE, COUNTER_SNAPSHOT, EVENT }
enum class MeasureKind { DECIMAL, INTEGER, CALCULATED }

data class MeasureVariable(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val unit: String = "",
    val kind: MeasureKind = MeasureKind.DECIMAL,
    val lower: Double? = null,
    val upper: Double? = null,
    val step: Double = 1.0,
    val decimals: Int = 1,
    val rightAxis: Boolean = false,
    /** Expression uses stable v1/v2/... identifiers assigned by variable position on creation. */
    val expression: String = ""
)

data class MeasureTracker(
    val id: Long = 0,
    val uuid: String = UUID.randomUUID().toString(),
    val name: String,
    val mode: MeasureMode = MeasureMode.NUMERIC,
    val variables: List<MeasureVariable>,
    val description: String = "",
    val chartStyle: String = "Line",
    /** Opt-in schedule. Unscheduled measurements remain available for ad-hoc recording. */
    val scheduled: Boolean = false,
    val schedule: RecordingSchedule = RecordingSchedule.DAILY,
    val dailyTimes: List<LocalTime> = listOf(LocalTime.of(20, 0)),
    val reminder: Boolean = false,
    val paused: Boolean = false,
    val reminderMessage: String = "",
    val allowPastEntries: Boolean = true,
    val allowFutureEntries: Boolean = false,
    /** Stable, effective-dated things being tracked. Empty is accepted only for legacy callers. */
    val items: List<TrackedItem> = emptyList(),
    val selectionMode: SelectionMode = SelectionMode.ONE
)

data class MeasureEvent(
    val id: String = UUID.randomUUID().toString(),
    val trackerId: Long,
    val observedAt: String,
    val recordedAt: String = Instant.now().toString(),
    val kind: String = "OBSERVATION",
    val note: String = "",
    /** Null is not zero: absent measurements do not get a value row. */
    val values: Map<String, Double>,
    /** Null keeps pre-item observations fully backward compatible. */
    val itemId: String? = null,
    /** Snapshot used by tidy exports so a later rename does not rewrite history. */
    val itemName: String? = null,
    /** Multiple item IDs may share one measurement event in multi-select mode. */
    val itemIds: Set<String> = itemId?.let { setOf(it) } ?: emptySet()
)

object MeasurementRules {
    fun validate(def: MeasureTracker) {
        require(def.name.isNotBlank() && def.name.length <= 200) { "Name is required (maximum 200 characters)" }
        if (def.mode == MeasureMode.EVENT) require(def.variables.isEmpty()) { "Event loggers do not have measurement variables" }
        else require(def.variables.size in 1..8) { "Use between 1 and 8 variables" }
        if (def.mode == MeasureMode.EVENT) require(def.selectionMode == SelectionMode.ONE) {
            "Event loggers record one tracked item per event"
        }
        require(def.description.length <= 1000)
        require(MeasureChartPreferences.validFormat(def.chartStyle)) { "Choose a valid chart display format" }
        def.schedule.validate()
        require(def.dailyTimes.size in 1..4 && def.dailyTimes.distinct().size == def.dailyTimes.size &&
            def.dailyTimes == def.dailyTimes.sorted()) { "Use 1–4 distinct times, in chronological order" }
        require(def.reminderMessage.length <= 240) { "Reminder message is too long" }
        val names = mutableSetOf<String>()
        val ids = mutableSetOf<String>()
        def.variables.forEachIndexed { index, variable ->
            require(variable.label.isNotBlank() && variable.label.length <= 100) { "Variable ${index+1}: enter a name" }
            require(names.add(variable.label.lowercase().trim())) { "Variable names must be distinct" }
            require(ids.add(variable.id)) { "Variable identifiers must be unique" }
            require(variable.unit.length <= 40)
            require(variable.step.isFinite() && variable.step > 0.0) { "Step must be positive" }
            require(variable.decimals in 0..8) { "Decimals must be 0–8" }
            require(variable.lower == null || variable.lower.isFinite())
            require(variable.upper == null || variable.upper.isFinite())
            require(variable.lower == null || variable.upper == null || variable.lower <= variable.upper) {
                "Minimum cannot exceed maximum"
            }
            if (def.mode != MeasureMode.NUMERIC) require(variable.kind == MeasureKind.INTEGER &&
                variable.step == variable.step.toLong().toDouble()) {
                "Counters use whole-number steps" }
            if (variable.kind == MeasureKind.CALCULATED) {
                require(def.mode == MeasureMode.NUMERIC && variable.expression.isNotBlank())
                val symbols = (1 until index+1).associate { "v$it" to 1.0 }
                Formula.evaluate(variable.expression, symbols)
            } else require(variable.expression.isEmpty())
        }
    }

    fun validateValue(def: MeasureVariable, value: Double) {
        require(value.isFinite()) { "A value must be a finite number" }
        require(def.kind != MeasureKind.CALCULATED) { "Calculated fields are read-only" }
        require(def.lower == null || value >= def.lower) { "${def.label}: below minimum" }
        require(def.upper == null || value <= def.upper) { "${def.label}: above maximum" }
        if (def.kind == MeasureKind.INTEGER) require(value == value.toLong().toDouble()) {
            "${def.label} must be an integer" }
        // Step controls entry widgets, not data validity. Manual entry can have higher precision.
    }

    fun calculated(def: MeasureTracker, inputs: Map<String,Double>): Map<String,Double> {
        val result = inputs.toMutableMap()
        def.variables.forEachIndexed { index, variable ->
            if (variable.kind == MeasureKind.CALCULATED) {
                val bindings = (0 until index).mapNotNull { i ->
                    result[def.variables[i].id]?.let { "v${i+1}" to it }
                }.toMap()
                val calculated = Formula.evaluateOrNull(variable.expression, bindings)
                if (calculated != null && calculated.isFinite()) result[variable.id] = calculated
            }
        }
        return result
    }

    /** Signed adjustments are allowed for cumulative counters; a snapshot cannot be negative
     * unless the user explicitly configures a negative minimum. */
    fun projectCounter(mode: MeasureMode, events: List<MeasureEvent>, variableId: String): List<Pair<String,Double>> {
        var total = 0.0
        return events.sortedWith(compareBy<MeasureEvent> { it.observedAt }.thenBy { it.recordedAt }.thenBy { it.id })
            .mapNotNull { event ->
                if (event.kind == "RESET") { total = 0.0; return@mapNotNull if(mode==MeasureMode.COUNTER_CUMULATIVE) event.observedAt to 0.0 else null }
                val value = event.values[variableId] ?: return@mapNotNull null
                if (mode == MeasureMode.COUNTER_CUMULATIVE) total += value else total = value
                event.observedAt to total
            }
    }
}

/** Small deterministic arithmetic parser: signed literals, + - * / ^, parentheses and v1..v8.
 * No arbitrary code, reflection, functions, IO or dynamic evaluation.
 */
object Formula {
    fun evaluateOrNull(source: String, variables: Map<String,Double>): Double? =
        try { evaluate(source,variables) } catch (_: IllegalArgumentException) { null }

    fun evaluate(source: String, variables: Map<String,Double>): Double {
        require(source.length in 1..200) { "Formula must contain 1–200 characters" }
        val parser = Parser(source, variables)
        val value = parser.expression()
        parser.skip()
        require(parser.end()) { "Unexpected text in formula" }
        require(value.isFinite()) { "Calculation is not finite" }
        return value
    }

    private class Parser(val source: String, val vars: Map<String,Double>) {
        var position = 0
        fun skip() { while(position < source.length && source[position].isWhitespace()) position++ }
        fun end():Boolean = position == source.length
        fun accept(symbol: Char): Boolean { skip(); if (position < source.length && source[position] == symbol) { position++; return true }; return false }
        fun expression(): Double {
            var value = product()
            while(true) { value = when { accept('+') -> value + product(); accept('-') -> value - product(); else -> return value } }
        }
        private fun product(): Double {
            var value = unary()
            while(true) { value = when { accept('*') -> value * unary(); accept('/') -> {
                val divisor=unary(); require(divisor!=0.0) { "Division by zero" }; value/divisor
            }; else -> return value } }
        }
        private fun unary(): Double = when {
            accept('+') -> unary()
            accept('-') -> -unary()
            else -> power()
        }
        private fun power(): Double {
            val value = atom()
            return if (accept('^')) value.pow(unary()) else value
        }
        private fun atom(): Double {
            skip()
            if (accept('(')) { val v=expression(); require(accept(')')) { "Missing closing parenthesis" }; return v }
            val start=position
            while(position<source.length && (source[position].isLetterOrDigit() || source[position]=='_')) position++
            if (position>start && source[start].isLetter()) {
                val key=source.substring(start,position)
                require(key.matches(Regex("v[1-8]"))) { "Only v1–v8 input references are supported" }
                return vars[key] ?: throw IllegalArgumentException("Missing input $key")
            }
            position=start
            while(position<source.length && (source[position].isDigit() || source[position]=='.')) position++
            require(position>start) { "Expected number or variable" }
            return source.substring(start,position).toDoubleOrNull()
                ?: throw IllegalArgumentException("Invalid number")
        }
    }
}
