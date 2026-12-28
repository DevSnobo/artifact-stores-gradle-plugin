package net.snobo.artifactstores.publish

import net.snobo.artifactstores.support.StoreFieldNames
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import javax.inject.Inject

/**
 * One publish target referencing an artifact store from the settings `artifactStores` catalog by [name].
 *
 * The block carries only publishing overrides. Store type, URLs, routes, auth mode and default credentials
 * come from the catalog descriptor. Credential properties default to the optional write-token override keys
 * `artifactStore.<name>.publishUsername` and the matching environment variables.
 */
abstract class ArtifactStorePublishTarget
    @Inject
    constructor(
        val name: String,
        providers: ProviderFactory,
    ) {
        /** Basic auth user name override. Defaults to the settings store's credentials. */
        abstract val username: Property<String>

        /** Basic auth password override. Never logged. */
        abstract val password: Property<String>

        /** Header auth name override. Defaults to the settings store's credentials. */
        abstract val headerName: Property<String>

        /** Header auth value override. Never logged. */
        abstract val headerValue: Property<String>

        /** Publishing repository name override. Defaults to the settings store's repositoryName. */
        abstract val repositoryName: Property<String>

        /** Set to false to skip this target without deleting its declaration. The default is true. */
        abstract val enabled: Property<Boolean>

        init {
            val names = StoreFieldNames(name)
            username.convention(publishOverride(providers, names, "publishUsername"))
            password.convention(publishOverride(providers, names, "publishPassword"))
            headerName.convention(publishOverride(providers, names, "publishHeaderName"))
            headerValue.convention(publishOverride(providers, names, "publishHeaderValue"))
            enabled.convention(true)
        }

        private fun publishOverride(
            providers: ProviderFactory,
            names: StoreFieldNames,
            field: String,
        ): Provider<String> =
            providers
                .gradleProperty("artifactStore.$name.$field")
                .orElse(
                    providers.environmentVariable(
                        names.environmentPrefix + ArtifactStoreNames.environmentSuffix(field),
                    ),
                )
    }
