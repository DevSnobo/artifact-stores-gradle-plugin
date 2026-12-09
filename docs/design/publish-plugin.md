# Publish plugin architecture, DSL, and distribution

Status: accepted
Date: 2026-12-09
Task: `T-DZJ0M3`
Milestone: artifact-stores 0.12.0 (`T-AKF961`)
Roadmap: `T-Z3R7EK`

This record decides the architecture of the publish plugin before its move into
`artifact-stores-gradle-plugin` as `:artifact-stores-publish`. It makes no code change. The move is
`T-2W0CW6`.

## Basis and scope

* The new plugin id is `net.snobo.artifact-stores.publish`.
* The implementation artifact is `net.snobo:artifact-stores-publish`.
* The code moves as subproject `:artifact-stores-publish` and shades `:artifact-store-support`.
* The old `publish-gradle-plugin` repository is abandoned and deleted after the migration.
* There is no compatibility shim and no deprecated `net.snobo.publish` id.
* 0.12.0 is the move milestone. The 0.8.0 API freeze (`T-PHKRBN`) must not be broken by 0.12.0-only
  choices.

The pre-move code used here is `publish-gradle-plugin` `origin/consume-support`, commit `c6cd5e8`, based
on `origin/main` `18608cb`. That branch is unmerged and its commits are unsigned. This record is written in
`artifact-stores-gradle-plugin` from `main` at `7eb1167` (up to date after `but pull`). The pre-move
branch is the verification basis; the move task will carry its code into the new subproject. No merge was
performed.

The settings plugin keeps its current public API. The publish plugin uses the existing
`artifact-store-support` types as they are. Nothing here requires a change to `ArtifactStore`,
`ArtifactStoresExtension`, or the support API dump.

## What was verified

Short commands, run on the `consume-support` checkout and a scratch consumer:

* `./gradlew help --isolated-projects` fails at apply time with
  `Project ':' cannot access Gradle.beforeProject`. The plugin calls
  `Gradle.beforeProject` unconditionally.
* A fresh consumer that applies `net.snobo.publish` `local-SNAPSHOT` to one module fails under
  `--isolated-projects` with the same message. Per-module application alone does not fix Isolated
  Projects; the hook must be removed.
* `./gradlew help --configuration-cache` twice stores the entry on the first run and reports
  `Reusing configuration cache.` on the second.
* A scratch project with `maven-publish` and an HTTP repository with explicit credentials, run with
  `publish --configuration-cache`, degrades on `PublishToMavenRepository`; the configuration-cache report
  says `Explicit credentials are unsupported with the Configuration Cache`. The publish succeeds, but the
  cache is disabled for that task.
* The mavenLocal publication `net.snobo:publish-gradle-plugin:local-SNAPSHOT` has a POM that lists only
  `org.jetbrains.kotlin:kotlin-stdlib:2.4.20`, no `.module` file, one jar, and the jar contains both
  `net/snobo/publish/**` and the shaded `net/snobo/artifactstores/support/**` classes.
* A fresh scratch consumer resolves the marker and implementation from mavenLocal, applies the plugin,
  and exposes `publish...ToReposiliteRepository` plus `checkReposiliteAccess`.

Assumptions and constants:

* The publish wrapper is Gradle 9.7.1; its TestKit matrix currently includes 8.14.3 and 9.7.1. The
  artifact-stores line requires Gradle 8.14.7 or newer.
* The plugin targets Java 17 and is built with JDK 21.
* `ArtifactStoreProfiles.of(ArtifactStoreType.REPOSILITE)` is the single source for the default URL
  (`http://127.0.0.1:8080`) and the `releases` and `snapshots` routes. The publish plugin must not copy
  these values.
* `artifact-store-support` 0.7.1 is the consumed artifact today; after the move it is the in-repo project.
* Portal publishing stays gated by the repository variable `PORTAL_PUBLISH`, as the settings plugin's
  release workflow already does.

## 1. Application model

**Decision:** per-module project plugin only in 0.12.0. The plugin is applied to each project that
publishes. The root application mode and `configureSubprojects` are removed. A root convenience is not
part of 0.12.0; if it is added later, it is a separate, opt-in settings-level plugin or action, never
root `afterEvaluate`, `allprojects`, or cross-project `beforeProject`.

**Why:** Isolated Projects requires project-local configuration. The current root model uses
`Gradle.beforeProject`, `project.allprojects`, `afterEvaluate` on subprojects, and `projectsEvaluated` for
coordinates, and fails at apply time. Per-module application lets each project apply `maven-publish`,
create its own repository, register its own guard, and run its own diagnostics. Multi-module users can
apply the plugin from a convention plugin or repeat the block. That is explicit and Isolated Projects
safe.

**Isolated Projects consequence:**

* Per-module, after removing the unconditional `Gradle.beforeProject` call: compatible. Every read and
  write is in the applied project. `project.pluginManager.apply("maven-publish")` on that project is fine.
* Root application as today: not compatible. `Gradle.beforeProject` is rejected; `allprojects` and
  cross-project `afterEvaluate` are cross-project configuration; `projectsEvaluated` reads other
  projects' publications.
* A future settings-level convenience: compatible only if it runs in settings through
  `gradle.lifecycle.beforeProject`, configures each project from that project's own callback, and reads no
  other project. It must be a separate plugin id, not the project plugin applied to the root.

**Consequences:**

* Consumers apply `net.snobo.artifact-stores.publish` to each publishing module. The root build no longer
  gains publishing configuration.
* `configureSubprojects` disappears from the DSL. `maven-publish` is applied only to the project the
  plugin is applied to.
* `checkReposiliteAccess` and `checkReposilitePublishTarget` are project-local tasks. Running the task
  name from the root still executes it in every project that has it.
* The guard collects only its own project's publications. A lazy provider or a project-local task input
  replaces `projectsEvaluated`; `taskGraph.allTasks` credential validation becomes a project-local task
  dependency or a lazy check.

**Follow-ups:** `T-CPSWHJ` implements this; `T-VKAP3H` fixes the guard and diagnostics scope.
`T-EJRN7N` evaluates an opt-in settings-level root mode after the move. `T-3V4EG9` is the settings
plugin's own Isolated Projects work; do not reuse its implementation here.

## 2. DSL name and shape

**Decision:** the extension is `artifactStorePublishing { reposilite("<name>") { ... } }`. Stores are
named instances, like `artifactStores` and its preset functions. There is no implicit store: the block
must declare at least one `reposilite("<name>")`, and applying the plugin without a store fails with a
clear message. 0.12.0 accepts exactly one store; a second declaration fails. The publishing extension
configures its own store in the project; it does not read a store declared in settings.

**Why:** the old `reposilite { }` extension is a single global block. It cannot express multiple stores
and does not follow the artifact-stores naming. `artifactStorePublishing` is the project-level
counterpart of `artifactStores`; `reposilite("oss")` matches the settings preset. A named store gives the
natural key for `artifactStore.<name>.*`, the default `repositoryName`, and the generated publish task
names. Configuring the store in the project keeps publishing independent of the settings plugin, avoids
cross-settings reads under Isolated Projects, and separates read credentials in settings from write
credentials in the publishing project. There are no external users, so no legacy name is kept.

**Consequences:**

* This is a clean break from `reposilite { }`. There is no alias and no compatibility layer. Consumers
  rewrite the block.
* The store name is user-visible. It drives `artifactStore.<name>.*`, the default repository name
  (`publish...To<Name>Repository`), and diagnostics.
* The DSL is multi-store-ready but single-store in 0.12.0. Adding `nexus`, `artifactory`, or `generic`
  later adds functions and does not change the extension name or the existing `reposilite` block.
* A module that resolves through the settings store and publishes through the same server configures the
  server twice: once in `settings.gradle.kts`, once in the project. That is explicit. A later opt-in
  "publish to the settings store named X" can be added without changing the 0.12.0 shape.
* The plugin applies `maven-publish`; the `publishing { }` block stays standard Gradle.

**Follow-ups:** `T-CRH9E6` adds the remaining presets and multiple stores. `T-7VXYVZ` covers a possible
settings-store reference and the unified store configuration. `T-W8KEPY` documents the DSL.

## 3. Store model

**Decision:** one Reposilite store in 0.12.0. Use the support
`ArtifactStoreProfile` / `ArtifactStoreProfiles`, `ArtifactStoreType.REPOSILITE`, `AuthType`,
`StoreFieldNames`, `StoreValues`, and the URI helpers. Do not reuse the frozen `ArtifactStore` or
`ArtifactStoresExtension` classes: they live in the settings plugin module, and the publish plugin shades
only `:artifact-store-support`. Do not add Nexus, Artifactory, or generic stores in 0.12.0. Their support
and multiple stores are `T-CRH9E6`.

**Why:** 0.12.0 is a move milestone. Expanding the store model increases the implementation and test
surface without helping the move. The support types already define the vendor-neutral profiles, field
names, and authentication model, so the later expansion is additive. Reusing `ArtifactStore` would force
the publish plugin to shade the settings plugin, which is wrong and couples the two public APIs. The
0.8.0 API freeze must not be broken: the publish plugin uses the support API as it is and keeps its own
publish-specific fields in its own module.

**Consequences:**

* The publish store type is a publish-specific class with the shared field names (`url`, `releasesUrl`,
  `snapshotsUrl`, `releasesRepository`, `snapshotsRepository`, `repositoryName`, `username`, `password`,
  `auth`, `headerName`, `headerValue`, `allowInsecure`, `includeGroups`) plus the publish fields
  (`routeByVersion`, `publishToPrivate`, `privateRepository`, `privateUrl`, `guardRedeploy`,
  `refreshSnapshots`).
* Reposilite uses `AuthType.BASIC`. `HEADER` and `NONE` come from the shared enum and are available for
  the later presets; 0.12.0 documents BASIC as the Reposilite default.
* Both plugin jars contain the same shaded `net.snobo.artifactstores.support` classes. The two plugins
  must be released together from the same tag so those classes are identical. Do not let the publish
  plugin depend on a different support version. This becomes a release constraint for `T-TW9MA7`.
* `ArtifactStoreProfiles` remains the single source for defaults. If `T-9HQHPJ` changes the Reposilite
  default URL or `allowInsecure` default in 0.8.0, the publish plugin inherits that change. Do not
  hard-code a second copy.
* The publish plugin's own API is not frozen in 0.12.0. `T-JYVV43` adds binary compatibility and the
  Gradle 10 checks later. The 0.12.0 DSL is chosen so adding presets is not a breaking change.

**Follow-ups:** `T-CRH9E6` (vendor-neutral and multiple stores), `T-JYVV43` (publish plugin API freeze),
`T-TW9MA7` (release the two plugins together and check the duplicated support classes).

## 4. Distribution

**Decision:** both. Publish the plugin marker and the implementation artifact to the Gradle Plugin Portal
as the primary public channel, and to Reposilite for snapshots, the mirror, and continuity. Use the
existing `com.gradle.plugin-publish` setup and the existing release workflow. Keep Portal publishing
gated by `PORTAL_PUBLISH`. The normal build must not need private infrastructure or credentials.

**Why:** the artifact-stores plugin is already on the Portal, and its release workflow already publishes
to Reposilite. The new id belongs to the same family; a user who resolves `net.snobo.artifact-stores`
from the Portal should be able to resolve `net.snobo.artifact-stores.publish` the same way. Reposilite
keeps the snapshot/private path and the existing pipeline. The shaded, self-contained jar has no private
dependency, so the Portal accepts it.

**Consequences:**

* The release runs `./gradlew publish` for Reposilite and `./gradlew publishPlugins` for the Portal.
  Both stay behind the `release` environment and `PORTAL_PUBLISH`, like the settings plugin.
* The new subproject adds dependencies (Kotlin stdlib, Gradle API, Shadow, plugin-publish, TestKit). It
  needs its own lockfile and verification-metadata entries. No new repository URL is required; Portal
  and Reposilite are already covered. The release workflow's
  `resolveAndLockAll --write-locks --write-verification-metadata sha256` remains the refresh command.
* Plugin metadata must include the website, VCS URL, tags, and honest compatibility flags. Do not claim
  configuration cache for the publish path: `PublishToMavenRepository` with explicit credentials
  degrades on Gradle 9.7.1 and 9.9.1. Claim Isolated Projects only after `T-CPSWHJ` proves it.
* `portal-validate` runs `publishPlugins --validate-only` for the build; the new plugin is covered by
  the same job.
* The published POM must list only `kotlin-stdlib`. The support dependency must not appear, and the
  `pluginMaven` Gradle module metadata stays disabled. The plain jar stays unpublished.
* The Portal is public and the plugin is published under the existing `net.snobo` namespace, which the
  settings plugin already uses.

**Follow-ups:** `T-TW9MA7` integrates the CI and release jobs. `T-W8KEPY` updates the docs and the
compatibility matrix. `T-JYVV43` covers the compatibility flags and the API check.

## 5. Self-dogfooding

**Decision:** do not apply the publish plugin to the artifact-stores build. Keep the repository's own
publishing hand-written (or move it to build logic, never to the plugin under test). Continue dogfooding
only the settings plugin from the Portal. Rely on the TestKit suite, the release workflow, and a separate
example consumer.

**Why:** a plugin cannot configure or version the build that produces it. Applying the last published
version is possible, but it creates a bootstrap dependency and can lock out a release if that version is
broken. The public clone must build without private infrastructure; the hand-written publishing blocks
already do that, because they add a remote repository only when `reposiliteUrl` is set. TestKit covers
the plugin under test, the release workflow covers the published artifact, and the example consumer
covers real application.

**Consequences:**

* The artifact-stores build keeps its current `publishing { repositories { ... } }` blocks. The new
  subproject gets its own block. `net.snobo.artifact-stores.publish` does not appear in the build's
  `plugins` block.
* The settings plugin stays dogfooded from the Portal. It does not configure the build's publishing, so
  it is a safe resolution test.
* `T-HSRBV2` is the end-to-end test: it applies the published plugin and publishes to a local store. It
  is not part of the main build's configuration.
* If self-dogfooding is wanted later, add it as a separate opt-in example or a release-workflow smoke
  test, not as a normal-build dependency.

**Follow-ups:** `T-HSRBV2` (example consumer), `T-TW9MA7` (optional release smoke test), `T-W8KEPY`
(docs).

## 6. Credentials and URLs

**Decision:** unify on `artifactStore.<name>.*` through `StoreFieldNames` and `StoreValues`. The store
name is the name in `artifactStorePublishing { reposilite("<name>") { ... } }`. Precedence is the same
as the artifact-stores plugin: DSL value, then Gradle property, then environment variable, then preset
default. Drop `reposiliteUrl`, `reposilitePublisher`, `reposiliteToken`, `reposiliteUsername`, and the
`REPOSILITE_*` environment variables from the new plugin. There is no compatibility shim. Remove the
`consume-support` bridge. One credential pair belongs to one store. For separate read and write tokens,
use two store names (for example `oss` for settings reads and `oss-publish` for publishing) or set the
credentials in the DSL.

**Why:** the artifact-stores plugin already defines the property names, environment names, normalization,
and precedence in `StoreValues`. Using it gives one vocabulary for resolution and publishing, one set of
docs, and one validation path. The old repository is deleted, so no old key must survive. One credential
pair per store matches the frozen `ArtifactStore` model; publish-only credential fields would be a
support API change after the 0.8.0 freeze. Distinct store names are explicit and work with the existing
model.

**Consequences and migration:**

| Old form | New form |
| --- | --- |
| `reposiliteUrl` / `REPOSILITE_URL` | `artifactStore.<name>.url` / `ARTIFACT_STORE_<NAME>_URL` |
| `reposilitePublisher` / `REPOSILITE_PUBLISHER` | `artifactStore.<name>.username` / `ARTIFACT_STORE_<NAME>_USERNAME` (the Reposilite token name) |
| `reposiliteUsername` / `REPOSILITE_USERNAME` | removed; use `username` |
| `reposiliteToken` / `REPOSILITE_TOKEN` | `artifactStore.<name>.password` / `ARTIFACT_STORE_<NAME>_PASSWORD` (the token secret) |
| `-PreposilitePublisher=... -PreposiliteToken=...` | `-PartifactStore.<name>.username=... -PartifactStore.<name>.password=...` |
| `~/.gradle/gradle.properties` `reposilite*` | `artifactStore.<name>.url`, `.username`, `.password` |
| `reposilite { publisher/token }` | `artifactStorePublishing { reposilite("<name>") { username/password } }` |
| `consume-support` bridge in `settings.gradle.kts` | removed; `artifactStores { reposilite("<name>") { ... } }` reads `artifactStore.<name>.*` directly |

* `URL`, `RELEASES_URL`, `SNAPSHOTS_URL`, `RELEASES_REPOSITORY`, `SNAPSHOTS_REPOSITORY`, `USERNAME`,
  `PASSWORD`, `HEADER_NAME`, and `HEADER_VALUE` come from `StoreField`; the names are
  `artifactStore.<name>.<field>` and `ARTIFACT_STORE_<NAME>_<FIELD>`.
* For Reposilite, `username` is the access-token name and `password` is the token secret. The docs must
  say this explicitly; the old "publisher/token" names do not return.
* `privateRepository` and `privateUrl` stay publish-specific. The settings store has no private route.
  The private route defaults to `private`.
* `repositoryName` defaults to the store name, not the old `Reposilite`. Task names follow
  (`publish<Publication>PublicationTo<Name>Repository`).
* If the settings store and the publish store share a name, they share URL and credentials. For separate
  read and write tokens, use distinct names and set the publish store's URL too, or set `url` in the
  publish DSL.
* The repository's own build may keep `reposilite*` for its hand-written publishing until `T-TW9MA7`
  migrates the release workflow. The new plugin never reads those keys. Prefer one vocabulary in the new
  repository; do not make the plugin depend on the old names.

**Follow-ups:** `T-5R9CJ6` migrates the keys and removes the bridge (it blocks `T-2W0CW6`); `T-TW9MA7`
for CI and release environment names; `T-FMEQ6B` for scoped tokens and transport hardening; `T-9SVGWQ`
for consumer migration.

## 0.12.0 scope

* Move the main sources, tests, and fixtures into `:artifact-stores-publish`; package
  `net.snobo.artifactstores.publish`; plugin id `net.snobo.artifact-stores.publish`; implementation
  artifact `net.snobo:artifact-stores-publish`. The first release in the new repository is 0.12.0; the old
  0.1.x line ends at 0.1.4.
* Shade `:artifact-store-support`. Publish a self-contained jar with a POM that lists only
  `kotlin-stdlib`; disable the `pluginMaven` Gradle module metadata; do not publish the plain jar.
* Per-module application only. Remove the root hooks (`Gradle.beforeProject`, `allprojects`, subproject
  `afterEvaluate`, `projectsEvaluated`). Apply `maven-publish` to the applied project.
* DSL `artifactStorePublishing { reposilite("<name>") { ... } }`; one store; no implicit store.
* Credentials and URLs on `artifactStore.<name>.*`; drop the old keys and the pre-move bridge.
* Portal and Reposilite distribution, following the settings plugin's release workflow and
  `PORTAL_PUBLISH` gate.
* No self-application in the artifact-stores build; keep the repository's own publishing hand-written.
* Pre-move fixes: `T-0NDS6B` (configuration cache), `T-CPSWHJ` (Isolated Projects), `T-VKAP3H`
  (dry-run, diagnostics, version, guard scope), `T-XGSHZY` (TestKit Gradle version), `T-5R9CJ6`
  (credentials and bridge), and the support consumption already implemented on the `consume-support`
  branch (`T-C94WTE`, `T-G0NXVX`).
* Post-move: `T-TW9MA7` (CI and release), `T-CBZ7WX` (signing and POM metadata), `T-W8KEPY` (docs and
  matrix), `T-HSRBV2` (example consumer), `T-7VXYVZ` (unified store configuration), `T-CRH9E6`
  (vendor-neutral and multiple stores), `T-FMEQ6B` (token and transport hardening), `T-JYVV43` (API
  freeze, binary compatibility, Gradle 10), `T-9SVGWQ` (consumer migration and old repository
  retirement).

## Out of scope

* Nexus, Artifactory, and generic stores; multiple stores per project; per-publication routing between
  stores. See `T-CRH9E6`.
* A root application convenience. If it is wanted, it is a separate opt-in settings-level plugin.
* Signing and POM metadata for consumer publications. See `T-CBZ7WX`.
* Scoped token provisioning and transport hardening. See `T-FMEQ6B`.
* Binary compatibility and API freeze for the publish plugin. See `T-JYVV43`.
* Migrating consumers and deleting the old repository. See `T-9SVGWQ`.
* Any change to the artifact-stores 0.8.0 public API. See `T-PHKRBN`.
* Configuration-cache support for the publish upload path. It is a Gradle limitation on
  `PublishToMavenRepository` with explicit credentials; the plugin does not claim it.
* Applying the publish plugin to the artifact-stores build.

## Affected task keys

* This decision: `T-DZJ0M3`
* Move and milestone: `T-2W0CW6`, `T-AKF961`, `T-Z3R7EK`
* Pre-move: `T-0NDS6B`, `T-CPSWHJ`, `T-VKAP3H`, `T-XGSHZY`, `T-5R9CJ6` (new)
* Post-move: `T-TW9MA7`, `T-CBZ7WX`, `T-W8KEPY`, `T-HSRBV2`, `T-7VXYVZ`, `T-CRH9E6`, `T-FMEQ6B`,
  `T-JYVV43`, `T-EJRN7N` (new), `T-9SVGWQ`
* 0.8.0 API freeze and secure defaults: `T-PHKRBN`, `T-VSFKAA`, `T-9HQHPJ`
* Settings plugin Isolated Projects (separate): `T-3V4EG9`

## Decision table

| # | Question | Decision |
| --- | --- | --- |
| 1 | Application model | Per-module project plugin only in 0.12.0. Remove root application. A future root convenience is a separate opt-in settings-level plugin. |
| 2 | DSL name and shape | `artifactStorePublishing { reposilite("<name>") { ... } }`. Named store, no implicit store, one store in 0.12.0. Publishing configures its own store; it does not read the settings store. |
| 3 | Store model | One Reposilite store in 0.12.0, built on the support profile/values/auth types. Vendor-neutral presets and multiple stores come later in `T-CRH9E6`. |
| 4 | Distribution | Both. Gradle Plugin Portal (primary, gated by `PORTAL_PUBLISH`) and Reposilite (snapshots, mirror, continuity). |
| 5 | Self-dogfooding | Do not apply the publish plugin to the artifact-stores build. Keep hand-written publishing; dogfood only the settings plugin. TestKit, the release workflow, and the example consumer cover the plugin. |
| 6 | Credentials and URLs | Unify on `artifactStore.<name>.*` via `StoreFieldNames`/`StoreValues`. Drop `reposilite*` and the bridge. One credential pair per store; distinct store names for separate read/write tokens. |

## Next task order

Immediate, before the move:

1. `T-CPSWHJ` — implement the per-module model and remove the Isolated Projects blockers. This is the
   first task after this record.
2. `T-0NDS6B` — configuration-cache work. It can run in parallel with `T-CPSWHJ`.
3. `T-VKAP3H` — dry-run, diagnostics, lazy version, and guard scope. It can run in parallel.
4. `T-XGSHZY` — TestKit Gradle version input and matrix alignment. It can run in parallel.
5. `T-5R9CJ6` — migrate to `artifactStore.<name>.*` and remove the pre-move bridge. It blocks the move.
6. `T-2W0CW6` — move the plugin into `:artifact-stores-publish`. It also waits on the existing
   repository and milestone blockers (`T-PTQ7RD`, `T-V76BM4`) and on closing `T-C94WTE` when the
   support-consumption branch lands. Those are outside this decision. Do not start it in this session.

After the move:

7. `T-TW9MA7` — CI and release integration.
8. `T-CBZ7WX` — signing and POM metadata.
9. `T-W8KEPY` — docs and compatibility matrix.
10. `T-HSRBV2` — example consumer.
11. `T-7VXYVZ` — unify publish store configuration with `artifactStores`.
12. `T-CRH9E6` — vendor-neutral publishing and multiple stores.
13. `T-FMEQ6B` — token, transport, and publish-operation hardening.
14. `T-JYVV43` — publish plugin API freeze, binary compatibility, and Gradle 10 checks.
15. `T-9SVGWQ` — migrate consumers and retire the old repository.
16. `T-EJRN7N` — evaluate the opt-in settings-level root mode (low priority, after the move).
