# Release Process Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A manually dispatched GitHub workflow that builds libarcadedb on a given upstream ArcadeDB release and publishes
a GitHub Release with per-platform archives, a CycloneDX SBOM and `SHA256SUMS`.

**Architecture:** Three small bash scripts do the work that can be tested locally (validate the version, set the version,
package an archive). A composite action holds the native build and checks, shared by `nightly.yml` and the new
`release.yml`. `release.yml` has three jobs: resolve → build (matrix) → publish. Nothing is pushed until every build leg passes.

**Tech Stack:** GitHub Actions, bash, `gh` CLI, Maven with `org.cyclonedx:cyclonedx-maven-plugin`, GraalVM CE 25.4.4.1.1.

**Spec:** `docs/superpowers/specs/2026-12-10-release-process-design.md`

## Global Constraints

- The version is the engine version: libarcadedb `X` is built on `com.arcadedb:arcadedb-engine:X`. Bare tags (`26.12.1`, no `v`).
- Upstream: `ArcadeData/arcadedb`, a published, non-draft, non-prerelease release. Empty input means its latest release.
- Platforms: Linux x64 (`ubuntu-latest`) and macOS arm64 (`macos-15`) only.
- Asset names: `libarcadedb-<version>-linux-x86_64.tar.gz`, `libarcadedb-<version>-macos-arm64.tar.gz`,
  `libarcadedb-<version>.cdx.json`, `SHA256SUMS`.
- Archive contents: `lib/libarcadedb.{so,dylib}`, `lib/libarcadedb_core.{so,dylib}`, `include/arcadedb.h`, `LICENSE`, `NOTICE`, the SBOM.
- No signing, attestations, registries or automatic trigger. GraalVM CE only.
- Every new file starts with an `SPDX-License-Identifier: Apache-2.0` comment (repository convention).
- Scripts: `#!/usr/bin/env bash`, `set -euo pipefail`, clean under `shellcheck`. Workflows clean under `actionlint`.

## Review Focus

1. Upstream has released but Maven Central hasn't synced yet: the resolve job fails with a message that says to retry later, and pushes nothing (Task 1 test `central_missing`).
2. Re-running for a version that's already released: it fails in resolve, before any build (Task 1 test `already_released`).
3. `main` moves while the build runs: the publish push is rejected as non-fast-forward, and no tag or release is left behind (Task 5: the tag is pushed in the same atomic push as the commit).
4. The SBOM leaks test or provided dependencies (JUnit, the GraalVM SDK), or misses the engine: Task 3 asserts both.
5. An archive is missing the core library, so the shim fails to load next to it: Task 2 checks that both libraries are present and that the shim loads from the extracted directory.

---

### Task 1: `scripts/release-check.sh`: resolve and validate the version

**Files:**
- Create: `scripts/release-check.sh`
- Test: `tests/release/test-release-check.sh`

**Interfaces:**
- Produces: `scripts/release-check.sh [VERSION]`. On success it prints the resolved version alone on stdout and exits 0.
  On failure it writes one line naming the reason to stderr and exits 1. It reads `GH_TOKEN` through `gh`. The
  overrides `UPSTREAM_REPO` (default `ArcadeData/arcadedb`), `SELF_REPO` (default `ArcadeData/libarcadedb`) and
  `CENTRAL_BASE` (default `https://repo1.maven.org/maven2`) exist so the tests can point it elsewhere.

- [ ] **Step 1: Write the failing tests** in `tests/release/test-release-check.sh`, a plain bash runner that prints `ok <name>` / `FAIL <name>` and exits non-zero on any failure:
  - `latest`: no argument prints the value of `gh api repos/ArcadeData/arcadedb/releases/latest --jq .tag_name`.
  - `explicit`: `26.12.1` prints `26.12.1` (as long as libarcadedb has no `26.12.1` release; otherwise use `SELF_REPO=ArcadeData/arcadedb-python`).
  - `no_upstream_release`: `99.0.0` exits 1, and stderr contains `no release 99.0.0`.
  - `snapshot`: `26.12.1-SNAPSHOT` exits 1 (no release by that name).
  - `central_missing`: `CENTRAL_BASE=https://example.invalid` with `26.12.1` exits 1, and stderr contains `not on Maven Central yet, retry later`.
  - `already_released`: `SELF_REPO=ArcadeData/arcadedb` with `26.12.1` exits 1, and stderr contains `already released`.
- [ ] **Step 2: Run** `bash tests/release/test-release-check.sh`. Expected: FAIL (the script doesn't exist).
- [ ] **Step 3: Implement.** Checks run in this order: upstream release (`gh api repos/$UPSTREAM_REPO/releases/tags/$v`, rejecting it if `.draft` or `.prerelease` is true); then Central (`curl -sfI $CENTRAL_BASE/com/arcadedb/arcadedb-engine/$v/arcadedb-engine-$v.pom`); then self (a tag or release named `$v` in `$SELF_REPO` → "already released"). Check both the tag (`gh api repos/$SELF_REPO/git/ref/tags/$v`) and the release.
- [ ] **Step 4: Run** the tests and `shellcheck scripts/release-check.sh tests/release/test-release-check.sh`. Expected: every test `ok`, and shellcheck silent.
- [ ] **Step 5: Commit** `feat(release): validate the release version against upstream and Maven Central`.

### Task 2: `scripts/set-version.sh` and `scripts/package-release.sh`

**Files:**
- Create: `scripts/set-version.sh`, `scripts/package-release.sh`
- Test: `tests/release/test-set-version.sh`, `tests/release/test-package-release.sh`

**Interfaces:**
- Produces: `scripts/set-version.sh VERSION [ROOT]` (ROOT defaults to the repository). It sets the project `<version>`
  in `pom.xml` (the first `<version>` under `<project>`, not a dependency's), the `<arcadedb.version>` property, and the
  first entry of the `engine:` matrix list in `.github/workflows/nightly.yml`, keeping the `-SNAPSHOT` entry. It is
  idempotent. It uses `sed`, portable across GNU and BSD (`sed -i.bak … && rm *.bak`), so Maven isn't needed.
- Produces: `scripts/package-release.sh VERSION LIBDIR SBOM OUTDIR`. It writes
  `OUTDIR/libarcadedb-VERSION-PLATFORM.tar.gz`, where PLATFORM is `linux-x86_64` or `macos-arm64` (from `uname -sm`,
  any other value is an error). The archive has one top-level directory, `libarcadedb-VERSION-PLATFORM/`, holding
  `lib/` (both libraries for the platform's extension), `include/arcadedb.h`, `LICENSE`, `NOTICE` and the SBOM under
  its own file name. It prints the archive path.

- [ ] **Step 1: Write the failing tests.**
  - `test-set-version.sh` copies `pom.xml` and `.github/workflows/nightly.yml` into a `mktemp -d` ROOT and runs `set-version.sh 26.12.1 $ROOT`. It asserts that `mvn -q -f $ROOT/pom.xml help:evaluate -Dexpression=project.version -DforceStdout` prints `26.12.1`, that `-Dexpression=arcadedb.version` prints `26.12.1`, and that the nightly line reads `engine: ["26.12.1", "26.12.1-SNAPSHOT"]`. A second run leaves `diff` empty (idempotent). Neither dependency `<version>` nor `${...}` reference changes (diff the files before and after: only those three lines differ).
  - `test-package-release.sh` builds a fake LIBDIR holding `libarcadedb.$EXT` and `libarcadedb_core.$EXT` (empty files) plus a fake SBOM. It runs the script and asserts that `tar tzf` lists exactly the expected paths. A second case leaves out `libarcadedb_core.$EXT` and expects exit 1 with `missing libarcadedb_core` on stderr.
- [ ] **Step 2: Run** both tests. Expected: FAIL.
- [ ] **Step 3: Implement** both scripts.
- [ ] **Step 4: Run** both tests, then a real check on this Mac: `scripts/package-release.sh 0.0.0-test target/lib <any json> /tmp/x` (the dylibs are in `target/lib`). Extract the archive, then compile and run `tests/c/smoke.c` against the extracted `lib/`, the same way `scripts/run-c-smoke.sh` does but with the library path pointing at the extracted directory. Expected: the smoke test passes, which proves the shim finds the core next to itself after packaging. Then run shellcheck clean.
- [ ] **Step 5: Commit** `feat(release): scripts to set the release version and package a platform archive`.

### Task 3: CycloneDX SBOM in the Maven build

**Files:**
- Modify: `pom.xml` (`<build><plugins>`)
- Test: `tests/release/test-sbom.sh`

**Interfaces:**
- Produces: `mvn package` (and therefore `scripts/build-native.sh`) writes `target/libarcadedb-${project.version}.cdx.json`.

- [ ] **Step 1: Write the failing test** `test-sbom.sh`. It runs `mvn -B -q -DskipTests package` and asserts with `jq` on `target/libarcadedb-$(project.version).cdx.json`:
  - `.bomFormat == "CycloneDX"`;
  - `.metadata.component.name == "libarcadedb"`, its `.version` equals the project version, and its license id is `Apache-2.0`;
  - `.components` contains `arcadedb-engine` at `${arcadedb.version}`;
  - it contains no `junit-jupiter`, `assertj-core` or `org.graalvm.sdk:nativeimage`.
- [ ] **Step 2: Run** it. Expected: FAIL (no file).
- [ ] **Step 3: Add** `org.cyclonedx:cyclonedx-maven-plugin`, pinned to the latest 2.x on Central. Use goal `makeBom` at phase `package`, with `outputFormat=json` and `outputName=libarcadedb-${project.version}.cdx`. Turn off the provided, test and system scopes (`includeProvidedScope`, `includeTestScope`, `includeSystemScope` false); compile and runtime stay on. Add `<url>` and `<scm>` for the repository to the pom so the metadata carries the repository URL.
- [ ] **Step 4: Run** the test and `mvn -B verify`. Expected: PASS, and the existing tests are still green.
- [ ] **Step 5: Commit** `build: generate a CycloneDX SBOM of what the native image compiles in`.

### Task 4: composite action `native-verify`, adopted by `nightly.yml`

**Files:**
- Create: `.github/actions/native-verify/action.yml`
- Modify: `.github/workflows/nightly.yml`

**Interfaces:**
- Produces: `uses: ./.github/actions/native-verify` with input `maven-args` (string, default empty, passed to
  `scripts/build-native.sh target/lib`). It contains, in nightly's order: builder heap (Linux / macOS), valgrind (Linux),
  `./.github/actions/setup-graalvm`, setup-go, rust toolchain, the m2 cache, the native build, the build-log upload on
  failure (artifact name `native-build-log-${{ runner.os }}-${{ github.job }}`), the export check, the C smoke test,
  the C demo, the leak check, the Go demo, the Rust FFI check and the Rust demo. Leave `actions/checkout` to the caller.

- [ ] **Step 1: Move** nightly's steps after checkout into the action, and make the nightly job `checkout` + `native-verify` with `maven-args: -Darcadedb.version=${{ matrix.engine }}`. Leave `ci.yml` untouched.
- [ ] **Step 2: Run** `actionlint`. Expected: clean.
- [ ] **Step 3: Push the branch and run** `gh workflow run nightly.yml --ref release-process`, then `gh run watch`. Expected: all four legs green, the same as the last nightly on `main`.
- [ ] **Step 4: Commit** `ci: share the native build and checks as a composite action` (before step 3, so the dispatch runs it).

### Task 5: `.github/workflows/release.yml`

**Files:**
- Create: `.github/workflows/release.yml`
- Modify: `README.md` (a short "Releases" section: what a release contains, and how to cut one)

**Interfaces:**
- Consumes: Task 1 `release-check.sh`, Task 2 `set-version.sh` / `package-release.sh`, Task 3 SBOM path, Task 4 `native-verify`.
- Produces: `workflow_dispatch` with inputs `engine_version` (string, optional) and `dry_run` (boolean, default `false`; my call, see below).

- [ ] **Step 1: Write the workflow.** Top-level `permissions: contents: read`, and `concurrency: release` (no cancel).
  - `resolve` (ubuntu-latest): checkout; `GH_TOKEN: ${{ github.token }}`; run `release-check.sh "${{ inputs.engine_version }}"`. Outputs: `version`, and `sha` (= `github.sha`, the `main` commit being released). Fail unless `github.ref == 'refs/heads/main'`, except when `dry_run`.
  - `build` (needs resolve; matrix `ubuntu-latest`, `macos-15`; `timeout-minutes: 120`): checkout `needs.resolve.outputs.sha`; `set-version.sh $version`; `native-verify` (no extra maven args: the pom now pins the version); `package-release.sh $version target/lib target/libarcadedb-$version.cdx.json dist`; upload `dist/*` plus (Linux leg only) the SBOM as artifact `release-<os>`.
  - `publish` (needs [resolve, build]; ubuntu-latest; `permissions: contents: write`; `if: ${{ !inputs.dry_run }}`): checkout the sha with full history; download the artifacts into `dist/`; `sha256sum` every file into `dist/SHA256SUMS` (bare file names); `set-version.sh $version`; commit as `github-actions[bot] <41898282+github-actions[bot]@users.noreply.github.com>` with message `release: $version`; `git tag $version`; `git push --atomic origin HEAD:main $version`; then `gh release create $version dist/* --title "libarcadedb $version" --generate-notes --notes "Built on [ArcadeDB $version](https://github.com/ArcadeData/arcadedb/releases/tag/$version)."`.
- [ ] **Step 2: Run** `actionlint`. Expected: clean.
- [ ] **Step 3: Dry run.** Commit, push the branch, and run `gh workflow run release.yml --ref release-process -f engine_version=26.12.1 -f dry_run=true`. (A dispatch on a branch needs the workflow on `main` first. If GitHub refuses, merge this task's PR with `dry_run` as the only path that has been tried, then dry-run from `main`.) Expected: resolve and both build legs green and `publish` skipped. Download the artifacts and check the archive listings and the SBOM by hand.
- [ ] **Step 4: Write** the README section, then commit `ci: release workflow publishing GitHub Releases with an SBOM`.

The first real release (`dry_run=false` on `main`) is the maintainer's to run, not part of this plan.

---

**My calls beyond the spec:**
- a `dry_run` input, because otherwise the only way to test the workflow is to publish a real release;
- one atomic push of the commit and the tag, so if `main` moved the push fails cleanly;
- a composite action shared with nightly; `ci.yml` stays as it is.
