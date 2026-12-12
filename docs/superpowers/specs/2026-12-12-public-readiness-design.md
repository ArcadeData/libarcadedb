# Public readiness, Linux arm64 and Windows x64

## Intent

The repository became public. People should be able to embed ArcadeDB from a downloaded release on any mainstream
platform without building it, report problems and security issues through a clear channel, and contribute without
being able to damage `main` or a release by accident. Contributions are welcome but secondary to release users.

## Goals

1. `main` and the release process are protected.
2. Releases for Linux x86_64, Linux arm64, macOS arm64 and Windows x64, each checked by the same tests.
3. A user can go from a release download to a running first program by following the README.
4. The usual community files exist and GitHub's community profile is complete.

## Non-goals

- macOS x86_64, Windows arm64, musl/Alpine.
- Published language bindings or package-manager packages (Maven, crates.io, Go module, Homebrew, vcpkg).
- Supporting macOS older than 15.0 (what release 26.12.1 requires); the README states it.
- Lowering the CPU level: each platform keeps GraalVM's default and the README states it. This likely excludes
  Raspberry Pi 4 on arm64.
- macOS notarization and Windows code signing (no certificate is known to exist; the workaround is documented).
- Rewriting git history.

## Anti-goals

- A release that is missing a platform. A failing platform blocks the whole release.
- A platform that ships without running the C smoke test and demos on it.
- A change to the public ABI or to `include/arcadedb.h` semantics. The ABI version stays 1.

## Constraints

- Built with GraalVM CE 25.4.4.1.1, which publishes linux-x64, linux-aarch64, macos-aarch64 and windows-x64 archives.
- The release version equals the engine version. Release `26.12.1` already exists; new platforms appear in the next one.
- The release workflow commits and pushes to `main`.

## Delivery

One implementation plan per part, in this order.

### Part 1: safety

- Ruleset on `main`: pull request required with no approval required (either admin may merge their own), CI status checks required, no force push, no deletion.
- Release push past the ruleset: GitHub's built-in `GITHUB_TOKEN` cannot be a bypass actor, so the publish job pushes
  with a write deploy key, which is listed as the bypass actor. The key is a secret of a `release` environment limited
  to `main`. A repository admin creates the key and the secret.
- Actions settings: default token read-only, Actions may not approve pull requests, workflows from outside
  contributors need approval every time.
- Enable private vulnerability reporting and add `SECURITY.md` pointing to it. Supported: the latest release only.
- Pin every third-party and GitHub action to a commit SHA with a version comment (Dependabot keeps them current).
- Scan the full git history for secrets once. A finding means rotating that secret.
- Turn on delete-branch-on-merge.
- Protect release tags from deletion and moves.
- The native build can fail on a GraalVM compiler timeout (seen on pull request #9's push run, while the same commit
  passed in the pull request run). Before it becomes a required check: raise that timeout and retry the build once.
- Verify the release push with a manually run job that pushes an empty `[skip ci]` commit to `main` using the deploy key.
  A dry run never reaches the publish job.

Repository settings are changed with `gh api` by someone with admin rights, after confirmation, and are not code.

### Part 2: Linux arm64

- Runner: GitHub's hosted arm64 Ubuntu runner.
- `setup-graalvm` gets the linux-aarch64 archive and its sha256.
- `package-release.sh`, `check-dist.sh`, their tests and the release and nightly matrices get `linux-aarch64`.
- 64K memory pages: build the arm64 image with a 64K page size setting (`-H:PageSize=65536`) so it loads on both 4K and
  64K kernels. If GraalVM CE rejects the setting, document 4K-only.
- Both Linux builds move to the oldest hosted Ubuntu runner available (22.04 today) to lower the required glibc. A check
  reports the highest `GLIBC_` symbol version the libraries need and fails when it rises; the README states it.

### Part 3: Windows x64

Decided: the C shim is built with MSVC, the compiler GraalVM uses for the engine.

- **First step, a throwaway spike:** a CI job on a branch that builds the image on a Windows runner and opens a
  database. If the engine does not build or run on Windows, stop and report before porting anything. Part 4 then goes
  ahead for three platforms and releases ship without Windows.
- Outputs: `libarcadedb.dll`, `libarcadedb_core.dll` and the import library `libarcadedb.lib`. The DLLs sit in one
  directory, which replaces the rpath used elsewhere.
- `shim.c`: a small platform branch for one-time initialization (`InitOnceExecuteOnce` for `pthread_once`), atomics and
  `strdup`. No behavior change on other platforms.
- Exports: a module definition file generated from the header at build time. `check-exports.sh` uses `dumpbin`.
- Memory: strings allocated in one DLL are freed in the other, so both must use the same dynamic C runtime. The smoke
  test covers it.
- Tests and C demo: replace `pthread`, `mkdtemp` and `unistd.h` through one small portability header.
- Go demo: cgo on Windows uses MinGW. It must build and run against the MSVC-built DLL; if that needs a generated MinGW
  import library, the script generates it and the README says how.
- Rust demo: links the `.lib`; `build.rs` drops the rpath argument on Windows.
- Scripts run under Git Bash on the runner; only the compile and link commands differ.
- No leak check on Windows.
- Release archive: `libarcadedb-<version>-windows-x86_64.zip`, holding `bin/` (DLLs), `lib/` (import library),
  `include/`, `LICENSE`, `NOTICE` and the SBOM.
- Line endings: add `.gitattributes` keeping shell scripts and the header LF.

CI for parts 2 and 3: `ci.yml` uses the `native-verify` action instead of repeating its steps, and pull requests run
all four platforms (hosted runners are free for public repositories).

### Part 4: documentation and polish

- README: download, verify checksum, link and run a first program in C for each platform; a table of supported
  platforms with minimum OS, glibc and CPU level; the macOS quarantine workaround; CI, release and license badges.
- `CONTRIBUTING.md` (build, test, commit and pull request conventions, following upstream ArcadeDB),
  `CODE_OF_CONDUCT.md` (Contributor Covenant, reports to info@arcadedb.com), issue forms for bugs and features, pull request template.
- Versions: the `nativeimage` SDK in `pom.xml`, the workflows, `build-native.sh`, README and examples README all name
  one GraalVM release; Dependabot ignores the SDK so it moves together with the distribution.
- Make the examples runnable against an unpacked release, not only `target/lib`.
- Repository topics and homepage; turn off wiki and projects.
- Keep `docs/superpowers/`; replace the local filesystem path in the 2026-11-13 plan.

## Testing

Each platform runs, on pull requests, nightly and at release: export check, C smoke test, C, Go and Rust demos.
Release script changes are covered in `tests/release/`. A release `dry_run` with all four platforms must pass before
part 3 is done. Protection settings are verified by reading them back, and a dry attempt to push directly to `main`
must be rejected.

## Approaches

Windows shim compiler:

- **MSVC (chosen):** one Windows toolchain and a standard `.dll`/`.lib`; costs a threading branch, ported tests and an
  export list.
- MinGW: less C change and matches cgo; two toolchains in one build and MSVC users need a separate import library.

Order: safety first because the repository is exposed now; documentation last so it describes four platforms once.

## Left to the builder

Exact workflow layout, the form of the portability header, the wording of community files, and how the glibc check is
written.
