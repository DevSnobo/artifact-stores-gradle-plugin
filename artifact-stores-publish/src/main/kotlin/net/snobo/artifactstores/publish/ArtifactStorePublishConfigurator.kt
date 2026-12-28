package net.snobo.artifactstores.publish

import net.snobo.artifactstores.support.id
import net.snobo.artifactstores.support.isLoopback
import net.snobo.artifactstores.support.isPlainHttp
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.dsl.RepositoryHandler
import org.gradle.api.artifacts.repositories.MavenArtifactRepository
import org.gradle.api.artifacts.repositories.PasswordCredentials
import org.gradle.api.credentials.HttpHeaderCredentials
import org.gradle.api.provider.Provider
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository
import org.gradle.api.tasks.TaskProvider
import org.gradle.authentication.http.BasicAuthentication
import org.gradle.authentication.http.HttpHeaderAuthentication

/**
 * Configures the publishing repository, the guard and the diagnostics for one project.
 *
 * It reads only resolved stores, never the DSL, catalog or another project.
 */
internal class ArtifactStorePublishConfigurator(
    private val project: Project,
    private val stores: List<ResolvedStore>,
    private val version: String,
    private val guardTask: TaskProvider<CheckArtifactStorePublishTargetTask>,
    private val accessTask: TaskProvider<CheckArtifactStoreAccessTask>,
) {
    fun configure() {
        val snapshot = version.endsWith(ResolvedStore.SNAPSHOT_SUFFIX)
        if (version == Project.DEFAULT_VERSION) {
            project.logger.warn(
                "Artifact store publishing: project ${project.path} has no version set. Publishing targets the " +
                    "releases URL because no '${ResolvedStore.SNAPSHOT_SUFFIX}' suffix is visible.",
            )
        }

        project.pluginManager.withPlugin(MAVEN_PUBLISH_PLUGIN) {
            val publishing = project.extensions.getByType(PublishingExtension::class.java)
            publishing.publications.withType(MavenPublication::class.java).configureEach { publication ->
                val current = publication.version
                if (current.isNullOrBlank() || current == Project.DEFAULT_VERSION ||
                    current.looksLikeProviderDescription()
                ) {
                    publication.version = version
                }
            }
            stores.forEach { store ->
                registerRepository(publishing.repositories, store, snapshot)
            }
            wirePublishTasks(stores)
        }

        val targets = stores.map { it.toTarget(version) }
        accessTask.configure { task ->
            task.group = VERIFICATION_GROUP
            task.description =
                "Checks that every configured artifact store is reachable and, for Reposilite, reports token " +
                "routes and repository details."
            task.stores.set(targets)
            task.projectGroup.set(project.group.toString())
            task.projectPath.set(project.path)
        }
        guardTask.configure { task ->
            task.group = VERIFICATION_GROUP
            task.description =
                "Checks the publishing credentials and the target coordinates before anything is uploaded."
            task.stores.set(targets)
            task.projectPath.set(project.path)
            task.coordinates.set(publicationCoordinates(project.extensions.getByType(PublishingExtension::class.java)))
        }

        stores.forEach { store ->
            project.logger.info(
                "Artifact store '${store.name}' (${store.type.id}) -> ${store.targetUrl(version)} " +
                    "as repository '${store.repositoryName}'",
            )
        }
    }

    private fun registerRepository(
        repositories: RepositoryHandler,
        store: ResolvedStore,
        snapshot: Boolean,
    ) {
        val url = store.targetUrl(version)
        if (repositories.findByName(store.repositoryName) != null) {
            throw GradleException(
                "A publishing repository named '${store.repositoryName}' already exists in ${project.path}. " +
                    "Set a different repositoryName on publish target '${store.name}'.",
            )
        }
        if (url.isPlainHttp() && !url.isLoopback() && store.allowInsecure) {
            project.logger.warn(
                "Artifact store '${store.name}' at $url is reached over plain HTTP. Credentials travel " +
                    "unencrypted; prefer https for anything but loopback.",
            )
        }
        repositories.maven { repository ->
            repository.name = store.repositoryName
            repository.setUrl(url)
            repository.isAllowInsecureProtocol = store.allowInsecure || url.isLoopback()
            applyCredentials(repository, store.credentials)
        }
        project.logger.info(
            "Artifact store publishing: located '${store.repositoryName}' at $url " +
                "(${if (snapshot) "snapshot" else "release"} version $version, " +
                "route ${store.targetRepository(version)})",
        )
    }

    private fun applyCredentials(
        repository: MavenArtifactRepository,
        credentials: StoreCredentials,
    ) {
        when (credentials) {
            StoreCredentials.None -> {}

            is StoreCredentials.Basic -> {
                if (!credentials.isUsable()) return
                repository.credentials(
                    PasswordCredentials::class.java,
                ) { passwordCredentials ->
                    passwordCredentials.username = credentials.username
                    passwordCredentials.password = credentials.password
                }
                repository.authentication {
                    it.create("basic", BasicAuthentication::class.java)
                }
            }

            is StoreCredentials.Header -> {
                if (!credentials.isUsable()) return
                repository.credentials(
                    HttpHeaderCredentials::class.java,
                ) { headerCredentials ->
                    headerCredentials.name = credentials.name
                    headerCredentials.value = credentials.value
                }
                repository.authentication {
                    it.create("header", HttpHeaderAuthentication::class.java)
                }
            }
        }
    }

    private fun wirePublishTasks(stores: List<ResolvedStore>) {
        stores.forEach { store ->
            val suffix = ArtifactStoreNames.publishTaskSuffix(store.repositoryName)
            project.tasks.withType(PublishToMavenRepository::class.java).configureEach { publishTask ->
                if (publishTask.name.endsWith(suffix)) {
                    publishTask.dependsOn(guardTask)
                }
            }
        }
    }

    private fun publicationCoordinates(publishing: PublishingExtension): Provider<List<String>> =
        project.provider {
            publishing.publications
                .filterIsInstance<MavenPublication>()
                .map { publication ->
                    val group = publication.groupId.ifBlank { project.group.toString() }
                    val artifact = publication.artifactId
                    val publicationVersion = publication.version ?: version
                    "$group:$artifact:$publicationVersion"
                }.distinct()
        }

    internal companion object {
        const val MAVEN_PUBLISH_PLUGIN: String = "maven-publish"
        const val VERIFICATION_GROUP: String = "verification"
        const val CHECK_ACCESS_TASK: String = "checkArtifactStoreAccess"
        const val CHECK_TARGET_TASK: String = "checkArtifactStorePublishTarget"
    }
}
