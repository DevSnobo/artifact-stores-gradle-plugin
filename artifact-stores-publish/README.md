# artifact-stores-publish

Gradle plugin `net.snobo.artifact-stores.publish`: it publishes the Maven publications of a module to
[Reposilite](https://reposilite.com), Nexus, Artifactory or a generic Maven store declared once in
`settings.gradle.kts`.

* Plugin id: `net.snobo.artifact-stores.publish`
* Implementation artifact: `net.snobo:artifact-stores-publish`
* Applied per publishing module
* Requires Gradle 8.14.7 or newer and Java 17 or newer
* Licensed under Apache-2.0 (see [LICENSE](../LICENSE) and [NOTICE](../NOTICE))

This content moved from the old `publish-gradle-plugin` repository for 0.8.0. The full documentation
rewrite and compatibility-matrix columns are tracked in `T-W8KEPY`.

## Application model

The plugin is a **project plugin**. Apply it to every module that publishes:

```kotlin
plugins {
    `java-library`
    id("net.snobo.artifact-stores.publish") version "0.8.0"
}
```

* It applies `maven-publish` only to the project it is applied to.
* It never uses `Gradle.beforeProject`, `project.allprojects`, subproject `afterEvaluate` or
  `projectsEvaluated`.
* There is no root application mode and no `configureSubprojects`. Apply the plugin per module, or from a
  convention plugin.

## Stores

Stores are declared once in `settings.gradle.kts` with the settings plugin:

```kotlin
// settings.gradle.kts
plugins {
    id("net.snobo.artifact-stores") version "0.8.0"
}

artifactStores {
    reposilite("oss") {
        url = uri("https://repo.example.com")
        includeGroups.add("com.example")
    }
}
```

The publishing module references a settings store by name:

```kotlin
// build.gradle.kts of each publishing module
plugins {
    `java-library`
    id("net.snobo.artifact-stores.publish") version "0.8.0"
}

artifactStorePublishing {
    publishTo("oss") {
        username = "write-token"
        password = "write-secret"
    }
}
```

The settings plugin registers a read-only `ArtifactStoreCatalog` build service at `settingsEvaluated`. The
catalog holds a plain snapshot of every enabled resolved store, including publish-only stores with
`forDependencies = false` and `forPlugins = false`: name, type, repository name, base URL, releases URL,
snapshots URL, auth mode, credentials, `allowInsecure` and `includeGroups`. The publish plugin reads the
catalog from `gradle.sharedServices` and looks up the requested store in its own project configuration. It
never reads the settings extension or another project, which is what keeps it Isolated Projects safe.

A missing or disabled store fails with a message that names the available stores. There is no inline store
configuration and no second preset table; all four store types (Reposilite, Nexus, Artifactory and generic)
come from the settings catalog.

Every enabled target receives every Maven publication of the project. Per-publication routing between
stores is not part of this version.

### Publish target fields

| Field | Default | Meaning |
| --- | --- | --- |
| `username`, `password` | settings store credentials, then `artifactStore.<name>.publishUsername` / `publishPassword` | Basic auth write-token override. |
| `headerName`, `headerValue` | settings store credentials, then `artifactStore.<name>.publishHeaderName` / `publishHeaderValue` | Header auth write-token override. |
| `repositoryName` | settings store `repositoryName` | Publishing repository name; publish task names follow it. |
| `enabled` | `true` | Disable the target without deleting its declaration. |

The override properties also read the matching environment variables
`ARTIFACT_STORE_<NAME>_PUBLISH_USERNAME`, `ARTIFACT_STORE_<NAME>_PUBLISH_PASSWORD`,
`ARTIFACT_STORE_<NAME>_PUBLISH_HEADER_NAME` and `ARTIFACT_STORE_<NAME>_PUBLISH_HEADER_VALUE`.
Precedence is target DSL value, Gradle property, environment variable, then the settings store credential.

Store URLs, route selection, store type and auth mode are not configured in the publish block. They come
from the settings store through the catalog.

**Deferred to later 0.8.x/0.9 work (`T-CRH9E6`, `T-FMEQ6B`):** per-target `routeByVersion`,
`publishToPrivate`, `privateRepository`, `privateUrl`, `guardRedeploy`, `refreshSnapshots` and an
`includeGroups` override are not part of this version. Version-based routing and the redeploy guard are
always on; `includeGroups` comes from the settings store.

A version that ends in `-SNAPSHOT` selects the snapshots URL and everything else selects the releases URL.
A Provider version is resolved before route selection; a Provider without a value fails with a clear message.
A literal provider description is never published.

## Credentials and URLs

The settings store is the single source for URLs, routes, type, auth mode and default credentials. Its
fields use one vocabulary:

```text
Gradle property:      artifactStore.<name>.<field>
Environment variable: ARTIFACT_STORE_<NAME>_<FIELD>
```

Optional write-token overrides belong to the publish target or use the `publish*` keys:

```properties
# ~/.gradle/gradle.properties
artifactStore.oss.url=https://repo.example.com
artifactStore.oss.username=read-token
artifactStore.oss.password=read-secret
artifactStore.oss.publishUsername=ci-write
artifactStore.oss.publishPassword=write-secret
```

The old `reposiliteUrl`, `reposilitePublisher`, `reposiliteToken`, `reposiliteUsername` and `REPOSILITE_*`
keys are removed; the publish plugin never reads them. There is no compatibility shim.

The catalog snapshot carries the settings store's credentials. The configuration cache stores them; treat the
configuration-cache directory as sensitive and prefer Gradle properties or CI secrets. A separate write
token can be kept out of the catalog by using the publish overrides.

## Tasks

```bash
./gradlew checkArtifactStoreAccess          # reachability and diagnostics
./gradlew checkArtifactStorePublishTarget   # credentials and target coordinates
```

`checkArtifactStorePublishTarget` runs before every publish task that targets an enabled store:

* Missing credentials fail before anything is uploaded and name the exact keys to set.
* For each publication coordinate it probes the POM URL with HEAD (GET as a fallback) at the store's target
  URL. A `file` repository is checked on disk.
* An existing release fails; bump the version or enable redeployment on a Reposilite repository (or use the
  later `guardRedeploy` override).
* An existing snapshot only warns, because a new snapshot build is uploaded.
* Only publications that target an enabled store are guarded. A user-defined repository in the same project
  is not blocked.

`checkArtifactStoreAccess` reports every enabled target store. Reposilite keeps the deep diagnostics:
`GET /api/auth/me` prints the token, its permissions and its routes, and
`GET /api/maven/details/<route>` confirms the repositories exist. Nexus, Artifactory and generic stores get a
generic reachability check of the URLs the project publishes to.

## Configuration cache and Isolated Projects

Non-publish tasks store and reuse the configuration cache. This includes `checkArtifactStoreAccess` and
`checkArtifactStorePublishTarget`, and the settings catalog service serializes with the cache.

A publish with explicit credentials is a Gradle limitation: `PublishToMavenRepository` is not compatible
with the configuration cache when explicit credentials are configured. Gradle disables the cache for the
publish path; the upload still runs. The plugin does not claim `configurationCache = true`. The
configuration cache stores task inputs, including store credentials; treat the configuration-cache
directory as sensitive.

The plugin configures and publishes under `--isolated-projects`. It claims `isolatedProjects = true`. Every
read and write is in the project the plugin is applied to; the settings catalog is read from the shared
build service.

## Packaging

The jar is self-contained: `net.snobo:artifact-store-support` is shaded into it. The published POM has no
dependency on `artifact-store-support`, Gradle module metadata is disabled for `pluginMaven`, and the plain
jar is not published.
The plugin marker `net.snobo.artifact-stores.publish:net.snobo.artifact-stores.publish.gradle.plugin` points
at `net.snobo:artifact-stores-publish`. The retired `publish-gradle-plugin` id and coordinate are not kept.

## Development

```bash
./gradlew check
ARTIFACT_STORE_TEST_GRADLE_VERSION=8.14.7 ./gradlew test
```

The TestKit version is a task input, so changing `ARTIFACT_STORE_TEST_GRADLE_VERSION` reruns the suite. The
functional tests start an in-process HTTP stub for Reposilite, Nexus, Artifactory and generic stores; no
server is required.

The repository's own build does **not** apply the plugin under test. It uses a hand-written publishing block
for its own artifact with the same sibling `reposiliteUrl`, `reposilitePublisher` and `reposiliteToken`
properties as `:artifact-stores` and `:artifact-store-support`. A clean clone configures no remote
repository, so `check` needs no private infrastructure.

### Consumer check

```bash
./gradlew publishToMavenLocal
```

A separate consumer can apply the plugin from `mavenLocal()` and publish to a file repository:

```kotlin
// settings.gradle.kts
pluginManagement {
    repositories {
        mavenLocal()
        gradlePluginPortal()
    }
}

plugins {
    id("net.snobo.artifact-stores") version "local-SNAPSHOT"
}

artifactStores {
    generic("local") {
        url = uri("file:///tmp/consumer-repo")
    }
}

// build.gradle.kts of each publishing module
plugins {
    `java-library`
    id("net.snobo.artifact-stores.publish") version "local-SNAPSHOT"
}

artifactStorePublishing {
    publishTo("local")
}
```

`publish` writes the jar and POM under `/tmp/consumer-repo/<group path>/<artifact>/<version>/`.

### Release

Versions come from release tags: the release workflow passes `-Pversion=X.Y.Z` from `release/X.Y.Z`; every
other build reports `local-SNAPSHOT`. CI runs the publish TestKit suite on Gradle 8.14.7, the wrapper and
Windows, validates `publishPlugins --validate-only` for both plugin ids, and on a release tag publishes and
verifies this plugin's marker and implementation artifact in Reposilite (and the Portal when
`PORTAL_PUBLISH` is `true`). The 0.8.0 release is published by the hand-written blocks; applying the
published plugin to this repository is tracked in `T-3CR9D7`.
