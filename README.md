# libarcadedb

[![CI](https://github.com/ArcadeData/libarcadedb/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/ArcadeData/libarcadedb/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/ArcadeData/libarcadedb)](https://github.com/ArcadeData/libarcadedb/releases/latest)
[![License](https://img.shields.io/github/license/ArcadeData/libarcadedb)](LICENSE)

libarcadedb is the ArcadeDB engine compiled as a GraalVM native shared library with a typed C ABI, so any language with a C FFI can embed ArcadeDB without a JVM.

The API and its ownership, threading, error and shutdown contracts are in [`include/arcadedb.h`](include/arcadedb.h).

For `arcadedb_params_put_datetime`, pass the nanoseconds within the second (0 to 999999999) for local, offset, and zoned values.

## Quickstart

Download a release, then compile and run the C demo against it. No JVM and no build of the engine are needed.
Linux arm64 and Windows archives start with the release after 26.12.1.

Linux and macOS:

```bash
VERSION=$(curl -fsSLI -o /dev/null -w '%{url_effective}' https://github.com/ArcadeData/libarcadedb/releases/latest | sed 's|.*/||')
PLATFORM=linux-x86_64   # or linux-aarch64, macos-arm64
BASE=https://github.com/ArcadeData/libarcadedb/releases/download/$VERSION
curl -fLO "$BASE/libarcadedb-$VERSION-$PLATFORM.tar.gz"
curl -fLO "$BASE/SHA256SUMS"
# on macOS, write shasum -a 256 in place of sha256sum (keep the &&)
sha256sum --ignore-missing -c SHA256SUMS &&
  tar -xzf "libarcadedb-$VERSION-$PLATFORM.tar.gz"

git clone --depth 1 --branch "$VERSION" https://github.com/ArcadeData/libarcadedb.git
DIR=$PWD/libarcadedb-$VERSION-$PLATFORM
cc -std=c11 -I"$DIR/include" libarcadedb/examples/c/demo.c -L"$DIR/lib" -larcadedb -pthread -Wl,-rpath,"$DIR/lib" -o demo
./demo
```

On macOS an archive downloaded with a browser is quarantined, and the libraries are not notarized. Remove the quarantine
from the unpacked directory: `xattr -dr com.apple.quarantine libarcadedb-<version>-macos-arm64`.

Windows, in an "x64 Native Tools Command Prompt" of Visual Studio. Replace `X.Y.Z` with the version on the
[latest release](https://github.com/ArcadeData/libarcadedb/releases/latest), and check that the two hashes printed match:

```bat
set VERSION=X.Y.Z
curl -fLO https://github.com/ArcadeData/libarcadedb/releases/download/%VERSION%/libarcadedb-%VERSION%-windows-x86_64.zip
curl -fLO https://github.com/ArcadeData/libarcadedb/releases/download/%VERSION%/SHA256SUMS
certutil -hashfile libarcadedb-%VERSION%-windows-x86_64.zip SHA256
findstr windows-x86_64.zip SHA256SUMS
tar -xf libarcadedb-%VERSION%-windows-x86_64.zip
git clone --depth 1 --branch %VERSION% https://github.com/ArcadeData/libarcadedb.git
set DIR=%CD%\libarcadedb-%VERSION%-windows-x86_64
cl -std:c11 -MD -D_CRT_SECURE_NO_WARNINGS -I"%DIR%\include" libarcadedb\examples\c\demo.c -link "%DIR%\lib\libarcadedb.lib"
set PATH=%DIR%\bin;%PATH%
demo.exe
```

Go and Rust: see [`examples/`](examples/README.md).

## Supported platforms

| Platform | Release archive | Needs |
|---|---|---|
| Linux x86_64 | `linux-x86_64.tar.gz` | glibc 2.34 or newer (Ubuntu 22.04, RHEL 9); an x86-64-v3 CPU (AVX2) |
| Linux arm64 | `linux-aarch64.tar.gz` | glibc 2.34 or newer; an ARMv8.1-A CPU (a Raspberry Pi 4 is likely too old) |
| macOS arm64 | `macos-arm64.tar.gz` | macOS 15.0 or newer |
| Windows x64 | `windows-x86_64.zip` | an x86-64-v3 CPU (AVX2); the latest Microsoft Visual C++ v14 Redistributable (x64) |

Not supported: macOS on Intel, Windows on arm64, and Linux distributions without glibc (Alpine and other musl systems).

The arm64 Linux image is built for 64K memory pages so that it also loads on 4K kernels; only 4K kernels are tested.

## Build

```bash
mvn verify                                       # JVM build and tests
mvn -Darcadedb.version=26.12.1-SNAPSHOT verify   # against a snapshot engine

export GRAALVM_HOME=/path/to/graalvm-ce-25.4.4.1.1   # on macOS, the Contents/Home directory
scripts/build-native.sh                          # native library into target/lib (tens of minutes)
scripts/check-exports.sh                         # every function of the header is exported
scripts/run-c-smoke.sh                           # C smoke test against target/lib
```

On Windows run these in Git Bash from an x64 Visual Studio 2022 (17.5 or newer) developer environment, which provides `cl`.

`scripts/build-native.sh [OUTDIR] [maven arguments]` passes extra arguments to Maven (for example
`-Darcadedb.version=26.12.1-SNAPSHOT`); `XMX` sets the builder heap (default `14g`; 8g ran out of memory with 12 compiler threads) and `NATIVE_IMAGE_OPTIONS` is passed on.

## Releases

Each release is built on an ArcadeDB engine release and carries its version: libarcadedb `26.12.1` is the engine
`26.12.1`. The ABI has its own version, `arcadedb_abi_version()`. A [GitHub Release](https://github.com/ArcadeData/libarcadedb/releases) holds:

| Asset | Contents |
|---|---|
| `libarcadedb-<version>-linux-x86_64.tar.gz`, `libarcadedb-<version>-linux-aarch64.tar.gz`, `libarcadedb-<version>-macos-arm64.tar.gz`, `libarcadedb-<version>-windows-x86_64.zip` | `lib/` (both libraries; on Windows `bin/` holds the two DLLs and `lib/` the import library), `include/arcadedb.h`, `LICENSE`, `NOTICE`, the SBOM |
| `libarcadedb-<version>.cdx.json` | CycloneDX SBOM: the engine and every Java dependency compiled into the native image |
| `SHA256SUMS` | SHA-256 of every other asset (`sha256sum --ignore-missing -c SHA256SUMS`) |

To cut a release once upstream has tagged one: Actions → Release → Run workflow on `main`, with the upstream tag (empty
means the latest upstream release). The workflow checks that the upstream release exists, that `arcadedb-engine` is on
Maven Central and that the version isn't released yet. It builds and checks every platform, then commits the version to
`pom.xml`, tags it and publishes the release. `dry_run` stops before anything is pushed. `mvn package` writes the SBOM
to `target/libarcadedb-<version>.cdx.json`; the release scripts are tested by `tests/release/test-*.sh`.

The publish job pushes to the protected `main` branch with a write deploy key, stored as the `RELEASE_DEPLOY_KEY`
secret of the `release` environment (limited to `main`). The "Release push check" workflow verifies that key by pushing
an empty commit.

## Library layout

The build produces two libraries in `target/lib`; ship and load them together, from the same directory:

| File | Contents |
|---|---|
| `libarcadedb.{so,dylib}` | The public `arcadedb_*` API (`src/main/c/shim.c`). Link against this one (`-larcadedb`). |
| `libarcadedb_core.{so,dylib}` | The GraalVM native image: the engine and the internal `arcadedb__raw_*` entry points. |

On Windows the files are `libarcadedb.dll`, `libarcadedb_core.dll` and the import library `libarcadedb.lib` (link against
it). Windows has no rpath: keep both DLLs next to your program, or in a directory on `PATH`.

The shim hides the GraalVM isolate: it creates one isolate per process on first use and attaches each calling thread.
Design spec section 5.3 prefers linking the shim into the image itself, as one library. That route is not available:
native-image hands the linker an export list of exactly the image's `@CEntryPoint` symbols (`-exported_symbols_list` on
macOS, a `--version-script` ending in `local: *` on Linux, see `CCLinkerInvocation` in the GraalVM 25.4.4.1.1 builder),
so shim symbols linked into the image would be hidden. The build therefore takes the spec's fallback: `libarcadedb` is
the shim, depending on `libarcadedb_core`, and finds it next to itself (`@loader_path` rpath and `@rpath` install names
on macOS, `$ORIGIN` rpath and sonames on Linux). The header and the public symbols are the same either way.

## Contributing and security

See [CONTRIBUTING.md](CONTRIBUTING.md) and the [code of conduct](CODE_OF_CONDUCT.md). Report vulnerabilities privately,
as described in [SECURITY.md](SECURITY.md), not in an issue.

## Reachability metadata

`src/main/resources/META-INF/native-image/com.arcadedb/libarcadedb/reachability-metadata.json` is recorded by GraalVM's
tracing agent over the JVM tests: `GRAALVM_HOME=... mvn -Ptrace verify` (see the `trace` profile in `pom.xml`).
