package net.snobo.artifactstores.support

import org.gradle.api.GradleException
import org.gradle.api.provider.ListProperty
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

/**
 * Read-only catalog of the enabled artifact stores resolved by the settings plugin.
 *
 * The settings plugin registers it at `settingsEvaluated`. Project plugins read it from
 * `gradle.sharedServices` and look up stores by name, without reading the settings extension or another
 * project.
 */
abstract class ArtifactStoreCatalog : BuildService<ArtifactStoreCatalog.Parameters> {
    interface Parameters : BuildServiceParameters {
        val stores: ListProperty<ArtifactStoreDescriptor>
    }

    val stores: List<ArtifactStoreDescriptor> get() = parameters.stores.get()

    fun find(name: String): ArtifactStoreDescriptor? = stores.firstOrNull { it.name == name }

    fun require(name: String): ArtifactStoreDescriptor =
        find(name) ?: throw GradleException(
            "Artifact store '$name' is not available in the settings artifactStores catalog. Declare it in " +
                "settings.gradle.kts with the net.snobo.artifact-stores plugin and keep it enabled. " +
                "Available stores: ${stores.joinToString(", ") { it.name }.ifEmpty { "<none>" }}.",
        )

    companion object {
        const val SERVICE_NAME: String = "artifactStoreCatalog"
    }
}
