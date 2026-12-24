package net.snobo.artifactstores

import org.gradle.api.GradleException
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ResolvedArtifactStoreTest {
    @Test
    fun `one repository for a shared layout`() {
        val store = store(releases = "https://repo.example.com/maven2", snapshots = "https://repo.example.com/maven2")

        assertEquals(
            listOf(RepositoryDefinition("oss", URI("https://repo.example.com/maven2"), RepositoryContent.BOTH)),
            store.repositoryDefinitions(),
        )
    }

    @Test
    fun `releases and snapshots repositories for a separate layout`() {
        val store =
            store(releases = "https://repo.example.com/releases", snapshots = "https://repo.example.com/snapshots")

        assertEquals(
            listOf(
                RepositoryDefinition(
                    "oss-Releases",
                    URI("https://repo.example.com/releases"),
                    RepositoryContent.RELEASES,
                ),
                RepositoryDefinition(
                    "oss-Snapshots",
                    URI("https://repo.example.com/snapshots"),
                    RepositoryContent.SNAPSHOTS,
                ),
            ),
            store.repositoryDefinitions(),
        )
    }

    @Test
    fun `plain HTTP to 127_0_0_1 needs no allowInsecure opt in`() {
        requireSecureUrls(
            storeName = "local",
            allowInsecure = false,
            releasesUrl = URI("http://127.0.0.1:8080/releases"),
            snapshotsUrl = URI("http://127.0.0.1:8080/snapshots"),
        )
    }

    @Test
    fun `plain HTTP outside loopback fails without allowInsecure`() {
        val failure =
            assertFailsWith<GradleException> {
                requireSecureUrls(
                    storeName = "plain",
                    allowInsecure = false,
                    releasesUrl = URI("http://localhost:8080/releases"),
                    snapshotsUrl = URI("http://[::1]:8080/snapshots"),
                )
            }

        assertTrue(failure.message!!.contains("Artifact store 'plain' resolves to plain HTTP"), failure.message)
        assertTrue(failure.message!!.contains("http://localhost:8080/releases"), failure.message)
        assertTrue(failure.message!!.contains("'allowInsecure' is false"), failure.message)
        assertTrue(failure.message!!.contains("127.0.0.1"), failure.message)
    }

    @Test
    fun `https needs no allowInsecure opt in`() {
        requireSecureUrls(
            storeName = "secure",
            allowInsecure = false,
            releasesUrl = URI("https://repo.example.com/releases"),
            snapshotsUrl = URI("https://repo.example.com/snapshots"),
        )
    }

    @Test
    fun `allowInsecure true accepts plain HTTP outside loopback`() {
        requireSecureUrls(
            storeName = "plain",
            allowInsecure = true,
            releasesUrl = URI("http://localhost:8080/releases"),
            snapshotsUrl = URI("http://[::1]:8080/snapshots"),
        )
    }

    private fun store(
        releases: String,
        snapshots: String,
    ) = ResolvedArtifactStore(
        name = "oss",
        type = ArtifactStoreType.REPOSILITE,
        repositoryName = "oss",
        baseUrl = URI(releases).resolve("/"),
        releasesUrl = URI(releases),
        snapshotsUrl = URI(snapshots),
        auth = AuthType.BASIC,
        credentials = StoreCredentials.None,
        includeGroups = emptyList(),
        exclusive = false,
        allowInsecure = true,
        forDependencies = true,
        forPlugins = true,
    )
}
