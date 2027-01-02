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
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** Restore of the archives that BACKUP DATABASE writes. */
class RestoreTest {
  @TempDir
  Path dir;

  private Object backupDirectory;
  private long   db;
  private long   session;

  @BeforeEach
  void createSource() {
    backupDirectory = GlobalConfiguration.SERVER_BACKUP_DIRECTORY.getValue();
    GlobalConfiguration.SERVER_BACKUP_DIRECTORY.setValue(dir.resolve("backups").toString());
    db = NativeLibApi.openDatabase(dir.resolve("db").toString(), NativeLibApi.OPEN_CREATE);
    session = NativeLibApi.openSession(db);
    run("CREATE VERTEX TYPE Person");
    run("CREATE PROPERTY Person.name STRING");
    run("CREATE INDEX ON Person (name) UNIQUE");
    run("CREATE EDGE TYPE Likes");
    run("CREATE VERTEX Person SET name = 'Ann', age = 41");
    run("CREATE VERTEX Person SET name = 'Bob', age = 42");
    run("CREATE EDGE Likes FROM (SELECT FROM Person WHERE name = 'Ann') TO (SELECT FROM Person WHERE name = 'Bob') SET w = 7");
  }

  @AfterEach
  void shutdown() {
    NativeLibApi.shutdown();
    GlobalConfiguration.SERVER_BACKUP_DIRECTORY.setValue(backupDirectory);
  }

  private void run(final String text) {
    NativeLibApi.closeCursor(NativeLibApi.command(session, "sql", text, 0));
  }

  /** Backs up the source database; {@code with} is the WITH clause or "". */
  private Path backup(final String name, final String with) {
    run("BACKUP DATABASE file://" + name + " " + with);
    final Path archive = dir.resolve("backups").resolve("db").resolve(name);
    assertThat(archive).isNotEmptyFile();
    return archive;
  }

  private Path target() {
    return dir.resolve("restored");
  }

  private JSONObject failure(final Path archive, final String key) {
    return failure(archive.toString(), target().toString(), key);
  }

  private static JSONObject failure(final String archive, final String path, final String key) {
    final Throwable t = catchThrowable(() -> NativeLibApi.restoreDatabase(archive, path, key));
    assertThat(t).isNotNull();
    return new JSONObject(ErrorInfo.toJson(t));
  }

  private static String rows(final long session, final String text) {
    final StringBuilder out = new StringBuilder();
    final long c = NativeLibApi.query(session, "sql", text, 0);
    for (long row = NativeLibApi.next(c); row != 0; row = NativeLibApi.next(c)) {
      for (int i = 0; i < NativeLibApi.mapLen(row); i++) {
        final long v = NativeLibApi.mapValue(row, i);
        out.append(new String(NativeLibApi.mapKey(row, i), StandardCharsets.UTF_8)).append('=')
            .append(NativeLibApi.valueKind(v) == ValueKind.INT.code() ?
                String.valueOf(NativeLibApi.valueInt(v)) :
                new String(NativeLibApi.valueUtf8(v), StandardCharsets.UTF_8))
            .append(' ');
      }
      out.append('\n');
    }
    NativeLibApi.closeCursor(c);
    return out.toString();
  }

  /** Opens the restored database and compares its schema and records with the source. */
  private void assertRestored() {
    final long restored = NativeLibApi.openSession(NativeLibApi.openDatabase(target().toString(), 0));
    for (final String text : List.of("SELECT name, type FROM schema:types ORDER BY name",
        "SELECT name, typeName FROM schema:indexes ORDER BY name",
        "SELECT name, age FROM Person ORDER BY name",
        "SELECT w, @out.name AS a, @in.name AS b FROM Likes"))
      assertThat(rows(restored, text)).as(text).isNotEmpty().isEqualTo(rows(session, text));
    final Throwable duplicate = catchThrowable(
        () -> NativeLibApi.command(restored, "sql", "CREATE VERTEX Person SET name = 'Ann'", 0));
    assertThat(new JSONObject(ErrorInfo.toJson(duplicate)).getString("category")).isEqualTo("DUPLICATED_KEY");
  }

  /** A failed restore leaves no target and no staging directory. */
  private void assertNothingLeft() throws IOException {
    try (final Stream<Path> entries = Files.list(dir)) {
      assertThat(entries.map(p -> p.getFileName().toString())).noneMatch(n -> n.contains("restored"));
    }
  }

  @Test
  void restoresSchemaAndRecords() {
    NativeLibApi.restoreDatabase(backup("copy.zip", "").toString(), target().toString(), null);
    assertRestored();
  }

  @Test
  void restoresFromAPathWithParentSteps() {
    final Path archive = backup("copy.zip", "");
    NativeLibApi.restoreDatabase(archive.getParent().resolve("..").resolve("db").resolve("copy.zip").toString(), target().toString(),
        null);
    assertRestored();
  }

  @Test
  void restoresAnEncryptedArchiveWithItsKey() {
    NativeLibApi.restoreDatabase(backup("secret.zip", "WITH encryptionKey = 'p4ss'").toString(), target().toString(), "p4ss");
    assertRestored();
  }

  @Test
  void encryptedArchiveNeedsItsKey() throws IOException {
    final Path archive = backup("secret.zip", "WITH encryptionKey = 'p4ss'");
    for (final String key : Arrays.asList(null, "wrong")) {
      assertThat(failure(archive, key).getString("category")).as("key " + key).isEqualTo("VALIDATION");
      assertNothingLeft();
    }
  }

  @Test
  void keyForAPlainArchiveIsAValidationError() throws IOException {
    assertThat(failure(backup("copy.zip", ""), "p4ss").getString("category")).isEqualTo("VALIDATION");
    assertNothingLeft();
  }

  @Test
  void missingArchiveIsAValidationError() throws IOException {
    final JSONObject e = failure(dir.resolve("absent.zip"), null);
    assertThat(e.getString("category")).isEqualTo("VALIDATION");
    assertThat(e.getString("message")).contains("absent.zip");
    assertNothingLeft();
  }

  @Test
  void truncatedArchiveIsAValidationErrorThatSaysWhy() throws IOException {
    final Path archive = backup("copy.zip", "");
    final byte[] content = Files.readAllBytes(archive);
    Files.write(archive, Arrays.copyOf(content, content.length / 2));
    final JSONObject e = failure(archive, null);
    assertThat(e.getString("category")).isEqualTo("VALIDATION");
    assertThat(e.getString("exception")).isEqualTo("RestoreException");
    assertThat(e.getString("message")).contains("incomplete");
    assertNothingLeft();
  }

  @Test
  void archiveCutInItsEncryptionHeaderIsAValidationError() throws IOException {
    final Path archive = backup("secret.zip", "WITH encryptionKey = 'p4ss'");
    Files.write(archive, Arrays.copyOf(Files.readAllBytes(archive), 31));
    assertThat(failure(archive, "p4ss").getString("category")).isEqualTo("VALIDATION");
    assertNothingLeft();
  }

  /** The archive ends correctly, so the restore fails only after it starts to extract. */
  @Test
  void damagedEntryIsAValidationErrorAndLeavesNothing() throws IOException {
    final Path archive = backup("copy.zip", "");
    final byte[] content = Files.readAllBytes(archive);
    for (int i = content.length / 3; i < content.length / 3 + 32; i++)
      content[i] ^= 0x5A;
    Files.write(archive, content);
    final JSONObject e = failure(archive, null);
    assertThat(e.getString("category")).as(e.toString()).isEqualTo("VALIDATION");
    assertNothingLeft();
  }

  /** The archive is good, but the engine cannot create a directory below a regular file. */
  @Test
  void failureToWriteFilesIsAnInternalError() throws IOException {
    final Path archive = backup("copy.zip", "");
    final Path file = Files.writeString(dir.resolve("file"), "content");
    final JSONObject e = failure(archive.toString(), file.resolve("restored").toString(), null);
    assertThat(e.getString("category")).as(e.toString()).isEqualTo("INTERNAL");
    assertThat(e.getString("exception")).isEqualTo("RestoreException");
    assertThat(file).hasContent("content");
    assertNothingLeft();
  }

  @Test
  void existingDatabaseIsNotReplaced() {
    final Path archive = backup("copy.zip", "");
    run("CREATE VERTEX Person SET name = 'Cid', age = 43");
    NativeLibApi.closeDatabase(db);
    final String path = dir.resolve("db").toString();
    final JSONObject e = failure(archive.toString(), path, null);
    assertThat(e.getString("category")).isEqualTo("ARGUMENT");
    assertThat(e.getString("message")).contains("already exists");
    final long again = NativeLibApi.openSession(NativeLibApi.openDatabase(path, 0));
    assertThat(rows(again, "SELECT age FROM Person WHERE name = 'Cid'")).contains("43");
  }

  @Test
  void existingEmptyDirectoryIsAnArgumentError() throws IOException {
    final Path archive = backup("copy.zip", "");
    Files.createDirectory(target());
    assertThat(failure(archive, null).getString("category")).isEqualTo("ARGUMENT");
    assertThat(target()).isEmptyDirectory();
  }

  @ParameterizedTest
  @ValueSource(strings = { "http://127.0.0.1:1/copy.zip", "HTTPS://127.0.0.1:1/copy.zip", "classpath://copy.zip", "file:///copy.zip" })
  void urlIsAnArgumentError(final String archive) {
    final JSONObject e = failure(archive, target().toString(), null);
    assertThat(e.getString("category")).isEqualTo("ARGUMENT");
    assertThat(e.getString("message")).contains("local file");
  }

  @Test
  void archiveNameWithTwoDotsIsAnArgumentError() throws IOException {
    final Path archive = Files.move(backup("copy.zip", ""), dir.resolve("a..zip"));
    final JSONObject e = failure(archive, null);
    assertThat(e.getString("category")).isEqualTo("ARGUMENT");
    assertThat(e.getString("message")).contains("a..zip");
  }

  @Test
  void nullPathsAndAnEmptyKeyAreArgumentErrors() {
    final String archive = backup("copy.zip", "").toString();
    assertThat(failure(null, target().toString(), null).getString("category")).isEqualTo("ARGUMENT");
    assertThat(failure(archive, null, null).getString("category")).isEqualTo("ARGUMENT");
    assertThat(failure(archive, target().toString(), "").getString("category")).isEqualTo("ARGUMENT");
  }
}
