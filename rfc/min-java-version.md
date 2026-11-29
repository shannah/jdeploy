# RFC: Minimum Java runtime version (`minJavaVersion`) and runtime refresh

Status: Accepted, in implementation
Issue: shannah/jdeploy#503
Implemented in: shannah/jdeploy (CLI, bundler, `jdeploy.js` shim, GUI), shannah/client4jgo (native launcher),
documented in shannah/jdeploy.com (manual) and shannah/jdeploy-claude (XSD, skills).

## Problem

`jdeploy.javaVersion` names a major version ("27"). Launchers cache one runtime per major and variant
(e.g. `~/.jdeploy/jre-arm64/27fx/jre/jre27fx`) and reuse it forever, so installed apps never receive
JDK patch and security releases. In #503 an app on `javaVersion: "27"` kept running Zulu 27 GA
(27.0.0) after 27.0.1.1 had shipped, even across an app update.

## Why not extend `javaVersion`

`javaVersion` must remain a major-only string. Findings from the investigation:

- jDeploy CLI reads it as an int (`PackagingContext.getJavaVersion`); "27.0.1" throws.
- Launchers already installed on users' machines read the raw value from every newly published
  package.json. With "27.0.1" they would: create a separate `27.0.1fx` cache; on Zulu, pin to exactly
  27.0.1.x (Azul's `java_version=` is a prefix pin, not a minimum; an unreleased "27.0.2" is a 404);
  fail to download at all on Adoptium (404) and Liberica (400); build an invalid JavaFX range
  `[27.0.1, 12)`; and, for Mac apps built with `bundleJVM`, stop receiving app updates because the
  app.xml version qualifier `[jre27fx]` no longer equals the release's `javaVersion`.

Every existing consumer ignores unknown keys in the `jdeploy` object (Go `encoding/json`, org.json,
jdeploy.com's whitelisted DTO), so new fields are safe.

## Specification

### package.json

```json
{
  "jdeploy": {
    "javaVersion": "27",
    "minJavaVersion": "27.0.1",
    "javaUpdatePolicy": "minimum"
  }
}
```

| Field | Type | Default | Meaning |
|---|---|---|---|
| `javaVersion` | string (major only) | `"11"` (launcher) | Unchanged. The major version. |
| `minJavaVersion` | string, optional | none | The oldest runtime of that major the app accepts. |
| `javaUpdatePolicy` | `"minimum"` \| `"latest-patch-on-app-update"`, optional | `"minimum"` | When the launcher refreshes a cached runtime. |

Rules:

1. **Same major.** `minJavaVersion`'s major must equal `javaVersion`'s major. A minimum never moves
   an app to a different major (never 27 → 28).
2. **Format** of `minJavaVersion`: JEP 322 `FEATURE[.INTERIM[.UPDATE[.PATCH[.N...]]]][+BUILD]`, all
   numeric, e.g. `27`, `27.0.1`, `27.0.1.1`, `21.0.5+11`. When the major is 8, the legacy forms
   `1.8.0`, `1.8.0_402` and `8u402` are also accepted. Nothing else (no `-ea`, no ranges).
3. **Absent `minJavaVersion` and absent/`"minimum"` policy** = exactly today's behavior. No new code
   path, no network, no reading of `release` files is required to change outcomes.
4. The jDeploy CLI **rejects** at package/publish time: an unparseable `minJavaVersion`, a major
   mismatch, an unknown `javaUpdatePolicy`. Error messages name the field and the expected format.
5. The CLI never rewrites these fields when publishing; the Maven plugin's `sync-package-json`
   leaves them untouched.

### Version parsing and comparison (identical in Java, Go and JS)

Parse a version string into a list of non-negative integers plus an optional build number:

- Trim; strip surrounding quotes.
- Legacy Java 8: `1.8.0_NNN` → `[8, 0, NNN]`; `1.8.0` → `[8, 0, 0]`; `1.8` → `[8]`; `8uNNN` → `[8, 0, NNN]`.
  Generally `1.N...` → treat `N` as the feature version.
- Otherwise JEP 322: take the leading `\d+(\.\d+)*`; a following `+NN` (digits) is the build.
  Any other suffix (`-ea`, `-LTS`, `-internal`, `+7-LTS` vendor text after the build digits) is ignored
  for comparison.
- Compare component-wise, padding the shorter list with zeros (so `27` == `27.0` == `27.0.0`). If
  equal and both have a build, the higher build is newer; a missing build compares equal.
- "Satisfies minimum" = `parse(runtime) >= parse(minimum)` and same feature version.

The installed runtime's version is read from its `release` file (`<home>/release`, on macOS
`Contents/Home/release`): use `JAVA_RUNTIME_VERSION` if present, else `JAVA_VERSION`. Values are quoted
shell assignments (`JAVA_VERSION="27.0.1"`). Never use `IMPLEMENTOR_VERSION` (vendor numbering such as
Zulu `27.30.201`). A runtime without a readable `release` file has an unknown version: it never
satisfies a minimum, and it is never preferred over a runtime whose version is known.

### Launcher behavior (client4jgo)

On **every launch** that resolves a runtime (GUI, CLI and service modes; command mode keeps its
"never downloads" rule and only selects among installed runtimes):

1. Select the newest installed runtime for the same major + variant (OS/arch via the cache path,
   JRE vs JDK, JavaFX vs not, provider/JBR variant) by reading each candidate's `release` file.
   This includes the bundled runtime (macOS `Contents/jre`) and the Windows Java 8 dedicated runtime.
2. If no `minJavaVersion` is set and the policy is `minimum`: behave exactly as today.
3. If the selected runtime satisfies `minJavaVersion`: use it. **No network access.**
4. Otherwise (too old, unknown version, or none installed): download the newest build of that major
   from the configured provider (the same request the launcher makes today for a fresh install, which
   is "latest of major" for every provider). Install it (see layout below). If the new runtime
   satisfies the minimum, use it. If the provider only has older builds, or the network/provider is
   unavailable, **log a warning and run on the best installed runtime** (if any). Only if nothing at
   all is installed is it an error, as today.
5. Policy `latest-patch-on-app-update`: right after the launcher applies an app update (the installed
   app version changed), it also checks whether the provider has a newer build of the major than the
   best installed runtime and installs it if so. Failures are warnings. Ordinary launches without an
   app update do not hit the network for this.
6. The bundled macOS runtime is inside the signed app and is never modified. If it does not satisfy
   the minimum, the launcher falls through to the shared cache (step 4).
7. The Windows Java 8 dedicated runtime (copied next to the exe) is re-copied from the newest shared
   runtime when it does not satisfy the minimum. It is per-app, so replacing it is allowed.

### Cache layout and concurrency

The existing per-major directory is unchanged and remains the unit of sharing:

```
~/.jdeploy/jre-arm64/27fx/jre/
    jre27fx/                  <- installed by any launcher, today's name (may be 27.0.0)
    jre27fx-27.0.1.1/         <- installed by a new launcher: "<versionStr>-<parsed runtime version>"
```

- New launchers install into a fresh sibling directory named `<versionStr>-<version>` and select by
  `release` version, so they never modify or rename a directory another process may be running from.
- Old launchers pick the first directory in alphabetical order. `jre27fx` sorts before
  `jre27fx-27.0.1.1`, so old launchers keep using the runtime they already used. On a machine where
  only a new-style directory exists, old launchers use it (any runtime of the major is valid for them).
- Downloads and extraction happen in a staging directory **outside** the per-major directory
  (`~/.jdeploy/<jre|jdk>-<arch>/.staging/<random>/`, same filesystem), then the finished runtime is
  moved in with a single `rename`. A half-extracted runtime is never visible to any launcher.
- An exclusive lock file per per-major directory (`<versionStr>.install.lock` in the per-major base,
  e.g. `27fx/jre.install.lock`, via `gofrs/flock`) serializes installs. After acquiring it, the
  launcher re-scans: if another process installed a satisfying runtime meanwhile, it uses that and
  downloads nothing. Waiting on the lock has a timeout; on timeout, warn and use the best installed
  runtime.
- **Runtimes are never deleted** by the launcher. A future management UI may offer manual cleanup.

### jDeploy CLI and tooling

- Validation as above (`jdeploy package`, `jdeploy publish`, GUI save).
- `bundleJVM` builds: the bundler picks a cached bundler JVM that satisfies `minJavaVersion` (by
  `release` version), otherwise downloads the latest of the major; if the result is still below the
  minimum, the build fails with a clear message. The app.xml version qualifier stays major-only
  (`[jre27fx]`).
- `jdeploy.js` (npx shim): the template gains `{{MIN_JAVA_VERSION}}`. When set, a cached or system
  runtime below the minimum is not accepted; the shim downloads the latest of the major into a new
  versioned directory and warns (but still runs) if that is still too old or the download fails.
- GUI: a "Minimum Java version" text field and a "Java update policy" selector next to the Java
  version selector, validated with the same rules.

## Compatibility

| Client | package.json with the new fields | package.json without them |
|---|---|---|
| Old launcher | Fields ignored: behaves exactly as today | Unchanged |
| New launcher | Minimum / policy enforced | Exactly today's behavior |
| Old jDeploy CLI | Fields passed through unchanged on publish | Unchanged |
| Old installer, jdeploy.com | Ignored | Unchanged |

## Implementation notes (refinements agreed during implementation)

- **Invalid fields at launch time.** The CLI rejects bad values when packaging. If a launcher still
  receives an invalid `minJavaVersion`, a major mismatch, or an unknown `javaUpdatePolicy`, it logs a
  warning and treats the field as absent (`minimum`). It never fails a launch over it.
- **Background mode** (`--jdeploy:background`) only selects among installed runtimes and never
  downloads, consistent with its existing "no update check" rule. Command mode is the same.
- **Bundled macOS runtime precedence.** If the bundled `Contents/jre` satisfies the minimum, it is used
  even when a newer shared runtime exists (today's precedence). Only a bundled runtime below the
  minimum, or of unknown version, falls through to the shared cache.
- **Version probe before downloading.** Before downloading, the launcher asks the provider which version
  is the latest of the major, using its metadata endpoint (no archive download). Examples: Zulu
  `bundles/latest/?…` gives `java_version`; Adoptium `assets/latest/<major>/hotspot` and Liberica
  `releases` give the version; for JBR it reads the release tag. It downloads only when that version
  satisfies the minimum (or, for `latest-patch-on-app-update`, is newer than the best installed one).
  If a probe is unavailable, it falls back to download-and-compare, at most once per process.
- **Unattainable minimum.** When a probe found that the latest available build is below the minimum,
  the launcher records it in `<basedir>.latest-check` and skips the network for 6 hours, only warning.
  Otherwise it checks on every launch.
- **Lock timeout:** 5 minutes.
- **jDeploy bundler cache** stores archives rather than extracted folders, so versioned bundler entries
  are archives (`jre27fx-27.0.1.1.zip`), staged under a unique `.staging-*` name in the same folder
  and renamed into place. The bundler and the `jdeploy.js` shim do not use the launcher's lock file.
- **Legacy Java 8 forms** accepted in `minJavaVersion`: only `1.8.0`, `1.8.0_NNN` and `8uNNN`
  (with a major of 8). Runtime `release` versions are parsed leniently, including `1.8` and `1.N`.
- The `jdeploy.js` shim still honours `JDEPLOY_JAVA_HOME_OVERRIDE` below the minimum (with a warning),
  because it is an explicit user override.
