import java.util.Properties

plugins {
    base
    // Declare the plugin versions once for both subprojects; none of them is applied to the root project.
    kotlin("jvm") version "2.5.0" apply false
    id("org.jlleitschuh.gradle.ktlint") version "15.0.1" apply false
    id("com.gradleup.shadow") version "9.6.1" apply false
    id("com.gradle.plugin-publish") version "2.2.1" apply false
    // The repository's publishing subprojects apply the last published publish plugin.
    id("net.snobo.artifact-stores.publish") version "0.8.0" apply false
    // Applied conditionally by the subprojects: BCV 0.18.2 is not Isolated Projects compatible.
    id("org.jetbrains.kotlinx.binary-compatibility-validator") version "0.18.2" apply false
}

/**
 * Fails when the wrapper stops pinning a bin distribution, drops its checksum, or falls below the
 * minimum supported Gradle line. setup-gradle validates the wrapper JAR itself.
 */
val minimumGradle = providers.gradleProperty("artifactStores.minimumGradle").orNull

val verifyWrapper =
    tasks.register("verifyWrapper") {
        val minimumVersion = minimumGradle
        group = "verification"
        description = "Checks that the wrapper is a pinned bin distribution at or above the minimum version."
        val propertiesFile = layout.projectDirectory.file("gradle/wrapper/gradle-wrapper.properties")
        inputs.file(propertiesFile)
        inputs.property("minimumGradle", minimumVersion ?: "")
        doLast {
            fun versionAtLeast(
                version: String,
                minimum: String,
            ): Boolean {
                val current = version.split('.').map(String::toInt)
                val floor = minimum.split('.').map(String::toInt)
                for (index in 0 until maxOf(current.size, floor.size)) {
                    val a = current.getOrElse(index) { 0 }
                    val b = floor.getOrElse(index) { 0 }
                    if (a != b) return a > b
                }
                return true
            }

            val properties =
                Properties().apply {
                    propertiesFile.asFile.inputStream().use { load(it) }
                }
            val distributionUrl = properties.getProperty("distributionUrl").orEmpty()
            val distributionMatch =
                Regex("""gradle-(\d+\.\d+(?:\.\d+)?)-bin\.zip$""").find(distributionUrl)
            check(distributionMatch != null) {
                "The wrapper distribution must be a Gradle -bin.zip, but distributionUrl is: $distributionUrl"
            }
            val wrapperVersion = distributionMatch.groupValues[1]
            val minimum = minimumVersion
            check(minimum != null && minimum.isNotBlank()) {
                "gradle.properties must set artifactStores.minimumGradle"
            }
            check(versionAtLeast(wrapperVersion, minimum)) {
                "The wrapper distribution must be Gradle $minimum or newer, but distributionUrl is: $distributionUrl"
            }
            val checksum = properties.getProperty("distributionSha256Sum").orEmpty()
            check(checksum.matches(Regex("[0-9a-f]{64}"))) {
                "gradle-wrapper.properties must pin distributionSha256Sum to the SHA-256 of the distribution ZIP."
            }
        }
    }

tasks.named("check") {
    dependsOn(verifyWrapper)
}
