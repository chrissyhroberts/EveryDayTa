package com.everydayta.app

import android.content.ContentValues
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncOutboxInstrumentedTest {
    private lateinit var store: Store

    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.deleteDatabase("daygrid.db")
        store = Store(context)
    }

    @After fun teardown() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        store.close()
        context.deleteDatabase("daygrid.db")
    }

    @Test fun outboxPayloadIsImmutableAndStateTransitionsAreDurable() {
        val ids = List(5) { UUID.randomUUID().toString() }
        val connection = SyncConnection(ids[4], SyncProvider.ODK_CENTRAL, "https://example.test", "everydayta", OpenRosaXml.DEFAULT_VERSION)
        val identity = SyncIdentity(ids[1], ids[2], "2601000004202", "2601")
        val enrolment = SyncEnrolment(ids[3], identity, ids[4], ConsentScope.FUTURE_ONLY, Instant.parse("2026-12-03T12:00:00Z"))
        store.writableDatabase.insertOrThrow("sync_connections", null, ContentValues().apply {
            put("connection_uuid", connection.connectionUuid); put("provider", connection.provider.name)
            put("server_url", connection.serverUrl); put("form_id", connection.formId)
            put("form_version", connection.formVersion); put("compatible", 1)
            put("created_at", Instant.parse("2026-12-03T11:00:00Z").toString())
        })
        store.writableDatabase.insertOrThrow("sync_enrolments", null, ContentValues().apply {
            put("enrolment_uuid", enrolment.enrolmentUuid); put("connection_uuid", enrolment.connectionUuid)
            put("user_uuid", identity.userUuid); put("installation_uuid", identity.installationUuid)
            put("participant_id", identity.participantId); put("study_id", identity.studyId)
            put("consent_scope", enrolment.consentScope.name); put("consent_granted_at", enrolment.consentGrantedAt.toString())
        })
        val event = OpenRosaEvent(
            ids[0], UUID.randomUUID().toString(), "observation", "create", 1,
            UUID.randomUUID().toString(), "Mood", null, null, "2026-12-03", 0, "12:00:00",
            "single_score", BigDecimal("3"), "Good", 4, "likert", null, "RECORDED",
            "2026-12-03T12:01:00Z", "2026-12-03T12:01:00Z", identity.installationUuid, identity.userUuid,
            identity.participantId, identity.studyId, enrolment.enrolmentUuid, connection.connectionUuid,
            ConsentScope.FUTURE_ONLY.name
        )
        val repository = SyncOutboxRepository(store)
        val queued = repository.enqueue(event, connection)
        assertEquals(SyncOutboxState.PENDING, queued.state)
        assertEquals(1, repository.ready().size)
        assertTrue(repository.markSending(event.eventUuid))
        assertEquals(1, repository.recoverSending())
        assertEquals(SyncOutboxState.RETRYABLE_FAILURE, repository.get(event.eventUuid)?.state)
        assertTrue(repository.markSending(event.eventUuid))
        assertTrue(repository.acknowledge(event.eventUuid))
        assertEquals(1, repository.counts()[SyncOutboxState.ACKNOWLEDGED])
        assertEquals(event.eventUuid, repository.get(event.eventUuid)?.eventUuid)

        val rejected = event.copy(eventUuid = UUID.randomUUID().toString())
        repository.enqueue(rejected, connection)
        assertTrue(repository.markSending(rejected.eventUuid))
        assertTrue(repository.permanentFailure(rejected.eventUuid, "HTTP 403: form access denied"))
        assertEquals(SyncOutboxState.PERMANENT_FAILURE, repository.get(rejected.eventUuid)?.state)
        assertEquals("HTTP 403: form access denied", repository.latestError(connection.connectionUuid, enrolment.enrolmentUuid))
        assertEquals(1, repository.retryPermanentFailures(connection.connectionUuid, enrolment.enrolmentUuid))
        assertEquals(SyncOutboxState.RETRYABLE_FAILURE, repository.get(rejected.eventUuid)?.state)

        val olderRevision = event.copy(eventUuid = UUID.randomUUID().toString())
        val newerRevision = event.copy(eventUuid = UUID.randomUUID().toString())
        repository.enqueue(olderRevision, connection)
        repository.enqueue(newerRevision, connection)
        assertEquals(SyncOutboxState.SUPERSEDED, repository.get(olderRevision.eventUuid)?.state)
        assertEquals(SyncOutboxState.PENDING, repository.get(newerRevision.eventUuid)?.state)
    }
}
