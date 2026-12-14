package com.everydayta.app

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.math.min

data class SyncSetupInput(val appUserUrl: String, val participantId: String, val studyId: String)

data class SyncTrackerState(
    val uuid: String,
    val name: String,
    val enabled: Boolean,
    val historyCount: Int,
    val supported: Boolean = true,
    val historyUploaded: Boolean = false,
    val pending: Int = 0,
    val retryable: Int = 0,
    val rejected: Int = 0,
    val blocked: Int = 0,
    val acknowledged: Int = 0,
    val superseded: Int = 0
)

data class SyncUiState(
    val configured: Boolean = false,
    val provider: SyncProvider? = null,
    val serverUrl: String? = null,
    val participantId: String? = null,
    val studyId: String? = null,
    val globalSharingEnabled: Boolean = false,
    val compatible: Boolean = false,
    val pending: Int = 0,
    val retryable: Int = 0,
    val acknowledged: Int = 0,
    val permanent: Int = 0,
    val blocked: Int = 0,
    val latestError: String? = null,
    val superseded: Int = 0,
    val trackers: List<SyncTrackerState> = emptyList()
)

data class SyncRunResult(
    val attempted: Int,
    val acknowledged: Int,
    val retryable: Int,
    val permanent: Int,
    val blocked: Int,
    val message: String,
    val remaining: Int = 0
)

/** App-facing sync boundary. The UI never receives or logs provider credentials. */
class SyncCoordinator(private val context: Context) {
    fun readUiState(): SyncUiState = Store(context).use { store ->
        val configuration = SyncConfigurationRepository(store)
        val enrolment = configuration.activeEnrolment() ?: return@use SyncUiState()
        val connection = configuration.connection(enrolment.connectionUuid) ?: return@use SyncUiState()
        val counts = SyncOutboxRepository(store).counts()
        val outbox = SyncOutboxRepository(store)
        val trackerCounts = outbox.countsByTracker(connection.connectionUuid, enrolment.enrolmentUuid)
        val trackerStates = store.trackers().map { tracker ->
            // Ordinary trackers are all represented by the receiving form. Measurement
            // trackers have a separate schema and remain outside this queue for now.
            val supported = true
            val delivery = trackerCounts[tracker.uuid]
            val historyCount = when {
                tracker.hasCourse -> store.courseRecords(tracker.id).size
                tracker.selectionMode == SelectionMode.MULTIPLE -> store.multiSelectionObservations(tracker.id).size
                else -> store.timedObservations(tracker.id).size
            }
            SyncTrackerState(
                tracker.uuid,
                tracker.name,
                supported && configuration.trackerSharingEnabled(tracker.uuid),
                historyCount,
                supported,
                outbox.historicalUploadComplete(
                    connection.connectionUuid,
                    enrolment.enrolmentUuid,
                    tracker.uuid,
                    historyCount
                ),
                delivery?.get(SyncOutboxState.PENDING) ?: 0,
                delivery?.get(SyncOutboxState.RETRYABLE_FAILURE) ?: 0,
                delivery?.get(SyncOutboxState.PERMANENT_FAILURE) ?: 0,
                delivery?.get(SyncOutboxState.BLOCKED_BY_CONSENT) ?: 0,
                delivery?.get(SyncOutboxState.ACKNOWLEDGED) ?: 0,
                delivery?.get(SyncOutboxState.SUPERSEDED) ?: 0
            )
        }
        SyncUiState(
            configured = true,
            provider = connection.provider,
            serverUrl = connection.serverUrl,
            participantId = enrolment.identity.participantId,
            studyId = enrolment.identity.studyId,
            globalSharingEnabled = enrolment.globalSharingEnabled,
            compatible = connection.compatible,
            pending = counts[SyncOutboxState.PENDING],
            retryable = counts[SyncOutboxState.RETRYABLE_FAILURE],
            acknowledged = counts[SyncOutboxState.ACKNOWLEDGED],
            permanent = counts[SyncOutboxState.PERMANENT_FAILURE],
            blocked = counts[SyncOutboxState.BLOCKED_BY_CONSENT],
            latestError = outbox.latestError(connection.connectionUuid, enrolment.enrolmentUuid),
            superseded = counts[SyncOutboxState.SUPERSEDED],
            trackers = trackerStates
        )
    }

    /**
     * Validates the restricted Central App User URL and verifies the uploaded
     * form before anything is persisted. This is intentionally ODK-only until
     * Kobo's exact deployment-specific submission route is fixture-verified.
     */
    fun configureAndEnable(input: SyncSetupInput, trackerUuids: List<String>): SyncUiState {
        val destination = ProvisioningDecoder.decode(input.appUserUrl)
        require(destination.provider == SyncProvider.ODK_CENTRAL) {
            "This build can connect to ODK Central App User URLs; Kobo needs a verified submission endpoint"
        }
        val endpoints = OdkCentralAdapter.endpoints(destination)
        val transport = OpenRosaTransport()
        val formList = transport.get(endpoints.formListUrl, destination.credentials)
        require(formList.statusCode in 200..299) { "Central form list request returned HTTP ${formList.statusCode}" }
        val selected = when (val selection = OpenRosaFormSelector.select(OpenRosaXml.parseFormList(formList.bodyText()))) {
            is FormSelection.Selected -> selection.form
            is FormSelection.NeedsSelection -> error("More than one compatible EveryDayTa form is published")
        }
        require(selected.version == OpenRosaXml.DEFAULT_VERSION) {
            "Central has EveryDayTa form version ${selected.version}; app expects ${OpenRosaXml.DEFAULT_VERSION}"
        }
        val formUrl = OdkCentralAdapter.authenticatedFormDefinitionUrl(destination, selected.downloadUrl)
        val formDefinition = transport.get(formUrl, destination.credentials)
        require(formDefinition.statusCode in 200..299) {
            "Central form download returned HTTP ${formDefinition.statusCode}; check App User Form Access"
        }
        OpenRosaXml.validateFormDefinition(formDefinition.bodyText(), OpenRosaXml.defaultContract())

        require(input.studyId.length == 4 && input.studyId.all { it in '0'..'9' }) {
            "Study ID must be the four ASCII digits at the start of the participant code"
        }
        val identityInput = ParticipantCodeValidator.validate(input.participantId, input.studyId)
        val now = Instant.now()
        Store(context).use { store ->
            val configuration = SyncConfigurationRepository(store)
            configuration.activeEnrolment()?.let { previous ->
                configuration.disconnect(previous.connectionUuid, now)
                SecureCredentialVault(context).remove(previous.connectionUuid)
            }
            val (userUuid, installationUuid) = configuration.localIdentity()
            val connection = SyncConnection(
                connectionUuid = UUID.randomUUID().toString(),
                provider = SyncProvider.ODK_CENTRAL,
                serverUrl = destination.serverUrl,
                formId = selected.formId,
                formVersion = selected.version,
                compatible = true
            )
            val enrolment = SyncEnrolment(
                enrolmentUuid = UUID.randomUUID().toString(),
                identity = SyncIdentity(userUuid, installationUuid, identityInput.canonical, input.studyId),
                connectionUuid = connection.connectionUuid,
                consentScope = ConsentScope.FUTURE_ONLY,
                consentGrantedAt = now,
                active = true,
                globalSharingEnabled = true
            )
            configuration.saveConnection(connection, now)
            SecureCredentialVault(context).put(connection.connectionUuid, destination.credentials)
            configuration.saveEnrolment(enrolment)
            trackerUuids.distinct().forEach { trackerUuid ->
                require(runCatching { UUID.fromString(trackerUuid) }.isSuccess) { "Tracker UUID is invalid" }
                store.trackers().firstOrNull { it.uuid == trackerUuid }
                    ?.let { configuration.setTrackerSharing(trackerUuid, true, now) }
            }
        }
        enqueueMissedEntries(AppDay.now().minusDays(7), AppDay.now().minusDays(1))
        BackgroundSyncScheduler.ensureScheduled(context)
        BackgroundSyncScheduler.requestImmediate(context)
        return readUiState()
    }

    fun setTrackerSharing(trackerUuid: String, enabled: Boolean): SyncUiState {
        Store(context).use { store ->
            val configuration = SyncConfigurationRepository(store)
            val enrolment = configuration.activeEnrolment() ?: error("Sync is not configured")
            val connection = configuration.connection(enrolment.connectionUuid) ?: error("Sync destination is unavailable")
            val tracker = store.trackers().firstOrNull { it.uuid == trackerUuid } ?: error("Tracker is unavailable")
            val now = Instant.now()
            val event = SyncEventFactory.trackerSharingChanged(
                tracker.uuid, enabled, enrolment.identity, enrolment.enrolmentUuid, connection.connectionUuid, now
            )
            val decision = SyncConsentPolicy.audit(event, connection, enrolment, now)
            require(decision.allowed) { decision.reason ?: "Tracker sharing notification is not allowed" }
            configuration.setTrackerSharing(trackerUuid, enabled, now)
            val outbox = SyncOutboxRepository(store)
            outbox.appendAudit(event)
            outbox.enqueue(event, connection)
        }
        if (enabled) enqueueMissedEntries(AppDay.now().minusDays(7), AppDay.now().minusDays(1), trackerUuid)
        BackgroundSyncScheduler.ensureScheduled(context)
        BackgroundSyncScheduler.requestImmediate(context)
        return readUiState()
    }

    /** Queues existing history once per stable record identity. */
    fun enqueueHistory(trackerUuid: String): Int = Store(context).use { store ->
        val configuration = SyncConfigurationRepository(store)
        val enrolment = configuration.activeEnrolment() ?: error("Sync is not configured")
        val connection = configuration.connection(enrolment.connectionUuid) ?: error("Sync destination is unavailable")
        require(enrolment.globalSharingEnabled) { "Sharing is disabled" }
        require(configuration.trackerSharingEnabled(trackerUuid)) { "Enable sharing for this tracker first" }
        val tracker = store.trackers().firstOrNull { it.uuid == trackerUuid } ?: error("Tracker is unavailable")
        val now = Instant.now()
        val outbox = SyncOutboxRepository(store)
        val revisions = SyncRevisionRepository(store)
        var queued = 0
        fun enqueue(event: OpenRosaEvent) {
            // A record already queued or acknowledged for this destination does not
            // need a second historical submission, regardless of which consent scope
            // originally created that delivery.
            if (outbox.hasLiveRecord(
                    connection.connectionUuid, enrolment.enrolmentUuid, event.recordUuid!!
                )) return
            val decision = SyncConsentPolicy.observation(
                event, connection, enrolment.copy(consentScope = ConsentScope.HISTORICAL_BACKFILL), true, now
            )
            if (decision.allowed) { outbox.enqueue(event, connection); queued++ }
        }
        when {
            tracker.hasCourse -> {
                val plan = store.fixedCourse(tracker.id) ?: error("Course schedule is unavailable")
                store.courseRecords(tracker.id).forEach { (key, record) ->
                    val occurrence = plan.eventsOn(key.date).firstOrNull { it.slot == key.slot }
                        ?: return@forEach
                    val recordUuid = SyncRecordKeys.courseOccurrence(tracker.uuid, key.date, key.slot)
                    enqueue(SyncEventFactory.course(
                        tracker, occurrence, record.status, revisions.next(recordUuid, now), enrolment.identity,
                        enrolment.enrolmentUuid, connection.connectionUuid,
                        runCatching { Instant.parse(record.recordedAt) }.getOrNull(), now,
                        ConsentScope.HISTORICAL_BACKFILL.name
                    ))
                }
            }
            tracker.selectionMode == SelectionMode.MULTIPLE -> {
                store.multiSelectionObservations(tracker.id).forEach { observation ->
                    val recordUuid = SyncRecordKeys.multiSelectionOccurrence(
                        tracker.uuid, observation.date, observation.time, observation.itemIndex
                    )
                    enqueue(SyncEventFactory.multiSelection(
                        tracker, observation.date, observation.time, observation.itemIndex,
                        revisions.next(recordUuid, now), enrolment.identity, enrolment.enrolmentUuid,
                        connection.connectionUuid, runCatching { Instant.parse(observation.recordedAt) }.getOrNull(),
                        now, consentScope = ConsentScope.HISTORICAL_BACKFILL.name
                    ))
                }
            }
            else -> store.timedObservations(tracker.id).forEach { observation ->
                val recordUuid = SyncRecordKeys.trackerOccurrence(tracker.uuid, observation.date, observation.time)
                enqueue(SyncEventFactory.score(
                    tracker, observation.date, observation.time, observation.score,
                    revisions.next(recordUuid, now), enrolment.identity, enrolment.enrolmentUuid,
                    connection.connectionUuid, runCatching { Instant.parse(observation.recordedAt) }.getOrNull() ?: now,
                    now, allowHistoricalTime = true, consentScope = ConsentScope.HISTORICAL_BACKFILL.name
                ))
            }
        }
        if (queued > 0) {
            BackgroundSyncScheduler.ensureScheduled(context)
            BackgroundSyncScheduler.requestImmediate(context)
        }
        queued
    }

    /** Queues unresolved scheduled misses without duplicating an existing record revision. */
    fun enqueueMissedEntries(from: LocalDate, to: LocalDate, onlyTrackerUuid: String? = null): Int =
        Store(context).use { store ->
            val configuration = SyncConfigurationRepository(store)
            val enrolment = configuration.activeEnrolment() ?: return@use 0
            val connection = configuration.connection(enrolment.connectionUuid) ?: return@use 0
            if (!enrolment.active || !enrolment.globalSharingEnabled || !connection.compatible) return@use 0
            val identity = enrolment.identity.validated()
            val outbox = SyncOutboxRepository(store)
            val misses = MissedOccurrenceRepository(store).unresolvedBetween(from, to)
                .filter { onlyTrackerUuid == null || it.trackerUuid == onlyTrackerUuid }
            var queued = 0
            misses.forEach { miss ->
                val tracker = store.trackers().firstOrNull { it.uuid == miss.trackerUuid } ?: return@forEach
                if (!MissedEntryManager.eligible(tracker) ||
                    !configuration.trackerSharingEnabled(tracker.uuid) ||
                    outbox.hasRecord(connection.connectionUuid, enrolment.enrolmentUuid, miss.recordUuid)) return@forEach
                val now = Instant.now()
                val event = SyncEventFactory.missed(
                    tracker, miss.day, miss.scheduledTime,
                    SyncRevisionRepository(store).next(miss.recordUuid, now), identity,
                    enrolment.enrolmentUuid, connection.connectionUuid, now,
                    ConsentScope.FUTURE_ONLY.name
                )
                val decision = SyncConsentPolicy.observation(event, connection, enrolment, true, now)
                if (decision.allowed) {
                    outbox.enqueue(event, connection)
                    queued++
                }
            }
            if (queued > 0) {
                BackgroundSyncScheduler.ensureScheduled(context)
                BackgroundSyncScheduler.requestImmediate(context)
            }
            queued
        }

    fun retryFailed(): Int = Store(context).use { store ->
        val configuration = SyncConfigurationRepository(store)
        val enrolment = configuration.activeEnrolment() ?: return@use 0
        SyncOutboxRepository(store).retryPermanentFailures(
            enrolment.connectionUuid,
            enrolment.enrolmentUuid
        )
    }

    fun disconnect() {
        Store(context).use { store ->
            val configuration = SyncConfigurationRepository(store)
            val enrolment = configuration.activeEnrolment() ?: return
            configuration.disconnect(enrolment.connectionUuid)
            SecureCredentialVault(context).remove(enrolment.connectionUuid)
        }
        BackgroundSyncScheduler.cancel(context)
    }

    /** Creates the immutable observation after the local score has committed. */
    fun enqueueDailyScore(store: Store, trackerId: Long, day: LocalDate, value: Int?): Boolean {
        val tracker = store.trackers().firstOrNull { it.id == trackerId } ?: return false
        if (value != null) resolveMissed(store, tracker, day, tracker.timesOn(day).first())
        val configuration = SyncConfigurationRepository(store)
        val enrolment = configuration.activeEnrolment() ?: return false
        val connection = configuration.connection(enrolment.connectionUuid) ?: return false
        if (tracker.selectionMode != SelectionMode.ONE) return false
        val time = tracker.timesOn(day).first()
        return enqueueDailyScoreAtTime(store, tracker, day, time, value, enrolment, connection, configuration)
    }

    fun enqueueDailyScoreAtTime(
        store: Store,
        trackerId: Long,
        day: LocalDate,
        time: java.time.LocalTime,
        value: Int?,
        allowHistoricalTime: Boolean = false
    ): Boolean {
        val tracker = store.trackers().firstOrNull { it.id == trackerId } ?: return false
        if (value != null) resolveMissed(store, tracker, day, time)
        val configuration = SyncConfigurationRepository(store)
        val enrolment = configuration.activeEnrolment() ?: return false
        val connection = configuration.connection(enrolment.connectionUuid) ?: return false
        if (tracker.selectionMode != SelectionMode.ONE) return false
        return enqueueDailyScoreAtTime(store, tracker, day, time, value, enrolment, connection, configuration,
            allowHistoricalTime)
    }

    fun enqueueMultiSelectionChange(
        store: Store,
        trackerId: Long,
        day: LocalDate,
        time: java.time.LocalTime,
        previous: Set<Int>,
        selected: Set<Int>
    ): Int {
        val tracker = store.trackers().firstOrNull { it.id == trackerId } ?: return 0
        if (tracker.selectionMode != SelectionMode.MULTIPLE) return 0
        val configuration = SyncConfigurationRepository(store)
        val enrolment = configuration.activeEnrolment() ?: return 0
        val connection = configuration.connection(enrolment.connectionUuid) ?: return 0
        if (!enrolment.active || !enrolment.globalSharingEnabled || !connection.compatible ||
            !configuration.trackerSharingEnabled(tracker.uuid)) return 0
        val now = Instant.now()
        val identity = enrolment.identity.validated()
        val revisions = SyncRevisionRepository(store)
        val outbox = SyncOutboxRepository(store)
        var queued = 0
        (selected - previous).forEach { itemIndex ->
            val recordUuid = SyncRecordKeys.multiSelectionOccurrence(tracker.uuid, day, time, itemIndex)
            val recordedAt = store.multiSelectionObservations(tracker.id)
                .firstOrNull { it.date == day && it.time == time && it.itemIndex == itemIndex }
                ?.recordedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
            val event = SyncEventFactory.multiSelection(
                tracker, day, time, itemIndex, revisions.next(recordUuid, now), identity,
                enrolment.enrolmentUuid, connection.connectionUuid, recordedAt, now
            )
            val decision = SyncConsentPolicy.observation(event, connection, enrolment, true, now)
            if (decision.allowed) { outbox.enqueue(event, connection); queued++ }
        }
        (previous - selected).forEach { itemIndex ->
            val recordUuid = SyncRecordKeys.multiSelectionOccurrence(tracker.uuid, day, time, itemIndex)
            val event = SyncEventFactory.multiSelection(
                tracker, day, time, itemIndex, revisions.next(recordUuid, now), identity,
                enrolment.enrolmentUuid, connection.connectionUuid, null, now, deleted = true
            )
            val decision = SyncConsentPolicy.observation(event, connection, enrolment, true, now)
            if (decision.allowed) { outbox.enqueue(event, connection); queued++ }
        }
        if (queued > 0) {
            BackgroundSyncScheduler.ensureScheduled(context)
            BackgroundSyncScheduler.requestImmediate(context)
        }
        return queued
    }

    fun enqueueCourseDose(
        store: Store,
        trackerId: Long,
        day: LocalDate,
        slot: Int,
        status: DoseStatus?,
        changed: Boolean = true
    ): Boolean {
        if (!changed) return false
        val tracker = store.trackers().firstOrNull { it.id == trackerId } ?: return false
        if (!tracker.hasCourse) return false
        val plan = store.fixedCourse(tracker.id) ?: return false
        val occurrence = plan.eventsOn(day).firstOrNull { it.slot == slot } ?: return false
        val configuration = SyncConfigurationRepository(store)
        val enrolment = configuration.activeEnrolment() ?: return false
        val connection = configuration.connection(enrolment.connectionUuid) ?: return false
        if (!enrolment.active || !enrolment.globalSharingEnabled || !connection.compatible ||
            !configuration.trackerSharingEnabled(tracker.uuid)) return false
        val now = Instant.now()
        val recordUuid = SyncRecordKeys.courseOccurrence(tracker.uuid, day, slot)
        val recordedAt = status?.let {
            store.courseRecords(tracker.id)[OccurrenceKey(day, slot)]?.recordedAt
                ?.let { raw -> runCatching { Instant.parse(raw) }.getOrNull() }
        }
        val event = SyncEventFactory.course(
            tracker, occurrence, status, SyncRevisionRepository(store).next(recordUuid, now),
            enrolment.identity.validated(), enrolment.enrolmentUuid, connection.connectionUuid,
            recordedAt, now
        )
        val decision = SyncConsentPolicy.observation(event, connection, enrolment, true, now)
        if (!decision.allowed) return false
        SyncOutboxRepository(store).enqueue(event, connection)
        BackgroundSyncScheduler.ensureScheduled(context)
        BackgroundSyncScheduler.requestImmediate(context)
        return true
    }

    private fun enqueueDailyScoreAtTime(
        store: Store,
        tracker: Tracker,
        day: LocalDate,
        time: java.time.LocalTime,
        value: Int?,
        enrolment: SyncEnrolment,
        connection: SyncConnection,
        configuration: SyncConfigurationRepository,
        allowHistoricalTime: Boolean = false
    ): Boolean {
        if (!enrolment.active || !enrolment.globalSharingEnabled || !connection.compatible ||
            !configuration.trackerSharingEnabled(tracker.uuid)) return false
        val now = Instant.now()
        val recordUuid = SyncRecordKeys.trackerOccurrence(tracker.uuid, day, time)
        val revision = SyncRevisionRepository(store).next(recordUuid, now)
        val identity = enrolment.identity.validated()
        val event = if (value == null) {
            SyncEventFactory.deleted(
                tracker, day, time, revision, identity, enrolment.enrolmentUuid,
                connection.connectionUuid, now, allowHistoricalTime = allowHistoricalTime
            )
        } else {
            SyncEventFactory.score(
                tracker, day, time, value, revision, identity, enrolment.enrolmentUuid,
                connection.connectionUuid, now, allowHistoricalTime = allowHistoricalTime
            )
        }
        val decision = SyncConsentPolicy.observation(
            event, connection, enrolment, true, now
        )
        if (!decision.allowed) return false
        SyncOutboxRepository(store).enqueue(event, connection)
        BackgroundSyncScheduler.ensureScheduled(context)
        BackgroundSyncScheduler.requestImmediate(context)
        return true
    }

    private fun resolveMissed(store: Store, tracker: Tracker, day: LocalDate, time: java.time.LocalTime) {
        MissedOccurrenceRepository(store).resolve(
            SyncRecordKeys.trackerOccurrence(tracker.uuid, day, time)
        )
    }

    fun syncNow(): SyncRunResult = Store(context).use { store ->
        val configuration = SyncConfigurationRepository(store)
        val enrolment = configuration.activeEnrolment()
            ?: return@use SyncRunResult(0, 0, 0, 0, 0, "Sync is not configured")
        val connection = configuration.connection(enrolment.connectionUuid)
            ?: return@use SyncRunResult(0, 0, 0, 0, 0, "Sync destination is unavailable")
        if (!enrolment.globalSharingEnabled)
            return@use SyncRunResult(0, 0, 0, 0, 0, "Sharing is disabled")
        val credentials = SecureCredentialVault(context).get(connection.connectionUuid)
            ?: return@use SyncRunResult(0, 0, 0, 0, 0, "Central credential is missing")
        val endpoints = when (connection.provider) {
            SyncProvider.ODK_CENTRAL -> OdkCentralAdapter.endpoints(
                ProvisionedDestination(connection.provider, connection.serverUrl, credentials = credentials,
                    projectId = Regex("/projects/([0-9]+)").find(credentials.appUserUrl.orEmpty())?.groupValues?.get(1))
            )
            SyncProvider.KOBO -> return@use SyncRunResult(0, 0, 0, 0, 0, "Kobo dispatch is not enabled until its submission route is verified")
        }
        val outbox = SyncOutboxRepository(store)
        outbox.recoverSending()
        val maxPerRun = 100
        val batchSize = 20
        var attempted = 0
        var acknowledged = 0
        var retryable = 0
        var permanent = 0
        var blocked = 0
        while (attempted < maxPerRun) {
            val ready = outbox.readyFor(
                connection.connectionUuid,
                enrolment.enrolmentUuid,
                min(batchSize, maxPerRun - attempted)
            )
            if (ready.isEmpty()) break
            var progressed = false
            ready.forEach { entry ->
                if (!outbox.markSending(entry.eventUuid)) return@forEach
                progressed = true
                try {
                    val transport = OpenRosaTransport()
                    val response = transport.submit(endpoints.submissionUrl, entry.payload, credentials)
                    val result = transport.classifySubmission(response)
                    val failure = submissionFailure(response)
                    when (result) {
                        SubmissionResult.ACCEPTED,
                        SubmissionResult.ALREADY_ACCEPTED -> { if (outbox.acknowledge(entry.eventUuid)) acknowledged++ }
                        SubmissionResult.TRANSIENT_FAILURE -> {
                            val delaySeconds = min(3600L, 30L * (1L shl entry.attempts.coerceAtMost(7)))
                            if (outbox.retryableFailure(entry.eventUuid, failure, Instant.now().plusSeconds(delaySeconds))) retryable++
                        }
                        SubmissionResult.PERMANENT_FAILURE -> {
                            if (outbox.permanentFailure(entry.eventUuid, failure)) permanent++
                        }
                    }
                } catch (error: Exception) {
                    val detail = "Network request failed (${error.javaClass.simpleName})"
                    if (outbox.retryableFailure(entry.eventUuid, detail, Instant.now().plusSeconds(60))) retryable++
                }
            }
            attempted += ready.size
            if (!progressed) break
        }
        val remaining = outbox.readyFor(connection.connectionUuid, enrolment.enrolmentUuid, 1).size
        val message = "Attempted $attempted · acknowledged $acknowledged · retryable $retryable · rejected $permanent" +
            if (remaining > 0) " · more queued" else ""
        SyncRunResult(attempted, acknowledged, retryable, permanent, blocked, message, remaining)
    }

    private fun submissionFailure(response: OpenRosaHttpResponse): String {
        val body = response.bodyText().replace(Regex("\\s+"), " ").trim()
        return if (body.isBlank()) "HTTP ${response.statusCode}"
        else "HTTP ${response.statusCode}: ${body.take(420)}"
    }
}
