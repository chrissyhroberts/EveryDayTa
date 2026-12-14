package com.everydayta.app

import org.w3c.dom.Document
import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.SAXException

enum class SyncProvider { ODK_CENTRAL, KOBO }

data class OpenRosaFormDescriptor(
    val formId: String,
    val title: String,
    val version: String,
    val downloadUrl: String
)

data class OpenRosaFormContract(
    val formId: String,
    val version: String,
    val rootName: String,
    val requiredFields: Set<String>,
    val requiredChoiceValues: Map<String, Set<String>> = emptyMap()
)

data class OpenRosaEvent(
    val eventUuid: String,
    val recordUuid: String? = null,
    val recordType: String,
    val eventType: String,
    val revision: Int? = null,
    val trackerUuid: String? = null,
    val tracker: String? = null,
    val entityUuid: String? = null,
    val entityLabel: String? = null,
    val date: String? = null,
    val slot: Int? = null,
    val scheduledTime: String? = null,
    val entryType: String? = null,
    val score: BigDecimal? = null,
    val label: String? = null,
    val levelIndex: Int? = null,
    val scaleType: String? = null,
    val doseLabel: String? = null,
    val status: String? = null,
    val recordedAt: String? = null,
    val modifiedAt: String,
    val installationUuid: String,
    val userUuid: String,
    val participantId: String,
    val studyId: String,
    val enrolmentUuid: String,
    val connectionUuid: String,
    val consentScope: String? = null,
    val createdAt: String = modifiedAt
) {
    fun validate(): OpenRosaEvent {
        require(isOpenRosaUuid(eventUuid)) { "Event UUID is invalid" }
        require(recordUuid == null || isOpenRosaUuid(recordUuid)) { "Record UUID is invalid" }
        require(recordType in setOf("observation", "audit")) { "Unsupported record type" }
        if (recordType == "observation") {
            require(eventType in setOf("create", "update", "delete")) { "Unsupported observation event type" }
            require(recordUuid != null && revision != null) { "Observation events require record UUID and revision" }
        } else {
            require(eventType in setOf(
                "participant_enrolled", "participant_withdrawn", "installation_registered",
                "credentials_updated", "connection_established", "connection_removed",
                "sync_enabled", "sync_disabled", "tracker_sync_enabled", "tracker_sync_disabled"
            )) { "Unsupported audit event type" }
            require(recordUuid == null && revision == null) { "Audit events must not carry observation identity" }
            require(
                entityUuid == null && entityLabel == null && date == null && slot == null &&
                    scheduledTime == null && entryType == null && score == null && label == null &&
                    levelIndex == null && scaleType == null && doseLabel == null && status == null &&
                    recordedAt == null && tracker == null
            ) { "Audit events must not carry observation values" }
        }
        require(revision == null || revision > 0) { "Revision must be positive" }
        require(isOpenRosaUuid(installationUuid) && isOpenRosaUuid(userUuid)) { "Identity UUID is invalid" }
        ParticipantCodeValidator.validate(participantId, studyId.takeIf { it.length == 4 })
        require(isOpenRosaUuid(enrolmentUuid) && isOpenRosaUuid(connectionUuid)) { "Enrolment identity is invalid" }
        require(isOpenRosaInstant(modifiedAt) && isOpenRosaInstant(createdAt)) { "Event time is invalid" }
        if (eventType == "delete") {
            require(score == null && label == null && levelIndex == null) {
                "Delete events must not contain observation values"
            }
        }
        return this
    }
}

object OpenRosaXml {
    const val DEFAULT_FORM_ID = "everydayta"
    const val DEFAULT_VERSION = "2026120301"
    // XLSForm's default instance element is <data>; form identity is carried
    // by id="everydayta". The published Central form uses that default.
    const val DEFAULT_ROOT = "data"
    const val MAX_XML_BYTES = 1_000_000
    const val X_OPENROSA_VERSION = "1.0"

    fun serialize(event: OpenRosaEvent, contract: OpenRosaFormContract = defaultContract()): String {
        event.validate()
        require(contract.formId == DEFAULT_FORM_ID) { "Unsupported receiving form" }
        require(contract.version.isNotBlank() && contract.rootName.isXmlName()) { "Invalid form contract" }
        val values = linkedMapOf<String, String?>()
        values["record_uuid"] = event.recordUuid
        values["event_uuid"] = event.eventUuid
        values["record_type"] = event.recordType
        values["event_type"] = event.eventType
        values["revision"] = event.revision?.toString()
        values["tracker_uuid"] = event.trackerUuid
        values["tracker"] = event.tracker
        values["entity_uuid"] = event.entityUuid
        values["entity_label"] = event.entityLabel
        values["date"] = event.date
        values["slot"] = event.slot?.toString()
        values["scheduled_time"] = event.scheduledTime
        values["entry_type"] = event.entryType
        values["score"] = event.score?.toPlainString()
        values["label"] = event.label
        values["level_index"] = event.levelIndex?.toString()
        values["scale_type"] = event.scaleType
        values["dose_label"] = event.doseLabel
        values["status"] = event.status
        values["recorded_at"] = event.recordedAt
        values["modified_at"] = event.modifiedAt
        values["installation_uuid"] = event.installationUuid
        values["user_uuid"] = event.userUuid
        values["participant_id"] = event.participantId
        values["study_id"] = event.studyId
        values["enrolment_uuid"] = event.enrolmentUuid
        values["connection_uuid"] = event.connectionUuid
        values["consent_scope"] = event.consentScope
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
            append('<').append(contract.rootName)
            append(" id=\"").append(escape(contract.formId)).append("\"")
            append(" version=\"").append(escape(contract.version)).append("\">")
            append("<meta><instanceID>uuid:").append(escape(event.eventUuid)).append("</instanceID></meta>")
            values.forEach { (name, value) -> if (value != null) appendElement(name, value) }
            append("</").append(contract.rootName).append('>')
        }
    }

    fun parseFormList(xml: String, maxBytes: Int = MAX_XML_BYTES): List<OpenRosaFormDescriptor> {
        val document = parse(xml, maxBytes)
        require(document.documentElement.localNameOrName() == "xforms") { "Unexpected form-list root" }
        val forms = document.getElementsByTagNameNS("*", "xform")
        require(forms.length <= 100) { "Form list is too large" }
        return (0 until forms.length).map { index ->
            val node = forms.item(index)
            val formId = node.childText("formID")
            val title = node.childText("name").ifBlank { formId }
            val version = node.childText("version")
            val downloadUrl = node.childText("downloadUrl")
            require(formId.length in 1..200 && formId.all { it.isLetterOrDigit() || it in "._-" }) {
                "Invalid form identifier"
            }
            require(downloadUrl.isHttpsUrl()) { "Form download URL must use HTTPS" }
            OpenRosaFormDescriptor(formId, title.take(200), version.take(100), downloadUrl)
        }
    }

    fun validateFormDefinition(xml: String, contract: OpenRosaFormContract, maxBytes: Int = MAX_XML_BYTES) {
        val document = parse(xml, maxBytes)
        // Central returns an XForm definition wrapped in h:html. The
        // submission instance is the nested form root, so validate that
        // instance rather than confusing the XForm wrapper with a submission.
        val documentRoot = document.documentElement
        val root = if (documentRoot is org.w3c.dom.Element &&
            documentRoot.getAttribute("id") == contract.formId) {
            documentRoot
        } else {
            documentRoot.findElementByLocalName("instance")?.findElementById(contract.formId)
                ?: error("Unexpected form root: ${documentRoot.localNameOrName()}")
        }
        require(root.getAttribute("id") == contract.formId) { "Form ID does not match" }
        require(root.getAttribute("version") == contract.version) { "Form version does not match" }
        val present = mutableSetOf<String>()
        contract.requiredFields.forEach { field ->
            require(field.isXmlName()) { "Invalid required field name" }
            if (root.findElementByLocalName(field) != null) present += field
        }
        require(present == contract.requiredFields) { "Form is missing required fields" }
        val boundFields = document.getElementsByTagNameNS("*", "bind").asSequence()
            .mapNotNull { node ->
                (node as? org.w3c.dom.Element)?.getAttribute("nodeset")
                    ?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            }.toSet()
        require(contract.requiredFields.all { it in boundFields }) { "Form is missing binds for one or more fields" }
        contract.requiredChoiceValues.forEach { (instanceId, expected) ->
            val instance = document.findElementById(instanceId)
                ?: error("Form is missing choice instance: $instanceId")
            val actual = instance.findElementByLocalName("root")?.childNodes?.asSequence()
                ?.filterIsInstance<org.w3c.dom.Element>()
                ?.filter { it.localNameOrName() == "item" }
                ?.mapNotNull { it.childText("name").takeIf(String::isNotBlank) }
                ?.toSet().orEmpty()
            require(actual.containsAll(expected)) { "Form choice list $instanceId is incomplete" }
        }
    }

    fun defaultContract(): OpenRosaFormContract = OpenRosaFormContract(
        DEFAULT_FORM_ID,
        DEFAULT_VERSION,
        DEFAULT_ROOT,
        setOf(
            "record_uuid", "event_uuid", "record_type", "event_type", "revision",
            "tracker_uuid", "tracker", "entity_uuid", "entity_label", "date", "slot",
            "scheduled_time", "entry_type", "score", "label", "level_index", "scale_type",
            "dose_label", "status", "recorded_at", "modified_at", "installation_uuid",
            "user_uuid", "participant_id", "study_id", "enrolment_uuid", "connection_uuid",
            "consent_scope"
        ),
        mapOf(
            "record_type" to setOf("observation", "audit"),
            "event_type" to setOf(
                "create", "update", "delete", "participant_enrolled", "participant_withdrawn",
                "installation_registered", "credentials_updated", "connection_established",
                "connection_removed", "sync_enabled", "sync_disabled",
                "tracker_sync_enabled", "tracker_sync_disabled"
            ),
            "entry_type" to setOf("daily_score", "course", "measurement", "multi_select"),
            "observation_status" to setOf("taken", "not_taken", "skipped", "observed", "not_observed"),
            "consent_scope" to setOf("future_only", "historical_backfill")
        )
    )

    private fun StringBuilder.appendElement(name: String, value: String) {
        append('<').append(name).append('>').append(escape(value)).append("</").append(name).append('>')
    }

    private fun escape(value: String): String = buildString(value.length) {
        value.forEach { char ->
            when (char) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '\'' -> append("&apos;")
                '"' -> append("&quot;")
                else -> append(char)
            }
        }
    }

    private fun parse(xml: String, maxBytes: Int): Document {
        require(xml.toByteArray(StandardCharsets.UTF_8).size <= maxBytes) { "XML input is too large" }
        require(!Regex("<!\\s*DOCTYPE\\b", RegexOption.IGNORE_CASE).containsMatchIn(xml)) {
            "DOCTYPE is not allowed in OpenRosa XML"
        }
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // Android parser implementations differ in which SAX feature
            // identifiers they expose. The explicit DOCTYPE guard above and
            // resolver below are the portable enforcement; these switches are
            // additional defence-in-depth where the platform supports them.
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { isExpandEntityReferences = false }
            runCatching { isXIncludeAware = false }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        }
        val builder = factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> throw SAXException("External XML entity denied") }
        }
        return builder.parse(ByteArrayInputStream(xml.toByteArray(StandardCharsets.UTF_8)))
    }

    private fun org.w3c.dom.Node.childText(name: String): String = childNodes.asSequence()
        .firstOrNull { it.localNameOrName() == name }?.textContent?.trim().orEmpty()

    private fun org.w3c.dom.Node.findElementByLocalName(name: String): org.w3c.dom.Element? {
        if (this is org.w3c.dom.Element && localNameOrName() == name) return this
        return childNodes.asSequence().mapNotNull { it.findElementByLocalName(name) }.firstOrNull()
    }

    private fun org.w3c.dom.Node.findElementById(id: String): org.w3c.dom.Element? {
        if (this is org.w3c.dom.Element && getAttribute("id") == id) return this
        return childNodes.asSequence().mapNotNull { it.findElementById(id) }.firstOrNull()
    }

    private fun org.w3c.dom.Node.localNameOrName(): String = localName ?: nodeName.substringAfterLast(':')
    private fun String.isHttpsUrl(): Boolean = runCatching {
        val url = java.net.URI(this)
        url.scheme.equals("https", true) && !url.host.isNullOrBlank() && url.userInfo == null && url.fragment == null
    }.getOrDefault(false)
    private fun String.isXmlName(): Boolean = matches(Regex("[A-Za-z_][A-Za-z0-9_.-]*"))
}

private fun org.w3c.dom.NodeList.asSequence(): Sequence<org.w3c.dom.Node> = sequence {
    for (index in 0 until length) yield(item(index))
}

private fun isOpenRosaUuid(value: String): Boolean = runCatching { java.util.UUID.fromString(value) }.isSuccess
private fun isOpenRosaInstant(value: String): Boolean = runCatching { java.time.Instant.parse(value) }.isSuccess
