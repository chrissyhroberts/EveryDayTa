package com.everydayta.app

import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

object SyncRecordKeys {
    fun trackerOccurrence(trackerUuid: String, day: LocalDate, time: LocalTime): String = stable(
        "tracker|$trackerUuid|$day|$time"
    )

    fun courseOccurrence(trackerUuid: String, day: LocalDate, slot: Int): String = stable(
        "course|$trackerUuid|$day|$slot"
    )

    fun multiSelectionOccurrence(trackerUuid: String, day: LocalDate, time: LocalTime, itemIndex: Int): String = stable(
        "multi|$trackerUuid|$day|$time|$itemIndex"
    )

    fun measurementEvent(measurementUuid: String, eventUuid: String): String = stable(
        "measurement|$measurementUuid|$eventUuid"
    )

    private fun stable(value: String): String = UUID.nameUUIDFromBytes(value.toByteArray(StandardCharsets.UTF_8)).toString()
}

object SyncEventFactory {
    fun trackerSharingChanged(
        trackerUuid: String,
        enabled: Boolean,
        identity: SyncIdentity,
        enrolmentUuid: String,
        connectionUuid: String,
        modifiedAt: Instant = Instant.now()
    ): OpenRosaEvent = OpenRosaEvent(
        eventUuid = UUID.randomUUID().toString(),
        recordType = "audit",
        eventType = if (enabled) "tracker_sync_enabled" else "tracker_sync_disabled",
        trackerUuid = trackerUuid,
        modifiedAt = modifiedAt.toString(),
        installationUuid = identity.installationUuid,
        userUuid = identity.userUuid,
        participantId = identity.validated().participantId,
        studyId = identity.studyId,
        enrolmentUuid = enrolmentUuid,
        connectionUuid = connectionUuid,
        consentScope = ConsentScope.FUTURE_ONLY.name,
        createdAt = modifiedAt.toString()
    )

    fun score(
        tracker: Tracker,
        day: LocalDate,
        time: LocalTime,
        levelIndex: Int,
        revision: Int,
        identity: SyncIdentity,
        enrolmentUuid: String,
        connectionUuid: String,
        recordedAt: Instant,
        modifiedAt: Instant = recordedAt,
        allowHistoricalTime: Boolean = false,
        consentScope: String? = null,
        status: String? = "observed"
    ): OpenRosaEvent {
        require(tracker.selectionMode == SelectionMode.ONE) { "Use a multi-select event factory for multi-select trackers" }
        val scheduledTimes = tracker.timesOn(day)
        if (!allowHistoricalTime) require(time in scheduledTimes) { "Observation time is not scheduled" }
        require(levelIndex in tracker.labels.indices.map { it + 1 }) { "Score level is invalid" }
        val label = tracker.itemNameAt(levelIndex - 1)
        return OpenRosaEvent(
            eventUuid = UUID.randomUUID().toString(),
            recordUuid = SyncRecordKeys.trackerOccurrence(tracker.uuid, day, time),
            recordType = "observation",
            eventType = if (revision == 1) "create" else "update",
            revision = revision,
            trackerUuid = tracker.uuid,
            tracker = tracker.name,
            date = day.toString(),
            slot = scheduledTimes.indexOf(time).takeIf { it >= 0 },
            scheduledTime = time.toString(),
            entryType = "daily_score",
            score = BigDecimal(ScaleSemantics.displayScore(tracker.scaleType, levelIndex)),
            label = label,
            levelIndex = levelIndex,
            scaleType = tracker.scaleType,
            status = status,
            recordedAt = recordedAt.toString(),
            modifiedAt = modifiedAt.toString(),
            installationUuid = identity.installationUuid,
            userUuid = identity.userUuid,
            participantId = identity.validated().participantId,
            studyId = identity.studyId,
            enrolmentUuid = enrolmentUuid,
            connectionUuid = connectionUuid,
            consentScope = consentScope,
            createdAt = modifiedAt.toString()
        )
    }

    fun missed(
        tracker: Tracker,
        day: LocalDate,
        time: LocalTime,
        revision: Int,
        identity: SyncIdentity,
        enrolmentUuid: String,
        connectionUuid: String,
        modifiedAt: Instant,
        consentScope: String? = null
    ): OpenRosaEvent {
        require(tracker.selectionMode == SelectionMode.ONE) { "Missed events require a single-choice tracker" }
        val scheduledTimes = tracker.timesOn(day)
        return OpenRosaEvent(
            eventUuid = UUID.randomUUID().toString(),
            recordUuid = SyncRecordKeys.trackerOccurrence(tracker.uuid, day, time),
            recordType = "observation",
            eventType = if (revision == 1) "create" else "update",
            revision = revision,
            trackerUuid = tracker.uuid,
            tracker = tracker.name,
            date = day.toString(),
            slot = scheduledTimes.indexOf(time).takeIf { it >= 0 },
            scheduledTime = time.toString(),
            entryType = "daily_score",
            scaleType = tracker.scaleType,
            status = "not_observed",
            modifiedAt = modifiedAt.toString(),
            installationUuid = identity.installationUuid,
            userUuid = identity.userUuid,
            participantId = identity.validated().participantId,
            studyId = identity.studyId,
            enrolmentUuid = enrolmentUuid,
            connectionUuid = connectionUuid,
            consentScope = consentScope,
            createdAt = modifiedAt.toString()
        )
    }

    fun multiSelection(
        tracker: Tracker,
        day: LocalDate,
        time: LocalTime,
        itemIndex: Int,
        revision: Int,
        identity: SyncIdentity,
        enrolmentUuid: String,
        connectionUuid: String,
        recordedAt: Instant?,
        modifiedAt: Instant = Instant.now(),
        deleted: Boolean = false,
        consentScope: String? = null
    ): OpenRosaEvent {
        require(tracker.selectionMode == SelectionMode.MULTIPLE) { "Use a score event factory for single-choice trackers" }
        require(time in tracker.timesOn(day)) { "Observation time is not scheduled" }
        require(itemIndex in tracker.labels.indices) { "Multi-select item is invalid" }
        val recordUuid = SyncRecordKeys.multiSelectionOccurrence(tracker.uuid, day, time, itemIndex)
        return OpenRosaEvent(
            eventUuid = UUID.randomUUID().toString(),
            recordUuid = recordUuid,
            recordType = "observation",
            eventType = if (deleted) "delete" else if (revision == 1) "create" else "update",
            revision = revision,
            trackerUuid = tracker.uuid,
            tracker = tracker.name,
            date = day.toString(),
            slot = tracker.timesOn(day).indexOf(time).takeIf { it >= 0 },
            scheduledTime = time.toString(),
            entryType = "multi_select",
            score = if (deleted) null else BigDecimal(ScaleSemantics.displayScore(tracker.scaleType, itemIndex + 1)),
            label = if (deleted) null else tracker.itemNameAt(itemIndex),
            levelIndex = if (deleted) null else itemIndex + 1,
            scaleType = if (deleted) null else tracker.scaleType,
            status = if (deleted) null else "observed",
            recordedAt = if (deleted) null else recordedAt?.toString(),
            modifiedAt = modifiedAt.toString(),
            installationUuid = identity.installationUuid,
            userUuid = identity.userUuid,
            participantId = identity.validated().participantId,
            studyId = identity.studyId,
            enrolmentUuid = enrolmentUuid,
            connectionUuid = connectionUuid,
            consentScope = consentScope,
            createdAt = modifiedAt.toString()
        )
    }

    fun course(
        tracker: Tracker,
        occurrence: ScheduledOccurrence,
        status: DoseStatus?,
        revision: Int,
        identity: SyncIdentity,
        enrolmentUuid: String,
        connectionUuid: String,
        recordedAt: Instant?,
        modifiedAt: Instant = Instant.now(),
        consentScope: String? = null
    ): OpenRosaEvent {
        require(tracker.hasCourse) { "Course events require a fixed-course tracker" }
        val deleted = status == null
        return OpenRosaEvent(
            eventUuid = UUID.randomUUID().toString(),
            recordUuid = SyncRecordKeys.courseOccurrence(tracker.uuid, occurrence.date, occurrence.slot),
            recordType = "observation",
            eventType = if (deleted) "delete" else if (revision == 1) "create" else "update",
            revision = revision,
            trackerUuid = tracker.uuid,
            tracker = tracker.name,
            date = occurrence.date.toString(),
            slot = occurrence.slot,
            scheduledTime = occurrence.time.toString(),
            entryType = "course",
            doseLabel = if (deleted) null else occurrence.doseLabel,
            status = status?.name?.lowercase(),
            recordedAt = if (deleted) null else recordedAt?.toString(),
            modifiedAt = modifiedAt.toString(),
            installationUuid = identity.installationUuid,
            userUuid = identity.userUuid,
            participantId = identity.validated().participantId,
            studyId = identity.studyId,
            enrolmentUuid = enrolmentUuid,
            connectionUuid = connectionUuid,
            consentScope = consentScope,
            createdAt = modifiedAt.toString()
        )
    }

    fun deleted(
        tracker: Tracker,
        day: LocalDate,
        time: LocalTime,
        revision: Int,
        identity: SyncIdentity,
        enrolmentUuid: String,
        connectionUuid: String,
        modifiedAt: Instant,
        allowHistoricalTime: Boolean = false
    ): OpenRosaEvent = score(
        tracker, day, time, 1, revision, identity, enrolmentUuid, connectionUuid, modifiedAt, modifiedAt,
        allowHistoricalTime = allowHistoricalTime
    ).copy(
        eventUuid = UUID.randomUUID().toString(),
        eventType = "delete",
        score = null,
        label = null,
        levelIndex = null,
        recordedAt = null,
        status = null
    )
}

class SyncRevisionRepository(private val store: Store) {
    fun next(recordUuid: String, now: Instant = Instant.now()): Int {
        require(runCatching { UUID.fromString(recordUuid) }.isSuccess) { "Record UUID is invalid" }
        val db = store.writableDatabase
        val owner = !db.inTransaction()
        if (owner) db.beginTransaction()
        try {
            val current = db.rawQuery("SELECT revision FROM sync_record_heads WHERE record_uuid=?", arrayOf(recordUuid)).use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }
            val next = current + 1
            val values = android.content.ContentValues().apply {
                put("record_uuid", recordUuid); put("revision", next); put("updated_at", now.toString())
            }
            if (current == 0) db.insertOrThrow("sync_record_heads", null, values)
            else db.update("sync_record_heads", values, "record_uuid=?", arrayOf(recordUuid))
            if (owner) db.setTransactionSuccessful()
            return next
        } finally { if (owner) db.endTransaction() }
    }
}
