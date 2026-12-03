package com.everydayta.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** Additive v16 schema; original trackers and occurrence tables remain untouched. */
fun createMeasurementTables(db:SQLiteDatabase) {
    db.execSQL("CREATE TABLE IF NOT EXISTS measure_trackers(id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT NOT NULL UNIQUE, name TEXT NOT NULL, mode TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', chart_style TEXT NOT NULL DEFAULT 'Line',scheduled INTEGER NOT NULL DEFAULT 0,recording_schedule TEXT NOT NULL DEFAULT 'daily',daily_times TEXT NOT NULL DEFAULT '[\"20:00\"]',reminder INTEGER NOT NULL DEFAULT 0,paused INTEGER NOT NULL DEFAULT 0,reminder_message TEXT NOT NULL DEFAULT '',allow_past INTEGER NOT NULL DEFAULT 1,allow_future INTEGER NOT NULL DEFAULT 0,selection_mode TEXT NOT NULL DEFAULT 'ONE')")
    db.execSQL("CREATE TABLE IF NOT EXISTS measure_variables(id TEXT PRIMARY KEY, tracker_id INTEGER NOT NULL, position INTEGER NOT NULL, label TEXT NOT NULL, unit TEXT NOT NULL, kind TEXT NOT NULL, lower_bound REAL, upper_bound REAL, step REAL NOT NULL, decimals INTEGER NOT NULL, right_axis INTEGER NOT NULL, expression TEXT NOT NULL, FOREIGN KEY(tracker_id) REFERENCES measure_trackers(id) ON DELETE CASCADE)")
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_measure_variables_tracker ON measure_variables(tracker_id,position)")
    db.execSQL("CREATE TABLE IF NOT EXISTS measure_checkins(tracker_id INTEGER NOT NULL,day TEXT NOT NULL,time TEXT NOT NULL,recorded_at TEXT NOT NULL,event_id TEXT,PRIMARY KEY(tracker_id,day,time),FOREIGN KEY(tracker_id) REFERENCES measure_trackers(id) ON DELETE CASCADE)")
    db.execSQL("CREATE TABLE IF NOT EXISTS measure_item_checkins(tracker_id INTEGER NOT NULL,item_id TEXT NOT NULL,day TEXT NOT NULL,time TEXT NOT NULL,recorded_at TEXT NOT NULL,event_id TEXT,PRIMARY KEY(tracker_id,item_id,day,time),FOREIGN KEY(tracker_id) REFERENCES measure_trackers(id) ON DELETE CASCADE,FOREIGN KEY(item_id) REFERENCES measure_items(id) ON DELETE CASCADE)")
    db.execSQL("CREATE TABLE IF NOT EXISTS measure_schedule_history(tracker_id INTEGER NOT NULL, effective_date TEXT NOT NULL, schedule TEXT NOT NULL, times TEXT NOT NULL, enabled INTEGER NOT NULL, PRIMARY KEY(tracker_id,effective_date), FOREIGN KEY(tracker_id) REFERENCES measure_trackers(id) ON DELETE CASCADE)")
    db.execSQL("CREATE TABLE IF NOT EXISTS measure_items(id TEXT PRIMARY KEY, tracker_id INTEGER NOT NULL, name TEXT NOT NULL, effective_from TEXT NOT NULL, retired_on TEXT, schedule TEXT NOT NULL, times TEXT NOT NULL, reminder INTEGER NOT NULL DEFAULT 0, FOREIGN KEY(tracker_id) REFERENCES measure_trackers(id) ON DELETE CASCADE)")
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_measure_items_tracker ON measure_items(tracker_id,effective_from)")
    db.execSQL("CREATE TABLE IF NOT EXISTS measure_events(id TEXT PRIMARY KEY, tracker_id INTEGER NOT NULL, item_id TEXT, item_name TEXT, item_ids TEXT NOT NULL DEFAULT '[]', observed_at TEXT NOT NULL, recorded_at TEXT NOT NULL, kind TEXT NOT NULL, note TEXT NOT NULL, FOREIGN KEY(tracker_id) REFERENCES measure_trackers(id) ON DELETE CASCADE, FOREIGN KEY(item_id) REFERENCES measure_items(id) ON DELETE SET NULL)")
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_measure_events_time ON measure_events(tracker_id,observed_at)")
    db.execSQL("CREATE TABLE IF NOT EXISTS measure_values(event_id TEXT NOT NULL, variable_id TEXT NOT NULL, numeric_value REAL NOT NULL, PRIMARY KEY(event_id,variable_id), FOREIGN KEY(event_id) REFERENCES measure_events(id) ON DELETE CASCADE, FOREIGN KEY(variable_id) REFERENCES measure_variables(id) ON DELETE CASCADE)")
}

fun Store.measureTrackers():List<MeasureTracker> {
    val db=readableDatabase
    val variables=mutableMapOf<Long,MutableList<MeasureVariable>>()
    db.rawQuery("SELECT tracker_id,id,label,unit,kind,lower_bound,upper_bound,step,decimals,right_axis,expression FROM measure_variables ORDER BY tracker_id,position",null).use { c ->
        while(c.moveToNext()) variables.getOrPut(c.getLong(0)) { mutableListOf() }.add(MeasureVariable(
            id=c.getString(1),label=c.getString(2),unit=c.getString(3),
            kind=MeasureKind.valueOf(c.getString(4)),
            lower=if(c.isNull(5))null else c.getDouble(5),
            upper=if(c.isNull(6))null else c.getDouble(6),
            step=c.getDouble(7), decimals=c.getInt(8),rightAxis=c.getInt(9)!=0,expression=c.getString(10)))
    }
    val items=mutableMapOf<Long,MutableList<TrackedItem>>()
    db.rawQuery("SELECT tracker_id,id,name,effective_from,retired_on,schedule,times,reminder FROM measure_items ORDER BY tracker_id,effective_from,name",null).use { c ->
        while(c.moveToNext()) items.getOrPut(c.getLong(0)){mutableListOf()}.add(TrackedItem(
            id=c.getString(1), name=c.getString(2), effectiveFrom=LocalDate.parse(c.getString(3)),
            retiredOn=if(c.isNull(4)) null else LocalDate.parse(c.getString(4)),
            schedule=RecordingSchedule.decode(c.getString(5)), times=parseMeasurementTimes(c.getString(6)), reminder=c.getInt(7)!=0))
    }
    val result=mutableListOf<MeasureTracker>()
    db.rawQuery("SELECT id,uuid,name,mode,description,chart_style,scheduled,recording_schedule,daily_times,reminder,paused,reminder_message,allow_past,allow_future,selection_mode FROM measure_trackers ORDER BY id DESC",null).use { c ->
        while(c.moveToNext()) result+=MeasureTracker(c.getLong(0),c.getString(1),c.getString(2),
            MeasureMode.valueOf(c.getString(3)),variables[c.getLong(0)].orEmpty(),c.getString(4),c.getString(5),
            c.getInt(6)!=0,RecordingSchedule.decode(c.getString(7)),parseMeasurementTimes(c.getString(8)),
            c.getInt(9)!=0,c.getInt(10)!=0,c.getString(11),c.getInt(12)!=0,c.getInt(13)!=0,
            items[c.getLong(0)].orEmpty(),
            runCatching { SelectionMode.valueOf(c.getString(14)) }.getOrDefault(SelectionMode.ONE)
                .let { if (MeasureMode.valueOf(c.getString(3)) == MeasureMode.EVENT) SelectionMode.ONE else it })
    }
    return result
}

/** Variable definitions are immutable after observations exist. Names, bounds and
 * calculations cannot silently reinterpret a saved measurement. Adding new variables
 * can be supported in a later migration without rewriting old event rows. */
fun Store.saveMeasureTracker(def:MeasureTracker):Long {
    MeasurementRules.validate(def)
    val db=writableDatabase
    val transaction=db.inTransaction()
    if(!transaction) db.beginTransaction()
    try {
        if(def.id==0L) require(measureTrackers().none { it.name.equals(def.name,true) }) {
            "A measurement with this name already exists" }
        val previous=if(def.id==0L)null else measureTrackers().firstOrNull { it.id==def.id }
        require(def.id==0L || previous!=null) { "Unknown measurement" }
        val hasHistory=previous!=null && measureEvents(def.id).isNotEmpty()
        if (previous!=null) {
            require(previous.uuid==def.uuid && previous.mode==def.mode) { "Existing measurement identity and mode cannot change" }
            if (hasHistory) {
                require(def.variables.size>=previous.variables.size && previous.variables.indices.all { i ->
                    val before=previous.variables[i];val after=def.variables[i]
                    before.id==after.id && before.kind==after.kind &&
                        before.unit==after.unit && before.expression==after.expression
                }) { "After recording, keep existing variable IDs, order, types, units and formulas. New variables can be appended." }
            }
        }
        val values=ContentValues().apply {put("uuid",def.uuid);put("name",def.name.trim());put("mode",def.mode.name);put("description",def.description);put("chart_style",def.chartStyle)
            put("scheduled",if(def.scheduled)1 else 0)
            put("recording_schedule",def.schedule.encode())
            put("daily_times",encodeMeasurementTimes(def.dailyTimes))
            put("reminder",if(def.reminder)1 else 0)
            put("paused",if(def.paused)1 else 0)
            put("reminder_message",def.reminderMessage)
            put("allow_past",if(def.allowPastEntries)1 else 0)
            put("allow_future",if(def.allowFutureEntries)1 else 0)
            put("selection_mode",def.selectionMode.name)}
        val id=if(def.id==0L) db.insertOrThrow("measure_trackers",null,values) else {
            require(db.update("measure_trackers",values,"id=?",arrayOf(def.id.toString()))==1)
            def.id
        }
        // Each ad-hoc edit creates a prospective schedule version (including on the same day).
        // Recorded measurement events never change when their schedule changes.
        if (previous == null || previous.scheduled != def.scheduled || previous.schedule != def.schedule || previous.dailyTimes != def.dailyTimes) {
            val scheduleRow = ContentValues().apply {
                put("tracker_id",id);put("effective_date",LocalDate.now().toString())
                put("schedule",def.schedule.encode());put("times",encodeMeasurementTimes(def.dailyTimes))
                put("enabled",if(def.scheduled)1 else 0)
            }
            db.insertWithOnConflict("measure_schedule_history",null,scheduleRow,SQLiteDatabase.CONFLICT_REPLACE)
        }
        val itemSchedule = if (def.scheduled) def.schedule else RecordingSchedule.DAILY
        val itemTimes = if (def.scheduled) def.dailyTimes else listOf(LocalTime.of(20, 0))
        val effectiveItems = if (def.items.isEmpty()) listOf(TrackedItem(
            id="00000000-0000-0000-0000-${def.uuid.replace("-", "").takeLast(12)}",
            name=def.name, effectiveFrom=LocalDate.MIN, schedule=itemSchedule, times=itemTimes,
            reminder=def.reminder)) else def.items.map { item ->
            // Tracker cadence is authoritative. Keep legacy columns populated for
            // backup compatibility, but never allow them to diverge.
            item.copy(schedule=itemSchedule, times=itemTimes, reminder=def.reminder)
        }
        TrackedItemRules.validate(effectiveItems)
        val existingItems = previous?.items.orEmpty().associateBy { it.id }
        effectiveItems.forEach { item ->
            val row=ContentValues().apply {
                put("id",item.id);put("tracker_id",id);put("name",item.name.trim())
                put("effective_from",item.effectiveFrom.toString())
                if(item.retiredOn==null) putNull("retired_on") else put("retired_on",item.retiredOn.toString())
                put("schedule",item.schedule.encode());put("times",encodeMeasurementTimes(item.times));put("reminder",if(item.reminder)1 else 0)
            }
            if(existingItems.containsKey(item.id)) db.update("measure_items",row,"id=? AND tracker_id=?",arrayOf(item.id,id.toString()))
            else db.insertOrThrow("measure_items",null,row)
        }
        if (previous==null || !hasHistory) {
            // Safe to rebuild definitions before any observation exists.
            db.delete("measure_variables","tracker_id=?",arrayOf(id.toString()))
        }
        def.variables.forEachIndexed { index, v ->
            val record=ContentValues().apply {
                put("id",v.id);put("tracker_id",id);put("position",index)
                put("label",v.label.trim());put("unit",v.unit.trim());put("kind",v.kind.name)
                if(v.lower==null)putNull("lower_bound") else put("lower_bound",v.lower)
                if(v.upper==null)putNull("upper_bound") else put("upper_bound",v.upper)
                put("step",v.step);put("decimals",v.decimals)
                put("right_axis",if(v.rightAxis)1 else 0);put("expression",v.expression)
            }
            if(hasHistory && previous!!.variables.any {it.id==v.id}) {
                require(db.update("measure_variables",record,"id=? AND tracker_id=?",
                    arrayOf(v.id,id.toString()))==1)
            } else db.insertOrThrow("measure_variables",null,record)
        }
        if(!transaction)db.setTransactionSuccessful()
        return id
    } finally {if(!transaction)db.endTransaction()}
}

fun Store.measureEvents(trackerId:Long):List<MeasureEvent> {
    val db=readableDatabase
    val values=mutableMapOf<String,MutableMap<String,Double>>()
    db.rawQuery("SELECT e.id,v.variable_id,v.numeric_value FROM measure_events e JOIN measure_values v ON v.event_id=e.id WHERE e.tracker_id=?",arrayOf(trackerId.toString())).use { c ->
        while(c.moveToNext()) values.getOrPut(c.getString(0)){mutableMapOf()}[c.getString(1)]=c.getDouble(2)
    }
    val rows=mutableListOf<MeasureEvent>()
    db.rawQuery("SELECT id,item_id,item_name,item_ids,observed_at,recorded_at,kind,note FROM measure_events WHERE tracker_id=? ORDER BY observed_at ASC,recorded_at ASC,id ASC",arrayOf(trackerId.toString())).use { c ->
        while(c.moveToNext()) {
            val ids=runCatching { val a=JSONArray(c.getString(3)); (0 until a.length()).map { a.getString(it) }.toSet() }.getOrDefault(emptySet())
            rows+=MeasureEvent(c.getString(0),trackerId,c.getString(4),c.getString(5),
                c.getString(6),c.getString(7),values[c.getString(0)].orEmpty(),if(c.isNull(1))null else c.getString(1),if(c.isNull(2))null else c.getString(2),ids)
        }
    }
    return rows
}

fun Store.recordMeasurement(event: MeasureEvent, fromRestore:Boolean=false) {
    val def=measureTrackers().firstOrNull {it.id==event.trackerId} ?: error("Unknown measurement")
    require(event.itemId == null || def.items.any { it.id == event.itemId }) { "Unknown tracked item" }
    val eventItems=if(event.itemIds.isEmpty() && event.itemId!=null) setOf(event.itemId) else event.itemIds
    require(eventItems.all { id -> def.items.any { it.id == id } }) { "Unknown tracked item" }
    if (def.mode == MeasureMode.EVENT) require(eventItems.size <= 1) { "Log one tracked item per event" }
    require(eventItems.size <= if (def.selectionMode == SelectionMode.MULTIPLE) SelectionMode.MAX_ITEMS_PER_OCCURRENCE else 1) {
        if (def.selectionMode == SelectionMode.MULTIPLE) "Select up to ${SelectionMode.MAX_ITEMS_PER_OCCURRENCE} items per measurement"
        else "Select one item for this measurement"
    }
    require(runCatching { Instant.parse(event.observedAt) }.isSuccess) { "Invalid observed timestamp" }
    require(runCatching { Instant.parse(event.recordedAt) }.isSuccess) { "Invalid recorded timestamp" }
    require(event.note.length<=2000)
    require(event.kind in listOf("OBSERVATION","DELTA","SNAPSHOT","RESET","EVENT"))
    if (def.mode == MeasureMode.EVENT) require(event.kind == "EVENT" && event.values.isEmpty()) { "Event loggers save timestamped events" }
    require(event.kind != "RESET" || (def.mode == MeasureMode.COUNTER_CUMULATIVE && event.values.isEmpty()))
    if(event.kind != "RESET" && def.mode != MeasureMode.EVENT) {
        require(event.values.isNotEmpty()) { "Enter at least one value" }
        require(event.values.keys.all { id -> def.variables.any {it.id==id && it.kind!=MeasureKind.CALCULATED} } ||
            event.values.keys.all { id -> def.variables.any {it.id==id} })
        // Calculated rows are validated against a deterministic expression, not accepted from UI.
        event.values.forEach { (id,v) ->
            val variable=def.variables.first {it.id==id}
            if(variable.kind==MeasureKind.CALCULATED) require(v.isFinite())
            else if(def.mode==MeasureMode.COUNTER_CUMULATIVE) {
                require(v.isFinite() && v==v.toLong().toDouble()) { "Counter adjustments must be integers" }
                val current=MeasurementRules.projectCounter(def.mode,measureEvents(event.trackerId),id)
                    .lastOrNull()?.second ?: 0.0
                val projected=current+v
                if(!fromRestore) {
                    require(variable.lower==null || projected>=variable.lower)
                    require(variable.upper==null || projected<=variable.upper)
                }
            } else if (fromRestore) {
                require(v.isFinite() && (variable.kind!=MeasureKind.INTEGER || v==v.toLong().toDouble()))
            } else MeasurementRules.validateValue(variable,v)
        }
        if(def.mode==MeasureMode.COUNTER_CUMULATIVE)require(event.kind=="DELTA")
        if(def.mode==MeasureMode.COUNTER_SNAPSHOT)require(event.kind=="SNAPSHOT")
        if(def.mode==MeasureMode.NUMERIC)require(event.kind=="OBSERVATION")
    }
    val db=writableDatabase
    val transaction=db.inTransaction()
    if(!transaction)db.beginTransaction()
    try {
        require(!measureEvents(event.trackerId).any {it.id==event.id}) { "Observation identifier already exists" }
        db.insertOrThrow("measure_events",null,ContentValues().apply {
            put("id",event.id);put("tracker_id",event.trackerId)
            if(event.itemId==null)putNull("item_id") else put("item_id",event.itemId)
            val itemName=event.itemName ?: def.items.firstOrNull { it.id == event.itemId }?.name
            if(itemName==null)putNull("item_name") else put("item_name",itemName)
            put("item_ids",JSONArray(eventItems.toList()).toString())
            put("observed_at",event.observedAt);put("recorded_at",event.recordedAt)
            put("kind",event.kind);put("note",event.note)
        })
        event.values.forEach { (id,value)->
            db.insertOrThrow("measure_values",null,ContentValues().apply {
                put("event_id",event.id);put("variable_id",id);put("numeric_value",value)
            })
        }
        if(!transaction)db.setTransactionSuccessful()
    }finally{if(!transaction)db.endTransaction()}
}

fun Store.deleteMeasurementEvent(eventId:String) {
    require(UUID.fromString(eventId).toString()==eventId)
    writableDatabase.delete("measure_events","id=?",arrayOf(eventId))
}

fun Store.deleteMeasurementTracker(id:Long) {
    val db=writableDatabase
    db.beginTransaction()
    try {
        // Capture memberships before deleting the measure: FK cascades would otherwise
        // remove them before groups() could identify which slots need pruning.
        val affectedGroups=groups().filter { id in it.measureIds }
        db.delete("measure_trackers","id=?",arrayOf(id.toString()))
        affectedGroups.forEach { group ->
            val retained=group.measureIds.filter { it!=id }
            val slots=group.reminderSlots.map {slot ->slot.copy(measureIds=slot.measureIds-id)}
                .filter{it.trackerIds.isNotEmpty() || it.measureIds.isNotEmpty()}
            if(group.trackerIds.isEmpty() && retained.isEmpty())db.delete("tracker_groups","id=?",arrayOf(group.id.toString()))
            else if(retained!=group.measureIds || slots!=group.reminderSlots)
                saveGroup(group.copy(measureIds=retained,reminderSlots=slots),allowIncompleteCourseSchedule=true)
        }
        db.setTransactionSuccessful()
    }finally{db.endTransaction()}
}

/** Tidy, variable-level measurement export. A single paired reading emits one row per
 * variable with a common event identifier; counter deltas are not conflated with totals. */
private fun measureCsvCell(value:String):String="\""+value.replace("\"","\"\"")+"\""
const val MEASUREMENT_CSV_HEADER="tracker_uuid,tracker,item_id,item,observation_id,observed_at,recorded_at,event_type,variable_id,variable,variable_type,value,unit,note\r\n"
fun Store.measurementCsv():String=buildString {
    append(MEASUREMENT_CSV_HEADER)
    measureTrackers().forEach { tracker ->
        measureEvents(tracker.id).forEach { event ->
            if(event.kind=="RESET") {
                // A reset changes cumulative interpretation; retain it explicitly
                // even though it has no measured value and no variable value row.
                append(listOf(tracker.uuid,tracker.name,event.itemId.orEmpty(),event.itemName.orEmpty(),event.id,event.observedAt,
                    event.recordedAt,event.kind,"","","","","",event.note)
                    .joinToString(",",transform=::measureCsvCell))
                append("\r\n")
            }
            event.values.forEach { (variableId,value) ->
                val v=tracker.variables.firstOrNull {it.id==variableId} ?: return@forEach
                append(listOf(tracker.uuid,tracker.name,event.itemId.orEmpty(),event.itemName.orEmpty(),event.id,event.observedAt,event.recordedAt,event.kind,
                    v.id,v.label,v.kind.name,value.toString(),v.unit,event.note).joinToString(",",transform=::measureCsvCell))
                append("\r\n")
            }
        }
    }
}

private fun variableJson(v:MeasureVariable):JSONObject=JSONObject().put("id",v.id)
    .put("label",v.label).put("unit",v.unit).put("kind",v.kind.name)
    .put("lower",v.lower ?: JSONObject.NULL).put("upper",v.upper ?: JSONObject.NULL)
    .put("step",v.step).put("decimals",v.decimals)
    .put("rightAxis",v.rightAxis).put("expression",v.expression)

private fun itemJson(item:TrackedItem):JSONObject=JSONObject().put("id",item.id).put("name",item.name)
    .put("effectiveFrom",item.effectiveFrom.toString())
    .put("retiredOn",item.retiredOn?.toString() ?: JSONObject.NULL)
    .put("schedule",item.schedule.encode()).put("times",JSONArray(item.times.map { it.toString() }))
    .put("reminder",item.reminder)

fun Store.measurementBackup():JSONArray=JSONArray().apply {
    measureTrackers().forEach { tracker ->
        put(JSONObject().put("uuid",tracker.uuid).put("name",tracker.name)
            .put("mode",tracker.mode.name).put("description",tracker.description)
            .put("chartStyle",tracker.chartStyle)
            .put("scheduled",tracker.scheduled).put("schedule",tracker.schedule.encode())
            .put("dailyTimes",JSONArray(tracker.dailyTimes.map { it.toString() }))
            .put("reminder",tracker.reminder).put("paused",tracker.paused)
            .put("reminderMessage",tracker.reminderMessage)
            .put("allowPastEntries",tracker.allowPastEntries).put("allowFutureEntries",tracker.allowFutureEntries)
            .put("selectionMode",tracker.selectionMode.name)
            .put("items",JSONArray().apply { tracker.items.forEach { put(itemJson(it)) } })
            .put("scheduleHistory",measureScheduleHistory(tracker.id))
            .put("checkins",measureCheckins(tracker.id))
            .put("variables",JSONArray().apply { tracker.variables.forEach {put(variableJson(it))} })
            .put("events",JSONArray().apply {
                measureEvents(tracker.id).forEach { event ->
                    put(JSONObject().put("id",event.id).put("observedAt",event.observedAt)
                        .put("recordedAt",event.recordedAt).put("kind",event.kind).put("note",event.note)
                        .put("itemId",event.itemId ?: JSONObject.NULL)
                        .put("itemName",event.itemName ?: JSONObject.NULL)
                        .put("itemIds",JSONArray(event.itemIds.toList()))
                        .put("values",JSONObject().apply {event.values.forEach {(id,value)->put(id,value)}}))
                }
            }))
    }
}

data class MeasureRestore(val definition:MeasureTracker,val events:List<MeasureEvent>,
    val history: List<MeasurementScheduleRevision> = emptyList(),
    val checkins: JSONArray = JSONArray())

/** Strict preflight: callers validate the whole payload before clearing anything. */
fun parseMeasurementBackup(array:JSONArray):List<MeasureRestore> {
    require(array.length()<=300) { "Too many measurement trackers" }
    val ids=mutableSetOf<String>()
    var eventCount=0
    return (0 until array.length()).map { i ->
        val o=array.getJSONObject(i)
        val uuid=o.getString("uuid")
        require(UUID.fromString(uuid).toString()==uuid && ids.add(uuid))
        val vars=o.getJSONArray("variables")
        val variables=(0 until vars.length()).map { j ->
            val v=vars.getJSONObject(j)
            MeasureVariable(id=v.getString("id"),label=v.getString("label"),unit=v.getString("unit"),
                kind=MeasureKind.valueOf(v.getString("kind")),
                lower=if(v.isNull("lower"))null else v.getDouble("lower"),
                upper=if(v.isNull("upper"))null else v.getDouble("upper"),
                step=v.getDouble("step"),decimals=v.getInt("decimals"),
                rightAxis=v.getBoolean("rightAxis"),expression=v.getString("expression"))
        }
        val parsedItems=if(o.has("items")) (0 until o.getJSONArray("items").length()).map { j ->
            val item=o.getJSONArray("items").getJSONObject(j)
            TrackedItem(id=item.getString("id"),name=item.getString("name"),
                effectiveFrom=LocalDate.parse(item.optString("effectiveFrom","0001-01-01")),
                retiredOn=if(item.isNull("retiredOn"))null else LocalDate.parse(item.getString("retiredOn")),
                schedule=RecordingSchedule.decode(item.optString("schedule","daily")),
                times=if(item.has("times"))parseMeasurementTimes(item.getJSONArray("times").toString()) else listOf(LocalTime.of(20,0)),
                reminder=item.optBoolean("reminder",false))
        } else emptyList()
        val definition=MeasureTracker(uuid=uuid,name=o.getString("name"),
            mode=MeasureMode.valueOf(o.getString("mode")),variables=variables,
            description=o.getString("description"),
            chartStyle=o.optString("chartStyle", "Line"),
            scheduled=o.optBoolean("scheduled",false),
            schedule=RecordingSchedule.decode(o.optString("schedule", "daily")),
            dailyTimes=if(o.has("dailyTimes")) parseMeasurementTimes(o.getJSONArray("dailyTimes").toString())
                else listOf(LocalTime.of(20,0)),
            reminder=o.optBoolean("reminder",false),paused=o.optBoolean("paused",false),
            reminderMessage=o.optString("reminderMessage", ""),
            allowPastEntries=o.optBoolean("allowPastEntries",true),
            allowFutureEntries=o.optBoolean("allowFutureEntries",false),items=parsedItems,
            selectionMode=runCatching { SelectionMode.valueOf(o.optString("selectionMode","ONE")) }.getOrDefault(SelectionMode.ONE))
        MeasurementRules.validate(definition)
        val eventArray=o.getJSONArray("events")
        eventCount+=eventArray.length()
        require(eventCount<=250_000) { "Too many measurement observations" }
        val eventIds=mutableSetOf<String>()
        val events=(0 until eventArray.length()).map { j ->
            val item=eventArray.getJSONObject(j)
            val eventId=item.getString("id")
            require(UUID.fromString(eventId).toString()==eventId && eventIds.add(eventId))
            val raw=item.getJSONObject("values")
            val values=raw.keys().asSequence().associateWith { id ->
                require(variables.any {it.id==id}) { "Unknown variable ID in observation" }
                raw.getDouble(id).also {require(it.isFinite())}
            }
            val event=MeasureEvent(eventId,0,item.getString("observedAt"),
                item.getString("recordedAt"),item.getString("kind"),item.getString("note"),values,
                if(item.has("itemId") && !item.isNull("itemId")) item.getString("itemId") else null,
                if(item.has("itemName") && !item.isNull("itemName")) item.getString("itemName") else null,
                if(item.has("itemIds")) { val ids=item.getJSONArray("itemIds"); (0 until ids.length()).map { ids.getString(it) }.toSet() } else emptySet())
            require(runCatching {Instant.parse(event.observedAt);Instant.parse(event.recordedAt)}.isSuccess)
            require(event.note.length<=2000)
            require(event.kind in listOf("OBSERVATION","DELTA","SNAPSHOT","RESET","EVENT"))
            if (definition.mode == MeasureMode.EVENT) require(event.kind == "EVENT" && values.isEmpty())
            require(event.kind!="RESET" || (definition.mode==MeasureMode.COUNTER_CUMULATIVE && values.isEmpty()))
            values.forEach { (id,value) ->
                val variable=definition.variables.first {it.id==id}
                if(variable.kind==MeasureKind.CALCULATED) require(value.isFinite())
                else if(definition.mode==MeasureMode.COUNTER_CUMULATIVE)
                    require(value.isFinite() && value==value.toLong().toDouble())
                else require(value.isFinite() &&
                    (variable.kind!=MeasureKind.INTEGER || value==value.toLong().toDouble())) {
                    "Stored observations must be finite and match variable type"
                }
            }
            event
        }
        val history=if (o.has("scheduleHistory")) decodeMeasureScheduleHistory(o.getJSONArray("scheduleHistory"))
            else emptyList()
        MeasureRestore(definition,events,history,if(o.has("checkins"))o.getJSONArray("checkins") else JSONArray())
    }
}

fun Store.restoreMeasurements(parsed:List<MeasureRestore>) {
    // Meant to run inside the caller's JSON restore transaction.
    writableDatabase.delete("measure_trackers",null,null)
    parsed.forEach {restore ->
        val id=saveMeasureTracker(restore.definition)
        restore.events.forEach {recordMeasurement(it.copy(trackerId=id),fromRestore=true)}
        if (restore.history.isNotEmpty()) restoreMeasureScheduleHistory(id,restore.history)
        restoreMeasureCheckins(id,restore.checkins,restore.events.map { it.id }.toSet())
    }
}
