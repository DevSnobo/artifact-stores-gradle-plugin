package net.snobo.artifactstores.publish

import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.NamedDomainObjectContainer
import org.gradle.api.model.ObjectFactory
import javax.inject.Inject

/**
 * Declares one or more publish targets. Each target references an artifact store declared once in
 * `settings.gradle.kts` through `artifactStores` by name.
 *
 * ```
 * artifactStorePublishing {
 *     publishTo("oss") {
 *         username = "write-token"
 *         password = "write-secret"
 *     }
 * }
 * ```
 *
 * Every enabled target receives every Maven publication. Per-publication routing is not part of this version.
 */
abstract class ArtifactStorePublishingExtension
    @Inject
    constructor(
        objects: ObjectFactory,
    ) {
        private val targetContainer: NamedDomainObjectContainer<ArtifactStorePublishTarget> =
            objects.domainObjectContainer(ArtifactStorePublishTarget::class.java) { name ->
                objects.newInstance(ArtifactStorePublishTarget::class.java, name)
            }

        val targets: NamedDomainObjectContainer<ArtifactStorePublishTarget> get() = targetContainer

        fun publishTo(name: String): ArtifactStorePublishTarget = create(name, null)

        fun publishTo(
            name: String,
            action: Action<in ArtifactStorePublishTarget>,
        ): ArtifactStorePublishTarget = create(name, action)

        private fun create(
            name: String,
            action: Action<in ArtifactStorePublishTarget>?,
        ): ArtifactStorePublishTarget {
            if (name.isBlank()) {
                throw GradleException("Artifact store publish target names must not be blank.")
            }
            if (targetContainer.findByName(name) != null) {
                throw GradleException("Artifact store '$name' is already a publish target in this project.")
            }
            val target = targetContainer.create(name)
            action?.execute(target)
            return target
        }
    }
