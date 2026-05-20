# Upgrading Embedded Libraries

This guide documents the conventions for bumping versions of libraries that ship inside the Gradle distribution. "Embedded" here means anything declared in `gradle/dependency-management/distribution.versions.toml` (the artifacts that end up on the Gradle runtime classpath: SnakeYAML, Groovy, Ant, Kotlin, BouncyCastle, Plexus, etc.).

It does **not** apply to:
- `build.versions.toml` — dependencies used only to build Gradle itself.
- `test.versions.toml` — dependencies used only by Gradle's own tests.
- `provided.versions.toml` — production dependencies provided by the runtime, not bundled.

## Checklist

A typical upgrade commit touches these files:

1. **`gradle/dependency-management/distribution.versions.toml`**
   Bump the version (e.g. `snakeyaml = "2.0!!"` → `snakeyaml = "2.6!!"`). Keep the strict-pin `!!` suffix — the distribution must converge on a single resolved version.

2. **`gradle/verification-metadata.xml`**
   If the artifact is signed by a key already trusted in this file, ensure the new artifact's `group:name` appears under the right `<trusted-key>` block. Add a `<trusting>` line if needed.
   If the upstream changed signing keys, you'll also need to update `gradle/verification-keyring.keys` — see the Dependency Verification user-guide chapter for how to import the new public key.

3. **`gradle/verification-keyring.keys`**
   Only when a new signing key must be imported. Refresh via `./gradlew --write-verification-metadata pgp,sha256 --export-keys help` if the upstream signer changed.

4. **The upgrade guide for the current major version**
   `platforms/documentation/docs/src/docs/userguide/releases/upgrading/upgrading_version_<major>.adoc`
   Add an entry **if** the bump is user-observable (default version exposed to user builds, or behavioral change users may notice). See [When to add an upgrade-guide entry](#when-to-add-an-upgrade-guide-entry) below.

5. **Any code that pins or references the version**
   Some plugins hard-code the default version they configure (e.g. `PmdPlugin`, `CodeNarcPlugin`). Search for the old version string and update consistently.

6. **Run a verification build** — `./gradlew sanityCheck` plus a targeted test for any subproject that links the library. CI will run the full matrix.

## When to add an upgrade-guide entry

The repository's recent history shows two clear patterns:

| Bump type | Upgrade-guide entry? | Example |
|---|---|---|
| Default version of a tool a user invokes via a Gradle plugin (PMD, CodeNarc, Ant, Groovy DSL, Kotlin DSL, Zinc, Jansi) | **Yes** | `9284b64291b` (PMD/CodeNarc/Groovy/Ant), `20dd466acb1` (Kotlin) |
| Security/internal-only library not surfaced to user code (BouncyCastle, Plexus, SnakeYAML, etc.) | **No** | `c425238a6ac` (BouncyCastle CVE), `41e3718482c` (Plexus CVE) |

If in doubt, ask: *"Could a user notice this version change by reading their build output, plugin defaults, or behavior of their own code?"* — if yes, write an entry.

### Format of an upgrade-guide entry

Follow the existing convention in `upgrading_version_9.adoc`. Each entry is an AsciiDoc subsection with an anchor and a release-notes link:

```asciidoc
[[v<major>_upgrade_to_<tool>_<version>]]
==== Upgrade to <Tool> <version>

The default version of <Tool> has been updated from <old> to link:<release-notes-url>[<version>].
```

The link must point to the upstream release notes / changelog for the new version — not the project homepage. Examples from `9284b64291b`:

- PMD → `https://github.com/pmd/pmd/releases/tag/pmd_releases%2F7.24.0`
- CodeNarc → `https://github.com/CodeNarc/CodeNarc/blob/v3.7.0/CHANGELOG.md`
- Groovy → `https://groovy-lang.org/changelogs/changelog-4.0.31.html`
- Ant → upstream WHATSNEW link
- Kotlin → `https://github.com/JetBrains/kotlin/releases/tag/v<version>`

If the previous default skipped one or more upstream releases (e.g. bumping Groovy 4.0.29 → 4.0.31 skips 4.0.30), mention the intermediate releases so users can find the full delta. Pattern from `9284b64291b`:

> Since the previous version was 4.0.29, the link:https://groovy-lang.org/changelogs/changelog-4.0.30.html[4.0.30] changes are also included.

## Commit conventions

- Keep the upgrade in its own commit. Bundling multiple library bumps is acceptable if they belong to the same release effort (see `9284b64291b`).
- Title format: `Upgrade <Library> to <version>` (single) or `Update embedded versions: <Tool1> <v1>, <Tool2> <v2>, ...` (bundled).
- The commit body should state *why* — security fix, feature dependency, alignment with another bump — and reference any CVE or upstream issue if relevant.
- Sign off every commit (`git commit -s`) per [DCO](https://developercertificate.org/).

## Reference examples in history

- `9284b64291b` — bundled bump of user-facing tools, with upgrade-guide entries and a new signing key.
- `c425238a6ac` — security-only BouncyCastle upgrade, no upgrade-guide entry.
- `41e3718482c` — Plexus security upgrade, no upgrade-guide entry, but added `packaging/distributions-dependencies/build.gradle.kts` alignment.
- `20dd466acb1` — Kotlin embedded bump with upgrade-guide entry.
