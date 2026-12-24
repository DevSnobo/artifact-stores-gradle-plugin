package net.snobo.artifactstores

import net.snobo.artifactstores.support.ArtifactStoreProfile
import net.snobo.artifactstores.support.ArtifactStoreProfiles
import net.snobo.artifactstores.support.StoreField
import net.snobo.artifactstores.support.StoreFieldNames
import net.snobo.artifactstores.support.id
import net.snobo.artifactstores.support.isLoopback
import net.snobo.artifactstores.support.isPlainHttp
import net.snobo.artifactstores.support.withRoute
import org.gradle.api.GradleException
import org.gradle.api.logging.Logger
import java.net.URI

/** Plain, final values of one store. The settings are read exactly once, at registration time. */
internal data class ResolvedArtifactStore(
    val name: String,
    val type: ArtifactStoreType,
    val repositoryName: String,
    val baseUrl: URI,
    val releasesUrl: URI,
    val snapshotsUrl: URI,
    val auth: AuthType,
    val credentials: StoreCredentials,
    val includeGroups: List<String>,
    val exclusive: Boolean,
    val allowInsecure: Boolean,
    val forDependencies: Boolean,
    val forPlugins: Boolean,
)

/** Which Maven version kind one Gradle repository serves. */
internal enum class RepositoryContent {
    RELEASES,
    SNAPSHOTS,
    BOTH,
}

/** One Gradle repository to create for a store. */
internal data class RepositoryDefinition(
    val name: String,
    val url: URI,
    val content: RepositoryContent,
)

internal sealed interface StoreCredentials {
    data object None : StoreCredentials

    data class Basic(
        val username: String,
        val password: String,
    ) : StoreCredentials

    data class Header(
        val name: String,
        val value: String,
    ) : StoreCredentials
}

/** Auth mode for diagnostics. Never includes a username, password or header value. */
internal val StoreCredentials.mode: String
    get() =
        when (this) {
            StoreCredentials.None -> "none"
            is StoreCredentials.Basic -> "basic"
            is StoreCredentials.Header -> "header"
        }

internal fun ResolvedArtifactStore.repositoryDefinitions(): List<RepositoryDefinition> =
    if (snapshotsUrl == releasesUrl) {
        listOf(RepositoryDefinition(repositoryName, releasesUrl, RepositoryContent.BOTH))
    } else {
        listOf(
            RepositoryDefinition("$repositoryName-Releases", releasesUrl, RepositoryContent.RELEASES),
            RepositoryDefinition("$repositoryName-Snapshots", snapshotsUrl, RepositoryContent.SNAPSHOTS),
        )
    }

/**
 * Resolves the store once, at registration time. Returns null for a store that registers nowhere, so a fully
 * disabled store is not validated at all.
 */
internal fun ArtifactStore.resolve(logger: Logger): ResolvedArtifactStore? {
    if (!enabled.get()) {
        logger.info("Artifact store '$name' is disabled; no repository was registered for it.")
        return null
    }
    val profile = ArtifactStoreProfiles.of(type.get())
    val dependencies = forDependencies.get()
    val plugins = forPlugins.get()
    if (!dependencies && !plugins) {
        logger.info(
            "Artifact store '$name' (${profile.type.id}) has both 'forDependencies' and 'forPlugins' set to " +
                "false; it is listed in the publishing catalog and registers no resolution repository.",
        )
    }
    val groups = includeGroups.get().filter { it.isNotBlank() }
    val exclusive = exclusive.get()
    if (exclusive && groups.isEmpty()) {
        throw GradleException(
            "Artifact store '$name' sets 'exclusive = true' but has no 'includeGroups'. " +
                "An exclusive store needs at least one group to filter.",
        )
    }
    val names = StoreFieldNames(name)
    val baseUrl = url.orNull
    val releases = releasesUrl.orNull ?: releaseFromBaseUrl(baseUrl, names, profile)
    val snapshots = snapshotsUrl.orNull ?: snapshotFromBaseUrl(baseUrl, releases)
    val allowInsecure = allowInsecure.get()
    val authType = auth.get()
    requireSecureUrls(name, allowInsecure, releases, snapshots)
    warnWhenInsecure(logger, allowInsecure, releases, snapshots)
    val resolved =
        ResolvedArtifactStore(
            name = name,
            type = profile.type,
            repositoryName = repositoryName.orNull?.takeIf { it.isNotBlank() } ?: name,
            baseUrl = baseUrl ?: releases,
            releasesUrl = releases,
            snapshotsUrl = snapshots,
            auth = authType,
            credentials = resolveCredentials(profile, names, authType, logger),
            includeGroups = groups,
            exclusive = exclusive,
            allowInsecure = allowInsecure,
            forDependencies = dependencies,
            forPlugins = plugins,
        )
    logger.info(
        "Artifact store '${resolved.name}' (${resolved.type.id}): " +
            "releases=${resolved.releasesUrl}, snapshots=${resolved.snapshotsUrl}, " +
            "auth=${resolved.credentials.mode}, groups=${resolved.includeGroups.ifEmpty { listOf("<none>") }}, " +
            "repository='${resolved.repositoryName}', dependencies=${resolved.forDependencies}, " +
            "plugins=${resolved.forPlugins}, exclusive=${resolved.exclusive}",
    )
    return resolved
}

private fun ArtifactStore.releaseFromBaseUrl(
    baseUrl: URI?,
    names: StoreFieldNames,
    profile: ArtifactStoreProfile,
): URI {
    if (baseUrl == null) {
        throw GradleException(
            "Artifact store '$name' (${profile.type.id}) has no releases repository. Set 'url' " +
                "(${names.gradleProperty(StoreField.URL)} or ${names.environmentVariable(StoreField.URL)}) to use " +
                "the store's releases route, set 'releasesUrl' (${names.gradleProperty(StoreField.RELEASES_URL)} " +
                "or ${names.environmentVariable(StoreField.RELEASES_URL)}), or set 'releasesRepository' " +
                "(${names.gradleProperty(StoreField.RELEASES_REPOSITORY)} or " +
                "${names.environmentVariable(StoreField.RELEASES_REPOSITORY)}) together with 'url'.",
        )
    }
    val route = releasesRepository.orNull?.takeIf { it.isNotBlank() }
    return route?.let(baseUrl::withRoute) ?: baseUrl
}

private fun ArtifactStore.snapshotFromBaseUrl(
    baseUrl: URI?,
    releases: URI,
): URI {
    if (baseUrl == null) return releases
    val route = snapshotsRepository.orNull?.takeIf { it.isNotBlank() }
    return route?.let(baseUrl::withRoute) ?: baseUrl
}

/**
 * Plain HTTP URLs outside the literal loopback address 127.0.0.1. Gradle treats 127.0.0.1 as secure, so
 * these are the URLs that need an explicit `allowInsecure` opt-in.
 */
internal fun plainHttpUrlsOutsideLoopback(
    releasesUrl: URI,
    snapshotsUrl: URI,
): List<URI> =
    listOf(releasesUrl, snapshotsUrl)
        .distinct()
        .filter { it.isPlainHttp() && !it.isLoopback() }

/** Fails before any repository is created, so the message names the store instead of Gradle's repository. */
internal fun requireSecureUrls(
    storeName: String,
    allowInsecure: Boolean,
    releasesUrl: URI,
    snapshotsUrl: URI,
) {
    if (allowInsecure) return
    val url = plainHttpUrlsOutsideLoopback(releasesUrl, snapshotsUrl).firstOrNull() ?: return
    throw GradleException(
        "Artifact store '$storeName' resolves to plain HTTP ($url) but 'allowInsecure' is false. Use an https " +
            "URL, or set 'allowInsecure = true' to register the store anyway. Plain HTTP is allowed by default " +
            "only for the loopback address 127.0.0.1.",
    )
}

private fun ArtifactStore.warnWhenInsecure(
    logger: Logger,
    allowInsecure: Boolean,
    releasesUrl: URI,
    snapshotsUrl: URI,
) {
    if (!allowInsecure) return
    plainHttpUrlsOutsideLoopback(releasesUrl, snapshotsUrl).forEach { url ->
        logger.warn(
            "Artifact store '$name' is reached over plain HTTP ($url). Credentials travel unencrypted and the " +
                "repository is registered with the insecure protocol opt-in. Prefer https for anything but the " +
                "loopback address 127.0.0.1.",
        )
    }
}

private fun ArtifactStore.resolveCredentials(
    profile: ArtifactStoreProfile,
    names: StoreFieldNames,
    authType: AuthType,
    logger: Logger,
): StoreCredentials =
    when (authType) {
        AuthType.NONE -> {
            StoreCredentials.None
        }

        AuthType.BASIC -> {
            credentialsPair(
                profile = profile,
                names = names,
                firstField = StoreField.USERNAME,
                secondField = StoreField.PASSWORD,
                first = username.orNull,
                second = password.orNull,
                logger = logger,
            )?.let { (user, secret) -> StoreCredentials.Basic(user, secret) } ?: StoreCredentials.None
        }

        AuthType.HEADER -> {
            credentialsPair(
                profile = profile,
                names = names,
                firstField = StoreField.HEADER_NAME,
                secondField = StoreField.HEADER_VALUE,
                first = headerName.orNull,
                second = headerValue.orNull,
                logger = logger,
            )?.let { (header, value) -> StoreCredentials.Header(header, value) } ?: StoreCredentials.None
        }
    }

@Suppress("LongParameterList")
private fun ArtifactStore.credentialsPair(
    profile: ArtifactStoreProfile,
    names: StoreFieldNames,
    firstField: StoreField,
    secondField: StoreField,
    first: String?,
    second: String?,
    logger: Logger,
): Pair<String, String>? {
    val firstValue = first?.takeIf { it.isNotBlank() }
    val secondValue = second?.takeIf { it.isNotBlank() }
    if (firstValue != null && secondValue != null) {
        return firstValue to secondValue
    }
    if (firstValue == null && secondValue == null) {
        logger.warn(
            "Artifact store '$name' (${profile.type.id}) has no credentials. Set " +
                "${names.gradleProperty(firstField)} and ${names.gradleProperty(secondField)}, or " +
                "${names.environmentVariable(firstField)} and ${names.environmentVariable(secondField)}. The " +
                "repository is registered without credentials, so public reads may work and protected reads fail.",
        )
        return null
    }
    val present = if (firstValue != null) firstField else secondField
    val missing = if (firstValue != null) secondField else firstField
    throw GradleException(
        "Artifact store '$name' (${profile.type.id}) has '${present.property}' but no '${missing.property}'. Set " +
            "${names.gradleProperty(firstField)} and ${names.gradleProperty(secondField)}, or " +
            "${names.environmentVariable(firstField)} and ${names.environmentVariable(secondField)}, or neither.",
    )
}
