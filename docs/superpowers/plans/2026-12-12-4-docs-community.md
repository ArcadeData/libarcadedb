# Documentation and Community Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A user can go from a release download to a running program, and contributors find the usual files.

**Architecture:** Examples accept a library directory, CI proves they run against an unpacked archive, then the README and
community files are written.

**Tech Stack:** Markdown, bash, GitHub issue forms.

**Spec:** `docs/superpowers/specs/2026-12-12-public-readiness-design.md` (part 4). Do plans 1-3 first; if the Windows spike
failed, leave Windows out everywhere.

## Global Constraints

- Code of conduct: Contributor Covenant, reports to `info@arcadedb.com`.
- Minimums: macOS 15.0; glibc 2.35; GraalVM default CPU level per platform (likely excludes Raspberry Pi 4).
- One GraalVM release everywhere: 25.4.4.1.1.
- Conventions follow upstream ArcadeDB: Apache-2.0 inbound, no CLA, SPDX header in new source files.

## Review Focus

- A user copies the quickstart commands verbatim: they work from a fresh directory.
- macOS download through a browser: the quarantine step is stated.
- A README version number going stale at the next release: use `VERSION=` once, not repeated literals.
- A vulnerability reporter opening an issue form: redirected to private reporting.
- Unsupported platform (macOS x86_64, musl): the README says so.

---

### Task 1: Examples run against a release

**Files:** Modify: `examples/{c,go,rust}/run.sh`, `examples/rust/build.rs`, `.github/actions/native-verify/action.yml`, `examples/README.md`

**Interfaces:** Produces: each `run.sh [LIBDIR]`, default `target/lib`; `build.rs` reads `ARCADEDB_LIB_DIR`.

- [ ] **Step 1: Failing check:** add a `native-verify` step that packages with `package-release.sh`, unpacks into
  `$RUNNER_TEMP`, hides `target/lib`, and runs all three demos with the unpacked library directory (`lib/`; `bin/` plus
  `lib/` on Windows).
- [ ] **Step 2:** Implement the argument: Go through `CGO_LDFLAGS` set by `run.sh` (drop the fixed `-L` from `main.go`), Rust
  through `ARCADEDB_LIB_DIR`.
- [ ] **Step 3:** The step passes in CI. Commit `examples: run against a release archive`.

### Task 2: One GraalVM version

**Files:** Modify: `pom.xml`, `.github/dependabot.yml`, `examples/README.md`, `README.md`.
Create: `tests/release/test-graalvm-version.sh`

- [ ] **Step 1: Failing test:** `graalvm.sdk.version` in `pom.xml`, the `graal-` tag in `setup-graalvm` and the version named in
  `build-native.sh`, `README.md` and `examples/README.md` are all equal.
- [ ] **Step 2:** Run → FAIL (`pom.xml` says 25.6.5.1).
- [ ] **Step 3:** Set 25.4.4.1.1 everywhere; Dependabot `ignore` for `org.graalvm.sdk:nativeimage`.
- [ ] **Step 4:** Test → `ok`; `mvn -B verify` passes. Commit `build: one GraalVM version`.

### Task 3: README

**Files:** Modify: `README.md`

- [ ] **Step 1:** Reorder: badges (CI, latest release, license), one-line description, Quickstart, Supported platforms, API
  contract link, then Build, Releases, Library layout, Reachability metadata.
- [ ] **Step 2:** Quickstart per platform: set `VERSION`, download archive and `SHA256SUMS`, verify, unpack, compile
  `examples/c/demo.c` (plus `portable.h`) against it, run. macOS: `xattr -dr com.apple.quarantine <dir>`.
- [ ] **Step 3:** Platforms table with the minimums from Global Constraints and the unsupported list from the spec.
- [ ] **Step 4:** Run the quickstart literally in an empty directory against the latest release on the dev machine → demo exits 0.
  Commit `docs: quickstart and supported platforms`.

### Task 4: Community files

**Files:** Create: `CONTRIBUTING.md`, `CODE_OF_CONDUCT.md`, `.github/ISSUE_TEMPLATE/{bug.yml,feature.yml,config.yml}`,
`.github/pull_request_template.md`

- [ ] **Step 1:** `CONTRIBUTING.md`: build and test commands, the release tests, conventional commit prefixes as in `git log`,
  PR flow, licence terms from Global Constraints, security → `SECURITY.md`.
- [ ] **Step 2:** `CODE_OF_CONDUCT.md`: Contributor Covenant 2.1 text with the contact address.
- [ ] **Step 3:** Bug form fields: libarcadedb version, platform, host language, reproduction, error JSON. `config.yml`: blank
  issues off, link to private vulnerability reporting. PR template: what, why, how tested.
- [ ] **Step 4:** Commit `docs: community files`.

### Task 5: Cleanup and repository page

**Files:** Modify: `docs/superpowers/plans/2026-11-13-libarcadedb.md`

- [ ] **Step 1:** Replace `/Users/frank/projects/arcade/arcadedb-python/native` with `ArcadeData/arcadedb-python`, `native/`.
  `git grep -n '/Users/'` → no matches outside this plan. Commit `docs: remove a local path`. Merge the pull request.
- [ ] **Step 2 (admin, confirm first):** `gh repo edit ArcadeData/libarcadedb --homepage https://arcadedb.com
  --add-topic arcadedb,database,graph-database,graalvm,native-image,ffi,embedded-database --enable-wiki=false --enable-projects=false`
- [ ] **Step 3:** `gh api repos/ArcadeData/libarcadedb/community/profile --jq .health_percentage` → 100 or the missing item named.
