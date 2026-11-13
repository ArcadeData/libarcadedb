# libarcadedb

libarcadedb is the ArcadeDB engine compiled as a GraalVM native shared library with a typed C ABI, so any language with a C FFI can embed ArcadeDB without a JVM.

## Build

```bash
mvn verify                                   # JVM build and tests
mvn -Darcadedb.version=26.12.1-SNAPSHOT verify   # against a snapshot engine
GRAALVM_HOME=/path/to/graalvm mvn -Pnative verify  # native library (profile filled in a later task)
```
