package net.snobo.artifactstores.publish

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * Fails before anything is uploaded when a store has no credentials, or when a release coordinate already
 * exists and the store does not accept redeployment.
 *
 * The coordinate check is a plain Maven POM probe, so it works for Reposilite, Nexus, Artifactory, generic
 * stores and `file` repositories. Reposilite adds one extra question: does the repository allow redeployment?
 * Only a MANAGER token can read that setting, so without one the guard assumes it is disabled.
 */
@DisableCachingByDefault(because = "Checks the live state of remote artifact stores")
abstract class CheckArtifactStorePublishTargetTask : DefaultTask() {
    @get:Nested
    abstract val stores: ListProperty<StoreTarget>

    /** `group:artifact:version` of every Maven publication of this project. */
    @get:Input
    abstract val coordinates: ListProperty<String>

    @get:Input
    abstract val projectPath: Property<String>

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun check() {
        val problems = mutableListOf<String>()
        val configured = stores.get()
        if (configured.isEmpty()) {
            logger.info("Artifact store publish target check: no stores configured for ${projectPath.get()}.")
            return
        }

        configured.forEach { store ->
            if (store.auth != "NONE" && !store.hasCredentials()) {
                problems.add(store.missingCredentialsMessage())
            }
            checkCoordinates(store, problems)
        }

        if (problems.isNotEmpty()) {
            throw GradleException(
                buildString {
                    append("Artifact store publish target check failed for ").append(projectPath.get())
                    append(" (").append(problems.size).append(" problem")
                    append(if (problems.size == 1) "" else "s").appendLine("):")
                    problems.forEach { appendLine("  - $it") }
                },
            )
        }
    }

    private fun checkCoordinates(
        store: StoreTarget,
        problems: MutableList<String>,
    ) {
        val http = StoreHttp(store.baseUrl, store.credentials())
        var redeployment: Boolean? = null
        var redeploymentRead = false
        coordinates.get().forEach { coordinate ->
            val parts = coordinate.split(':')
            if (parts.size != 3 || parts.any { it.isBlank() || it == "unspecified" }) {
                logger.info("Artifact store '${store.name}': skipping '$coordinate' (incomplete coordinates).")
                return@forEach
            }
            val (group, artifact, version) = parts
            when (
                val status =
                    probePom(
                        targetUrl = store.targetUrl,
                        group = group,
                        artifact = artifact,
                        version = version,
                        credentials = store.credentials(),
                    )
            ) {
                PomStatus.Missing -> {}

                PomStatus.Exists -> {
                    when {
                        store.snapshot -> {
                            logger.warn(
                                "Artifact store '${store.name}': $coordinate already exists at ${store.targetUrl}. " +
                                    "A new snapshot build will be uploaded" +
                                    if (store.isReposilite) {
                                        " and Reposilite removes older builds unless preserveSnapshots is on."
                                    } else {
                                        "."
                                    },
                            )
                        }

                        store.isReposilite -> {
                            if (!redeploymentRead) {
                                redeployment = redeploymentAllowed(http, store.targetRepository)
                                redeploymentRead = true
                            }
                            when (redeployment) {
                                true -> {
                                    logger.info(
                                        "Artifact store '${store.name}': $coordinate already exists, but " +
                                            "${store.targetRepository} allows redeployment. Files will be overwritten.",
                                    )
                                }

                                else -> {
                                    problems.add(
                                        "Store '${store.name}': $coordinate already exists on " +
                                            "${store.targetRepository} (${store.targetUrl}) and redeployment is " +
                                            "disabled or not readable. Bump the version, enable 'Redeployment' for " +
                                            "that repository in the Reposilite dashboard, or set " +
                                            "guardRedeploy = false on store '${store.name}'.",
                                    )
                                }
                            }
                        }

                        else -> {
                            problems.add(
                                "Store '${store.name}': $coordinate already exists at ${store.targetUrl}. The " +
                                    "store may refuse the upload with 409 Conflict. Bump the version or set " +
                                    "guardRedeploy = false on store '${store.name}'.",
                            )
                        }
                    }
                }

                is PomStatus.Denied -> {
                    logger.warn(
                        "Artifact store '${store.name}': cannot check $coordinate at ${store.targetUrl} " +
                            "(${status.status}). The credentials need read access to that repository.",
                    )
                }

                is PomStatus.Unknown -> {
                    logger.warn(
                        "Artifact store '${store.name}': cannot check $coordinate at ${store.targetUrl}: " +
                            status.reason,
                    )
                }

                is PomStatus.Unreachable -> {
                    logger.warn(
                        "Artifact store '${store.name}': cannot check $coordinate at ${store.targetUrl}: " +
                            status.reason,
                    )
                }
            }
            logger.info("Artifact store '${store.name}': checked $coordinate against ${store.targetUrl}.")
        }
    }
}
