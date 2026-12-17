# Contributing to libarcadedb

libarcadedb is the C ABI around the ArcadeDB engine. A bug in the engine itself (SQL, openCypher, storage) belongs in
[ArcadeData/arcadedb](https://github.com/ArcadeData/arcadedb/issues); a bug in the library, its header, the packaging
or the examples belongs here.

**Do not open an issue for a security vulnerability.** See [SECURITY.md](SECURITY.md).

## Build and test

```bash
mvn verify                                        # JVM build and tests (JDK 25)
failed=0; for t in tests/release/test-*.sh; do bash "$t" || failed=1; done; test $failed = 0   # script tests; some need an authenticated gh

export GRAALVM_HOME=/path/to/graalvm-ce-25.4.4.1.1   # on macOS, the Contents/Home directory
scripts/build-native.sh                           # the native library (tens of minutes)
scripts/check-exports.sh && scripts/run-c-smoke.sh
```

The [README](README.md#build) has the details, including Windows.

## Pull requests

- For a new feature or a change to the ABI, open an issue first.
- Branch from `main`. `main` accepts changes only through a pull request whose `ci-ok` check passes.
- Add or update a test with every change of behavior.
- A change to `include/arcadedb.h` must keep the ABI compatible, or raise `ARCADEDB_ABI_VERSION`. Update
  `examples/go/include/arcadedb.h` (a byte copy) and `examples/rust/src/ffi.rs` with it.
- Start commit subjects with a prefix such as `feat:`, `fix:`, `docs:`, `build:`, `ci:` or `test:`.
- Start new source files with `SPDX-License-Identifier: Apache-2.0`.

## License

libarcadedb is licensed under the [Apache License 2.0](LICENSE). By submitting a contribution you agree to license it
under the same terms ([section 5](https://www.apache.org/licenses/LICENSE-2.0#contributions) of the license), and you
state that you have the right to do so. You keep your copyright; there is no contributor license agreement.
