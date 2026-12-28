# Artifact stores Gradle plugin

![Isolated Projects compatible](https://img.shields.io/badge/Isolated%20Projects-compatible-brightgreen)

A Gradle settings plugin that registers Maven artifact stores as dependency and plugin repositories.
One block in `settings.gradle.kts` configures Reposilite, Nexus, Artifactory or any generic Maven repository,
including its URLs, credentials and repository routes.

* Plugin id: `net.snobo.artifact-stores`
* Applied in `settings.gradle.kts`
* Requires Gradle 8.14.7 or newer and Java 17 or newer
* Compatible with the configuration cache and Isolated Projects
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

| Plugin | Gradle | JDK | OS | Configuration cache | Isolated Projects |
|---|---|---|---|---|---|
| 0.7.x | 8.14.7 (minimum) | 17 | Linux | yes | yes |
| 0.7.x | current wrapper | 21 | Linux | yes | yes |
| 0.7.x | current wrapper | 21 | Windows | yes | yes |

macOS, Gradle 8.14.7 on JDK 21, and the current wrapper on JDK 17 are not tested. The plugin targets
Java 17; the build itself requires JDK 21. The current line follows the wrapper; the minimum line is
the supported floor.

### API stability

The public API is the plugin id, the `artifactStores` extension, the `ArtifactStore` properties and the
`AuthType` and `ArtifactStoreType` enum constants. CI checks it against committed binary API dumps.
The plugin is pre-1.0: minor releases may break the public API, patch releases do not, and every break
is named in the release notes. Deprecated API is marked with `@Deprecated` and, where practical, kept
for at least one minor release. The `artifact-store-support` types are internal and may change without
notice. See [docs/stability.md](docs/stability.md) for the full policy.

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

## Releasing

Release tags use the form `release/X.Y.Z`. The release workflow requires the tag to be an ancestor of
`origin/main`, derives the version from the tag, publishes the support library and both plugins to
Reposilite when `reposiliteUrl` and the publish token are set, and publishes both plugin markers and
implementation artifacts (`net.snobo.artifact-stores` and `net.snobo.artifact-stores.publish`) to the
Gradle Plugin Portal when `PORTAL_PUBLISH` is `true`. It verifies the published artifacts resolve and
attests the jars when the repository is public. It then creates a GitHub Release for the tag with
generated notes and uploads the published jars built for that version.

To require signed tags, commit the maintainer's public key under `.github/keys/*.asc` and set the
repository variable `REQUIRE_SIGNED_TAGS` to `true`. The release job then fails on an unsigned tag
before it publishes anything.

## Development

```bash
./gradlew build                              # compile, ktlint, plugin validation and the TestKit suite
./gradlew check                              # the verification tasks alone
./gradlew publishToMavenLocal                # publish the plugin to the local Maven repository
ARTIFACT_STORE_TEST_GRADLE_VERSION=8.14.7 ./gradlew test   # minimum supported Gradle
```

`check` runs the functional tests through Gradle TestKit. The Gradle version of the outer build is used unless
`ARTIFACT_STORE_TEST_GRADLE_VERSION` names another release. CI runs the suite on the minimum supported Gradle
and on the wrapper version. The functional tests start an in-process HTTP stub, so no artifact server is needed.

A clean clone needs only public repositories: the build has no private plugin dependency. Every build that is
not passed `-Pversion=<release>` is `local-SNAPSHOT`. The release workflow derives the version from the
`release/X.Y.Z` tag and publishes only when `reposiliteUrl` and the publish token are set.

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

The published plugin jar is self-contained: the `artifact-store-support` classes are shaded into it, and the
POM does not declare that support project as a dependency.

## License

Apache License 2.0. See [LICENSE](LICENSE) for the full text and [NOTICE](NOTICE) for the copyright notice.
