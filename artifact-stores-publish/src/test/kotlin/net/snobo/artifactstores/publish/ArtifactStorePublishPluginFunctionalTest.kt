package net.snobo.artifactstores.publish

import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.gradle.util.GradleVersion
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Set ARTIFACT_STORE_TEST_GRADLE_VERSION to run the whole suite against another Gradle release. */
private val testGradleVersion: String? = System.getenv("ARTIFACT_STORE_TEST_GRADLE_VERSION")

class ArtifactStorePublishPluginFunctionalTest {
    private lateinit var projectDir: File
    private lateinit var stub: ArtifactStoreStub

    // One Gradle home per test worker JVM, so the whole class shares one warm TestKit daemon.
    // The root is an absolute path from the build script; Gradle caches, not test state, live here.
    private val testKitDir: File =
        File(System.getProperty("artifactStores.testKitRoot")!!)
            .resolve("worker-" + ProcessHandle.current().pid())
            .apply { mkdirs() }

    @BeforeTest
    fun setUp() {
        projectDir = Files.createTempDirectory("artifact-store-publish-test").toFile()
        stub = ArtifactStoreStub().start()
    }

    @AfterTest
    fun tearDown() {
        stub.stop()
        projectDir.deleteRecursively()
    }

    private fun write(
        path: String,
        content: String,
    ) {
        val file = File(projectDir, path)
        file.parentFile?.mkdirs()
        file.writeText(content.trimIndent())
    }

    private fun runner(
        vararg args: String,
        environment: Map<String, String> = emptyMap(),
    ): GradleRunner {
        // CI exports store credentials for other builds. TestKit builds inherit the environment, so keep
        // those variables out of scratch builds unless the test sets them itself.
        val cleanEnvironment =
            System.getenv().filterKeys {
                !it.startsWith("ARTIFACT_STORE_") &&
                    !it.startsWith("REPOSILITE_") &&
                    !it.startsWith("ORG_GRADLE_PROJECT_artifactStore") &&
                    !it.startsWith("ORG_GRADLE_PROJECT_reposilite")
            } + environment
        val runner =
            GradleRunner
                .create()
                .withProjectDir(projectDir)
                .withPluginClasspath()
                .withTestKitDir(testKitDir)
                .withEnvironment(cleanEnvironment)
        testGradleVersion?.let { runner.withGradleVersion(it) }
        return runner.withArguments(*args, "--stacktrace")
    }

    private fun isolatedProjects(): List<String> =
        if (gradleVersionUnderTest() >= GradleVersion.version("9.7")) {
            listOf("--isolated-projects")
        } else {
            listOf("-Dorg.gradle.unsafe.isolated-projects=true")
        }

    private fun gradleVersionUnderTest(): GradleVersion =
        testGradleVersion?.let { GradleVersion.version(it) } ?: GradleVersion.current()

    private fun basicCredentials(
        store: String = "oss",
        name: String = "net-snobo-publisher",
        secret: String = "stub-secret",
    ) = "artifactStore.$store.username=$name\nartifactStore.$store.password=$secret\n"

    private fun store(
        type: String,
        name: String,
        url: String? = null,
        extra: String = "",
    ): String =
        buildString {
            append("$type(\"$name\") {\n")
            if (url != null) append("    url = uri(\"$url\")\n")
            if (extra.isNotBlank()) append(extra.trimIndent().prependIndent("    ")).append('\n')
            append("}")
        }

    private fun settings(
        stores: String,
        extra: String = "",
    ) {
        val text =
            buildString {
                appendLine("plugins { id(\"net.snobo.artifact-stores\") }")
                appendLine()
                appendLine("artifactStores {")
                appendLine(stores.trimIndent().prependIndent("    "))
                appendLine("}")
                appendLine()
                if (extra.isNotBlank()) {
                    appendLine(extra.trimIndent())
                    appendLine()
                }
                appendLine("rootProject.name = \"publish-probe\"")
            }
        File(projectDir, "settings.gradle.kts").writeText(text)
    }

    private fun singleModule(
        stores: String,
        targets: String,
        version: String = "\"1.0.0\"",
        credentials: String = basicCredentials(),
        extraBuild: String = "",
    ) {
        settings(stores)
        if (credentials.isNotBlank()) write("gradle.properties", credentials)
        write(
            "build.gradle.kts",
            """
            plugins {
                `java-library`
                id("net.snobo.artifact-stores.publish")
            }

            group = "net.snobo.probe"
            version = $version

            artifactStorePublishing {
                $targets
            }

            publishing {
                publications {
                    create<MavenPublication>("maven") {
                        artifactId = "probe"
                        from(components["java"])
                    }
                }
            }

            $extraBuild
            """,
        )
    }

    private fun singleStore(
        type: String,
        name: String,
        url: String? = null,
        storeExtra: String = "",
        targetBlock: String = "",
        version: String = "\"1.0.0\"",
        credentials: String = basicCredentials(name),
        extraBuild: String = "",
    ) {
        val target =
            if (targetBlock.isBlank()) {
                "publishTo(\"$name\")"
            } else {
                "publishTo(\"$name\") {\n$targetBlock\n}"
            }
        singleModule(store(type, name, url, storeExtra), target, version, credentials, extraBuild)
    }

    private fun multiModule(stores: String) {
        settings(stores, extra = "include(\":library\", \":app\")")
        write("gradle.properties", basicCredentials())
        listOf("library" to "net.snobo.foundation", "app" to "net.snobo.application").forEach { (name, group) ->
            write(
                "$name/build.gradle.kts",
                """
                plugins {
                    `java-library`
                    id("net.snobo.artifact-stores.publish")
                }

                group = "$group"
                version = "1.0.0"

                artifactStorePublishing {
                    publishTo("oss")
                }

                publishing {
                    publications {
                        create<MavenPublication>("maven") {
                            artifactId = "$name"
                            from(components["java"])
                        }
                    }
                }
                """,
            )
        }
        write("build.gradle.kts", "")
    }

    private fun assertConfigurationCacheReused(output: String) {
        assertTrue(
            output.contains("Configuration cache entry reused") ||
                output.contains("Reusing configuration cache"),
            "expected the configuration cache to be reused:\n$output",
        )
    }

    // ---------------------------------------------------------------- routing and store types

    @Test
    fun `release publishes to the Reposilite releases route`() {
        singleStore("reposilite", "oss", stub.baseUrl)

        val result = runner("publish").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":publish")?.outcome, result.output)
        assertTrue(
            stub.recordedPaths("PUT").contains("/releases/net/snobo/probe/probe/1.0.0/probe-1.0.0.jar"),
            stub.recordedPaths("PUT").toString(),
        )
        assertTrue(stub.recordedPaths("PUT").none { it.startsWith("/snapshots/") })
    }

    @Test
    fun `snapshot publishes to the Reposilite snapshots route`() {
        singleStore("reposilite", "oss", stub.baseUrl, version = "\"1.0.0-SNAPSHOT\"")

        runner("publish").build()

        val puts = stub.recordedPaths("PUT")
        assertTrue(
            puts.any {
                it.startsWith("/snapshots/net/snobo/probe/probe/1.0.0-SNAPSHOT/") && it.endsWith(".jar")
            },
            puts.toString(),
        )
        assertTrue(puts.none { it.startsWith("/releases/") }, puts.toString())
    }

    @Test
    fun `nexus uses the preset release and snapshot routes`() {
        singleStore("nexus", "corp", stub.baseUrl)
        runner("publish").build()
        assertTrue(
            stub.recordedPaths("PUT").any {
                it == "/repository/maven-releases/net/snobo/probe/probe/1.0.0/probe-1.0.0.jar"
            },
            stub.recordedPaths("PUT").toString(),
        )

        projectDir.deleteRecursively()
        projectDir.mkdirs()
        stub.stop()
        stub = ArtifactStoreStub().start()
        singleStore("nexus", "corp", stub.baseUrl, version = "\"1.0.0-SNAPSHOT\"")
        runner("publish").build()
        assertTrue(
            stub.recordedPaths("PUT").any {
                it.startsWith("/repository/maven-snapshots/net/snobo/probe/probe/1.0.0-SNAPSHOT/")
            },
            stub.recordedPaths("PUT").toString(),
        )
    }

    @Test
    fun `artifactory uses the preset routes`() {
        singleStore("artifactory", "mirror", stub.baseUrl)

        runner("publish").build()

        assertTrue(
            stub.recordedPaths("PUT").any {
                it == "/artifactory/libs-release/net/snobo/probe/probe/1.0.0/probe-1.0.0.jar"
            },
            stub.recordedPaths("PUT").toString(),
        )
    }

    @Test
    fun `generic uses one flat URL for releases and snapshots`() {
        singleStore(
            "generic",
            "central",
            "${stub.baseUrl}/generic",
            storeExtra = "auth.set(net.snobo.artifactstores.support.AuthType.BASIC)",
        )
        runner("publish").build()
        assertTrue(
            stub.recordedPaths("PUT").any {
                it == "/generic/net/snobo/probe/probe/1.0.0/probe-1.0.0.jar"
            },
            stub.recordedPaths("PUT").toString(),
        )

        projectDir.deleteRecursively()
        projectDir.mkdirs()
        stub.stop()
        stub = ArtifactStoreStub().start()
        singleStore(
            "generic",
            "central",
            "${stub.baseUrl}/generic",
            storeExtra = "auth.set(net.snobo.artifactstores.support.AuthType.BASIC)",
            version = "\"1.0.0-SNAPSHOT\"",
        )
        runner("publish").build()
        assertTrue(
            stub.recordedPaths("PUT").any {
                it.startsWith("/generic/net/snobo/probe/probe/1.0.0-SNAPSHOT/") && it.endsWith(".jar")
            },
            stub.recordedPaths("PUT").toString(),
        )
    }

    @Test
    fun `every enabled store receives every publication`() {
        val stores =
            listOf(
                store("reposilite", "oss", stub.baseUrl),
                store("nexus", "corp", stub.baseUrl),
                store("artifactory", "mirror", stub.baseUrl),
                store(
                    "generic",
                    "central",
                    "${stub.baseUrl}/generic",
                    "auth.set(net.snobo.artifactstores.support.AuthType.BASIC)",
                ),
            ).joinToString("\n")
        val targets =
            listOf("oss", "corp", "mirror", "central").joinToString("\n") { "publishTo(\"$it\")" }
        singleModule(
            stores,
            targets,
            credentials =
                basicCredentials("oss") + basicCredentials("corp") +
                    basicCredentials("mirror") + basicCredentials("central"),
        )

        val result = runner("publish").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":publish")?.outcome, result.output)
        val puts = stub.recordedPaths("PUT")
        assertTrue(puts.any { it == "/releases/net/snobo/probe/probe/1.0.0/probe-1.0.0.jar" }, puts.toString())
        assertTrue(
            puts.any { it == "/repository/maven-releases/net/snobo/probe/probe/1.0.0/probe-1.0.0.jar" },
            puts.toString(),
        )
        assertTrue(
            puts.any { it == "/artifactory/libs-release/net/snobo/probe/probe/1.0.0/probe-1.0.0.jar" },
            puts.toString(),
        )
        assertTrue(puts.any { it == "/generic/net/snobo/probe/probe/1.0.0/probe-1.0.0.jar" }, puts.toString())
    }

    @Test
    fun `the settings store repository name drives the publish task names`() {
        singleStore("reposilite", "oss", stub.baseUrl, storeExtra = "repositoryName.set(\"custom\")")

        val result = runner("tasks", "--all").build()

        assertTrue(result.output.contains("publishAllPublicationsToCustomRepository"), result.output)
        assertTrue(result.output.contains("checkArtifactStoreAccess"), result.output)
        assertTrue(result.output.contains("checkArtifactStorePublishTarget"), result.output)
    }

    @Test
    fun `an explicit target repository name overrides the settings store name`() {
        singleStore(
            "reposilite",
            "oss",
            stub.baseUrl,
            storeExtra = "repositoryName.set(\"storerepo\")",
            targetBlock = "repositoryName = \"Custom\"",
        )

        val result = runner("tasks", "--all").build()

        assertTrue(result.output.contains("publishAllPublicationsToCustomRepository"), result.output)
        assertFalse(result.output.contains("publishAllPublicationsToStorerepoRepository"), result.output)
    }

    @Test
    fun `duplicate target repository names fail during configuration`() {
        val stores =
            listOf(
                store("nexus", "a", stub.baseUrl),
                store("nexus", "b", stub.baseUrl),
            ).joinToString("\n")
        val targets =
            """
            publishTo("a") { repositoryName = "Same" }
            publishTo("b") { repositoryName = "Same" }
            """.trimIndent()
        singleModule(stores, targets, credentials = basicCredentials("a") + basicCredentials("b"))

        val failure = runner("help").buildAndFail()

        assertTrue(failure.output.contains("same publishing repository name"), failure.output)
        assertTrue(failure.output.contains("Same"), failure.output)
    }

    // ---------------------------------------------------------------- guard and credentials

    @Test
    fun `an existing release fails before any file is uploaded`() {
        stub.stop()
        stub =
            ArtifactStoreStub(
                publishedPoms = setOf("/releases/net/snobo/probe/probe/1.0.0/probe-1.0.0.pom"),
            ).start()
        singleStore("reposilite", "oss", stub.baseUrl)

        val failure = runner("publish").buildAndFail()

        assertTrue(failure.output.contains("already exists"), failure.output)
        assertTrue(failure.output.contains("probe:probe:1.0.0"), failure.output)
        assertTrue(stub.recordedPaths("PUT").isEmpty(), stub.recordedPaths("PUT").toString())
    }

    @Test
    fun `an existing snapshot warns and is replaced`() {
        stub.stop()
        stub =
            ArtifactStoreStub(
                publishedPoms = setOf("/snapshots/net/snobo/probe/probe/1.0.0-SNAPSHOT/probe-1.0.0-SNAPSHOT.pom"),
            ).start()
        singleStore("reposilite", "oss", stub.baseUrl, version = "\"1.0.0-SNAPSHOT\"")

        val result = runner("publish").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":publish")?.outcome, result.output)
        assertTrue(result.output.contains("already exists"), result.output)
        assertTrue(result.output.contains("older builds"), result.output)
    }

    @Test
    fun `the guard checks the second store too`() {
        stub.stop()
        stub =
            ArtifactStoreStub(
                publishedPoms = setOf("/repository/maven-releases/net/snobo/probe/probe/1.0.0/probe-1.0.0.pom"),
            ).start()
        val stores =
            listOf(
                store("reposilite", "oss", stub.baseUrl),
                store("nexus", "corp", stub.baseUrl),
            ).joinToString("\n")
        val targets = "publishTo(\"oss\")\npublishTo(\"corp\")"
        singleModule(stores, targets, credentials = basicCredentials("oss") + basicCredentials("corp"))

        val failure = runner("publish").buildAndFail()

        assertTrue(failure.output.contains("Store 'corp'"), failure.output)
        assertTrue(failure.output.contains("already exists"), failure.output)
        assertTrue(stub.recordedPaths("PUT").isEmpty(), stub.recordedPaths("PUT").toString())
    }

    @Test
    fun `the guard does not run for a user repository`() {
        singleStore(
            "reposilite",
            "oss",
            stub.baseUrl,
            credentials = "",
            extraBuild =
                """
                publishing {
                    repositories {
                        maven {
                            name = "Local"
                            url = uri(layout.buildDirectory.dir("local-repo"))
                        }
                    }
                }
                """.trimIndent(),
        )

        val result = runner("publishAllPublicationsToLocalRepository").build()

        assertEquals(
            TaskOutcome.SUCCESS,
            result.task(":publishAllPublicationsToLocalRepository")?.outcome,
            result.output,
        )
        assertTrue(
            File(projectDir, "build/local-repo/net/snobo/probe/probe/1.0.0/probe-1.0.0.jar").isFile,
            "the user repository must receive the artifact without credentials",
        )
    }

    @Test
    fun `missing credentials fail before upload with a clear message`() {
        singleStore("reposilite", "oss", stub.baseUrl, credentials = "")

        val failure = runner("publish").buildAndFail()

        assertTrue(failure.output.contains("has no credentials"), failure.output)
        assertTrue(failure.output.contains("artifactStore.oss.username"), failure.output)
        assertTrue(failure.output.contains("publishUsername"), failure.output)
        assertTrue(stub.recordedPaths("PUT").isEmpty(), stub.recordedPaths("PUT").toString())
    }

    @Test
    fun `publish dry run works without credentials`() {
        singleStore("reposilite", "oss", stub.baseUrl, credentials = "")

        val result = runner("publish", "--dry-run").build()

        assertTrue(result.output.contains(":checkArtifactStorePublishTarget SKIPPED"), result.output)
        assertTrue(result.output.contains(":publish SKIPPED"), result.output)
        assertTrue(stub.recordedPaths("PUT").isEmpty(), stub.recordedPaths("PUT").toString())
    }

    @Test
    fun `write token overrides replace the store credentials for uploads`() {
        stub.stop()
        stub = ArtifactStoreStub(tokenName = "write-user", tokenSecret = "write-secret").start()
        singleStore(
            "reposilite",
            "oss",
            stub.baseUrl,
            credentials =
                """
                artifactStore.oss.username=read-user
                artifactStore.oss.password=read-secret
                artifactStore.oss.publishUsername=write-user
                artifactStore.oss.publishPassword=write-secret
                """.trimIndent(),
        )

        runner("publish").build()

        val expected =
            "Basic " + Base64.getEncoder().encodeToString("write-user:write-secret".toByteArray())
        assertTrue(
            stub.requests.filter { it.method == "PUT" }.all { it.authorization == expected },
            stub.requests.filter { it.method == "PUT" }.toString(),
        )
    }

    @Test
    fun `target credentials override the settings store credentials`() {
        stub.stop()
        stub = ArtifactStoreStub(tokenName = "write-user", tokenSecret = "write-secret").start()
        singleStore(
            "reposilite",
            "oss",
            stub.baseUrl,
            credentials = basicCredentials(name = "read-user", secret = "read-secret"),
            targetBlock =
                """
                username = "write-user"
                password = "write-secret"
                """.trimIndent(),
        )

        runner("publish").build()

        val expected =
            "Basic " + Base64.getEncoder().encodeToString("write-user:write-secret".toByteArray())
        assertTrue(
            stub.requests.filter { it.method == "PUT" }.all { it.authorization == expected },
            stub.requests.filter { it.method == "PUT" }.toString(),
        )
    }

    @Test
    fun `header authentication is used when the store declares it`() {
        stub.stop()
        stub = ArtifactStoreStub(headerName = "X-Api-Key", headerValue = "write-header").start()
        singleStore(
            "generic",
            "central",
            "${stub.baseUrl}/generic",
            storeExtra =
                """
                auth.set(net.snobo.artifactstores.support.AuthType.HEADER)
                headerName.set("X-Api-Key")
                headerValue.set("write-header")
                """.trimIndent(),
            credentials = "",
        )

        runner("publish").build()

        assertTrue(stub.recordedPaths("PUT").isNotEmpty(), stub.recordedPaths("PUT").toString())
        assertTrue(
            stub.requests.filter { it.method == "PUT" }.all { it.customAuth == "write-header" },
            stub.requests.filter { it.method == "PUT" }.toString(),
        )
    }

    // ---------------------------------------------------------------- store lookup and catalog errors

    @Test
    fun `a missing settings store fails clearly and lists the available stores`() {
        singleModule(store("reposilite", "oss", stub.baseUrl), "publishTo(\"missing\")")

        val failure = runner("help").buildAndFail()

        assertTrue(failure.output.contains("Artifact store 'missing' is not available"), failure.output)
        assertTrue(failure.output.contains("Available stores: oss"), failure.output)
    }

    @Test
    fun `a disabled settings store fails clearly and lists the available stores`() {
        val stores =
            listOf(
                store("reposilite", "off", stub.baseUrl, "enabled = false"),
                store("generic", "central", "${stub.baseUrl}/releases"),
            ).joinToString("\n")
        singleModule(stores, "publishTo(\"off\")")

        val failure = runner("help").buildAndFail()

        assertTrue(failure.output.contains("Artifact store 'off' is not available"), failure.output)
        assertTrue(failure.output.contains("Available stores: central"), failure.output)
    }

    @Test
    fun `a publish target without the settings plugin fails clearly`() {
        write("settings.gradle.kts", "rootProject.name = \"publish-probe\"")
        write(
            "build.gradle.kts",
            """
            plugins {
                `java-library`
                id("net.snobo.artifact-stores.publish")
            }

            artifactStorePublishing {
                publishTo("oss")
            }
            """,
        )

        val failure = runner("help").buildAndFail()

        assertTrue(failure.output.contains("No artifact store catalog is available"), failure.output)
        assertTrue(failure.output.contains("net.snobo.artifact-stores"), failure.output)
    }

    @Test
    fun `a disabled publish target is skipped`() {
        singleStore("reposilite", "oss", stub.baseUrl, targetBlock = "enabled = false")

        val result = runner("tasks", "--all").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":tasks")?.outcome, result.output)
        assertFalse(result.output.contains("publishAllPublicationsToOssRepository"), result.output)
    }

    // ---------------------------------------------------------------- URL and credential precedence

    @Test
    fun `the settings store DSL URL wins over a Gradle property`() {
        singleStore("reposilite", "oss", stub.baseUrl)

        runner("publish", "-PartifactStore.oss.url=http://127.0.0.1:1").build()

        assertTrue(stub.recordedPaths("PUT").any { it.startsWith("/releases/") })
    }

    @Test
    fun `a Gradle property wins over the environment`() {
        singleStore("reposilite", "oss")

        runner(
            "publish",
            "-PartifactStore.oss.url=${stub.baseUrl}",
            environment = mapOf("ARTIFACT_STORE_OSS_URL" to "http://127.0.0.1:1"),
        ).build()

        assertTrue(stub.recordedPaths("PUT").any { it.startsWith("/releases/") })
    }

    @Test
    fun `the environment supplies the store URL`() {
        singleStore("reposilite", "oss")

        runner(
            "publish",
            environment = mapOf("ARTIFACT_STORE_OSS_URL" to stub.baseUrl),
        ).build()

        assertTrue(stub.recordedPaths("PUT").any { it.startsWith("/releases/") })
    }

    // ---------------------------------------------------------------- versions

    @Test
    fun `a Provider version is resolved before route selection`() {
        singleStore(
            "reposilite",
            "oss",
            stub.baseUrl,
            version = "providers.gradleProperty(\"probeVersion\")",
        )

        runner("publish", "-PprobeVersion=1.0.0-SNAPSHOT").build()

        val puts = stub.recordedPaths("PUT")
        assertTrue(
            puts.any { it.startsWith("/snapshots/net/snobo/probe/probe/1.0.0-SNAPSHOT/") },
            puts.toString(),
        )
    }

    @Test
    fun `a Provider version without a value fails clearly`() {
        singleStore(
            "reposilite",
            "oss",
            stub.baseUrl,
            version = "providers.gradleProperty(\"missingVersion\")",
        )

        val failure = runner("publish").buildAndFail()

        assertTrue(failure.output.contains("Provider version without a value"), failure.output)
    }

    // ---------------------------------------------------------------- diagnostics

    @Test
    fun `access check reports the Reposilite token and passes`() {
        singleStore("reposilite", "oss", stub.baseUrl)

        val result = runner("checkArtifactStoreAccess").build()

        assertTrue(result.output.contains("net-snobo-publisher"), result.output)
        assertTrue(result.output.contains("repository      : /releases exists"), result.output)
        assertTrue(result.output.contains("Artifact store access check passed"), result.output)
    }

    @Test
    fun `access check fails when Reposilite rejects the credentials`() {
        singleStore("reposilite", "oss", stub.baseUrl, credentials = basicCredentials(secret = "wrong"))

        val failure = runner("checkArtifactStoreAccess").buildAndFail()

        assertTrue(failure.output.contains("rejected the credentials"), failure.output)
    }

    @Test
    fun `access check warns about a missing write route`() {
        stub.stop()
        stub = ArtifactStoreStub(routes = listOf("/releases/" to "route:read")).start()
        singleStore("reposilite", "oss", stub.baseUrl)

        val result = runner("checkArtifactStoreAccess").build()

        assertTrue(result.output.contains("write route covers"), result.output)
        assertFalse(result.output.contains("access check failed"), result.output)
    }

    @Test
    fun `access check warns about a manager token`() {
        stub.stop()
        stub =
            ArtifactStoreStub(
                manager = true,
                routes = listOf("/net/snobo" to "route:read", "/net/snobo" to "route:write"),
            ).start()
        singleStore("reposilite", "oss", stub.baseUrl)

        val result = runner("checkArtifactStoreAccess").build()

        assertTrue(result.output.contains("MANAGER token"), result.output)
    }

    @Test
    fun `access check works for a generic store`() {
        singleStore("generic", "central", "${stub.baseUrl}/generic", credentials = "")

        val result = runner("checkArtifactStoreAccess").build()

        assertTrue(result.output.contains("reachable"), result.output)
        assertTrue(result.output.contains("Artifact store access check passed"), result.output)
    }

    @Test
    fun `access check fails when a generic store is unreachable`() {
        singleStore("generic", "central", "http://127.0.0.1:1/repo", credentials = "")

        val failure = runner("checkArtifactStoreAccess").buildAndFail()

        assertTrue(failure.output.contains("Cannot") || failure.output.contains("cannot"), failure.output)
    }

    // ---------------------------------------------------------------- configuration cache and Isolated Projects

    @Test
    fun `a non-publish build stores and reuses the configuration cache`() {
        singleStore("reposilite", "oss", stub.baseUrl)

        runner("help", "--configuration-cache").build()
        val second = runner("help", "--configuration-cache").build()

        assertConfigurationCacheReused(second.output)
    }

    @Test
    fun `the publish target check reuses the configuration cache`() {
        singleStore("reposilite", "oss", stub.baseUrl)

        runner("checkArtifactStorePublishTarget", "--configuration-cache").build()
        val second = runner("checkArtifactStorePublishTarget", "--configuration-cache").build()

        assertConfigurationCacheReused(second.output)
    }

    @Test
    fun `the access check reuses the configuration cache`() {
        singleStore("reposilite", "oss", stub.baseUrl)

        runner("checkArtifactStoreAccess", "--configuration-cache").build()
        val second = runner("checkArtifactStoreAccess", "--configuration-cache").build()

        assertConfigurationCacheReused(second.output)
        assertTrue(second.output.contains("Artifact store access check passed"), second.output)
    }

    @Test
    fun `publish with the configuration cache only degrades the publish task`() {
        singleStore("reposilite", "oss", stub.baseUrl)

        val result = runner("publish", "--configuration-cache").build()

        assertTrue(
            result.output.contains("Configuration cache entry discarded because incompatible task was found") ||
                result.output.contains("Configuration cache disabled because incompatible task was found") ||
                result.output.contains("Explicit credentials are unsupported"),
            result.output,
        )
        assertFalse(
            result.output.contains("Configuration cache disabled for task ':checkArtifactStorePublishTarget"),
            result.output,
        )
        assertTrue(stub.recordedPaths("PUT").isNotEmpty(), stub.recordedPaths("PUT").toString())
    }

    @Test
    fun `Isolated Projects publishes every module that applies the plugin`() {
        multiModule(store("reposilite", "oss", stub.baseUrl))
        val isolatedProjects = isolatedProjects()

        val help = runner("help", *isolatedProjects.toTypedArray()).build()
        assertFalse(help.output.contains("cannot access Gradle.beforeProject"), help.output)

        val result = runner("publish", *isolatedProjects.toTypedArray()).build()

        assertFalse(result.output.contains("cannot access Gradle.beforeProject"), result.output)
        val puts = stub.recordedPaths("PUT")
        assertTrue(
            puts.any { it == "/releases/net/snobo/foundation/library/1.0.0/library-1.0.0.jar" },
            puts.toString(),
        )
        assertTrue(
            puts.any { it == "/releases/net/snobo/application/app/1.0.0/app-1.0.0.jar" },
            puts.toString(),
        )
    }

    // ---------------------------------------------------------------- file repositories

    @Test
    fun `a file repository publishes and the guard checks the POM on disk`() {
        val repository = File(projectDir, "build/local-repo").toURI().toString()
        singleStore("generic", "local", repository, credentials = "")

        val result = runner("publish").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":publish")?.outcome, result.output)
        assertTrue(
            File(projectDir, "build/local-repo/net/snobo/probe/probe/1.0.0/probe-1.0.0.jar").isFile,
            "jar is missing",
        )
        assertTrue(
            File(projectDir, "build/local-repo/net/snobo/probe/probe/1.0.0/probe-1.0.0.pom").isFile,
            "pom is missing",
        )
    }
}
