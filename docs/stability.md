# API stability and compatibility

This document defines the public API of the artifact stores plugins, how changes to it are detected,
and what the version rules promise.

## Public API

The public API is what a consumer writes in `settings.gradle.kts`:

* The plugin id `net.snobo.artifact-stores`.
* The `artifactStores` extension: the `reposilite`, `nexus`, `artifactory` and `generic` functions,
  both overloads, plus `repositoriesMode` and `refreshChangingModules`.
* The `ArtifactStore` properties and the `name` of an instance.
* The `AuthType` and `ArtifactStoreType` enum constants, imported through their aliases in
  `net.snobo.artifactstores`.

The plugin implementation class (`ArtifactStoresPlugin`) and the constructors that Gradle injects
into `ArtifactStore` and `ArtifactStoresExtension` are part of the checked API dump, but consumers
do not call them. A change there shows in the dump and is reviewed like any other API change.

`artifact-store-support` (`net.snobo.artifactstores.support`) is internal. Its classes are shaded
into the plugin jar and shared with other `net.snobo` plugins. They may change in any release
without a compatibility promise. The support API dump is still committed to keep those changes
visible in review.

The publish plugin (`net.snobo.artifact-stores.publish`) ships in 0.8.0, but its own API is not part
of this document or the checked API dumps yet; `T-JYVV43` adds it to BCV and this document. Until then
it has no binary compatibility gate. The settings publishing catalog (`ArtifactStoreDescriptor` and
`ArtifactStoreCatalog`) is additive `artifact-store-support` API. It is listed in the support API
dump as a change detector but is not public consumer API yet. The catalog snapshot carries store
credentials; treat the configuration-cache directory as sensitive.

## Change detection

The Kotlin Binary Compatibility Validator (BCV) compares the compiled public binary API of
`net.snobo:artifact-stores-gradle-plugin` and `net.snobo:artifact-store-support` with the dumps
under `artifact-stores/api/artifact-stores.api` and
`artifact-store-support/api/artifact-store-support.api`. An added, removed or changed public
declaration fails `apiCheck` until the dump is regenerated and committed. A dump change in a pull
request is the place where an intended API break is confirmed.

BCV applies itself through `allprojects`, which Isolated Projects rejects. The validator is
therefore applied only when Isolated Projects is disabled, and `apiCheck` is not part of
`./gradlew check`:

```bash
./gradlew apiCheck -Dorg.gradle.isolated-projects=false
./gradlew apiDump -Dorg.gradle.isolated-projects=false   # after an intended API change
```

The `API compatibility` CI job runs `apiCheck` with Isolated Projects disabled on every pull
request.

## Version rules

The plugin is pre-1.0 and has no long-term stability promise:

* Patch releases (`x.y.Z`) contain fixes only. They do not break the public API or existing DSL
  behavior.
* Minor releases (`0.y.0`) may break the public API or change default behavior. Every break must be
  named in the release notes.
* Deprecated API is marked with `@Deprecated`, with a replacement where one exists. Where practical,
  a deprecation is kept for at least one minor release, then removed with a note in the release
  notes. There is no guarantee that deprecated API survives a given number of releases.

Breaking the public API is allowed when it is intended, shows in the API dump diff, and is named in
the release notes.

## Incubating markers

No `@Incubating` markers are used. The public API ships under the rules above, and the internal
support module carries no stability promise at all.

## Release notes

The release workflow creates the GitHub Release with generated notes from the merged pull
requests. When a pull request breaks the public API, state the break in the pull request title or
description and make sure the release notes name what stops working and what replaces it.
