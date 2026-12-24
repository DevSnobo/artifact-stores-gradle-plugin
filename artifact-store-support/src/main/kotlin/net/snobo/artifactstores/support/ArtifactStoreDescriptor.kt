package net.snobo.artifactstores.support

import java.io.Serializable

/**
 * Read-only snapshot of one enabled artifact store, exposed to project plugins through [ArtifactStoreCatalog].
 * URLs are plain strings so the snapshot serializes with the configuration cache.
 */
data class ArtifactStoreDescriptor(
    val name: String,
    val type: ArtifactStoreType,
    val repositoryName: String,
    val baseUrl: String,
    val releasesUrl: String,
    val snapshotsUrl: String,
    val auth: AuthType,
    val username: String,
    val password: String,
    val headerName: String,
    val headerValue: String,
    val allowInsecure: Boolean,
    val includeGroups: List<String>,
) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}
