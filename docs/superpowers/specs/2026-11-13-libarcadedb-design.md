# libarcadedb: the ArcadeDB engine as a native shared library with a typed C ABI

Status: design, awaiting approval
Date: 2026-11-13
Target repository: `ArcadeData/libarcadedb` (new). This document lives in the main repository only until that repository
exists; it moves there as its first commit.

## 1. Intent

Ship the ArcadeDB engine as a native shared library (`libarcadedb.so` / `.dylib` / `.dll`) with a stable, typed C ABI, so
any language with a C FFI can embed ArcadeDB in-process: no server, no JVM, no network hop, SQL and openCypher.

The trigger is Relate (`github.com/relatedb/relate`, Apache-2.0, Rust, released November 2026): an embedded Cypher graph
database whose single C ABI is wrapped by Go, JS, Java and Swift clients. ArcadeDB already has the engine and a proven
GraalVM native-image shared-library build (in `ArcadeData/arcadedb-python`, `native/`), but that build is private to Python
(ctypes-shaped `arcadedb_n_*` symbols, no header, a process-global error slot). `libarcadedb` is the language-neutral
version of it.

## 2. Goals, non-goals, anti-goals

Goals (this first version, a "working proof"):

- A new repository `libarcadedb` that builds the engine into a GraalVM native-image shared library.
- A typed C ABI, versioned (`arcadedb_abi_version()`), described by a hand-written header `include/arcadedb.h` that states
  the ownership, threading and error contracts.
- Three runnable demo programs over the ABI: C, Go (cgo) and Rust (raw `extern "C"` FFI). Each opens a database, creates a
  small graph, runs SQL and Cypher with typed parameters, walks the typed results, uses a transaction, and shows a
  classified error.
- CI that proves it: JVM unit tests of the logic, and the native build plus the three demos on Linux x64 (every PR) and
  macOS arm64 (nightly).

Non-goals (now):

- Publishing: no tagged release archives, no package registry, no README marketing against Relate. That is the next
  milestone, once the demos have shaken out the ABI.
- Idiomatic Go/Rust bindings (safe wrappers, iterators, published module/crate). The demos call the C ABI directly.
- Linux arm64 and Windows x64 legs (they come with the public release milestone).
- Server, HTTP, Studio, HA, wire protocols (Bolt, PostgreSQL, Redis, MongoDB, gRPC), MCP, Gremlin, GraphQL, GraalVM
  JS/Truffle (polyglot) scripting.
- Replacing the native build in `arcadedb-python` (decision "B": the two stay independent for now; `libarcadedb` may become
  its upstream later).
- WASM, a single-file database format, an in-memory database URI (the engine has no in-memory storage mode).
- Moving the server binary build (`native/` in the main repository). It stays where it is.

Anti-goals (failure even if it technically works):

- A JSON value channel. Relate shipped one and had to break its ABI to remove it (their ADR-0502): JSON loses types at
  depth (nested temporals become strings, a user map with a tag key looks like an entity, NaN/Inf are lost) and every
  client grew repair hacks. JSON is allowed only for the error detail.
- A process-global or thread-local "last error" slot. It is not async-safe (an async FFI call on a worker thread loses its
  error) and the arcadedb-python `arcadedb_last_error` is already racy between threads.
- Exposing GraalVM internals to callers (`IsolateThread`, `graal_create_isolate`) in the public ABI.
- A Java exception or a crash escaping across the C boundary.

## 3. Constraints

- License: Apache-2.0. Dependencies follow the main repository's allow-list. The native-image build settings,
  substitutions and reachability metadata are adapted from `arcadedb-python/native` (Apache-2.0); credit it in `NOTICE`.
- GraalVM Community Edition only (no Oracle GraalVM features such as `--emit build-report` or G1 in native images).
  Pin the same builder as arcadedb-python (25.4.4.1.1, installed from the graalvm-ce-builds tarball) because the
  workarounds below were proven on it (designer's call; the main repository's `native/` stays on its own pin).
- Engine dependency: `com.arcadedb:arcadedb-engine` from Maven Central, pinned to a release (26.11.1 to start). A nightly CI
  job builds against the current `-SNAPSHOT` from the Sonatype snapshot repository, so an engine change that breaks the
  native build is seen within a day.
- Exclude from the engine's dependency graph: `org.graalvm.js:*`, `org.graalvm.truffle:*`, `org.graalvm.regex:*`,
  `org.graalvm.shadowed:icu4j` (the same exclusions arcadedb-python uses). Lucene (full-text) and jvector (vector indexes)
  stay: they are part of the engine.
- Known native-image traps already solved in arcadedb-python, to carry over: `-H:-VectorAPISupport` (CE crash
  oracle/graal#14751), the jvector `cnative` substitutions, the wildfly `HostName` substitution and run-time init, the
  slf4j build-time init list, `-Dsun.misc.unsafe.memory.access=allow` in `JavaArgs`, the XML message resource bundle, and
  the reachability metadata. Re-derive the metadata for the smaller dependency set rather than copying it blindly.

## 4. Approaches considered

| Approach | Trade-off | Outcome |
|---|---|---|
| JSON in/out over `@CEntryPoint` (the arcadedb-python model) | ~10 functions, fastest to ship; loses types at depth, no async-safe errors, a v2 break is foreseeable | Rejected |
| **Typed ABI: opaque handles, a value walker, a typed params builder, error JSON in a per-call out-parameter** (Relate's v2 model) | ~40 functions; no type loss, async-safe errors, no foreseeable break | **Chosen** |
| JNI-style generic object API (handles to Java objects, calls by name) | Generic, slow, leaks Java semantics into C | Rejected |

Repository placement:

| Option | Outcome |
|---|---|
| New module in the main repository | Rejected: Go, Rust and C toolchains do not belong in the Maven reactor, and the library has its own release cadence |
| **Dedicated repository `libarcadedb`** | **Chosen**. Native builds in the main repository already run only nightly and on release, so no per-PR signal is lost; matches `arcadedb-drivers` and `arcadedb-python` |
| Move `native/` (server binary) too | Rejected: it ships with every server release and its reflection features track server code |

## 5. Design

### 5.1 Repository layout

```
libarcadedb/
  pom.xml                     Maven build, native-image under a profile
  src/main/java/com/arcadedb/nativelib/
    NativeLibApi.java         all logic, plain Java, no GraalVM types: open, query, value walking, params, errors
    entry/...                 thin @CEntryPoint layer: C type conversion only, delegates to NativeLibApi
  src/main/c/shim.c           public arcadedb_* symbols: isolate management, then calls the raw entry points (5.3)
  src/main/resources/META-INF/native-image/...   build args, reachability metadata
  src/test/java/...           JUnit tests of NativeLibApi on the JVM
  include/arcadedb.h          hand-written public header, the contract
  examples/c/                 demo.c + build script
  examples/go/                go.mod, main.go, include/arcadedb.h (byte-identical copy), header_test.go
  examples/rust/              Cargo.toml, build.rs (link search path), src/main.rs (hand-written extern "C" block)
  .github/workflows/          ci.yml (PR), nightly.yml (snapshot engine)
  NOTICE, LICENSE, README.md
```

### 5.2 The C ABI (version 1)

Prefix `arcadedb_`. Status-returning calls return `arcadedb_status` (`ARCADEDB_OK = 0`, `ARCADEDB_ERROR = 1`) and take a
trailing `char **error_json` out-parameter.

Version and memory:

- `int arcadedb_abi_version(void)`: returns `1`.
- `void arcadedb_free_string(char *s)`: frees every caller-owned string.

Database:

- `arcadedb_status arcadedb_database_open(const char *path, int flags, arcadedb_database *out, char **error_json)`, flags
  `ARCADEDB_OPEN_CREATE` (create if absent) and `ARCADEDB_OPEN_READ_ONLY`.
- `arcadedb_status arcadedb_database_close(arcadedb_database db)`.

Sessions (decided: a session handle, like Relate's `connection`, so async hosts are not tied to OS threads by the ABI):

- `arcadedb_status arcadedb_session_open(arcadedb_database db, arcadedb_session *out, char **error_json)`.
- `arcadedb_status arcadedb_session_close(arcadedb_session s)`: rolls back an open transaction, closes the session's results.
- A session carries at most one transaction: `arcadedb_begin(s, &err)`, `arcadedb_commit(s, &err)`,
  `arcadedb_rollback(s, &err)`.
- v1 rule: a session is used only from the OS thread that opened it; a call from another thread returns `ARCADEDB_ERROR`
  with category `ARGUMENT` (it never silently runs outside the session's transaction). This matches the engine's
  thread-local transaction context. A later version may lift the rule (e.g. by carrying the context across threads or
  running each session on its own Java thread) without changing any signature. Go callers pin with
  `runtime.LockOSThread` for the life of a session; the Go demo shows it.

Statements:

- `arcadedb_status arcadedb_query(arcadedb_session s, const char *language, const char *text, const arcadedb_params params,
  arcadedb_result *out, char **error_json)`: read-only (the engine's `query`, which refuses writes).
- `arcadedb_status arcadedb_command(...)`: same signature, any statement (the engine's `command`).
- `language` is the engine's language name: `"sql"`, `"opencypher"` (plus `"cypher"` as an alias, whatever the engine
  accepts). `params` may be NULL.
- A statement failure (parse error, constraint violation, conflict) returns `ARCADEDB_ERROR` and fills `error_json`; no
  result is created.
- Outside an explicit `arcadedb_begin`, each `arcadedb_command` call runs in its own implicit transaction, committed when
  the call returns successfully and rolled back on failure; a multi-statement script is one unit. This is the same for SQL
  and Cypher (the library wraps the call, it does not rely on per-language defaults). Inside an explicit transaction,
  `arcadedb_query` sees that transaction's uncommitted writes. (Builder-check answer, designer's call.)
- Result lifetime (designer's call): a result is bound to its session and to the transaction it was created in.
  `arcadedb_result_next` from another thread, after that transaction's commit/rollback, or after the session or database is
  closed returns
  `ARCADEDB_ERROR` with category `ARGUMENT`. Results stay lazy. A result created by an implicit-transaction `query` reads
  outside any transaction, like the engine's own `query`.

Library lifetime (designer's call, additive):

- `void arcadedb_shutdown(void)`: closes every open database cleanly and tears down the isolate. GraalVM shared libraries
  do not run Java shutdown hooks at host exit, so a host that skips it leaves unclosed databases to WAL recovery on the
  next open. The header says so; every demo calls it.
- `void arcadedb_thread_release(void)`: detaches the calling thread from the isolate (for hosts that create many
  short-lived threads). Optional: a thread that never calls it stays attached until shutdown.

Results are a forward cursor, not a materialized table, because the engine's `ResultSet` is lazy and SQL rows can be
heterogeneous (rows of one SQL result may have different properties):

- `arcadedb_status arcadedb_result_next(arcadedb_result r, arcadedb_value *row, char **error_json)`: sets `*row` to the
  next row (a value of kind `MAP`, or `RECORD` when the row is a bare document/vertex/edge), or to NULL at the end. An
  error while fetching (lazy execution) is reported here.
- `void arcadedb_result_close(arcadedb_result r)`: accepts NULL.

Value walker. `arcadedb_value` handles are owned by their result. A handle is valid until the next
`arcadedb_result_next` or `arcadedb_result_close` on that result, whichever comes first (row-scoped, so a large result
does not pin every row in memory). There is no per-value free.

- `int arcadedb_value_kind(arcadedb_value v)`, one of:

| Kind | Engine values | Accessors |
|---|---|---|
| `NULL` | null | none |
| `BOOL` | Boolean | `arcadedb_value_bool(v, uint8_t *out)` |
| `INT` | Byte, Short, Integer, Long | `arcadedb_value_int(v, int64_t *out)` |
| `FLOAT` | Float, Double (NaN and Inf preserved) | `arcadedb_value_float(v, double *out)` |
| `DECIMAL` | BigDecimal, BigInteger | `arcadedb_value_string(v, size_t *len)` (exact decimal text) |
| `STRING` | String, Character, enum | `arcadedb_value_string(v, size_t *len)` (UTF-8, not NUL-terminated by contract; `len` is bytes) |
| `BYTES` | byte[], Binary | `arcadedb_value_bytes(v, size_t *len)` |
| `DATE` | LocalDate, `DATE`-typed java.util.Date | `arcadedb_value_date(v, int32_t *y, int32_t *m, int32_t *d)` |
| `DATETIME` | LocalDateTime, ZonedDateTime, OffsetDateTime, Instant, java.util.Date | `arcadedb_value_datetime(v, int64_t *epoch_seconds, int32_t *nanos, int32_t *offset_seconds, uint8_t *has_offset)`; `arcadedb_value_zone(v)` returns the zone id or NULL |
| `TIME` | LocalTime, OffsetTime | `arcadedb_value_time(v, int64_t *nanos_of_day, int32_t *offset_seconds, uint8_t *has_offset)` |
| `DURATION` | Duration | `arcadedb_value_duration(v, int64_t *seconds, int32_t *nanos)` |
| `RID` | RID / Identifiable that is not loaded | `arcadedb_value_rid(v, int32_t *bucket, int64_t *position)` |
| `RECORD` | Document, Vertex, Edge | `arcadedb_value_rid`, `arcadedb_value_record_type(v)` (type name), `arcadedb_value_record_kind(v)` (`DOCUMENT`/`VERTEX`/`EDGE`), `arcadedb_value_record_properties(v)` (a `MAP` value), `arcadedb_value_edge_out(v, ...)` / `_edge_in(v, ...)` (RIDs, edges only) |
| `LIST` | List, Set, Object[], primitive arrays other than float[] | `arcadedb_value_list_len(v)`, `arcadedb_value_list_get(v, i)` |
| `MAP` | Map, Result (projection row), embedded document | `arcadedb_value_map_len(v)`, `arcadedb_value_map_key(v, i, size_t *len)`, `arcadedb_value_map_value(v, i)`, `arcadedb_value_map_get(v, const char *key)` |
| `VECTOR` | float[] (vector embeddings) | `arcadedb_value_vector_dim(v)`, `arcadedb_value_vector_copy(v, float *dst, size_t dim)` |
| `OTHER` | anything else (e.g. a point/shape) | `arcadedb_value_string(v, ...)` (the engine's `toString()`), so nothing is ever dropped |

- Each typed accessor returns `ARCADEDB_ERROR` when called on the wrong kind (and writes nothing).
- Map iteration order is the engine's (insertion order for a projection row, so a row's columns come in RETURN/SELECT
  order).

Params builder (caller-owned root; children are owned by the root; every input is copied, never retained):

- `arcadedb_params arcadedb_params_new(void)`, `void arcadedb_params_free(arcadedb_params p)`.
- Putters, each `(arcadedb_params p, const char *name, ..., char **error_json)`: `_put_null`, `_put_bool`, `_put_int`
  (int64), `_put_float` (double), `_put_decimal` (text), `_put_string` (ptr + len), `_put_bytes` (ptr + len), `_put_date`,
  `_put_datetime` (epoch seconds, nanos, optional offset), `_put_rid` (bucket, position), `_put_vector` (float*, dim),
  `_put_list(p, name, arcadedb_params *child, ...)` and `_put_map(p, name, arcadedb_params *child, ...)`.
- A list child is filled with `_put_*` calls whose `name` is NULL (appended in order).
- Datetime mapping (designer's call): `_put_datetime(p, name, epoch_seconds, nanos, offset_seconds, has_offset, const char
  *zone_id, ...)`. `has_offset = 0` produces a `LocalDateTime` and `epoch_seconds` is the wall time read as UTC; with a
  non-NULL `zone_id` it produces a `ZonedDateTime`; otherwise an `OffsetDateTime`. Reading back uses the same rules
  (`arcadedb_value_datetime` + `arcadedb_value_zone`), so every kind round-trips without loss. `_put_date` produces a
  `LocalDate`.
- Parameters are named (`$name` in Cypher, `:name` in SQL). Positional SQL parameters (`?`) are out of scope for v1.

Error detail, the JSON in `error_json` (caller-owned, freed with `arcadedb_free_string`); NULL out-param opts out:

```json
{"category": "RETRY", "retryable": true, "exception": "ConcurrentModificationException", "message": "..."}
```

- `category` is the engine's own single classification, `com.arcadedb.exception.ErrorCategory.of(Throwable)` (RETRY,
  DUPLICATED_KEY, PARSING, TIMEOUT, SCHEMA, VALIDATION, NOT_FOUND, ...), plus `ARGUMENT` for a failure the engine never saw
  (NULL or stale handle, invalid UTF-8, wrong value kind) and `INTERNAL` for anything unclassified.
- `retryable` is true exactly for category `RETRY` (the `NeedRetryException` family: concurrent modification, lock
  timeout), so a caller's retry loop never has to parse messages.
- `exception` is the simple class name of the classified cause (`ErrorCategory.classifiedCause`). No stack traces cross
  the boundary.

Contracts the header states and the implementation enforces:

- Ownership: the return type is the rule. `char *` (mutable) is caller-owned and freed with `arcadedb_free_string`;
  `const char *` is owned by the library (by the result, for value strings) and must not be freed.
- Threading: an `arcadedb_database` may be shared across threads. An `arcadedb_session`, its results and their values are
  used only from the thread that opened the session (v1; enforced). Distinct sessions may run on distinct threads
  concurrently. A params builder is single-threaded.
- Failure safety: every entry point catches `Throwable`; nothing propagates into C. Handles are integers looked up in a
  table, so a closed or forged handle yields `ARCADEDB_ERROR` with category `ARGUMENT` instead of a crash.

### 5.3 Hiding the GraalVM isolate

GraalVM `@CEntryPoint` methods take an `IsolateThread` as their first argument, and a C caller has to create the isolate
and attach each thread itself. The public ABI must not show that (anti-goal). Design:

- The Java entry points are exported under internal names (`arcadedb__raw_*`), each taking the `IsolateThread` first.
- A small C shim (`src/main/c/shim.c`) defines the public `arcadedb_*` symbols. On the first call it creates one isolate for
  the process (guarded by a once-flag); on each call it gets the current thread's `IsolateThread`
  (`graal_get_current_thread`), attaching the thread (`graal_attach_thread`) if it is not attached yet, then calls the raw
  entry point.
- The shim is compiled to an object file and linked into the same shared library through native-image linker options, so
  callers load one library. If that link step proves impossible on a platform, the fallback is a second small library
  (`libarcadedb` = shim, depending on `libarcadedb_core` = the image); the header and public symbols do not change.
- The header declares only the public symbols. A CI check fails the build if the shared library does not export every
  function the header declares.

### 5.4 Java layering and tests

- `NativeLibApi` holds all behavior in plain Java: database table, transaction calls, the statement call, the cursor and
  the row-scoped value table, kind mapping, params building, error classification and JSON. It has no GraalVM types, so
  JUnit tests drive it on a normal JVM (`mvn verify`, fast, every PR). The tests cover each value kind in both directions,
  nested values (a temporal inside a list inside a map), row-scoped handle invalidation, every error category the
  demos rely on, and that no exception escapes any method.
- The `@CEntryPoint` layer only converts C types (`CCharPointer`, out-parameter pointers) and delegates. It holds no logic,
  so the native smoke tests (the demos) are enough for it.

### 5.5 The demos

Each demo (C, Go, Rust) does the same script against a fresh temporary directory, and exits non-zero on any unexpected
outcome, so CI can run it as a test:

1. Check `arcadedb_abi_version() == 1`.
2. Open with `ARCADEDB_OPEN_CREATE` and open a session (the Go demo pins its goroutine with `runtime.LockOSThread`).
3. SQL: create vertex types `Person`, `City`, edge type `LivesIn`.
4. Cypher with typed params in a transaction: create two people (name STRING, born DATE, score FLOAT, embedding VECTOR)
   and a city, and connect them.
5. SQL query with a named parameter; walk rows as `MAP`, printing every column by kind.
6. Cypher query returning nodes, a relationship and a projection; walk `RECORD` values (type, kind, RID, properties) and
   nested lists/maps.
7. Trigger a parse error and a duplicate-key error; print the classified `error_json`, check `category` and `retryable`.
8. Close the result handles, the session and the database; free every string; call `arcadedb_shutdown()`.

The Go demo carries `include/arcadedb.h` as a byte-identical copy, checked by a Go test (`header_test.go`). The Rust demo
declares its `extern "C"` block by hand (no `bindgen`, to keep the toolchain small); a CI step diffs its function names
against the header's.

### 5.6 CI

- The repository is private for now, where macOS runner minutes are billed at a multiple of Linux (designer's call to
  keep cost down):
- `ci.yml` (every PR): `mvn verify` (JVM tests), the native build, the exported-symbol check and the three demos, on Linux
  x64 only.
- `nightly.yml` (schedule + manual dispatch): Linux x64 and macOS arm64, against both the pinned engine release and the
  engine `-SNAPSHOT`.
- Runner sizing follows arcadedb-python's experience: the macOS runner caps the native-image builder (`-J-Xmx5g`,
  `-H:NumberOfThreads=2`).

## 6. Left to the builder

- Exact Maven plugin wiring, native-image flags beyond those listed in section 3, and how the reachability metadata is
  regenerated (tracing agent over the JVM tests is the expected route).
- Handle representation (64-bit ids into a table is the stated contract; the table's structure is free).
- Exact enum values and C type spellings in the header, as long as the contracts in 5.2 hold.
- Go and Rust toolchain versions; how the demos locate the built library (environment variable or relative path).
- Whether `arcadedb_value_string` additionally NUL-terminates (callers must not rely on it either way).
