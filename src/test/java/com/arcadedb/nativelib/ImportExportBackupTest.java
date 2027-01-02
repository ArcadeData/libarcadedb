// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib;

import com.arcadedb.GlobalConfiguration;
import com.arcadedb.serializer.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** IMPORT, EXPORT and BACKUP DATABASE and LOAD CSV through the command call, on local files. */
class ImportExportBackupTest {
  private static final String PEOPLE_MAPPING =
      " WITH commitEvery = 1, mapping = {\"People\": [{\"@cat\": \"v\", \"@type\": \"Person\", \"@id\": \"id\"}]}";

  private static final String NEO4J = """
      {"type":"node","id":"0","labels":["User"],"properties":{"name":"Adam","age":42}}
      {"type":"node","id":"1","labels":["User"],"properties":{"name":"Jim","age":43}}
      {"id":"0","type":"relationship","label":"KNOWS","properties":{"since":1993},\
      "start":{"id":"0","labels":["User"]},"end":{"id":"1","labels":["User"]}}
      """;

  private static final String ORIENTDB = """
      {"info":{"name":"small","default-cluster-id":3,"exporter-version":12,"engine-version":"3.1.13","engine-build":"test",\
      "storage-config-version":23,"schema-version":4,"schemaRecordId":"#0:1","indexMgrRecordId":"#0:2"},\
      "clusters":[{"name":"internal","id":0},{"name":"index","id":1},{"name":"manindex","id":2},{"name":"default","id":3}],\
      "schema":{"version":1,"blob-clusters":[],"classes":[{"name":"Account","default-cluster-id":3,"cluster-ids":[3],\
      "cluster-selection":"round-robin","properties":[{"name":"balance","type":"LONG","collate":"default"}]}]},\
      "records":[{"@type":"d","@rid":"#0:1","@version":1},{"@type":"d","@rid":"#0:2","@version":1,"indexes":[]},\
      {"@type":"d","@rid":"#3:0","@class":"Account","@version":1,"balance":9007199254740993,"code":42,\
      "@fieldTypes":"balance=l"}]}
      """;

  @TempDir
  Path dir;

  private long session;

  @BeforeEach
  void open() {
    session = openSession("db");
  }

  @AfterEach
  void shutdown() {
    NativeLibApi.shutdown();
  }

  private long openSession(final String name) {
    return NativeLibApi.openSession(NativeLibApi.openDatabase(dir.resolve(name).toString(), NativeLibApi.OPEN_CREATE));
  }

  private String source(final String name, final String content) throws IOException {
    return url(Files.writeString(dir.resolve(name), content));
  }

  private static String url(final Path file) {
    return "file://" + file.toAbsolutePath().toString().replace('\\', '/');
  }

  private static void run(final long session, final String text) {
    NativeLibApi.closeCursor(NativeLibApi.command(session, "sql", text, 0));
  }

  private static String stringOf(final long cursor, final String column) {
    final String v = new String(NativeLibApi.valueUtf8(NativeLibApi.mapGet(NativeLibApi.next(cursor), column)),
        StandardCharsets.UTF_8);
    NativeLibApi.closeCursor(cursor);
    return v;
  }

  /** Runs the statement and returns {@code column} of its row. */
  private static String commandString(final long session, final String text, final String column) {
    return stringOf(NativeLibApi.command(session, "sql", text, 0), column);
  }

  private static void assertImported(final long session, final String text) {
    assertThat(commandString(session, text, "result")).isEqualTo("OK");
  }

  private static long queryInt(final long session, final String text) {
    final long c = NativeLibApi.query(session, "sql", text, 0);
    final long n = NativeLibApi.valueInt(NativeLibApi.mapGet(NativeLibApi.next(c), "n"));
    NativeLibApi.closeCursor(c);
    return n;
  }

  private static long count(final long session, final String type) {
    return queryInt(session, "SELECT count(*) AS n FROM " + type);
  }

  private JSONObject failure(final String text) {
    final Throwable t = catchThrowable(() -> NativeLibApi.command(session, "sql", text, 0));
    assertThat(t).as(text).isNotNull();
    return new JSONObject(ErrorInfo.toJson(t));
  }

  @Test
  void importsCsv() throws IOException {
    final String url = source("people.csv", "id,name\n1,Ann\n2,Bob\n");
    assertImported(session, "IMPORT DATABASE '" + url + "' WITH documentType = 'Person', documentsFileType = 'csv'");
    assertThat(count(session, "Person")).isEqualTo(2);
    assertThat(stringOf(NativeLibApi.query(session, "sql", "SELECT name FROM Person WHERE id = 2", 0), "name")).isEqualTo("Bob");
  }

  @Test
  void importsJson() throws IOException {
    final String url = source("people.json", "{\"People\":[{\"id\":1,\"name\":\"Ann\"},{\"id\":2,\"name\":\"Bob\"}]}");
    assertImported(session, "IMPORT DATABASE '" + url + "'" + PEOPLE_MAPPING);
    assertThat(count(session, "Person")).isEqualTo(2);
  }

  @Test
  void importsOrientDb() throws IOException {
    assertImported(session, "IMPORT DATABASE '" + source("orientdb.json", ORIENTDB) + "'");
    assertThat(queryInt(session, "SELECT balance AS n FROM Account")).isEqualTo(9007199254740993L);
  }

  @Test
  void importsNeo4j() throws IOException {
    assertImported(session, "IMPORT DATABASE '" + source("neo4j.json", NEO4J) + "'");
    assertThat(count(session, "User")).isEqualTo(2);
    assertThat(queryInt(session, "SELECT out('KNOWS').size() AS n FROM User WHERE name = 'Adam'")).isEqualTo(1);
    assertThat(queryInt(session, "SELECT since AS n FROM KNOWS")).isEqualTo(1993);
  }

  @Test
  void importsItsOwnExport() throws IOException {
    run(session, "CREATE VERTEX TYPE Person");
    run(session, "CREATE EDGE TYPE Likes");
    run(session, "CREATE VERTEX Person SET name = 'Ann'");
    run(session, "CREATE VERTEX Person SET name = 'Bob'");
    run(session, "CREATE EDGE Likes FROM (SELECT FROM Person WHERE name = 'Ann') TO (SELECT FROM Person WHERE name = 'Bob') SET w = 7");
    // the engine always writes an export to exports/ under the current directory
    final Path exports = Path.of("exports");
    final boolean existed = Files.exists(exports);
    final Path archive = exports.resolve("libarcadedb-test-" + UUID.randomUUID() + ".jsonl.tgz");
    try {
      assertThat(commandString(session, "EXPORT DATABASE file://" + archive.getFileName(), "result")).isEqualTo("OK");
      assertThat(archive).isNotEmptyFile();
      final long copy = openSession("copy");
      assertImported(copy, "IMPORT DATABASE '" + url(archive) + "'");
      assertThat(count(copy, "Person")).isEqualTo(2);
      assertThat(queryInt(copy, "SELECT w AS n FROM Likes WHERE @in.name = 'Bob'")).isEqualTo(7);

      final JSONObject again = failure("EXPORT DATABASE file://" + archive.getFileName());
      assertThat(again.getString("category")).isEqualTo("INTERNAL");
      assertThat(again.getString("exception")).isEqualTo("ExportException");
      assertThat(again.getString("message")).contains("already exist");
    } finally {
      Files.deleteIfExists(archive);
      if (!existed)
        Files.deleteIfExists(exports);
    }
  }

  @Test
  void backupWritesAnArchiveOfTheDatabase() throws IOException {
    run(session, "CREATE DOCUMENT TYPE Doc");
    run(session, "INSERT INTO Doc SET id = 1");
    final Object before = GlobalConfiguration.SERVER_BACKUP_DIRECTORY.getValue();
    GlobalConfiguration.SERVER_BACKUP_DIRECTORY.setValue(dir.resolve("backups").toString());
    try {
      final Path archive = dir.resolve("backups").resolve("db").resolve("copy.zip");
      assertThat(commandString(session, "BACKUP DATABASE file://copy.zip", "result")).isEqualTo("OK");
      final Set<String> entries = new HashSet<>();
      try (final ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
        for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry())
          entries.add(e.getName());
      }
      assertThat(entries).contains("schema.json").anyMatch(e -> e.startsWith("Doc_"));
    } finally {
      GlobalConfiguration.SERVER_BACKUP_DIRECTORY.setValue(before);
    }
  }

  @Test
  void missingSourceIsAValidationError() {
    final JSONObject e = failure("IMPORT DATABASE '" + url(dir.resolve("absent.csv")) + "'");
    assertThat(e.getString("category")).isEqualTo("VALIDATION");
    assertThat(e.getString("message")).contains("absent.csv").contains("not found");
  }

  @Test
  void malformedSourceIsAValidationErrorThatSaysWhy() throws IOException {
    final JSONObject e = failure("IMPORT DATABASE '" + source("broken.json", "{\"People\":[{\"id\":1},{\"id\":") + "'" + PEOPLE_MAPPING);
    assertThat(e.getString("category")).isEqualTo("VALIDATION");
    assertThat(e.getString("exception")).isEqualTo("ImportException");
    assertThat(e.getString("message")).isNotEqualTo("Error on importing database").isNotEmpty();
  }

  @Test
  void invalidSettingIsReportedInTheRow() throws IOException {
    final String url = source("people.csv", "id,name\n1,Ann\n");
    final String text = "IMPORT DATABASE '" + url + "' WITH commitEvery = 'many'";
    assertThat(commandString(session, text, "result")).isEqualTo("FAIL");
    assertThat(commandString(session, text, "reason")).contains("commitEvery");
  }

  /** One implicit transaction around the import would hold all of it in memory. */
  @Test
  void importCommitsItsOwnBatches() throws IOException {
    failure("IMPORT DATABASE '" + source("broken.json", "{\"People\":[{\"id\":1},{\"id\":") + "'" + PEOPLE_MAPPING);
    assertThat(count(session, "Person")).isEqualTo(1);
    // the session has no open transaction left
    NativeLibApi.begin(session);
    NativeLibApi.rollback(session);
  }

  @Test
  void importJoinsAnExplicitTransaction() throws IOException {
    final String url = source("people.json", "{\"People\":[{\"id\":1},{\"id\":2}]}");
    run(session, "CREATE VERTEX TYPE Person");
    NativeLibApi.begin(session);
    assertImported(session, "IMPORT DATABASE '" + url + "'" + PEOPLE_MAPPING);
    assertThat(count(session, "Person")).isEqualTo(2);
    NativeLibApi.rollback(session);
    assertThat(count(session, "Person")).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "IMPORT DATABASE http://127.0.0.1:1/people.csv",
      "/* remote */ import database 'HTTPS://127.0.0.1:1/people.csv'",
      "IMPORT DATABASE WITH url = 'http://127.0.0.1:1/people.csv'",
      "IMPORT DATABASE WITH documents = 'http://127.0.0.1:1/people.csv'",
      "IMPORT DATABASE WITH vertices = 'https://127.0.0.1:1/people.csv', vertexType = 'Person'",
      "IMPORT DATABASE WITH edges = 'http://127.0.0.1:1/people.csv', edgeType = 'Likes'" })
  void remoteSourceIsRefused(final String text) {
    final JSONObject e = failure(text);
    assertThat(e.getString("category")).isEqualTo("ARGUMENT");
    assertThat(e.getString("message")).contains("local files only");
  }

  @Test
  void remoteSourceInAParameterIsRefused() {
    final long p = NativeLibApi.paramsNew();
    NativeLibApi.putString(p, "src", "http://127.0.0.1:1/people.csv");
    final String text = "IMPORT DATABASE WITH documents = :src";
    assertThat(catchThrowable(() -> NativeLibApi.command(session, "sql", text, p))).isInstanceOf(ArgumentException.class);
    assertThat(catchThrowable(() -> NativeLibApi.commandBatch(session, "sql", text, new long[] { p })))
        .isInstanceOf(ArgumentException.class);
    NativeLibApi.paramsFree(p);
  }

  @Test
  void loadCsvReadsALocalFile() throws IOException {
    final String url = source("load.csv", "name,age\nAnn,41\nBob,42\n");
    NativeLibApi.closeCursor(NativeLibApi.command(session, "opencypher",
        "LOAD CSV WITH HEADERS FROM '" + url + "' AS row CREATE (:Person {name: row.name, age: toInteger(row.age)})", 0));
    assertThat(count(session, "Person")).isEqualTo(2);
    assertThat(queryInt(session, "SELECT age AS n FROM Person WHERE name = 'Bob'")).isEqualTo(42);
  }
}
