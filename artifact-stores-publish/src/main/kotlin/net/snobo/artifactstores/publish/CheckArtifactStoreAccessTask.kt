package net.snobo.artifactstores.publish

import net.snobo.artifactstores.support.isLoopback
import net.snobo.artifactstores.support.isPlainHttp
import net.snobo.artifactstores.support.uriOf
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.net.URI

/**
 * Checks every configured store.
 *
 * Reposilite stores get the deep diagnostics: `GET /api/auth/me` prints the token, its permissions and its
 * routes, and `GET /api/maven/details/<route>` confirms the repositories exist. The other store types get a
 * generic reachability check of the URLs the project publishes to. A `file` repository is checked on disk.
 */
@DisableCachingByDefault(because = "Reports the live state of remote artifact stores")
abstract class CheckArtifactStoreAccessTask : DefaultTask() {
    @get:Nested
    abstract val stores: ListProperty<StoreTarget>

    @get:Input
    abstract val projectGroup: Property<String>

    @get:Input
    abstract val projectPath: Property<String>

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun check() {
        val configured = stores.get()
        if (configured.isEmpty()) {
            throw GradleException(
                "No artifact stores are configured for ${projectPath.get()}. Declare at least one with " +
                    "artifactStorePublishing { publishTo(\"<store>\") }.",
            )
        }

        val problems = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        logger.lifecycle("Artifact store access check for ${projectPath.get()}")
        configured.forEach { store ->
            logger.lifecycle("")
            logger.lifecycle("Store '${store.name}' (${store.type.lowercase()})")
            logger.lifecycle("  target          : ${store.targetUrl}")
            logger.lifecycle("  releases        : ${store.releasesUrl}")
            logger.lifecycle("  snapshots       : ${store.snapshotsUrl}")
            logger.lifecycle("  credentials     : ${store.credentials().displayName()}")
            logger.lifecycle("  groups          : ${groups(store).joinToString(", ").ifEmpty { "<none>" }}")
            if (store.auth != "NONE" && !store.hasCredentials()) {
                warnings.add(store.missingCredentialsMessage())
            }
            val targetUrl = uriOf(store.targetUrl, "Artifact store URL")
            if (targetUrl.isPlainHttp() && !targetUrl.isLoopback() && !store.allowInsecure) {
                problems.add(
                    "Store '${store.name}' uses plain HTTP (${store.targetUrl}) while allowInsecure is false.",
                )
            }
            if (store.isReposilite) {
                checkReposilite(store, problems, warnings)
            } else {
                checkGeneric(store, problems, warnings)
            }
        }

        warnings.distinct().forEach { logger.warn("Artifact store warning: $it") }
        if (problems.isNotEmpty()) {
            throw GradleException(
                buildString {
                    append("Artifact store access check failed (").append(problems.size).append(" problem")
                    append(if (problems.size == 1) "" else "s").appendLine("):")
                    problems.forEach { appendLine("  - $it") }
                },
            )
        }
        logger.lifecycle("")
        logger.lifecycle("Artifact store access check passed.")
    }

    private fun checkReposilite(
        store: StoreTarget,
        problems: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        val http = StoreHttp(store.baseUrl, store.credentials())
        val token =
            when (val result = readReposiliteToken(http)) {
                is TokenResult.Ok -> {
                    result.token
                }

                is TokenResult.Unauthorized -> {
                    problems.add(
                        if (store.hasCredentials()) {
                            "Reposilite rejected the credentials of store '${store.name}' (401: ${result.message}). " +
                                "'${store.credentialProperty("username")}' must be the token name and " +
                                "'${store.credentialProperty("password")}' its secret."
                        } else {
                            "Reposilite needs credentials for store '${store.name}' (401: ${result.message}). " +
                                store.missingCredentialsMessage()
                        },
                    )
                    null
                }

                is TokenResult.Unreachable -> {
                    problems.add("Cannot reach Reposilite for store '${store.name}': ${result.reason}")
                    null
                }

                is TokenResult.Other -> {
                    problems.add(
                        "Unexpected response ${result.status} from ${store.baseUrl}/api/auth/me for store " +
                            "'${store.name}': ${result.message}",
                    )
                    null
                }
            }

        if (token != null) {
            logger.lifecycle("  token name      : ${token.name ?: "<unknown>"}")
            logger.lifecycle("  manager         : ${token.manager}")
            logger.lifecycle(
                "  routes          : " +
                    if (token.routes.isEmpty()) {
                        "<none>"
                    } else {
                        token.routes.joinToString(", ") {
                            "${it.path}[${it.permission.removePrefix("route:")}]"
                        }
                    },
            )
            if (token.manager) {
                warnings.add(
                    "Store '${store.name}': the token is a MANAGER token, so Reposilite ignores its routes. " +
                        "Use a dedicated token with route access to '/${store.targetRepository}/' for normally " +
                        "scoped publishing.",
                )
            }
            checkRouteCoverage(store, token.routes, warnings)
        }

        checkReposiliteRepositories(store, http, problems, warnings)
    }

    private fun checkReposiliteRepositories(
        store: StoreTarget,
        http: StoreHttp,
        problems: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        val repositories =
            buildList {
                add("releasesUrl" to lastSegment(store.releasesUrl))
                add("snapshotsUrl" to lastSegment(store.snapshotsUrl))
            }.distinctBy { it.second }
        repositories.forEach { (property, repository) ->
            if (repository.isEmpty()) {
                problems.add(
                    "Store '${store.name}': cannot determine the route name from the configured URL. Set " +
                        "'${store.credentialProperty(property)}'.",
                )
                return@forEach
            }
            when (val details = http.api("maven/details/$repository")) {
                is StoreHttp.Fetch.Failed -> {
                    problems.add("Store '${store.name}': cannot read repository '$repository': ${details.reason}")
                }

                is StoreHttp.Fetch.Ok -> {
                    when (details.status) {
                        200 -> {
                            logger.lifecycle("  repository      : /$repository exists")
                        }

                        401, 403 -> {
                            warnings.add(
                                "Store '${store.name}': repository '$repository' needs a token with read " +
                                    "access (${details.status}).",
                            )
                        }

                        404 -> {
                            problems.add(
                                "Store '${store.name}': repository '$repository' does not exist at " +
                                    "${store.baseUrl}. Create it in the store, or fix " +
                                    "'${store.credentialProperty(property)}'.",
                            )
                        }

                        else -> {
                            warnings.add(
                                "Store '${store.name}': repository '$repository' returned ${details.status}: " +
                                    StoreHttp.message(details.body),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun checkRouteCoverage(
        store: StoreTarget,
        routes: List<ReposiliteRoute>,
        warnings: MutableList<String>,
    ) {
        val repository = store.targetRepository
        if (repository.isEmpty()) return
        val writable = routes.filter { it.permission == WRITE_PERMISSION }
        val groups = groups(store)
        val targets = if (groups.isEmpty()) listOf("/$repository/") else groups.map { "/$repository/$it/" }
        targets.forEach { path ->
            if (writable.none { path.startsWith(it.path, ignoreCase = true) }) {
                warnings.add(
                    "Store '${store.name}': no write route covers '$path'. Publishing to ${store.targetUrl} " +
                        "fails with 403 unless the token is MANAGER. Add it with the Reposilite console: " +
                        "route-add <token-name> ${path.trimEnd('/')}/ rw",
                )
            }
        }
    }

    private fun checkGeneric(
        store: StoreTarget,
        problems: MutableList<String>,
        warnings: MutableList<String>,
    ) {
        val urls =
            listOf(store.targetUrl, store.releasesUrl, store.snapshotsUrl)
                .filter(String::isNotBlank)
                .distinct()
        urls.forEach { url ->
            when (val status = probeRepositoryUrl(url, store.credentials())) {
                PomStatus.Exists -> {
                    logger.lifecycle("  reachable       : $url")
                }

                PomStatus.Missing -> {
                    if (uriOf(url, "Artifact store URL").scheme.equals("file", ignoreCase = true)) {
                        logger.lifecycle("  reachable       : $url (created on first publish)")
                    } else {
                        problems.add("Store '${store.name}': the repository URL $url was not found (404).")
                    }
                }

                is PomStatus.Denied -> {
                    if (store.hasCredentials()) {
                        problems.add(
                            "Store '${store.name}': the credentials were rejected at $url (${status.status}).",
                        )
                    } else {
                        problems.add(
                            "Store '${store.name}': $url needs credentials (${status.status}). " +
                                store.missingCredentialsMessage(),
                        )
                    }
                }

                is PomStatus.Unknown -> {
                    warnings.add("Store '${store.name}': cannot fully check $url: ${status.reason}")
                }

                is PomStatus.Unreachable -> {
                    problems.add("Store '${store.name}' cannot be reached at $url: ${status.reason}")
                }
            }
        }
    }

    private fun groups(store: StoreTarget): List<String> =
        (listOf(projectGroup.get()) + store.includeGroups)
            .filter { it.isNotBlank() && it != Project.DEFAULT_VERSION }
            .distinct()

    private fun lastSegment(url: String): String =
        try {
            URI(url).lastPathSegment()
        } catch (_: Exception) {
            ""
        }
}
