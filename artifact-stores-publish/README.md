# artifact-stores-publish

Gradle plugin `net.snobo.artifact-stores.publish`: it publishes the Maven publications of a module to
[Reposilite](https://reposilite.com), Nexus, Artifactory or a generic Maven store declared once in
`settings.gradle.kts`.

* Plugin id: `net.snobo.artifact-stores.publish`
* Implementation artifact: `net.snobo:artifact-stores-publish`
* Applied per publishing module
* Requires Gradle 8.14.9 or newer and Java 17 or newer
* Licensed under Apache-2.0 (see [LICENSE](../LICENSE) and [NOTICE](../NOTICE))

This module moved from the old `publish-gradle-plugin` repository for 0.8.0. The
[root README](../README.md#publishing-to-a-store) carries the install summary, the
[compatibility matrix](../README.md#compatibility) and the consumer migration table, and
[docs/stability.md](../docs/stability.md) defines its public API and stability policy. This file is the
detailed reference.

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

A missing or disabled store fails with a message that names the available stores. A project that does not
apply the settings plugin fails with a message asking for `net.snobo.artifact-stores` in
`settings.gradle.kts`. There is no inline store configuration and no second preset table; all four store
types (Reposilite, Nexus, Artifactory and generic) come from the settings catalog.

Every enabled target receives every Maven publication of the project. Per-publication routing between
stores is not part of this version.

### Publish target fields

| Field | Default | Meaning |
| --- | --- | --- |
| `username`, `password` | settings store credentials, then `artifactStore.<name>.publishUsername` / `publishPassword` | Basic auth write-token override. |
| `headerName`, `headerValue` | settings store credentials, then `artifactStore.<name>.publishHeaderName` / `publishHeaderValue` | Header auth write-token override. |
| `repositoryName` | settings store `repositoryName` | Publishing repository name; publish task names follow it, for example `publishAllPublicationsToOssRepository`. |
| `enabled` | `true` | Disable the target without deleting its declaration. A disabled target registers no publishing repository and no publish task. |

A blank or duplicate target name fails configuration. Enabled targets must have distinct `repositoryName`
values; a duplicate fails configuration and names the conflicting targets. If every target is disabled the
project has no active store targets.

The store's `auth` mode (`BASIC`, `HEADER` or `NONE`) decides how credentials are sent; the target
overrides only replace values for that mode.

The override properties also read the matching environment variables
`ARTIFACT_STORE_<NAME>_PUBLISH_USERNAME`, `ARTIFACT_STORE_<NAME>_PUBLISH_PASSWORD`,
`ARTIFACT_STORE_<NAME>_PUBLISH_HEADER_NAME` and `ARTIFACT_STORE_<NAME>_PUBLISH_HEADER_VALUE`.
Environment names normalize the store name and field: upper-case, with every character outside `A-Z` and
`0-9` replaced by `_`. For each credential field, precedence from highest to lowest is:

1. The target DSL value (`username`, `password`, `headerName`, `headerValue`).
2. The Gradle property `artifactStore.<name>.publishUsername` (or `publishPassword`, `publishHeaderName`,
   `publishHeaderValue`).
3. The matching environment variable `ARTIFACT_STORE_<NAME>_PUBLISH_USERNAME` (and the matching suffix).
4. The settings store credential, itself resolved from the store DSL, `artifactStore.<name>.username` /
   `.password` (or `.headerName` / `.headerValue`), or the matching environment variable.

Store URLs, route selection, store type, `repositoryName` default, `allowInsecure` and `includeGroups` are not
configured in the publish block. They come from the settings store through the catalog.

**Not available in 0.8.0 (deferred to `T-CRH9E6`, `T-FMEQ6B`):** per-target `routeByVersion`,
`publishToPrivate`, `privateRepository`, `privateUrl`, `guardRedeploy`, `refreshSnapshots` and an
`includeGroups` override are not part of this version. Version-based routing and the redeploy guard are
always on; `includeGroups` comes from the settings store. Per-publication routing between stores and
vendor-specific deep guards for Nexus and Artifactory beyond the generic POM check are also deferred to
`T-CRH9E6`.

Version-based routing is always on in 0.8.0. A project version that ends in `-SNAPSHOT` selects the
snapshots URL and every other version selects the releases URL. A Provider version is resolved before route
selection; a Provider without a value fails with a clear message. A literal provider description is never
published. An unset project version (`unspecified`) logs a warning and targets the releases URL. When the
store's releases and snapshots URLs are identical, as for a generic store with one URL, both version kinds use
that URL.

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

`checkArtifactStorePublishTarget` runs automatically before every publish task that targets a repository
created by this plugin:

* Missing credentials fail before anything is uploaded and name the exact property and environment keys to
  set.
* For each publication coordinate it probes the POM URL with HEAD (GET as a fallback) at the store's target
  URL. A `file` repository is checked on disk.
* An existing release fails before upload. Bump the version, or enable `Redeployment` for the repository in
  the Reposilite dashboard. An existing snapshot only warns, because a new snapshot build is uploaded.
* If the probe cannot be completed (401/403, network error or unknown status), the check warns instead of
  failing and asks for read access.
* `publish --dry-run` works without credentials because the guard task is skipped.
* Only publications that target an enabled store are guarded. A user-defined repository in the same project
  is not blocked.

`guardRedeploy` is not available in 0.8.0; the guard is always on. The 0.8.0 failure message still suggests
`guardRedeploy = false`, which is deferred to `T-CRH9E6`; do not set that option in 0.8.0.

`checkArtifactStoreAccess` reports every enabled target store and requires at least one enabled target.
Reposilite keeps the deep diagnostics: `GET /api/auth/me` prints the token name, its permissions and its
routes, and `GET /api/maven/details/<route>` confirms the repositories exist. Nexus, Artifactory and generic
stores get a generic reachability check of the URLs the project publishes to; a missing `file` repository
directory is reported as created on first publish. The check fails when a store is unreachable, rejects
credentials, is missing a Reposilite repository, or uses plain HTTP with `allowInsecure = false`. Warnings
cover missing credentials, missing write routes, a MANAGER token, repositories that need read access for the
check, and checks that could not be completed. Secrets (passwords and header values) are never printed.

## Configuration cache

Non-publish tasks store and reuse the configuration cache. This includes `help`, `checkArtifactStoreAccess`
and `checkArtifactStorePublishTarget`, and the settings `ArtifactStoreCatalog` build service serializes with
the cache. The catalog snapshot carries the settings store's resolved credentials, and the configuration
cache stores task inputs including resolved credentials. Treat the configuration-cache directory as
sensitive and prefer Gradle properties or CI secrets. A separate write token supplied through the publish
overrides stays out of the catalog snapshot, but the configuration-cache directory remains sensitive either
way.

A publish with explicit credentials is a Gradle limitation: `PublishToMavenRepository` is not compatible
with the configuration cache when explicit credentials are configured. Gradle reports `Explicit credentials
are unsupported with the Configuration Cache` and disables or discards the cache entry for the publish task;
the upload still runs. This is not a plugin error. The plugin does not claim `configurationCache = true` in
its plugin metadata. Expect non-publish builds to store and reuse the cache, a `publish` run to degrade on
the publish task and still upload, and release uploads not to be configuration-cache reusable on this Gradle
line.

## Isolated Projects

Supported application mode: apply `net.snobo.artifact-stores.publish` to each publishing module, directly or
from a convention plugin. In that mode the plugin configures and publishes under `--isolated-projects` and
claims `isolatedProjects = true` (and no other compatibility flag). Every read and write is in the project
the plugin is applied to; the settings catalog is read from the shared build service, not from the settings
extension or another project. The TestKit suite covers a multi-module consumer that applies the plugin per
module and publishes.

Limits:

* Per-module application only. There is no root application mode and no `configureSubprojects`, and the
  plugin never uses `Gradle.beforeProject`, `allprojects`, subproject `afterEvaluate` or `projectsEvaluated`.
* The settings plugin `net.snobo.artifact-stores` must be applied in `settings.gradle.kts` to register the
  catalog.
* Per-publication routing between stores is not part of 0.8.0.

## Migration from `net.snobo.publish`

The old `publish-gradle-plugin` repository is archived and will be deleted; it receives no new releases.
The old id `net.snobo.publish` and coordinate `net.snobo:publish-gradle-plugin` are replaced by
`net.snobo.artifact-stores.publish` and `net.snobo:artifact-stores-publish`; there is no compatibility shim.
Stores move from the inline `artifactStorePublishing` block to the settings `artifactStores` block, and the
old `reposilite*` keys are removed. See the migration table in the
[root README](../README.md#migration-from-netsnobopublish).

## Packaging

The jar is self-contained: `net.snobo:artifact-store-support` is shaded into it. The published POM has no
dependency on `artifact-store-support`, Gradle module metadata is disabled for `pluginMaven`, and the plain
jar is not published.
The plugin marker `net.snobo.artifact-stores.publish:net.snobo.artifact-stores.publish.gradle.plugin` points
at `net.snobo:artifact-stores-publish`. The retired `publish-gradle-plugin` id and coordinate are not kept.

## Development

```bash
./gradlew check
ARTIFACT_STORE_TEST_GRADLE_VERSION=8.14.9 ./gradlew test
```

The TestKit version is a task input, so changing `ARTIFACT_STORE_TEST_GRADLE_VERSION` reruns the suite. The
functional tests start an in-process HTTP stub for Reposilite, Nexus, Artifactory and generic stores; no
server is required.

The repository's own build does **not** apply the local plugin source under test. It applies the last
published `net.snobo.artifact-stores.publish` to its three publishing subprojects and publishes through
the settings store `private` (`publishTo("private")`). The store is enabled only when
`artifactStore.private.url` or `ARTIFACT_STORE_PRIVATE_URL` is set, so a clean clone configures no
remote repository and `check` needs no private infrastructure. The release workflow supplies
`ARTIFACT_STORE_PRIVATE_URL`, `ARTIFACT_STORE_PRIVATE_USERNAME` and `ARTIFACT_STORE_PRIVATE_PASSWORD`.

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
other build reports `local-SNAPSHOT`. CI runs the publish TestKit suite on Gradle 8.14.9, the wrapper and
Windows, validates `publishPlugins --validate-only` for both plugin ids, and on a release tag publishes and
verifies this plugin's marker and implementation artifact in Reposilite (and the Portal when
`PORTAL_PUBLISH` is `true`). The build itself applies the last published publish plugin; the first
0.8.0 release was produced by the hand-written blocks.
