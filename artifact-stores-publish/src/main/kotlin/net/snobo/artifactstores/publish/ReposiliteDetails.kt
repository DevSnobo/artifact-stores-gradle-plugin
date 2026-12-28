package net.snobo.artifactstores.publish

/** One route entry of a Reposilite access token. */
internal data class ReposiliteRoute(
    val path: String,
    val permission: String,
)

/** The parts of `GET /api/auth/me` the checks use. */
internal data class ReposiliteToken(
    val name: String?,
    val manager: Boolean,
    val routes: List<ReposiliteRoute>,
)

internal sealed interface TokenResult {
    data class Ok(
        val token: ReposiliteToken,
    ) : TokenResult

    data class Unauthorized(
        val message: String,
    ) : TokenResult

    data class Unreachable(
        val reason: String,
    ) : TokenResult

    data class Other(
        val status: Int,
        val message: String,
    ) : TokenResult
}

internal fun readReposiliteToken(http: StoreHttp): TokenResult =
    when (val auth = http.api("auth/me")) {
        is StoreHttp.Fetch.Failed -> {
            TokenResult.Unreachable(auth.reason)
        }

        is StoreHttp.Fetch.Ok -> {
            when (auth.status) {
                200 -> {
                    val body = StoreHttp.json(auth.body)
                    val name = (body?.get("accessToken") as? Map<*, *>)?.get("name")?.toString()
                    val manager =
                        (body?.get("permissions") as? List<*>)
                            .orEmpty()
                            .any { (it as? Map<*, *>)?.get("identifier") == MANAGER_PERMISSION }
                    val routes =
                        (body?.get("routes") as? List<*>).orEmpty().mapNotNull { entry ->
                            val route = entry as? Map<*, *> ?: return@mapNotNull null
                            val path = route["path"]?.toString() ?: return@mapNotNull null
                            val permission =
                                (route["permission"] as? Map<*, *>)?.get("identifier")?.toString()
                                    ?: return@mapNotNull null
                            ReposiliteRoute(path, permission)
                        }
                    TokenResult.Ok(ReposiliteToken(name, manager, routes))
                }

                401 -> {
                    TokenResult.Unauthorized(StoreHttp.message(auth.body))
                }

                else -> {
                    TokenResult.Other(auth.status, StoreHttp.message(auth.body))
                }
            }
        }
    }

/** `true` when the repository accepts redeployment; `null` when the settings are not readable. */
internal fun redeploymentAllowed(
    http: StoreHttp,
    repository: String,
): Boolean? {
    val response = http.api("settings/domain/maven")
    if (response !is StoreHttp.Fetch.Ok || response.status != 200) return null
    val repositories = StoreHttp.json(response.body)?.get("repositories") as? List<*> ?: return null
    return repositories
        .mapNotNull { entry ->
            val map = entry as? Map<*, *> ?: return@mapNotNull null
            val id = map["id"]?.toString() ?: return@mapNotNull null
            val redeployment = map["redeployment"]?.toString()?.toBooleanStrictOrNull() ?: return@mapNotNull null
            id to redeployment
        }.toMap()[repository]
}

internal const val MANAGER_PERMISSION: String = "access-token:manager"
internal const val WRITE_PERMISSION: String = "route:write"
