/* SPDX-License-Identifier: Apache-2.0 */
/* Smoke test of the native library through the public header: exit code 0 only when every check passed. */
#define _DARWIN_C_SOURCE
#define _DEFAULT_SOURCE
#include "arcadedb.h"
#include "portable.h"

static int failures = 0;

/* A worker that calls the library once and then stays alive and attached, never calling arcadedb_thread_release. */
static ar_mutex_t worker_lock = AR_MUTEX_INIT;
static ar_cond_t worker_cond = AR_COND_INIT;
static int worker_called = 0;

static void *attached_worker(void *arg) {
  (void) arg;
  arcadedb_params_free(arcadedb_params_new());
  ar_mutex_lock(&worker_lock);
  worker_called = 1;
  ar_cond_signal(&worker_cond);
  ar_mutex_unlock(&worker_lock);
  ar_sleep_forever();
  return NULL;
}

#define CHECK(cond, what)                                    \
  do {                                                       \
    if (cond)                                                \
      printf("ok   %s\n", what);                             \
    else {                                                   \
      printf("FAIL %s (line %d)\n", what, __LINE__);         \
      failures++;                                            \
    }                                                        \
  } while (0)

/* Runs `call` (which writes &err) first, then checks its error status and category. */
#define EXPECT_ERROR(call, category, what) \
  do {                                     \
    err = NULL;                            \
    const arcadedb_status st_ = (call);    \
    expect_error(st_, err, category, what); \
    err = NULL;                            \
  } while (0)

/* Checks an error status carries the category, then frees the error string. */
static void expect_error(const arcadedb_status st, char *err, const char *category, const char *what) {
  char needle[64];
  snprintf(needle, sizeof needle, "\"category\":\"%s\"", category);
  CHECK(st == ARCADEDB_ERROR, what);
  CHECK(err != NULL && strstr(err, needle) != NULL, needle);
  if (err != NULL)
    printf("     error_json: %s\n", err);
  arcadedb_free_string(err);
}

/* `call` writes the caller's `err`; the function body runs after it, so it reads the detail through errp. */
#define ok(call, what) check_ok((call), &err, what)

static int check_ok(const arcadedb_status st, char **errp, const char *what) {
  char *err = *errp;
  *errp = NULL;
  if (st != ARCADEDB_OK) {
    printf("FAIL %s: %s\n", what, err ? err : "(no detail)");
    arcadedb_free_string(err);
    failures++;
    return 0;
  }
  CHECK(err == NULL, what);
  return 1;
}

/* Runs a SQL command and closes its result; returns 1 on success. */
static int run_sql(const arcadedb_session s, const char *text, const arcadedb_params p) {
  char *err = NULL;
  arcadedb_result r = 0;
  if (!ok(arcadedb_command(s, "sql", text, p, &r, &err), text))
    return 0;
  arcadedb_result_close(r);
  return 1;
}

/* Reads `column` of the first row of a SQL query as a NUL-terminated copy in buf; returns the row count. */
static int first_string(const arcadedb_session s, const char *text, const arcadedb_params p, const char *column, char *buf,
                        const size_t cap) {
  char *err = NULL;
  arcadedb_result r = 0;
  buf[0] = 0;
  if (!ok(arcadedb_query(s, "sql", text, p, &r, &err), text))
    return -1;
  int rows = 0;
  arcadedb_value row = 0;
  arcadedb_status st;
  while ((st = arcadedb_result_next(r, &row, &err)) == ARCADEDB_OK && row != 0) {
    if (rows++ == 0) {
      size_t len = 0;
      const char *v = arcadedb_value_string(arcadedb_value_map_get(row, column), &len);
      if (v != NULL && len < cap) {
        memcpy(buf, v, len);
        buf[len] = 0;
      }
    }
  }
  /* an error while fetching a row fails the check instead of ending the loop quietly */
  if (st != ARCADEDB_OK) {
    ok(st, text); /* reports and counts the failure */
    rows = -1;
  }
  arcadedb_result_close(r);
  return rows;
}

/* Runs a query and reads the integer column of its first row; returns 1 on success. */
static int first_int(const arcadedb_session s, const char *text, const char *column, int64_t *out) {
  char *err = NULL;
  arcadedb_result r = 0;
  arcadedb_value row = 0;
  *out = 0;
  if (!ok(arcadedb_query(s, "sql", text, 0, &r, &err), text))
    return 0;
  int good = ok(arcadedb_result_next(r, &row, &err), "result_next");
  if (good) {
    CHECK(row != 0, "the query returned a row");
    good = row != 0 && ok(arcadedb_value_int(arcadedb_value_map_get(row, column), out, &err), "value_int");
  }
  arcadedb_result_close(r);
  return good;
}

/* A thread that is not the session's: reads a row value and tries to close the result. */
struct foreign_call {
  arcadedb_value  row;
  arcadedb_result result;
  int             kind;
};

static void *foreign_reader(void *arg) {
  struct foreign_call *f = arg;
  f->kind = arcadedb_value_kind(f->row);
  arcadedb_result_close(f->result);
  arcadedb_thread_release();
  return NULL;
}

static int is_int(const arcadedb_value v, const int64_t expected) {
  int64_t i = 0;
  return arcadedb_value_kind(v) == ARCADEDB_KIND_INT && arcadedb_value_int(v, &i, NULL) == ARCADEDB_OK && i == expected;
}

static int is_bool(const arcadedb_value v, const uint8_t expected) {
  uint8_t b = 99;
  return arcadedb_value_kind(v) == ARCADEDB_KIND_BOOL && arcadedb_value_bool(v, &b, NULL) == ARCADEDB_OK && b == expected;
}

/* The text of a value of the given kind (STRING or DECIMAL) is exactly `expected`. */
static int is_text(const arcadedb_value v, const int kind, const char *expected) {
  size_t len = 0;
  const char *s = arcadedb_value_string(v, &len);
  return arcadedb_value_kind(v) == kind && s != NULL && len == strlen(expected) && memcmp(s, expected, len) == 0;
}

/* zone is the expected zone id, or NULL when the value must have none. */
static int is_datetime(const arcadedb_value v, const int64_t seconds, const int32_t nanos, const int32_t offset,
                       const uint8_t has_offset, const char *zone) {
  int64_t got_seconds = 0;
  int32_t got_nanos = 0, got_offset = 0;
  uint8_t got_has_offset = 99;
  if (arcadedb_value_kind(v) != ARCADEDB_KIND_DATETIME ||
      arcadedb_value_datetime(v, &got_seconds, &got_nanos, &got_offset, &got_has_offset, NULL) != ARCADEDB_OK)
    return 0;
  const char *got_zone = arcadedb_value_zone(v);
  return got_seconds == seconds && got_nanos == nanos && got_offset == offset && got_has_offset == has_offset &&
         (zone == NULL ? got_zone == NULL : got_zone != NULL && strcmp(got_zone, zone) == 0);
}

/* Binds one parameter of each remaining kind and reads all of them back from one row. */
static void check_param_round_trips(const arcadedb_session s) {
  static const char decimal[] = "-12345678901234567890.123456789012345678900";
  char *err = NULL;
  const arcadedb_params p = arcadedb_params_new();
  ok(arcadedb_params_put_null(p, "nothing", &err), "params_put_null");
  ok(arcadedb_params_put_bool(p, "yes", 1, &err), "params_put_bool true");
  ok(arcadedb_params_put_bool(p, "no", 0, &err), "params_put_bool false");
  ok(arcadedb_params_put_decimal(p, "dec", decimal, &err), "params_put_decimal");
  EXPECT_ERROR(arcadedb_params_put_decimal(p, "dec", "12,5", &err), "ARGUMENT", "params_put_decimal with invalid text fails");
  ok(arcadedb_params_put_rid(p, "rid", 7, INT64_C(4294967299), &err), "params_put_rid");
  ok(arcadedb_params_put_datetime(p, "local", INT64_C(5000000001), 123456789, 0, 0, NULL, &err), "params_put_datetime local");
  ok(arcadedb_params_put_datetime(p, "at_offset", INT64_C(5000000002), 234567891, -12600, 1, NULL, &err),
     "params_put_datetime offset");
  ok(arcadedb_params_put_datetime(p, "zoned", 1700000003, 345678912, 3600, 1, "Europe/Rome", &err), "params_put_datetime zoned");

  /* list: [11, {k: "v", deep: [22, 33]}]; map: {one: 1, inner: {two: 2}} */
  arcadedb_params list = 0, item = 0, deep = 0, map = 0, inner = 0;
  ok(arcadedb_params_put_list(p, "list", &list, &err), "params_put_list");
  ok(arcadedb_params_put_int(list, NULL, 11, &err), "params_put_int in a list");
  ok(arcadedb_params_put_map(list, NULL, &item, &err), "params_put_map in a list");
  ok(arcadedb_params_put_string(item, "k", "v", 1, &err), "params_put_string in a nested map");
  ok(arcadedb_params_put_list(item, "deep", &deep, &err), "params_put_list in a nested map");
  ok(arcadedb_params_put_int(deep, NULL, 22, &err), "params_put_int in a nested list");
  ok(arcadedb_params_put_int(deep, NULL, 33, &err), "params_put_int appends to a nested list");
  ok(arcadedb_params_put_map(p, "map", &map, &err), "params_put_map");
  ok(arcadedb_params_put_int(map, "one", 1, &err), "params_put_int in a map");
  ok(arcadedb_params_put_map(map, "inner", &inner, &err), "params_put_map in a map");
  ok(arcadedb_params_put_int(inner, "two", 2, &err), "params_put_int in an inner map");

  arcadedb_result r = 0;
  if (ok(arcadedb_query(s, "sql",
                        "SELECT :nothing AS nothing, :yes AS yes, :no AS no, :dec AS dec, :rid AS rid, :local AS local, "
                        ":at_offset AS at_offset, :zoned AS zoned, :list AS list, :map AS map",
                        p, &r, &err),
         "query every bound parameter")) {
    arcadedb_value row = 0;
    ok(arcadedb_result_next(r, &row, &err), "result_next parameter row");
    CHECK(arcadedb_value_map_len(row) == 10, "the row has every parameter");
    CHECK(arcadedb_value_kind(arcadedb_value_map_get(row, "nothing")) == ARCADEDB_KIND_NULL, "null round-trips");
    CHECK(is_bool(arcadedb_value_map_get(row, "yes"), 1), "true round-trips");
    CHECK(is_bool(arcadedb_value_map_get(row, "no"), 0), "false round-trips");
    CHECK(is_text(arcadedb_value_map_get(row, "dec"), ARCADEDB_KIND_DECIMAL, decimal), "a decimal keeps every digit");

    const arcadedb_value rid = arcadedb_value_map_get(row, "rid");
    int32_t bucket = 0;
    int64_t position = 0;
    CHECK(arcadedb_value_kind(rid) == ARCADEDB_KIND_RID, "rid is a RID");
    ok(arcadedb_value_rid(rid, &bucket, &position, &err), "value_rid");
    CHECK(bucket == 7 && position == INT64_C(4294967299), "a RID keeps its bucket and its 64-bit position");

    CHECK(is_datetime(arcadedb_value_map_get(row, "local"), INT64_C(5000000001), 123456789, 0, 0, NULL),
          "a local date-time round-trips");
    CHECK(is_datetime(arcadedb_value_map_get(row, "at_offset"), INT64_C(5000000002), 234567891, -12600, 1, NULL),
          "an offset date-time round-trips");
    CHECK(is_datetime(arcadedb_value_map_get(row, "zoned"), 1700000003, 345678912, 3600, 1, "Europe/Rome"),
          "a zoned date-time round-trips");

    const arcadedb_value got_list = arcadedb_value_map_get(row, "list");
    CHECK(arcadedb_value_kind(got_list) == ARCADEDB_KIND_LIST && arcadedb_value_list_len(got_list) == 2, "a LIST of 2");
    CHECK(is_int(arcadedb_value_list_get(got_list, 0), 11), "list[0] is 11");
    const arcadedb_value got_item = arcadedb_value_list_get(got_list, 1);
    CHECK(arcadedb_value_kind(got_item) == ARCADEDB_KIND_MAP && arcadedb_value_map_len(got_item) == 2, "list[1] is a MAP of 2");
    CHECK(is_text(arcadedb_value_map_get(got_item, "k"), ARCADEDB_KIND_STRING, "v"), "list[1].k is \"v\"");
    const arcadedb_value got_deep = arcadedb_value_map_get(got_item, "deep");
    CHECK(arcadedb_value_kind(got_deep) == ARCADEDB_KIND_LIST && arcadedb_value_list_len(got_deep) == 2 &&
              is_int(arcadedb_value_list_get(got_deep, 0), 22) && is_int(arcadedb_value_list_get(got_deep, 1), 33),
          "list[1].deep is [22, 33]");

    const arcadedb_value got_map = arcadedb_value_map_get(row, "map");
    CHECK(arcadedb_value_kind(got_map) == ARCADEDB_KIND_MAP && arcadedb_value_map_len(got_map) == 2, "a MAP of 2");
    CHECK(is_int(arcadedb_value_map_get(got_map, "one"), 1), "map.one is 1");
    const arcadedb_value got_inner = arcadedb_value_map_get(got_map, "inner");
    CHECK(arcadedb_value_kind(got_inner) == ARCADEDB_KIND_MAP && is_int(arcadedb_value_map_get(got_inner, "two"), 2),
          "map.inner.two is 2");
    arcadedb_result_close(r);
  }
  arcadedb_params_free(p);
}

static int is_time(const arcadedb_value v, const int64_t nanos_of_day, const int32_t offset, const uint8_t has_offset) {
  int64_t got_nanos = 0;
  int32_t got_offset = 99;
  uint8_t got_has_offset = 99;
  return arcadedb_value_kind(v) == ARCADEDB_KIND_TIME &&
         arcadedb_value_time(v, &got_nanos, &got_offset, &got_has_offset, NULL) == ARCADEDB_OK && got_nanos == nanos_of_day &&
         got_offset == offset && got_has_offset == has_offset;
}

static int is_duration(const arcadedb_value v, const int64_t seconds, const int32_t nanos) {
  int64_t got_seconds = 0;
  int32_t got_nanos = 0;
  return arcadedb_value_kind(v) == ARCADEDB_KIND_DURATION &&
         arcadedb_value_duration(v, &got_seconds, &got_nanos, NULL) == ARCADEDB_OK && got_seconds == seconds && got_nanos == nanos;
}

/* No parameter has these kinds. openCypher stores the times and SQL reads them back; a SQL function makes the durations. */
static void check_times_and_durations(const arcadedb_session s) {
  char *err = NULL;
  arcadedb_result r = 0;
  if (!ok(arcadedb_command(s, "opencypher",
                           "CREATE (:Clock {local: localtime('12:34:56.123456789'), at_offset: time('23:59:59.000000001-03:30')})", 0,
                           &r, &err),
          "cypher CREATE with times"))
    return;
  arcadedb_result_close(r);
  if (!ok(arcadedb_query(s, "sql",
                         "SELECT local, at_offset, duration(90061000000007, 'nanosecond') AS pos, "
                         "duration(-1500, 'millisecond') AS neg FROM Clock",
                         0, &r, &err),
          "query times and durations"))
    return;
  arcadedb_value row = 0;
  ok(arcadedb_result_next(r, &row, &err), "result_next times and durations");
  const arcadedb_value local = arcadedb_value_map_get(row, "local");
  const arcadedb_value pos = arcadedb_value_map_get(row, "pos");
  CHECK(is_time(local, INT64_C(45296123456789), 0, 0), "a local TIME is exact");
  CHECK(is_time(arcadedb_value_map_get(row, "at_offset"), INT64_C(86399000000001), -12600, 1), "a TIME with an offset is exact");
  CHECK(is_duration(pos, 90061, 7), "a DURATION is exact");
  CHECK(is_duration(arcadedb_value_map_get(row, "neg"), -2, 500000000), "a negative DURATION has nanos from 0 up");

  int64_t n = 12345;
  int32_t n32 = 12345;
  uint8_t flag = 99;
  EXPECT_ERROR(arcadedb_value_time(pos, &n, &n32, &flag, &err), "ARGUMENT", "value_time on a DURATION fails");
  CHECK(n == 0 && n32 == 0 && flag == 0, "value_time failure zeroes its outputs");
  n = 12345;
  n32 = 12345;
  EXPECT_ERROR(arcadedb_value_duration(local, &n, &n32, &err), "ARGUMENT", "value_duration on a TIME fails");
  CHECK(n == 0 && n32 == 0, "value_duration failure zeroes its outputs");
  arcadedb_result_close(r);
}

static void check_rollback(const arcadedb_session s) {
  char *err = NULL;
  int64_t n = 0;
  if (!run_sql(s, "CREATE DOCUMENT TYPE Undone", 0))
    return;
  ok(arcadedb_begin(s, &err), "begin before a rollback");
  run_sql(s, "INSERT INTO Undone SET n = 1", 0);
  if (first_int(s, "SELECT count(*) AS n FROM Undone", "n", &n))
    CHECK(n == 1, "the transaction sees its own row");
  ok(arcadedb_rollback(s, &err), "rollback");
  if (first_int(s, "SELECT count(*) AS n FROM Undone", "n", &n))
    CHECK(n == 0, "the row is gone after the rollback");
  EXPECT_ERROR(arcadedb_rollback(s, &err), "ARGUMENT", "rollback without a transaction fails");
}

/* A complete transaction on the counter in a session of its own; main joins this thread before it goes on. */
static void *rival_transaction(void *arg) {
  const arcadedb_database db = *(const arcadedb_database *) arg;
  char *err = NULL;
  arcadedb_session s = 0;
  int64_t n = -1;
  if (ok(arcadedb_session_open(db, &s, &err), "rival session_open")) {
    ok(arcadedb_begin(s, &err), "rival begin");
    if (first_int(s, "SELECT n FROM Counter", "n", &n))
      CHECK(n == 0, "the rival reads the value before the conflict");
    run_sql(s, "UPDATE Counter SET n = n + 1", 0);
    ok(arcadedb_commit(s, &err), "rival commit");
    ok(arcadedb_session_close(s, &err), "rival session_close");
  }
  arcadedb_thread_release();
  return NULL;
}

/* Two open transactions update one record: the second commit is a retryable error, and the retry keeps both updates.
 * This session updates before the rival commits: a later UPDATE would read the committed value and not conflict.
 * Returns 0 when the rival thread cannot start. */
static int check_conflict(arcadedb_database db, const arcadedb_session s) {
  char *err = NULL;
  int64_t n = -1;
  if (!run_sql(s, "CREATE DOCUMENT TYPE Counter", 0) || !run_sql(s, "INSERT INTO Counter SET n = 0", 0))
    return 1;
  ok(arcadedb_begin(s, &err), "begin before a conflict");
  if (first_int(s, "SELECT n FROM Counter", "n", &n))
    CHECK(n == 0, "the counter starts at 0");
  run_sql(s, "UPDATE Counter SET n = n + 10", 0);

  ar_thread_t rival;
  if (ar_thread_start(&rival, rival_transaction, &db))
    return 0;
  ar_thread_join(rival);

  const arcadedb_status st = arcadedb_commit(s, &err);
  CHECK(err != NULL && strstr(err, "\"retryable\":true") != NULL, "the conflict is retryable");
  expect_error(st, err, "RETRY", "the second commit fails");
  err = NULL;
  if (first_int(s, "SELECT n FROM Counter", "n", &n))
    CHECK(n == 1, "the failed commit changed nothing");

  ok(arcadedb_begin(s, &err), "begin the retry");
  run_sql(s, "UPDATE Counter SET n = n + 10", 0);
  ok(arcadedb_commit(s, &err), "commit the retry");
  if (first_int(s, "SELECT n FROM Counter", "n", &n))
    CHECK(n == 11, "the counter has both updates");
  return 1;
}

static int write_file(const char *path, const char *content) {
  FILE *f = fopen(path, "wb");
  if (f == NULL)
    return 0;
  const size_t len = strlen(content);
  const int good = fwrite(content, 1, len, f) == len;
  return fclose(f) == 0 && good;
}

/* Runs a command whose first row reports "result": "OK"; copies the string `column` of that row to buf when it is not NULL. */
static int tool_ok(const arcadedb_session s, const char *text, const char *column, char *buf, const size_t cap) {
  char *err = NULL;
  arcadedb_result r = 0;
  arcadedb_value row = 0;
  if (!ok(arcadedb_command(s, "sql", text, 0, &r, &err), text))
    return 0;
  int good = ok(arcadedb_result_next(r, &row, &err), "result_next of the report");
  if (good) {
    good = is_text(arcadedb_value_map_get(row, "result"), ARCADEDB_KIND_STRING, "OK");
    CHECK(good, "the report says OK");
    if (column != NULL) {
      size_t len = 0;
      const char *v = arcadedb_value_string(arcadedb_value_map_get(row, column), &len);
      good = good && v != NULL && len < cap;
      CHECK(v != NULL && len < cap, column);
      if (good) {
        memcpy(buf, v, len);
        buf[len] = 0;
      }
    }
  }
  arcadedb_result_close(r);
  return good;
}

/* Writes content to dir/name and imports it with the SQL statement; `with` is its WITH clause or "". */
static int import_file(const arcadedb_session s, const char *dir, const char *name, const char *content, const char *with) {
  char file[600], text[1200];
  snprintf(file, sizeof file, "%s/%s", dir, name);
  CHECK(write_file(file, content), name);
  snprintf(text, sizeof text, "IMPORT DATABASE 'file://%s' %s", file, with);
  return tool_ok(s, text, NULL, NULL, 0);
}

static void check_count(const arcadedb_session s, const char *query, const int64_t expected, const char *what) {
  int64_t n = -1;
  if (first_int(s, query, "n", &n))
    CHECK(n == expected, what);
}

/* Restores the archive of the database of check_import_export_backup to dir/name and reads its records and schema. */
static void check_restored(const char *dir, const char *name, const char *archive, const char *key) {
  char *err = NULL;
  char path[600];
  arcadedb_database db = 0;
  arcadedb_session s = 0;
  arcadedb_result r = 0;
  snprintf(path, sizeof path, "%s/%s", dir, name);
  if (!ok(arcadedb_database_restore(archive, path, key, &err), name))
    return;
  if (!ok(arcadedb_database_open(path, 0, &db, &err), "database_open of the restored database"))
    return;
  if (ok(arcadedb_session_open(db, &s, &err), "session_open of the restored database")) {
    check_count(s, "SELECT count(*) AS n FROM Person WHERE name IN ['Ann', 'Bob']", 2, "the restored database has the vertices");
    check_count(s, "SELECT since AS n FROM KNOWS WHERE @in.name = 'Jim'", 1993, "the restored database has the edge");
    check_count(s, "SELECT balance AS n FROM Account", INT64_C(9007199254740993), "the restored database has the document");
    check_count(s, "SELECT count(*) AS n FROM schema:types WHERE name = 'KNOWS' AND type = 'edge'", 1,
                "the restored database has the edge type");
    EXPECT_ERROR(arcadedb_command(s, "sql", "INSERT INTO Restored SET id = 1", 0, &r, &err), "DUPLICATED_KEY",
                 "the restored database has the unique index");
    ok(arcadedb_session_close(s, &err), "session_close of the restored database");
  }
  ok(arcadedb_database_close(db, &err), "database_close of the restored database");
}

/* Restores that fail: each one leaves nothing at the target. */
static void check_restore_errors(const char *dir, const char *archive) {
  char *err = NULL;
  char path[600], damaged[600];
  snprintf(path, sizeof path, "%s/not-restored", dir);
  snprintf(damaged, sizeof damaged, "%s/absent.zip", dir);
  EXPECT_ERROR(arcadedb_database_restore(damaged, path, NULL, &err), "VALIDATION", "a restore of a missing archive fails");

  /* the first 1000 bytes of the archive */
  char part[1000];
  size_t n = 0;
  FILE *f = fopen(archive, "rb");
  if (f != NULL) {
    n = fread(part, 1, sizeof part, f);
    fclose(f);
  }
  snprintf(damaged, sizeof damaged, "%s/damaged.zip", dir);
  f = fopen(damaged, "wb");
  CHECK(f != NULL && n == sizeof part && fwrite(part, 1, n, f) == n, "damaged.zip");
  if (f != NULL)
    fclose(f);
  EXPECT_ERROR(arcadedb_database_restore(damaged, path, NULL, &err), "VALIDATION", "a restore of an incomplete archive fails");
  EXPECT_ERROR(arcadedb_database_restore(archive, path, "p4ss", &err), "VALIDATION", "a restore of a plain archive with a key fails");
  EXPECT_ERROR(arcadedb_database_restore("http://127.0.0.1:1/copy.zip", path, NULL, &err), "ARGUMENT", "a restore from http fails");
  EXPECT_ERROR(arcadedb_database_restore(NULL, path, NULL, &err), "ARGUMENT", "a restore of a NULL archive fails");
  CHECK(!ar_is_dir(path), "a failed restore leaves nothing at the target");

  snprintf(path, sizeof path, "%s/import", dir);
  EXPECT_ERROR(arcadedb_database_restore(archive, path, NULL, &err), "ARGUMENT", "a restore over an existing database fails");
}

/* Restores of an encrypted archive without its key: each one leaves nothing at the target. */
static void check_restore_key_errors(const char *dir, const char *archive) {
  char *err = NULL;
  char path[600];
  snprintf(path, sizeof path, "%s/not-decrypted", dir);
  EXPECT_ERROR(arcadedb_database_restore(archive, path, "wrong", &err), "VALIDATION",
               "a restore of an encrypted archive with a wrong key fails");
  EXPECT_ERROR(arcadedb_database_restore(archive, path, NULL, &err), "VALIDATION",
               "a restore of an encrypted archive without a key fails");
  CHECK(!ar_is_dir(path), "a restore without the right key leaves nothing at the target");
}

/* IMPORT, EXPORT and BACKUP DATABASE and LOAD CSV on local files, in databases of their own below dir. */
static void check_import_export_backup(const char *temp_dir) {
  static const char people[] = "{\"People\":[{\"id\":1,\"name\":\"Ann\"},{\"id\":2,\"name\":\"Bob\"}]}";
  static const char mapping[] = "WITH mapping = {\"People\": [{\"@cat\": \"v\", \"@type\": \"Person\", \"@id\": \"id\"}]}";
  static const char neo4j[] =
      "{\"type\":\"node\",\"id\":\"0\",\"labels\":[\"User\"],\"properties\":{\"name\":\"Adam\",\"age\":42}}\n"
      "{\"type\":\"node\",\"id\":\"1\",\"labels\":[\"User\"],\"properties\":{\"name\":\"Jim\",\"age\":43}}\n"
      "{\"id\":\"0\",\"type\":\"relationship\",\"label\":\"KNOWS\",\"properties\":{\"since\":1993},"
      "\"start\":{\"id\":\"0\",\"labels\":[\"User\"]},\"end\":{\"id\":\"1\",\"labels\":[\"User\"]}}\n";
  static const char orientdb[] =
      "{\"info\":{\"name\":\"small\",\"default-cluster-id\":3,\"exporter-version\":12,\"engine-version\":\"3.1.13\","
      "\"engine-build\":\"test\",\"storage-config-version\":23,\"schema-version\":4,\"schemaRecordId\":\"#0:1\","
      "\"indexMgrRecordId\":\"#0:2\"},\"clusters\":[{\"name\":\"internal\",\"id\":0},{\"name\":\"index\",\"id\":1},"
      "{\"name\":\"manindex\",\"id\":2},{\"name\":\"default\",\"id\":3}],\"schema\":{\"version\":1,\"blob-clusters\":[],"
      "\"classes\":[{\"name\":\"Account\",\"default-cluster-id\":3,\"cluster-ids\":[3],\"cluster-selection\":\"round-robin\","
      "\"properties\":[{\"name\":\"balance\",\"type\":\"LONG\",\"collate\":\"default\"}]}]},\"records\":["
      "{\"@type\":\"d\",\"@rid\":\"#0:1\",\"@version\":1},{\"@type\":\"d\",\"@rid\":\"#0:2\",\"@version\":1,\"indexes\":[]},"
      "{\"@type\":\"d\",\"@rid\":\"#3:0\",\"@class\":\"Account\",\"@version\":1,\"balance\":9007199254740993,\"code\":42,"
      "\"@fieldTypes\":\"balance=l\"}]}";
  char *err = NULL;
  char dir[400], path[600], text[1200], name[256];
  arcadedb_database db = 0, copy = 0;
  arcadedb_session s = 0;
  arcadedb_result r = 0;

  /* a backslash of a Windows path is an escape in a SQL or Cypher string */
  snprintf(dir, sizeof dir, "%s", temp_dir);
  for (char *c = dir; *c != 0; c++)
    if (*c == '\\')
      *c = '/';

  snprintf(path, sizeof path, "%s/import", dir);
  if (!ok(arcadedb_database_open(path, ARCADEDB_OPEN_CREATE, &db, &err), "database_open for the imports"))
    return;
  if (!ok(arcadedb_session_open(db, &s, &err), "session_open for the imports"))
    return;

  if (import_file(s, dir, "rows.csv", "id,name\n1,Ann\n2,Bob\n", "WITH documentType = 'CsvRow', documentsFileType = 'csv'"))
    check_count(s, "SELECT count(*) AS n FROM CsvRow WHERE name IN ['Ann', 'Bob']", 2, "a CSV import has its 2 rows");
  if (import_file(s, dir, "people.json", people, mapping))
    check_count(s, "SELECT count(*) AS n FROM Person WHERE name IN ['Ann', 'Bob']", 2, "a JSON import has its 2 vertices");
  if (import_file(s, dir, "orientdb.json", orientdb, ""))
    check_count(s, "SELECT balance AS n FROM Account", INT64_C(9007199254740993), "an OrientDB import keeps a LONG exact");
  if (import_file(s, dir, "neo4j.json", neo4j, "")) {
    check_count(s, "SELECT out('KNOWS').size() AS n FROM User WHERE name = 'Adam'", 1, "a Neo4j import has its relationship");
    check_count(s, "SELECT since AS n FROM KNOWS", 1993, "a Neo4j import has the relationship's property");
  }

  snprintf(path, sizeof path, "%s/load.csv", dir);
  CHECK(write_file(path, "name,age\nAnn,41\nBob,42\n"), "load.csv");
  snprintf(text, sizeof text, "LOAD CSV WITH HEADERS FROM '%s' AS row CREATE (:Loaded {name: row.name, age: toInteger(row.age)})", path);
  if (ok(arcadedb_command(s, "opencypher", text, 0, &r, &err), "cypher LOAD CSV")) {
    arcadedb_result_close(r);
    check_count(s, "SELECT age AS n FROM Loaded WHERE name = 'Bob'", 42, "LOAD CSV reads a local file");
  }

  snprintf(text, sizeof text, "IMPORT DATABASE 'file://%s/absent.csv'", dir);
  EXPECT_ERROR(arcadedb_command(s, "sql", text, 0, &r, &err), "VALIDATION", "an import of a missing file fails");
  snprintf(path, sizeof path, "%s/broken.json", dir);
  CHECK(write_file(path, "{\"People\":[{\"id\":3},{\"id\":"), "broken.json");
  snprintf(text, sizeof text, "IMPORT DATABASE 'file://%s' %s", path, mapping);
  EXPECT_ERROR(arcadedb_command(s, "sql", text, 0, &r, &err), "VALIDATION", "an import of a malformed file fails");
  EXPECT_ERROR(arcadedb_command(s, "sql", "IMPORT DATABASE http://127.0.0.1:1/rows.csv", 0, &r, &err), "ARGUMENT",
               "an import from http fails");

  /* the engine writes exports/ and backups/ under the current directory */
  if (tool_ok(s, "EXPORT DATABASE file://arcadedb-smoke.jsonl.tgz WITH overwrite = true", NULL, NULL, 0)) {
    arcadedb_session cs = 0;
    snprintf(path, sizeof path, "%s/copy", dir);
    if (ok(arcadedb_database_open(path, ARCADEDB_OPEN_CREATE, &copy, &err), "database_open for the copy") &&
        ok(arcadedb_session_open(copy, &cs, &err), "session_open for the copy")) {
      if (tool_ok(cs, "IMPORT DATABASE 'file://exports/arcadedb-smoke.jsonl.tgz'", NULL, NULL, 0)) {
        check_count(cs, "SELECT count(*) AS n FROM Person", 2, "the import of an export has the vertices");
        check_count(cs, "SELECT since AS n FROM KNOWS WHERE @in.name = 'Jim'", 1993, "the import of an export has the edge");
      }
      ok(arcadedb_session_close(cs, &err), "session_close of the copy");
      ok(arcadedb_database_close(copy, &err), "database_close of the copy");
    }
    remove("exports/arcadedb-smoke.jsonl.tgz");
  }
  run_sql(s, "CREATE DOCUMENT TYPE Restored", 0);
  run_sql(s, "CREATE PROPERTY Restored.id INTEGER", 0);
  run_sql(s, "CREATE INDEX ON Restored (id) UNIQUE", 0);
  run_sql(s, "INSERT INTO Restored SET id = 1", 0);
  if (tool_ok(s, "BACKUP DATABASE", "backupFile", name, sizeof name)) {
    unsigned char magic[2] = { 0, 0 };
    snprintf(path, sizeof path, "backups/import/%s", name);
    FILE *archive = fopen(path, "rb");
    CHECK(archive != NULL && fread(magic, 1, 2, archive) == 2 && magic[0] == 'P' && magic[1] == 'K', "the backup is a zip archive");
    if (archive != NULL)
      fclose(archive);
    check_restored(dir, "restored", path, NULL);
    check_restore_errors(dir, path);
    remove(path);
  }
  if (tool_ok(s, "BACKUP DATABASE WITH encryptionKey = 'p4ss'", "backupFile", name, sizeof name)) {
    snprintf(path, sizeof path, "backups/import/%s", name);
    check_restored(dir, "restored-encrypted", path, "p4ss");
    check_restore_key_errors(dir, path);
    remove(path);
  }

  ok(arcadedb_session_close(s, &err), "session_close after the imports");
  ok(arcadedb_database_close(db, &err), "database_close after the imports");
}

/* Reopens the closed database of main, whose type B has 3 rows. */
static void check_read_only(const char *path) {
  char *err = NULL;
  arcadedb_database db = 0;
  arcadedb_session s = 0;
  arcadedb_result r = 0;
  int64_t n = 0;
  if (!ok(arcadedb_database_open(path, ARCADEDB_OPEN_READ_ONLY, &db, &err), "database_open READ_ONLY"))
    return;
  if (ok(arcadedb_session_open(db, &s, &err), "session_open on a read-only database")) {
    if (first_int(s, "SELECT count(*) AS n FROM B", "n", &n))
      CHECK(n == 3, "a read-only database can be read");
    const arcadedb_status st = arcadedb_command(s, "sql", "INSERT INTO B SET n = 4", 0, &r, &err);
    CHECK(st == ARCADEDB_ERROR && r == 0, "a write to a read-only database fails");
    CHECK(err != NULL && strstr(err, "\"exception\":\"DatabaseIsReadOnlyException\"") != NULL, "because it is read-only");
    arcadedb_free_string(err);
    err = NULL;
    ok(arcadedb_session_close(s, &err), "session_close on a read-only database");
  }
  ok(arcadedb_database_close(db, &err), "database_close of a read-only database");
}

/* Opens the database with up to two integer settings (key2 may be NULL). */
static arcadedb_status open_with(const char *path, const int flags, const char *key1, const int64_t v1, const char *key2,
                                 const int64_t v2, arcadedb_database *db, char **error_json) {
  char *err = NULL;
  const arcadedb_params p = arcadedb_params_new();
  ok(arcadedb_params_put_int(p, key1, v1, &err), "params_put_int setting");
  if (key2 != NULL)
    ok(arcadedb_params_put_int(p, key2, v2, &err), "params_put_int second setting");
  const arcadedb_status st = arcadedb_database_open_with(path, flags, p, db, error_json);
  arcadedb_params_free(p);
  return st;
}

/* The number of buckets of a new type, which arcadedb.typeDefaultBuckets decides, and the WAL flush mode in force. */
static void check_settings_of(const arcadedb_database db, const char *type, const int64_t buckets, const int64_t flush) {
  char *err = NULL;
  char text[200];
  arcadedb_session s = 0;
  if (!ok(arcadedb_session_open(db, &s, &err), "session_open for the settings"))
    return;
  snprintf(text, sizeof text, "CREATE DOCUMENT TYPE %s", type);
  run_sql(s, text, 0);
  snprintf(text, sizeof text, "SELECT buckets.size() AS n FROM schema:types WHERE name = '%s'", type);
  check_count(s, text, buckets, "a new type has the number of buckets of the setting");
  check_count(s, "SELECT settings[key = 'arcadedb.txWalFlush'][0].value AS n FROM schema:database", flush,
              "the WAL flush mode is the one of the setting");
  ok(arcadedb_session_close(s, &err), "session_close for the settings");
}

static void check_settings(const char *dir) {
  static const char flush[] = "arcadedb.txWalFlush", buckets[] = "arcadedb.typeDefaultBuckets";
  char *err = NULL;
  char a_path[500], b_path[500], bad_path[500];
  arcadedb_database a = 0, b = 0, bad = 12345;
  snprintf(a_path, sizeof a_path, "%s/settings_a", dir);
  snprintf(b_path, sizeof b_path, "%s/settings_b", dir);
  snprintf(bad_path, sizeof bad_path, "%s/settings_bad", dir);

  if (!ok(open_with(a_path, ARCADEDB_OPEN_CREATE, flush, 2, buckets, 3, &a, &err), "database_open_with") ||
      !ok(open_with(b_path, ARCADEDB_OPEN_CREATE, flush, 1, buckets, 5, &b, &err), "database_open_with other values"))
    return;
  check_settings_of(a, "T1", 3, 2);
  check_settings_of(b, "T1", 5, 1);
  ok(arcadedb_database_close(b, &err), "database_close b");

  /* saved with the database, and replaced one by one on an existing one */
  ok(arcadedb_database_close(a, &err), "database_close a");
  if (ok(arcadedb_database_open(a_path, 0, &a, &err), "database_open after database_open_with")) {
    check_settings_of(a, "T2", 3, 2);
    ok(arcadedb_database_close(a, &err), "database_close a again");
  }
  if (ok(open_with(a_path, 0, flush, 1, NULL, 0, &a, &err), "database_open_with on an existing database")) {
    check_settings_of(a, "T3", 3, 1);

    ok(arcadedb_database_set_read_your_writes(a, 0, &err), "read-your-writes off");
    arcadedb_session s = 0;
    if (ok(arcadedb_session_open(a, &s, &err), "session_open with read-your-writes off")) {
      ok(arcadedb_begin(s, &err), "begin with read-your-writes off");
      run_sql(s, "INSERT INTO T3 SET n = 1", 0);
      ok(arcadedb_database_set_read_your_writes(a, 1, &err), "read-your-writes on during a transaction");
      run_sql(s, "INSERT INTO T3 SET n = 2", 0);
      ok(arcadedb_commit(s, &err), "commit after the change of read-your-writes");
      check_count(s, "SELECT count(*) AS n FROM T3", 2, "both inserts are committed");
      ok(arcadedb_session_close(s, &err), "session_close with read-your-writes off");
    }
    ok(arcadedb_database_set_read_your_writes(a, 1, &err), "read-your-writes on");
    ok(arcadedb_database_close(a, &err), "database_close a last");
    EXPECT_ERROR(arcadedb_database_set_read_your_writes(a, 1, &err), "ARGUMENT", "read-your-writes of a closed database fails");
  }

  /* a setting given as text that names a class: the image must be able to load it */
  arcadedb_params p = arcadedb_params_new();
  ok(arcadedb_params_put_string(p, "arcadedb.dateImplementation", "java.util.Date", 14, &err), "params_put_string setting");
  if (ok(arcadedb_database_open_with(a_path, 0, p, &a, &err), "database_open_with a date class"))
    ok(arcadedb_database_close(a, &err), "database_close with a date class");
  arcadedb_params_free(p);

  EXPECT_ERROR(open_with(bad_path, ARCADEDB_OPEN_CREATE, "arcadedb.noSuchSetting", 1, NULL, 0, &bad, &err), "ARGUMENT",
               "an unknown setting fails");
  CHECK(bad == 0, "database_open_with failure zeroes *out");
  EXPECT_ERROR(open_with(bad_path, ARCADEDB_OPEN_CREATE, flush, 3, NULL, 0, &bad, &err), "ARGUMENT", "an invalid value fails");
  EXPECT_ERROR(open_with(bad_path, ARCADEDB_OPEN_CREATE, "arcadedb.queryMaxConcurrent", 1, NULL, 0, &bad, &err), "ARGUMENT",
               "a setting that is not database-scoped fails");
  CHECK(!ar_is_dir(bad_path), "a rejected setting creates no database");
}

int main(void) {
  setvbuf(stdout, NULL, AR_LINE_BUFFERED, 0); /* keep every line when a hung shutdown ends the run at once */
  char *err = NULL;
  CHECK(arcadedb_abi_version() == 1, "abi version is 1");

  char dir[400];
  if (ar_temp_dir(dir, sizeof dir, "arcadedb-smoke")) {
    fprintf(stderr, "cannot create a temporary directory\n");
    return 2;
  }
  char path[512];
  snprintf(path, sizeof path, "%s/db", dir);

  arcadedb_database db = 0;
  if (!ok(arcadedb_database_open(path, ARCADEDB_OPEN_CREATE, &db, &err), "database_open CREATE"))
    return 1;
  CHECK(db != 0, "database handle is non-zero");

  arcadedb_session s = 0;
  if (!ok(arcadedb_session_open(db, &s, &err), "session_open"))
    return 1;

  arcadedb_result r = 0;
  if (ok(arcadedb_command(s, "sql", "CREATE VERTEX TYPE V", 0, &r, &err), "CREATE VERTEX TYPE V"))
    arcadedb_result_close(r);

  /* "é\0x": 4 bytes, a two-byte UTF-8 character and an embedded NUL */
  static const char payload[] = { (char) 0xC3, (char) 0xA9, 0x00, 'x' };
  arcadedb_params p = arcadedb_params_new();
  CHECK(p != 0, "params_new");
  ok(arcadedb_params_put_string(p, "s", payload, sizeof payload, &err), "params_put_string length 4");
  if (ok(arcadedb_command(s, "opencypher", "CREATE (:V {s: $s})", p, &r, &err), "cypher CREATE with $s"))
    arcadedb_result_close(r);
  arcadedb_params_free(p);

  if (ok(arcadedb_query(s, "sql", "SELECT s FROM V", 0, &r, &err), "query SELECT s FROM V")) {
    arcadedb_value row = 0;
    ok(arcadedb_result_next(r, &row, &err), "result_next first row");
    CHECK(row != 0, "one row");
    CHECK(arcadedb_value_kind(row) == ARCADEDB_KIND_MAP, "row is a MAP");
    const arcadedb_value v = arcadedb_value_map_get(row, "s");
    CHECK(arcadedb_value_kind(v) == ARCADEDB_KIND_STRING, "s is a STRING");
    size_t len = 0;
    const char *bytes = arcadedb_value_string(v, &len);
    CHECK(bytes != NULL && len == sizeof payload && memcmp(bytes, payload, sizeof payload) == 0, "s round-trips byte-exact with length 4");
    const char *again = arcadedb_value_string(v, &len);
    CHECK(again == bytes, "value_string copies once per value");
    CHECK(arcadedb_value_bytes(v, &len) == NULL && len == 0, "value_bytes on a STRING is NULL after value_string");
    size_t klen = 0;
    const char *key = arcadedb_value_map_key(row, 0, &klen);
    CHECK(key != NULL && klen == 1 && key[0] == 's', "map_key 0 of the row is \"s\"");
    int64_t i = 0;
    EXPECT_ERROR(arcadedb_value_int(v, &i, &err), "ARGUMENT", "value_int on a STRING fails");
    ok(arcadedb_result_next(r, &row, &err), "result_next at end");
    CHECK(row == 0, "end of result");
    CHECK(arcadedb_value_kind(v) == -1, "value handle invalid after result_next");
    arcadedb_result_close(r);
  }

  /* a bare record row: RECORD kind and its type name */
  if (ok(arcadedb_query(s, "sql", "SELECT FROM V", 0, &r, &err), "query SELECT FROM V")) {
    arcadedb_value row = 0;
    ok(arcadedb_result_next(r, &row, &err), "result_next record row");
    CHECK(arcadedb_value_kind(row) == ARCADEDB_KIND_RECORD, "bare row is a RECORD");
    const char *type = arcadedb_value_record_type(row);
    CHECK(type != NULL && strcmp(type, "V") == 0, "record_type is \"V\"");
    CHECK(arcadedb_value_record_kind(row) == ARCADEDB_RECORD_VERTEX, "record_kind is VERTEX");
    arcadedb_result_close(r);
  }

  /* BYTES and STRING copies live in separate slots: a cached copy of one never answers the other accessor */
  static const uint8_t blob[] = { 0x00, 0xFF, 0x10 };
  p = arcadedb_params_new();
  ok(arcadedb_params_put_bytes(p, "b", blob, sizeof blob, &err), "params_put_bytes");
  if (ok(arcadedb_query(s, "sql", "SELECT :b AS b, 'abc' AS t", p, &r, &err), "query SELECT :b, 'abc'")) {
    arcadedb_value row = 0;
    ok(arcadedb_result_next(r, &row, &err), "result_next bytes row");
    const arcadedb_value b = arcadedb_value_map_get(row, "b");
    const arcadedb_value t = arcadedb_value_map_get(row, "t");
    CHECK(arcadedb_value_kind(b) == ARCADEDB_KIND_BYTES, "b is BYTES");
    size_t len = 0;
    const uint8_t *got = arcadedb_value_bytes(b, &len);
    CHECK(got != NULL && len == sizeof blob && memcmp(got, blob, sizeof blob) == 0, "bytes round-trip");
    CHECK(arcadedb_value_string(b, &len) == NULL && len == 0, "value_string on BYTES is NULL after value_bytes");
    CHECK(arcadedb_value_string(t, &len) != NULL && len == 3, "value_string on STRING t");
    CHECK(arcadedb_value_bytes(t, &len) == NULL && len == 0, "value_bytes on STRING is NULL after value_string");
    arcadedb_result_close(r);
  }
  arcadedb_params_free(p);

  /* command_batch: one statement over three parameter sets, in one implicit transaction */
  ok(arcadedb_command(s, "sql", "CREATE DOCUMENT TYPE B", 0, &r, &err), "CREATE DOCUMENT TYPE B");
  arcadedb_result_close(r);
  arcadedb_params rows[3];
  for (int i = 0; i < 3; i++) {
    rows[i] = arcadedb_params_new();
    ok(arcadedb_params_put_int(rows[i], "n", i + 1, &err), "params_put_int n");
  }
  ok(arcadedb_command_batch(s, "sql", "INSERT INTO B SET n = :n", rows, 3, &err), "command_batch inserts 3 rows");
  ok(arcadedb_command_batch(s, "sql", "INSERT INTO B SET n = 9", NULL, 0, &err), "command_batch with count 0 is a no-op");
  EXPECT_ERROR(arcadedb_command_batch(s, "sql", "INSERT INTO B SET n = :n", NULL, 2, &err), "ARGUMENT",
               "command_batch with NULL params and count 2 fails");
  for (int i = 0; i < 3; i++)
    arcadedb_params_free(rows[i]);
  if (ok(arcadedb_query(s, "sql", "SELECT count(*) AS c FROM B", 0, &r, &err), "query count of B")) {
    arcadedb_value row = 0;
    int64_t n = 0;
    ok(arcadedb_result_next(r, &row, &err), "result_next count row");
    ok(arcadedb_value_int(arcadedb_value_map_get(row, "c"), &n, &err), "value_int c");
    CHECK(n == 3, "command_batch stored 3 rows");
    arcadedb_result_close(r);
  }

  /* result_next_rows: many rows in one encoded buffer, compared byte for byte with the layout in the header */
  if (ok(arcadedb_query(s, "sql", "SELECT n FROM B ORDER BY n", 0, &r, &err), "query n of B")) {
    static const uint8_t first_two[] = {
      ARCADEDB_KIND_MAP, 1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 'n', ARCADEDB_KIND_INT, 1, 0, 0, 0, 0, 0, 0, 0,
      ARCADEDB_KIND_MAP, 1, 0, 0, 0, 0, 0, 0, 0, ARCADEDB_KIND_INT, 2, 0, 0, 0, 0, 0, 0, 0 };
    const uint8_t *buf = NULL;
    size_t len = 0, n_rows = 0;
    ok(arcadedb_result_next_rows(r, 2, &buf, &len, &n_rows, &err), "result_next_rows 2");
    CHECK(n_rows == 2 && buf != NULL && len == sizeof first_two && memcmp(buf, first_two, len) == 0, "two rows, encoded as documented");
    EXPECT_ERROR(arcadedb_result_next_rows(r, 0, &buf, &len, &n_rows, &err), "ARGUMENT", "result_next_rows with max_rows 0 fails");
    CHECK(buf == NULL && len == 0 && n_rows == 0, "result_next_rows failure zeroes its outputs");
    EXPECT_ERROR(arcadedb_result_next_rows(r, 2, NULL, &len, &n_rows, &err), "ARGUMENT", "result_next_rows with NULL buf fails");
    EXPECT_ERROR(arcadedb_result_next_rows(r, 2, &buf, NULL, &n_rows, &err), "ARGUMENT", "result_next_rows with NULL len fails");
    EXPECT_ERROR(arcadedb_result_next_rows(r, 2, &buf, &len, NULL, &err), "ARGUMENT", "result_next_rows with NULL n_rows fails");
    ok(arcadedb_result_next_rows(r, SIZE_MAX, &buf, &len, &n_rows, &err), "result_next_rows SIZE_MAX");
    CHECK(n_rows == 1 && buf != NULL && len == 23 && buf[15] == 3, "the failed calls consumed no row: the third one is left");
    ok(arcadedb_result_next_rows(r, 2, &buf, &len, &n_rows, &err), "result_next_rows at end");
    CHECK(n_rows == 0 && buf == NULL && len == 0, "no rows at the end");
    arcadedb_result_close(r);
    EXPECT_ERROR(arcadedb_result_next_rows(r, 2, &buf, &len, &n_rows, &err), "ARGUMENT", "result_next_rows on a closed result fails");
  }

  r = 0;
  err = NULL;
  EXPECT_ERROR(arcadedb_query(s, "sql", "SELEC", 0, &r, &err), "PARSING", "query SELEC fails");
  CHECK(r == 0, "no result created on failure");

  /* failures zero the out-parameters instead of leaving the caller's previous value there */
  r = 12345;
  EXPECT_ERROR(arcadedb_query(s, "sql", NULL, 0, &r, &err), "ARGUMENT", "query with NULL text fails with ARGUMENT");
  CHECK(r == 0, "query failure zeroes *out");
  r = 12345;
  EXPECT_ERROR(arcadedb_command(s, NULL, "SELECT 1", 0, &r, &err), "ARGUMENT", "command with NULL language fails with ARGUMENT");
  CHECK(r == 0, "command failure zeroes *out");
  arcadedb_value stale = 12345;
  EXPECT_ERROR(arcadedb_result_next(0, &stale, &err), "ARGUMENT", "result_next on handle 0 fails");
  CHECK(stale == 0, "result_next failure zeroes *row");
  char missing[600];
  snprintf(missing, sizeof missing, "%s/missing", dir);
  arcadedb_database nodb = 12345;
  EXPECT_ERROR(arcadedb_database_open(missing, 0, &nodb, &err), "ARGUMENT", "database_open of a missing path fails");
  CHECK(nodb == 0, "database_open failure zeroes *out");
  int64_t stale_int = 12345;
  EXPECT_ERROR(arcadedb_value_int(0, &stale_int, &err), "ARGUMENT", "value_int on handle 0 fails");
  CHECK(stale_int == 0, "value_int failure zeroes *out");

  /* a NULL string with length 0 is stored as null, not "" */
  p = arcadedb_params_new();
  ok(arcadedb_params_put_string(p, "n", NULL, 0, &err), "params_put_string NULL, 0");
  if (ok(arcadedb_query(s, "sql", "SELECT :n AS n", p, &r, &err), "query SELECT :n")) {
    arcadedb_value row = 0;
    ok(arcadedb_result_next(r, &row, &err), "result_next null-string row");
    CHECK(arcadedb_value_kind(arcadedb_value_map_get(row, "n")) == ARCADEDB_KIND_NULL, "a NULL string param reads back as NULL");
    arcadedb_result_close(r);
  }
  arcadedb_params_free(p);

  /* a row's values and its result are bound to the session's thread */
  if (ok(arcadedb_query(s, "sql", "SELECT 1 AS one, 2 AS two", 0, &r, &err), "query for the foreign-thread check")) {
    arcadedb_value row = 0;
    ok(arcadedb_result_next(r, &row, &err), "result_next for the foreign-thread check");
    struct foreign_call f = { row, r, 99 };
    ar_thread_t foreign;
    if (ar_thread_start(&foreign, foreign_reader, &f)) {
      fprintf(stderr, "cannot start a thread\n");
      return 2;
    }
    ar_thread_join(foreign);
    CHECK(f.kind == -1, "value_kind from another thread fails");
    CHECK(arcadedb_value_kind(row) == ARCADEDB_KIND_MAP, "row still valid after result_close from another thread");
    ok(arcadedb_result_next(r, &row, &err), "result still open after result_close from another thread");
    CHECK(row == 0, "end of the foreign-thread result");
    arcadedb_result_close(r);
  }

  /* full-text index (Lucene) */
  char text[64];
  if (run_sql(s, "CREATE DOCUMENT TYPE Article", 0) && run_sql(s, "CREATE PROPERTY Article.title STRING", 0) &&
      run_sql(s, "CREATE PROPERTY Article.content STRING", 0) && run_sql(s, "CREATE INDEX ON Article (content) FULL_TEXT", 0) &&
      run_sql(s, "INSERT INTO Article SET title = 'one', content = 'Java is a programming language'", 0) &&
      run_sql(s, "INSERT INTO Article SET title = 'two', content = 'ArcadeDB is a multi-model database'", 0) &&
      run_sql(s, "INSERT INTO Article SET title = 'three', content = 'Java database drivers'", 0)) {
    p = arcadedb_params_new();
    ok(arcadedb_params_put_string(p, "q", "+java +database", 15, &err), "params_put_string full-text query");
    const int rows = first_string(s, "SELECT title FROM Article WHERE SEARCH_INDEX('Article[content]', :q) = true", p, "title",
                                  text, sizeof text);
    CHECK(rows == 1 && strcmp(text, "three") == 0, "full-text SEARCH_INDEX finds the one matching article");
    arcadedb_params_free(p);
  }

  /* a full-text index with a named analyzer: the engine instantiates it by class name */
  if (run_sql(s, "CREATE DOCUMENT TYPE Art", 0) && run_sql(s, "CREATE PROPERTY Art.content STRING", 0) &&
      run_sql(s, "CREATE INDEX ON Art (content) FULL_TEXT METADATA {\"analyzer\":\"org.apache.lucene.analysis.en.EnglishAnalyzer\"}",
              0) &&
      run_sql(s, "INSERT INTO Art SET content = 'Databases are running'", 0)) {
    p = arcadedb_params_new();
    ok(arcadedb_params_put_string(p, "q", "database", 8, &err), "params_put_string EnglishAnalyzer query");
    const int rows = first_string(s, "SELECT content FROM Art WHERE SEARCH_INDEX('Art[content]', :q) = true", p, "content", text,
                                  sizeof text);
    CHECK(rows == 1 && strcmp(text, "Databases are running") == 0, "EnglishAnalyzer index stems and finds the article");
    arcadedb_params_free(p);
  }

  /* the engine's math_* SQL functions call java.lang.Math reflectively */
  int64_t n = 0;
  if (first_int(s, "SELECT math_abs(-7) AS n", "n", &n))
    CHECK(n == 7, "math_abs(-7) is 7");
  if (first_int(s, "SELECT math_max(3, 9) AS n", "n", &n))
    CHECK(n == 9, "math_max(3, 9) is 9");

  /* vector index (jvector) */
  if (run_sql(s, "CREATE DOCUMENT TYPE Doc", 0) && run_sql(s, "CREATE PROPERTY Doc.name STRING", 0) &&
      run_sql(s, "CREATE PROPERTY Doc.embedding ARRAY_OF_FLOATS", 0) &&
      run_sql(s, "CREATE INDEX ON Doc (embedding) LSM_VECTOR METADATA {dimensions: 3, similarity: 'COSINE'}", 0)) {
    static const char *names[] = { "x", "y", "z" };
    static const float vectors[3][3] = { { 1, 0, 0 }, { 0, 1, 0 }, { 0, 0, 1 } };
    for (int i = 0; i < 3; i++) {
      p = arcadedb_params_new();
      ok(arcadedb_params_put_string(p, "n", names[i], 1, &err), "params_put_string name");
      ok(arcadedb_params_put_vector(p, "e", vectors[i], 3, &err), "params_put_vector embedding");
      run_sql(s, "INSERT INTO Doc SET name = :n, embedding = :e", p);
      arcadedb_params_free(p);
    }
    static const float q[] = { 0.1f, 0.9f, 0.0f };
    p = arcadedb_params_new();
    ok(arcadedb_params_put_vector(p, "q", q, 3, &err), "params_put_vector query");
    const int rows = first_string(s, "SELECT name, distance FROM (SELECT expand(vectorNeighbors('Doc[embedding]', :q, 2)))", p,
                                  "name", text, sizeof text);
    CHECK(rows == 2 && strcmp(text, "y") == 0, "vectorNeighbors returns 2 rows, nearest first");
    arcadedb_params_free(p);
  }

  check_param_round_trips(s);
  check_times_and_durations(s);
  check_rollback(s);
  if (!check_conflict(db, s)) {
    fprintf(stderr, "cannot start a thread\n");
    return 2;
  }
  check_import_export_backup(dir);
  check_settings(dir);

  err = NULL;
  EXPECT_ERROR(arcadedb_begin(0, &err), "ARGUMENT", "begin on handle 0 fails");
  CHECK(arcadedb_begin(0, NULL) == ARCADEDB_ERROR, "NULL error_json opts out");

  err = NULL;
  ok(arcadedb_session_close(s, &err), "session_close");
  err = NULL;
  ok(arcadedb_database_close(db, &err), "database_close");
  err = NULL;
  EXPECT_ERROR(arcadedb_database_close(db, &err), "ARGUMENT", "double database_close fails");

  check_read_only(path);

  arcadedb_thread_release();
  CHECK(arcadedb_abi_version() == 1, "a released thread re-attaches on its next call");

  /* a path is UTF-8: the directory on disk carries the same characters, whatever the system's code page */
  char intl[500];
  snprintf(intl, sizeof intl, "%s/Jos\xC3\xA9 with spaces", dir);
  arcadedb_database intl_db = 0;
  err = NULL;
  if (ok(arcadedb_database_open(intl, ARCADEDB_OPEN_CREATE, &intl_db, &err), "database_open in a non-ASCII path with spaces")) {
    CHECK(ar_is_dir(intl), "the database directory has its UTF-8 name");
    err = NULL;
    ok(arcadedb_database_close(intl_db, &err), "close the non-ASCII database");
  }

  ar_thread_t worker;
  if (ar_thread_start(&worker, attached_worker, NULL)) {
    fprintf(stderr, "cannot start a thread\n");
    return 2;
  }
  ar_mutex_lock(&worker_lock);
  while (!worker_called)
    ar_cond_wait(&worker_cond, &worker_lock);
  ar_mutex_unlock(&worker_lock);

  /* the worker is still attached: shutdown must detach it, not wait for it */
  ar_watchdog(60, "FAIL arcadedb_shutdown hung with another thread still attached");
  arcadedb_shutdown();
  ar_watchdog_cancel();
  printf("ok   shutdown returned with another thread still attached\n");
  arcadedb_shutdown();
  printf("ok   shutdown twice\n");

  db = 0;
  err = NULL;
  EXPECT_ERROR(arcadedb_database_open(path, ARCADEDB_OPEN_CREATE, &db, &err), "ARGUMENT", "database_open after shutdown fails");
  CHECK(db == 0, "no handle after shutdown");
  CHECK(arcadedb_params_new() == 0, "params_new after shutdown returns 0");
  CHECK(arcadedb_value_kind(1) == -1, "value_kind after shutdown returns -1");

  ar_remove_dir(dir);

  if (failures != 0) {
    printf("%d check(s) failed\n", failures);
    return 1;
  }
  printf("all checks passed\n");
  return 0;
}
