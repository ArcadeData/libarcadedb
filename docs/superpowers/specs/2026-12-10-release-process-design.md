# libarcadedb release process: GitHub Releases with an SBOM

Status: design, approved
Date: 2026-12-10

## Intent

The repository is going public, and libarcadedb needs downloadable releases. Each release follows an ArcadeDB engine
release: once upstream has tagged a release (for example `26.12.1`), a maintainer clicks one button and gets a GitHub
Release of libarcadedb built on that engine, with prebuilt libraries for each platform and an SBOM.

## Goals, non-goals, anti-goals

Goals:

- A manually dispatched workflow that takes an upstream ArcadeDB tag and publishes a GitHub Release.
- libarcadedb's version is the engine version: libarcadedb `26.12.1` is built on `arcadedb-engine 26.12.1`.
- One archive per platform (Linux x64, macOS arm64), a CycloneDX SBOM, and a `SHA256SUMS` file.

Non-goals (now):

- Signing of any kind: macOS code signing and notarization, Sigstore/cosign, GitHub artifact attestations.
- Package registries (crates.io, Go modules, Homebrew, Maven Central).
- Linux arm64 and Windows x64.
- Starting the release automatically when upstream releases. It stays a manual step.
- Library-only fix releases between engine releases. A fix waits for the next engine release.

Anti-goals:

- A tag or release whose build failed or did not pass the native checks. Nothing is pushed until both platforms pass.
- An SBOM that leaves out what is compiled into the native image. Scanners cannot see inside the image, so the SBOM is
  the only list of its contents users get.

## Approaches

| Approach | Trade-off | Outcome |
|---|---|---|
| Push a tag, version taken from the tag | Simplest; the pom is bumped by hand | Not chosen |
| **Manual dispatch with the upstream tag as input** | One click; CI pushes a commit and a tag to `main` | **Chosen** by the maintainer |
| release-please | Changelog from conventional commits; most moving parts | Not chosen |

SBOM tooling: the CycloneDX Maven plugin is the only option that fits. Syft and Trivy cannot see the dependencies inside a
native image, and native-image's `--enable-sbom` is an Oracle GraalVM feature, which the CE-only constraint rules out.

Versioning: libarcadedb uses the engine version (maintainer's decision) rather than its own semver. ABI compatibility is
reported separately by `arcadedb_abi_version()`.

## Design

### Workflow `.github/workflows/release.yml`

Trigger: `workflow_dispatch`, with input `engine_version` (an upstream tag such as `26.12.1`; empty means the latest
upstream release). Permissions: `contents: write`.

1. **Resolve and validate** (Linux). Resolve the version and check that:
   - `ArcadeData/arcadedb` has a published, non-prerelease release for that tag;
   - `com.arcadedb:arcadedb-engine:<version>` is on Maven Central (the release can be live before Central syncs, so the
     check fails with a clear "retry later" message);
   - libarcadedb has no tag or release with that name yet.
2. **Build and test** (matrix: `ubuntu-latest`, `macos-15`). Check out `main` and set the pom version and
   `arcadedb.version` to the release version in the working copy. Then run the same steps as `nightly.yml`: native
   build, exported-symbol check, C smoke test, C/Go/Rust demos, plus the leak check. Package and upload as a workflow
   artifact.
3. **Publish** (Linux, after both legs pass). Make the version commit on `main` (`release: 26.12.1`), tag it `26.12.1`
   (bare, the same as upstream), push both, and create the GitHub Release with the assets below.
   The release notes are GitHub's generated notes plus a link to the upstream release.

`main` has no branch protection today, so the default `GITHUB_TOKEN` can push. If protection is added later, the
workflow needs a GitHub App token or an exception for the bot.

### Version commit

- `<version>` in `pom.xml` and the `arcadedb.version` property both become the release version. There is no "next
  SNAPSHOT" bump, because the next engine version isn't known until upstream picks it.
- The released engine pin in `nightly.yml` (the first `engine` matrix entry, `"26.11.1"` today) moves to the release
  version. Updating the snapshot entry stays a manual step.

### Assets

- `libarcadedb-<version>-linux-x86_64.tar.gz` and `libarcadedb-<version>-macos-arm64.tar.gz`, each holding:
  `lib/libarcadedb.{so,dylib}`, `lib/libarcadedb_core.{so,dylib}`, `include/arcadedb.h`, `LICENSE`, `NOTICE`,
  and the SBOM.
- `libarcadedb-<version>.cdx.json`: the SBOM, also as its own asset.
- `SHA256SUMS` covering every other asset.

### SBOM

- `cyclonedx-maven-plugin` in `pom.xml`, JSON output, covering the compile and runtime scopes: the engine and its
  transitive dependencies, which is what native-image compiles into the image.
- The metadata component is libarcadedb itself, with its version, Apache-2.0 license and the repository URL.
- One SBOM per release: the Java dependency set is identical on both platforms.

## My calls (please check)

- Bare tags (`26.12.1`, no `v`), the same as upstream.
- Empty input means the latest upstream release.
- Build and test before pushing anything, so a failed build leaves no commit or tag behind.
- The leak check runs in the release build as well (it's slow on Linux under valgrind, but releases are rare).
- The SBOM lists the Maven dependencies only. The GraalVM CE runtime (Substrate VM) and the C shim aren't listed in it;
  adding them by hand is a possible follow-up.

## Left to the builder

- Plugin version and exact goal binding for CycloneDX; whether `versions:set` or `sed` changes the pom.
- How the build steps are shared between `nightly.yml` and `release.yml` (a composite action, or duplicated steps).
- Archive layout details beyond the list above (for example a top-level directory inside the tarball).
