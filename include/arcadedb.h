/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * libarcadedb: the ArcadeDB engine as a native shared library with a typed C ABI.
 *
 * ABI version 1 (ARCADEDB_ABI_VERSION, checked at run time with arcadedb_abi_version()).
 *
 * STATUS AND ERRORS
 *   Calls that can fail return arcadedb_status: ARCADEDB_OK (0) or ARCADEDB_ERROR (1), and take a trailing
 *   `char **error_json` out-parameter. On ARCADEDB_ERROR it is set to a caller-owned JSON string
 *     {"category": <string>, "retryable": <bool>, "exception": <string>, "message": <string>}
 *   that the caller frees with arcadedb_free_string(). On ARCADEDB_OK it is set to NULL. Passing NULL as
 *   error_json opts out of the detail; the status is still returned.
 *   On ARCADEDB_ERROR every non-NULL out-parameter of the call (a handle, a row, an accessor's outputs) is set to 0,
 *   never left holding the caller's previous value.
 *   - category is the engine's classification (RETRY, DUPLICATED_KEY, PARSING, TIMEOUT, SCHEMA, VALIDATION,
 *     NOT_FOUND, ...), ARGUMENT for a failure the engine never saw (a NULL, closed or forged handle, invalid
 *     UTF-8, a wrong value kind, a call from the wrong thread, any call after arcadedb_shutdown()), and INTERNAL
 *     for anything unclassified.
 *   - retryable is true exactly when category is RETRY (concurrent modification, lock timeout): retry the
 *     transaction without parsing messages.
 *   - exception is the simple class name of the classified cause. No stack trace crosses the boundary.
 *   There is no global or thread-local "last error": the detail travels only through error_json.
 *   Calls that return a value instead of a status (value accessors, arcadedb_params_new) report a failure with
 *   their documented sentinel (NULL, 0 or -1) and no detail.
 *   No Java exception and no crash crosses this boundary: every entry point catches everything. Handles are
 *   integers looked up in a table, so a closed or forged handle yields ARGUMENT instead of a crash.
 *
 * OWNERSHIP
 *   The return type is the rule. A `char *` (mutable) is owned by the caller and freed with
 *   arcadedb_free_string() (it is plain C malloc memory, so arcadedb_free_string() works even after
 *   arcadedb_shutdown()). A `const char *` or `const uint8_t *` is owned by the library and must not be freed:
 *   value strings and bytes are owned by the result row they come from and stay valid until that row is
 *   released (see VALUES). Every input string and buffer is copied; the library never retains a caller pointer.
 *   Handles (arcadedb_database, arcadedb_session, arcadedb_result, arcadedb_value, arcadedb_params) are 64-bit
 *   ids, 0 means none. A database, session or result is released by its close call; a params root by
 *   arcadedb_params_free(); value handles have no free (they belong to their row).
 *
 * THREADING
 *   An arcadedb_database may be shared across threads. An arcadedb_session, its results and their values are
 *   used only from the OS thread that opened the session (enforced: a session call, arcadedb_result_next(_rows) or a
 *   value accessor from another thread fails with ARGUMENT or its sentinel, an arcadedb_result_close from another
 *   thread is ignored and leaves the result open, and nothing runs outside the session's transaction). Distinct
 *   sessions may run on distinct threads concurrently. A params builder is single-threaded. Two sessions of the
 *   same database on the same thread do not share a transaction: while one holds an explicit transaction,
 *   begin/query/command/arcadedb_result_next(_rows) on the other fail with ARGUMENT. Go callers pin the goroutine with runtime.LockOSThread() for the life of a session.
 *   Any thread may call the library; it is attached to the runtime on its first call and stays attached until
 *   it calls arcadedb_thread_release() or the library is shut down.
 *
 * SHUTDOWN
 *   arcadedb_shutdown() closes every open database cleanly (rolling back open transactions) and tears down the
 *   runtime. The library does not run any shutdown hook when the host process exits, so a host that skips
 *   arcadedb_shutdown() leaves its open databases to WAL recovery on the next open. Call it once, last, after
 *   every other thread has stopped calling the library; it must not run concurrently with another call. Threads
 *   that are still attached (they never called arcadedb_thread_release()) do not block it: it detaches them all.
 *   After it, every status call returns ARCADEDB_ERROR with category ARGUMENT and message
 *   "library is shut down", every accessor returns its failure sentinel, and the library cannot be restarted in
 *   the same process.
 */
#ifndef ARCADEDB_H
#define ARCADEDB_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define ARCADEDB_ABI_VERSION 1

/* Handles: 64-bit ids, 0 means none. */
typedef uint64_t arcadedb_database;
typedef uint64_t arcadedb_session;
typedef uint64_t arcadedb_result;
typedef uint64_t arcadedb_value;
typedef uint64_t arcadedb_params;

typedef enum { ARCADEDB_OK = 0, ARCADEDB_ERROR = 1 } arcadedb_status;

/* arcadedb_database_open and arcadedb_database_open_with flags. */
#define ARCADEDB_OPEN_CREATE    1 /* create the database when absent */
#define ARCADEDB_OPEN_READ_ONLY 2 /* open an existing database read-only */

/* Value kinds returned by arcadedb_value_kind(). The codes never change. */
#define ARCADEDB_KIND_NULL     0  /* null; no accessor */
#define ARCADEDB_KIND_BOOL     1  /* arcadedb_value_bool */
#define ARCADEDB_KIND_INT      2  /* Byte, Short, Integer, Long: arcadedb_value_int */
#define ARCADEDB_KIND_FLOAT    3  /* Float, Double, NaN and Inf preserved: arcadedb_value_float */
#define ARCADEDB_KIND_DECIMAL  4  /* BigDecimal, BigInteger: arcadedb_value_string (exact decimal text) */
#define ARCADEDB_KIND_STRING   5  /* arcadedb_value_string (UTF-8, length in bytes) */
#define ARCADEDB_KIND_BYTES    6  /* arcadedb_value_bytes */
#define ARCADEDB_KIND_DATE     7  /* arcadedb_value_date */
#define ARCADEDB_KIND_DATETIME 8  /* arcadedb_value_datetime, arcadedb_value_zone */
#define ARCADEDB_KIND_TIME     9  /* arcadedb_value_time */
#define ARCADEDB_KIND_DURATION 10 /* arcadedb_value_duration */
#define ARCADEDB_KIND_RID      11 /* a record id that is not loaded: arcadedb_value_rid */
#define ARCADEDB_KIND_RECORD   12 /* document, vertex or edge: arcadedb_value_rid, _record_type, _record_kind, _record_properties, _edge_out, _edge_in */
#define ARCADEDB_KIND_LIST     13 /* arcadedb_value_list_len, arcadedb_value_list_get */
#define ARCADEDB_KIND_MAP      14 /* arcadedb_value_map_len, _map_key, _map_value, _map_get */
#define ARCADEDB_KIND_VECTOR   15 /* float[] embedding: arcadedb_value_vector_dim, arcadedb_value_vector_copy */
#define ARCADEDB_KIND_OTHER    16 /* anything else (e.g. a point): arcadedb_value_string gives the engine's text form */

/* Record kinds returned by arcadedb_value_record_kind(). */
#define ARCADEDB_RECORD_DOCUMENT 0
#define ARCADEDB_RECORD_VERTEX   1
#define ARCADEDB_RECORD_EDGE     2

/* ---- Version, memory, library lifetime ---- */

/* Returns ARCADEDB_ABI_VERSION of the loaded library (1). */
int arcadedb_abi_version(void);

/* Frees a caller-owned string (an error_json). Accepts NULL. Works after arcadedb_shutdown(). */
void arcadedb_free_string(char *s);

/* Closes every open database and tears down the runtime. See SHUTDOWN above. Idempotent. */
void arcadedb_shutdown(void);

/* Detaches the calling thread from the runtime (for hosts that create many short-lived threads). Optional:
 * a thread that never calls it stays attached until arcadedb_shutdown(), which detaches it. Close the thread's sessions first: the thread
 * attaches again on its next call as a new runtime thread, and a session opened before the release then fails
 * with ARGUMENT (wrong thread). */
void arcadedb_thread_release(void);

/* ---- Databases ---- */

/* Opens the database at `path` (UTF-8, NUL-terminated). flags: ARCADEDB_OPEN_CREATE creates it when absent;
 * ARCADEDB_OPEN_READ_ONLY opens an existing one read-only. A missing database without ARCADEDB_OPEN_CREATE is
 * ARGUMENT. *out receives the handle. */
arcadedb_status arcadedb_database_open(const char *path, int flags, arcadedb_database *out, char **error_json);

/* arcadedb_database_open with engine settings for this database only: `settings` is a params root whose names are the
 * engine's keys, for example "arcadedb.txWalFlush" (case-insensitive), and whose values are booleans, numbers or strings;
 * 0 means none. The root stays caller-owned and may be freed afterwards. An unknown key, a value the setting does not
 * accept, or a setting that is not database-scoped is ARGUMENT; the database is then not opened and not created.
 * The settings are SAVED WITH THE DATABASE, as by the SQL statement ALTER DATABASE: every later open uses them, by
 * arcadedb_database_open and by an ArcadeDB server too, until they are changed again. The settings saved earlier and not
 * named here keep their value. An open with ARCADEDB_OPEN_READ_ONLY saves nothing: the settings then apply until the close,
 * and arcadedb.dateFormat and arcadedb.dateTimeFormat, which are part of the schema, are ARGUMENT.
 * On an existing database a setting the engine reads only while it opens the database (for example arcadedb.txWalFiles)
 * applies from the next open. The page cache is shared by all databases of the process: its settings (for example
 * arcadedb.maxPageRAM) are accepted and saved, but do not change it.
 * To change a setting of an open database, run ALTER DATABASE with arcadedb_command. */
arcadedb_status arcadedb_database_open_with(const char *path, int flags, arcadedb_params settings, arcadedb_database *out,
                                            char **error_json);

/* Turns read-your-writes on (enabled != 0, the state after every open) or off for all sessions of the database. Off makes
 * large inserts cheaper: a transaction no longer keeps the records it writes in its cache, and a program must not rely on
 * reading its own uncommitted writes. Not saved with the database. May be called from any thread at any time while the
 * database is open; in a transaction that is already open, it applies to the records written after the call. */
arcadedb_status arcadedb_database_set_read_your_writes(arcadedb_database db, uint8_t enabled, char **error_json);

/* Closes the database. Its sessions and results become invalid (later calls on them fail with ARGUMENT); open
 * transactions are discarded. May be called from any thread, but not concurrently with a call in flight on one of
 * the database's sessions, results or values: the caller orders it after those calls return. The rows of its
 * results are released, so every string or byte pointer read from them dangles afterwards. */
arcadedb_status arcadedb_database_close(arcadedb_database db, char **error_json);

/* Restores the backup archive `archive`, which BACKUP DATABASE wrote, to a new database at `path` (both UTF-8,
 * NUL-terminated paths). It does not open the database: call arcadedb_database_open next.
 *   - `archive` is a local file. A URL is ARGUMENT, and so is a file or directory name that contains "..".
 *   - encryption_key is the encryptionKey of the backup (UTF-8, NUL-terminated), or NULL for an archive that is not
 *     encrypted. An empty key is ARGUMENT. Only the default encryption algorithm, AES, is supported.
 *   - It never overwrites: when anything exists at `path`, also an empty directory, the call fails with ARGUMENT.
 *   - A missing, incomplete or damaged archive, and a missing or wrong key, are VALIDATION. A failure to read or write
 *     files, such as a full disk, is INTERNAL.
 * The archive is extracted and checked in a hidden directory next to `path`, `.<name>.restore-<number>`, which gets the
 * name `path` at the end. When the restore fails, that directory is deleted and nothing is left at `path`; missing
 * parent directories that the call created stay. When the process stops during the restore, the hidden directory can stay:
 * it is safe to delete it. May be called from any thread. */
arcadedb_status arcadedb_database_restore(const char *archive, const char *path, const char *encryption_key, char **error_json);

/* ---- Sessions and transactions ---- */

/* Opens a session bound to the calling OS thread. */
arcadedb_status arcadedb_session_open(arcadedb_database db, arcadedb_session *out, char **error_json);

/* Closes the session from its own thread: rolls back an open transaction and closes the session's results. */
arcadedb_status arcadedb_session_close(arcadedb_session s, char **error_json);

/* A session carries at most one explicit transaction. */
arcadedb_status arcadedb_begin(arcadedb_session s, char **error_json);
arcadedb_status arcadedb_commit(arcadedb_session s, char **error_json);
arcadedb_status arcadedb_rollback(arcadedb_session s, char **error_json);

/* ---- Statements ---- */

/* Runs a read-only statement (the engine refuses writes). `language` is the engine's language name: "sql",
 * "opencypher" (or "cypher"), ...; `text` is UTF-8, NUL-terminated; `params` may be 0. On success *out receives
 * a forward-only result; on failure no result is created. Inside an explicit transaction the query sees that
 * transaction's uncommitted writes. */
arcadedb_status arcadedb_query(arcadedb_session s, const char *language, const char *text, const arcadedb_params params,
                               arcadedb_result *out, char **error_json);

/* Runs any statement. Outside an explicit transaction each call runs in its own implicit transaction,
 * committed when the call returns successfully and rolled back on failure (a multi-statement script is one
 * unit), for SQL and Cypher alike. Such an implicit-transaction result is materialized: every row is fetched
 * before the commit, so the whole result is held in memory and an error while fetching fails this call. Inside an
 * explicit transaction the result stays lazy, like a query's. IMPORT DATABASE is the exception: outside an explicit
 * transaction it commits in batches, so a failed import can leave the earlier batches in the database. */
arcadedb_status arcadedb_command(arcadedb_session s, const char *language, const char *text, const arcadedb_params params,
                                 arcadedb_result *out, char **error_json);

/* Runs one statement once per entry of params[0..count) and discards the results: the bulk form of arcadedb_command for
 * loading rows. `params` is an array of `count` params roots (an entry may be 0 for a run without parameters); the
 * roots stay caller-owned and may be freed afterwards. Outside an explicit transaction the whole batch is one
 * implicit transaction: committed when every run succeeded, rolled back on the first failure, so a failed call
 * changes nothing. Inside an explicit transaction the runs join it, and a failure leaves the earlier runs in it: the
 * caller decides to roll back. count 0 does nothing; params may then be NULL. */
arcadedb_status arcadedb_command_batch(arcadedb_session s, const char *language, const char *text, const arcadedb_params *params,
                                       size_t count, char **error_json);

/* ---- Results ----
 * A result is bound to its session and to the transaction it was created in: arcadedb_result_next(_rows) from another
 * thread, after that transaction's commit or rollback, or after the session or database is closed fails with
 * ARGUMENT. Rows of a query, and of a command inside an explicit transaction, are fetched lazily; an error while
 * fetching is reported by arcadedb_result_next(_rows). A command outside an explicit transaction is materialized (see
 * arcadedb_command).
 *
 * A row is a value of kind ARCADEDB_KIND_MAP (a projection: one entry per column, in RETURN/SELECT order), or of
 * kind ARCADEDB_KIND_RECORD when the row is a bare document, vertex or edge. Note: a Cypher RETURN of a single
 * element (`MATCH (p) RETURN p`) comes back as a RECORD row, because the engine returns the element itself
 * without its alias; return a projection (`RETURN p, 1 AS x`, or `RETURN p.name AS name`) to get a MAP row.
 * SQL rows of one result may have different columns. */

/* Sets *row to the next row, or to 0 at the end. Releases the previous row first (see VALUES). */
arcadedb_status arcadedb_result_next(arcadedb_result r, arcadedb_value *row, char **error_json);

/* Reads up to max_rows rows in one call, encoded in one buffer (see ROWS ENCODING): the bulk form of arcadedb_result_next
 * for bindings where a call per value is slow. Sets *buf to the buffer, *len to its length in bytes and *n_rows to the
 * number of rows in it. *n_rows is 0 (and *buf NULL) at the end of the result and only there: a batch may hold fewer
 * rows than max_rows before the end, because it stops after the row that brings it to 16 MiB. max_rows 0, or a NULL buf, len or
 * n_rows, is ARGUMENT.
 * The buffer is owned by the result and valid until the next arcadedb_result_next, arcadedb_result_next_rows or
 * arcadedb_result_close on it. The call releases the previous row or buffer first. It follows the same thread and transaction
 * rules as arcadedb_result_next, and both calls may be mixed on one result: they advance the same position.
 * When fetching or encoding a row fails after other rows of the batch were read, the call succeeds with those rows and the next
 * arcadedb_result_next or arcadedb_result_next_rows on the result reports the error. */
arcadedb_status arcadedb_result_next_rows(arcadedb_result r, size_t max_rows, const uint8_t **buf, size_t *len, size_t *n_rows,
                                          char **error_json);

/* ROWS ENCODING
 *   The buffer is *n_rows values back to back, one per row. Integers and floats are little-endian (two's complement, IEEE
 *   754) and unaligned; there is no padding. The encoding holds what the value accessors return, and never changes within an
 *   ABI version.
 *     value  = u8 kind (ARCADEDB_KIND_*), then by kind:
 *       NULL                    nothing
 *       BOOL                    u8 (0 or 1)
 *       INT                     i64
 *       FLOAT                   f64
 *       DECIMAL, STRING, OTHER  text
 *       BYTES                   u32 length, the bytes
 *       DATE                    i32 year, u8 month, u8 day
 *       DATETIME                i64 epoch_seconds, i32 nanos, u8 has_offset, i32 offset_seconds, text zone id (empty: none)
 *       TIME                    i64 nanos_of_day, u8 has_offset, i32 offset_seconds
 *       DURATION                i64 seconds, i32 nanos
 *       RID                     rid
 *       RECORD                  u8 record kind (ARCADEDB_RECORD_*), name type, rid, for an EDGE rid out and rid in,
 *                               then the properties: u32 count, count times (name key, value)
 *       LIST                    u32 count, count times value
 *       MAP                     u32 count, count times (name key, value)
 *       VECTOR                  u32 dimension, dimension times f32
 *     text   = u32 length in bytes, the UTF-8 bytes (they may contain NUL; no terminating NUL)
 *     rid    = i32 bucket, i64 position
 *     name   = u32 id, and only when id equals the number of names read so far in this buffer: text, the name of that id.
 *              Ids count up from 0 and every buffer starts again at 0, so a name's text is in the buffer once. */

/* Closes the result and releases its current row or buffer. Accepts 0 and an already closed result. A call from a thread
 * other than the session's is ignored (the result stays open), unless the session or database is already closed. */
void arcadedb_result_close(arcadedb_result r);

/* ---- Values ----
 * Value handles are owned by their result row: a value handle, and every string or byte pointer read from it, is
 * valid until the next arcadedb_result_next, _next_rows or arcadedb_result_close on that result, whichever comes first; after
 * that the handle fails with ARGUMENT. Child values (list items, map values, record properties) belong to the same
 * row. There is no per-value free.
 * A typed accessor called on the wrong kind, from another thread or on an invalid handle fails (ARGUMENT for status
 * calls, the sentinel otherwise); a failed status accessor sets its non-NULL out-pointers to 0. Status accessors skip
 * out-pointers that are NULL. */

/* The ARCADEDB_KIND_* of the value, or -1 for an invalid handle. */
int arcadedb_value_kind(arcadedb_value v);

arcadedb_status arcadedb_value_bool(arcadedb_value v, uint8_t *out, char **error_json);
arcadedb_status arcadedb_value_int(arcadedb_value v, int64_t *out, char **error_json);
arcadedb_status arcadedb_value_float(arcadedb_value v, double *out, char **error_json);

/* The UTF-8 bytes of a STRING, the exact decimal text of a DECIMAL, the engine's text form of an OTHER. *len (may be
 * NULL) receives the length in bytes; the text may contain NUL bytes and callers must not rely on a terminating
 * NUL. Returns NULL on the wrong kind or an invalid handle. Owned by the row. */
const char *arcadedb_value_string(arcadedb_value v, size_t *len);

/* The bytes of a BYTES value; *len (may be NULL) receives the length. NULL on failure. Owned by the row. */
const uint8_t *arcadedb_value_bytes(arcadedb_value v, size_t *len);

arcadedb_status arcadedb_value_date(arcadedb_value v, int32_t *year, int32_t *month, int32_t *day, char **error_json);

/* A DATETIME as epoch seconds and nanos. has_offset = 0: a local date-time, epoch_seconds is the wall time read as
 * UTC. has_offset = 1: an instant, with its offset (and, see arcadedb_value_zone, possibly a zone id). */
arcadedb_status arcadedb_value_datetime(arcadedb_value v, int64_t *epoch_seconds, int32_t *nanos, int32_t *offset_seconds,
                                        uint8_t *has_offset, char **error_json);

/* The zone id of a zoned DATETIME (UTF-8, NUL-terminated), or NULL when it has none. Owned by the row. */
const char *arcadedb_value_zone(arcadedb_value v);

arcadedb_status arcadedb_value_time(arcadedb_value v, int64_t *nanos_of_day, int32_t *offset_seconds, uint8_t *has_offset,
                                    char **error_json);
arcadedb_status arcadedb_value_duration(arcadedb_value v, int64_t *seconds, int32_t *nanos, char **error_json);

/* The record id of a RID or a RECORD. */
arcadedb_status arcadedb_value_rid(arcadedb_value v, int32_t *bucket, int64_t *position, char **error_json);

/* The type name of a RECORD (UTF-8, NUL-terminated), NULL on failure. Owned by the row. */
const char *arcadedb_value_record_type(arcadedb_value v);

/* ARCADEDB_RECORD_DOCUMENT, _VERTEX or _EDGE, or -1 on failure. */
int arcadedb_value_record_kind(arcadedb_value v);

/* The properties of a RECORD as a MAP value, 0 on failure. */
arcadedb_value arcadedb_value_record_properties(arcadedb_value v);

/* The out and in vertex RIDs of an edge RECORD. */
arcadedb_status arcadedb_value_edge_out(arcadedb_value v, int32_t *bucket, int64_t *position, char **error_json);
arcadedb_status arcadedb_value_edge_in(arcadedb_value v, int32_t *bucket, int64_t *position, char **error_json);

/* LIST: the element count (0 on failure) and the element at index i (0 on failure or out of range). */
size_t arcadedb_value_list_len(arcadedb_value v);
arcadedb_value arcadedb_value_list_get(arcadedb_value v, size_t i);

/* MAP: the entry count (0 on failure); the key of entry i (UTF-8, *len bytes, may be NULL, NULL on failure, owned by
 * the row); the value of entry i (0 on failure); the value under a NUL-terminated UTF-8 key (0 when absent). The
 * iteration order is the engine's: a projection row's columns come in RETURN/SELECT order. */
size_t arcadedb_value_map_len(arcadedb_value v);
const char *arcadedb_value_map_key(arcadedb_value v, size_t i, size_t *len);
arcadedb_value arcadedb_value_map_value(arcadedb_value v, size_t i);
arcadedb_value arcadedb_value_map_get(arcadedb_value v, const char *key);

/* VECTOR: the dimension (0 on failure), and a copy of the components into dst, which holds dim floats; dim must be at
 * least arcadedb_value_vector_dim(v). */
size_t arcadedb_value_vector_dim(arcadedb_value v);
arcadedb_status arcadedb_value_vector_copy(arcadedb_value v, float *dst, size_t dim, char **error_json);

/* ---- Params builder ----
 * A caller-owned root map; children created by _put_list/_put_map are owned by the root and freed with it. Every input
 * is copied. In a map, `name` is the parameter name (UTF-8, NUL-terminated; `$name` in Cypher, `:name` in SQL) and a
 * repeated name replaces the earlier value. In a list child, `name` must be NULL and elements are appended in order.
 * Positional SQL parameters (`?`) are not supported in ABI version 1. */

/* A new root, or 0 on failure. */
arcadedb_params arcadedb_params_new(void);

/* Frees a root and all its children. Accepts 0. */
void arcadedb_params_free(arcadedb_params p);

arcadedb_status arcadedb_params_put_null(arcadedb_params p, const char *name, char **error_json);
arcadedb_status arcadedb_params_put_bool(arcadedb_params p, const char *name, uint8_t value, char **error_json);
arcadedb_status arcadedb_params_put_int(arcadedb_params p, const char *name, int64_t value, char **error_json);
arcadedb_status arcadedb_params_put_float(arcadedb_params p, const char *name, double value, char **error_json);

/* Exact decimal text (e.g. "12.50"), NUL-terminated. */
arcadedb_status arcadedb_params_put_decimal(arcadedb_params p, const char *name, const char *text, char **error_json);

/* UTF-8 text of len bytes; it may contain NUL bytes. A NULL value (len must then be 0) stores null, not "". */
arcadedb_status arcadedb_params_put_string(arcadedb_params p, const char *name, const char *value, size_t len, char **error_json);
arcadedb_status arcadedb_params_put_bytes(arcadedb_params p, const char *name, const uint8_t *value, size_t len, char **error_json);

/* A local date. */
arcadedb_status arcadedb_params_put_date(arcadedb_params p, const char *name, int32_t year, int32_t month, int32_t day,
                                         char **error_json);

/* has_offset = 0: a local date-time, epoch_seconds is the wall time read as UTC. Otherwise an instant: with a non-NULL
 * zone_id (e.g. "Europe/Rome") a zoned date-time, else an offset date-time at offset_seconds. Reads back the same way
 * through arcadedb_value_datetime and arcadedb_value_zone. */
arcadedb_status arcadedb_params_put_datetime(arcadedb_params p, const char *name, int64_t epoch_seconds, int32_t nanos,
                                             int32_t offset_seconds, uint8_t has_offset, const char *zone_id, char **error_json);

arcadedb_status arcadedb_params_put_rid(arcadedb_params p, const char *name, int32_t bucket, int64_t position, char **error_json);
arcadedb_status arcadedb_params_put_vector(arcadedb_params p, const char *name, const float *value, size_t dim, char **error_json);

/* Adds an empty list or map under name and sets *child to it; fill it with _put_* calls on *child. */
arcadedb_status arcadedb_params_put_list(arcadedb_params p, const char *name, arcadedb_params *child, char **error_json);
arcadedb_status arcadedb_params_put_map(arcadedb_params p, const char *name, arcadedb_params *child, char **error_json);

#ifdef __cplusplus
}
#endif

#endif /* ARCADEDB_H */
