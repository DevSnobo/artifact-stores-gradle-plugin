# Artifact stores Gradle plugin

![Isolated Projects compatible](https://img.shields.io/badge/Isolated%20Projects-compatible-brightgreen)

A Gradle settings plugin that registers Maven artifact stores as dependency and plugin repositories.
One block in `settings.gradle.kts` configures Reposilite, Nexus, Artifactory or any generic Maven repository,
including its URLs, credentials and repository routes.

The repository also contains the companion project plugin `net.snobo.artifact-stores.publish`
(`net.snobo:artifact-stores-publish`). It publishes a module's Maven publications to the stores declared in
`settings.gradle.kts`; see [Publishing to a store](#publishing-to-a-store).

* Settings plugin id: `net.snobo.artifact-stores` (implementation artifact
  `net.snobo:artifact-stores-gradle-plugin`), applied in `settings.gradle.kts`
* Publishing plugin id: `net.snobo.artifact-stores.publish` (implementation artifact
  `net.snobo:artifact-stores-publish`), applied per publishing module
* Requires Gradle 8.14.9 or newer and Java 17 or newer
* Settings plugin: compatible with the configuration cache and Isolated Projects
* Publishing plugin: compatible with Isolated Projects; non-publish tasks use the configuration cache
* Licensed under Apache-2.0 (see [LICENSE](LICENSE) and [NOTICE](NOTICE))

## What it does

The plugin reads its configuration while Gradle evaluates settings. It then adds Maven repositories to
`dependencyResolutionManagement.repositories` (for dependencies) and `pluginManagement.repositories` (for
Gradle plugins), before any project is configured. Both kinds of resolution can therefore use the same store.

When a store has separate releases and snapshots URLs, the releases repository is marked with
`mavenContent { releasesOnly() }` and the snapshots repository with `snapshotsOnly()`. Gradle then does
not query the wrong route for a version, and a snapshot request never hits the releases repository.

Each store is created by a preset function: `reposilite`, `nexus`, `artifactory` or `generic`. The preset
applies the default routes and authentication mode of that product. Every store needs an explicit base URL or
full repository URLs; no preset has a default URL. A configuration block overrides anything that differs.

## Compatibility

The current wrapper is Gradle 9.9.4. CI runs the full `check` of all three subprojects on Linux/JDK 21
(wrapper) and Windows/JDK 21 (wrapper), and the TestKit suites on Gradle 8.14.9/JDK 17 on Linux. The publish
TestKit suite, the configuration-cache fixtures and the Isolated Projects fixtures run in the same jobs.

| Plugin | Version | Gradle | JDK | OS | Configuration cache | Isolated Projects |
|---|---|---|---|---|---|---|
| `net.snobo.artifact-stores` | 0.7.x, 0.8.0 | 8.14.9 (minimum) | 17 | Linux | yes | yes |
| `net.snobo.artifact-stores` | 0.7.x, 0.8.0 | current wrapper (9.9.4) | 21 | Linux | yes | yes |
| `net.snobo.artifact-stores` | 0.7.x, 0.8.0 | current wrapper (9.9.4) | 21 | Windows | yes | yes |
| `net.snobo.artifact-stores.publish` | 0.8.0 | 8.14.9 (minimum) | 17 | Linux | no for the publish path; non-publish tasks reuse the cache | yes |
| `net.snobo.artifact-stores.publish` | 0.8.0 | current wrapper (9.9.4) | 21 | Linux | no for the publish path; non-publish tasks reuse the cache | yes |
| `net.snobo.artifact-stores.publish` | 0.8.0 | current wrapper (9.9.4) | 21 | Windows | no for the publish path; non-publish tasks reuse the cache | yes |

macOS, Gradle 8.14.9 on JDK 21, and the current wrapper on JDK 17 are not tested. The plugins target
Java 17; the build itself requires JDK 21. The current line follows the wrapper; the minimum line is
the supported floor. Publishing with the configuration cache is a Gradle limitation; see
[Configuration cache](#configuration-cache).

### API stability

The settings plugin's public API is the plugin id, the `artifactStores` extension, the `ArtifactStore`
properties and the `AuthType` and `ArtifactStoreType` enum constants. The publish plugin's public API from
0.8.0 is the plugin id, the `artifactStorePublishing` extension with `publishTo`, the
`ArtifactStorePublishTarget` properties and the task names `checkArtifactStoreAccess` and
`checkArtifactStorePublishTarget`. CI checks both plugins against committed binary API dumps. Both are
pre-1.0: minor releases may break the public API, patch releases do not, and every break is named in the
release notes. Deprecated API is marked with `@Deprecated` and, where practical, kept for at least one minor
release. No `@Incubating` markers are used. The `artifact-store-support` types are internal and may change
without notice. See [docs/stability.md](docs/stability.md) for the full policy.

## Install

```kotlin
// settings.gradle.kts
plugins { id("net.snobo.artifact-stores") version "..." }
```

Replace `"..."` with a published version. The plugin is a settings plugin, so the `plugins` block and the
configuration belong in `settings.gradle.kts`.

## Quick starts

### Reposilite

```kotlin
// settings.gradle.kts
plugins { id("net.snobo.artifact-stores") version "..." }

artifactStores {
    reposilite("oss") {
        url = uri("https://repo.example.com")
        includeGroups.add("com.example")
        includeGroups.add("com.example.plugins")
    }
}
```

The Reposilite preset has no default URL. Set `url` to the base URL of the instance; the preset then registers
`<url>/releases` and `<url>/snapshots`. For a local instance, use `url = uri("http://127.0.0.1:8080")`: plain
HTTP to `127.0.0.1` is allowed by default (see [Security notes](#security-notes)).

Reposilite uses basic authentication with an access token name and secret. The preset routes are `releases`
and `snapshots`. Set `releasesRepository` and `snapshotsRepository` to use other route segments; the plugin
appends them to `url` when it builds the repository URLs.

### Nexus

```kotlin
artifactStores {
    nexus("corp") {
        url = uri("https://nexus.example.com")
        includeGroups.add("com.example")
    }
}
```

A Nexus base URL is optional. When you set `url`, the preset appends `repository/maven-releases` and
`repository/maven-snapshots`, so the example uses
`https://nexus.example.com/repository/maven-releases` and
`https://nexus.example.com/repository/maven-snapshots`. With full `releasesUrl` and `snapshotsUrl` values and
no `url`, the plugin registers those URLs as they are. Nexus uses basic authentication.

### Artifactory

```kotlin
artifactStores {
    artifactory("mirror") {
        url = uri("https://artifactory.example.com")
        includeGroups.add("com.example")
    }
}
```

An Artifactory base URL is optional. When you set `url`, the preset appends `artifactory/libs-release` and
`artifactory/libs-snapshot`. With full `releasesUrl` and `snapshotsUrl` values and no `url`, the plugin
registers those URLs as they are. Artifactory uses basic authentication. If your repository keys differ,
override `releasesRepository` and `snapshotsRepository`; the plugin appends the overridden route to `url`.

### Generic

A generic store has no route defaults. Give it the full URL of the repository:

```kotlin
artifactStores {
    generic("central") {
        releasesUrl = uri("https://repo1.maven.org/maven2")
        includeGroups.add("com.example")
    }
}
```

A generic store defaults to no authentication and registers a single repository, because `snapshotsUrl`
falls back to `releasesUrl`. It also works with only `url`, which the plugin then registers as the single
repository. Set `snapshotsUrl` to register a second repository for snapshots. Header
authentication is available when the server expects an HTTP header instead of basic credentials:

```kotlin
import net.snobo.artifactstores.AuthType

artifactStores {
    generic("mirror") {
        releasesUrl = uri("https://mirror.example.com/maven2")
        auth.set(AuthType.HEADER)
        // headerName and headerValue come from artifactStore.mirror.headerName and
        // artifactStore.mirror.headerValue, or the matching environment variables.
    }
}
```

### Exclusive stores

Set `exclusive = true` to register the store through Gradle's `exclusiveContent`. Its `includeGroups`
are then served only by this store, so a missing internal artifact fails instead of resolving from
Maven Central or another repository. At least one `includeGroups` entry is required.

```kotlin
artifactStores {
    generic("internal") {
        releasesUrl = uri("https://repo.example.com/releases")
        includeGroups.add("com.example.internal")
        exclusive = true
    }
    generic("central") {
        releasesUrl = uri("https://repo1.maven.org/maven2")
    }
}
```

Without `exclusive`, a missing `com.example.internal` artifact can fall through to `central`, which is
the dependency-confusion risk this mode closes.

### Disabling stores

Set `enabled = false` to keep a store entry in the configuration without registering, validating or listing it
in the publishing catalog. This is useful when a store only exists in some environments.

### Diagnostics

Run Gradle with `--info` to print each enabled store's effective releases and snapshots URLs, auth
mode, group filter, repository name, and registration flags. Credentials are never printed.

## Multi-store example

Stores are tried in declaration order. Use `includeGroups` to keep each store responsible for its own groups.

```kotlin
import org.gradle.api.initialization.resolve.RepositoriesMode

// settings.gradle.kts
plugins { id("net.snobo.artifact-stores") version "..." }

artifactStores {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    refreshChangingModules.set(true)

    reposilite("internal") {
        url = uri("https://repo.example.com")
        includeGroups.add("com.example")
    }
    nexus("partner") {
        url = uri("https://nexus.partner.example.com")
        includeGroups.add("com.partner")
    }
    generic("central") {
        releasesUrl = uri("https://repo1.maven.org/maven2")
        includeGroups.add("org.apache")
    }
}
```

`repositoriesMode` overrides `dependencyResolutionManagement.repositoriesMode`. When projects declare their
own repositories and the mode is `PREFER_PROJECT`, Gradle ignores the settings repositories; the plugin logs one
warning per such project, naming the project path. `FAIL_ON_PROJECT_REPOS` turns that situation into a build
failure.

`refreshChangingModules = true` stops Gradle from honoring the changing-module cache: every configuration of
every project gets `cacheChangingModulesFor(0, "seconds")`, applied per project through
`gradle.lifecycle.beforeProject`. Gradle has no per-repository cache policy, so the switch is build-wide and
also affects dependencies that do not come from an artifact store.

## `ArtifactStore` reference

Every preset function returns an `ArtifactStore` and accepts a configuration block. All properties are Gradle
`Property`/`ListProperty` values, so use `set(...)`, `add(...)` or Kotlin DSL assignment as usual.

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `type` | `ArtifactStoreType` | set by the preset | Store kind: `REPOSILITE`, `NEXUS`, `ARTIFACTORY` or `GENERIC`. Normally not set by hand. |
| `url` | `URI` | unset | Base URL of the store, without a route segment. Required unless full repository URLs are set. No preset provides a default. |
| `releasesUrl` | `URI` | unset | Full URL of the releases repository. Overrides `url` plus `releasesRepository`. |
| `snapshotsUrl` | `URI` | unset; generic falls back to `releasesUrl` | Full URL of the snapshots repository. Overrides `url` plus `snapshotsRepository`. |
| `releasesRepository` | `String` | preset route | Route segment appended to `url` for releases. Also settable as `artifactStore.<name>.releasesRepository` or `ARTIFACT_STORE_<NAME>_RELEASES_REPOSITORY`. |
| `snapshotsRepository` | `String` | preset route | Route segment appended to `url` for snapshots. Also settable as `artifactStore.<name>.snapshotsRepository` or `ARTIFACT_STORE_<NAME>_SNAPSHOTS_REPOSITORY`. |
| `repositoryName` | `String` | the instance name | Prefix of the created Gradle repositories. |
| `username` | `String` | `artifactStore.<name>.username` or `ARTIFACT_STORE_<NAME>_USERNAME` | User name for basic authentication. |
| `password` | `String` | `artifactStore.<name>.password` or `ARTIFACT_STORE_<NAME>_PASSWORD` | Password or token secret for basic authentication. Never logged. |
| `auth` | `AuthType` | preset authentication mode | `BASIC`, `HEADER` or `NONE`. |
| `headerName` | `String` | `artifactStore.<name>.headerName` or `ARTIFACT_STORE_<NAME>_HEADER_NAME` | HTTP header name for header authentication. |
| `headerValue` | `String` | `artifactStore.<name>.headerValue` or `ARTIFACT_STORE_<NAME>_HEADER_VALUE` | HTTP header value for header authentication. Never logged. |
| `includeGroups` | `List<String>` | empty (no content filter) | Groups served by the store. Each entry also includes its subgroups. When the list is empty, the repository accepts any group. |
| `allowInsecure` | `Boolean` | `false` | Opt in to plain HTTP. When `false`, a resolved plain HTTP URL fails the build unless its host is `127.0.0.1`. When `true`, the repository allows insecure protocols and non-loopback plain HTTP URLs log a warning. |
| `forDependencies` | `Boolean` | `true` | Register the store in `dependencyResolutionManagement.repositories`. |
| `forPlugins` | `Boolean` | `true` | Register the store in `pluginManagement.repositories`. |

The preset functions also accept a name without a configuration block, for example when the URL comes from a
Gradle property or environment variable. A store with both `forDependencies` and `forPlugins` set to `false` is
publish-only: it registers no resolution repository, is still validated, and is listed in the publishing
catalog.

### Publishing catalog

The plugin registers a read-only `ArtifactStoreCatalog` build service at `settingsEvaluated`. The catalog holds
one serializable `ArtifactStoreDescriptor` for every enabled resolved store, including publish-only stores,
with its name, type, repository name, base and route URLs, auth mode, credentials, `allowInsecure` and
`includeGroups`. Project plugins such as `net.snobo.artifact-stores.publish` read the catalog from
`gradle.sharedServices` and look up stores by name without reading settings extensions or other projects.
Disabled stores are absent from the catalog.

The catalog snapshot carries store credentials, and the configuration cache stores it. Treat the
configuration-cache directory as sensitive and prefer Gradle properties or CI secrets. A separate write token
can be kept out of the catalog with the publish plugin's credential overrides.

### Created repository names

A store whose releases and snapshots URLs differ creates two Gradle repositories:
`<repositoryName>-Releases` and `<repositoryName>-Snapshots`. A store whose two URLs are identical creates one
repository named `<repositoryName>`. `repositoryName` defaults to the instance name. Repository names must be
unique within each repository handler. Two stores may share a name when one is dependency-only and the other
is plugin-only, because they register in different handlers. A collision within
`dependencyResolutionManagement.repositories` or `pluginManagement.repositories` fails the build and asks for
a different `repositoryName`.

## Extension reference

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `repositoriesMode` | `RepositoriesMode` | unset | Overrides `dependencyResolutionManagement.repositoriesMode`. |
| `refreshChangingModules` | `Boolean` | `false` | Refresh changing modules on every build by setting `cacheChangingModulesFor(0, "seconds")` on every configuration of every project through `gradle.lifecycle.beforeProject`. Build-wide. |

## Presets

| Preset | Default base URL | Release route | Snapshot route | Default auth | `url` required | Snapshots share releases |
| --- | --- | --- | --- | --- | --- | --- |
| `reposilite("...")` | none | `releases` | `snapshots` | `BASIC` | no, but `url` or both full URLs | no |
| `nexus("...")` | none | `repository/maven-releases` | `repository/maven-snapshots` | `BASIC` | no, but `url` or both full URLs | no |
| `artifactory("...")` | none | `artifactory/libs-release` | `artifactory/libs-snapshot` | `BASIC` | no, but `url` or both full URLs | no |
| `generic("...")` | none | none; `url` is used as is | none; falls back to releases | `NONE` | no, but `url` or `releasesUrl` | yes |

Pass the base URL of the server to `url`; the preset appends its own routes. The `releasesRepository` and
`snapshotsRepository` values replace those preset routes. When you set `releasesUrl` and `snapshotsUrl`
instead, the full URLs are used without a base URL, for every preset. No preset has a default base URL, so a
build never silently points at `localhost`. A store with neither `url` nor `releasesUrl` fails with a message
that names the store and the `url`, `releasesUrl` and `releasesRepository` sources it looked for.

## Credentials

Credentials and URLs can come from the DSL, from Gradle properties or from environment variables.

| Source | Form |
| --- | --- |
| Gradle property | `artifactStore.<name>.<field>` |
| Environment variable | `ARTIFACT_STORE_<NAME>_<FIELD>` |

`<name>` is the name given to the preset, for example `oss` in `reposilite("oss")`. Environment variable names
are normalized: the store name is upper-cased and every character outside `A-Z` and `0-9` becomes `_`. For
example the store `internal-snapshots` uses `ARTIFACT_STORE_INTERNAL_SNAPSHOTS_USERNAME`. Two store names that
normalize to the same prefix, such as `a-b` and `a_b`, are rejected.

The available fields are `url`, `releasesUrl`, `snapshotsUrl`, `releasesRepository`, `snapshotsRepository`,
`username`, `password`, `headerName` and `headerValue`. Their Gradle property and environment variable
spellings follow the same pattern:

```properties
# ~/.gradle/gradle.properties, or a file that is not committed
artifactStore.oss.username=token-name
artifactStore.oss.password=token-secret
artifactStore.oss.url=https://repo.example.com
```

```bash
export ARTIFACT_STORE_OSS_USERNAME=token-name
export ARTIFACT_STORE_OSS_PASSWORD=token-secret
```

Precedence, from highest to lowest:

1. A value assigned in the store's DSL block.
2. The Gradle property `artifactStore.<name>.<field>` (`-P`, `gradle.properties`, or another Gradle property
   source).
3. The environment variable `ARTIFACT_STORE_<NAME>_<FIELD>`.

There is no preset default URL, so a store needs `url` or full repository URLs from the DSL, a Gradle property
or an environment variable.

Basic authentication counts as configured only when both `username` and `password` are present. One value
without the other fails the build. With neither, the plugin logs a warning and registers the repository without
credentials, so public reads may work and protected reads fail with `401`. For header authentication the same
rules apply to `headerName` and `headerValue`.

### CI example

```yaml
- name: Build
  run: ./gradlew build
  env:
    ARTIFACT_STORE_INTERNAL_USERNAME: ${{ secrets.ARTIFACT_STORE_USERNAME }}
    ARTIFACT_STORE_INTERNAL_PASSWORD: ${{ secrets.ARTIFACT_STORE_PASSWORD }}
```

## Security notes

* `allowInsecure` defaults to `false`. A plain HTTP URL outside the literal loopback address `127.0.0.1`
  fails the build with the store name and the offending URL; set `allowInsecure = true` to opt in. `127.0.0.1`
  is allowed without the opt-in because Gradle treats it as a secure protocol. `localhost` and `[::1]` are
  not exempt and need `allowInsecure = true`. With `allowInsecure = true`, non-loopback plain HTTP URLs log a
  warning.
* No preset has a default URL. `reposilite("...")` and the other presets require `url` or full repository
  URLs, so a build does not silently contact `localhost`.
* These defaults changed in 0.8.0: `allowInsecure` used to default to `true`, and `reposilite("...")` used to
  default to `http://127.0.0.1:8080`.
* HTTP sends credentials unencrypted. Use HTTPS for anything except a local store on `127.0.0.1`.
* `includeGroups` limits which groups a store is asked for, and with them which requests carry its
  credentials. An empty list means no filter: the repository is used for every group that reaches it. Set it
  for stores that should only serve their own artifacts.
* A protected store needs credentials for metadata and artifact reads alike. Without them Gradle receives
  `401` responses, and the plugin logs a warning when basic or header authentication has no values.
* Keep credentials in `~/.gradle/gradle.properties` or CI secrets, not in a committed file.
* Credentials are not logged. Messages refer to the property and environment variable names, not their values.

## How repositories are registered

The plugin is a `Settings` plugin. It reads the configuration in `settingsEvaluated`, creates the repositories,
and adds them to both the settings dependency repositories and the plugin-management repositories. This happens
before Gradle configures any project, so project dependencies and project plugins both resolve through the
stores. It also means the `artifactStores` block belongs in `settings.gradle.kts`.

## Publishing to a store

The project plugin `net.snobo.artifact-stores.publish` publishes the Maven publications of a module to the
stores declared once in `settings.gradle.kts`. It requires Gradle 8.14.9 or newer and Java 17 or newer.
The detailed reference is [artifact-stores-publish/README.md](artifact-stores-publish/README.md); the design
record is [docs/design/publish-plugin.md](docs/design/publish-plugin.md).

### Install and first publish

Declare the store once in `settings.gradle.kts`, then apply the publishing plugin to each publishing module:

```kotlin
// settings.gradle.kts
plugins {
    id("net.snobo.artifact-stores") version "0.8.0"
}

artifactStores {
    reposilite("oss") {
        url = uri("https://repo.example.com")
        includeGroups.add("com.example")
        // A publish-only store sets both flags to false:
        // forDependencies = false
        // forPlugins = false
    }
}
```

```kotlin
// build.gradle.kts of each publishing module
plugins {
    `java-library`
    id("net.snobo.artifact-stores.publish") version "0.8.0"
}

group = "com.example"
version = "1.2.3"

artifactStorePublishing {
    publishTo("oss")
}
```

Then run `./gradlew publish`. The plugin applies `maven-publish` to the module itself and registers one
publishing repository per enabled target. If the settings store has both `forDependencies` and `forPlugins`
set to `false`, it registers no resolution repository but remains available in the publishing catalog.

Credentials come from the settings store unless you add the write-token overrides shown below. A missing or
disabled store fails with a message that lists the available stores. A project without the settings plugin
fails with a message asking for `net.snobo.artifact-stores`. The publisher has no inline store declaration
and no second preset table; Reposilite, Nexus, Artifactory and generic stores all come from the settings
catalog.

### Publish target DSL

`artifactStorePublishing { publishTo("<store>") { ... } }` creates a target that references a settings store
by name. One or more targets are allowed; every enabled target receives every Maven publication of the
project. A blank or duplicate target name fails configuration. Enabled targets must have distinct
`repositoryName` values; a duplicate fails configuration with the conflicting store names.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `username` | `String` | write-token override, else settings store username | Basic auth user name override. |
| `password` | `String` | write-token override, else settings store password | Basic auth password override. Never printed. |
| `headerName` | `String` | write-token override, else settings store header name | Header auth header-name override. |
| `headerValue` | `String` | write-token override, else settings store header value | Header auth header-value override. Never printed. |
| `repositoryName` | `String` | settings store `repositoryName` | Publishing repository name. Publish task names follow it, for example `publishAllPublicationsToOssRepository`. |
| `enabled` | `Boolean` | `true` | Set to `false` to skip the target without deleting its declaration. A disabled target registers no publishing repository and no publish task. |

The settings store's `auth` mode (`BASIC`, `HEADER` or `NONE`) decides how credentials are sent; the target
overrides only replace values for that mode. Store type, URLs, routes, repository name default,
`allowInsecure` and `includeGroups` are not configured in the publish block; they come from the settings
store through the catalog.

### Credentials and precedence

Store credential fields use the settings plugin's vocabulary:

```text
Gradle property:      artifactStore.<name>.<field>
Environment variable: ARTIFACT_STORE_<NAME>_<FIELD>
```

Write-token overrides use the publish keys:

```text
Gradle property:      artifactStore.<name>.publishUsername  (also publishPassword, publishHeaderName, publishHeaderValue)
Environment variable: ARTIFACT_STORE_<NAME>_PUBLISH_USERNAME  (and the matching suffix)
```

Environment names are normalized: the store name and field are upper-cased and every character outside
`A-Z` and `0-9` becomes `_`, so the store `internal-snapshots` uses
`ARTIFACT_STORE_INTERNAL_SNAPSHOTS_PUBLISH_USERNAME`.

For each credential field, precedence from highest to lowest is:

1. The value assigned in the target DSL block (`username = "..."`, `password = "..."`).
2. The Gradle property `artifactStore.<name>.publishUsername` (or `publishPassword`, `publishHeaderName`,
   `publishHeaderValue`).
3. The environment variable `ARTIFACT_STORE_<NAME>_PUBLISH_USERNAME` (or the matching suffix).
4. The settings store credential, itself resolved from the store DSL, `artifactStore.<name>.username` /
   `.password` (or `.headerName` / `.headerValue`), or the matching environment variable.

```properties
# ~/.gradle/gradle.properties, or a file that is not committed
artifactStore.oss.url=https://repo.example.com
artifactStore.oss.username=read-token
artifactStore.oss.password=read-secret
artifactStore.oss.publishUsername=ci-write
artifactStore.oss.publishPassword=write-secret
```

The old `reposiliteUrl`, `reposilitePublisher`, `reposiliteToken`, `reposiliteUsername` and `REPOSILITE_*`
keys are removed; the publish plugin never reads them. There is no compatibility shim.

### Release and snapshot routing

Version-based routing is always on in 0.8.0. A project version ending in `-SNAPSHOT` selects the settings
store's snapshots URL; every other version selects its releases URL. A `Provider` version is resolved before
route selection. A provider without a value fails with a clear message, and a literal provider description
is never published. An unset project version (`unspecified`) logs a warning and targets the releases URL.
When the store's releases and snapshots URLs are identical, as for a generic store with a single URL, both
version kinds use that URL.

### Tasks and diagnostics

```bash
./gradlew checkArtifactStoreAccess          # reachability and diagnostics
./gradlew checkArtifactStorePublishTarget   # credentials and target coordinates
```

`checkArtifactStorePublishTarget` runs automatically before every publish task that targets a repository
created by this plugin:

* Missing credentials fail before anything is uploaded and name the exact property and environment keys to
  set.
* For each Maven publication coordinate it probes the POM URL with HEAD (GET as a fallback) at the store's
  target URL. A `file` repository is checked on disk.
* An existing release fails before upload. Bump the version, or enable `Redeployment` for the repository in
  the Reposilite dashboard. An existing snapshot only warns, because a new snapshot build is uploaded.
* If the probe cannot be completed (401/403, network error or unknown status), the check warns instead of
  failing and asks for read access.
* Only publications that target an enabled store are guarded. A user-defined repository in the same project
  is not blocked.

`guardRedeploy` is not available in 0.8.0; the guard is always on. The 0.8.0 failure message still suggests
`guardRedeploy = false`, which is deferred to `T-CRH9E6`; do not set that option in 0.8.0.

`checkArtifactStoreAccess` reports every enabled target store and fails when a store is unreachable,
rejects credentials, is missing a Reposilite repository, or uses plain HTTP with `allowInsecure = false`.
Warnings cover missing credentials, missing write routes, a MANAGER token, repositories that need read
access for the check, and checks that could not be completed. Reposilite stores get the deep diagnostics:
`GET /api/auth/me` prints the token name, its permissions and its routes, and
`GET /api/maven/details/<route>` confirms the repositories exist. Nexus, Artifactory and generic stores get a
generic reachability check of the URLs the project publishes to. A missing `file` repository directory is
reported as created on first publish. Secrets (passwords and header values) are never printed.

### Configuration cache

Non-publish tasks store and reuse the configuration cache. This includes `help`,
`checkArtifactStoreAccess` and `checkArtifactStorePublishTarget`. The settings `ArtifactStoreCatalog` build
service serializes into the cache, and the catalog snapshot carries the settings store's resolved
credentials. Treat the configuration-cache directory as sensitive and prefer Gradle properties or CI
secrets. A separate write token supplied through the publish overrides stays out of the catalog snapshot,
but the configuration-cache directory remains sensitive either way.

A publish with explicit credentials is a Gradle limitation: `PublishToMavenRepository` is not compatible
with the configuration cache when explicit credentials are configured. Gradle reports `Explicit credentials
are unsupported with the Configuration Cache` and disables or discards the cache entry for the publish task;
the upload still runs. This is not a plugin error. The plugin does not claim `configurationCache = true` in
its plugin metadata; it claims `isolatedProjects = true` only. Expect non-publish builds to store and reuse
the cache, a `publish` run to degrade on the publish task and still upload, and release uploads not to be
configuration-cache reusable on this Gradle line.

### Isolated Projects

Supported application mode: apply `net.snobo.artifact-stores.publish` to each publishing module, directly
or from a convention plugin. In that mode the plugin configures and publishes under `--isolated-projects`
and claims `isolatedProjects = true`. Every read and write is in the applied project; stores are read from
the settings `ArtifactStoreCatalog` build service, not from the settings extension or another project. The
CI TestKit suite covers a multi-module consumer that applies the plugin per module and publishes.

Limits:

* Per-module application only. There is no root application mode and no `configureSubprojects`, and the
  plugin never uses `Gradle.beforeProject`, `allprojects`, subproject `afterEvaluate` or `projectsEvaluated`.
* The settings plugin `net.snobo.artifact-stores` must be applied in `settings.gradle.kts` to register the
  catalog.
* Per-publication routing between stores is not part of 0.8.0.

### Deferred to later releases

These options are not available in 0.8.0; do not use them as 0.8.0 options:

* Per-target `routeByVersion`, `publishToPrivate`, `privateRepository`, `privateUrl`, `guardRedeploy`,
  `refreshSnapshots` and an `includeGroups` override (`T-CRH9E6`, `T-FMEQ6B`). Version-based routing and the
  redeploy guard are always on; `includeGroups` comes from the settings store.
* Per-publication routing between stores, and vendor-specific deep guards for Nexus and Artifactory beyond
  the generic POM check (`T-CRH9E6`).
* Inline store configuration in the publish block; the settings catalog is the single store model.

### Migration from `net.snobo.publish`

Workspace consumers of the old `publish-gradle-plugin` repository move to the new plugin id and artifact.
The old repository is archived and will be deleted; it receives no new releases, and its README only points
here. The old 0.1.x line ends at 0.1.4; the plugin is released from `artifact-stores-gradle-plugin` starting
with 0.8.0. There is no compatibility shim and no deprecated `net.snobo.publish` alias.

| Old form (`net.snobo.publish`) | New form (`net.snobo.artifact-stores.publish`) |
|---|---|
| Plugin id `net.snobo.publish` | Plugin id `net.snobo.artifact-stores.publish` |
| Artifact `net.snobo:publish-gradle-plugin` | Artifact `net.snobo:artifact-stores-publish` |
| Inline `artifactStorePublishing { reposilite("oss") { url = ...; username = ...; password = ... } }` | Store declared once in `settings.gradle.kts` with `artifactStores { ... }`; module uses `publishTo("oss")` |
| `reposiliteUrl` / `REPOSILITE_URL` and the other `reposilite*` keys | `artifactStore.<name>.url`, `.username`, `.password` and the matching environment variables |
| `artifactStore.oss.publishUsername` / `publishPassword` | Kept; use them or the target DSL for a separate write token. Header equivalents are `publishHeaderName` / `publishHeaderValue` |
| Per-target `routeByVersion`, `publishToPrivate`, `privateRepository`, `privateUrl`, `guardRedeploy`, `refreshSnapshots`, `includeGroups` override | Not available in 0.8.0; see [Deferred to later releases](#deferred-to-later-releases). Routing and the redeploy guard are always on; `includeGroups` moves to the settings store |

The consumer rollout is tracked in `T-9SVGWQ`. The compatibility policy is in
[docs/stability.md](docs/stability.md); the remaining publish plugin follow-ups are in
[artifact-stores-publish/TODO.md](artifact-stores-publish/TODO.md).

## Releasing

Release tags use the form `release/X.Y.Z`. The release workflow requires the tag to be an ancestor of
`origin/main`, derives the version from the tag, and publishes the support library and both plugins
through the settings store `private` declared in `settings.gradle.kts` when the release workflow sets
`ARTIFACT_STORE_PRIVATE_URL` and its credentials (`ARTIFACT_STORE_PRIVATE_USERNAME` and
`ARTIFACT_STORE_PRIVATE_PASSWORD`). It publishes both plugin markers and implementation artifacts
(`net.snobo.artifact-stores` and `net.snobo.artifact-stores.publish`) to the Gradle Plugin Portal when
`PORTAL_PUBLISH` is `true`. It verifies the published artifacts resolve and attests the jars when the
repository is public. It then creates a GitHub Release for the tag with generated notes and uploads the
published jars built for that version.

The three publishing subprojects apply the last published `net.snobo.artifact-stores.publish` and
declare `publishTo("private")`. The `private` store is enabled only when `artifactStore.private.url` or
`ARTIFACT_STORE_PRIVATE_URL` is set, so a clean clone builds without private infrastructure. If the
published publish plugin is broken, a release can fall back for one release to a hand-written
`publishing { repositories { maven { ... } } }` block in each subproject. CI validates both plugin ids
with `publishPlugins --validate-only`.

To require signed tags, commit the maintainer's public key under `.github/keys/*.asc` and set the
repository variable `REQUIRE_SIGNED_TAGS` to `true`. The release job then fails on an unsigned tag
before it publishes anything.

## Development

```bash
./gradlew build                              # compile, ktlint, plugin validation and the TestKit suite
./gradlew check                              # the verification tasks alone
./gradlew publishToMavenLocal                # publish the plugin to the local Maven repository
ARTIFACT_STORE_TEST_GRADLE_VERSION=8.14.9 ./gradlew test   # minimum supported Gradle
```

`check` runs the functional tests of all three subprojects through Gradle TestKit, including
`:artifact-stores-publish`. The Gradle version of the outer build is used unless
`ARTIFACT_STORE_TEST_GRADLE_VERSION` names another release. CI runs the suites on Gradle 8.14.9/JDK 17 on
Linux and on the wrapper/JDK 21 on Linux and Windows. The functional tests start an in-process HTTP stub, so no
artifact server is needed.

A clean clone needs only public repositories: the build has no private plugin dependency. Every build that is
not passed `-Pversion=<release>` is `local-SNAPSHOT`. The release workflow derives the version from the
`release/X.Y.Z` tag and publishes through the `private` store only when `ARTIFACT_STORE_PRIVATE_URL` and its
credentials are set.

Dependency versions are locked in `artifact-store-support/gradle.lockfile`,
`artifact-stores/gradle.lockfile` and `artifact-stores-publish/gradle.lockfile`, and their bytes are
verified against `gradle/verification-metadata.xml`. CI checks that every lockfile is current. After
changing a dependency or a build plugin, refresh both controls and commit them with the change:

```bash
./gradlew resolveAndLockAll --write-locks --write-verification-metadata sha256
./gradlew resolveAndLockAll -Dorg.gradle.isolated-projects=false --write-verification-metadata sha256
```

The first command writes the lockfiles and the normal-build checksums. The second writes verification
metadata only, with Isolated Projects disabled, so it also covers the Binary Compatibility Validator
runtime classpath. The verification file covers the buildscript and plugin classpaths plus every
resolvable project configuration, including the TestKit fixtures, ktlint, and the BCV runtime classpath.

The published plugin jars (`net.snobo:artifact-stores-gradle-plugin` and `net.snobo:artifact-stores-publish`)
are self-contained: the `artifact-store-support` classes are shaded into them, and their POMs do not declare
that support project as a dependency.

## License

Apache License 2.0. See [LICENSE](LICENSE) for the full text and [NOTICE](NOTICE) for the copyright notice.
