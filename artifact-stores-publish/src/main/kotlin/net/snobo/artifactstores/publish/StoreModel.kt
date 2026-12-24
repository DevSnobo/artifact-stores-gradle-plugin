package net.snobo.artifactstores.publish

import net.snobo.artifactstores.support.ArtifactStoreType
import net.snobo.artifactstores.support.AuthType
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import java.io.Serializable
import java.net.URI

/** How a store authenticates. [None] means anonymous access. */
internal sealed interface StoreCredentials : Serializable {
    data object None : StoreCredentials

    data class Basic(
        val username: String,
        val password: String,
    ) : StoreCredentials

    data class Header(
        val name: String,
        val value: String,
    ) : StoreCredentials
}

internal fun StoreCredentials.isUsable(): Boolean =
    when (this) {
        StoreCredentials.None -> true
        is StoreCredentials.Basic -> username.isNotBlank() && password.isNotBlank()
        is StoreCredentials.Header -> name.isNotBlank() && value.isNotBlank()
    }

internal fun StoreCredentials.displayName(): String =
    when (this) {
        StoreCredentials.None -> "<none>"
        is StoreCredentials.Basic -> username.ifBlank { "<missing username>" }
        is StoreCredentials.Header -> name.ifBlank { "<missing header name>" }
    }

/**
 * One publish target after the settings catalog descriptor and the target overrides have been resolved.
 * [ArtifactStorePublishConfigurator] consumes only this type.
 */
internal data class ResolvedStore(
    val name: String,
    val type: ArtifactStoreType,
    val authType: AuthType,
    val repositoryName: String,
    val baseUrl: URI,
    val releasesUrl: URI,
    val snapshotsUrl: URI,
    val credentials: StoreCredentials,
    val allowInsecure: Boolean,
    val includeGroups: List<String>,
) {
    fun targetUrl(version: String): URI = if (version.endsWith(SNAPSHOT_SUFFIX)) snapshotsUrl else releasesUrl

    fun targetRepository(version: String): String = targetUrl(version).lastPathSegment()

    companion object {
        const val SNAPSHOT_SUFFIX: String = "-SNAPSHOT"
    }
}

/**
 * Serializable task input for the access and publish-target checks.
 *
 * The task properties do not depend on Gradle services, so the configuration cache can store them, and the
 * tasks can report per-store details without reading the extension or the catalog again.
 */
data class StoreTarget(
    @get:Input val name: String,
    @get:Input val type: String,
    @get:Input val repositoryName: String,
    @get:Input val baseUrl: String,
    @get:Input val targetUrl: String,
    @get:Input val targetRepository: String,
    @get:Input val releasesUrl: String,
    @get:Input val snapshotsUrl: String,
    @get:Input val auth: String,
    @get:Input val username: String,
    @get:Internal val password: String,
    @get:Input val headerName: String,
    @get:Internal val headerValue: String,
    @get:Input val allowInsecure: Boolean,
    @get:Input val includeGroups: List<String>,
    @get:Input val snapshot: Boolean,
) : Serializable {
    @get:Internal
    val isReposilite: Boolean get() = type == ArtifactStoreType.REPOSILITE.name

    internal fun credentials(): StoreCredentials =
        when (auth) {
            "BASIC" -> StoreCredentials.Basic(username, password)
            "HEADER" -> StoreCredentials.Header(headerName, headerValue)
            else -> StoreCredentials.None
        }

    internal fun hasCredentials(): Boolean = credentials().isUsable()

    override fun toString(): String = "StoreTarget(name=$name, type=$type, targetUrl=$targetUrl)"
}

internal fun ResolvedStore.toTarget(version: String): StoreTarget {
    val snapshot = version.endsWith(ResolvedStore.SNAPSHOT_SUFFIX)
    val credentials = credentials
    return StoreTarget(
        name = name,
        type = type.name,
        repositoryName = repositoryName,
        baseUrl = baseUrl.toString(),
        targetUrl = targetUrl(version).toString(),
        targetRepository = targetRepository(version),
        releasesUrl = releasesUrl.toString(),
        snapshotsUrl = snapshotsUrl.toString(),
        auth = authType.name,
        username = (credentials as? StoreCredentials.Basic)?.username.orEmpty(),
        password = (credentials as? StoreCredentials.Basic)?.password.orEmpty(),
        headerName = (credentials as? StoreCredentials.Header)?.name.orEmpty(),
        headerValue = (credentials as? StoreCredentials.Header)?.value.orEmpty(),
        allowInsecure = allowInsecure,
        includeGroups = includeGroups,
        snapshot = snapshot,
    )
}

internal fun URI.lastPathSegment(): String = path.orEmpty().trimEnd('/').substringAfterLast('/')

internal fun URI.isPlainHttp(): Boolean = scheme.equals("http", ignoreCase = true)
