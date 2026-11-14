# libarcadedb

libarcadedb is the ArcadeDB engine compiled as a GraalVM native shared library with a typed C ABI, so any language with a C FFI can embed ArcadeDB without a JVM.

The API and its ownership, threading, error and shutdown contracts are in [`include/arcadedb.h`](include/arcadedb.h).

## Build

```bash
mvn verify                                       # JVM build and tests
mvn -Darcadedb.version=26.12.1-SNAPSHOT verify   # against a snapshot engine

export GRAALVM_HOME=/path/to/graalvm-ce-25.4.4.1.1   # on macOS, the Contents/Home directory
scripts/build-native.sh                          # native library into target/lib (tens of minutes)
scripts/check-exports.sh                         # every function of the header is exported
scripts/run-c-smoke.sh                           # C smoke test against target/lib
```

`scripts/build-native.sh [OUTDIR] [maven arguments]` passes extra arguments to Maven (for example
`-Darcadedb.version=26.12.1-SNAPSHOT`); `XMX` sets the builder heap (default `14g`; 8g ran out of memory with 12 compiler threads) and `NATIVE_IMAGE_OPTIONS` is passed on.

## Library layout

The build produces two libraries in `target/lib`; ship and load them together, from the same directory:

| File | Contents |
|---|---|
| `libarcadedb.{so,dylib}` | The public `arcadedb_*` API (`src/main/c/shim.c`). Link against this one (`-larcadedb`). |
| `libarcadedb_core.{so,dylib}` | The GraalVM native image: the engine and the internal `arcadedb__raw_*` entry points. |

The shim hides the GraalVM isolate: it creates one isolate per process on first use and attaches each calling thread.
Design spec section 5.3 prefers linking the shim into the image itself, as one library. That route is not available:
native-image hands the linker an export list of exactly the image's `@CEntryPoint` symbols (`-exported_symbols_list` on
macOS, a `--version-script` ending in `local: *` on Linux, see `CCLinkerInvocation` in the GraalVM 25.4.4.1.1 builder),
so shim symbols linked into the image would be hidden. The build therefore takes the spec's fallback: `libarcadedb` is
the shim, depending on `libarcadedb_core`, and finds it next to itself (`@loader_path` rpath and `@rpath` install names
on macOS, `$ORIGIN` rpath and sonames on Linux). The header and the public symbols are the same either way.

## Reachability metadata

`src/main/resources/META-INF/native-image/com.arcadedb/libarcadedb/reachability-metadata.json` is recorded by GraalVM's
tracing agent over the JVM tests: `GRAALVM_HOME=... mvn -Ptrace verify` (see the `trace` profile in `pom.xml`).
