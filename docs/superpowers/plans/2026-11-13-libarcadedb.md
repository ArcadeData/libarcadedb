# libarcadedb Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the ArcadeDB engine into a GraalVM native shared library with a typed, versioned C ABI, proven by C, Go and Rust demos in CI.

**Architecture:** All behavior lives in plain Java (`com.arcadedb.nativelib`, JVM-tested). A thin `@CEntryPoint` layer (`com.arcadedb.nativelib.entry`) exports `arcadedb__raw_*` symbols that take an `IsolateThread`; a C shim (`src/main/c/shim.c`) exports the public `arcadedb_*` symbols, owns the isolate and attaches threads. `include/arcadedb.h` is the hand-written contract.

**Tech Stack:** Java 25, Maven, GraalVM CE 25.4.4.1.1 native-image (`native-maven-plugin`), `com.arcadedb:arcadedb-engine` 26.11.1, JUnit 5 + AssertJ, C11, Go (cgo), Rust (raw FFI), GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-11-13-libarcadedb-design.md`

**Reference build (read, never depend on):** `/Users/frank/projects/arcade/arcadedb-python/native` (`pom.xml`, `src/main/resources/META-INF/native-image/org.humemai/arcadedb-native-lib/native-image.properties`, substitutions under `src/main/java`).

## Global Constraints

- License Apache-2.0; `NOTICE` credits ArcadeData/arcadedb-python for the adapted native-image settings.
- Java package root `com.arcadedb.nativelib`; groupId `com.arcadedb`, artifactId `libarcadedb`, `maven.compiler.release` 25.
- Engine `com.arcadedb:arcadedb-engine` `${arcadedb.version}`, default `26.11.1`; the Sonatype snapshot repository (`https://central.sonatype.com/repository/maven-snapshots/`, snapshots only) is declared so `-Darcadedb.version=26.12.1-SNAPSHOT` resolves.
- Engine exclusions: `org.graalvm.js:*`, `org.graalvm.truffle:*`, `org.graalvm.regex:*`, `org.graalvm.shadowed:icu4j`, `org.graalvm.polyglot:js`. No other ArcadeDB module is a dependency.
- GraalVM CE 25.4.4.1.1 from `https://github.com/graalvm/graalvm-ce-builds/releases/download/graal-25.4.4.1.1/`: `graalvm-community-jdk-25i4-25.0.4.1.1_linux-x64_bin.tar.gz` (sha256 `05ccbbe783210b6886ff7b08fcd0b061c5dce4852b05db87284fc0e24abb08e2`), `graalvm-community-jdk-25i4-25.0.4.1.1_macos-aarch64_bin.tar.gz` (sha256 `4ec9932aa4aab1afca0ea31982d32d6f956615c61fe21a227b49756b25adda4f`). The build reads it from `GRAALVM_HOME`.
- JSON is built with `com.arcadedb.serializer.json.JSONObject` (engine), no other JSON library.
- Code style of the ArcadeDB repository: `final` on locals and parameters, no braces around single-statement `if` bodies, imports instead of qualified names, AssertJ `assertThat(x).isTrue()` style. No author tags naming Claude.
- ABI version `1`. Handles are `uint64_t` ids, `0` means none. Status `ARCADEDB_OK = 0`, `ARCADEDB_ERROR = 1`.
- Every caller-owned string (`char *`) is allocated with C `malloc` (`UnmanagedMemory.malloc` in Java, `malloc`/`strdup` in the shim) so `arcadedb_free_string` is `free()` and works even after shutdown.
- Error JSON shape, exactly: `{"category": <string>, "retryable": <bool>, "exception": <string>, "message": <string>}`.
- Platforms in this plan: Linux x64 and macOS arm64 only (the shim may use pthreads).

## Review Focus

1. Strings with non-ASCII UTF-8 and embedded NUL bytes, in values, map keys and params: must round-trip byte-exact by length. Tests in Task 4 and Task 5.
2. A NULL (0), closed, or forged handle, and double close, on every handle type: `ARCADEDB_ERROR` with category `ARGUMENT`, never a crash. Tests in Task 2 (handle table), Task 3, Task 6.
3. Closing a database (or the session) while sessions or cursors are still open: later calls on them fail with `ARGUMENT`; `arcadedb_shutdown` with everything still open closes cleanly. Tests in Task 3 and Task 6.
4. Two sessions of the same database on the same OS thread: the engine's transaction context is per thread, so the second session must not silently join the first one's transaction. `begin`/`query`/`command` on a session while another session of the same database on the same thread holds an explicit transaction fails with `ARGUMENT`. Test in Task 3 and Task 6.
5. Using a value handle from a previous row after `arcadedb_result_next` (including nested children): `ARGUMENT`, and the native string copies of that row are freed (no leak). Tests in Task 6 (Java) and Task 8 (C demo under a leak check).

---

### Task 1: Repository scaffold and JVM test harness

**Files:**
- Create: `pom.xml`, `.gitignore`, `LICENSE` (Apache-2.0 text), `NOTICE`, `README.md` (one paragraph + build commands), `.github/workflows/ci.yml` (JVM job only for now)
- Test: `src/test/java/com/arcadedb/nativelib/EngineSmokeTest.java`

**Interfaces:**
- Produces: Maven build with `mvn verify` running JUnit 5 tests; profile `native` (filled in Task 7); test helper `src/test/java/com/arcadedb/nativelib/TempDirs.java` with `static String newDbPath(Path tempDir)` returning `tempDir.resolve("db").toString()`.

- [ ] **Step 1: Write `pom.xml`** with the dependencies from Global Constraints, plus test-scoped `org.junit.jupiter:junit-jupiter` and `org.assertj:assertj-core`, and `provided`-scoped `org.graalvm.sdk:nativeimage:25.4.4.1.1` (needed to compile the entry layer on a plain JDK). Empty `native` profile.
- [ ] **Step 2: Write the test** `EngineSmokeTest.createsAndQueriesADatabase(@TempDir Path dir)`: create a database with `DatabaseFactory`, `command("sql","CREATE DOCUMENT TYPE T")`, insert one record in a transaction, `query("sql","SELECT count(*) AS c FROM T")`; `assertThat(row.<Long>getProperty("c")).isEqualTo(1L)`. It proves the dependency graph (with the exclusions) still runs the engine.
- [ ] **Step 3: Run** `mvn -q verify`. Expected: `Tests run: 1, Failures: 0`.
- [ ] **Step 4: Write `ci.yml`** job `jvm` on `ubuntu-latest`: checkout, `actions/setup-java` (temurin 25), `mvn -B verify`.
- [ ] **Step 5: Commit** `chore: scaffold libarcadedb build and JVM test harness`.

### Task 2: Handle table and error classification

**Files:**
- Create: `src/main/java/com/arcadedb/nativelib/Handles.java`, `ArgumentException.java`, `ErrorInfo.java`
- Test: `src/test/java/com/arcadedb/nativelib/HandlesTest.java`, `ErrorInfoTest.java`

**Interfaces:**
- Produces:
  - `final class ArgumentException extends RuntimeException` (`ArgumentException(String message)`).
  - `final class Handles`: `static long register(Object o)` (ids from an `AtomicLong` starting at 1, stored in a `ConcurrentHashMap<Long,Object>`), `static <T> T get(long handle, Class<T> type)` (throws `ArgumentException("invalid <type simple name> handle")` when 0, absent, or of another type), `static <T> T remove(long handle, Class<T> type)` (same checks), `static void clear()`.
  - `final class ErrorInfo`: `static String toJson(Throwable t)` producing the Global Constraints shape. `category`: `"ARGUMENT"` for `ArgumentException`; otherwise `ErrorCategory.of(t).name()`, with `SERVER` reported as `"INTERNAL"`. `retryable`: `category == RETRY`. `exception`: simple class name of `ErrorCategory.classifiedCause(t)`, or of `t` when that is null. `message`: that throwable's message, `""` when null. No stack trace.

- [ ] **Step 1: Write failing tests.**
  - `HandlesTest.zeroAbsentAndWrongTypeAreArgumentErrors`: `get(0, String.class)`, `get(999_999, String.class)`, and `get(register(42), String.class)` each throw `ArgumentException`; `remove` twice on the same handle throws on the second call.
  - `ErrorInfoTest.retryCategoryIsRetryable`: `toJson(new ConcurrentModificationException("x"))` parses to `category = "RETRY"`, `retryable = true`, `exception = "ConcurrentModificationException"`, `message = "x"`.
  - `ErrorInfoTest.wrappedCauseIsNamed`: a `DuplicatedKeyException` wrapped in `CommandExecutionException` gives `category = "DUPLICATED_KEY"`, `exception = "DuplicatedKeyException"`, `retryable = false`.
  - `ErrorInfoTest.unclassifiedIsInternal`: `new IllegalStateException(null)` gives `category = "INTERNAL"`, `message = ""`.
  - `ErrorInfoTest.argumentIsArgument`: `new ArgumentException("bad")` gives `category = "ARGUMENT"`.
- [ ] **Step 2: Run** `mvn -q verify -Dtest='HandlesTest,ErrorInfoTest'`. Expected: compilation failure (classes missing).
- [ ] **Step 3: Implement** the three classes per Interfaces.
- [ ] **Step 4: Run** the same command. Expected: all pass.
- [ ] **Step 5: Commit** `feat: handle table and classified error JSON`.

### Task 3: Databases, sessions and transactions

**Files:**
- Create: `src/main/java/com/arcadedb/nativelib/NativeDatabase.java`, `Session.java`, `NativeLibApi.java` (facade, grows in later tasks)
- Test: `src/test/java/com/arcadedb/nativelib/SessionTest.java`

**Interfaces:**
- Consumes: `Handles`, `ArgumentException` (Task 2).
- Produces (all `static` on `NativeLibApi`, all throwing on failure; the entry layer turns throws into error JSON):
  - `int ABI_VERSION = 1`, `int OPEN_CREATE = 1`, `int OPEN_READ_ONLY = 2`.
  - `long openDatabase(String path, int flags)`: without `OPEN_CREATE` a missing database is an error (`DatabaseFactory.exists()` false → `ArgumentException("database not found: <path>")`); `OPEN_READ_ONLY` opens with `ComponentFile.MODE.READ_ONLY`; `OPEN_CREATE|OPEN_READ_ONLY` on a missing database is an `ArgumentException`.
  - `void closeDatabase(long db)`: closes every session of it (which closes their cursors), then the engine database.
  - `long openSession(long db)`, `void closeSession(long session)` (rolls back its open transaction, closes its cursors).
  - `void begin(long session)`, `void commit(long session)`, `void rollback(long session)`.
  - `void shutdown()`: closes every database, then `Handles.clear()`.
  - `Session` exposes to later tasks: `Database database()`, `void checkUsable()` (throws `ArgumentException` when closed, when its database is closed, or when `Thread.currentThread()` is not the opening thread, message `"session used from a thread other than the one that opened it"`), `boolean inTransaction()`, `long epoch()` (incremented by begin, commit and rollback), `void checkNoForeignTransaction()` (throws `ArgumentException("another session of this database holds a transaction on this thread")` when a different session of the same `NativeDatabase` has an explicit transaction on the current thread), `void track(Cursor c)` / `void untrack(Cursor c)` (the type `Cursor` arrives in Task 6; declare the methods then).
  - `NativeDatabase` keeps its sessions and a `ConcurrentHashMap<Thread, Session>` of the explicit-transaction owner per thread.

- [ ] **Step 1: Write failing tests** in `SessionTest` (each with `@TempDir`; `@AfterEach` calls `NativeLibApi.shutdown()`):
  - `openWithoutCreateOnMissingPathFails`: `assertThatThrownBy(() -> openDatabase(path, 0)).isInstanceOf(ArgumentException.class)`.
  - `readOnlyRejectsWrites`: create, close, reopen with `OPEN_READ_ONLY`; a write via the engine `Database` of the session throws (any `ArcadeDBException`).
  - `beginCommitAndRollback`: `begin`, `inTransaction()` is true, `commit`, false; `begin` twice throws `ArgumentException`; `commit` without `begin` throws `ArgumentException`.
  - `sessionFromAnotherThreadIsRejected`: open a session on the test thread; on a new `Thread`, `begin(session)` throws `ArgumentException` (capture the throwable, join, assert).
  - `secondSessionOnSameThreadCannotJoinTransaction`: sessions A and B of one database on one thread; `begin(A)`; `begin(B)` throws `ArgumentException`; after `commit(A)`, `begin(B)` succeeds.
  - `closeDatabaseInvalidatesSessions`: `closeDatabase(db)`; `begin(session)` throws `ArgumentException`; `closeDatabase(db)` again throws `ArgumentException`.
  - `closeSessionRollsBack`: `begin`, create a document through `session.database()`, `closeSession`; a new session sees zero documents.
  - `shutdownClosesEverything`: two open databases, `shutdown()`, then each database path can be opened again (the engine lock was released).
- [ ] **Step 2: Run** `mvn -q verify -Dtest=SessionTest`. Expected: compilation failure.
- [ ] **Step 3: Implement** `NativeDatabase`, `Session`, the `NativeLibApi` methods above. Explicit `begin` on the engine database is `database.begin()` on the session's thread; `rollback`/`commit` call the engine's own.
- [ ] **Step 4: Run** the same command. Expected: all pass.
- [ ] **Step 5: Commit** `feat: databases, thread-bound sessions and explicit transactions`.

### Task 4: Value kinds and the value walker

**Files:**
- Create: `src/main/java/com/arcadedb/nativelib/ValueKind.java`, `Value.java`, `DateTimeParts.java`, `TimeParts.java`, `RowScope.java`
- Modify: `NativeLibApi.java` (value accessors)
- Test: `src/test/java/com/arcadedb/nativelib/ValueWalkerTest.java`

**Interfaces:**
- Consumes: `Handles`, `ArgumentException`.
- Produces:
  - `enum ValueKind` with stable codes: `NULL(0) BOOL(1) INT(2) FLOAT(3) DECIMAL(4) STRING(5) BYTES(6) DATE(7) DATETIME(8) TIME(9) DURATION(10) RID(11) RECORD(12) LIST(13) MAP(14) VECTOR(15) OTHER(16)`; `int code()`; `static ValueKind of(Object raw)` implementing the spec table, with these resolutions: `Edge` before `Vertex` before `Document`-with-identity for `RECORD`; a `Document` without identity (embedded) and any `Result` that is not a bare element → `MAP`; `java.util.Date` and `Instant` → `DATETIME` (offset 0, `has_offset` true); `float[]` → `VECTOR`; other primitive arrays, `Object[]`, `Collection` → `LIST`; `Enum` and `Character` → `STRING`.
  - Record kind codes: `DOCUMENT = 0`, `VERTEX = 1`, `EDGE = 2`.
  - `record DateTimeParts(long epochSeconds, int nanos, int offsetSeconds, boolean hasOffset, String zoneId)`; `record TimeParts(long nanosOfDay, int offsetSeconds, boolean hasOffset)`. `LocalDateTime` → `epochSeconds` = `toEpochSecond(ZoneOffset.UTC)`, `hasOffset` false, `zoneId` null; `OffsetDateTime` → zone null; `ZonedDateTime` → `zoneId` = `getZone().getId()`.
  - `final class RowScope`: owns the value handles minted for one row and the release hooks attached to them. `long mint(Object raw)` (registers a `Value` bound to this scope), `void onRelease(Runnable hook)`, `void release()` (removes every handle minted in this scope from `Handles`, runs every hook once, marks the scope dead). `Value` checks its scope is alive on every access, else `ArgumentException("value handle outlived its row")`.
  - `NativeLibApi` value accessors, each throwing `ArgumentException` on the wrong kind: `int valueKind(long v)`, `boolean valueBool(long v)`, `long valueInt(long v)`, `double valueFloat(long v)`, `byte[] valueUtf8(long v)` (STRING, DECIMAL as `toPlainString()`/`toString()`, OTHER as `toString()`), `byte[] valueBytes(long v)`, `int[] valueDate(long v)` (`{year, month, day}`), `DateTimeParts valueDateTime(long v)`, `TimeParts valueTime(long v)`, `long[] valueDuration(long v)` (`{seconds, nanos}`), `RID valueRid(long v)` (RID or RECORD), `String recordType(long v)`, `int recordKind(long v)`, `long recordProperties(long v)` (a MAP value in the same scope), `RID edgeOut(long v)`, `RID edgeIn(long v)`, `int listLen(long v)`, `long listGet(long v, int i)`, `int mapLen(long v)`, `byte[] mapKey(long v, int i)`, `long mapValue(long v, int i)`, `long mapGet(long v, String key)` (0 when absent), `int vectorDim(long v)`, `float[] vectorData(long v)`, `void attachNative(long v, Runnable release)` (adds `release` to the value's scope).
  - Index out of range on list/map accessors is an `ArgumentException`. Children are minted lazily into the parent's scope.

- [ ] **Step 1: Write failing tests** in `ValueWalkerTest`, building values with `new RowScope().mint(raw)`:
  - `scalarsMapToTheirKinds`: Boolean, Byte, Short, Integer, Long (`Long.MIN_VALUE`), Float, Double (`NaN`, `+Inf`), BigDecimal(`"1.10"`) → `"1.10"`, String, byte[] each give the expected kind code and value.
  - `utf8AndNulRoundTripByLength`: the string `"a\u0000é漢"` gives `valueUtf8` equal to its UTF-8 bytes (length 7).
  - `temporalsAreLossless`: `LocalDate.of(1990,5,17)` → `{1990,5,17}`; `LocalDateTime.of(2026,11,13,10,0,0,5)` → `hasOffset` false and `epochSeconds` equal to `toEpochSecond(UTC)`; an `OffsetDateTime` at `+02:00` → `offsetSeconds` 7200; a `ZonedDateTime` in `Europe/Rome` → `zoneId` `"Europe/Rome"`; `LocalTime`, `OffsetTime`, `Duration.ofSeconds(90061, 7)` → `{90061, 7}`.
  - `nestedTemporalStaysTyped`: `Map.of("l", List.of(Map.of("d", LocalDate.of(2000,1,1))))` walks down to a value of kind `DATE`.
  - `wrongKindIsArgumentError`: `valueInt` on a STRING throws `ArgumentException`; `listGet` out of range throws `ArgumentException`.
  - `recordsExposeTypeKindRidAndProperties` (`@TempDir`, real database): a vertex `Person{name}`, an edge `LivesIn` between two vertices, and a plain document; kinds `RECORD`, record kinds `VERTEX`, `EDGE`, `DOCUMENT`, `recordType` names, `valueRid` equal to the identity, `edgeOut`/`edgeIn` equal to the endpoint RIDs, `recordProperties` is a MAP containing `name`.
  - `vectorIsCopiedExactly`: `new float[]{0.5f, -1f, 3.25f}` → `VECTOR`, dim 3, same data.
  - `releasedScopeInvalidatesValuesAndRunsHooks`: mint a list and a child via `listGet`; `attachNative(child, counter::incrementAndGet)`; `release()`; `valueKind(parent)` and `valueKind(child)` throw `ArgumentException`; the counter is 1.
- [ ] **Step 2: Run** `mvn -q verify -Dtest=ValueWalkerTest`. Expected: compilation failure.
- [ ] **Step 3: Implement** per Interfaces.
- [ ] **Step 4: Run** the same command. Expected: all pass.
- [ ] **Step 5: Commit** `feat: typed value walker with row-scoped handles`.

### Task 5: Typed params builder

**Files:**
- Create: `src/main/java/com/arcadedb/nativelib/Params.java`
- Modify: `NativeLibApi.java`
- Test: `src/test/java/com/arcadedb/nativelib/ParamsTest.java`

**Interfaces:**
- Consumes: `Handles`, `ArgumentException`.
- Produces:
  - `final class Params`: a root holds a `LinkedHashMap<String,Object>`; a list child holds an `ArrayList<Object>`; a map child a `LinkedHashMap`. `Map<String,Object> toArgs()` (root only) returns the engine-ready map, children converted to `List`/`Map` recursively.
  - `NativeLibApi`: `long paramsNew()`, `void paramsFree(long p)` (frees root and its children; freeing a child handle is an `ArgumentException`), `putNull(long p, String name)`, `putBool(long p, String name, boolean v)`, `putInt(long p, String name, long v)`, `putFloat(long p, String name, double v)`, `putDecimal(long p, String name, String text)` (→ `BigDecimal`, malformed text → `ArgumentException`), `putString(long p, String name, String v)`, `putBytes(long p, String name, byte[] v)`, `putDate(long p, String name, int y, int m, int d)` (→ `LocalDate`), `putDateTime(long p, String name, long epochSeconds, int nanos, int offsetSeconds, boolean hasOffset, String zoneId)` (spec 5.2 rule: no offset → `LocalDateTime.ofEpochSecond(epochSeconds, nanos, UTC)`; zone → `ZonedDateTime`; else `OffsetDateTime`; unknown zone → `ArgumentException`), `putRid(long p, String name, int bucket, long position)`, `putVector(long p, String name, float[] v)`, `long putList(long p, String name)`, `long putMap(long p, String name)`.
  - `name` must be null exactly when `p` is a list child, else `ArgumentException("a list element takes no name")` / `("a map entry needs a name")`.
  - Each value is stored as a copy (arrays cloned).

- [ ] **Step 1: Write failing tests** in `ParamsTest`:
  - `buildsNestedArgs`: root with `putInt("n", 5)`, a list child with two strings, a map child with a `putDate`; `toArgs()` equals `Map.of("n",5L,"l",List.of("a","b"),"m",Map.of("d",LocalDate.of(2000,1,1)))`.
  - `datetimeRulesMatchTheWalker`: for each of the three datetime forms, a value put with `putDateTime` and read back through `ValueWalkerTest`'s path (`new RowScope().mint(args.get(name))` → `valueDateTime`) yields the same parts.
  - `nameRulesAreEnforced`: a null name on the root and a non-null name on a list child each throw `ArgumentException`.
  - `badDecimalAndZoneAreArgumentErrors`.
  - `inputsAreCopied`: mutate the `byte[]` and `float[]` after putting; `toArgs()` still holds the original contents.
  - `freeingAChildIsRejectedAndRootFreesAll`: `paramsFree(child)` throws; after `paramsFree(root)`, using the child handle throws `ArgumentException`.
- [ ] **Step 2: Run** `mvn -q verify -Dtest=ParamsTest`. Expected: compilation failure.
- [ ] **Step 3: Implement** per Interfaces.
- [ ] **Step 4: Run** the same command. Expected: all pass.
- [ ] **Step 5: Commit** `feat: typed params builder`.

### Task 6: Statements and result cursors

**Files:**
- Create: `src/main/java/com/arcadedb/nativelib/Cursor.java`
- Modify: `NativeLibApi.java`, `Session.java` (`track`/`untrack`)
- Test: `src/test/java/com/arcadedb/nativelib/StatementTest.java`

**Interfaces:**
- Consumes: Tasks 3, 4, 5.
- Produces:
  - `long query(long session, String language, String text, long params)` (`params` 0 = none): `session.checkUsable()`, `checkNoForeignTransaction()`, then the engine `query(language, text, args)`; returns a lazy cursor.
  - `long command(long session, String language, String text, long params)`: inside an explicit transaction, the engine `command` and a lazy cursor. Outside one: engine `begin()`, `command`, drain every row into a `List<Result>`, `commit()`; on any throwable roll back if still active and rethrow; returns a cursor over the drained list.
  - `long next(long cursor)`: releases the previous row's `RowScope`, then returns the next row minted into a fresh scope (a bare element row → `RECORD`, otherwise `MAP` over the `Result`'s properties in their order), or 0 at the end. Throws `ArgumentException` when the cursor is closed, its session is unusable (Task 3 `checkUsable`), or `session.epoch()` differs from the epoch recorded at creation (`"result outlived its transaction"`).
  - `void closeCursor(long cursor)`: releases the current scope, closes the engine `ResultSet`, untracks it. Session close and database close close their cursors this way.
  - Language names are passed through to the engine unchanged (`"sql"`, `"opencypher"`, `"cypher"`).

- [ ] **Step 1: Write failing tests** in `StatementTest` (`@TempDir`, `@AfterEach shutdown()`):
  - `implicitCommandCommits`: `command(s,"sql","CREATE VERTEX TYPE Person",0)`; `command(s,"opencypher","CREATE (:Person {name:$n})", params n="Ann")`; a second session counts 1 Person via `query`.
  - `failedImplicitCommandRollsBack`: a SQL script of two inserts where the second violates a unique index; `command` throws; the count is unchanged; the thrown error's `ErrorInfo.toJson` has `category = "DUPLICATED_KEY"`.
  - `queryInsideTransactionSeesUncommittedWrites`: `begin`, `command` an insert, `query` the count gives 1, `rollback`, `query` gives 0.
  - `rowsArePropertyMapsInOrder`: `SELECT name, 1 AS one FROM Person` gives a MAP whose keys are `name`, `one` in that order.
  - `bareElementRowIsRecord`: `MATCH (p:Person) RETURN p` row → MAP with key `p` whose value is a RECORD; `SELECT FROM Person` row → RECORD.
  - `previousRowValuesDieOnNext`: keep the first row's value handle, call `next`, `valueKind(oldRow)` throws `ArgumentException`.
  - `cursorDiesWithItsTransaction`: `begin`, a lazy `query` cursor, `commit`, `next` throws `ArgumentException`.
  - `cursorDiesWithSessionAndDatabase`: `closeSession` then `next` throws; same for `closeDatabase` on another cursor.
  - `foreignTransactionBlocksStatements`: sessions A, B on one thread, `begin(A)`; `query(B, ...)` and `command(B, ...)` throw `ArgumentException`.
  - `parseErrorIsClassified`: `query(s,"sql","SELEC x",0)` throws; `ErrorInfo.toJson` has `category = "PARSING"`.
  - `readOnlyQueryRejectsWrites`: `query` with an `INSERT` throws (engine refuses writes in `query`).
- [ ] **Step 2: Run** `mvn -q verify -Dtest=StatementTest`. Expected: compilation failure.
- [ ] **Step 3: Implement** per Interfaces.
- [ ] **Step 4: Run** `mvn -q verify` (whole suite). Expected: all pass.
- [ ] **Step 5: Commit** `feat: statements, implicit transactions and result cursors`.

### Task 7: Native shared library, entry layer, shim and header

**Files:**
- Create: `include/arcadedb.h`, `src/main/c/shim.c`, `src/main/java/com/arcadedb/nativelib/entry/RawEntryPoints.java`, `src/main/java/com/arcadedb/nativelib/entry/CStrings.java`, `src/main/resources/META-INF/native-image/com.arcadedb/libarcadedb/native-image.properties`, `.../reachability-metadata.json`, `scripts/build-native.sh`, `scripts/check-exports.sh`, `tests/c/smoke.c`, `scripts/run-c-smoke.sh`
- Modify: `pom.xml` (`native` profile; a `trace` profile)

**Interfaces:**
- Consumes: every `NativeLibApi` method (Tasks 3 to 6).
- Produces: `target/lib/libarcadedb.{so,dylib}` exporting every function `include/arcadedb.h` declares; `scripts/build-native.sh [OUTDIR]` (default `target/lib`), reading `GRAALVM_HOME`.
- The header declares exactly the spec 5.2 functions, plus `arcadedb_shutdown`, `arcadedb_thread_release`, `arcadedb_session_open/close`. Typedefs: `typedef uint64_t arcadedb_database, arcadedb_session, arcadedb_result, arcadedb_value, arcadedb_params;` (one typedef each); `typedef enum { ARCADEDB_OK = 0, ARCADEDB_ERROR = 1 } arcadedb_status;`; `#define ARCADEDB_ABI_VERSION 1`, `ARCADEDB_OPEN_CREATE 1`, `ARCADEDB_OPEN_READ_ONLY 2`, `ARCADEDB_KIND_*` with the Task 4 codes, `ARCADEDB_RECORD_DOCUMENT/VERTEX/EDGE` 0/1/2. Its leading comment states the ownership, threading, error and shutdown contracts from spec 5.2 in full.
- Raw symbols are `arcadedb__raw_<name>` with an `IsolateThread` first and otherwise the public signature. Strings in: `const char *` + `size_t` length where the header takes a length, NUL-terminated otherwise (UTF-8). Strings out that are result-owned (`arcadedb_value_string`, `_bytes`, `_map_key`, `_record_type`, `_zone`): the entry layer copies them into `UnmanagedMemory` once per value and registers the free with `NativeLibApi.attachNative`, so they live until the row is released.
- Every raw entry point is `try { ...; return 0; } catch (Throwable t) { CStrings.writeError(errorOut, t); return 1; }`; `CStrings.writeError` writes a `malloc`ed copy of `ErrorInfo.toJson(t)` when `errorOut` is non-null.

- [ ] **Step 1: Prerequisites.** Download and verify the GraalVM tarball from Global Constraints into `$HOME/build-scratch/graalvm-25.4.4.1.1/` and export `GRAALVM_HOME` to its home (on macOS the `Contents/Home` directory). Expected: `$GRAALVM_HOME/bin/native-image --version` prints `25.0.4` builder `25.4.4.1.1`.
- [ ] **Step 2: Write `tests/c/smoke.c` (the failing test):** checks `arcadedb_abi_version() == 1`; opens a database with `ARCADEDB_OPEN_CREATE` in a `mkdtemp` directory; opens a session; `arcadedb_command` `CREATE VERTEX TYPE V` then an opencypher `CREATE (:V {s: $s})` with `$s` = `"é\0x"` (length 4 via `arcadedb_params_put_string`); queries it back and checks the bytes and length; asserts `arcadedb_query` of `SELEC` returns `ARCADEDB_ERROR` with `"category":"PARSING"` in the error JSON; calls `arcadedb_begin` on handle 0 and checks `ARGUMENT`; closes everything; `arcadedb_shutdown()`; then `arcadedb_database_open` returns `ARCADEDB_ERROR` with category `ARGUMENT` and the error string is freed with `arcadedb_free_string`. Exit code 0 only if every check passed. `scripts/run-c-smoke.sh` compiles it with `cc -std=c11 -Wall -Werror -Iinclude -Ltarget/lib -larcadedb` and runs it with the library path set.
- [ ] **Step 3: Run** `scripts/run-c-smoke.sh`. Expected: fails (no library yet).
- [ ] **Step 4: Write the header, `RawEntryPoints`, `CStrings` and `shim.c`.** Shim: a `pthread_once` creates the isolate with `graal_create_isolate`; each public function gets `graal_get_current_thread(isolate)`, attaching with `graal_attach_thread` when it is NULL, and calls the raw symbol; `arcadedb_free_string` is `free`; `arcadedb_thread_release` calls `graal_detach_thread`; `arcadedb_shutdown` calls the raw shutdown then `graal_tear_down_isolate` and sets a flag after which every status function returns `ARCADEDB_ERROR` with a `strdup`ed `{"category":"ARGUMENT","retryable":false,"exception":"","message":"library is shut down"}` and every accessor returns 0/NULL.
- [ ] **Step 5: Fill the `native` profile.** `native-maven-plugin` 1.1.16, `imageName` `libarcadedb`, `sharedLibrary` true, build args from the reference `pom.xml` (`--no-fallback`, `-H:+ReportExceptionStackTraces`, `--add-modules=jdk.incubator.vector`, `--enable-native-access=ALL-UNNAMED`, the slf4j build-time init list) plus `-H:-VectorAPISupport`; `native-image.properties` copies the reference's `Args` (jvector force-inline, XML message bundle) and `JavaArgs = -Dsun.misc.unsafe.memory.access=allow`. `shim.c` does not include the generated `graal_isolate.h`: it declares the opaque `graal_isolate_t` / `graal_isolatethread_t` types and the five `graal_*` functions it uses itself (calling `graal_create_isolate(NULL, &isolate, &thread)` with NULL params), and declares the `arcadedb__raw_*` prototypes, so it compiles in one pass before the image. `scripts/build-native.sh` compiles it to `target/shim.o` (`cc -c -fPIC -O2 -Iinclude`) and passes it to the image build with `-H:NativeLinkerOption=target/shim.o`.
- [ ] **Step 6: Generate reachability metadata.** `trace` profile: Surefire `argLine` `-agentlib:native-image-agent=config-merge-dir=src/main/resources/META-INF/native-image/com.arcadedb/libarcadedb` run under `$GRAALVM_HOME/bin/java`. Run `mvn -Ptrace verify` once; the merged `reachability-metadata.json` is committed. Port a substitution from the reference (`org/wildfly/common/Substitutions.java`, `io/github/jbellis/jvector/vector/cnative/*`) only when the native build fails with the error its comment names.
- [ ] **Step 7: Build and check exports.** `scripts/build-native.sh`, then `scripts/check-exports.sh`: extracts every `arcadedb_[a-z_]*(` declaration from the header and checks each is a defined dynamic symbol (`nm -D --defined-only` on Linux, `nm -gU` on macOS). Expected: no missing symbol. **If the shim's symbols are missing** (the image's export list hides non-entry-point symbols), switch to the spec 5.3 fallback in the same script: image named `libarcadedb_core`, shim linked as `libarcadedb` with `cc -shared shim.c -L target/lib -larcadedb_core` and an rpath of `$ORIGIN` (Linux) / `@loader_path` with `-install_name @rpath/libarcadedb.dylib` (macOS). Record which path was taken in `README.md`.
- [ ] **Step 8: Run** `scripts/run-c-smoke.sh`. Expected: exit 0.
- [ ] **Step 9: Commit** `feat: native shared library with typed C ABI, shim and header`.

### Task 8: C demo

**Files:**
- Create: `examples/c/demo.c`, `examples/c/run.sh`, `examples/README.md`

**Interfaces:**
- Consumes: `include/arcadedb.h`, `target/lib` (Task 7).
- Produces: `examples/c/run.sh` builds and runs the demo, exit code 0 on success. The demo script, in all three languages, is spec 5.5 steps 1 to 8 with these fixed data: types `Person`, `City` (vertex), `LivesIn` (edge), unique index on `Person.name`; people `Ann` (born 1990-05-17, score 0.75, embedding `[0.1, 0.2, 0.3]`) and `Bob` (born 1985-01-02, score 0.5, embedding `[0.3, 0.2, 0.1]`), city `Rome`, both `LivesIn` Rome; the duplicate-key error comes from inserting a second `Ann`.

- [ ] **Step 1: Write `demo.c`** printing each row with a recursive `print_value(arcadedb_value v, int depth)` switching on every `ARCADEDB_KIND_*`, and asserting: the SQL query `SELECT name, born FROM Person WHERE score > :min ORDER BY name` with `min = 0.6` returns exactly one row, `Ann`, `born` of kind DATE `1990-05-17`; the Cypher query `MATCH (p:Person)-[r:LivesIn]->(c:City) RETURN p, r, c.name AS city ORDER BY p.name` returns 2 rows whose `p` is a VERTEX, `r` an EDGE whose `edge_in` equals the RID of Rome, `city` = `"Rome"`; the duplicate insert returns `ARCADEDB_ERROR` with `"category":"DUPLICATED_KEY"` and `"retryable":false`; the parse error returns `"category":"PARSING"`.
- [ ] **Step 2: Run** `examples/c/run.sh`. Expected: exit 0. On Linux also run it under `valgrind --leak-check=full --errors-for-leak-kinds=definite --error-exitcode=1` (Review Focus 5). Expected: exit 0. Fix any failure in the layer it points to and rerun Task 7's smoke test too.
- [ ] **Step 3: Commit** `feat: C demo over the typed ABI`.

### Task 9: Go demo

**Files:**
- Create: `examples/go/go.mod` (module `github.com/ArcadeData/libarcadedb/examples/go`, go 1.22), `examples/go/main.go`, `examples/go/include/arcadedb.h` (byte copy), `examples/go/header_test.go`, `examples/go/run.sh`

**Interfaces:**
- Consumes: the header and `target/lib`.
- Produces: `examples/go/run.sh` runs `go test ./...` then `go run .`; exit 0 on success.

- [ ] **Step 1: Write the failing test** `header_test.go` `TestHeaderMatchesRoot`: reads `include/arcadedb.h` and `../../include/arcadedb.h` and fails with `"examples/go/include/arcadedb.h differs from include/arcadedb.h: copy it"` when the bytes differ. Run `cd examples/go && go test ./...` before copying. Expected: FAIL.
- [ ] **Step 2: Copy the header.** Rerun. Expected: PASS.
- [ ] **Step 3: Write `main.go`**: cgo preamble `#cgo CFLAGS: -I${SRCDIR}/include` and `#cgo LDFLAGS: -L${SRCDIR}/../../target/lib -larcadedb`; `runtime.LockOSThread()` at the top of `main` (comment: a session is bound to the OS thread that opened it); the same script and assertions as Task 8; frees every `char *` with `C.arcadedb_free_string`; `log.Fatal` on any failed assertion.
- [ ] **Step 4: Run** `examples/go/run.sh`. Expected: exit 0.
- [ ] **Step 5: Commit** `feat: Go demo over the typed ABI`.

### Task 10: Rust demo

**Files:**
- Create: `examples/rust/Cargo.toml` (package `arcadedb-demo`, edition 2021, no dependencies), `examples/rust/build.rs`, `examples/rust/src/ffi.rs`, `examples/rust/src/main.rs`, `examples/rust/run.sh`, `scripts/check-rust-ffi.sh`

**Interfaces:**
- Consumes: the header and `target/lib`.
- Produces: `examples/rust/run.sh` runs `cargo run --release`; exit 0 on success. `scripts/check-rust-ffi.sh` exits non-zero when the set of `arcadedb_*` names declared in `src/ffi.rs` differs from the header's, printing the difference.

- [ ] **Step 1: Prerequisite.** Install Rust with `rustup` (stable) if `cargo --version` fails. Ask the user before installing.
- [ ] **Step 2: Write `scripts/check-rust-ffi.sh` and an empty `ffi.rs`.** Run it. Expected: FAIL listing every header function as missing.
- [ ] **Step 3: Write `ffi.rs`**: one `extern "C"` block declaring every header function with `#[repr(C)]`-compatible types (`u64` handles, `i32` status and kinds, `*const c_char`, `*mut *mut c_char`, `usize` lengths); `build.rs` prints `cargo:rustc-link-search=native=../../target/lib` and `cargo:rustc-link-lib=dylib=arcadedb`. Rerun the check. Expected: PASS.
- [ ] **Step 4: Write `main.rs`**: the same script and assertions as Task 8 using the raw declarations in `unsafe` blocks, a small `take_error(*mut c_char) -> String` helper that copies and frees, `std::process::exit(1)` on any failed assertion.
- [ ] **Step 5: Run** `examples/rust/run.sh`. Expected: exit 0.
- [ ] **Step 6: Commit** `feat: Rust demo over the typed ABI`.

### Task 11: CI workflows

**Files:**
- Modify: `.github/workflows/ci.yml`
- Create: `.github/workflows/nightly.yml`, `.github/actions/setup-graalvm/action.yml` (composite: download, sha256 check, export `GRAALVM_HOME`)

**Interfaces:**
- Consumes: `scripts/build-native.sh`, `scripts/check-exports.sh`, `scripts/run-c-smoke.sh`, `scripts/check-rust-ffi.sh`, `examples/*/run.sh`.

- [ ] **Step 1: `ci.yml`**: keep the `jvm` job; add a `native` job on `ubuntu-latest` (needs `jvm`, `timeout-minutes: 120`): setup-graalvm (Linux asset and sha256), setup-go, `dtolnay/rust-toolchain@stable`, then build, exports check, C smoke, the three demos, the Rust FFI check. Triggers: `pull_request` and `push` to `main`.
- [ ] **Step 2: `nightly.yml`**: `schedule` (`cron: "17 2 * * *"`) and `workflow_dispatch`; matrix `os: [ubuntu-latest, macos-15]` x `engine: ["26.11.1", "26.12.1-SNAPSHOT"]`; the same steps as the `native` job, passing `-Darcadedb.version=${{ matrix.engine }}` to the build; on macOS `NATIVE_IMAGE_OPTIONS="-J-Xmx5g -H:NumberOfThreads=2"` and the macOS asset/sha256.
- [ ] **Step 3: Validate.** `actionlint` on both files if available. Push the branch and open a PR in `ArcadeData/libarcadedb`; the PR run of `ci.yml` is green. Trigger `nightly.yml` once with `gh workflow run nightly.yml` and confirm all four legs are green, or report which leg failed and why.
- [ ] **Step 4: Commit** `ci: PR and nightly native builds with demo runs`.
