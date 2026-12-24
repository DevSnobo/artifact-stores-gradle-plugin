package net.snobo.artifactstores.publish

import net.snobo.artifactstores.support.ArtifactStoreCatalog
import net.snobo.artifactstores.support.ArtifactStoreDescriptor
import net.snobo.artifactstores.support.AuthType
import net.snobo.artifactstores.support.uriOf
import org.gradle.api.GradleException
import org.gradle.api.NamedDomainObjectContainer
import org.gradle.api.Project
import org.gradle.api.services.BuildServiceRegistration

/** Reads the settings artifact store catalog and resolves the project's publish targets against it. */
internal object StoreResolver {
    fun resolve(
        project: Project,
        targets: NamedDomainObjectContainer<ArtifactStorePublishTarget>,
    ): List<ResolvedStore> {
        val enabled = targets.filter { it.enabled.get() }
        if (enabled.isEmpty()) return emptyList()
        val catalog =
            catalog(project) ?: throw GradleException(
                "No artifact store catalog is available for ${project.path}. Apply id(\"net.snobo.artifact-stores\") " +
                    "in settings.gradle.kts and declare the store(s) in artifactStores { }.",
            )
        val resolved = enabled.map { target -> target.resolve(catalog.require(target.name)) }
        val duplicates = resolved.groupBy { it.repositoryName }.filterValues { it.size > 1 }
        if (duplicates.isNotEmpty()) {
            throw GradleException(
                buildString {
                    append("The artifact store publish targets use the same publishing repository name: ")
                    append(
                        duplicates.entries.joinToString("; ") { (repositoryName, stores) ->
                            "$repositoryName for ${stores.joinToString(", ") { it.name }}"
                        },
                    )
                    append(". Set repositoryName on one of the targets or settings stores.")
                },
            )
        }
        return resolved
    }

    private fun catalog(project: Project): ArtifactStoreCatalog? {
        @Suppress("UNCHECKED_CAST")
        val registration =
            project.gradle.sharedServices.registrations
                .findByName(ArtifactStoreCatalog.SERVICE_NAME) as? BuildServiceRegistration<ArtifactStoreCatalog, *>
        return registration?.service?.orNull
    }

    private fun ArtifactStorePublishTarget.resolve(descriptor: ArtifactStoreDescriptor): ResolvedStore {
        val credentials =
            when (descriptor.auth) {
                AuthType.NONE -> {
                    StoreCredentials.None
                }

                AuthType.BASIC -> {
                    StoreCredentials.Basic(
                        (username.orNull ?: descriptor.username).trim(),
                        password.orNull ?: descriptor.password,
                    )
                }

                AuthType.HEADER -> {
                    StoreCredentials.Header(
                        (headerName.orNull ?: descriptor.headerName).trim(),
                        headerValue.orNull ?: descriptor.headerValue,
                    )
                }
            }
        val releasesUrl = uriOf(descriptor.releasesUrl, "Artifact store '$name' releasesUrl")
        val snapshotsUrl = uriOf(descriptor.snapshotsUrl, "Artifact store '$name' snapshotsUrl")
        val baseUrl =
            descriptor.baseUrl
                .takeIf { it.isNotBlank() }
                ?.let { uriOf(it, "Artifact store '$name' baseUrl") }
                ?: releasesUrl
        val repositoryName = repositoryName.orNull?.takeIf { it.isNotBlank() } ?: descriptor.repositoryName
        return ResolvedStore(
            name = name,
            type = descriptor.type,
            authType = descriptor.auth,
            repositoryName = repositoryName,
            baseUrl = baseUrl,
            releasesUrl = releasesUrl,
            snapshotsUrl = snapshotsUrl,
            credentials = credentials,
            allowInsecure = descriptor.allowInsecure,
            includeGroups = descriptor.includeGroups.map(String::trim).filter(String::isNotEmpty),
        )
    }
}
