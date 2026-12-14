package com.everydayta.app

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2FoundationTest {
    @Test fun participantVectorsAndFormattingAreStable() {
        val first = ParticipantCodeValidator.validate("2601000004202")
        assertEquals("2601-0000042-02", first.formatted)
        assertEquals("2601000004202", ParticipantCodeValidator.canonicalize(" 2601-0000042-02\n"))
        assertEquals("2601123456781", ParticipantCodeValidator.generate("2601", "1234567").canonical)
        assertEquals("0000000000098", ParticipantCodeValidator.generate("0000", "0000000").canonical)
        assertEquals("9999999999986", ParticipantCodeValidator.generate("9999", "9999999").canonical)
    }

    @Test fun participantValidationRejectsMutationAndStudyMismatch() {
        assertFails { ParticipantCodeValidator.validate("2601000004203") }
        assertFails { ParticipantCodeValidator.validate("2601000004202", "2602") }
        assertFails { ParticipantCodeValidator.validate("2601-0000042-01") }
        assertFails { ParticipantCodeValidator.validate("２６０１００００００４２０２") }
    }

    @Test fun formListParsingRejectsUnsafeOrWrongDownloads() {
        val xml = """
            <?xml version="1.0"?>
            <xforms xmlns="http://openrosa.org/xforms/xformsList">
              <xform><formID>everydayta</formID><name>EveryDayTa</name><version>2026120301</version>
                <downloadUrl>https://example.test/forms/everydayta.xml</downloadUrl></xform>
            </xforms>
        """.trimIndent()
        val descriptor = OpenRosaXml.parseFormList(xml).single()
        assertEquals("everydayta", descriptor.formId)
        assertEquals("2026120301", descriptor.version)
        assertFails { OpenRosaXml.parseFormList(xml.replace("https://", "http://")) }
        assertFails { OpenRosaXml.parseFormList(xml.replace("<xforms", "<!DOCTYPE xforms [ <!ENTITY x SYSTEM 'file:///etc/passwd'> ]><xforms")) }
    }

    @Test fun eventXmlEscapesValuesAndOmitsDeletePayload() {
        val ids = ids()
        val event = event(ids, eventType = "create", tracker = "Mood & <energy>")
        val xml = OpenRosaXml.serialize(event)
        assertTrue(xml.contains("<instanceID>uuid:${ids.event}</instanceID>"))
        assertTrue(xml.contains("Mood &amp; &lt;energy&gt;"))
        assertTrue(xml.contains("<score>3.5</score>"))

        val deleted = event.copy(eventType = "delete", score = null, label = null, levelIndex = null)
        val deletedXml = OpenRosaXml.serialize(deleted)
        assertFalse(deletedXml.contains("<score>"))
        assertTrue(deletedXml.contains("<event_type>delete</event_type>"))
    }

    @Test fun xformDefinitionValidatesNestedSubmissionInstance() {
        val xml = """
            <h:html xmlns:h="http://www.w3.org/1999/xhtml">
              <h:head><model><instance><data id="everydayta" version="2026120301">
                <record_uuid/><event_uuid/><record_type/><event_type/><revision/>
                <tracker_uuid/><tracker/><entity_uuid/><entity_label/><date/><slot/>
                <scheduled_time/><entry_type/><score/><label/><level_index/><scale_type/>
                <dose_label/><status/><recorded_at/><modified_at/><installation_uuid/>
                <user_uuid/><participant_id/><study_id/><enrolment_uuid/><connection_uuid/>
                <consent_scope/>
              </data></instance></model></h:head>
              <h:body/>
            </h:html>
        """.trimIndent()
        OpenRosaXml.validateFormDefinition(xml, OpenRosaFormContract(
            OpenRosaXml.DEFAULT_FORM_ID, OpenRosaXml.DEFAULT_VERSION, OpenRosaXml.DEFAULT_ROOT,
            emptySet()
        ))
    }

    @Test fun futureOnlyConsentBlocksPreConsentEventButAllowsLaterEvent() {
        val ids = ids()
        val consentAt = Instant.parse("2026-12-03T12:00:00Z")
        val identity = SyncIdentity(ids.user, ids.installation, "2601000004202", "2601")
        val connection = SyncConnection(ids.connection, SyncProvider.ODK_CENTRAL, "https://example.test", "everydayta", OpenRosaXml.DEFAULT_VERSION)
        val enrolment = SyncEnrolment(ids.enrolment, identity, ids.connection, ConsentScope.FUTURE_ONLY, consentAt, globalSharingEnabled = true)
        val before = event(ids, createdAt = "2026-12-03T11:59:59Z")
        val after = event(ids, event = UUID.randomUUID().toString(), createdAt = "2026-12-03T12:00:01Z")
        assertFalse(SyncConsentPolicy.observation(before, connection, enrolment, true, afterInstant(before)).allowed)
        assertTrue(SyncConsentPolicy.observation(after, connection, enrolment, true, afterInstant(after)).allowed)
    }

    @Test fun auditGateRejectsObservationValuesAndAllowsNarrowAudit() {
        val ids = ids()
        val identity = SyncIdentity(ids.user, ids.installation, "2601000004202", "2601")
        val connection = SyncConnection(ids.connection, SyncProvider.KOBO, "https://kc-eu.kobotoolbox.org/", "everydayta", OpenRosaXml.DEFAULT_VERSION)
        val enrolment = SyncEnrolment(ids.enrolment, identity, ids.connection, ConsentScope.FUTURE_ONLY, Instant.parse("2026-12-03T12:00:00Z"))
        val audit = event(ids, recordType = "audit", eventType = "sync_disabled", score = null, label = null, levelIndex = null).copy(
            recordUuid = null,
            revision = null,
            trackerUuid = null,
            tracker = null,
            date = null,
            slot = null,
            scheduledTime = null,
            entryType = null,
            scaleType = null,
            status = null,
            recordedAt = null
        )
        val bad = audit.copy(score = BigDecimal.ONE)
        assertTrue(SyncConsentPolicy.audit(audit, connection, enrolment, Instant.parse("2026-12-03T12:00:01Z")).allowed)
        assertFalse(SyncConsentPolicy.audit(bad, connection, enrolment, Instant.parse("2026-12-03T12:00:01Z")).allowed)
    }

    @Test fun odkAppUserUrlIsRetainedAsCredentialButNotDestination() {
        val raw = "https://demo.getodk.org/v1/key/SECRET/projects/7"
        val decoded = ProvisioningDecoder.decode(raw)
        assertEquals(SyncProvider.ODK_CENTRAL, decoded.provider)
        assertEquals("https://demo.getodk.org", decoded.serverUrl)
        assertEquals("7", decoded.projectId)
        assertEquals(raw, decoded.credentials.appUserUrl)
    }

    @Test fun transportRejectsPlaintextAndClassifiesConflictsAsAmbiguous() {
        assertFails { OpenRosaEndpoints("http://example.test/formList", "https://example.test/submission").validate() }
        assertEquals(SubmissionResult.ALREADY_ACCEPTED,
            OpenRosaTransport().classifySubmission(OpenRosaHttpResponse(409, emptyMap(), ByteArray(0))))
        assertEquals(SubmissionResult.TRANSIENT_FAILURE,
            OpenRosaTransport().classifySubmission(OpenRosaHttpResponse(503, emptyMap(), ByteArray(0))))
    }

    @Test fun multipartSubmissionMarksXmlAsUploadedFile() {
        val body = String(openRosaMultipartBody("boundary", "<data/>".toByteArray()), Charsets.UTF_8)
        assertTrue(body.contains(
            "Content-Disposition: form-data; name=\"xml_submission_file\"; filename=\"everydayta.xml\""
        ))
        assertTrue(body.contains("Content-Type: text/xml\r\n\r\n<data/>"))
        assertTrue(body.endsWith("\r\n--boundary--\r\n"))
    }

    @Test fun observationRecordIdentityIsStableWhileEventIdentityChanges() {
        val trackerUuid = UUID.randomUUID().toString()
        val tracker = Tracker(0, "Mood", ScaleSemantics.likertLabels, 0, 12, 0, false, uuid = trackerUuid)
        val ids = ids()
        val identity = SyncIdentity(ids.user, ids.installation, "2601000004202", "2601")
        val first = SyncEventFactory.score(
            tracker, java.time.LocalDate.of(2026, 12, 3), java.time.LocalTime.NOON, 4, 1, identity,
            ids.enrolment, ids.connection, Instant.parse("2026-12-03T12:01:00Z")
        )
        val second = SyncEventFactory.score(
            tracker, java.time.LocalDate.of(2026, 12, 3), java.time.LocalTime.NOON, 5, 2, identity,
            ids.enrolment, ids.connection, Instant.parse("2026-12-03T12:02:00Z")
        )
        assertEquals(first.recordUuid, second.recordUuid)
        assertFalse(first.eventUuid == second.eventUuid)
        assertEquals(BigDecimal("4"), first.score)
        assertEquals("Good", first.label)
        assertEquals("update", second.eventType)
    }

    @Test fun historicalObservationCanPreserveAnOldScheduleTime() {
        val trackerUuid = UUID.randomUUID().toString()
        val tracker = Tracker(
            0, "Mood", ScaleSemantics.likertLabels, 0, 12, 0, false,
            uuid = trackerUuid
        )
        val ids = ids()
        val identity = SyncIdentity(ids.user, ids.installation, "2601000004202", "2601")
        val event = SyncEventFactory.score(
            tracker, java.time.LocalDate.of(2026, 12, 2), java.time.LocalTime.of(8, 30), 3, 1,
            identity, ids.enrolment, ids.connection, Instant.parse("2026-12-02T08:31:00Z"),
            Instant.parse("2026-12-03T12:00:00Z"), allowHistoricalTime = true,
            consentScope = ConsentScope.HISTORICAL_BACKFILL.name
        )
        assertTrue(event.slot == null)
        assertEquals("08:30", event.scheduledTime)
        assertEquals(ConsentScope.HISTORICAL_BACKFILL.name, event.consentScope)
    }

    @Test fun multiSelectAndCourseEventsHaveIndependentStableRecordIdentities() {
        val ids = ids()
        val identity = SyncIdentity(ids.user, ids.installation, "2601000004202", "2601")
        val day = java.time.LocalDate.of(2026, 12, 3)
        val multi = Tracker(
            0, "Symptoms", ScaleSemantics.likertLabels, 0, 9, 0, false,
            uuid = UUID.randomUUID().toString(), selectionMode = SelectionMode.MULTIPLE
        )
        val first = SyncEventFactory.multiSelection(
            multi, day, java.time.LocalTime.of(9, 0), 1, 1, identity,
            ids.enrolment, ids.connection, Instant.parse("2026-12-03T09:01:00Z")
        )
        val deleted = SyncEventFactory.multiSelection(
            multi, day, java.time.LocalTime.of(9, 0), 1, 2, identity,
            ids.enrolment, ids.connection, null, deleted = true
        )
        assertEquals("multi_select", first.entryType)
        assertEquals(first.recordUuid, deleted.recordUuid)
        assertEquals("delete", deleted.eventType)
        assertFalse(OpenRosaXml.serialize(deleted).contains("<label>"))

        val course = Tracker(
            0, "Course", ScaleSemantics.doneNotDoneLabels, 0, 8, 0, false,
            uuid = UUID.randomUUID().toString(), hasCourse = true,
            scaleType = ScaleSemantics.DONE_NOT_DONE
        )
        val occurrence = ScheduledOccurrence(day, 0, 0, java.time.LocalTime.of(8, 0), "Morning dose")
        val taken = SyncEventFactory.course(
            course, occurrence, DoseStatus.TAKEN, 1, identity,
            ids.enrolment, ids.connection, Instant.parse("2026-12-03T08:02:00Z")
        )
        assertEquals("course", taken.entryType)
        assertEquals("taken", taken.status)
        assertEquals("Morning dose", taken.doseLabel)
    }

    @Test fun trackerSharingChangesAreTrackerScopedAuditEvents() {
        val ids = ids()
        val trackerUuid = UUID.randomUUID().toString()
        val identity = SyncIdentity(ids.user, ids.installation, "2601000004202", "2601")
        val disabled = SyncEventFactory.trackerSharingChanged(
            trackerUuid, false, identity, ids.enrolment, ids.connection,
            Instant.parse("2026-12-03T12:00:00Z")
        )
        val enabled = SyncEventFactory.trackerSharingChanged(
            trackerUuid, true, identity, ids.enrolment, ids.connection,
            Instant.parse("2026-12-03T12:01:00Z")
        )

        assertEquals("audit", disabled.recordType)
        assertEquals("tracker_sync_disabled", disabled.eventType)
        assertEquals("tracker_sync_enabled", enabled.eventType)
        assertEquals(trackerUuid, disabled.trackerUuid)
        assertEquals(null, disabled.recordUuid)
        assertFalse(OpenRosaXml.serialize(disabled).contains("<score>"))
    }

    @Test fun missedObservationIsAResolvableNotObservedRevision() {
        val ids = ids()
        val tracker = Tracker(0, "Mood", ScaleSemantics.likertLabels, 0, 12, 0, false,
            uuid = UUID.randomUUID().toString())
        val identity = SyncIdentity(ids.user, ids.installation, "2601000004202", "2601")
        val missed = SyncEventFactory.missed(
            tracker, java.time.LocalDate.of(2026, 12, 3), java.time.LocalTime.NOON, 1,
            identity, ids.enrolment, ids.connection, Instant.parse("2026-12-04T03:00:00Z"),
            ConsentScope.FUTURE_ONLY.name
        )
        val recorded = SyncEventFactory.score(
            tracker, java.time.LocalDate.of(2026, 12, 3), java.time.LocalTime.NOON, 4, 2,
            identity, ids.enrolment, ids.connection, Instant.parse("2026-12-04T10:00:00Z"),
            status = "observed"
        )
        assertEquals("not_observed", missed.status)
        assertEquals("create", missed.eventType)
        assertEquals("update", recorded.eventType)
        assertEquals(missed.recordUuid, recorded.recordUuid)
        assertEquals("observed", recorded.status)
    }

    @Test fun missedEntryPolicyRequiresExplicitTrackerOptIn() {
        val tracker = Tracker(
            0, "Ad hoc", ScaleSemantics.likertLabels, 0, 12, 0, false,
            uuid = UUID.randomUUID().toString()
        )
        assertFalse(MissedEntryManager.eligible(tracker))
        assertTrue(MissedEntryManager.eligible(tracker.copy(missedReminders = true)))
        assertFalse(MissedEntryManager.eligible(tracker.copy(missedReminders = true, paused = true)))
        assertFalse(MissedEntryManager.eligible(tracker.copy(missedReminders = true, hasCourse = true)))
    }

    @Test fun odkAdapterBuildsProjectScopedOpenRosaEndpointsFromSecretUrl() {
        val destination = ProvisioningDecoder.decode("https://demo.getodk.org/v1/key/SECRET/projects/7")
        val endpoints = OdkCentralAdapter.endpoints(destination)
        assertEquals("https://demo.getodk.org/v1/key/SECRET/projects/7/formList", endpoints.formListUrl)
        assertEquals("https://demo.getodk.org/v1/key/SECRET/projects/7/submission", endpoints.submissionUrl)
        assertFails { OdkCentralAdapter.endpoints(destination.copy(projectId = "8")) }
    }

    @Test fun odkAdapterRebindsPlainFormListDownloadToAppUserScope() {
        val destination = ProvisioningDecoder.decode("https://demo.getodk.org/v1/key/SECRET/projects/7")
        assertEquals(
            "https://demo.getodk.org/v1/key/SECRET/projects/7/forms/everydayta.xml",
            OdkCentralAdapter.authenticatedFormDefinitionUrl(
                destination, "https://demo.getodk.org/v1/projects/7/forms/everydayta.xml"
            )
        )
        assertFails {
            OdkCentralAdapter.authenticatedFormDefinitionUrl(
                destination, "https://other.example/v1/projects/7/forms/everydayta.xml"
            )
        }
    }

    private fun afterInstant(event: OpenRosaEvent) = Instant.parse(event.createdAt).plusSeconds(1)
    private data class Ids(val event: String, val user: String, val installation: String, val enrolment: String, val connection: String)
    private fun ids() = Ids(UUID.randomUUID().toString(), UUID.randomUUID().toString(), UUID.randomUUID().toString(), UUID.randomUUID().toString(), UUID.randomUUID().toString())
    private fun event(
        ids: Ids,
        event: String = ids.event,
        recordType: String = "observation",
        eventType: String = "create",
        tracker: String? = "Mood",
        createdAt: String = "2026-12-03T12:01:00Z",
        score: BigDecimal? = BigDecimal("3.5"),
        label: String? = "Good",
        levelIndex: Int? = 4
    ) = OpenRosaEvent(event, UUID.randomUUID().toString(), recordType, eventType, 1,
        UUID.randomUUID().toString(), tracker, null, null, "2026-12-03", 0, "12:00:00",
        "single_score", score, label, levelIndex, "likert", null, "RECORDED", createdAt,
        createdAt, ids.installation, ids.user, "2601000004202", "2601", ids.enrolment, ids.connection,
        ConsentScope.FUTURE_ONLY.name, createdAt)
    private fun assertFails(block: () -> Unit) { runCatching(block).onSuccess { error("Expected failure") } }
}
