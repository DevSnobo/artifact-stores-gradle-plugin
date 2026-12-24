package net.snobo.artifactstores.publish

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.provider.Provider

private val providerDescription = Regex("""^(provider|map|or|flatMap|zip)\(.*$""")

internal fun String.looksLikeProviderDescription(): Boolean = providerDescription.matches(this)

/**
 * Resolves the project version before route selection. A Provider must have a value; a provider description
 * such as `provider(?)` must never become a repository path.
 */
internal fun Project.resolvePublishVersion(): String {
    val raw = version
    val text =
        if (raw is Provider<*>) {
            val resolved =
                try {
                    raw.orNull
                } catch (exception: Exception) {
                    throw GradleException(
                        "Project '$path' has a Provider version that cannot be resolved: ${exception.message}",
                        exception,
                    )
                }
            resolved?.toString()
                ?: throw GradleException(
                    "Project '$path' has a Provider version without a value. The publish plugin resolves the " +
                        "version before it chooses the releases or snapshots URL; set a concrete version or " +
                        "give the version provider a value.",
                )
        } else {
            raw.toString()
        }

    if (text.isNotBlank() && text != Project.DEFAULT_VERSION && text.looksLikeProviderDescription()) {
        throw GradleException(
            "Project '$path' resolves its version to '$text', which looks like a Provider description. " +
                "The publish plugin resolves a Provider version before route selection and never publishes a " +
                "literal provider string; assign a concrete version.",
        )
    }
    return text
}
