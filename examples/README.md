# libarcadedb examples

Each demo runs the same script against a fresh temporary database: schema in SQL, typed params in Cypher, queries walked
by value kind, record and nested value printing, and the classified error JSON for a parse error and a duplicate key.
Each exits non-zero on any failed check.

## Build the library

```bash
export GRAALVM_HOME=/path/to/graalvm-community-jdk-25
scripts/build-native.sh
```

This produces `target/lib` (`libarcadedb` the C shim and `libarcadedb_core` the native image; see the top-level README).

## C

```bash
examples/c/run.sh              # builds examples/c/demo.c with -Werror, runs it
LEAK_CHECK=1 examples/c/run.sh # under valgrind (Linux) or leaks (macOS); fails on a definite leak
```

On macOS `leaks` can only scan a process that carries the `get-task-allow` entitlement; without it the run still
passes but the scan is limited to read-only memory.

## Go

```bash
examples/go/run.sh   # go test ./... (header copy check), then go run . (raw cgo calls)
```

The demo links `target/lib` through cgo and embeds an rpath to it, so `cd examples/go && go run .` also works without
`DYLD_LIBRARY_PATH`. `examples/go/include/arcadedb.h` is a byte copy of `include/arcadedb.h`; `go test` fails when they differ.

## Rust

```bash
examples/rust/run.sh   # checks ffi.rs against the header, then cargo run --release
```

`examples/rust/src/ffi.rs` declares every header function by hand (no bindgen, no dependencies);
`scripts/check-rust-ffi.sh` fails when its set of `arcadedb_*` names differs from `include/arcadedb.h`. `build.rs` links
`target/lib` and embeds an rpath to it, so `cd examples/rust && cargo run --release` also works without
`DYLD_LIBRARY_PATH`.
