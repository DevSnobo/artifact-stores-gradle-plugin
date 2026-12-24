package net.snobo.artifactstores.publish

/** Deterministic names derived from a store name. */
internal object ArtifactStoreNames {
    /** Gradle names publish tasks `publish<Publication>PublicationTo<Repository>Repository`. */
    fun publishTaskSuffix(repositoryName: String): String =
        "PublicationTo" + repositoryName.replaceFirstChar { it.uppercaseChar() } + "Repository"

    /** `publishUsername` becomes `PUBLISH_USERNAME`, so the environment name is predictable. */
    fun environmentSuffix(field: String): String = field.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").uppercase()
}
