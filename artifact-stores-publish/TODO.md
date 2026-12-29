# TODO

Open follow-ups for `:artifact-stores-publish` (`net.snobo.artifact-stores.publish`).

## Next up

- [ ] **Signing and POM metadata for consumer publications** (`T-CBZ7WX`). Published POMs currently carry
      Gradle's defaults only. Fill `name`, `description`, `url`, licenses, developers and SCM from
      conventions, and sign only when a key is available.
- [ ] **Per-publication routing, private route and vendor-specific deep guards** (`T-CRH9E6`). Deferred from
      0.8.0: per-target `routeByVersion`, `publishToPrivate`, `privateRepository`, `privateUrl`,
      `guardRedeploy`, `refreshSnapshots`, an `includeGroups` override, and vendor-specific deep checks for
      Nexus and Artifactory.
- [ ] **Token and transport hardening** (`T-FMEQ6B`). Scoped token provisioning and transport hardening.
- [ ] **Retire the old repository and migrate consumers** (`T-9SVGWQ`). Archive/delete
      `publish-gradle-plugin` after its README points to the new plugin and repository, and migrate
      workspace consumers to the new id and DSL (the migration note is in the root README).

## Waiting on a decision

- [ ] **Snapshot cache default.** `refreshSnapshots` is deferred; decide whether the default stays off with
      `--refresh-dependencies` as the documented way to see a fresh snapshot.
- [ ] **HTTPS.** The plugin handles `https`; `allowInsecure = false` fails plain HTTP builds outside the
      literal loopback `127.0.0.1`. Still open: Reposilite TLS termination, reverse proxy, and truststore
      setup for a self-signed certificate.

## Verified in this version

- [x] Per-module project plugin: no `Gradle.beforeProject`, `allprojects`, subproject `afterEvaluate` or
      `projectsEvaluated`; `maven-publish` is applied only to the module that applies the plugin.
- [x] Stores come from the settings `artifactStores` catalog by name
      (`artifactStorePublishing { publishTo("<store>") }`); all four store types; no inline store.
- [x] Missing and disabled stores fail clearly and list the available stores.
- [x] Version-based release/snapshot routing; Provider versions are resolved before route selection and
      never published as a literal provider string.
- [x] Generic POM guard at the publication coordinates (HEAD/GET, `file` repositories on disk); missing
      credentials fail before upload; `publish --dry-run` works without credentials.
- [x] `checkArtifactStoreAccess` keeps the Reposilite `/api/auth/me` and `/api/maven/details` diagnostics and
      adds a generic reachability check for the other store types.
- [x] Optional target or `artifactStore.<name>.publish*` write-token overrides; the old `reposilite*` keys
      and the `consume-support` bridge are gone.
- [x] Configuration cache for non-publish tasks and catalog serialization; the publish path degrades only on
      `PublishToMavenRepository` because of Gradle's explicit-credentials limitation.
- [x] Isolated Projects: a multi-module consumer applies the plugin per module and publishes.
- [x] API freeze and binary compatibility (`T-JYVV43`): BCV is applied conditionally (Isolated Projects
      disabled), `artifact-stores-publish/api/artifact-stores-publish.api` is committed, `apiCheck` covers all
      three subprojects, and `docs/stability.md` lists the publish public API with the same pre-1.0 rules and
      no `@Incubating` markers as the settings plugin.
- [x] TestKit on Gradle 8.14.9 and the wrapper; the Gradle version is a task input.
- [x] Consumer verification from `mavenLocal()` against a file repository, without private infrastructure.
- [x] CI runs this module's TestKit suite on Gradle 8.14.9, the wrapper and Windows; `portal-validate`
      checks `publishPlugins --validate-only` for both plugin ids; release tags publish and verify the
      marker and implementation artifact in Reposilite and, when `PORTAL_PUBLISH` is `true`, the Portal.
- [x] Docs for the new id and artifact: `artifact-stores-publish/README.md` plus the root README publishing
      section (install, DSL, credential precedence, routing, guard, diagnostics, configuration cache,
      Isolated Projects, deferred options), compatibility-matrix columns, workspace migration note, and the
      old repository README pointer (`T-W8KEPY`).
- [x] Repository self-dogfooding (`T-3CR9D7`): the three publishing subprojects apply the last published
      plugin and `publishTo("private")`; the settings store `private` is enabled only when
      `artifactStore.private.url` or `ARTIFACT_STORE_PRIVATE_URL` is set.

## Deferred from 0.8.0

- [ ] Inline store configuration (not planned; the settings catalog is the single store model).
- [ ] Per-target `routeByVersion`, `publishToPrivate`, `privateRepository`, `privateUrl`, `guardRedeploy`,
      `refreshSnapshots` and `includeGroups` overrides (`T-CRH9E6`, `T-FMEQ6B`).
- [ ] Per-publication routing between stores and vendor-specific deep guards for Nexus and Artifactory
      (`T-CRH9E6`).
