package com.everydayta.app

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID

data class OpenRosaEndpoints(val formListUrl: String, val submissionUrl: String) {
    fun validate(): OpenRosaEndpoints {
        validateHttpsUrl(formListUrl)
        validateHttpsUrl(submissionUrl)
        return this
    }
}

data class OpenRosaHttpResponse(val statusCode: Int, val headers: Map<String, List<String>>, val body: ByteArray) {
    fun bodyText(): String = String(body, StandardCharsets.UTF_8)
}

enum class SubmissionResult { ACCEPTED, ALREADY_ACCEPTED, TRANSIENT_FAILURE, PERMANENT_FAILURE }

class OpenRosaTransportException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Provider-neutral OpenRosa HTTP. Endpoint discovery and provider auth remain
 * outside this class; this layer enforces HTTPS, no redirects and bounded I/O.
 */
class OpenRosaTransport(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val maxResponseBytes: Int = 1_000_000
) {
    fun get(url: String, credentials: ProviderCredentials? = null): OpenRosaHttpResponse {
        validateHttpsUrl(url)
        val connection = open(url, "GET", credentials)
        return execute(connection)
    }

    fun submit(url: String, xml: String, credentials: ProviderCredentials? = null): OpenRosaHttpResponse {
        validateHttpsUrl(url)
        require(xml.toByteArray(StandardCharsets.UTF_8).size <= maxResponseBytes) { "Submission XML is too large" }
        val boundary = "EveryDayTa-${UUID.randomUUID()}"
        val xmlBytes = xml.toByteArray(StandardCharsets.UTF_8)
        val body = openRosaMultipartBody(boundary, xmlBytes)
        val connection = open(url, "POST", credentials).apply {
            doOutput = true
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setFixedLengthStreamingMode(body.size)
        }
        connection.outputStream.use { output ->
            output.write(body)
        }
        return execute(connection)
    }

    fun classifySubmission(response: OpenRosaHttpResponse): SubmissionResult = when {
        response.statusCode == HttpURLConnection.HTTP_CREATED -> SubmissionResult.ACCEPTED
        // A queued event is immutable and carries a unique instanceID. A
        // conflict for that same event therefore means Central already has
        // this delivery (typically the response to an earlier attempt was
        // lost), so it must not be uploaded again.
        response.statusCode == HttpURLConnection.HTTP_CONFLICT -> SubmissionResult.ALREADY_ACCEPTED
        response.statusCode == 408 || response.statusCode == 425 || response.statusCode == 429 || response.statusCode in 500..599 -> SubmissionResult.TRANSIENT_FAILURE
        response.statusCode in 200..299 -> SubmissionResult.ACCEPTED
        response.statusCode in 400..499 -> SubmissionResult.PERMANENT_FAILURE
        else -> SubmissionResult.TRANSIENT_FAILURE
    }

    private fun open(url: String, method: String, credentials: ProviderCredentials?): HttpURLConnection {
        val connection = try { URL(url).openConnection() as HttpURLConnection }
        catch (error: Exception) { throw OpenRosaTransportException("Could not open secure OpenRosa connection", error) }
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.requestMethod = method
        connection.setRequestProperty("Accept", "application/xml,text/xml")
        connection.setRequestProperty("X-OpenRosa-Version", OpenRosaXml.X_OPENROSA_VERSION)
        if (credentials?.username != null && credentials.password != null) {
            val basic = Base64.getEncoder().encodeToString(
                "${credentials.username}:${credentials.password}".toByteArray(StandardCharsets.UTF_8)
            )
            connection.setRequestProperty("Authorization", "Basic $basic")
        }
        return connection
    }

    private fun execute(connection: HttpURLConnection): OpenRosaHttpResponse {
        try {
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val body = stream?.use(::readBounded) ?: ByteArray(0)
            val headers = connection.headerFields.mapNotNull { (key, value) -> key?.let { it to value } }.toMap()
            return OpenRosaHttpResponse(status, headers, body)
        } catch (error: OpenRosaTransportException) {
            throw error
        } catch (error: Exception) {
            throw OpenRosaTransportException("OpenRosa network request failed", error)
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(input: java.io.InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > maxResponseBytes) throw OpenRosaTransportException("OpenRosa response is too large")
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}

internal fun openRosaMultipartBody(boundary: String, xmlBytes: ByteArray): ByteArray {
    val prefix = ("--$boundary\r\n" +
        // Central treats xml_submission_file as a file upload. The
        // filename is required for its multipart parser to expose the
        // field to the OpenRosa submission handler.
        "Content-Disposition: form-data; name=\"xml_submission_file\"; filename=\"everydayta.xml\"\r\n" +
        "Content-Type: text/xml\r\n\r\n").toByteArray(StandardCharsets.UTF_8)
    val suffix = "\r\n--$boundary--\r\n".toByteArray(StandardCharsets.UTF_8)
    return prefix + xmlBytes + suffix
}

private fun validateHttpsUrl(value: String) {
    val uri = runCatching { URI(value) }.getOrElse { throw IllegalArgumentException("OpenRosa URL is invalid", it) }
    require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank()) { "OpenRosa URL must use HTTPS" }
    require(uri.userInfo == null && uri.fragment == null) { "OpenRosa URL contains unsafe components" }
}
