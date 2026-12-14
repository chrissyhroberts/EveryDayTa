package com.everydayta.app

import java.time.Instant
import java.util.UUID

enum class ConsentScope { FUTURE_ONLY, HISTORICAL_BACKFILL }

data class SyncEnrolment(
    val enrolmentUuid: String,
    val identity: SyncIdentity,
    val connectionUuid: String,
    val consentScope: ConsentScope,
    val consentGrantedAt: Instant,
    val active: Boolean = true,
    val globalSharingEnabled: Boolean = false
) {
    fun validate(): SyncEnrolment {
        require(isSyncUuid(enrolmentUuid)) { "Enrolment UUID is invalid" }
        require(isSyncUuid(connectionUuid)) { "Connection UUID is invalid" }
        identity.validated()
        return this
    }
}

data class SyncConnection(
    val connectionUuid: String,
    val provider: SyncProvider,
    val serverUrl: String,
    val formId: String,
    val formVersion: String,
    val compatible: Boolean = true
) {
    fun validate(): SyncConnection {
        require(isSyncUuid(connectionUuid)) { "Connection UUID is invalid" }
        require(isSyncHttpsUrl(serverUrl)) { "Sync destinations must use HTTPS" }
        require(formId == OpenRosaXml.DEFAULT_FORM_ID) { "Unsupported receiving form" }
        require(formVersion.isNotBlank() && formVersion.length <= 100) { "Form version is invalid" }
        return this
    }
}

data class SyncDecision(val allowed: Boolean, val reason: String? = null) {
    companion object {
        fun allowed() = SyncDecision(true)
        fun denied(reason: String) = SyncDecision(false, reason)
    }
}

object SyncConsentPolicy {
    fun observation(
        event: OpenRosaEvent,
        connection: SyncConnection,
        enrolment: SyncEnrolment,
        trackerSharingEnabled: Boolean,
        now: Instant = Instant.now()
    ): SyncDecision {
        return common(event, connection, enrolment, now).let { decision ->
            if (!decision.allowed) decision
            else if (!enrolment.globalSharingEnabled) SyncDecision.denied("Global sharing is disabled")
            else if (!trackerSharingEnabled) SyncDecision.denied("Tracker sharing is disabled")
            else if (event.recordType != "observation") SyncDecision.denied("Observation dispatch requires an observation event")
            else if (enrolment.consentScope == ConsentScope.FUTURE_ONLY &&
                Instant.parse(event.createdAt).isBefore(enrolment.consentGrantedAt)) {
                SyncDecision.denied("This record predates future-only consent")
            } else SyncDecision.allowed()
        }
    }

    fun audit(
        event: OpenRosaEvent,
        connection: SyncConnection,
        enrolment: SyncEnrolment,
        now: Instant = Instant.now()
    ): SyncDecision {
        val common = common(event, connection, enrolment, now)
        if (!common.allowed) return common
        return if (event.recordType == "audit" && event.score == null && event.label == null && event.levelIndex == null) {
            SyncDecision.allowed()
        } else SyncDecision.denied("Audit events must not contain observation values")
    }

    private fun common(
        event: OpenRosaEvent,
        connection: SyncConnection,
        enrolment: SyncEnrolment,
        now: Instant
    ): SyncDecision {
        runCatching { event.validate() }.getOrElse { return SyncDecision.denied(it.message ?: "Invalid event") }
        runCatching { connection.validate() }.getOrElse { return SyncDecision.denied(it.message ?: "Invalid connection") }
        runCatching { enrolment.validate() }.getOrElse { return SyncDecision.denied(it.message ?: "Invalid enrolment") }
        if (!enrolment.active) return SyncDecision.denied("Enrolment is inactive")
        if (enrolment.connectionUuid != connection.connectionUuid || event.connectionUuid != connection.connectionUuid)
            return SyncDecision.denied("Destination binding does not match")
        if (event.enrolmentUuid != enrolment.enrolmentUuid || event.participantId != enrolment.identity.participantId)
            return SyncDecision.denied("Participant binding does not match")
        if (!connection.compatible) return SyncDecision.denied("Form contract is incompatible")
        if (now.isBefore(enrolment.consentGrantedAt)) return SyncDecision.denied("Consent is not yet effective")
        return SyncDecision.allowed()
    }
}

private fun isSyncUuid(value: String): Boolean = runCatching { UUID.fromString(value) }.isSuccess
private fun isSyncHttpsUrl(value: String): Boolean = runCatching {
    val uri = java.net.URI(value)
    uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.fragment == null
}.getOrDefault(false)
