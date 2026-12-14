package com.everydayta.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.time.Instant
import java.util.UUID

enum class SyncOutboxState {
    PENDING, SENDING, ACKNOWLEDGED, RETRYABLE_FAILURE, PERMANENT_FAILURE, BLOCKED_BY_CONSENT, SUPERSEDED
}

data class SyncOutboxEntry(
    val eventUuid: String,
    val recordUuid: String?,
    val trackerUuid: String?,
    val recordType: String,
    val consentScope: String?,
    val payload: String,
    val connectionUuid: String,
    val enrolmentUuid: String,
    val state: SyncOutboxState,
    val attempts: Int,
    val nextAttemptAt: Instant?,
    val lastError: String?,
    val createdAt: Instant,
    val updatedAt: Instant
)

data class SyncOutboxCounts(val counts: Map<SyncOutboxState, Int>) {
    operator fun get(state: SyncOutboxState): Int = counts[state] ?: 0
}

/** Durable, destination-bound queue. The payload is immutable after enqueue. */
class SyncOutboxRepository(private val store: Store) {
    fun enqueue(event: OpenRosaEvent, connection: SyncConnection, payload: String = OpenRosaXml.serialize(event)): SyncOutboxEntry {
        event.validate()
        connection.validate()
        require(event.connectionUuid == connection.connectionUuid) { "Event is bound to another destination" }
        require(payload.toByteArray(Charsets.UTF_8).size <= OpenRosaXml.MAX_XML_BYTES) { "Outbox payload is too large" }
        val now = Instant.now()
        if (event.recordUuid != null) supersedeOlderUnsent(event.recordUuid, event.connectionUuid, event.eventUuid, now)
        val values = ContentValues().apply {
            put("event_uuid", event.eventUuid)
            if (event.recordUuid == null) putNull("record_uuid") else put("record_uuid", event.recordUuid)
            if (event.trackerUuid == null) putNull("tracker_uuid") else put("tracker_uuid", event.trackerUuid)
            put("record_type", event.recordType)
            if (event.consentScope == null) putNull("consent_scope") else put("consent_scope", event.consentScope)
            put("payload", payload)
            put("connection_uuid", event.connectionUuid)
            put("enrolment_uuid", event.enrolmentUuid)
            put("state", SyncOutboxState.PENDING.name)
            put("attempts", 0)
            putNull("next_attempt_at")
            putNull("last_error")
            put("created_at", now.toString())
            put("updated_at", now.toString())
        }
        store.writableDatabase.insertOrThrow("sync_outbox", null, values)
        return get(event.eventUuid) ?: error("Outbox insert was not readable")
    }

    fun ready(limit: Int = 20, now: Instant = Instant.now()): List<SyncOutboxEntry> {
        return readyFor(null, null, limit, now)
    }

    fun readyFor(connectionUuid: String?, enrolmentUuid: String?, limit: Int = 20, now: Instant = Instant.now()): List<SyncOutboxEntry> {
        require(limit in 1..100) { "Outbox batch limit must be 1–100" }
        val result = mutableListOf<SyncOutboxEntry>()
        val destinationClause = if (connectionUuid != null && enrolmentUuid != null)
            " AND connection_uuid=? AND enrolment_uuid=?" else ""
        val args = mutableListOf(SyncOutboxState.PENDING.name, SyncOutboxState.RETRYABLE_FAILURE.name, now.toString())
        if (connectionUuid != null && enrolmentUuid != null) {
            args += connectionUuid
            args += enrolmentUuid
        }
        args += limit.toString()
        store.readableDatabase.rawQuery(
            "SELECT event_uuid,record_uuid,tracker_uuid,record_type,consent_scope,payload,connection_uuid,enrolment_uuid,state,attempts,next_attempt_at,last_error,created_at,updated_at " +
                "FROM sync_outbox WHERE state IN (?,?) AND (next_attempt_at IS NULL OR next_attempt_at<=?)$destinationClause ORDER BY created_at,event_uuid LIMIT ?",
            args.toTypedArray()
        ).use { cursor -> while (cursor.moveToNext()) result += cursor.toEntry() }
        return result
    }

    fun recoverSending(now: Instant = Instant.now()): Int = store.writableDatabase.update(
        "sync_outbox",
        ContentValues().apply {
            put("state", SyncOutboxState.RETRYABLE_FAILURE.name)
            put("next_attempt_at", now.toString())
            put("last_error", "Recovered after process interruption")
            put("updated_at", now.toString())
        },
        "state=?",
        arrayOf(SyncOutboxState.SENDING.name)
    )

    fun markSending(eventUuid: String, now: Instant = Instant.now()): Boolean = updateState(
        eventUuid, SyncOutboxState.SENDING, now,
        "state IN (?,?)", arrayOf(SyncOutboxState.PENDING.name, SyncOutboxState.RETRYABLE_FAILURE.name)
    )

    fun acknowledge(eventUuid: String, now: Instant = Instant.now()): Boolean = updateState(
        eventUuid, SyncOutboxState.ACKNOWLEDGED, now, "state=?", arrayOf(SyncOutboxState.SENDING.name)
    ).also { acknowledged ->
        if (acknowledged) {
            store.writableDatabase.update(
                "sync_audit_events",
                ContentValues().apply { put("delivered", 1) },
                "event_uuid=?",
                arrayOf(eventUuid)
            )
        }
    }

    fun retryableFailure(eventUuid: String, error: String, nextAttemptAt: Instant, now: Instant = Instant.now()): Boolean {
        require(error.isNotBlank() && error.length <= 500) { "Retry error is invalid" }
        val existing = get(eventUuid) ?: return false
        val values = ContentValues().apply {
            put("state", SyncOutboxState.RETRYABLE_FAILURE.name)
            put("attempts", existing.attempts + 1)
            put("next_attempt_at", nextAttemptAt.toString())
            put("last_error", error)
            put("updated_at", now.toString())
        }
        return store.writableDatabase.update("sync_outbox", values, "event_uuid=? AND state=?", arrayOf(eventUuid, SyncOutboxState.SENDING.name)) == 1
    }

    fun permanentFailure(eventUuid: String, error: String, now: Instant = Instant.now()): Boolean = updateError(
        eventUuid, SyncOutboxState.PERMANENT_FAILURE, error, now
    )

    private fun supersedeOlderUnsent(recordUuid: String, connectionUuid: String, replacementEventUuid: String, now: Instant) {
        val supersedableStates = arrayOf(
            SyncOutboxState.PENDING,
            SyncOutboxState.RETRYABLE_FAILURE,
            SyncOutboxState.PERMANENT_FAILURE,
            SyncOutboxState.BLOCKED_BY_CONSENT
        )
        val statePlaceholders = supersedableStates.joinToString(",") { "?" }
        store.writableDatabase.update("sync_outbox", ContentValues().apply {
            put("state", SyncOutboxState.SUPERSEDED.name)
            put("last_error", "Superseded by newer local revision")
            put("updated_at", now.toString())
        }, "record_uuid=? AND connection_uuid=? AND event_uuid<>? AND state IN ($statePlaceholders)",
            arrayOf(recordUuid, connectionUuid, replacementEventUuid) +
                supersedableStates.map { it.name }.toTypedArray())
    }

    /** Re-queues server-rejected payloads after the user fixes the reported cause. */
    fun retryPermanentFailures(connectionUuid: String, enrolmentUuid: String, now: Instant = Instant.now()): Int {
        require(isUuid(connectionUuid) && isUuid(enrolmentUuid)) { "Sync identity is invalid" }
        return store.writableDatabase.update("sync_outbox", ContentValues().apply {
            put("state", SyncOutboxState.RETRYABLE_FAILURE.name)
            putNull("next_attempt_at")
            putNull("last_error")
            put("updated_at", now.toString())
        }, "connection_uuid=? AND enrolment_uuid=? AND state=?", arrayOf(
            connectionUuid, enrolmentUuid, SyncOutboxState.PERMANENT_FAILURE.name
        ))
    }

    fun latestError(connectionUuid: String, enrolmentUuid: String): String? {
        require(isUuid(connectionUuid) && isUuid(enrolmentUuid)) { "Sync identity is invalid" }
        return store.readableDatabase.rawQuery(
            "SELECT last_error FROM sync_outbox WHERE connection_uuid=? AND enrolment_uuid=? " +
                "AND last_error IS NOT NULL ORDER BY updated_at DESC LIMIT 1",
            arrayOf(connectionUuid, enrolmentUuid)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }

    fun hasRecord(connectionUuid: String, enrolmentUuid: String, recordUuid: String): Boolean {
        require(isUuid(connectionUuid) && isUuid(enrolmentUuid) && isUuid(recordUuid)) { "Sync identity is invalid" }
        return store.readableDatabase.rawQuery(
            "SELECT 1 FROM sync_outbox WHERE connection_uuid=? AND enrolment_uuid=? AND record_uuid=? LIMIT 1",
            arrayOf(connectionUuid, enrolmentUuid, recordUuid)
        ).use { it.moveToFirst() }
    }

    /** A rejected or consent-blocked row may be replaced by a later history
     * revision once the user fixes the cause. */
    fun hasLiveRecord(
        connectionUuid: String,
        enrolmentUuid: String,
        recordUuid: String,
        consentScope: String? = null
    ): Boolean {
        require(isUuid(connectionUuid) && isUuid(enrolmentUuid) && isUuid(recordUuid)) { "Sync identity is invalid" }
        val scopeClause = if (consentScope == null) "" else " AND consent_scope=?"
        val args = mutableListOf(
            connectionUuid, enrolmentUuid, recordUuid,
            SyncOutboxState.PENDING.name, SyncOutboxState.SENDING.name,
            SyncOutboxState.RETRYABLE_FAILURE.name, SyncOutboxState.ACKNOWLEDGED.name
        )
        if (consentScope != null) args += consentScope
        return store.readableDatabase.rawQuery(
            "SELECT 1 FROM sync_outbox WHERE connection_uuid=? AND enrolment_uuid=? AND record_uuid=? " +
                "AND state IN (?,?,?,?)$scopeClause LIMIT 1", args.toTypedArray()
        ).use { it.moveToFirst() }
    }

    fun blockByConsent(eventUuid: String, reason: String, now: Instant = Instant.now()): Boolean = updateError(
        eventUuid, SyncOutboxState.BLOCKED_BY_CONSENT, reason, now
    )

    fun get(eventUuid: String): SyncOutboxEntry? = store.readableDatabase.rawQuery(
        "SELECT event_uuid,record_uuid,tracker_uuid,record_type,consent_scope,payload,connection_uuid,enrolment_uuid,state,attempts,next_attempt_at,last_error,created_at,updated_at FROM sync_outbox WHERE event_uuid=?",
        arrayOf(eventUuid)
    ).use { cursor -> if (cursor.moveToFirst()) cursor.toEntry() else null }

    fun counts(): SyncOutboxCounts {
        val counts = SyncOutboxState.values().associateWith { 0 }.toMutableMap()
        store.readableDatabase.rawQuery("SELECT state,COUNT(*) FROM sync_outbox GROUP BY state", null).use { cursor ->
            while (cursor.moveToNext()) {
                val state = runCatching { SyncOutboxState.valueOf(cursor.getString(0)) }.getOrNull()
                if (state != null) counts[state] = cursor.getInt(1)
            }
        }
        return SyncOutboxCounts(counts)
    }

    fun countsByTracker(connectionUuid: String, enrolmentUuid: String): Map<String, SyncOutboxCounts> {
        require(isUuid(connectionUuid) && isUuid(enrolmentUuid)) { "Sync identity is invalid" }
        val result = mutableMapOf<String, MutableMap<SyncOutboxState, Int>>()
        store.readableDatabase.rawQuery(
            "SELECT tracker_uuid,state,COUNT(DISTINCT record_uuid) FROM sync_outbox " +
                "WHERE connection_uuid=? AND enrolment_uuid=? AND tracker_uuid IS NOT NULL " +
                "AND record_type='observation' AND record_uuid IS NOT NULL GROUP BY tracker_uuid,state",
            arrayOf(connectionUuid, enrolmentUuid)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val state = runCatching { SyncOutboxState.valueOf(cursor.getString(1)) }.getOrNull() ?: continue
                result.getOrPut(cursor.getString(0)) { SyncOutboxState.values().associateWith { 0 }.toMutableMap() }[state] = cursor.getInt(2)
            }
        }
        return result.mapValues { SyncOutboxCounts(it.value) }
    }

    fun historicalUploadComplete(
        connectionUuid: String,
        enrolmentUuid: String,
        trackerUuid: String,
        expectedRecordCount: Int
    ): Boolean {
        require(isUuid(connectionUuid) && isUuid(enrolmentUuid) && isUuid(trackerUuid)) {
            "Sync identity is invalid"
        }
        require(expectedRecordCount >= 0) { "Expected history count is invalid" }
        if (expectedRecordCount == 0) return true
        return store.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM sync_outbox current " +
                "WHERE current.connection_uuid=? AND current.enrolment_uuid=? " +
                "AND current.tracker_uuid=? AND current.record_type='observation' " +
                "AND current.record_uuid IS NOT NULL AND current.state=? " +
                "AND NOT EXISTS (" +
                "SELECT 1 FROM sync_outbox newer " +
                "WHERE newer.connection_uuid=current.connection_uuid " +
                "AND newer.enrolment_uuid=current.enrolment_uuid " +
                "AND newer.tracker_uuid=current.tracker_uuid " +
                "AND newer.record_type='observation' " +
                "AND newer.record_uuid=current.record_uuid " +
                "AND (newer.created_at>current.created_at OR " +
                "(newer.created_at=current.created_at AND newer.event_uuid>current.event_uuid))" +
                ")",
            arrayOf(
                connectionUuid,
                enrolmentUuid,
                trackerUuid,
                SyncOutboxState.ACKNOWLEDGED.name
            )
        ).use { cursor -> cursor.moveToFirst() && cursor.getInt(0) == expectedRecordCount }
    }

    fun appendAudit(event: OpenRosaEvent): Boolean {
        require(event.recordType == "audit") { "Only audit events belong in the audit log" }
        event.validate()
        val values = ContentValues().apply {
            put("event_uuid", event.eventUuid)
            put("event_type", event.eventType)
            if (event.trackerUuid == null) putNull("tracker_uuid") else put("tracker_uuid", event.trackerUuid)
            if (event.consentScope == null) putNull("scope") else put("scope", event.consentScope)
            put("connection_uuid", event.connectionUuid)
            put("enrolment_uuid", event.enrolmentUuid)
            put("created_at", event.modifiedAt)
            put("delivered", 0)
        }
        return store.writableDatabase.insertWithOnConflict("sync_audit_events", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    private fun updateState(eventUuid: String, state: SyncOutboxState, now: Instant, where: String, args: Array<String>): Boolean {
        return store.writableDatabase.update("sync_outbox", ContentValues().apply {
            put("state", state.name)
            put("updated_at", now.toString())
            if (state == SyncOutboxState.SENDING) putNull("next_attempt_at")
        }, "event_uuid=? AND ($where)", arrayOf(eventUuid, *args)) == 1
    }

    private fun updateError(eventUuid: String, state: SyncOutboxState, error: String, now: Instant): Boolean {
        require(error.isNotBlank() && error.length <= 500) { "Outbox error is invalid" }
        return store.writableDatabase.update("sync_outbox", ContentValues().apply {
            put("state", state.name)
            put("last_error", error)
            put("updated_at", now.toString())
        }, "event_uuid=? AND state=?", arrayOf(eventUuid, SyncOutboxState.SENDING.name)) == 1
    }

    private fun android.database.Cursor.toEntry(): SyncOutboxEntry = SyncOutboxEntry(
        getString(0), if (isNull(1)) null else getString(1), if (isNull(2)) null else getString(2),
        getString(3), if (isNull(4)) null else getString(4), getString(5), getString(6), getString(7),
        SyncOutboxState.valueOf(getString(8)), getInt(9), if (isNull(10)) null else Instant.parse(getString(10)),
        if (isNull(11)) null else getString(11), Instant.parse(getString(12)), Instant.parse(getString(13))
    )

    private companion object {
        fun isUuid(value: String): Boolean = runCatching { UUID.fromString(value) }.isSuccess
    }
}

/** Local synchronisation configuration. Credentials are deliberately absent. */
class SyncConfigurationRepository(private val store: Store) {
    fun localIdentity(): Pair<String, String> {
        val existing = store.readableDatabase.rawQuery(
            "SELECT user_uuid,installation_uuid FROM sync_local_identity WHERE id=1", null
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) to cursor.getString(1) else null }
        if (existing != null) return existing
        val created = UUID.randomUUID().toString() to UUID.randomUUID().toString()
        val values = ContentValues().apply {
            put("id", 1)
            put("user_uuid", created.first)
            put("installation_uuid", created.second)
        }
        store.writableDatabase.insertWithOnConflict("sync_local_identity", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        return store.readableDatabase.rawQuery(
            "SELECT user_uuid,installation_uuid FROM sync_local_identity WHERE id=1", null
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) to cursor.getString(1)
            else error("Local sync identity could not be persisted")
        }
    }

    fun saveConnection(connection: SyncConnection, createdAt: Instant = Instant.now()) {
        connection.validate()
        val db = store.writableDatabase
        val values = ContentValues().apply {
            put("connection_uuid", connection.connectionUuid)
            put("provider", connection.provider.name)
            put("server_url", connection.serverUrl)
            put("form_id", connection.formId)
            put("form_version", connection.formVersion)
            put("compatible", if (connection.compatible) 1 else 0)
            put("created_at", createdAt.toString())
            putNull("removed_at")
        }
        if (db.update("sync_connections", values, "connection_uuid=?", arrayOf(connection.connectionUuid)) == 0)
            db.insertOrThrow("sync_connections", null, values)
    }

    fun connection(uuid: String): SyncConnection? = store.readableDatabase.rawQuery(
        "SELECT connection_uuid,provider,server_url,form_id,form_version,compatible FROM sync_connections WHERE connection_uuid=? AND removed_at IS NULL",
        arrayOf(uuid)
    ).use { cursor ->
        if (!cursor.moveToFirst()) null else SyncConnection(
            cursor.getString(0), SyncProvider.valueOf(cursor.getString(1)), cursor.getString(2),
            cursor.getString(3), cursor.getString(4), cursor.getInt(5) != 0
        )
    }

    fun activeEnrolment(): SyncEnrolment? = store.readableDatabase.rawQuery(
        "SELECT enrolment_uuid,connection_uuid,user_uuid,installation_uuid,participant_id,study_id,consent_scope,consent_granted_at,active,global_sharing " +
            "FROM sync_enrolments WHERE active=1 ORDER BY consent_granted_at DESC LIMIT 1", null
    ).use { cursor ->
        if (!cursor.moveToFirst()) null else SyncEnrolment(
            cursor.getString(0),
            SyncIdentity(cursor.getString(2), cursor.getString(3), cursor.getString(4), cursor.getString(5)),
            cursor.getString(1), ConsentScope.valueOf(cursor.getString(6)), Instant.parse(cursor.getString(7)),
            cursor.getInt(8) != 0, cursor.getInt(9) != 0
        )
    }

    fun saveEnrolment(enrolment: SyncEnrolment) {
        enrolment.validate()
        require(connection(enrolment.connectionUuid) != null) { "Connection must be saved first" }
        val values = ContentValues().apply {
            put("enrolment_uuid", enrolment.enrolmentUuid)
            put("connection_uuid", enrolment.connectionUuid)
            put("user_uuid", enrolment.identity.userUuid)
            put("installation_uuid", enrolment.identity.installationUuid)
            put("participant_id", enrolment.identity.participantId)
            put("study_id", enrolment.identity.studyId)
            put("consent_scope", enrolment.consentScope.name)
            put("consent_granted_at", enrolment.consentGrantedAt.toString())
            put("active", if (enrolment.active) 1 else 0)
            put("global_sharing", if (enrolment.globalSharingEnabled) 1 else 0)
        }
        val db = store.writableDatabase
        if (db.update("sync_enrolments", values, "enrolment_uuid=?", arrayOf(enrolment.enrolmentUuid)) == 0)
            db.insertOrThrow("sync_enrolments", null, values)
    }

    fun enrolment(uuid: String): SyncEnrolment? = store.readableDatabase.rawQuery(
        "SELECT enrolment_uuid,connection_uuid,user_uuid,installation_uuid,participant_id,study_id,consent_scope,consent_granted_at,active,global_sharing FROM sync_enrolments WHERE enrolment_uuid=?",
        arrayOf(uuid)
    ).use { cursor ->
        if (!cursor.moveToFirst()) null else SyncEnrolment(
            cursor.getString(0),
            SyncIdentity(cursor.getString(2), cursor.getString(3), cursor.getString(4), cursor.getString(5)),
            cursor.getString(1), ConsentScope.valueOf(cursor.getString(6)), Instant.parse(cursor.getString(7)),
            cursor.getInt(8) != 0, cursor.getInt(9) != 0
        )
    }

    fun setGlobalSharing(enrolmentUuid: String, enabled: Boolean) {
        require(enrolment(enrolmentUuid) != null) { "Unknown enrolment" }
        store.writableDatabase.update("sync_enrolments", ContentValues().apply {
            put("global_sharing", if (enabled) 1 else 0)
        }, "enrolment_uuid=?", arrayOf(enrolmentUuid))
        if (!enabled) blockObservationQueue(enrolmentUuid, "Global sharing disabled")
    }

    fun setTrackerSharing(trackerUuid: String, enabled: Boolean, now: Instant = Instant.now()) {
        require(isUuid(trackerUuid)) { "Tracker UUID is invalid" }
        val values = ContentValues().apply {
            put("tracker_uuid", trackerUuid)
            put("sharing_enabled", if (enabled) 1 else 0)
            put("updated_at", now.toString())
        }
        val db = store.writableDatabase
        if (db.update("sync_tracker_permissions", values, "tracker_uuid=?", arrayOf(trackerUuid)) == 0)
            db.insertOrThrow("sync_tracker_permissions", null, values)
        if (enabled) {
            db.update("sync_outbox", ContentValues().apply {
                put("state", SyncOutboxState.RETRYABLE_FAILURE.name)
                putNull("next_attempt_at")
                putNull("last_error")
                put("updated_at", now.toString())
            }, "tracker_uuid=? AND state=? AND last_error=?", arrayOf(
                trackerUuid, SyncOutboxState.BLOCKED_BY_CONSENT.name, "Tracker sharing disabled"
            ))
        } else {
            db.update("sync_outbox", ContentValues().apply {
                put("state", SyncOutboxState.BLOCKED_BY_CONSENT.name)
                put("last_error", "Tracker sharing disabled")
                put("updated_at", now.toString())
            }, "tracker_uuid=? AND state IN (?,?)", arrayOf(
                trackerUuid, SyncOutboxState.PENDING.name, SyncOutboxState.RETRYABLE_FAILURE.name
            ))
        }
    }

    fun trackerSharingEnabled(trackerUuid: String): Boolean = store.readableDatabase.rawQuery(
        "SELECT sharing_enabled FROM sync_tracker_permissions WHERE tracker_uuid=?", arrayOf(trackerUuid)
    ).use { cursor -> cursor.moveToFirst() && cursor.getInt(0) != 0 }

    fun disconnect(connectionUuid: String, now: Instant = Instant.now()) {
        require(isUuid(connectionUuid)) { "Connection UUID is invalid" }
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            db.update("sync_connections", ContentValues().apply { put("removed_at", now.toString()) }, "connection_uuid=?", arrayOf(connectionUuid))
            db.update("sync_enrolments", ContentValues().apply { put("active", 0); put("global_sharing", 0) }, "connection_uuid=?", arrayOf(connectionUuid))
            db.update("sync_outbox", ContentValues().apply {
                put("state", SyncOutboxState.BLOCKED_BY_CONSENT.name)
                put("last_error", "Connection removed")
                put("updated_at", now.toString())
            }, "connection_uuid=? AND state IN (?,?,?)", arrayOf(connectionUuid, SyncOutboxState.PENDING.name, SyncOutboxState.SENDING.name, SyncOutboxState.RETRYABLE_FAILURE.name))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun blockObservationQueue(enrolmentUuid: String, reason: String) {
        store.writableDatabase.update("sync_outbox", ContentValues().apply {
            put("state", SyncOutboxState.BLOCKED_BY_CONSENT.name)
            put("last_error", reason)
            put("updated_at", Instant.now().toString())
        }, "enrolment_uuid=? AND record_type=? AND state IN (?,?,?)", arrayOf(
            enrolmentUuid, "observation", SyncOutboxState.PENDING.name, SyncOutboxState.SENDING.name, SyncOutboxState.RETRYABLE_FAILURE.name
        ))
    }

    private fun isUuid(value: String): Boolean = runCatching { java.util.UUID.fromString(value) }.isSuccess
}
