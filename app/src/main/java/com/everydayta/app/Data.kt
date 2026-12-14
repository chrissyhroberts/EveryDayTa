package com.everydayta.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteException
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID


data class Tracker(
    val id:Long, val name:String, val labels:List<String>, val palette:Int,
    val hour:Int, val minute:Int, val reminder:Boolean,
    val uuid:String = UUID.randomUUID().toString(),
    val allowPastEntries:Boolean = true,
    val allowFutureEntries:Boolean = false,
    val schedule: RecordingSchedule = RecordingSchedule.DAILY,
    val paused: Boolean = false,
    val reminderMessage: String = "",
    val scaleType: String = ScaleSemantics.inferLegacy(labels),
    /** Derived from the fixed_courses table, never saved as mutable tracker metadata. */
    val hasCourse: Boolean = false,
    /** Empty means the legacy single reminder time (hour/minute). */
    val dailyTimes: List<LocalTime> = emptyList(),
    val scheduleHistory: List<DailyScheduleVersion> = emptyList(),
    /** Score choices retired from future entry screens; historical scores remain valid. */
    val retiredLabelIndices: Set<Int> = emptySet(),
    /** Current names for stable score-indexed tracked items. */
    val itemNames: List<String> = labels,
    val selectionMode: SelectionMode = SelectionMode.ONE,
    /** Whether an unanswered scheduled occurrence can generate a missed-entry reminder. */
    val missedReminders: Boolean = false
)
fun Tracker.itemNameAt(index: Int): String = itemNames.getOrNull(index) ?: labels.getOrNull(index).orEmpty()
class Store(context:Context):SQLiteOpenHelper(context,"daygrid.db",null,28) {
    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE trackers(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,labels TEXT NOT NULL,palette INTEGER NOT NULL,hour INTEGER NOT NULL,minute INTEGER NOT NULL,reminder INTEGER NOT NULL,uuid TEXT NOT NULL UNIQUE,allow_past INTEGER NOT NULL DEFAULT 1,allow_future INTEGER NOT NULL DEFAULT 0,schedule TEXT NOT NULL DEFAULT 'daily',paused INTEGER NOT NULL DEFAULT 0,reminder_message TEXT NOT NULL DEFAULT '',scale_type TEXT NOT NULL DEFAULT 'custom',daily_times TEXT NOT NULL DEFAULT '[]',retired_labels TEXT NOT NULL DEFAULT '[]',selection_mode TEXT NOT NULL DEFAULT 'ONE',missed_reminders INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE tracker_multi_entries(tracker_id INTEGER NOT NULL,day TEXT NOT NULL,time TEXT NOT NULL,item_index INTEGER NOT NULL,recorded_at TEXT NOT NULL,PRIMARY KEY(tracker_id,day,time,item_index),FOREIGN KEY(tracker_id) REFERENCES trackers(id) ON DELETE CASCADE)")
        db.execSQL("CREATE TABLE entries(tracker_id INTEGER NOT NULL,day TEXT NOT NULL,score INTEGER NOT NULL CHECK(score BETWEEN 1 AND 11),PRIMARY KEY(tracker_id,day),FOREIGN KEY(tracker_id) REFERENCES trackers(id) ON DELETE CASCADE)")
        db.execSQL("CREATE TABLE tracker_item_names(tracker_id INTEGER NOT NULL,item_index INTEGER NOT NULL,name TEXT NOT NULL,PRIMARY KEY(tracker_id,item_index),FOREIGN KEY(tracker_id) REFERENCES trackers(id) ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_day ON entries(day)")
        createGroupsTables(db)
        createCourseTables(db)
        createDailySlotTables(db)
        createDailyScheduleTables(db)
        createMeasurementTables(db)
        createSyncTables(db)
    }
    private fun createCourseTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS fixed_courses(tracker_id INTEGER PRIMARY KEY,plan TEXT NOT NULL,FOREIGN KEY(tracker_id) REFERENCES trackers(id) ON DELETE CASCADE)")
        db.execSQL("CREATE TABLE IF NOT EXISTS course_records(tracker_id INTEGER NOT NULL,day TEXT NOT NULL,slot INTEGER NOT NULL CHECK(slot BETWEEN 0 AND 3),status TEXT NOT NULL CHECK(status IN ('TAKEN','NOT_TAKEN','SKIPPED')),recorded_at TEXT NOT NULL,PRIMARY KEY(tracker_id,day,slot),FOREIGN KEY(tracker_id) REFERENCES trackers(id) ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_course_records_day ON course_records(day)")
    }
    private fun createDailySlotTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS daily_slot_scores(tracker_id INTEGER NOT NULL,day TEXT NOT NULL,slot INTEGER NOT NULL CHECK(slot BETWEEN 1 AND 3),score INTEGER NOT NULL CHECK(score BETWEEN 1 AND 11),PRIMARY KEY(tracker_id,day,slot),FOREIGN KEY(tracker_id) REFERENCES trackers(id) ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_daily_slot_scores_day ON daily_slot_scores(day)")
    }
    private fun createDailyScheduleTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS tracker_schedule_history(tracker_id INTEGER NOT NULL,effective_day TEXT NOT NULL,schedule TEXT NOT NULL,times_json TEXT NOT NULL,PRIMARY KEY(tracker_id,effective_day),FOREIGN KEY(tracker_id) REFERENCES trackers(id) ON DELETE CASCADE)")
        // Actual scheduled time, not a mutable quadrant index, identifies a record.
        db.execSQL("CREATE TABLE IF NOT EXISTS daily_timed_scores(tracker_id INTEGER NOT NULL,day TEXT NOT NULL,time TEXT NOT NULL,score INTEGER NOT NULL CHECK(score BETWEEN 1 AND 11),recorded_at TEXT NOT NULL DEFAULT '',PRIMARY KEY(tracker_id,day,time),FOREIGN KEY(tracker_id) REFERENCES trackers(id) ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_daily_timed_day ON daily_timed_scores(day)")
    }
    private fun createSyncTables(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_local_identity(id INTEGER PRIMARY KEY CHECK(id=1),user_uuid TEXT NOT NULL,installation_uuid TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_connections(connection_uuid TEXT PRIMARY KEY,provider TEXT NOT NULL,server_url TEXT NOT NULL,form_id TEXT NOT NULL,form_version TEXT NOT NULL,compatible INTEGER NOT NULL DEFAULT 0,created_at TEXT NOT NULL,removed_at TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_enrolments(enrolment_uuid TEXT PRIMARY KEY,connection_uuid TEXT NOT NULL,user_uuid TEXT NOT NULL,installation_uuid TEXT NOT NULL,participant_id TEXT NOT NULL,study_id TEXT NOT NULL,consent_scope TEXT NOT NULL,consent_granted_at TEXT NOT NULL,active INTEGER NOT NULL DEFAULT 1,global_sharing INTEGER NOT NULL DEFAULT 0,FOREIGN KEY(connection_uuid) REFERENCES sync_connections(connection_uuid))")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_tracker_permissions(tracker_uuid TEXT PRIMARY KEY,sharing_enabled INTEGER NOT NULL DEFAULT 0,updated_at TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_record_heads(record_uuid TEXT PRIMARY KEY,revision INTEGER NOT NULL CHECK(revision>0),updated_at TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_missed_occurrences(record_uuid TEXT PRIMARY KEY,tracker_uuid TEXT NOT NULL,day TEXT NOT NULL,scheduled_time TEXT NOT NULL,created_at TEXT NOT NULL,resolved_at TEXT)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_sync_missed_day ON sync_missed_occurrences(day,resolved_at)")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_outbox(event_uuid TEXT PRIMARY KEY,record_uuid TEXT,tracker_uuid TEXT,record_type TEXT NOT NULL,consent_scope TEXT,payload TEXT NOT NULL,connection_uuid TEXT NOT NULL,enrolment_uuid TEXT NOT NULL,state TEXT NOT NULL,attempts INTEGER NOT NULL DEFAULT 0,next_attempt_at TEXT,last_error TEXT,created_at TEXT NOT NULL,updated_at TEXT NOT NULL,FOREIGN KEY(connection_uuid) REFERENCES sync_connections(connection_uuid),FOREIGN KEY(enrolment_uuid) REFERENCES sync_enrolments(enrolment_uuid))")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_sync_outbox_ready ON sync_outbox(state,next_attempt_at,created_at)")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_audit_events(event_uuid TEXT PRIMARY KEY,event_type TEXT NOT NULL,tracker_uuid TEXT,scope TEXT,connection_uuid TEXT,enrolment_uuid TEXT,created_at TEXT NOT NULL,delivered INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_sync_audit_created ON sync_audit_events(created_at)")
    }
    override fun onConfigure(db:SQLiteDatabase) { super.onConfigure(db); db.setForeignKeyConstraintsEnabled(true) }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int) {
        if(oldVersion < 18) {
            createMeasurementTables(db)
            createGroupsTables(db)
            val columns=mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(measure_trackers)",null).use { c ->
                while(c.moveToNext()) columns.add(c.getString(1))
            }
            val additions=listOf(
                "scheduled" to "INTEGER NOT NULL DEFAULT 0",
                "recording_schedule" to "TEXT NOT NULL DEFAULT 'daily'",
                "daily_times" to "TEXT NOT NULL DEFAULT '[\"20:00\"]'",
                "reminder" to "INTEGER NOT NULL DEFAULT 0",
                "paused" to "INTEGER NOT NULL DEFAULT 0",
                "reminder_message" to "TEXT NOT NULL DEFAULT ''",
                "allow_past" to "INTEGER NOT NULL DEFAULT 1",
                "allow_future" to "INTEGER NOT NULL DEFAULT 0"
            )
            additions.forEach { (column, type) ->
                if(column !in columns) db.execSQL("ALTER TABLE measure_trackers ADD COLUMN $column $type")
            }
        }

        if(oldVersion < 3) {
            db.execSQL("ALTER TABLE trackers ADD COLUMN uuid TEXT")
            db.rawQuery("SELECT id FROM trackers",null).use { cursor ->
                while(cursor.moveToNext()) db.execSQL("UPDATE trackers SET uuid=? WHERE id=?",arrayOf(UUID.randomUUID().toString(),cursor.getLong(0)))
            }
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_tracker_uuid ON trackers(uuid)")
        }
        if (oldVersion < 4) {
            // Existing scoring values are unchanged. Expand the SQLite constraint
            // to accommodate an eleven-point 0–10 scale (stored as scores 1–11).
            db.execSQL("CREATE TABLE entries_v4(tracker_id INTEGER NOT NULL,day TEXT NOT NULL,score INTEGER NOT NULL CHECK(score BETWEEN 1 AND 11),PRIMARY KEY(tracker_id,day),FOREIGN KEY(tracker_id) REFERENCES trackers(id) ON DELETE CASCADE)")
            db.execSQL("INSERT INTO entries_v4(tracker_id,day,score) SELECT tracker_id,day,score FROM entries")
            db.execSQL("DROP TABLE entries")
            db.execSQL("ALTER TABLE entries_v4 RENAME TO entries")
        }
        if (oldVersion < 5) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_day ON entries(day)")
        }
        if (oldVersion < 6) {
            db.execSQL("ALTER TABLE trackers ADD COLUMN allow_past INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE trackers ADD COLUMN allow_future INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 7) createGroupsTables(db)
        if (oldVersion < 8) db.execSQL("ALTER TABLE trackers ADD COLUMN schedule TEXT NOT NULL DEFAULT 'daily'")
        if (oldVersion < 9) db.execSQL("ALTER TABLE trackers ADD COLUMN paused INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 10) {
            db.execSQL("ALTER TABLE trackers ADD COLUMN reminder_message TEXT NOT NULL DEFAULT ''")
            // Protect upgrades from the old schema and from already-added fields.
            val columns = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(tracker_groups)", null).use { cursor ->
                while (cursor.moveToNext()) columns += cursor.getString(1)
            }
            if ("paused" !in columns)
                db.execSQL("ALTER TABLE tracker_groups ADD COLUMN paused INTEGER NOT NULL DEFAULT 0")
            if ("reminder_message" !in columns)
                db.execSQL("ALTER TABLE tracker_groups ADD COLUMN reminder_message TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 11) {
            db.execSQL("ALTER TABLE trackers ADD COLUMN scale_type TEXT NOT NULL DEFAULT 'custom'")
            // Existing eleven-choice 0..10 trackers already store 1..11. Never rewrite entries.
            val zeroToTen = JSONArray(ScaleSemantics.zeroToTenLabels).toString()
            val likert = JSONArray(ScaleSemantics.likertLabels).toString()
            db.execSQL("UPDATE trackers SET scale_type=? WHERE labels=?", arrayOf(ScaleSemantics.ZERO_TO_TEN, zeroToTen))
            db.execSQL("UPDATE trackers SET scale_type=? WHERE labels=?", arrayOf(ScaleSemantics.LIKERT, likert))
        }
        if (oldVersion < 12) {
            // Upgrade-safe even if createGroupsTables() was invoked earlier in this upgrade.
            val columns = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(tracker_groups)", null).use { c ->
                while (c.moveToNext()) columns += c.getString(1)
            }
            if ("reminder_slots" !in columns)
                db.execSQL("ALTER TABLE tracker_groups ADD COLUMN reminder_slots TEXT NOT NULL DEFAULT '[]'")
            if ("multiple_reminders" !in columns)
                db.execSQL("ALTER TABLE tracker_groups ADD COLUMN multiple_reminders INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 13) createCourseTables(db)
        if (oldVersion < 14) {
            db.execSQL("ALTER TABLE trackers ADD COLUMN daily_times TEXT NOT NULL DEFAULT '[]'")
            createDailySlotTables(db)
        }
        if (oldVersion < 15) {
            createDailyScheduleTables(db)
            // On upgrade, the only known old schedule applies to all legacy dates.
            // Earlier versions prevented deleting or changing recorded slot times.
            db.rawQuery("SELECT id,schedule,hour,minute,daily_times FROM trackers",null).use { c ->
                while (c.moveToNext()) {
                    val id=c.getLong(0)
                    val times=JSONArray(c.getString(4)).let { a ->
                        if(a.length()==0) listOf(LocalTime.of(c.getInt(2),c.getInt(3)))
                        else (0 until a.length()).map { LocalTime.parse(a.getString(it)) }
                    }
                    db.execSQL("INSERT INTO tracker_schedule_history VALUES(?,?,?,?)",
                        arrayOf(id,"0001-01-01",c.getString(1),JSONArray(times.map { it.toString() }).toString()))
                    db.rawQuery("SELECT day,score FROM entries WHERE tracker_id=?",arrayOf(id.toString())).use { rows ->
                        while(rows.moveToNext()) db.execSQL(
                            "INSERT INTO daily_timed_scores(tracker_id,day,time,score) VALUES(?,?,?,?)",
                            arrayOf(id,rows.getString(0),times.first().toString(),rows.getInt(1)))
                    }
                    db.rawQuery("SELECT day,slot,score FROM daily_slot_scores WHERE tracker_id=?",arrayOf(id.toString())).use { rows ->
                        while(rows.moveToNext()) {
                            val slot=rows.getInt(1)
                            require(slot in times.indices) { "Legacy recorded slot is outside its time list" }
                            db.execSQL("INSERT INTO daily_timed_scores(tracker_id,day,time,score) VALUES(?,?,?,?)",
                                arrayOf(id,rows.getString(0),times[slot].toString(),rows.getInt(2)))
                        }
                    }
                }
            }
        }

        if(oldVersion < 16) createMeasurementTables(db)
        // v15 or earlier creates the v17-shaped table above; only an existing v16
        // measurement table needs ALTER TABLE (otherwise we'd add the column twice).
        if(oldVersion == 16) db.execSQL("ALTER TABLE measure_trackers ADD COLUMN chart_style TEXT NOT NULL DEFAULT 'Line'")
        if (oldVersion < 19) {
            createMeasurementTables(db)
            val eventColumns = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(measure_events)", null).use { c -> while (c.moveToNext()) eventColumns += c.getString(1) }
            if ("item_id" !in eventColumns) db.execSQL("ALTER TABLE measure_events ADD COLUMN item_id TEXT")
            if ("item_name" !in eventColumns) db.execSQL("ALTER TABLE measure_events ADD COLUMN item_name TEXT")
            db.rawQuery("SELECT id,uuid,name,scheduled,recording_schedule,daily_times,reminder FROM measure_trackers", null).use { c ->
                while (c.moveToNext()) {
                    val trackerId=c.getLong(0)
                    db.rawQuery("SELECT 1 FROM measure_items WHERE tracker_id=? LIMIT 1", arrayOf(trackerId.toString())).use { existing ->
                        if (!existing.moveToFirst()) db.execSQL(
                            "INSERT INTO measure_items(id,tracker_id,name,effective_from,retired_on,schedule,times,reminder) VALUES(?,?,?,?,?,?,?,?)",
                            arrayOf(UUID.nameUUIDFromBytes(("legacy:"+c.getString(1)).toByteArray()).toString(), trackerId, c.getString(2),
                                "0001-01-01", null, c.getString(4), c.getString(5), c.getInt(6)))
                    }
                }
            }
            db.execSQL("UPDATE measure_events SET item_name=(SELECT name FROM measure_items WHERE measure_items.tracker_id=measure_events.tracker_id LIMIT 1) WHERE item_name IS NULL")
        }
        if (oldVersion < 20) {
            val trackerColumns=mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(trackers)",null).use { c -> while(c.moveToNext()) trackerColumns += c.getString(1) }
            if ("retired_labels" !in trackerColumns)
                db.execSQL("ALTER TABLE trackers ADD COLUMN retired_labels TEXT NOT NULL DEFAULT '[]'")
        }
        if (oldVersion < 21) {
            db.execSQL("CREATE TABLE IF NOT EXISTS tracker_item_names(tracker_id INTEGER NOT NULL,item_index INTEGER NOT NULL,name TEXT NOT NULL,PRIMARY KEY(tracker_id,item_index),FOREIGN KEY(tracker_id) REFERENCES trackers(id) ON DELETE CASCADE)")
            db.rawQuery("SELECT id,labels FROM trackers",null).use { c ->
                while (c.moveToNext()) {
                    val labels=JSONArray(c.getString(1))
                    for (i in 0 until labels.length()) db.execSQL(
                        "INSERT OR IGNORE INTO tracker_item_names(tracker_id,item_index,name) VALUES(?,?,?)",
                        arrayOf(c.getLong(0),i,labels.getString(i)))
                }
            }
        }
        if (oldVersion < 22) {
            val trackerColumns=mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(trackers)",null).use { c -> while(c.moveToNext()) trackerColumns += c.getString(1) }
            if ("selection_mode" !in trackerColumns)
                db.execSQL("ALTER TABLE trackers ADD COLUMN selection_mode TEXT NOT NULL DEFAULT 'ONE'")
            db.execSQL("CREATE TABLE IF NOT EXISTS tracker_multi_entries(tracker_id INTEGER NOT NULL,day TEXT NOT NULL,time TEXT NOT NULL,item_index INTEGER NOT NULL,recorded_at TEXT NOT NULL,PRIMARY KEY(tracker_id,day,time,item_index),FOREIGN KEY(tracker_id) REFERENCES trackers(id) ON DELETE CASCADE)")
            val measureTrackerColumns=mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(measure_trackers)",null).use { c -> while(c.moveToNext()) measureTrackerColumns += c.getString(1) }
            if ("selection_mode" !in measureTrackerColumns)
                db.execSQL("ALTER TABLE measure_trackers ADD COLUMN selection_mode TEXT NOT NULL DEFAULT 'ONE'")
            val eventColumns=mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(measure_events)",null).use { c -> while(c.moveToNext()) eventColumns += c.getString(1) }
            if ("item_ids" !in eventColumns)
                db.execSQL("ALTER TABLE measure_events ADD COLUMN item_ids TEXT NOT NULL DEFAULT '[]'")
        }
        if (oldVersion < 24) createSyncTables(db)
        else if (oldVersion < 25) db.execSQL("ALTER TABLE sync_outbox ADD COLUMN tracker_uuid TEXT")
        if (oldVersion >= 24 && oldVersion < 26) db.execSQL("ALTER TABLE sync_outbox ADD COLUMN consent_scope TEXT")
        if (oldVersion < 27) {
            db.execSQL("CREATE TABLE IF NOT EXISTS sync_missed_occurrences(record_uuid TEXT PRIMARY KEY,tracker_uuid TEXT NOT NULL,day TEXT NOT NULL,scheduled_time TEXT NOT NULL,created_at TEXT NOT NULL,resolved_at TEXT)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_sync_missed_day ON sync_missed_occurrences(day,resolved_at)")
        }
        if (oldVersion < 28) {
            db.execSQL("ALTER TABLE trackers ADD COLUMN missed_reminders INTEGER NOT NULL DEFAULT 0")
            // Preserve the old behaviour for existing scheduled reminders while
            // allowing users to turn missed-entry alerts off independently.
            db.execSQL("UPDATE trackers SET missed_reminders=reminder")
        }
    }
    fun trackers():List<Tracker> {
        val names=mutableMapOf<Long,MutableMap<Int,String>>()
        readableDatabase.rawQuery("SELECT tracker_id,item_index,name FROM tracker_item_names",null).use { c ->
            while(c.moveToNext()) names.getOrPut(c.getLong(0)){mutableMapOf()}[c.getInt(1)]=c.getString(2)
        }
        val result=mutableListOf<Tracker>(); readableDatabase.rawQuery("SELECT id,name,labels,palette,hour,minute,reminder,uuid,allow_past,allow_future,schedule,paused,reminder_message,scale_type,EXISTS(SELECT 1 FROM fixed_courses WHERE tracker_id=trackers.id),daily_times,retired_labels,selection_mode,missed_reminders FROM trackers ORDER BY id",null).use { c -> while(c.moveToNext()) { val a=JSONArray(c.getString(2)); val retired=JSONArray(c.getString(16)); val labels=(0 until a.length()).map { a.getString(it) }; result+=Tracker(c.getLong(0),c.getString(1),labels,c.getInt(3),c.getInt(4),c.getInt(5),c.getInt(6)==1,c.getString(7),c.getInt(8)==1,c.getInt(9)==1,RecordingSchedule.decode(c.getString(10)),c.getInt(11)!=0,c.getString(12),c.getString(13),c.getInt(14)!=0,(0 until JSONArray(c.getString(15)).length()).map { i ->
            LocalTime.parse(JSONArray(c.getString(15)).getString(i)) }, retiredLabelIndices=(0 until retired.length()).map { retired.getInt(it) }.toSet(), itemNames=labels.indices.map { names[c.getLong(0)]?.get(it) ?: labels[it] }, selectionMode=runCatching { SelectionMode.valueOf(c.getString(17)) }.getOrDefault(SelectionMode.ONE), missedReminders=c.getInt(18)!=0) } };return result.map { it.copy(scheduleHistory = dailyScheduleHistory(it.id)) } }
    fun save(t: Tracker): Long {
        require(ScaleSemantics.valid(t.scaleType,t.labels)) { "Scale type and labels do not match" }
        require(t.name.isNotBlank() && t.name.length <= 200 && t.labels.size in 2..11 &&
            t.labels.all(String::isNotBlank) && t.palette in Palettes.names.indices &&
            t.hour in 0..23 && t.minute in 0..59)
        t.schedule.validate()
        DailySlotRules.validate(t.recordingTimes())
        require(t.dailyTimes.isEmpty() || t.dailyTimes.first() == LocalTime.of(t.hour,t.minute)) {
            "First time must match reminder time"
        }
        require(!t.hasCourse || t.dailyTimes.isEmpty()) { "Fixed courses have their own schedule" }
        val previous=if(t.id==0L) null else trackers().firstOrNull {it.id==t.id}
        require(t.id==0L || previous != null) { "Unknown tracker" }
        require(previous == null || previous.uuid == t.uuid) { "Tracker identity cannot change" }
        require(TrackerNameRules.isUnique(t.name,trackers().map{it.id to it.name},t.id)) {
            "A tracker with this name already exists"
        }
        require(t.reminderMessage.length <= 240) { "Notification message too long" }
        val recorded = if (previous == null) emptyList() else timedObservations(t.id)
        val recordedMulti = if (previous == null) emptyList() else multiSelectionObservations(t.id)
        val hasRecorded = recorded.isNotEmpty() || recordedMulti.isNotEmpty()
        require(t.selectionMode != SelectionMode.MULTIPLE || !t.hasMultipleDailyTimes()) {
            "Multiple selection is supported only for trackers with one daily time"
        }
        require(t.retiredLabelIndices.all { it in t.labels.indices }) { "Invalid retired tracked item" }
        require(t.retiredLabelIndices.size < t.labels.size) { "Keep at least one active tracked item" }
        require(t.itemNames.size == t.labels.size && t.itemNames.all { it.isNotBlank() && it.length <= 120 }) {
            "Enter a name for every tracked item"
        }
        if (hasRecorded && previous != null) {
            require(previous.scaleType == t.scaleType && t.labels.size >= previous.labels.size &&
                t.labels.take(previous.labels.size) == previous.labels) {
                "Existing tracked items are historical facts. Append new items or retire old ones instead of renaming them."
            }
        }
        // Group reminder coverage is a warning in the editor, not a prohibition on
        // changing a real-life schedule. Unmatched group-owned times remain silent.
        val values=android.content.ContentValues().apply {
            put("name",t.name);put("labels",JSONArray(t.labels).toString());put("palette",t.palette)
            put("hour",t.hour);put("minute",t.minute);put("reminder",if(t.reminder)1 else 0)
            put("uuid",t.uuid);put("allow_past",if(t.allowPastEntries)1 else 0)
            put("allow_future",if(t.allowFutureEntries)1 else 0);put("schedule",t.schedule.encode())
            put("paused",if(t.paused)1 else 0);put("reminder_message",t.reminderMessage.trim())
            put("scale_type",t.scaleType)
            put("daily_times",JSONArray(t.dailyTimes.map{it.toString()}).toString())
            put("retired_labels",JSONArray(t.retiredLabelIndices.sorted()).toString())
            put("selection_mode",t.selectionMode.name)
            put("missed_reminders",if(t.missedReminders)1 else 0)
        }
        val db=writableDatabase
        val outerTransaction=db.inTransaction()
        if(!outerTransaction) db.beginTransaction()
        try {
            val id=if(t.id==0L) db.insertOrThrow("trackers",null,values) else {
                require(db.update("trackers",values,"id=?",arrayOf(t.id.toString()))==1)
                t.id
            }
            t.itemNames.forEachIndexed { index, itemName ->
                db.insertWithOnConflict("tracker_item_names",null,android.content.ContentValues().apply {
                    put("tracker_id",id);put("item_index",index);put("name",itemName.trim())
                },android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
            }
            if (t.id == 0L) {
                db.execSQL("INSERT INTO tracker_schedule_history VALUES(?,?,?,?)",
                    arrayOf(id,"0001-01-01",t.schedule.encode(),
                        JSONArray(t.recordingTimes().map { it.toString() }).toString()))
            } else if (previous != null &&
                (previous.schedule != t.schedule || previous.recordingTimes() != t.recordingTimes())) {
                // Today's ad-hoc change replaces today's definition; prior days stay intact.
                db.execSQL("INSERT OR REPLACE INTO tracker_schedule_history VALUES(?,?,?,?)",
                    arrayOf(id,AppDay.now().toString(),t.schedule.encode(),
                        JSONArray(t.recordingTimes().map { it.toString() }).toString()))
            }
            if (previous != null && previous.selectionMode != t.selectionMode) {
                // Keep the old representation usable when the user changes the
                // interaction mode. A single score becomes its corresponding
                // selected item; multiple selections collapse deterministically
                // to the lowest item when returning to single-select.
                if (t.selectionMode == SelectionMode.MULTIPLE) {
                    recorded.forEach { observation ->
                        val index = observation.score - 1
                        if (index in t.labels.indices && index !in t.retiredLabelIndices) {
                            db.insertWithOnConflict("tracker_multi_entries",null,android.content.ContentValues().apply {
                                put("tracker_id",id);put("day",observation.date.toString());put("time",observation.time.toString())
                                put("item_index",index);put("recorded_at",observation.recordedAt.ifEmpty { java.time.Instant.now().toString() })
                            },android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE)
                        }
                    }
                    db.delete("daily_timed_scores", "tracker_id=?", arrayOf(id.toString()))
                } else {
                    db.rawQuery("SELECT day,time,MIN(item_index) FROM tracker_multi_entries WHERE tracker_id=? GROUP BY day,time",
                        arrayOf(id.toString())).use { c ->
                        while (c.moveToNext()) {
                            db.execSQL("INSERT OR REPLACE INTO daily_timed_scores(tracker_id,day,time,score,recorded_at) VALUES(?,?,?,?,?)",
                                arrayOf(id,c.getString(0),c.getString(1),c.getInt(2)+1,java.time.Instant.now().toString()))
                        }
                    }
                    db.delete("tracker_multi_entries", "tracker_id=?", arrayOf(id.toString()))
                }
            }
            if(!outerTransaction) db.setTransactionSuccessful()
            return id
        } finally {if(!outerTransaction) db.endTransaction()}
    }
    fun delete(id:Long) { writableDatabase.beginTransaction();try { writableDatabase.delete("entries","tracker_id=?",arrayOf(id.toString()));writableDatabase.delete("trackers","id=?",arrayOf(id.toString()));writableDatabase.delete("tracker_groups", "NOT EXISTS (SELECT 1 FROM group_members WHERE group_members.group_id=tracker_groups.id) " +
                "AND NOT EXISTS (SELECT 1 FROM group_measure_members WHERE group_measure_members.group_id=tracker_groups.id)", null);pruneGroupSlotsAfterTrackerDeletion();writableDatabase.setTransactionSuccessful() }finally {writableDatabase.endTransaction()} }
    /** Atomic bulk deletion: removes selected trackers, their entries and group memberships.
     * Other group members and their scores remain untouched. Empty groups are removed.
     */
    fun deleteTrackers(ids: Set<Long>): Int {
        require(ids.isNotEmpty()) { "Select trackers to delete" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = trackers().map { it.id }.toSet()
            require(ids.all { it in existing }) { "A selected tracker no longer exists" }
            ids.forEach { id ->
                db.delete("trackers", "id=?", arrayOf(id.toString()))
            }
            db.execSQL("DELETE FROM tracker_groups WHERE NOT EXISTS " +
                "(SELECT 1 FROM group_members WHERE group_members.group_id=tracker_groups.id) " +
                "AND NOT EXISTS (SELECT 1 FROM group_measure_members WHERE group_measure_members.group_id=tracker_groups.id)")
            pruneGroupSlotsAfterTrackerDeletion()
            db.setTransactionSuccessful()
            return ids.size
        } finally { db.endTransaction() }
    }

    /** One indexed date lookup for the Today screen, regardless of tracker count/history size. */
    fun scoresOn(day: LocalDate): Map<Long, Int> {
        val out = mutableMapOf<Long, Int>()
        trackers().filterNot { it.hasCourse }.forEach { t ->
            timedObservations(t.id).firstOrNull { it.date==day && it.time==t.timesOn(day).first() }
                ?.let { out[t.id] = it.score }
        }
        return out
    }
    /** One bounded query for all of a group's observations in the visible month. */
    fun entriesForMonth(trackerIds: List<Long>, month: java.time.YearMonth): Map<Long, Map<LocalDate, Int>> =
        trackerIds.associateWith { id -> entries(id).filterKeys { java.time.YearMonth.from(it)==month } }

    fun entries(id: Long): Map<LocalDate, Int> {
        val tracker=trackers().firstOrNull { it.id == id } ?: return emptyMap()
        return timedObservations(id).filter { it.time == tracker.timesOn(it.date).first() }
            .associate { it.date to it.score }
    }

    fun score(id: Long, day: LocalDate, value: Int?, fromImport: Boolean = false) {
        val tracker=trackers().firstOrNull { it.id==id } ?: error("Unknown tracker")
        require(tracker.selectionMode == SelectionMode.ONE) { "Use multi-select entry for this tracker" }
        if (!fromImport) {
            require(!tracker.hasCourse) { "Use the course schedule to record individual occurrences" }
            require(!tracker.paused) { "Resume this tracker before recording entries" }
            require(dateEntryAllowed(day,AppDay.now(),tracker.allowPastEntries,tracker.allowFutureEntries)) {
                "Entry is disabled for this date in tracker settings"
            }
        }
        require(value == null || (value in 1..tracker.labels.size && (value - 1) !in tracker.retiredLabelIndices)) {
            "That tracked item is retired; restore it in Edit to record it again"
        }
        putTimedObservation(id,day,tracker.timesOn(day).first(),value)
    }

    fun selectedItemsOn(id: Long, day: LocalDate): Set<Int> {
        val tracker=trackers().firstOrNull { it.id==id } ?: return emptySet()
        if (tracker.selectionMode == SelectionMode.ONE)
            return entries(id)[day]?.minus(1)?.let { setOf(it) } ?: emptySet()
        return selectedItemsAt(id,day,tracker.timesOn(day).first())
    }

    fun selectedItemsAt(id: Long, day: LocalDate, time: LocalTime): Set<Int> {
        return buildSet {
            readableDatabase.rawQuery("SELECT item_index FROM tracker_multi_entries WHERE tracker_id=? AND day=? AND time=?",
                arrayOf(id.toString(),day.toString(),time.toString())).use { c -> while(c.moveToNext()) add(c.getInt(0)) }
        }
    }

    fun selectedItemsByDay(id: Long): Map<LocalDate, Set<Int>> {
        val tracker=trackers().firstOrNull { it.id==id } ?: return emptyMap()
        if (tracker.selectionMode == SelectionMode.ONE)
            return entries(id).mapValues { setOf(it.value - 1) }
        val out=mutableMapOf<LocalDate,MutableSet<Int>>()
        readableDatabase.rawQuery("SELECT day,item_index FROM tracker_multi_entries WHERE tracker_id=? ORDER BY day,item_index",
            arrayOf(id.toString())).use { c -> while(c.moveToNext())
            out.getOrPut(LocalDate.parse(c.getString(0))) { mutableSetOf() }.add(c.getInt(1))
        }
        return out.mapValues { it.value.toSet() }
    }

    fun setSelectedItems(id: Long, day: LocalDate, selected: Set<Int>) {
        val tracker=trackers().firstOrNull { it.id==id } ?: error("Unknown tracker")
        setSelectedItems(id,day,tracker.timesOn(day).first(),selected)
    }

    fun setSelectedItems(id: Long, day: LocalDate, time: LocalTime, selected: Set<Int>) {
        val tracker=trackers().firstOrNull { it.id==id } ?: error("Unknown tracker")
        require(tracker.selectionMode == SelectionMode.MULTIPLE) { "Tracker is set to select multiple items" }
        require(!tracker.hasCourse) { "This is a fixed course, not a multi-select tracker" }
        require(!tracker.paused) { "Resume this tracker before recording entries" }
        require(dateEntryAllowed(day,AppDay.now(),tracker.allowPastEntries,tracker.allowFutureEntries)) {
            "Entry is disabled for this date in tracker settings"
        }
        require(time in tracker.timesOn(day)) { "Unscheduled daily time" }
        require(selected.size <= SelectionMode.MAX_ITEMS_PER_OCCURRENCE) { "Select up to ${SelectionMode.MAX_ITEMS_PER_OCCURRENCE} items per occurrence" }
        require(selected.all { it in tracker.labels.indices && it !in tracker.retiredLabelIndices }) { "Invalid tracked item" }
        val db=writableDatabase
        val owner = !db.inTransaction()
        if (owner) db.beginTransaction()
        try {
            db.delete("tracker_multi_entries","tracker_id=? AND day=? AND time=?",arrayOf(id.toString(),day.toString(),time.toString()))
            selected.forEach { index -> db.insertOrThrow("tracker_multi_entries",null,android.content.ContentValues().apply {
                put("tracker_id",id);put("day",day.toString());put("time",time.toString());put("item_index",index);put("recorded_at",java.time.Instant.now().toString())
            }) }
            if (owner) db.setTransactionSuccessful()
        } finally { if (owner) db.endTransaction() }
    }
    fun backup():String {
        val root = JSONObject().put("format", "everydayta-v12").put("measurements",measurementBackup())
        val arr = JSONArray()
        val allTrackers = trackers()
        allTrackers.forEach { t ->
            val o=JSONObject().put("name",t.name).put("uuid",t.uuid)
                .put("labels",JSONArray(t.labels)).put("palette",t.palette)
                .put("itemNames",JSONArray(t.itemNames))
                .put("selectionMode",t.selectionMode.name)
                .put("hour",t.hour).put("minute",t.minute).put("reminder",t.reminder)
                .put("missedReminders",t.missedReminders)
                .put("allowPastEntries",t.allowPastEntries).put("allowFutureEntries",t.allowFutureEntries)
                .put("schedule",t.schedule.encode()).put("paused",t.paused)
                .put("reminderMessage",t.reminderMessage).put("scaleType",t.scaleType)
                .put("retiredLabelIndices",JSONArray(t.retiredLabelIndices.sorted()))
                .put("dailyTimes",JSONArray(t.dailyTimes.map { it.toString() }))
                .put("scheduleHistory",JSONArray().apply {
                    t.scheduleHistory.forEach { version -> put(JSONObject()
                        .put("effectiveFrom",version.effectiveFrom.toString())
                        .put("schedule",version.schedule.encode())
                        .put("times",JSONArray(version.times.map { it.toString() }))) }
                })
                .put("timedEntries",JSONArray().apply {
                    timedObservations(t.id).forEach { row -> put(JSONObject()
                        .put("day",row.date.toString()).put("time",row.time.toString())
                        .put("score",row.score).put("recordedAt",row.recordedAt)) }
                })
                .put("multiEntries",JSONArray().apply {
                    multiSelectionObservations(t.id).forEach { row -> put(JSONObject()
                        .put("day",row.date.toString()).put("time",row.time.toString())
                        .put("itemIndex",row.itemIndex).put("recordedAt",row.recordedAt)) }
                })
                // Kept only as a legacy-compatible field. v11's authoritative
                // records are timedEntries; current slots cannot encode old revisions.
                .put("slotEntries",JSONArray())
            val e=JSONObject()
            entries(t.id).forEach { (day,score)->e.put(day.toString(),score) }
            o.put("entries",e)
            fixedCourse(t.id)?.let { plan ->
                o.put("course", CourseCodec.encode(plan))
                o.put("doseEntries", JSONArray().apply {
                    courseRecords(t.id).forEach { (key, record) ->
                        put(JSONObject().put("day", key.date.toString()).put("slot",key.slot)
                            .put("status",record.status.name).put("recordedAt",record.recordedAt))
                    }
                })
            }
            arr.put(o)
        }
        val uuidById = allTrackers.associate { it.id to it.uuid }
        val measureUuidById=measureTrackers().associate { it.id to it.uuid }
        val groupArr = JSONArray()
        groups().forEach { group ->
            groupArr.put(JSONObject()
                .put("uuid", group.uuid).put("name", group.name)
                .put("hour", group.hour).put("minute", group.minute)
                .put("reminder", group.reminder)
                .put("paused", group.paused).put("reminderMessage", group.reminderMessage)
                .put("multipleReminders", group.multipleReminders)
                .put("reminderSlots", JSONArray().apply {
                    group.reminderSlots.forEach { slot ->
                        put(JSONObject().put("id", slot.id).put("name", slot.name)
                            .put("hour", slot.hour).put("minute", slot.minute)
                            .put("enabled", slot.enabled).put("message", slot.message)
                            .put("trackerUuids", JSONArray(slot.trackerIds.map { uuidById.getValue(it) }))
                            .put("measureUuids",JSONArray(slot.measureIds.map {measureUuidById.getValue(it)})))
                    }
                })
                .put("trackerUuids", JSONArray(group.trackerIds.map { uuidById.getValue(it) }))
                .put("measureUuids",JSONArray(group.measureIds.map {measureUuidById.getValue(it)})))
        }
        return root.put("trackers",arr).put("groups",groupArr).toString(2)
    }
    /** Parse and validate the complete payload before making any destructive changes. */
    fun validateBackup(json:String) {
        require(json.length<=20_000_000)
        val root=JSONObject(json)
        require(root.getString("format") in listOf("daygrid-v1","daygrid-v2","everydayta-v3","everydayta-v4","everydayta-v5","everydayta-v6","everydayta-v7","everydayta-v8","everydayta-v9","everydayta-v10","everydayta-v11","everydayta-v12"))
        val parsedMeasures=if(root.getString("format")=="everydayta-v12")
            parseMeasurementBackup(root.getJSONArray("measurements")) else emptyList()
        val measureUuids=parsedMeasures.map {it.definition.uuid}.toSet()
        val items=root.getJSONArray("trackers")
        require(items.length()<=500)
        val uuids=mutableSetOf<String>()
        val courseUuids=mutableSetOf<String>()
        val multiUuids=mutableSetOf<String>()
        val names=mutableSetOf<String>()
        var count=0
        for(i in 0 until items.length()){
            val o=items.getJSONObject(i);val labels=o.getJSONArray("labels")
            require(o.getString("name").isNotBlank() && o.getString("name").length<=200 && labels.length() in 2..11)
            require(names.add(TrackerNameRules.key(o.getString("name")))) { "Duplicate tracker name in backup" }
            for(j in 0 until labels.length())require(labels.getString(j).isNotBlank())
            if (o.has("retiredLabelIndices")) {
                val retired=o.getJSONArray("retiredLabelIndices")
                require((0 until retired.length()).all { retired.getInt(it) in 0 until labels.length() })
                require(retired.length() < labels.length()) { "A tracker must retain one active tracked item" }
            }
            if (o.has("itemNames")) require(o.getJSONArray("itemNames").length() == labels.length())
            val selectionMode=runCatching { SelectionMode.valueOf(o.optString("selectionMode", "ONE")) }
                .getOrElse { error("Invalid selection mode") }
            if (selectionMode == SelectionMode.MULTIPLE && root.getString("format") != "daygrid-v1")
                multiUuids += o.getString("uuid")
            if(root.getString("format")!="daygrid-v1") { val uuid=o.getString("uuid"); require(runCatching { UUID.fromString(uuid) }.isSuccess); require(uuids.add(uuid)) { "Duplicate tracker UUID" } }
            require(ScaleSemantics.valid(
                if (o.has("scaleType")) o.getString("scaleType") else ScaleSemantics.inferLegacy(
                    (0 until labels.length()).map { labels.getString(it) }),
                (0 until labels.length()).map { labels.getString(it) })) { "Invalid score-scale metadata" }
            require(o.getInt("palette") in Palettes.names.indices && o.getInt("hour") in 0..23 && o.getInt("minute") in 0..59)
            o.getBoolean("reminder")
            require(!o.has("missedReminders") || o.get("missedReminders") is Boolean)
            if (o.has("schedule")) RecordingSchedule.decode(o.getString("schedule"))
            require(!o.has("paused") || o.get("paused") is Boolean)
            require(!o.has("reminderMessage") || (o.get("reminderMessage") is String && o.getString("reminderMessage").length<=240))
            require(!o.has("allowPastEntries") || o.get("allowPastEntries") is Boolean)
            require(!o.has("allowFutureEntries") || o.get("allowFutureEntries") is Boolean)
            val times = dailyTimesFromBackup(o)
            val slotTimes = DailySlotRules.times(times, o.getInt("hour"), o.getInt("minute"))
            if (slotTimes.size>1) multiUuids += o.getString("uuid")
            parseDailySlotBackup(o,slotTimes,labels.length())
            val multiEntries=parseMultiSelectionBackup(o,labels.length())
            require(multiEntries.isEmpty() || selectionMode == SelectionMode.MULTIPLE) {
                "Multi-select entries require a multi-select tracker"
            }
            require(selectionMode != SelectionMode.MULTIPLE || slotTimes.size == 1) {
                "Multiple selection is supported only for trackers with one daily time"
            }
            count+=multiEntries.size;require(count<=200_000)
            if(root.getString("format") in listOf("everydayta-v11","everydayta-v12")) {
                require(o.has("scheduleHistory") && o.has("timedEntries")) {
                    "Version 11 backup must include schedule history and timed entries"
                }
                val history=parseScheduleHistoryBackup(o)
                val timed=parseTimedBackup(o,labels.length())
                if (history.size > 1 || history.any { it.times.size > 1 }) multiUuids += o.getString("uuid")
                require(history.last().schedule ==
                    if(o.has("schedule")) RecordingSchedule.decode(o.getString("schedule")) else RecordingSchedule.DAILY) {
                    "Current schedule does not match last saved revision"
                }
                require(history.last().times==slotTimes) { "Current times do not match last schedule" }
                require(timed.isEmpty() || o.optJSONObject("course")==null) { "Course cannot contain daily scores" }
            }
            val course = parseCourseBackup(o)
            if (course != null) courseUuids += o.getString("uuid")
            require(course == null || times.isEmpty()) { "Fixed courses cannot define ordinary daily times" }
            require(course == null || o.getJSONObject("entries").length() == 0) { "Course trackers cannot also contain daily scores" }
            val entries=o.getJSONObject("entries");count+=entries.length();require(count<=200_000)
            entries.keys().forEach { key->val day=LocalDate.parse(key);require(day.toString()==key && entries.getInt(key) in 1..labels.length()) }
        }
        if (root.getString("format") in listOf("everydayta-v3", "everydayta-v4", "everydayta-v5", "everydayta-v6", "everydayta-v7", "everydayta-v8", "everydayta-v9", "everydayta-v10","everydayta-v11","everydayta-v12")) {
            val groupItems = root.getJSONArray("groups")
            require(groupItems.length() <= 500) { "Too many groups" }
            val groupUuids = mutableSetOf<String>()
            for (i in 0 until groupItems.length()) {
                val o = groupItems.getJSONObject(i)
                val uuid = o.getString("uuid")
                require(runCatching { UUID.fromString(uuid) }.isSuccess && groupUuids.add(uuid)) { "Invalid or duplicate group UUID" }
                require(o.getString("name").isNotBlank() && o.getString("name").length <= 200)
                require(o.getInt("hour") in 0..23 && o.getInt("minute") in 0..59)
                o.getBoolean("reminder")
                require(!o.has("paused") || o.get("paused") is Boolean)
                require(!o.has("reminderMessage") || (o.get("reminderMessage") is String && o.getString("reminderMessage").length<=240))
                val members = o.getJSONArray("trackerUuids")
                val measurementMembers=o.optJSONArray("measureUuids") ?: JSONArray()
                require(members.length()+measurementMembers.length() in 1..500) { "A group must contain a tracker or measurement" }
                val uniqueMeasureMembers=mutableSetOf<String>()
                for (j in 0 until measurementMembers.length()) {
                    val uuid=measurementMembers.getString(j)
                    require(uuid in measureUuids && uniqueMeasureMembers.add(uuid)) { "Missing or repeated group measurement" }
                }
                val uniqueMembers = mutableSetOf<String>()
                for (j in 0 until members.length()) {
                    val member = members.getString(j)
                    require(member in uuids && uniqueMembers.add(member)) { "Unknown or repeated tracker in group" }
                }
                if (o.has("multipleReminders"))
                    require(o.get("multipleReminders") is Boolean) { "Invalid multipleReminders value" }
                if (o.has("reminderSlots")) {
                    val slots = o.getJSONArray("reminderSlots")
                    require(slots.length() <= 12) { "Too many group reminders" }
                    val slotIds = mutableSetOf<String>()
                    val assigned = mutableSetOf<String>()
                    for (index in 0 until slots.length()) {
                        val slot = slots.getJSONObject(index)
                        val slotId = slot.getString("id")
                        require(slotId.isNotBlank() && slotIds.add(slotId)) { "Duplicate reminder ID" }
                        require(slot.getString("name").isNotBlank() && slot.getString("name").length <= 100)
                        require(slot.getInt("hour") in 0..23 && slot.getInt("minute") in 0..59)
                        slot.getBoolean("enabled")
                        require(slot.optString("message", "").length <= 240)
                        val slotMembers = slot.getJSONArray("trackerUuids")
                        val slotMeasures=slot.optJSONArray("measureUuids") ?: JSONArray()
                        require(slotMembers.length()+slotMeasures.length()>0) { "Empty reminder" }
                        require((0 until slotMeasures.length()).map{slotMeasures.getString(it)}.distinct().size==slotMeasures.length())
                        for(j in 0 until slotMeasures.length())require(slotMeasures.getString(j) in uniqueMeasureMembers)
                        for (k in 0 until slotMembers.length()) {
                            val member = slotMembers.getString(k)
                            require(member in uniqueMembers && (member in courseUuids || member in multiUuids || assigned.add(member))) {
                                "Repeated ordinary tracker or unknown tracker in reminder schedules"
                            }
                        }
                    }
                }
            }
        }
    }
    fun restore(json:String) {
        validateBackup(json)
        require(json.length <= 20_000_000) { "Backup exceeds 20 MB limit" }
        val root=JSONObject(json)
        require(root.getString("format") in listOf("daygrid-v1","daygrid-v2","everydayta-v3","everydayta-v4","everydayta-v5","everydayta-v6","everydayta-v7","everydayta-v8","everydayta-v9","everydayta-v10","everydayta-v11","everydayta-v12")) { "Unsupported backup format" }
        val measurementRestores=if(root.getString("format")=="everydayta-v12")
            parseMeasurementBackup(root.getJSONArray("measurements")) else emptyList()
        val source=root.getJSONArray("trackers")
        require(source.length() <= 500) { "Too many trackers" }
        val parsed=mutableListOf<Pair<Tracker,Map<LocalDate,Int>>>()
        val courseRestores = mutableMapOf<String, Pair<FixedCourse, List<Pair<OccurrenceKey, DoseRecord>>>>()
        val slotRestores = mutableMapOf<String, List<Pair<OccurrenceKey, Int>>>()
        val timedRestores=mutableMapOf<String,Pair<List<DailyScheduleVersion>,List<TimedObservation>>>()
        val multiRestores=mutableMapOf<String,List<MultiSelectionObservation>>()
        val seenUuids=mutableSetOf<String>()
        val seenNames=mutableSetOf<String>()
        var total=0
        for(i in 0 until source.length()) {
            val o=source.getJSONObject(i)
            val labels=o.getJSONArray("labels")
            val itemNames=if(o.has("itemNames")) {
                val raw=o.getJSONArray("itemNames")
                (0 until raw.length()).map { raw.getString(it).trim() }
            } else (0 until labels.length()).map { labels.getString(it).trim() }
            val t=Tracker(0,o.getString("name").trim(),(0 until labels.length()).map {labels.getString(it).trim()},o.getInt("palette"),o.getInt("hour"),o.getInt("minute"),o.getBoolean("reminder"),if(o.has("uuid"))o.getString("uuid") else UUID.randomUUID().toString(),
                if(o.has("allowPastEntries"))o.getBoolean("allowPastEntries") else true,
                if(o.has("allowFutureEntries"))o.getBoolean("allowFutureEntries") else false,
                if(o.has("schedule")) RecordingSchedule.decode(o.getString("schedule")) else RecordingSchedule.DAILY,
                if(o.has("paused")) o.getBoolean("paused") else false,
                if(o.has("reminderMessage")) o.getString("reminderMessage") else "",
                if(o.has("scaleType")) o.getString("scaleType") else ScaleSemantics.inferLegacy(
                    (0 until labels.length()).map { labels.getString(it).trim() }),
                dailyTimes = dailyTimesFromBackup(o), itemNames = itemNames,
                selectionMode = runCatching { SelectionMode.valueOf(o.optString("selectionMode", "ONE")) }.getOrDefault(SelectionMode.ONE),
                missedReminders = o.optBoolean("missedReminders", o.optBoolean("reminder", false)),
                retiredLabelIndices = if (o.has("retiredLabelIndices")) {
                    val retired=o.getJSONArray("retiredLabelIndices")
                    (0 until retired.length()).map { retired.getInt(it) }.toSet()
                } else emptySet())
            require(ScaleSemantics.valid(t.scaleType, t.labels)) { "Invalid scale configuration" }
            require(seenUuids.add(t.uuid)) { "Duplicate tracker UUID" }
            require(seenNames.add(TrackerNameRules.key(t.name))) { "Duplicate tracker name" }
            require(t.name.isNotBlank() && t.name.length<=200 && t.labels.size in 2..11 && t.labels.all{it.isNotBlank()} && t.palette in Palettes.names.indices && t.hour in 0..23 && t.minute in 0..59) { "Invalid tracker at index $i" }
            val e=o.getJSONObject("entries")
            total+=e.length();require(total<=200_000) { "Too many entries" }
            val rows=mutableMapOf<LocalDate,Int>()
            e.keys().forEach { key ->
                val date=LocalDate.parse(key)
                require(date.toString()==key) { "Noncanonical date" }
                val value=e.getInt(key)
                require(value in 1..t.labels.size) { "Invalid score for $key" }
                rows[date]=value
            }
            parseCourseBackup(o)?.let { courseRestores[t.uuid] = it }
            slotRestores[t.uuid] = parseDailySlotBackup(o,t.recordingTimes(),t.labels.size)
            val multiEntries=parseMultiSelectionBackup(o,t.labels.size)
            require(multiEntries.isEmpty() || t.selectionMode == SelectionMode.MULTIPLE) {
                "Multi-select entries require a multi-select tracker"
            }
            require(t.selectionMode != SelectionMode.MULTIPLE || t.recordingTimes().size == 1) {
                "Multiple selection is supported only for trackers with one daily time"
            }
            multiRestores[t.uuid]=multiEntries
            total+=multiEntries.size;require(total<=200_000) { "Too many entries" }
            if(root.getString("format") in listOf("everydayta-v11","everydayta-v12")) {
                timedRestores[t.uuid]=parseScheduleHistoryBackup(o) to parseTimedBackup(o,t.labels.size)
            }
            require(t.uuid !in courseRestores || slotRestores[t.uuid].isNullOrEmpty()) {
                "Course trackers cannot contain daily slot entries"
            }
            require(rows.isEmpty() || t.uuid !in courseRestores) { "Cannot combine daily and course observations" }
            parsed+=t to rows
        }
        val restoredGroups = if (root.getString("format") in listOf("everydayta-v3", "everydayta-v4", "everydayta-v5", "everydayta-v6", "everydayta-v7", "everydayta-v8", "everydayta-v9", "everydayta-v10","everydayta-v11","everydayta-v12")) {
            val array = root.getJSONArray("groups")
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                val members = o.getJSONArray("trackerUuids")
                GroupRestoreSpec(o.getString("uuid"), o.getString("name"),
                    o.getInt("hour"), o.getInt("minute"), o.getBoolean("reminder"),
                    (0 until members.length()).map { members.getString(it) },
                    if (o.has("paused")) o.getBoolean("paused") else false,
                    if (o.has("reminderMessage")) o.getString("reminderMessage") else "",
                    if (o.has("reminderSlots")) {
                        val slots = o.getJSONArray("reminderSlots")
                        (0 until slots.length()).map { index ->
                            val slot = slots.getJSONObject(index)
                            val members = slot.getJSONArray("trackerUuids")
                            GroupRestoreSlot(slot.getString("id"), slot.getString("name"),
                                slot.getInt("hour"), slot.getInt("minute"), slot.getBoolean("enabled"),
                                (0 until members.length()).map { members.getString(it) },
                                slot.optString("message", ""),
                                slot.optJSONArray("measureUuids")?.let {a->(0 until a.length()).map{a.getString(it)}}.orEmpty())
                        }
                    } else emptyList(),
                    if (o.has("multipleReminders")) o.getBoolean("multipleReminders")
                    else o.has("reminderSlots") && o.getJSONArray("reminderSlots").length() > 0,
                    o.optJSONArray("measureUuids")?.let { a -> (0 until a.length()).map {a.getString(it)} }.orEmpty())
            }
        } else emptyList()
        val db=writableDatabase
        db.beginTransaction()
        try {
            // Explicitly remove groups first. Legacy data has no groups.
            db.delete("tracker_groups",null,null)
            db.delete("entries",null,null)
            db.delete("trackers",null,null)
            val restoredIds = mutableMapOf<String, Long>()
            parsed.forEach { (t,rows)->
                val id=save(t)
                restoredIds[t.uuid] = id
                if(t.uuid in timedRestores) {
                    val (versions,observations)=timedRestores.getValue(t.uuid)
                    restoreTimedData(id,versions,observations)
                } else {
                    rows.forEach { (date,value)->score(id,date,value,fromImport = true) }
                    restoreDailySlots(id,slotRestores[t.uuid].orEmpty())
                }
                restoreMultiSelections(id,multiRestores[t.uuid].orEmpty())
                courseRestores[t.uuid]?.let { (plan, records) -> restoreCourse(id, plan, records) }
            }
            restoreMeasurements(measurementRestores)
            val restoredMeasureIds=measureTrackers().associate{it.uuid to it.id}
            restoredGroups.forEach { g ->
                saveGroup(TrackerGroup(0, g.name, g.hour, g.minute, g.reminder,
                    g.trackerUuids.map { restoredIds.getValue(it) }, g.uuid, g.paused, g.reminderMessage,
                    g.slots.map { slot -> GroupReminderSlot(slot.id, slot.name,
                        slot.hour, slot.minute, slot.enabled,
                        slot.memberUuids.map { restoredIds.getValue(it) }, slot.message,
                        slot.measureUuids.map { restoredMeasureIds.getValue(it) }) },g.multipleReminders,
                    g.measureUuids.map {restoredMeasureIds.getValue(it)}),
                    allowIncompleteCourseSchedule = true)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    private data class TidyScoreImport(val tracker: Tracker, val day: LocalDate,
                                       val time: LocalTime, val level: Int, val recordedAt: String,
                                       val multi: Boolean)

    /** CSV imports are deliberately data-only: schedule and tracker metadata
     * must already exist. JSON is required for restoring fixed courses.
     * This parser never flattens four daily observations into one date.
     */
    private fun parseTidyScores(csv: String): List<TidyScoreImport> {
        require(csv.length <= 20_000_000) { "CSV exceeds 20 MB" }
        val records = parseCsv(csv.removePrefix("\uFEFF"))
        require(records.firstOrNull() == TidyCsv.columns) { "Unrecognised tidy CSV header" }
        require(records.size <= 200_001) { "Too many CSV rows" }
        val byUuid = trackers().associateBy { it.uuid }
        val used = mutableSetOf<Triple<String, LocalDate, LocalTime>>()
        val usedMulti = mutableSetOf<Pair<Triple<String, LocalDate, LocalTime>, Int>>()
        return records.drop(1).filter { it.any(String::isNotBlank) }.mapIndexed { index, row ->
            require(row.size == TidyCsv.columns.size) { "CSV row ${index+2}: wrong number of fields" }
            val entryType=row[5]
            require(entryType == "daily_score" || entryType == "multi_score") {
                "CSV import of fixed courses is not supported; use the complete JSON backup"
            }
            val tracker = byUuid[row[0]] ?: error(
                "Unknown tracker UUID on row ${index+2}; restore the JSON backup or create the tracker first")
            require(!tracker.hasCourse &&
                (entryType == "multi_score") == (tracker.selectionMode == SelectionMode.MULTIPLE)) {
                "Tracker identity or type mismatch on row ${index+2}"
            }
            val day = LocalDate.parse(row[2])
            require(day.toString() == row[2]) { "Invalid date on row ${index+2}" }
            val slot = row[3].toIntOrNull() ?: error("Invalid slot on row ${index+2}")
            require(slot in 0..4) { "Invalid slot on row ${index+2}" }
            // Slot is presentation metadata. The time is the observation identity.
            val time=LocalTime.parse(row[4])
            require(time.toString()==row[4]) { "Invalid time on row ${index+2}" }
            val level = row[8].toIntOrNull() ?: error("Invalid level index on row ${index+2}")
            require(level in 1..tracker.labels.size && tracker.scaleType == row[9] &&
                tracker.itemNameAt(level - 1) == row[7] &&
                ScaleSemantics.displayScore(tracker.scaleType,level).toString() == row[6] &&
                row[10].isEmpty() && row[11].isEmpty() &&
                (row[12].isEmpty() || runCatching { java.time.Instant.parse(row[12]) }.isSuccess)) {
                "Score, label or observation type mismatch on row ${index+2}"
            }
            if (entryType == "multi_score") {
                require(usedMulti.add(Triple(tracker.uuid, day, time) to level)) {
                    "Duplicate tracker/date/slot on row ${index+2}"
                }
            } else require(used.add(Triple(tracker.uuid, day, time))) {
                "Duplicate tracker/date/slot on row ${index+2}"
            }
            TidyScoreImport(tracker, day, time, level, row[12], entryType == "multi_score")
        }
    }

    private fun previewTidyScores(csv: String): CsvPreview {
        val rows = parseTidyScores(csv)
        val cache=mutableMapOf<Long,Map<Pair<LocalDate,LocalTime>,Int>>()
        val multiCache=mutableMapOf<Long,Set<Triple<LocalDate,LocalTime,Int>>>()
        var inserted=0; var changed=0; var unchanged=0; var outside=0
        rows.forEach { r ->
            if (r.multi) {
                val existing=multiCache.getOrPut(r.tracker.id) {
                    multiSelectionObservations(r.tracker.id).map { Triple(it.date,it.time,it.itemIndex + 1) }.toSet()
                }
                if (Triple(r.day,r.time,r.level) in existing) unchanged++ else inserted++
            } else {
                val previous=cache.getOrPut(r.tracker.id) {
                    timedObservations(r.tracker.id).associate { (it.date to it.time) to it.score }
                }[r.day to r.time]
                when (previous) {
                    null -> inserted++
                    r.level -> unchanged++
                    else -> changed++
                }
            }
            if (!dateEntryAllowed(r.day,AppDay.now(),r.tracker.allowPastEntries,
                r.tracker.allowFutureEntries)) outside++
        }
        return CsvPreview(0,inserted,changed,unchanged,outside)
    }

    private fun importTidyScores(csv: String): Int {
        val rows = parseTidyScores(csv)
        val db = writableDatabase
        db.beginTransaction()
        try {
            rows.groupBy { Triple(it.tracker.id,it.day,it.time) }.forEach { (_, grouped) ->
                val first=grouped.first()
                if (first.multi) {
                    val selected=grouped.map { it.level - 1 }.toSet()
                    val tracker=first.tracker
                    require(selected.size == grouped.size) { "Duplicate multi-select item" }
                    require(selected.size <= SelectionMode.MAX_ITEMS_PER_OCCURRENCE) {
                        "Too many selected items in one occurrence"
                    }
                    db.delete("tracker_multi_entries","tracker_id=? AND day=? AND time=?",
                        arrayOf(tracker.id.toString(),first.day.toString(),first.time.toString()))
                    selected.forEach { index -> db.insertOrThrow("tracker_multi_entries",null,android.content.ContentValues().apply {
                        put("tracker_id",tracker.id);put("day",first.day.toString());put("time",first.time.toString())
                        put("item_index",index);put("recorded_at",first.recordedAt.ifEmpty { java.time.Instant.now().toString() })
                    }) }
                } else putTimedObservation(first.tracker.id,first.day,first.time,first.level,first.recordedAt.ifEmpty { null })
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return rows.size
    }

    private fun normalizeCsv(csv:String):String {
        val records=parseCsv(csv.removePrefix("\uFEFF"))
        val v1 = records.firstOrNull() == listOf("tracker_uuid","tracker","date","score","label")
        val v2 = records.firstOrNull() == listOf("tracker_uuid","tracker","date","score","label","level_index","scale_type")
        if (!v1 && !v2) return csv
        val existing=trackers().associateBy{it.uuid}
        val seen=mutableMapOf<String,String>()
        val names=mutableMapOf<String,String>()
        val output=StringBuilder("tracker,date,score,label\r\n")
        records.drop(1).filter{it.any(String::isNotBlank)}.forEach { row ->
            require(row.size == if (v2) 7 else 5) { "CSV has the wrong number of fields" }
            val uuid=row[0]; require(runCatching {UUID.fromString(uuid)}.isSuccess) {"Invalid tracker UUID"}
            val name=existing[uuid]?.name ?: row[1]
            require(seen.putIfAbsent(uuid,name)==null || seen[uuid]==name)
            require(names.putIfAbsent(name,uuid)==null || names[name]==uuid) { "Conflicting tracker identities for $name" }
            // Never silently attach an unknown UUID to an unrelated tracker sharing its name.
            require(existing.containsKey(uuid) || trackers().none{it.name==name}) { "Tracker name conflicts with another identity: $name" }
            val levelIndex = if (v2) row[5].toIntOrNull() ?: error("Invalid level_index")
                else row[3].toIntOrNull() ?: error("Invalid score")
            require(levelIndex in 1..11) { "Invalid level_index" }
            if (v2) {
                val fromExisting = existing[uuid]
                val type = row[6]
                require(type in listOf(ScaleSemantics.ZERO_TO_TEN,ScaleSemantics.LIKERT,ScaleSemantics.DONE_NOT_DONE,ScaleSemantics.CUSTOM)) {
                    "Invalid scale_type"
                }
                if (fromExisting != null) {
                    require(type == fromExisting.scaleType) { "Scale type mismatch for $name" }
                    require(row[3] == ScaleSemantics.displayScore(fromExisting.scaleType, levelIndex).toString()) {
                        "Score/level_index mismatch for $name"
                    }
                    require(row[4] == fromExisting.itemNameAt(levelIndex - 1)) {
                        "Label/level_index mismatch for $name"
                    }
                } else {
                    require(row[3] == ScaleSemantics.displayScore(type, levelIndex).toString()) {
                        "Display score must match level_index and scale_type"
                    }
                    val preset = when(type) {
                        ScaleSemantics.LIKERT -> ScaleSemantics.likertLabels
                        ScaleSemantics.ZERO_TO_TEN -> ScaleSemantics.zeroToTenLabels
                        ScaleSemantics.DONE_NOT_DONE -> ScaleSemantics.doneNotDoneLabels
                        else -> null
                    }
                    if (preset != null) require(row[4] == preset.getOrNull(levelIndex - 1)) {
                        "Label does not match $type scale"
                    }
                }
            }
            output.append(listOf(name,row[2],levelIndex.toString(),row[4]).joinToString(","){ "\""+it.replace("\"","\"\"")+"\"" }).append("\r\n")
        }
        return output.toString()
    }
    fun previewCsv(csv:String):CsvPreview {
        if (parseCsv(csv.removePrefix("\uFEFF")).firstOrNull() == TidyCsv.columns)
            return previewTidyScores(csv)
        val original=parseCsv(csv.removePrefix("\uFEFF"))
        val presetByName = if (original.firstOrNull() == listOf(
            "tracker_uuid","tracker","date","score","label","level_index","scale_type")) {
            val existingByUuid=trackers().associateBy{it.uuid}
            original.drop(1).filter{it.any(String::isNotBlank)}.groupBy {row ->
                existingByUuid[row[0]]?.name ?: row[1]
            }.mapValues {(_,rows)->
                require(rows.map { it[6] }.distinct().size == 1) { "Conflicting scale types" }
                rows.first()[6]
            }
        } else emptyMap()
        val records=parseCsv(normalizeCsv(csv).removePrefix("\uFEFF"))
        require(records.isNotEmpty() && records.first()==listOf("tracker","date","score","label"))
        require(records.size<=200_001)
        val existing=trackers()
        require(existing.map{it.name}.distinct().size==existing.size){"Ambiguous tracker names"}
        val byName=existing.associateBy{it.name}
        val grouped=mutableMapOf<String,MutableList<Triple<LocalDate,Int,String>>>()
        records.drop(1).filter{it.any(String::isNotBlank)}.forEachIndexed{index,r->
            require(r.size==4){"Row ${index+2}: four fields required"}
            val day=LocalDate.parse(r[1]);require(day.toString()==r[1])
            val score=r[2].toIntOrNull()?:error("Invalid score on row ${index+2}")
            require(r[0].isNotBlank() && r[0].length<=200 && score in 1..11 && r[3].isNotBlank())
            grouped.getOrPut(r[0]){mutableListOf()}.add(Triple(day,score,r[3]))
        }
        var inserted=0;var changed=0;var unchanged=0;var newTrackers=0;var outsideDatePolicy=0
        grouped.forEach{(name,rows)->
            require(rows.map{it.first}.distinct().size==rows.size){"Duplicate dates for $name"}
            val t=byName[name]
            val labels=rows.groupBy{it.second}.mapValues{(_,values)->require(values.map{it.third}.distinct().size==1){"Conflicting labels for $name"};values.first().third}
            if(t==null){
                newTrackers++
                val preset = when (presetByName[name]) {
                    ScaleSemantics.ZERO_TO_TEN -> ScaleSemantics.zeroToTenLabels
                    ScaleSemantics.LIKERT -> ScaleSemantics.likertLabels
                    ScaleSemantics.DONE_NOT_DONE -> ScaleSemantics.doneNotDoneLabels
                    else -> null
                }
                if (preset == null) require(labels.size>=2 && labels.keys==(1..labels.keys.max()).toSet()) {
                    "Incomplete custom scale for $name; use JSON for full backup"
                } else require(labels.all { (index,label) -> preset.getOrNull(index-1)==label }) {
                    "Scale mismatch for $name"
                }
            }
            else require(labels.all{(score,label)->score<=t.labels.size && t.itemNameAt(score-1)==label}){"Scale mismatch for $name"}
            val old=if(t!=null)entries(t.id) else emptyMap()
            val allowPast = t?.allowPastEntries ?: true
            val allowFuture = t?.allowFutureEntries ?: false
            outsideDatePolicy += rows.count { (day, _, _) ->
                !dateEntryAllowed(day, AppDay.now(), allowPast, allowFuture)
            }
            rows.forEach{(day,score,_)->when(old[day]){null->inserted++;score->unchanged++;else->changed++}}
        }
        return CsvPreview(newTrackers,inserted,changed,unchanged,outsideDatePolicy)
    }
    /** CSV is a data-only import: creates trackers using distinct observed labels, or maps to an existing exact name/label scale. */
    fun importCsv(csv:String):Int {
        if (parseCsv(csv.removePrefix("\uFEFF")).firstOrNull() == TidyCsv.columns)
            return importTidyScores(csv)
        previewCsv(csv)
        require(csv.length <= 20_000_000) { "CSV exceeds 20 MB" }
        val original = parseCsv(csv.removePrefix("\uFEFF"))
        val records=parseCsv(normalizeCsv(csv).removePrefix("\uFEFF"))
        val uuidByName=if(parseCsv(csv.removePrefix("\uFEFF")).firstOrNull() in listOf(
            listOf("tracker_uuid","tracker","date","score","label"),
            listOf("tracker_uuid","tracker","date","score","label","level_index","scale_type"))) {
            val existingByUuid=trackers().associateBy{it.uuid}
            parseCsv(csv.removePrefix("\uFEFF")).drop(1).filter{it.any(String::isNotBlank)}.associate { row -> (existingByUuid[row[0]]?.name ?: row[1]) to row[0] }
        } else emptyMap()
        val presetByName = if (original.firstOrNull() == listOf(
            "tracker_uuid","tracker","date","score","label","level_index","scale_type")) {
            val existingByUuid=trackers().associateBy { it.uuid }
            original.drop(1).filter{it.any(String::isNotBlank)}.groupBy { row ->
                existingByUuid[row[0]]?.name ?: row[1]
            }.mapValues { (_, rows) ->
                require(rows.map { it[6] }.distinct().size == 1) { "Conflicting scale types" }
                rows.first()[6]
            }
        } else emptyMap()
        require(records.isNotEmpty() && records.first()==listOf("tracker","date","score","label")) { "Expected tracker,date,score,label header" }
        require(records.size<=200_001) { "Too many rows" }
        data class Row(val name:String,val day:LocalDate,val score:Int,val label:String)
        val rows=records.drop(1).filter{it.any(String::isNotBlank)}.mapIndexed { index,r ->
            require(r.size==4) { "CSV row ${index+2}: expected four columns" }
            val day=LocalDate.parse(r[1]);require(day.toString()==r[1]) { "Noncanonical date on row ${index+2}" }
            val score=r[2].toIntOrNull() ?: error("Invalid score on row ${index+2}")
            require(r[0].isNotBlank() && r[0].length<=200 && r[3].isNotBlank() && score in 1..11) { "Invalid row ${index+2}" }
            Row(r[0],day,score,r[3])
        }
        val existing=trackers();require(existing.map{it.name}.distinct().size==existing.size) { "Ambiguous existing tracker names; rename duplicates before CSV import" };val plans=rows.groupBy{it.name}.map { (name, group) ->
            val labels=group.groupBy{it.score}.mapValues{ (_,v)->require(v.map{it.label}.distinct().size==1) {"Conflicting labels for $name"};v.first().label}
            val match=existing.firstOrNull{it.name==name}
            val type = match?.scaleType ?: presetByName[name] ?: ScaleSemantics.CUSTOM
            val scale = if (match != null) match.labels else when (type) {
                ScaleSemantics.ZERO_TO_TEN -> ScaleSemantics.zeroToTenLabels
                ScaleSemantics.LIKERT -> ScaleSemantics.likertLabels
                else -> {
                    require(labels.keys == (1..labels.keys.max()).toSet() && labels.size >= 2) {
                        "New custom tracker '$name' needs all labels from level 1, or a JSON backup"
                    }
                    (1..labels.size).map { labels.getValue(it) }
                }
            }
            require(labels.all{(score,label)->score<=scale.size && scale[score-1]==label}) {"Scale mismatch for $name"}
            require(group.map{it.day}.distinct().size==group.size) {"Duplicate date for $name"}
            Triple(match ?: Tracker(0,name,scale,0,20,0,false,
                uuidByName[name] ?: UUID.randomUUID().toString(), scaleType = type),group,match==null)
        }
        val db=writableDatabase;db.beginTransaction()
        try { plans.forEach { (tracker,group,isNew)->
            val id=if(isNew)save(tracker) else tracker.id
            group.forEach {score(id,it.day,it.score,fromImport = true)}
        };db.setTransactionSuccessful() } finally {db.endTransaction()}
        return rows.size
    }
    /** RFC 4180-style parser: quoted fields, escaped quotes and embedded CRLF. */
    private fun parseCsv(input:String):List<List<String>> {
        val out=mutableListOf<List<String>>()
        var row=mutableListOf<String>()
        val field=StringBuilder()
        var quoted=false
        var closedQuote=false
        var i=0
        while(i<input.length) {
            val c=input[i]
            if(quoted) {
                if(c=='"' && i+1<input.length && input[i+1]=='"') {field.append('"');i++}
                else if(c=='"') {quoted=false;closedQuote=true}
                else field.append(c)
            } else when(c) {
                '"' -> {require(field.isEmpty() && !closedQuote) {"Unexpected quote"};quoted=true}
                ',' -> {row.add(field.toString());field.clear();closedQuote=false}
                '\r','\n' -> {row.add(field.toString());field.clear();out.add(row);row=mutableListOf();closedQuote=false;if(c=='\r' && i+1<input.length && input[i+1]=='\n')i++}
                else -> {require(!closedQuote) {"Unexpected character after closing quote"};field.append(c)}
            }
            i++
        }
        require(!quoted) {"Unclosed quoted field"}
        if(row.isNotEmpty() || field.isNotEmpty() || closedQuote) {row.add(field.toString());out.add(row)}
        return out
    }
    /** Canonical long-format export. Includes every recorded daily slot and
     * every fixed-course scheduled occurrence without collapsing timepoints. */
    fun csv(): String = buildString {
        append(TidyCsv.HEADER)
        trackers().forEach { tracker -> append(tidyRows(tracker)) }
    }

}

private data class GroupRestoreSpec(
    val uuid: String, val name: String, val hour: Int, val minute: Int,
    val reminder: Boolean, val trackerUuids: List<String>,
    val paused: Boolean, val reminderMessage: String,
    val slots: List<GroupRestoreSlot>, val multipleReminders: Boolean,
    val measureUuids: List<String> = emptyList()
)

private data class GroupRestoreSlot(
    val id: String, val name: String, val hour: Int, val minute: Int,
    val enabled: Boolean, val memberUuids: List<String>, val message: String,
    val measureUuids: List<String> = emptyList()
)

data class CsvPreview(
    val newTrackers: Int, val inserted: Int, val changed: Int, val unchanged: Int,
    val outsideDatePolicy: Int = 0
)
