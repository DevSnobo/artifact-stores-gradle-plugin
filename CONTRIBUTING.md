# Contributing

Contributions are welcome. This repository is a small Gradle settings plugin; the rules below keep
the build reproducible and every change reviewable.

## Start here

- Use the Gradle wrapper (`./gradlew`). The build requires JDK 21; the published plugin targets
  Java 17.
- To publish a module to the configured stores with `net.snobo.artifact-stores.publish`, read
  [Publishing to a store](README.md#publishing-to-a-store) and the
  [publish plugin reference](artifact-stores-publish/README.md).
- For a bug or a feature request, open an issue using the template.
- Report security problems privately as described in [SECURITY.md](SECURITY.md), never in a public
  issue.
- By contributing, you agree that your changes are licensed under the
  [Apache License 2.0](LICENSE).

## Build and test

```bash
./gradlew build
./gradlew check
ARTIFACT_STORE_TEST_GRADLE_VERSION=8.14.7 ./gradlew test   # minimum supported Gradle
```

`check` runs ktlint, plugin validation and the TestKit suite. Functional tests start an in-process
HTTP stub, so no artifact server or credentials are needed. See the
[compatibility matrix](README.md#compatibility) for the tested Gradle, JDK and OS combinations.

## Dogfooded plugin version

The build applies the last published `net.snobo.artifact-stores` in `settings.gradle.kts`. Bump that
version after every release. CI compares it with the latest stable version on the Gradle Plugin Portal
and fails when the build is behind. CI also checks `net.snobo.artifact-stores.publish` once `T-3CR9D7`
applies it to this build; until then the check skips it with a notice. A release pull request that
intentionally applies the version it is about to publish can set the repository variable
`DOGFOOD_VERSION_OVERRIDE` to that version.

## Public API

[docs/stability.md](docs/stability.md) defines the public API, the version rules and how breaks
reach the release notes. The API is dumped under `artifact-stores/api/artifact-stores.api` for the
settings plugin, `artifact-stores-publish/api/artifact-stores-publish.api` for the publish plugin and
`artifact-store-support/api/artifact-store-support.api`, and all three are checked by the
`API compatibility` CI job. Binary compatibility validation is not Isolated Projects compatible yet,
so `apiCheck` is not part of `check`. After a public API change, regenerate the dumps and commit them:

```bash
./gradlew apiDump -Dorg.gradle.isolated-projects=false
```

The `artifact-store-support` dump is a change detector: those types are internal and may change, but
the diff must still be a deliberate change. The settings and publish plugin dumps enforce their public
API. No `@Incubating` markers are used in either plugin.

## Change checklist

- Keep one logical change per pull request and use an imperative commit subject such as
  `fix: ...`.
- Add or update tests for behavior changes.
- Run `./gradlew check` before pushing.
- If you change the public API, commit the regenerated API dump. If the change breaks the public API,
  state the break in the pull request so it reaches the release notes.
- If you change a dependency or a build plugin, refresh the lock state and verification metadata,
  and commit both with the change. Run both commands:
  `./gradlew resolveAndLockAll --write-locks --write-verification-metadata sha256`
  and `./gradlew resolveAndLockAll -Dorg.gradle.isolated-projects=false --write-verification-metadata sha256`.
  The second command covers the Binary Compatibility Validator runtime classpath, which only exists
  when Isolated Projects is disabled.
- Update `README.md` when you change the DSL, a default, or other user-visible behavior.
- Add verification as a Gradle task wired into `check`, not as a standalone script.
- Do not commit credentials, private host names, tokens or local absolute paths. Use placeholders
  in examples.

## Style

- ktlint enforces the shared `.editorconfig` (ktlint_official, 120 columns, 4-space indent,
  trailing commas). `./gradlew ktlintFormat` rewrites the sources.
- Keep comments only where they explain a decision the code cannot.

## Pull requests

- CI must pass. The maintainer reviews every change.
- Release tags (`release/X.Y.Z`) belong to the maintainer; do not add or move them in a pull
  request.
- See [README.md](README.md#releasing) for the release flow.
