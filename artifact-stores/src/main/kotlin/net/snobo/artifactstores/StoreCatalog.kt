package net.snobo.artifactstores

import net.snobo.artifactstores.support.ArtifactStoreCatalog
import net.snobo.artifactstores.support.ArtifactStoreDescriptor
import org.gradle.api.initialization.Settings

internal fun ResolvedArtifactStore.toDescriptor(): ArtifactStoreDescriptor {
    val basic = credentials as? StoreCredentials.Basic
    val header = credentials as? StoreCredentials.Header
    return ArtifactStoreDescriptor(
        name = name,
        type = type,
        repositoryName = repositoryName,
        baseUrl = baseUrl.toString(),
        releasesUrl = releasesUrl.toString(),
        snapshotsUrl = snapshotsUrl.toString(),
        auth = auth,
        username = basic?.username.orEmpty(),
        password = basic?.password.orEmpty(),
        headerName = header?.name.orEmpty(),
        headerValue = header?.value.orEmpty(),
        allowInsecure = allowInsecure,
        includeGroups = includeGroups,
    )
}

internal fun Settings.registerArtifactStoreCatalog(stores: List<ResolvedArtifactStore>) {
    val descriptors = stores.map { it.toDescriptor() }
    gradle.sharedServices.registerIfAbsent(
        ArtifactStoreCatalog.SERVICE_NAME,
        ArtifactStoreCatalog::class.java,
    ) { spec ->
        spec.parameters.stores.set(descriptors)
    }
}
