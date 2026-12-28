package net.snobo.artifactstores.publish

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider

/**
 * Publishes the Maven publications of the project it is applied to to one or more artifact stores.
 *
 * The plugin is a project plugin. Apply it to every module that publishes; it applies `maven-publish` to that
 * module only and never reads another project. Each enabled publish target references a settings artifact
 * store by name; the store is declared once in `settings.gradle.kts`.
 */
class ArtifactStorePublishPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val extension =
            project.extensions.create(
                "artifactStorePublishing",
                ArtifactStorePublishingExtension::class.java,
            )
        project.pluginManager.apply(ArtifactStorePublishConfigurator.MAVEN_PUBLISH_PLUGIN)

        val guardTask: TaskProvider<CheckArtifactStorePublishTargetTask> =
            project.tasks.register(
                ArtifactStorePublishConfigurator.CHECK_TARGET_TASK,
                CheckArtifactStorePublishTargetTask::class.java,
            )
        val accessTask: TaskProvider<CheckArtifactStoreAccessTask> =
            project.tasks.register(
                ArtifactStorePublishConfigurator.CHECK_ACCESS_TASK,
                CheckArtifactStoreAccessTask::class.java,
            )

        // The extension is filled by the build script, so the publishing repositories are registered after
        // this project has been evaluated. This is this project's own afterEvaluate, not a cross-project hook.
        project.afterEvaluate {
            val version = project.resolvePublishVersion()
            // Gradle keeps an Object as the project version and may pass a Provider through to the
            // publication coordinates. Resolve it once so no publication can carry a provider description.
            if (project.version is Provider<*>) {
                project.version = version
            }
            ArtifactStorePublishConfigurator(
                project = project,
                stores = StoreResolver.resolve(project, extension.targets),
                version = version,
                guardTask = guardTask,
                accessTask = accessTask,
            ).configure()
        }
    }
}
