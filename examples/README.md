# libarcadedb examples

Each demo runs the same script against a fresh temporary database: schema in SQL, typed params in Cypher, queries walked
by value kind, record and nested value printing, and the classified error JSON for a parse error and a duplicate key.
Each exits non-zero on any failed check.

## Get the library

Every runner takes an optional library directory. Pass the `lib/` directory of an unpacked
[release](https://github.com/ArcadeData/libarcadedb/releases):

```bash
examples/c/run.sh /path/to/libarcadedb-<version>-<platform>/lib
```

Or build the library into `target/lib`, the default, with GraalVM CE 25.4.4.1.1:

```bash
export GRAALVM_HOME=/path/to/graalvm-ce-25.4.4.1.1   # on macOS, the Contents/Home directory
scripts/build-native.sh
```

`libarcadedb` is the C shim and `libarcadedb_core` the native image; see the top-level README. On Windows run the runners
in Git Bash from an x64 Visual Studio developer environment.

## C

```bash
examples/c/run.sh              # builds examples/c/demo.c with warnings as errors, runs it
LEAK_CHECK=1 examples/c/run.sh # under valgrind (Linux) or leaks (macOS); fails on a definite leak. Not on Windows.
```

On macOS `leaks` can only scan a process that carries the `get-task-allow` entitlement; without it the run still
passes but the scan is limited to read-only memory.

## Go

```bash
examples/go/run.sh   # go test ./... (header copy check), then go run . (raw cgo calls)
```

The demo links `target/lib` through cgo and embeds an rpath to it, so `cd examples/go && go run .` also works without
`DYLD_LIBRARY_PATH`. On Windows there is no rpath: `target/lib` has to be on `PATH`, which `run.sh` does.
`examples/go/include/arcadedb.h` is a byte copy of `include/arcadedb.h`; `go test` fails when they differ.

## Rust

```bash
examples/rust/run.sh   # checks ffi.rs against the header, then cargo run --release
```

`examples/rust/src/ffi.rs` declares every header function by hand (no bindgen, no dependencies);
`scripts/check-rust-ffi.sh` fails when its set of `arcadedb_*` names differs from `include/arcadedb.h`. `build.rs` links
`target/lib`, or the directory in `ARCADEDB_LIB_DIR`. Outside Windows it embeds an rpath to it, so
`cd examples/rust && cargo run --release` also works without `DYLD_LIBRARY_PATH`; on Windows the DLLs have to be on
`PATH`, which `run.sh` does.
