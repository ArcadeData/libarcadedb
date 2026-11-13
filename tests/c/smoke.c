/* SPDX-License-Identifier: Apache-2.0 */
/* Smoke test of the native library through the public header: exit code 0 only when every check passed. */
#define _DARWIN_C_SOURCE
#define _DEFAULT_SOURCE
#include "arcadedb.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static int failures = 0;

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

int main(void) {
  char *err = NULL;
  CHECK(arcadedb_abi_version() == 1, "abi version is 1");

  char tmpl[] = "/tmp/arcadedb-smoke-XXXXXX";
  char *dir = mkdtemp(tmpl);
  if (dir == NULL) {
    perror("mkdtemp");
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
    int64_t i = 0;
    EXPECT_ERROR(arcadedb_value_int(v, &i, &err), "ARGUMENT", "value_int on a STRING fails");
    ok(arcadedb_result_next(r, &row, &err), "result_next at end");
    CHECK(row == 0, "end of result");
    CHECK(arcadedb_value_kind(v) == -1, "value handle invalid after result_next");
    arcadedb_result_close(r);
  }

  r = 0;
  err = NULL;
  EXPECT_ERROR(arcadedb_query(s, "sql", "SELEC", 0, &r, &err), "PARSING", "query SELEC fails");
  CHECK(r == 0, "no result created on failure");

  err = NULL;
  EXPECT_ERROR(arcadedb_begin(0, &err), "ARGUMENT", "begin on handle 0 fails");
  CHECK(arcadedb_begin(0, NULL) == ARCADEDB_ERROR, "NULL error_json opts out");

  err = NULL;
  ok(arcadedb_session_close(s, &err), "session_close");
  err = NULL;
  ok(arcadedb_database_close(db, &err), "database_close");
  err = NULL;
  EXPECT_ERROR(arcadedb_database_close(db, &err), "ARGUMENT", "double database_close fails");

  arcadedb_thread_release();
  CHECK(arcadedb_abi_version() == 1, "a released thread re-attaches on its next call");

  arcadedb_shutdown();
  arcadedb_shutdown();
  printf("ok   shutdown twice\n");

  db = 0;
  err = NULL;
  EXPECT_ERROR(arcadedb_database_open(path, ARCADEDB_OPEN_CREATE, &db, &err), "ARGUMENT", "database_open after shutdown fails");
  CHECK(db == 0, "no handle after shutdown");
  CHECK(arcadedb_params_new() == 0, "params_new after shutdown returns 0");
  CHECK(arcadedb_value_kind(1) == -1, "value_kind after shutdown returns -1");

  char cmd[600];
  snprintf(cmd, sizeof cmd, "rm -rf '%s'", dir);
  if (system(cmd) != 0)
    printf("warn could not remove %s\n", dir);

  if (failures != 0) {
    printf("%d check(s) failed\n", failures);
    return 1;
  }
  printf("all checks passed\n");
  return 0;
}
