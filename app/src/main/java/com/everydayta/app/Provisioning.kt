package com.everydayta.app

import org.json.JSONObject
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.Inflater

data class ProvisionedDestination(
    val provider: SyncProvider,
    val serverUrl: String,
    val projectId: String? = null,
    val credentials: ProviderCredentials
) {
    fun sanitisedDescription(): String = "${provider.name.lowercase().replace('_', ' ')} · $serverUrl"
}

/** Bounded decoder for native ODK/Kobo settings payloads. It does not decode camera images. */
object ProvisioningDecoder {
    private const val MAX_INPUT_CHARS = 64 * 1024
    private const val MAX_DECOMPRESSED_BYTES = 128 * 1024
    private val odkAppUser = Regex("^/v1/key/([^/]+)/projects/([0-9]+)(?:/.*)?$")

    fun decode(raw: String): ProvisionedDestination {
        val value = raw.trim()
        require(value.length in 1..MAX_INPUT_CHARS) { "Provisioning input is empty or too large" }
        if (value.startsWith("https://", true)) return decodeOdkAppUser(value)
        val encoded = runCatching { Base64.getDecoder().decode(value) }
            .getOrElse { throw IllegalArgumentException("Provisioning payload is not valid Base64", it) }
        val jsonText = if (encoded.firstOrNull() == '{'.code.toByte()) {
            String(encoded, StandardCharsets.UTF_8)
        } else {
            String(inflate(encoded), StandardCharsets.UTF_8)
        }
        require(jsonText.length <= MAX_DECOMPRESSED_BYTES) { "Provisioning payload is too large" }
        return decodeCollectSettings(jsonText)
    }

    fun manualKobo(serverUrl: String, username: String, password: String): ProvisionedDestination {
        val base = safeHttpsBase(serverUrl)
        require(username.isNotBlank() && username.length <= 512) { "Kobo username is required" }
        require(password.isNotEmpty() && password.length <= 4096) { "Kobo password is required" }
        return ProvisionedDestination(
            SyncProvider.KOBO,
            base,
            credentials = ProviderCredentials(SyncProvider.KOBO, username = username, password = password)
        )
    }

    private fun decodeOdkAppUser(value: String): ProvisionedDestination {
        val uri = safeHttpsUri(value)
        require(uri.query == null && uri.fragment == null && uri.userInfo == null) {
            "ODK App User URL contains unsupported URL components"
        }
        val match = odkAppUser.matchEntire(uri.rawPath ?: "")
            ?: throw IllegalArgumentException("Unsupported ODK App User URL")
        val base = "${uri.scheme}://${uri.rawAuthority}"
        return ProvisionedDestination(
            SyncProvider.ODK_CENTRAL,
            base,
            projectId = match.groupValues[2],
            credentials = ProviderCredentials(SyncProvider.ODK_CENTRAL, appUserUrl = value)
        )
    }

    private fun decodeCollectSettings(jsonText: String): ProvisionedDestination {
        val json = runCatching { JSONObject(jsonText) }
            .getOrElse { throw IllegalArgumentException("Provisioning JSON is invalid", it) }
        val general = json.optJSONObject("general") ?: throw IllegalArgumentException("Provisioning JSON lacks general settings")
        require(json.has("admin")) { "Provisioning JSON lacks admin settings" }
        val configuredServer = general.optString("server_url").trim()
        // ODK Central's App User QR is a zlib+Base64 Collect settings bundle.
        // Its general.server_url is the project-scoped App User URL, not a
        // plain server base URL. Detect it before the Kobo settings branch.
        if (configuredServer.startsWith("https://", true) &&
            odkAppUser.matches(runCatching { safeHttpsUri(configuredServer).rawPath ?: "" }.getOrDefault(""))) {
            return decodeOdkAppUser(configuredServer)
        }
        val serverUrl = safeHttpsBase(configuredServer)
        val username = firstNonBlank(general, "username", "user", "kobo_username")
        val password = firstNonBlank(general, "password", "pass", "kobo_password")
        require(username != null && password != null) {
            "Kobo provisioning payload does not contain collection credentials"
        }
        return ProvisionedDestination(
            SyncProvider.KOBO,
            serverUrl,
            credentials = ProviderCredentials(SyncProvider.KOBO, username = username, password = password)
        )
    }

    private fun firstNonBlank(json: JSONObject, vararg names: String): String? = names
        .asSequence()
        .mapNotNull { name -> json.optString(name, "").takeIf { it.isNotBlank() } }
        .firstOrNull()

    private fun inflate(bytes: ByteArray): ByteArray {
        val inflater = Inflater()
        return try {
            inflater.setInput(bytes)
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count > 0) {
                    if (output.size() + count > MAX_DECOMPRESSED_BYTES) throw IllegalArgumentException("Provisioning payload is too large")
                    output.write(buffer, 0, count)
                } else if (inflater.needsDictionary() || inflater.needsInput()) {
                    throw IllegalArgumentException("Provisioning payload is not valid compressed JSON")
                }
            }
            output.toByteArray()
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Exception) {
            throw IllegalArgumentException("Provisioning payload is not valid compressed JSON", error)
        } finally {
            inflater.end()
        }
    }

    private fun safeHttpsBase(value: String): String {
        val uri = safeHttpsUri(value)
        require(uri.path.isNullOrEmpty() || uri.path == "/") { "Server URL must be a base URL" }
        return "${uri.scheme}://${uri.rawAuthority}"
    }

    private fun safeHttpsUri(value: String): URI {
        require(value.isNotBlank() && value.length <= 4096) { "Server URL is invalid" }
        val uri = runCatching { URI(value) }.getOrElse { throw IllegalArgumentException("Server URL is invalid", it) }
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank()) { "Server URL must use HTTPS" }
        require(uri.userInfo == null && uri.fragment == null) { "Server URL contains unsupported URL components" }
        return uri
    }
}
