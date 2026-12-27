# Publish plugin architecture, DSL, and distribution

Status: accepted
Date: 2026-12-09
Revised: 2026-12-13 (settings-store reuse, all four store types, post-0.12.0 dogfooding)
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

The settings plugin's `ArtifactStore`/`ArtifactStoresExtension` public API does not change. The support
API gains the catalog descriptor and service as additive types; coordinate them with the 0.8.0 freeze.
The publish plugin shades support.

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
* `ArtifactStoreProfiles` is the single source for the `releases` and `snapshots` routes. Since 0.8.0
  (`T-9HQHPJ`) every preset has `defaultUrl = null`, so the publish plugin must require an explicit URL and
  must not copy a localhost default. See "0.8.0 secure-defaults handoff" below.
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
* The access and publish-target check tasks are project-local. Running the task name from the root still
  executes it in every project that has it. The new plugin uses the vendor-neutral names
  `checkArtifactStoreAccess` and `checkArtifactStorePublishTarget`.
* The guard collects only its own project's publications. A lazy provider or a project-local task input
  replaces `projectsEvaluated`; `taskGraph.allTasks` credential validation becomes a project-local task
  dependency or a lazy check.

**Follow-ups:** `T-CPSWHJ` implements this; `T-VKAP3H` fixes the guard and diagnostics scope.
`T-EJRN7N` evaluates an opt-in settings-level root mode after the move. `T-3V4EG9` is the settings
plugin's own Isolated Projects work; do not reuse its implementation here.

## 2. DSL name and shape

**Decision:** the extension is `artifactStorePublishing { publishTo("<store>") { ... } }`. Stores are
declared once in `settings.gradle.kts` through `artifactStores { reposilite("oss") { ... } }` and the
other presets. The publish extension references a settings store by name; it does not configure a second
store. The publish block carries only publishing options and optional overrides. One or more `publishTo`
targets are allowed; each target publishes the project's publications to one settings store.

**Why:** the settings plugin is already the store model. Reusing it removes doubled URL, route, type, and
credential configuration, keeps one source of truth, and gives the publish plugin all four store types
(Reposilite, Nexus, Artifactory, generic) without a second preset table. A name reference is explicit and
readable. The project still applies the plugin per module and configures only its own publishing
repositories.

**How the project sees the settings store:** the settings plugin registers a read-only
`ArtifactStoreCatalog` build service at `settingsEvaluated`. The catalog holds a plain snapshot of each
resolved store: name, type, repository name, base URL, releases and snapshots URLs, auth mode,
credentials, `allowInsecure`, and `includeGroups`. The project plugin gets that service through
`project.gradle.sharedServices` and looks up the requested store in its own configuration. It never
reads the settings extension or another project. This is the design for the Isolated Projects safe
bridge. `T-EC4VBG` must prove that the build service serializes under the configuration cache and
works with `--isolated-projects`.

**Consequences:**

* No inline store in 0.12.0. The settings plugin and the store declaration are required. A missing store
  fails with a clear message that names the available stores.
* The publish plugin no longer has its own `reposilite`/`nexus`/`artifactory`/`generic` preset functions;
  it selects a store by name.
* A publish-only store sets `forDependencies = false` and `forPlugins = false`; the settings plugin keeps
  it in the catalog and registers no resolution repositories.
* Optional target overrides: `username`/`password` (write token), `repositoryName`, `routeByVersion`,
  `publishToPrivate` (Reposilite only), `privateRepository`/`privateUrl` (Reposilite only),
  `guardRedeploy`, `refreshSnapshots`, `includeGroups`, `enabled`.
* Multiple targets are allowed. Per-publication routing between stores is out of scope in 0.12.0.
* The catalog snapshot carries credentials; the configuration cache stores them. Treat the
  configuration-cache directory as sensitive and prefer Gradle properties or CI secrets. A separate
  write token can be kept out of the catalog by setting the target overrides.
* The settings catalog API is additive support API and must land in the 0.8.0 line or be included in the
  0.8.0 freeze. It does not change `ArtifactStore` or `ArtifactStoresExtension`.

**Follow-ups:** `T-EC4VBG` (catalog), `T-5R9CJ6` (credential keys), `T-CRH9E6` (per-publication routing
and vendor-specific deep guards), `T-W8KEPY` (docs).

## 3. Store model

**Decision:** all four store types from the start: Reposilite, Nexus, Artifactory, and generic. The store
model is the settings plugin's existing `ArtifactStore` model, reused through the catalog. The publish
plugin has no second store model and no second preset table. The publishing layer is vendor-neutral: it
uses the store's `releasesUrl`, `snapshotsUrl`, auth mode, `allowInsecure`, and repository name. Route
selection by version works for every type. Reposilite keeps its private route and deep diagnostics as
extras; Nexus, Artifactory, and generic use the generic path.

**Why:** this is the same four-preset model as the artifact-stores plugin, so publishing and resolution
cannot drift. Reusing the settings stores gives the publish plugin all four types for free. The 0.8.0
settings public DSL does not change; the catalog descriptor and service are additive support API. A store
with both `forDependencies` and `forPlugins` false is still resolved and listed in the catalog, so a
publish-only store works without registering resolution repositories.

**Consequences:**

* The publishing repository registration, release/snapshot route selection, and a generic Maven guard
  use the store snapshot for every type.
* Reposilite-only extras: `publishToPrivate`, `privateRepository`/`privateUrl`, the `/api/auth/me` and
  `/api/maven/details` checks, and the redeployment setting. For other types, a generic HTTP check on the
  target URL and a generic POM existence check at the publication coordinates replace them.
* The task names become vendor-neutral (`checkArtifactStoreAccess`,
  `checkArtifactStorePublishTarget`) with Reposilite-specific detail inside. The old Reposilite-only
  names are not kept; there are no external users.
* The catalog snapshot is the single source for type, URLs, repository name, auth, and credentials. The
  0.8.0 `ArtifactStore`/`ArtifactStoresExtension` API is unchanged. The support API adds the descriptor
  and catalog types; coordinate with `T-PHKRBN`/`T-VSFKAA` so they are part of the 0.8.0 freeze.
* Both plugin jars still contain the shaded support classes; release them together from the same tag.
* The publish plugin's own API is unfrozen until `T-JYVV43`.

**Follow-ups:** `T-EC4VBG` (catalog), `T-CRH9E6` (per-publication routing and vendor-specific deep
guards), `T-JYVV43` (publish plugin API freeze), `T-TW9MA7` (release together).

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

**Decision:** do not apply the publish plugin to the artifact-stores build before 0.12.0 is published.
The 0.12.0 release is produced by the current hand-written publishing blocks. After 0.12.0 is public,
apply the last published `net.snobo.artifact-stores.publish` to the artifact-stores build and publish
subsequent releases with it. The normal build resolves the plugin from the Gradle Plugin Portal, so a
public clone remains buildable without private infrastructure. The publishing repository and credentials
stay release-only.

**Why:** a plugin cannot configure the build that produces it. The first release must be published by the
hand-written block because the plugin does not exist yet. After that, applying the published plugin is
the self-sustaining cycle: 0.12.0 publishes 0.12.1, 0.12.1 publishes 0.12.2, and so on. The Portal is
public, so the build does not need a private repository to configure; only the actual upload needs the
release credentials. This is the intended dogfooding; the earlier wording only meant "not before the
first public release."

**Consequences:**

* The 0.12.0 release is published by the hand-written blocks.
* The next release applies the last published plugin to `:artifact-store-support` and
  `:artifact-stores-publish` (and any other publishing module). The hand-written blocks are removed at
  that point.
* The build's `plugins` block declares the last stable published version, as the settings plugin dogfood
  does today. The `dogfood-version` check can cover both plugin ids.
* The normal build remains free of private infrastructure; the release workflow supplies the repository
  URL and tokens only for the upload.
* If the published plugin is broken, the release can fall back to the hand-written block for one release;
  document that escape hatch.

**Follow-ups:** `T-3CR9D7` (apply the published plugin after 0.12.0; blocked by `T-2W0CW6` and
`T-TW9MA7`), `T-TW9MA7` (release workflow), `T-W8KEPY` (docs).

## 6. Credentials and URLs

**Decision:** the settings store is the source for URLs, routes, type, auth mode, and credentials.
Declare it once in `settings.gradle.kts` with `artifactStores { ... }`; the publish target references it
by name. The publish plugin reads the resolved store from the catalog; it does not read
`reposiliteUrl`/`reposilitePublisher`/`reposiliteToken` and does not configure a second store. Drop the
old `reposilite*` keys and the `consume-support` bridge. No compatibility shim.

Optional write-token overrides belong to the publish target: `username`/`password` in the target block,
or `artifactStore.<name>.publishUsername`/`publishPassword` (and
`ARTIFACT_STORE_<NAME>_PUBLISH_USERNAME`/`_PUBLISH_PASSWORD`). They default to the settings store's
resolved credentials. This supports separate read and write tokens without duplicating the URL, routes,
or type. For header auth, the equivalent overrides are `publishHeaderName`/`publishHeaderValue`.

**Why:** the settings plugin already defines the `artifactStore.<name>.*` property/environment names,
normalization, and precedence. Reusing the resolved store removes doubled configuration and keeps one
vocabulary. The write-token override is the one genuinely different value between reading and publishing;
it is explicit and optional.

**Consequences and migration:**

| Old form | New form |
| --- | --- |
| `reposiliteUrl` / `REPOSILITE_URL` | `artifactStore.<name>.url` / `ARTIFACT_STORE_<NAME>_URL` in `artifactStores` |
| `reposilitePublisher` / `REPOSILITE_PUBLISHER` | `artifactStore.<name>.username` / `ARTIFACT_STORE_<NAME>_USERNAME` (read token), or `.publishUsername` / `_PUBLISH_USERNAME` (write token) |
| `reposiliteUsername` / `REPOSILITE_USERNAME` | removed; use `username` |
| `reposiliteToken` / `REPOSILITE_TOKEN` | `artifactStore.<name>.password` / `ARTIFACT_STORE_<NAME>_PASSWORD` (read), or `.publishPassword` / `_PUBLISH_PASSWORD` (write) |
| `-PreposilitePublisher=... -PreposiliteToken=...` | `-PartifactStore.<name>.publishUsername=... -PartifactStore.<name>.publishPassword=...` |
| `~/.gradle/gradle.properties` `reposilite*` | `artifactStore.<name>.url/username/password`, plus optional `.publishUsername/.publishPassword` |
| `reposilite { publisher/token }` | `artifactStorePublishing { publishTo("<name>") { username/password } }` |
| `consume-support` bridge | removed; the settings plugin reads `artifactStore.<name>.*` directly |

* The publish target's `username`/`password` default to the settings store's resolved credentials. Set
  the publish overrides only when the write token differs.
* The catalog snapshot carries the settings store's resolved credentials. The configuration cache stores
  them; treat the configuration-cache directory as sensitive and prefer Gradle properties/CI secrets. A
  separate write token can be kept out of the catalog by using the publish overrides.
* `privateRepository`/`privateUrl` stay publish-specific, Reposilite only. The private route defaults to
  `private`.
* `repositoryName` defaults to the settings store's `repositoryName`; the target can override it.
* The repository's own build may keep `reposilite*` for the hand-written 0.12.0 release until the
  post-0.12.0 dogfood task migrates it. The new plugin never reads those keys.
* For multiple targets, each `publishTo` uses its own store/overrides. Target repository names must be
  unique; the plugin fails with a clear message otherwise.

**Follow-ups:** `T-5R9CJ6` (credential keys and bridge), `T-EC4VBG` (catalog), `T-TW9MA7` (CI/release
env names), `T-FMEQ6B` (scoped tokens/transport), `T-9SVGWQ` (consumer migration).

## 0.12.0 scope

* Add the settings store catalog (`T-EC4VBG`): a serializable store descriptor and a read-only build
  service in `artifact-store-support`, registered by `net.snobo.artifact-stores` at `settingsEvaluated`.
  Include publish-only stores (`forDependencies` and `forPlugins` both false) in the catalog.
* Move the publish sources, tests, and fixtures into `:artifact-stores-publish`; package
  `net.snobo.artifactstores.publish`; plugin id `net.snobo.artifact-stores.publish`; implementation
  artifact `net.snobo:artifact-stores-publish`. The first release in the new repository is 0.12.0; the
  old 0.1.x line ends at 0.1.4.
* Shade `:artifact-store-support`; POM only `kotlin-stdlib`; no `pluginMaven` module metadata; no plain
  jar.
* Per-module application only. Remove the root hooks (`Gradle.beforeProject`, `allprojects`, subproject
  `afterEvaluate`, `projectsEvaluated`). Apply `maven-publish` to the applied project.
* DSL `artifactStorePublishing { publishTo("<store>") { ... } }`; stores come from the settings catalog;
  one or more targets; no inline store; no second preset table.
* Vendor-neutral publishing for Reposilite, Nexus, Artifactory, and generic: release/snapshot URL
  selection by version, a generic Maven guard at the publication coordinates, and a generic reachability
  check. Keep the Reposilite private route and deep diagnostics as extras when the store type is
  Reposilite.
* Credentials/URLs: the settings store is the source; optional `artifactStore.<name>.publish*` overrides;
  drop `reposilite*` and the bridge (`T-5R9CJ6`).
* Distribution: Portal and Reposilite, following the settings plugin's release workflow and
  `PORTAL_PUBLISH` gate.
* Self-dogfooding: 0.12.0 is published by the hand-written blocks; after 0.12.0 is public, apply the
  last published plugin to the artifact-stores build for the next release (`T-3CR9D7`).
* Pre-move fixes: `T-0NDS6B` (configuration cache), `T-CPSWHJ` (Isolated Projects), `T-VKAP3H`
  (dry-run, diagnostics, version, guard scope), `T-XGSHZY` (TestKit Gradle version), `T-5R9CJ6`
  (credentials and bridge), `T-EC4VBG` (catalog), and the support consumption already implemented on the
  `consume-support` branch (`T-C94WTE`, `T-G0NXVX`).
* Post-move: `T-TW9MA7` (CI and release), `T-CBZ7WX` (signing and POM metadata), `T-W8KEPY` (docs and
  matrix), `T-HSRBV2` (example consumer), `T-CRH9E6` (per-publication routing and vendor-specific deep
  guards), `T-FMEQ6B` (token and transport hardening), `T-JYVV43` (API freeze, binary compatibility,
  Gradle 10), `T-9SVGWQ` (consumer migration and old repository retirement), `T-3CR9D7` (post-0.12.0
  self-dogfooding).

## Out of scope

* Inline store configuration in the publish plugin. The settings plugin is the single store model.
* Per-publication routing between different stores. See `T-CRH9E6`.
* Vendor-specific deep guards for Nexus and Artifactory beyond the generic Maven check. See
  `T-CRH9E6`/`T-FMEQ6B`.
* A root application convenience. If it is wanted, it is a separate opt-in settings-level plugin.
* Signing and POM metadata for consumer publications. See `T-CBZ7WX`.
* Scoped token provisioning and transport hardening. See `T-FMEQ6B`.
* Binary compatibility and API freeze for the publish plugin. See `T-JYVV43`.
* Migrating consumers and deleting the old repository. See `T-9SVGWQ`.
* Any change to the 0.8.0 settings public API. The catalog types are additive support API and must be
  coordinated with `T-PHKRBN`/`T-VSFKAA`.
* Configuration-cache support for the publish upload path. It is a Gradle limitation on
  `PublishToMavenRepository` with explicit credentials; the plugin does not claim it.
* Self-dogfooding before the first public 0.12.0 release.

## Affected task keys

* This decision: `T-DZJ0M3`
* Move and milestone: `T-2W0CW6`, `T-AKF961`, `T-Z3R7EK`
* Pre-move: `T-0NDS6B`, `T-CPSWHJ`, `T-VKAP3H`, `T-XGSHZY`, `T-5R9CJ6` (new), `T-EC4VBG` (new
  catalog)
* Post-move: `T-TW9MA7`, `T-CBZ7WX`, `T-W8KEPY`, `T-HSRBV2`, `T-CRH9E6`, `T-FMEQ6B`, `T-JYVV43`,
  `T-9SVGWQ`, `T-EJRN7N` (new), `T-3CR9D7` (new post-0.12.0 dogfood)
* 0.8.0 API freeze and secure defaults: `T-PHKRBN`, `T-VSFKAA`, `T-9HQHPJ`
* Settings plugin Isolated Projects (separate): `T-3V4EG9`

## Decision table

| # | Question | Decision |
| --- | --- | --- |
| 1 | Application model | Per-module project plugin only in 0.12.0. Remove root application. A future root convenience is a separate opt-in settings-level plugin. |
| 2 | DSL name and shape | `artifactStorePublishing { publishTo("<store>") { ... } }`. The store is declared once in `settings.gradle.kts`; the publish block references it by name. One or more targets. No inline store. |
| 3 | Store model | All four types from the start: Reposilite, Nexus, Artifactory, generic. Reuse the settings `ArtifactStore` model through the catalog. The publishing layer is vendor-neutral; Reposilite keeps its private route and deep diagnostics as extras. |
| 4 | Distribution | Both. Gradle Plugin Portal (primary, gated by `PORTAL_PUBLISH`) and Reposilite (snapshots, mirror, continuity). |
| 5 | Self-dogfooding | 0.12.0 is published by the hand-written blocks. After 0.12.0 is public, apply the last published plugin to the artifact-stores build for the next release. The build resolves it from the Portal, so a clean clone needs no private infrastructure. |
| 6 | Credentials and URLs | The settings store is the source (`artifactStore.<name>.*`). Optional `artifactStore.<name>.publishUsername`/`publishPassword` (and header equivalents) for a separate write token. Drop `reposilite*` and the bridge. No compatibility shim. |

## 0.8.0 secure-defaults handoff

`T-9HQHPJ` changed two defaults in this repository on branch `feat/0.8.0-secure-defaults`. The publish
plugin must match them when `T-2W0CW6` moves it into `:artifact-stores-publish` or brings over the
`consume-support` branch:

* `allowInsecure` defaults to `false`. Registration fails when a resolved URL is plain HTTP, except for the
  literal loopback address `127.0.0.1`, which Gradle treats as secure. `localhost` and `[::1]` need
  `allowInsecure = true`. With `allowInsecure = true`, only non-loopback plain HTTP URLs warn.
* `ArtifactStoreProfiles.of(ArtifactStoreType.REPOSILITE).defaultUrl` is now `null`; no preset has a
  default URL. The `reposilite` preset requires `url` (or full `releasesUrl`/`snapshotsUrl` values), from the
  DSL, `artifactStore.<name>.url` or `ARTIFACT_STORE_<NAME>_URL`. There is no `reposiliteLocal` preset; local
  users set `url = uri("http://127.0.0.1:8080")` explicitly.
* The publish plugin's pre-move `main` still defaults `allowInsecure` to `true` in `ArtifactStoreSpec`,
  reads `profile.defaultUrl`, rejects loopback plain HTTP in `validateTransport` and
  `CheckArtifactStoreAccessTask`, and sets `isAllowInsecureProtocol = allowInsecure || url.isLoopback()` in
  `ArtifactStorePublishConfigurator`. Align all of these with the settings plugin defaults above and update
  its README `allowInsecure` and preset rows.

## Next task order

Immediate, before the move:

1. `T-EC4VBG` — add the settings store catalog and its TestKit coverage. It is the bridge for the new
   design and blocks the credential task and the move.
2. `T-CPSWHJ` — implement the per-module model and remove the Isolated Projects blockers. The project
   plugin reads the catalog in its own context.
3. `T-0NDS6B` — configuration-cache work, including catalog serialization. It can run in parallel with
   `T-CPSWHJ`.
4. `T-VKAP3H` — dry-run, diagnostics, lazy version, and guard scope. It can run in parallel.
5. `T-XGSHZY` — TestKit Gradle version input and matrix alignment. It can run in parallel.
6. `T-5R9CJ6` — credential keys and bridge removal. It depends on the catalog.
7. `T-2W0CW6` — move the plugin into `:artifact-stores-publish`. It also waits on the existing
   repository and milestone blockers (`T-PTQ7RD`, `T-V76BM4`) and on closing `T-C94WTE` when the
   support-consumption branch lands. Those are outside this decision. Do not start it in this session.

After the move:

8. `T-TW9MA7` — CI and release integration.
9. `T-CBZ7WX` — signing and POM metadata.
10. `T-W8KEPY` — docs and compatibility matrix.
11. `T-HSRBV2` — example consumer.
12. `T-CRH9E6` — per-publication routing and vendor-specific deep guards.
13. `T-FMEQ6B` — token, transport, and publish-operation hardening.
14. `T-JYVV43` — publish plugin API freeze, binary compatibility, and Gradle 10 checks.
15. `T-9SVGWQ` — migrate consumers and retire the old repository.
16. `T-EJRN7N` — evaluate the opt-in settings-level root mode (low priority).
17. `T-3CR9D7` — apply the published publish plugin to the artifact-stores build after 0.12.0.
