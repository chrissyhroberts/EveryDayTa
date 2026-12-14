package com.everydayta.app

import java.net.URI

sealed class FormSelection {
    data class Selected(val form: OpenRosaFormDescriptor) : FormSelection()
    data class NeedsSelection(val forms: List<OpenRosaFormDescriptor>) : FormSelection()
}

object OpenRosaFormSelector {
    fun select(forms: List<OpenRosaFormDescriptor>, expectedId: String = OpenRosaXml.DEFAULT_FORM_ID): FormSelection {
        val compatible = forms.filter { it.formId == expectedId }
        require(compatible.isNotEmpty()) { "No compatible EveryDayTa form was discovered" }
        return if (compatible.size == 1) FormSelection.Selected(compatible.single()) else FormSelection.NeedsSelection(compatible)
    }
}

/** ODK Central App User QR URLs carry the project-scoped secret in the path. */
object OdkCentralAdapter {
    fun endpoints(destination: ProvisionedDestination): OpenRosaEndpoints {
        require(destination.provider == SyncProvider.ODK_CENTRAL) { "ODK adapter received another provider" }
        val raw = destination.credentials.appUserUrl ?: error("ODK App User credential is missing")
        val uri = URI(raw)
        val projectId = destination.projectId ?: error("ODK project is missing")
        require(uri.scheme.equals("https", true) && uri.userInfo == null && uri.query == null && uri.fragment == null) {
            "ODK App User URL is invalid"
        }
        val expected = "/projects/$projectId"
        val marker = uri.rawPath.indexOf(expected)
        require(marker > 0 && uri.rawPath.startsWith("/v1/key/")) { "ODK App User URL is invalid" }
        val prefix = uri.rawPath.substring(0, marker)
        val root = "${uri.scheme}://${uri.rawAuthority}"
        return OpenRosaEndpoints(
            "$root$prefix/projects/$projectId/formList",
            "$root$prefix/projects/$projectId/submission"
        ).validate()
    }

    /**
     * Central's formList response may advertise /v1/projects/... URLs even
     * when the requesting client authenticated through /v1/key/{appUser}.
     * Rebind that URL to the same App User scope before downloading it.
     */
    fun authenticatedFormDefinitionUrl(destination: ProvisionedDestination, advertisedUrl: String): String {
        require(destination.provider == SyncProvider.ODK_CENTRAL) { "ODK adapter received another provider" }
        val raw = destination.credentials.appUserUrl ?: error("ODK App User credential is missing")
        val appUser = URI(raw)
        val projectId = destination.projectId ?: error("ODK project is missing")
        val advertised = URI(advertisedUrl)
        require(appUser.scheme.equals("https", true) && advertised.scheme.equals("https", true)) {
            "ODK form URL must use HTTPS"
        }
        require(appUser.rawAuthority == advertised.rawAuthority && advertised.userInfo == null &&
            advertised.query == null && advertised.fragment == null) {
            "Central form URL points to another host"
        }
        val projectMarker = "/projects/$projectId"
        val marker = appUser.rawPath.indexOf(projectMarker)
        require(marker > 0 && appUser.rawPath.startsWith("/v1/key/")) { "ODK App User URL is invalid" }
        val prefix = appUser.rawPath.substring(0, marker)
        val authenticatedPath = "$prefix$projectMarker"
        val advertisedPath = advertised.rawPath
        return when {
            advertisedPath.startsWith("$authenticatedPath/") -> advertised.toString()
            advertisedPath.startsWith("/v1$projectMarker/") -> {
                "${advertised.scheme}://${advertised.rawAuthority}$prefix${advertisedPath.removePrefix("/v1")}"
            }
            else -> error("Central form URL is outside the selected project")
        }
    }
}

/** Kobo routes are accepted only after discovery/fixture verification. */
object KoboAdapter {
    fun advertisedEndpoints(formListUrl: String, submissionUrl: String): OpenRosaEndpoints =
        OpenRosaEndpoints(formListUrl, submissionUrl).validate()
}
