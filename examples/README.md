# libarcadedb examples

Each demo creates a temporary database, defines a schema in SQL, and runs Cypher with typed parameters. It prints records, nested values, and JSON errors for a parse error and a duplicate key. Failed checks return a nonzero exit status.

## Run the C demo with a release

Use a fresh directory and the source tag matching the [release archive](https://github.com/ArcadeData/libarcadedb/releases/latest). Check [platform availability](../README.md#supported-platforms) first.

### Linux and macOS

```bash
VERSION=$(curl -fsSLI -o /dev/null -w '%{url_effective}' https://github.com/ArcadeData/libarcadedb/releases/latest | sed 's|.*/||')
PLATFORM=linux-x86_64   # or linux-aarch64, macos-arm64
BASE=https://github.com/ArcadeData/libarcadedb/releases/download/$VERSION
curl -fLO "$BASE/libarcadedb-$VERSION-$PLATFORM.tar.gz"
curl -fLO "$BASE/SHA256SUMS"
# On macOS, use shasum -a 256 instead of sha256sum.
sha256sum --ignore-missing -c SHA256SUMS &&
  tar -xzf "libarcadedb-$VERSION-$PLATFORM.tar.gz"

git clone --depth 1 --branch "$VERSION" https://github.com/ArcadeData/libarcadedb.git
DIR=$PWD/libarcadedb-$VERSION-$PLATFORM
cc -std=c11 -I"$DIR/include" libarcadedb/examples/c/demo.c -L"$DIR/lib" -larcadedb -pthread -Wl,-rpath,"$DIR/lib" -o demo
./demo
```

On macOS, if a browser quarantines the archive, run `xattr -dr com.apple.quarantine "$DIR"` on the verified directory before running the demo.

### Windows

Use the x64 Native Tools Command Prompt for Visual Studio. Set `VERSION` to the release tag. Compare the hashes from `certutil` and `findstr` and extract the archive only if they match.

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

## Run the examples from a checkout

Run the scripts from the repository root. By default they use `target/lib` after a [build with GraalVM CE 25.4.4.1.1](../README.md#build).

The C, Go, and Rust runners on `main` also accept a library directory. For an unpacked release, use its matching source tag and set `DIR` to the absolute path of the unpacked directory. At tag `26.12.1` only the C runner accepts this argument.

```bash
examples/c/run.sh "$DIR/lib"
```

On Windows run the scripts in Git Bash from an x64 Visual Studio developer environment. The runners add the DLL directory to `PATH`.

## C

```bash
examples/c/run.sh              # builds examples/c/demo.c with warnings as errors, runs it
LEAK_CHECK=1 examples/c/run.sh # use valgrind on Linux or leaks on macOS and fail on a definite leak
```

The macOS runner signs the demo with `get-task-allow` so `leaks` can inspect writable memory.

## Go

```bash
examples/go/run.sh   # go test ./... (header copy check), then go run . (raw cgo calls)
```

`go test` checks that [the Go header](go/include/arcadedb.h) matches [the public header](../include/arcadedb.h).

## Rust

```bash
examples/rust/run.sh   # checks ffi.rs against the header, then cargo run --release
```

[The Rust declarations](rust/src/ffi.rs) cover the C API. The [FFI check](../scripts/check-rust-ffi.sh) compares function names against the public header. The runner sets `ARCADEDB_LIB_DIR` for [the build script](rust/build.rs).
