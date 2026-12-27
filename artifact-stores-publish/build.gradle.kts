import groovy.util.Node
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.tasks.GenerateModuleMetadata
import org.gradle.plugin.compatibility.compatibility
import org.gradle.plugin.devel.tasks.PluginUnderTestMetadata

plugins {
    kotlin("jvm")
    `java-gradle-plugin`
    `maven-publish`
    id("org.jlleitschuh.gradle.ktlint")
    id("com.gradleup.shadow")
    // Publishes the plugin to the Gradle Plugin Portal. Only the release workflow runs the upload.
    id("com.gradle.plugin-publish")
}

// BCV 0.18.2 applies itself through `allprojects`, which Isolated Projects rejects. Keep it off in the
// normal build and run `apiCheck` in a dedicated job with `-Dorg.gradle.isolated-projects=false`.
val isolatedProjects =
    System.getProperty("org.gradle.isolated-projects")?.toBoolean()
        ?: providers.gradleProperty("org.gradle.isolated-projects").orNull?.toBoolean()
        ?: false
if (!isolatedProjects) {
    apply(plugin = "org.jetbrains.kotlinx.binary-compatibility-validator")
}

group = "net.snobo"

// The release workflow passes the version from the release tag. Every other build is a local snapshot.
version = providers.gradleProperty("version").orElse("local-SNAPSHOT").get()

base {
    // The implementation artifact matches the subproject folder name. No old publish-gradle-plugin
    // coordinate is kept.
    archivesName.set("artifact-stores-publish")
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // Keep the plugin loadable by Gradle 8.14 and newer, which still run on Java 17.
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

/**
 * Only the support module goes into the shaded jar. Gradle and the Kotlin standard library are provided by the
 * Gradle runtime of the consumer and must not be bundled.
 */
val shaded =
    configurations.create("shaded") {
        isCanBeConsumed = false
        isCanBeResolved = true
    }

/**
 * TestKit fixtures declare their stores with the settings plugin, so its jar and runtime classpath join the
 * plugin-under-test classpath. This configuration is test-only and does not affect the publication.
 */
val functionalTestPlugins =
    configurations.create("functionalTestPlugins") {
        isCanBeConsumed = false
        isCanBeResolved = true
    }

dependencies {
    implementation(project(":artifact-store-support"))
    shaded(project(":artifact-store-support")) {
        isTransitive = false
    }
    functionalTestPlugins(project(":artifact-stores"))
    testImplementation(kotlin("test"))
}

val projectUrl = "https://github.com/DevSnobo/artifact-stores-gradle-plugin"
val projectDescription =
    "Publishes the Maven publications of a module to Reposilite, Nexus, Artifactory or a generic Maven store " +
        "declared in settings.gradle.kts."

gradlePlugin {
    website = projectUrl
    vcsUrl = "$projectUrl.git"
    plugins {
        create("publish") {
            id = "net.snobo.artifact-stores.publish"
            implementationClass = "net.snobo.artifactstores.publish.ArtifactStorePublishPlugin"
            displayName = "Artifact store publishing"
            description = projectDescription
            tags.addAll("maven", "publishing", "repository", "reposilite", "nexus", "artifactory")
            compatibility {
                features {
                    // The publish upload path opts out of the configuration cache when explicit credentials
                    // are configured (a Gradle limitation), so only Isolated Projects is claimed.
                    isolatedProjects = true
                }
            }
        }
    }
}

tasks.named<PluginUnderTestMetadata>("pluginUnderTestMetadata") {
    pluginClasspath.from(functionalTestPlugins)
}

tasks.test {
    useJUnitPlatform()
    // A different Gradle version for the TestKit builds changes the outcome, so it must invalidate the task.
    inputs.property(
        "artifactStoreTestGradleVersion",
        providers.environmentVariable("ARTIFACT_STORE_TEST_GRADLE_VERSION").orElse("wrapper"),
    )
    // Reuse one TestKit Gradle home per test worker JVM. A fresh home per test cold-starts a Gradle
    // daemon for every test; a shared home keeps one warm daemon. It is a cache, not a task input;
    // the TestKit daemons stop when the test worker JVM exits.
    val testKitRoot =
        layout.buildDirectory
            .dir("testkit-gradle-homes")
            .get()
            .asFile
    systemProperty("artifactStores.testKitRoot", testKitRoot.absolutePath)
    doFirst {
        // Start each test task run from clean homes. Never delete per test: a live TestKit daemon
        // still uses its home, and an orphaned daemon from a killed run may hold files on Windows.
        testKitRoot.deleteRecursively()
    }
}

tasks.jar {
    // shadowJar owns the empty classifier; the plain jar is published under an explicit classifier.
    archiveClassifier.set("main")
}

tasks.shadowJar {
    // The plugin-publish plugin publishes the shadow jar as the main plugin artifact, which requires that
    // shadowJar carries no classifier.
    archiveClassifier.set("")
    configurations = listOf(shaded)
    // INCLUDE lets the Kotlin metadata transformer see and merge every .kotlin_module entry.
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
}

tasks.processResources {
    from(file("../LICENSE")) { into("META-INF") }
    from(file("../NOTICE")) { into("META-INF") }
}

tasks.withType<Jar>().matching { it.name == "sourcesJar" }.configureEach {
    // projectDir is immutable project data, so this stays Isolated Projects compatible.
    from(project(":artifact-store-support").projectDir.resolve("src/main/kotlin"))
    from(file("../LICENSE")) { into("META-INF") }
    from(file("../NOTICE")) { into("META-INF") }
}

// The Gradle metadata of pluginMaven would still name the support project as a dependency, but its classes are
// inside the shaded jar. The plugin artifact is published with a POM only.
tasks.withType<GenerateModuleMetadata>().configureEach {
    if (name == "generateMetadataFileForPluginMavenPublication") {
        enabled = false
    }
}

publishing {
    // A clean clone has no reposiliteUrl, so it configures no remote repository and `check` needs
    // no private infrastructure. The release workflow supplies the URL and the write token.
    val baseUrl = providers.gradleProperty("reposiliteUrl").orNull
    if (baseUrl != null) {
        repositories {
            maven {
                name = "Reposilite"
                val route = if (version.toString().endsWith("-SNAPSHOT")) "snapshots" else "releases"
                url = uri("${baseUrl.trimEnd('/')}/$route")
                isAllowInsecureProtocol = baseUrl.startsWith("http://")
                val publisher = providers.gradleProperty("reposilitePublisher").orNull
                val token = providers.gradleProperty("reposiliteToken").orNull
                if (!publisher.isNullOrBlank() && !token.isNullOrBlank()) {
                    credentials {
                        username = publisher
                        password = token
                    }
                }
            }
        }
    }
}

afterEvaluate {
    extensions.configure<PublishingExtension> {
        publications.named<MavenPublication>("pluginMaven") {
            // The new implementation artifact is net.snobo:artifact-stores-publish, matching the subproject
            // folder. The old publish-gradle-plugin coordinate is not preserved.
            artifactId = "artifact-stores-publish"
            // The plain jar exists only so the shaded jar can own the empty classifier; it is not an
            // artifact consumers should resolve.
            artifacts.removeIf { it.classifier == "main" }
            pom.withXml {
                val root = asNode()
                root.children().filterIsInstance<Node>().forEach { container ->
                    if (container.name().toString().substringAfterLast('}') != "dependencies") return@forEach
                    container.children().filterIsInstance<Node>().forEach { dependency ->
                        if (dependency.name().toString().substringAfterLast('}') != "dependency") return@forEach
                        val bundled =
                            dependency.children().filterIsInstance<Node>().any {
                                it.name().toString().substringAfterLast('}') == "artifactId" &&
                                    it.text() == "artifact-store-support"
                            }
                        if (bundled) {
                            container.remove(dependency)
                        }
                    }
                }
            }
            pom {
                name.set("Artifact Store Publishing Gradle Plugin")
                description.set(projectDescription)
                url.set(projectUrl)
                licenses {
                    license {
                        name.set("Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        distribution.set("repo")
                    }
                }
                scm {
                    url.set(projectUrl)
                    connection.set("scm:git:$projectUrl.git")
                    developerConnection.set("scm:git:ssh://git@github.com/DevSnobo/artifact-stores-gradle-plugin.git")
                }
            }
        }
    }
}

ktlint {
    version.set("1.8.0")
}
