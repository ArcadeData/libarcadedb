# Contributing to libarcadedb

libarcadedb is the C ABI around the ArcadeDB engine. A bug in the engine itself (SQL, openCypher, storage) belongs in
[ArcadeData/arcadedb](https://github.com/ArcadeData/arcadedb/issues). Report bugs in the library, header, packaging, or examples here.

**Do not open an issue for a security vulnerability.** See [SECURITY.md](SECURITY.md).

## Build and test

Follow the [build and test instructions](README.md#build). Run the release script tests from the repository root with Bash and an authenticated GitHub CLI.

```bash
failed=0
for t in tests/release/test-*.sh; do
  bash "$t" || failed=1
done
test "$failed" = 0
```

To regenerate [reachability metadata](src/main/resources/META-INF/native-image/com.arcadedb/libarcadedb/reachability-metadata.json), set `GRAALVM_HOME` as for the native build and run `mvn -Ptrace verify`. Before committing, remove the JUnit, AssertJ, and Maven resource globs the tracing agent records. See the `trace` profile in [pom.xml](pom.xml).

### Test coverage

CI measures how much of the code the tests run and sends the results to Codecov. They do not block a merge. To measure the C ABI locally, on Linux or macOS, install [gcovr](https://gcovr.com), set `GRAALVM_HOME` as for the native build, and run:

```bash
COVERAGE=1 scripts/build-native.sh   # instrumented library into target/coverage-lib; never release it
bash scripts/native-coverage.sh      # runs the C smoke test and the C demo, then writes the reports
```

The second script prints a summary and the entry points that never ran. The reports are `target/coverage/jacoco.xml` (Java) and `target/coverage/cobertura.xml` (`shim.c`).

To measure the JVM tests, run the command below. The report is `target/site/jacoco/index.html`.

```bash
mvn org.jacoco:jacoco-maven-plugin:prepare-agent verify org.jacoco:jacoco-maven-plugin:report
```

## Releases

Run the [Release workflow](.github/workflows/release.yml) on `main` with an upstream ArcadeDB tag or leave it blank for the latest release. Use `dry_run` to build, test, and package without publishing. The publish job uses `RELEASE_DEPLOY_KEY` from the `release` environment to update `pom.xml` and tag the commit.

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
state that you have the right to do so. You keep your copyright. There is no contributor license agreement.
