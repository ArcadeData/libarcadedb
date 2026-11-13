/* SPDX-License-Identifier: Apache-2.0 */
/* libarcadedb C demo: schema, typed params, queries, record walking and error handling over the typed C ABI.
 * Exits non-zero on any failed check. */
#define _DARWIN_C_SOURCE
#define _DEFAULT_SOURCE
#include "arcadedb.h"

#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static int failures = 0;

#define CHECK(cond, what)                                \
  do {                                                   \
    if (cond)                                            \
      printf("  ok   %s\n", what);                       \
    else {                                               \
      printf("  FAIL %s (line %d)\n", what, __LINE__);   \
      failures++;                                        \
    }                                                    \
  } while (0)

/* Aborts the demo on an unexpected error: nothing after it can be trusted. */
static void must(const arcadedb_status st, char *err, const char *what) {
  if (st == ARCADEDB_OK) {
    arcadedb_free_string(err);
    return;
  }
  printf("FATAL %s: %s\n", what, err ? err : "(no detail)");
  arcadedb_free_string(err);
  exit(1);
}

/* The status is read into a local first: C leaves argument evaluation order unspecified, so `err` must not be read in the same call expression. */
#define MUST(call, what)                          \
  do {                                            \
    err = NULL;                                   \
    const arcadedb_status must_st_ = (call);      \
    must(must_st_, err, what);                    \
  } while (0)

static void indent(const int depth) {
  printf("%*s", depth * 2, "");
}

static void print_string(const char *s, const size_t len) {
  printf("\"%.*s\"", (int) len, s);
}

static void print_value(const arcadedb_value v, const int depth);

/* Prints a record: type, kind, RID, edge endpoints and properties. */
static void print_record(const arcadedb_value v, const int depth) {
  static const char *const kinds[] = {"document", "vertex", "edge"};
  int32_t bucket = 0;
  int64_t pos = 0;
  char *err = NULL;
  const int kind = arcadedb_value_record_kind(v);
  const char *type = arcadedb_value_record_type(v);
  MUST(arcadedb_value_rid(v, &bucket, &pos, &err), "record rid");
  printf("%s %s #%d:%" PRId64 "\n", kind >= 0 && kind <= 2 ? kinds[kind] : "?", type ? type : "?", bucket, pos);
  if (kind == ARCADEDB_RECORD_EDGE) {
    err = NULL;
    MUST(arcadedb_value_edge_out(v, &bucket, &pos, &err), "edge out");
    indent(depth + 1);
    printf("out = #%d:%" PRId64 "\n", bucket, pos);
    err = NULL;
    MUST(arcadedb_value_edge_in(v, &bucket, &pos, &err), "edge in");
    indent(depth + 1);
    printf("in  = #%d:%" PRId64 "\n", bucket, pos);
  }
  indent(depth + 1);
  printf("properties: ");
  print_value(arcadedb_value_record_properties(v), depth + 1);
}

/* Prints any value, recursing into lists, maps and record properties. */
static void print_value(const arcadedb_value v, const int depth) {
  char *err = NULL;
  size_t len = 0;
  switch (arcadedb_value_kind(v)) {
    case ARCADEDB_KIND_NULL:
      printf("null\n");
      break;
    case ARCADEDB_KIND_BOOL: {
      uint8_t b = 0;
      MUST(arcadedb_value_bool(v, &b, &err), "bool");
      printf("%s\n", b ? "true" : "false");
      break;
    }
    case ARCADEDB_KIND_INT: {
      int64_t i = 0;
      MUST(arcadedb_value_int(v, &i, &err), "int");
      printf("%" PRId64 "\n", i);
      break;
    }
    case ARCADEDB_KIND_FLOAT: {
      double d = 0;
      MUST(arcadedb_value_float(v, &d, &err), "float");
      printf("%g\n", d);
      break;
    }
    case ARCADEDB_KIND_DECIMAL: {
      const char *s = arcadedb_value_string(v, &len);
      printf("decimal ");
      print_string(s, len);
      printf("\n");
      break;
    }
    case ARCADEDB_KIND_STRING: {
      const char *s = arcadedb_value_string(v, &len);
      print_string(s, len);
      printf("\n");
      break;
    }
    case ARCADEDB_KIND_BYTES:
      arcadedb_value_bytes(v, &len);
      printf("bytes[%zu]\n", len);
      break;
    case ARCADEDB_KIND_DATE: {
      int32_t y = 0, m = 0, d = 0;
      MUST(arcadedb_value_date(v, &y, &m, &d, &err), "date");
      printf("date %04d-%02d-%02d\n", y, m, d);
      break;
    }
    case ARCADEDB_KIND_DATETIME: {
      int64_t secs = 0;
      int32_t nanos = 0, off = 0;
      uint8_t has_off = 0;
      MUST(arcadedb_value_datetime(v, &secs, &nanos, &off, &has_off, &err), "datetime");
      const char *zone = arcadedb_value_zone(v);
      printf("datetime epoch=%" PRId64 ".%09d offset=%s zone=%s\n", secs, nanos, has_off ? "yes" : "no", zone ? zone : "none");
      break;
    }
    case ARCADEDB_KIND_TIME: {
      int64_t nanos = 0;
      int32_t off = 0;
      uint8_t has_off = 0;
      MUST(arcadedb_value_time(v, &nanos, &off, &has_off, &err), "time");
      printf("time nanos_of_day=%" PRId64 "\n", nanos);
      break;
    }
    case ARCADEDB_KIND_DURATION: {
      int64_t secs = 0;
      int32_t nanos = 0;
      MUST(arcadedb_value_duration(v, &secs, &nanos, &err), "duration");
      printf("duration %" PRId64 "s %dns\n", secs, nanos);
      break;
    }
    case ARCADEDB_KIND_RID: {
      int32_t bucket = 0;
      int64_t pos = 0;
      MUST(arcadedb_value_rid(v, &bucket, &pos, &err), "rid");
      printf("rid #%d:%" PRId64 "\n", bucket, pos);
      break;
    }
    case ARCADEDB_KIND_RECORD:
      print_record(v, depth);
      break;
    case ARCADEDB_KIND_LIST: {
      const size_t n = arcadedb_value_list_len(v);
      printf("list[%zu]\n", n);
      for (size_t i = 0; i < n; i++) {
        indent(depth + 1);
        printf("[%zu] ", i);
        print_value(arcadedb_value_list_get(v, i), depth + 1);
      }
      break;
    }
    case ARCADEDB_KIND_MAP: {
      const size_t n = arcadedb_value_map_len(v);
      printf("map{%zu}\n", n);
      for (size_t i = 0; i < n; i++) {
        const char *k = arcadedb_value_map_key(v, i, &len);
        indent(depth + 1);
        print_string(k, len);
        printf(" = ");
        print_value(arcadedb_value_map_value(v, i), depth + 1);
      }
      break;
    }
    case ARCADEDB_KIND_VECTOR: {
      const size_t dim = arcadedb_value_vector_dim(v);
      float *f = malloc(dim * sizeof(float));
      MUST(arcadedb_value_vector_copy(v, f, dim, &err), "vector");
      printf("vector[");
      for (size_t i = 0; i < dim; i++)
        printf("%s%g", i ? ", " : "", f[i]);
      printf("]\n");
      free(f);
      break;
    }
    case ARCADEDB_KIND_OTHER: {
      const char *s = arcadedb_value_string(v, &len);
      printf("other ");
      print_string(s, len);
      printf("\n");
      break;
    }
    default:
      printf("<invalid value handle>\n");
      failures++;
  }
}

/* Runs a command that returns no rows of interest and closes its result. */
static void run(const arcadedb_session s, const char *lang, const char *text, const arcadedb_params p) {
  char *err = NULL;
  arcadedb_result r = 0;
  MUST(arcadedb_command(s, lang, text, p, &r, &err), text);
  arcadedb_result_close(r);
}

/* Fills a person's typed params. */
static arcadedb_params person_params(const char *name, const int y, const int m, const int d, const double score, const float emb[3]) {
  char *err = NULL;
  arcadedb_params p = arcadedb_params_new();
  MUST(arcadedb_params_put_string(p, "name", name, strlen(name), &err), "put name");
  err = NULL;
  MUST(arcadedb_params_put_date(p, "born", y, m, d, &err), "put born");
  err = NULL;
  MUST(arcadedb_params_put_float(p, "score", score, &err), "put score");
  err = NULL;
  MUST(arcadedb_params_put_vector(p, "emb", emb, 3, &err), "put emb");
  return p;
}

static int same_rid(const int32_t b1, const int64_t p1, const int32_t b2, const int64_t p2) {
  return b1 == b2 && p1 == p2;
}

int main(void) {
  char *err = NULL;
  char dir[] = "/tmp/libarcadedb-c-demo-XXXXXX";

  printf("1. ABI version\n");
  CHECK(arcadedb_abi_version() == 1, "arcadedb_abi_version() == 1");

  printf("2. Open a database and a session\n");
  if (mkdtemp(dir) == NULL) {
    perror("mkdtemp");
    return 1;
  }
  char path[256];
  snprintf(path, sizeof path, "%s/demo-db", dir);
  arcadedb_database db = 0;
  arcadedb_session s = 0;
  MUST(arcadedb_database_open(path, ARCADEDB_OPEN_CREATE, &db, &err), "open");
  err = NULL;
  MUST(arcadedb_session_open(db, &s, &err), "session open");
  printf("  database at %s\n", path);

  printf("3. SQL schema\n");
  run(s, "sql", "CREATE VERTEX TYPE Person", 0);
  run(s, "sql", "CREATE VERTEX TYPE City", 0);
  run(s, "sql", "CREATE EDGE TYPE LivesIn", 0);
  run(s, "sql", "CREATE PROPERTY Person.name STRING", 0);
  run(s, "sql", "CREATE PROPERTY Person.born DATE", 0);
  run(s, "sql", "CREATE PROPERTY Person.score DOUBLE", 0);
  run(s, "sql", "CREATE PROPERTY Person.embedding ARRAY_OF_FLOATS", 0);
  run(s, "sql", "CREATE INDEX ON Person (name) UNIQUE", 0);

  printf("4. Cypher with typed params, in a transaction\n");
  static const char *const create_person =
      "CREATE (:Person {name: $name, born: $born, score: $score, embedding: $emb})";
  const float ann_emb[3] = {0.1f, 0.2f, 0.3f};
  const float bob_emb[3] = {0.3f, 0.2f, 0.1f};
  MUST(arcadedb_begin(s, &err), "begin");
  arcadedb_params p = person_params("Ann", 1990, 5, 17, 0.75, ann_emb);
  run(s, "opencypher", create_person, p);
  arcadedb_params_free(p);
  p = person_params("Bob", 1985, 1, 2, 0.5, bob_emb);
  run(s, "opencypher", create_person, p);
  arcadedb_params_free(p);
  run(s, "opencypher", "CREATE (:City {name: 'Rome'})", 0);
  run(s, "opencypher", "MATCH (p:Person), (c:City {name: 'Rome'}) CREATE (p)-[:LivesIn]->(c)", 0);
  err = NULL;
  MUST(arcadedb_commit(s, &err), "commit");

  printf("5. SQL query with a named parameter\n");
  p = arcadedb_params_new();
  MUST(arcadedb_params_put_float(p, "min", 0.6, &err), "put min");
  arcadedb_result r = 0;
  err = NULL;
  MUST(arcadedb_query(s, "sql", "SELECT name, born FROM Person WHERE score > :min ORDER BY name", p, &r, &err), "sql query");
  arcadedb_params_free(p);
  arcadedb_value row = 0;
  int rows = 0;
  for (;;) {
    err = NULL;
    MUST(arcadedb_result_next(r, &row, &err), "next");
    if (row == 0)
      break;
    rows++;
    CHECK(arcadedb_value_kind(row) == ARCADEDB_KIND_MAP, "row is a MAP");
    printf("  row %d: ", rows);
    print_value(row, 1);
    size_t len = 0;
    const char *name = arcadedb_value_string(arcadedb_value_map_get(row, "name"), &len);
    CHECK(name != NULL && len == 3 && memcmp(name, "Ann", 3) == 0, "name is Ann");
    const arcadedb_value born = arcadedb_value_map_get(row, "born");
    int32_t y = 0, m = 0, d = 0;
    err = NULL;
    MUST(arcadedb_value_kind(born) == ARCADEDB_KIND_DATE ? arcadedb_value_date(born, &y, &m, &d, &err) : ARCADEDB_ERROR, "born is a DATE");
    CHECK(y == 1990 && m == 5 && d == 17, "born is 1990-05-17");
  }
  CHECK(rows == 1, "exactly one row");
  arcadedb_result_close(r);

  printf("6. Cypher query returning records and a projection\n");
  int32_t rome_b = -1;
  int64_t rome_p = -1;
  err = NULL;
  MUST(arcadedb_query(s, "opencypher", "MATCH (c:City {name: 'Rome'}) RETURN c", 0, &r, &err), "rome query");
  err = NULL;
  MUST(arcadedb_result_next(r, &row, &err), "rome next");
  CHECK(row != 0 && arcadedb_value_kind(row) == ARCADEDB_KIND_RECORD, "single-element RETURN is a RECORD row");
  err = NULL;
  MUST(arcadedb_value_rid(row, &rome_b, &rome_p, &err), "rome rid");
  arcadedb_result_close(r);

  err = NULL;
  MUST(arcadedb_query(s, "opencypher",
                      "MATCH (p:Person)-[r:LivesIn]->(c:City) RETURN p, r, c.name AS city ORDER BY p.name", 0, &r, &err), "graph query");
  rows = 0;
  for (;;) {
    err = NULL;
    MUST(arcadedb_result_next(r, &row, &err), "next");
    if (row == 0)
      break;
    rows++;
    printf("  row %d: ", rows);
    print_value(row, 1);
    const arcadedb_value person = arcadedb_value_map_get(row, "p");
    const arcadedb_value edge = arcadedb_value_map_get(row, "r");
    const arcadedb_value city = arcadedb_value_map_get(row, "city");
    CHECK(arcadedb_value_kind(person) == ARCADEDB_KIND_RECORD && arcadedb_value_record_kind(person) == ARCADEDB_RECORD_VERTEX,
          "p is a VERTEX");
    CHECK(arcadedb_value_kind(edge) == ARCADEDB_KIND_RECORD && arcadedb_value_record_kind(edge) == ARCADEDB_RECORD_EDGE,
          "r is an EDGE");
    int32_t ib = -2;
    int64_t ip = -2;
    err = NULL;
    MUST(arcadedb_value_edge_in(edge, &ib, &ip, &err), "edge in");
    CHECK(same_rid(ib, ip, rome_b, rome_p), "edge in equals the RID of Rome");
    size_t len = 0;
    const char *cs = arcadedb_value_string(city, &len);
    CHECK(cs != NULL && len == 4 && memcmp(cs, "Rome", 4) == 0, "city is \"Rome\"");
  }
  CHECK(rows == 2, "two rows");
  arcadedb_result_close(r);

  printf("   Nested lists and maps (a list of maps)\n");
  err = NULL;
  MUST(arcadedb_query(s, "opencypher",
                      "MATCH (p:Person) RETURN collect({name: p.name, tags: [1, 'x']}) AS people", 0, &r, &err), "nested query");
  err = NULL;
  MUST(arcadedb_result_next(r, &row, &err), "nested next");
  printf("  ");
  print_value(row, 1);
  CHECK(row != 0 && arcadedb_value_kind(arcadedb_value_map_get(row, "people")) == ARCADEDB_KIND_LIST, "collect returns a LIST");
  arcadedb_result_close(r);

  printf("7. Error handling\n");
  p = person_params("Ann", 2000, 1, 1, 0.1, ann_emb);
  arcadedb_result dr = 0;
  err = NULL;
  arcadedb_status st = arcadedb_command(s, "opencypher", create_person, p, &dr, &err);
  arcadedb_params_free(p);
  CHECK(st == ARCADEDB_ERROR, "duplicate insert fails");
  printf("  error_json: %s\n", err ? err : "(none)");
  CHECK(err != NULL && strstr(err, "\"category\":\"DUPLICATED_KEY\"") != NULL, "category DUPLICATED_KEY");
  CHECK(err != NULL && strstr(err, "\"retryable\":false") != NULL, "retryable false");
  arcadedb_free_string(err);

  err = NULL;
  st = arcadedb_query(s, "sql", "SELEC nonsense FROM", 0, &dr, &err);
  CHECK(st == ARCADEDB_ERROR, "parse error fails");
  printf("  error_json: %s\n", err ? err : "(none)");
  CHECK(err != NULL && strstr(err, "\"category\":\"PARSING\"") != NULL, "category PARSING");
  arcadedb_free_string(err);

  printf("8. Close and shut down\n");
  err = NULL;
  MUST(arcadedb_session_close(s, &err), "session close");
  err = NULL;
  MUST(arcadedb_database_close(db, &err), "database close");
  arcadedb_shutdown();

  char cmd[300];
  snprintf(cmd, sizeof cmd, "rm -rf '%s'", dir);
  if (system(cmd) != 0)
    printf("  note: could not remove %s\n", dir);

  if (failures != 0) {
    printf("FAILED: %d check(s)\n", failures);
    return 1;
  }
  printf("demo passed\n");
  return 0;
}
