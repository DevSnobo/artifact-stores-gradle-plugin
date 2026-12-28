# API stability and compatibility

This document defines the public API of the artifact stores plugins, how changes to it are detected,
and what the version rules promise.

## Public API

The public API is what a consumer writes in Gradle build scripts. It covers both plugins.

### Artifact stores plugin

The settings plugin `net.snobo.artifact-stores` is public API:

* The plugin id `net.snobo.artifact-stores`.
* The `artifactStores` extension: the `reposilite`, `nexus`, `artifactory` and `generic` functions,
  both overloads, plus `repositoriesMode` and `refreshChangingModules`.
* The `ArtifactStore` properties and the `name` of an instance.
* The `AuthType` and `ArtifactStoreType` enum constants, imported through their aliases in
  `net.snobo.artifactstores`.

The plugin implementation class (`ArtifactStoresPlugin`) and the constructors that Gradle injects
into `ArtifactStore` and `ArtifactStoresExtension` are part of the checked API dump, but consumers
do not call them. A change there shows in the dump and is reviewed like any other API change.

### Artifact store publishing plugin

The project plugin `net.snobo.artifact-stores.publish` (artifact `net.snobo:artifact-stores-publish`)
is public API from version 0.8.0:

* The plugin id `net.snobo.artifact-stores.publish`.
* The `artifactStorePublishing` extension: the `publishTo(name)` and `publishTo(name, Action)`
  functions and the `targets` container.
* The `ArtifactStorePublishTarget` properties `username`, `password`, `headerName`, `headerValue`,
  `repositoryName` and `enabled`, plus the `name` of a target.
* The task names `checkArtifactStoreAccess` and `checkArtifactStorePublishTarget`.

The plugin implementation class (`ArtifactStorePublishPlugin`), the task classes
(`CheckArtifactStoreAccessTask` and `CheckArtifactStorePublishTargetTask`) and the task input type
`StoreTarget` are in the checked API dump, but consumers do not call or configure them. A change
there shows in the dump and is reviewed like any other API change.

### Internal support module

`artifact-store-support` (`net.snobo.artifactstores.support`) is internal. Its classes are shaded
into both plugin jars and shared between them. They may change in any release without a
compatibility promise. The support API dump is still committed to keep those changes visible in
review.

The settings publishing catalog (`ArtifactStoreDescriptor` and `ArtifactStoreCatalog`) is internal
`artifact-store-support` API read by the publish plugin. It is listed in the support API dump as a
change detector but is not consumer API. Both plugins are released together from the same tag, so
the catalog contract only needs to match the sibling plugin in that release. The catalog snapshot
carries store credentials; treat the configuration-cache directory as sensitive.

## Change detection

The Kotlin Binary Compatibility Validator (BCV) compares the compiled public binary API of all
three modules with the committed dumps:

* `net.snobo:artifact-stores-gradle-plugin` with `artifact-stores/api/artifact-stores.api`.
* `net.snobo:artifact-stores-publish` with
  `artifact-stores-publish/api/artifact-stores-publish.api`.
* `net.snobo:artifact-store-support` with
  `artifact-store-support/api/artifact-store-support.api`.

An added, removed or changed public declaration fails `apiCheck` until the dump is regenerated and
committed. A dump change in a pull request is the place where an intended API break is confirmed.
The plugin and publish dumps enforce their public API; the support dump is a change detector.

BCV applies itself through `allprojects`, which Isolated Projects rejects. The validator is
therefore applied only when Isolated Projects is disabled, and `apiCheck` is not part of
`./gradlew check`:

```bash
./gradlew apiCheck -Dorg.gradle.isolated-projects=false
./gradlew apiDump -Dorg.gradle.isolated-projects=false   # after an intended API change
```

The `API compatibility` CI job runs `apiCheck` with Isolated Projects disabled on every pull
request, which checks all three subprojects.

## Version rules

Both plugins are pre-1.0 and have no long-term stability promise. The publish plugin's public API
starts at 0.8.0; the same rules apply to it from then on:

* Patch releases (`x.y.Z`) contain fixes only. They do not break the public API or existing DSL
  behavior.
* Minor releases (`0.y.0`) may break the public API or change default behavior. Every break must be
  named in the release notes.
* Deprecated API is marked with `@Deprecated`, with a replacement where one exists. Where practical,
  a deprecation is kept for at least one minor release, then removed with a note in the release
  notes. There is no guarantee that deprecated API survives a given number of releases.

Breaking the public API is allowed when it is intended, shows in the API dump diff, and is named in
the release notes. This applies to both plugins.

## Incubating markers

No `@Incubating` markers are used, in the settings plugin or in the publish plugin. Both plugins ship
under the pre-1.0 rules above, so a minor release may already change or remove public API and every
break must be named in the release notes. An `@Incubating` marker would add a second stability tier
without changing that promise. The publish options deferred from 0.8.0 (`T-CRH9E6`) are not shipped
yet; when they ship they join the same public API and rules. If a future feature needs an explicit
experimental tier, mark that type with `@Incubating` and update this section first.

The internal support module carries no stability promise at all.

## Release notes

The release workflow creates the GitHub Release with generated notes from the merged pull
requests. When a pull request breaks the public API, state the break in the pull request title or
description and make sure the release notes name what stops working and what replaces it.
