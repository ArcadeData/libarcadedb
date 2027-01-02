/* SPDX-License-Identifier: Apache-2.0 */
/*
 * The public arcadedb_* API over the image's arcadedb__raw_* entry points: it hides the GraalVM isolate (spec 5.3).
 * One isolate per process, created on first use; each call attaches the calling thread when it is not attached yet.
 * This file does not include the generated graal_isolate.h, so it compiles before the image exists.
 */
/* strdup is POSIX, not C11: glibc hides it under -std=c11 unless a feature macro asks for it */
#define _POSIX_C_SOURCE 200809L
#include "arcadedb.h"

#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>
#ifdef _WIN32
#include <windows.h>
#define strdup _strdup
#else
#include <pthread.h>
#endif

/* ---- the GraalVM isolate API this shim uses (from graal_isolate.h, opaque here) ---- */
typedef struct graal_isolate_t graal_isolate_t;
typedef struct graal_isolatethread_t graal_isolatethread_t;
typedef struct graal_create_isolate_params_t graal_create_isolate_params_t;

int graal_create_isolate(graal_create_isolate_params_t *params, graal_isolate_t **isolate, graal_isolatethread_t **thread);
int graal_attach_thread(graal_isolate_t *isolate, graal_isolatethread_t **thread);
graal_isolatethread_t *graal_get_current_thread(graal_isolate_t *isolate);
int graal_detach_thread(graal_isolatethread_t *thread);
int graal_detach_all_threads_and_tear_down_isolate(graal_isolatethread_t *thread);

/* ---- the raw entry points (RawEntryPoints.java): the IsolateThread first, otherwise the public signature ---- */
typedef graal_isolatethread_t T;
int arcadedb__raw_abi_version(T *t);
int arcadedb__raw_shutdown(T *t);
int arcadedb__raw_database_open(T *t, const char *path, int flags, arcadedb_database *out, char **error_json);
int arcadedb__raw_database_open_with(T *t, const char *path, int flags, arcadedb_params settings, arcadedb_database *out,
                                     char **error_json);
int arcadedb__raw_database_set_read_your_writes(T *t, arcadedb_database db, uint8_t enabled, char **error_json);
int arcadedb__raw_database_close(T *t, arcadedb_database db, char **error_json);
int arcadedb__raw_database_restore(T *t, const char *archive, const char *path, const char *encryption_key, char **error_json);
int arcadedb__raw_session_open(T *t, arcadedb_database db, arcadedb_session *out, char **error_json);
int arcadedb__raw_session_close(T *t, arcadedb_session s, char **error_json);
int arcadedb__raw_begin(T *t, arcadedb_session s, char **error_json);
int arcadedb__raw_commit(T *t, arcadedb_session s, char **error_json);
int arcadedb__raw_rollback(T *t, arcadedb_session s, char **error_json);
int arcadedb__raw_query(T *t, arcadedb_session s, const char *language, const char *text, arcadedb_params params,
                        arcadedb_result *out, char **error_json);
int arcadedb__raw_command(T *t, arcadedb_session s, const char *language, const char *text, arcadedb_params params,
                          arcadedb_result *out, char **error_json);
int arcadedb__raw_command_batch(T *t, arcadedb_session s, const char *language, const char *text, const arcadedb_params *params,
                                size_t count, char **error_json);
int arcadedb__raw_result_next(T *t, arcadedb_result r, arcadedb_value *row, char **error_json);
int arcadedb__raw_result_next_rows(T *t, arcadedb_result r, size_t max_rows, const uint8_t **buf, size_t *len, size_t *n_rows,
                                   char **error_json);
void arcadedb__raw_result_close(T *t, arcadedb_result r);
int arcadedb__raw_value_kind(T *t, arcadedb_value v);
int arcadedb__raw_value_bool(T *t, arcadedb_value v, uint8_t *out, char **error_json);
int arcadedb__raw_value_int(T *t, arcadedb_value v, int64_t *out, char **error_json);
int arcadedb__raw_value_float(T *t, arcadedb_value v, double *out, char **error_json);
const char *arcadedb__raw_value_string(T *t, arcadedb_value v, size_t *len);
const uint8_t *arcadedb__raw_value_bytes(T *t, arcadedb_value v, size_t *len);
int arcadedb__raw_value_date(T *t, arcadedb_value v, int32_t *year, int32_t *month, int32_t *day, char **error_json);
int arcadedb__raw_value_datetime(T *t, arcadedb_value v, int64_t *epoch_seconds, int32_t *nanos, int32_t *offset_seconds,
                                 uint8_t *has_offset, char **error_json);
const char *arcadedb__raw_value_zone(T *t, arcadedb_value v);
int arcadedb__raw_value_time(T *t, arcadedb_value v, int64_t *nanos_of_day, int32_t *offset_seconds, uint8_t *has_offset,
                             char **error_json);
int arcadedb__raw_value_duration(T *t, arcadedb_value v, int64_t *seconds, int32_t *nanos, char **error_json);
int arcadedb__raw_value_rid(T *t, arcadedb_value v, int32_t *bucket, int64_t *position, char **error_json);
const char *arcadedb__raw_value_record_type(T *t, arcadedb_value v);
int arcadedb__raw_value_record_kind(T *t, arcadedb_value v);
arcadedb_value arcadedb__raw_value_record_properties(T *t, arcadedb_value v);
int arcadedb__raw_value_edge_out(T *t, arcadedb_value v, int32_t *bucket, int64_t *position, char **error_json);
int arcadedb__raw_value_edge_in(T *t, arcadedb_value v, int32_t *bucket, int64_t *position, char **error_json);
size_t arcadedb__raw_value_list_len(T *t, arcadedb_value v);
arcadedb_value arcadedb__raw_value_list_get(T *t, arcadedb_value v, size_t i);
size_t arcadedb__raw_value_map_len(T *t, arcadedb_value v);
const char *arcadedb__raw_value_map_key(T *t, arcadedb_value v, size_t i, size_t *len);
arcadedb_value arcadedb__raw_value_map_value(T *t, arcadedb_value v, size_t i);
arcadedb_value arcadedb__raw_value_map_get(T *t, arcadedb_value v, const char *key);
size_t arcadedb__raw_value_vector_dim(T *t, arcadedb_value v);
int arcadedb__raw_value_vector_copy(T *t, arcadedb_value v, float *dst, size_t dim, char **error_json);
arcadedb_params arcadedb__raw_params_new(T *t);
void arcadedb__raw_params_free(T *t, arcadedb_params p);
int arcadedb__raw_params_put_null(T *t, arcadedb_params p, const char *name, char **error_json);
int arcadedb__raw_params_put_bool(T *t, arcadedb_params p, const char *name, uint8_t value, char **error_json);
int arcadedb__raw_params_put_int(T *t, arcadedb_params p, const char *name, int64_t value, char **error_json);
int arcadedb__raw_params_put_float(T *t, arcadedb_params p, const char *name, double value, char **error_json);
int arcadedb__raw_params_put_decimal(T *t, arcadedb_params p, const char *name, const char *text, char **error_json);
int arcadedb__raw_params_put_string(T *t, arcadedb_params p, const char *name, const char *value, size_t len, char **error_json);
int arcadedb__raw_params_put_bytes(T *t, arcadedb_params p, const char *name, const uint8_t *value, size_t len, char **error_json);
int arcadedb__raw_params_put_date(T *t, arcadedb_params p, const char *name, int32_t year, int32_t month, int32_t day,
                                  char **error_json);
int arcadedb__raw_params_put_datetime(T *t, arcadedb_params p, const char *name, int64_t epoch_seconds, int32_t nanos,
                                      int32_t offset_seconds, uint8_t has_offset, const char *zone_id, char **error_json);
int arcadedb__raw_params_put_rid(T *t, arcadedb_params p, const char *name, int32_t bucket, int64_t position, char **error_json);
int arcadedb__raw_params_put_vector(T *t, arcadedb_params p, const char *name, const float *value, size_t dim, char **error_json);
int arcadedb__raw_params_put_list(T *t, arcadedb_params p, const char *name, arcadedb_params *child, char **error_json);
int arcadedb__raw_params_put_map(T *t, arcadedb_params p, const char *name, arcadedb_params *child, char **error_json);
#ifdef ARCADEDB_COVERAGE
int arcadedb__raw_coverage_dump(T *t); /* CoverageDump.java, in the coverage build only */
#endif

/* ---- isolate management ---- */

static graal_isolate_t *isolate = NULL;
static int isolate_failed = 0;
static atomic_int started = 0;   /* set by the first call that needs the isolate */
static atomic_int shut_down = 0;

static void create_isolate(void) {
  graal_isolatethread_t *thread = NULL;
  if (graal_create_isolate(NULL, &isolate, &thread) != 0) {
    isolate = NULL;
    isolate_failed = 1;
  }
}

/* Runs create_isolate once per process, however many threads get here first. */
#ifdef _WIN32
static INIT_ONCE isolate_once = INIT_ONCE_STATIC_INIT;

static BOOL CALLBACK create_isolate_once(PINIT_ONCE once, PVOID parameter, PVOID *context) {
  (void) once;
  (void) parameter;
  (void) context;
  create_isolate();
  return TRUE;
}

static void ensure_isolate(void) {
  InitOnceExecuteOnce(&isolate_once, create_isolate_once, NULL, NULL);
}
#else
static pthread_once_t isolate_once = PTHREAD_ONCE_INIT;

static void ensure_isolate(void) {
  pthread_once(&isolate_once, create_isolate);
}
#endif

/* The calling thread's isolate thread, attaching it when needed; NULL when the library is shut down or unusable. */
static T *current(void) {
  if (atomic_load(&shut_down))
    return NULL;
  atomic_store(&started, 1);
  ensure_isolate();
  if (isolate_failed)
    return NULL;
  T *t = graal_get_current_thread(isolate);
  if (t == NULL && graal_attach_thread(isolate, &t) != 0)
    return NULL;
  return t;
}

/* The error a status call reports when there is no isolate thread to run it on. */
static arcadedb_status unavailable(char **error_json) {
  if (error_json != NULL) {
    if (atomic_load(&shut_down))
      *error_json = strdup("{\"category\":\"ARGUMENT\",\"retryable\":false,\"exception\":\"\",\"message\":\"library is shut down\"}");
    else
      *error_json = strdup("{\"category\":\"INTERNAL\",\"retryable\":false,\"exception\":\"\",\"message\":\"cannot start or attach to the runtime\"}");
  }
  return ARCADEDB_ERROR;
}

/* A status call: clears error_json, runs the raw call on the current isolate thread. */
#define STATUS_CALL(name, ...)                          \
  do {                                                  \
    if (error_json != NULL)                             \
      *error_json = NULL;                               \
    T *t_ = current();                                  \
    if (t_ == NULL)                                     \
      return unavailable(error_json);                   \
    return (arcadedb_status) arcadedb__raw_##name(t_, __VA_ARGS__); \
  } while (0)

/* Zeroes an out-parameter before the call, so a failure (including no isolate) never leaves the caller's previous
   value in it: a stale handle there could name another live object. */
#define ZERO(p)  \
  do {           \
    if ((p) != NULL) \
      *(p) = 0;  \
  } while (0)

/* A value call: returns `failed` when there is no isolate thread. */
#define VALUE_CALL(failed, name, ...)       \
  do {                                      \
    T *t_ = current();                      \
    if (t_ == NULL)                         \
      return failed;                        \
    return arcadedb__raw_##name(t_, __VA_ARGS__); \
  } while (0)

/* ---- version, memory, lifetime ---- */

int arcadedb_abi_version(void) {
  T *t = current();
  return t == NULL ? ARCADEDB_ABI_VERSION : arcadedb__raw_abi_version(t);
}

void arcadedb_free_string(char *s) {
  free(s);
}

void arcadedb_shutdown(void) {
  if (atomic_exchange(&shut_down, 1))
    return;
  /* the isolate was never asked for: nothing to close, and no reason to create one just to tear it down */
  if (!atomic_load(&started))
    return;
  ensure_isolate();
  if (isolate_failed)
    return;
  T *t = graal_get_current_thread(isolate);
  if (t == NULL && graal_attach_thread(isolate, &t) != 0)
    return;
  arcadedb__raw_shutdown(t);
#ifdef ARCADEDB_COVERAGE
  arcadedb__raw_coverage_dump(t); /* a failure leaves no file, which scripts/native-coverage.sh reports */
#endif
  /* not graal_tear_down_isolate: that waits for every other attached thread to detach, and a host thread that never
     called arcadedb_thread_release would hang the shutdown forever */
  graal_detach_all_threads_and_tear_down_isolate(t);
}

void arcadedb_thread_release(void) {
  if (atomic_load(&shut_down) || !atomic_load(&started))
    return;
  ensure_isolate();
  if (isolate_failed)
    return;
  T *t = graal_get_current_thread(isolate);
  if (t != NULL)
    graal_detach_thread(t);
}

/* ---- databases, sessions, statements, results ---- */

arcadedb_status arcadedb_database_open(const char *path, int flags, arcadedb_database *out, char **error_json) {
  ZERO(out);
  STATUS_CALL(database_open, path, flags, out, error_json);
}

arcadedb_status arcadedb_database_open_with(const char *path, int flags, arcadedb_params settings, arcadedb_database *out,
                                            char **error_json) {
  ZERO(out);
  STATUS_CALL(database_open_with, path, flags, settings, out, error_json);
}

arcadedb_status arcadedb_database_set_read_your_writes(arcadedb_database db, uint8_t enabled, char **error_json) {
  STATUS_CALL(database_set_read_your_writes, db, enabled, error_json);
}

arcadedb_status arcadedb_database_close(arcadedb_database db, char **error_json) {
  STATUS_CALL(database_close, db, error_json);
}

arcadedb_status arcadedb_database_restore(const char *archive, const char *path, const char *encryption_key, char **error_json) {
  STATUS_CALL(database_restore, archive, path, encryption_key, error_json);
}

arcadedb_status arcadedb_session_open(arcadedb_database db, arcadedb_session *out, char **error_json) {
  ZERO(out);
  STATUS_CALL(session_open, db, out, error_json);
}

arcadedb_status arcadedb_session_close(arcadedb_session s, char **error_json) {
  STATUS_CALL(session_close, s, error_json);
}

arcadedb_status arcadedb_begin(arcadedb_session s, char **error_json) {
  STATUS_CALL(begin, s, error_json);
}

arcadedb_status arcadedb_commit(arcadedb_session s, char **error_json) {
  STATUS_CALL(commit, s, error_json);
}

arcadedb_status arcadedb_rollback(arcadedb_session s, char **error_json) {
  STATUS_CALL(rollback, s, error_json);
}

arcadedb_status arcadedb_query(arcadedb_session s, const char *language, const char *text, const arcadedb_params params,
                               arcadedb_result *out, char **error_json) {
  ZERO(out);
  STATUS_CALL(query, s, language, text, params, out, error_json);
}

arcadedb_status arcadedb_command(arcadedb_session s, const char *language, const char *text, const arcadedb_params params,
                                 arcadedb_result *out, char **error_json) {
  ZERO(out);
  STATUS_CALL(command, s, language, text, params, out, error_json);
}

arcadedb_status arcadedb_command_batch(arcadedb_session s, const char *language, const char *text, const arcadedb_params *params,
                                       size_t count, char **error_json) {
  STATUS_CALL(command_batch, s, language, text, params, count, error_json);
}

arcadedb_status arcadedb_result_next(arcadedb_result r, arcadedb_value *row, char **error_json) {
  ZERO(row);
  STATUS_CALL(result_next, r, row, error_json);
}

arcadedb_status arcadedb_result_next_rows(arcadedb_result r, size_t max_rows, const uint8_t **buf, size_t *len, size_t *n_rows,
                                          char **error_json) {
  ZERO(buf);
  ZERO(len);
  ZERO(n_rows);
  STATUS_CALL(result_next_rows, r, max_rows, buf, len, n_rows, error_json);
}

void arcadedb_result_close(arcadedb_result r) {
  T *t = current();
  if (t != NULL)
    arcadedb__raw_result_close(t, r);
}

/* ---- values ---- */

int arcadedb_value_kind(arcadedb_value v) {
  VALUE_CALL(-1, value_kind, v);
}

arcadedb_status arcadedb_value_bool(arcadedb_value v, uint8_t *out, char **error_json) {
  ZERO(out);
  STATUS_CALL(value_bool, v, out, error_json);
}

arcadedb_status arcadedb_value_int(arcadedb_value v, int64_t *out, char **error_json) {
  ZERO(out);
  STATUS_CALL(value_int, v, out, error_json);
}

arcadedb_status arcadedb_value_float(arcadedb_value v, double *out, char **error_json) {
  ZERO(out);
  STATUS_CALL(value_float, v, out, error_json);
}

const char *arcadedb_value_string(arcadedb_value v, size_t *len) {
  if (len != NULL)
    *len = 0;
  VALUE_CALL(NULL, value_string, v, len);
}

const uint8_t *arcadedb_value_bytes(arcadedb_value v, size_t *len) {
  if (len != NULL)
    *len = 0;
  VALUE_CALL(NULL, value_bytes, v, len);
}

arcadedb_status arcadedb_value_date(arcadedb_value v, int32_t *year, int32_t *month, int32_t *day, char **error_json) {
  ZERO(year);
  ZERO(month);
  ZERO(day);
  STATUS_CALL(value_date, v, year, month, day, error_json);
}

arcadedb_status arcadedb_value_datetime(arcadedb_value v, int64_t *epoch_seconds, int32_t *nanos, int32_t *offset_seconds,
                                        uint8_t *has_offset, char **error_json) {
  ZERO(epoch_seconds);
  ZERO(nanos);
  ZERO(offset_seconds);
  ZERO(has_offset);
  STATUS_CALL(value_datetime, v, epoch_seconds, nanos, offset_seconds, has_offset, error_json);
}

const char *arcadedb_value_zone(arcadedb_value v) {
  VALUE_CALL(NULL, value_zone, v);
}

arcadedb_status arcadedb_value_time(arcadedb_value v, int64_t *nanos_of_day, int32_t *offset_seconds, uint8_t *has_offset,
                                    char **error_json) {
  ZERO(nanos_of_day);
  ZERO(offset_seconds);
  ZERO(has_offset);
  STATUS_CALL(value_time, v, nanos_of_day, offset_seconds, has_offset, error_json);
}

arcadedb_status arcadedb_value_duration(arcadedb_value v, int64_t *seconds, int32_t *nanos, char **error_json) {
  ZERO(seconds);
  ZERO(nanos);
  STATUS_CALL(value_duration, v, seconds, nanos, error_json);
}

arcadedb_status arcadedb_value_rid(arcadedb_value v, int32_t *bucket, int64_t *position, char **error_json) {
  ZERO(bucket);
  ZERO(position);
  STATUS_CALL(value_rid, v, bucket, position, error_json);
}

const char *arcadedb_value_record_type(arcadedb_value v) {
  VALUE_CALL(NULL, value_record_type, v);
}

int arcadedb_value_record_kind(arcadedb_value v) {
  VALUE_CALL(-1, value_record_kind, v);
}

arcadedb_value arcadedb_value_record_properties(arcadedb_value v) {
  VALUE_CALL(0, value_record_properties, v);
}

arcadedb_status arcadedb_value_edge_out(arcadedb_value v, int32_t *bucket, int64_t *position, char **error_json) {
  ZERO(bucket);
  ZERO(position);
  STATUS_CALL(value_edge_out, v, bucket, position, error_json);
}

arcadedb_status arcadedb_value_edge_in(arcadedb_value v, int32_t *bucket, int64_t *position, char **error_json) {
  ZERO(bucket);
  ZERO(position);
  STATUS_CALL(value_edge_in, v, bucket, position, error_json);
}

size_t arcadedb_value_list_len(arcadedb_value v) {
  VALUE_CALL(0, value_list_len, v);
}

arcadedb_value arcadedb_value_list_get(arcadedb_value v, size_t i) {
  VALUE_CALL(0, value_list_get, v, i);
}

size_t arcadedb_value_map_len(arcadedb_value v) {
  VALUE_CALL(0, value_map_len, v);
}

const char *arcadedb_value_map_key(arcadedb_value v, size_t i, size_t *len) {
  if (len != NULL)
    *len = 0;
  VALUE_CALL(NULL, value_map_key, v, i, len);
}

arcadedb_value arcadedb_value_map_value(arcadedb_value v, size_t i) {
  VALUE_CALL(0, value_map_value, v, i);
}

arcadedb_value arcadedb_value_map_get(arcadedb_value v, const char *key) {
  VALUE_CALL(0, value_map_get, v, key);
}

size_t arcadedb_value_vector_dim(arcadedb_value v) {
  VALUE_CALL(0, value_vector_dim, v);
}

arcadedb_status arcadedb_value_vector_copy(arcadedb_value v, float *dst, size_t dim, char **error_json) {
  STATUS_CALL(value_vector_copy, v, dst, dim, error_json);
}

/* ---- params ---- */

arcadedb_params arcadedb_params_new(void) {
  T *t = current();
  return t == NULL ? 0 : arcadedb__raw_params_new(t);
}

void arcadedb_params_free(arcadedb_params p) {
  T *t = current();
  if (t != NULL)
    arcadedb__raw_params_free(t, p);
}

arcadedb_status arcadedb_params_put_null(arcadedb_params p, const char *name, char **error_json) {
  STATUS_CALL(params_put_null, p, name, error_json);
}

arcadedb_status arcadedb_params_put_bool(arcadedb_params p, const char *name, uint8_t value, char **error_json) {
  STATUS_CALL(params_put_bool, p, name, value, error_json);
}

arcadedb_status arcadedb_params_put_int(arcadedb_params p, const char *name, int64_t value, char **error_json) {
  STATUS_CALL(params_put_int, p, name, value, error_json);
}

arcadedb_status arcadedb_params_put_float(arcadedb_params p, const char *name, double value, char **error_json) {
  STATUS_CALL(params_put_float, p, name, value, error_json);
}

arcadedb_status arcadedb_params_put_decimal(arcadedb_params p, const char *name, const char *text, char **error_json) {
  STATUS_CALL(params_put_decimal, p, name, text, error_json);
}

arcadedb_status arcadedb_params_put_string(arcadedb_params p, const char *name, const char *value, size_t len, char **error_json) {
  STATUS_CALL(params_put_string, p, name, value, len, error_json);
}

arcadedb_status arcadedb_params_put_bytes(arcadedb_params p, const char *name, const uint8_t *value, size_t len, char **error_json) {
  STATUS_CALL(params_put_bytes, p, name, value, len, error_json);
}

arcadedb_status arcadedb_params_put_date(arcadedb_params p, const char *name, int32_t year, int32_t month, int32_t day,
                                         char **error_json) {
  STATUS_CALL(params_put_date, p, name, year, month, day, error_json);
}

arcadedb_status arcadedb_params_put_datetime(arcadedb_params p, const char *name, int64_t epoch_seconds, int32_t nanos,
                                             int32_t offset_seconds, uint8_t has_offset, const char *zone_id, char **error_json) {
  STATUS_CALL(params_put_datetime, p, name, epoch_seconds, nanos, offset_seconds, has_offset, zone_id, error_json);
}

arcadedb_status arcadedb_params_put_rid(arcadedb_params p, const char *name, int32_t bucket, int64_t position, char **error_json) {
  STATUS_CALL(params_put_rid, p, name, bucket, position, error_json);
}

arcadedb_status arcadedb_params_put_vector(arcadedb_params p, const char *name, const float *value, size_t dim, char **error_json) {
  STATUS_CALL(params_put_vector, p, name, value, dim, error_json);
}

arcadedb_status arcadedb_params_put_list(arcadedb_params p, const char *name, arcadedb_params *child, char **error_json) {
  ZERO(child);
  STATUS_CALL(params_put_list, p, name, child, error_json);
}

arcadedb_status arcadedb_params_put_map(arcadedb_params p, const char *name, arcadedb_params *child, char **error_json) {
  ZERO(child);
  STATUS_CALL(params_put_map, p, name, child, error_json);
}
