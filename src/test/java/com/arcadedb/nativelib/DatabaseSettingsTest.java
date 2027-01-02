// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib;

import com.arcadedb.GlobalConfiguration;
import com.arcadedb.database.Database;
import com.arcadedb.database.DatabaseFactory;
import com.arcadedb.database.DatabaseInternal;
import com.arcadedb.engine.WALFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DatabaseSettingsTest {
  private static final String WAL_FLUSH = "arcadedb.txWalFlush";
  private static final String BUCKETS   = "arcadedb.typeDefaultBuckets";

  @TempDir
  Path dir;
  private String path;

  @BeforeEach
  void setUp() {
    path = TempDirs.newDbPath(dir);
  }

  @AfterEach
  void tearDown() {
    NativeLibApi.shutdown();
  }

  private static long open(final String path, final int flags, final Map<String, Object> settings) {
    final long p = NativeLibApi.paramsNew();
    settings.forEach((key, value) -> Params.of(p).put(key, value));
    try {
      return NativeLibApi.openDatabase(path, flags, p);
    } finally {
      NativeLibApi.paramsFree(p);
    }
  }

  private static long create(final String path, final Map<String, Object> settings) {
    return open(path, NativeLibApi.OPEN_CREATE, settings);
  }

  private static Database engine(final long db) {
    return Handles.get(db, NativeDatabase.class).database();
  }

  /** The flush mode the next commit of this thread uses. */
  private static WALFile.FlushType walFlush(final long db) {
    return ((DatabaseInternal) engine(db)).getTransaction().getWALFlush();
  }

  private static int bucketsOfNewType(final long db, final String type) {
    final long s = NativeLibApi.openSession(db);
    NativeLibApi.closeCursor(NativeLibApi.command(s, "sql", "CREATE DOCUMENT TYPE " + type, 0));
    NativeLibApi.closeSession(s);
    return engine(db).getSchema().getType(type).getBuckets(false).size();
  }

  private void assertRejected(final int flags, final Map<String, Object> settings, final String message) {
    assertThatThrownBy(() -> open(path, flags, settings)).isInstanceOf(ArgumentException.class).hasMessageContaining(message);
    assertThat(DatabaseFactory.getActiveDatabaseInstance(path)).isNull();
  }

  @Test
  void settingsTakeEffectOnANewDatabaseAndAreSaved() {
    final long db = create(path, Map.of(WAL_FLUSH, 2L, BUCKETS, 3L));
    assertThat(walFlush(db)).isEqualTo(WALFile.FlushType.YES_FULL);
    assertThat(bucketsOfNewType(db, "T")).isEqualTo(3);
    NativeLibApi.closeDatabase(db);

    final long again = NativeLibApi.openDatabase(path, 0);
    assertThat(walFlush(again)).isEqualTo(WALFile.FlushType.YES_FULL);
    assertThat(bucketsOfNewType(again, "U")).isEqualTo(3);
  }

  @Test
  void settingsReplaceTheSavedOnesOfAnExistingDatabaseAndKeepTheOthers() {
    NativeLibApi.closeDatabase(create(path, Map.of(WAL_FLUSH, 1L, BUCKETS, 3L)));
    final long db = open(path, 0, Map.of(WAL_FLUSH, 2L));
    assertThat(walFlush(db)).isEqualTo(WALFile.FlushType.YES_FULL);
    assertThat(bucketsOfNewType(db, "T")).isEqualTo(3);
    NativeLibApi.closeDatabase(db);

    final long again = NativeLibApi.openDatabase(path, 0);
    assertThat(walFlush(again)).isEqualTo(WALFile.FlushType.YES_FULL);
    assertThat(bucketsOfNewType(again, "U")).isEqualTo(3);
  }

  @Test
  void twoOpenDatabasesHaveDifferentValuesAndTheProcessKeepsItsOwn() {
    final Object processValue = GlobalConfiguration.TYPE_DEFAULT_BUCKETS.getValue();
    final long a = create(path, Map.of(WAL_FLUSH, 2L, BUCKETS, 3L));
    final long b = create(dir.resolve("other").toString(), Map.of(WAL_FLUSH, 1L, BUCKETS, 5L));
    final long plain = NativeLibApi.openDatabase(dir.resolve("plain").toString(), NativeLibApi.OPEN_CREATE);
    assertThat(walFlush(a)).isEqualTo(WALFile.FlushType.YES_FULL);
    assertThat(walFlush(b)).isEqualTo(WALFile.FlushType.YES_NOMETADATA);
    assertThat(walFlush(plain)).isEqualTo(WALFile.FlushType.NO);
    assertThat(bucketsOfNewType(a, "T")).isEqualTo(3);
    assertThat(bucketsOfNewType(b, "T")).isEqualTo(5);
    assertThat(bucketsOfNewType(plain, "T")).isEqualTo(processValue);
    assertThat(GlobalConfiguration.TYPE_DEFAULT_BUCKETS.<Object>getValue()).isEqualTo(processValue);
  }

  @Test
  void readOnlyOpenAppliesTheSettingsAndWritesNothing() throws Exception {
    NativeLibApi.closeDatabase(create(path, Map.of("arcadedb.queryMaxRangeSize", 10L)));
    final Path file = Path.of(path, "configuration.json");
    final byte[] before = Files.readAllBytes(file);
    final long db = open(path, NativeLibApi.OPEN_READ_ONLY, Map.of("arcadedb.queryMaxRangeSize", 20L));
    assertThat(engine(db).getConfiguration().getValueAsLong(GlobalConfiguration.QUERY_MAX_RANGE_SIZE)).isEqualTo(20);
    NativeLibApi.closeDatabase(db);
    assertThat(Files.readAllBytes(file)).isEqualTo(before);
  }

  @Test
  void valuesMayBeTextAndKeysAreCaseInsensitive() {
    final long db = create(path, Map.of("ARCADEDB.TXWALFLUSH", "2", "arcadedb.txWAL", "false"));
    assertThat(walFlush(db)).isEqualTo(WALFile.FlushType.YES_FULL);
    assertThat(engine(db).getConfiguration().getValueAsBoolean(GlobalConfiguration.TX_WAL)).isFalse();
  }

  @Test
  void dateSettingsTakeEffectAndAreSaved() {
    final Map<String, Object> settings = Map.of("arcadedb.dateFormat", "dd/MM/yyyy", "arcadedb.dateTimeFormat", "dd/MM/yyyy HH:mm",
        "arcadedb.dateImplementation", "java.util.Date");
    for (final String name : List.of("new", "existing")) {
      final String p = dir.resolve(name).toString();
      if (name.equals("existing"))
        NativeLibApi.closeDatabase(NativeLibApi.openDatabase(p, NativeLibApi.OPEN_CREATE));
      long db = create(p, settings);
      for (int i = 0; i < 2; i++) {
        assertThat(engine(db).getSchema().getDateFormat()).isEqualTo("dd/MM/yyyy");
        assertThat(engine(db).getSchema().getDateTimeFormat()).isEqualTo("dd/MM/yyyy HH:mm");
        assertThat(((DatabaseInternal) engine(db)).getSerializer().getDateImplementation()).isEqualTo(Date.class);
        NativeLibApi.closeDatabase(db);
        db = NativeLibApi.openDatabase(p, 0);
      }
      NativeLibApi.closeDatabase(db);
    }
  }

  @Test
  void dateFormatIsRejectedOnAReadOnlyOpen() {
    NativeLibApi.closeDatabase(NativeLibApi.openDatabase(path, NativeLibApi.OPEN_CREATE));
    assertRejected(NativeLibApi.OPEN_READ_ONLY, Map.of("arcadedb.dateFormat", "dd/MM/yyyy"), "arcadedb.dateFormat");
  }

  @Test
  void invalidSettingsAreRejectedAndNothingIsCreated() {
    final Map<Map<String, Object>, String> invalid = Map.of(
        Map.of("arcadedb.noSuchSetting", 1L), "arcadedb.noSuchSetting",
        Map.of(WAL_FLUSH, 3L), WAL_FLUSH,
        Map.of(WAL_FLUSH, "fast"), WAL_FLUSH,
        Map.of(WAL_FLUSH, 1.5), WAL_FLUSH,
        Map.of("arcadedb.txWAL", 1L), "arcadedb.txWAL",
        Map.of("arcadedb.dateFormat", "not a pattern"), "arcadedb.dateFormat",
        Map.of("arcadedb.dateImplementation", "no.such.Class"), "arcadedb.dateImplementation",
        Map.of("arcadedb.externalPropertyBucketPath", "/elsewhere"), "arcadedb.externalPropertyBucketPath",
        Map.of("arcadedb.server.name", "x"), "SERVER",
        Map.of("arcadedb.profile", "low-ram"), "JVM");
    invalid.forEach((settings, message) -> assertRejected(NativeLibApi.OPEN_CREATE, settings, message));
    assertThat(Path.of(path)).doesNotExist();
  }

  @Test
  void nullAndNestedValuesAreRejected() {
    final long p = NativeLibApi.paramsNew();
    NativeLibApi.putNull(p, WAL_FLUSH);
    assertThatThrownBy(() -> NativeLibApi.openDatabase(path, NativeLibApi.OPEN_CREATE, p)).isInstanceOf(ArgumentException.class)
        .hasMessageContaining(WAL_FLUSH);
    final long q = NativeLibApi.paramsNew();
    NativeLibApi.putList(q, "arcadedb.gremlin.engine");
    assertThatThrownBy(() -> NativeLibApi.openDatabase(path, NativeLibApi.OPEN_CREATE, q)).isInstanceOf(ArgumentException.class)
        .hasMessageContaining("arcadedb.gremlin.engine");
    assertThat(Path.of(path)).doesNotExist();
  }

  @Test
  void aRejectedSettingChangesNothingInAnExistingDatabase() {
    NativeLibApi.closeDatabase(create(path, Map.of(WAL_FLUSH, 1L)));
    final Map<String, Object> settings = new LinkedHashMap<>();
    settings.put(WAL_FLUSH, 2L);
    settings.put(BUCKETS, 0L);
    assertRejected(0, settings, BUCKETS);
    assertThat(walFlush(NativeLibApi.openDatabase(path, 0))).isEqualTo(WALFile.FlushType.YES_NOMETADATA);
  }

  @Test
  void aSettingTheDatabaseCannotTakeClosesItAgain() {
    final long db = NativeLibApi.openDatabase(path, NativeLibApi.OPEN_CREATE);
    final long s = NativeLibApi.openSession(db);
    NativeLibApi.closeCursor(NativeLibApi.command(s, "sql", "CREATE DOCUMENT TYPE T", 0));
    NativeLibApi.closeCursor(
        NativeLibApi.command(s, "sql", "CREATE PROPERTY T.d DATE (regexp '[0-9]{4}-[0-9]{2}-[0-9]{2}')", 0));
    NativeLibApi.closeDatabase(db);
    assertRejected(0, Map.of(WAL_FLUSH, 2L, "arcadedb.dateImplementation", "java.util.Date"), "T.d");
    assertThat(walFlush(NativeLibApi.openDatabase(path, 0))).isEqualTo(WALFile.FlushType.NO);
  }

  @Test
  void aRefusedDateTimeFormatDoesNotSaveTheDateFormatGivenWithIt() {
    final long db = create(path, Map.of("arcadedb.dateTimeFormat", "dd/MM/yyyy HH:mm"));
    final String dateFormat = engine(db).getSchema().getDateFormat();
    final long s = NativeLibApi.openSession(db);
    NativeLibApi.closeCursor(NativeLibApi.command(s, "sql", "CREATE DOCUMENT TYPE T", 0));
    NativeLibApi.closeCursor(NativeLibApi.command(s, "sql", "CREATE PROPERTY T.d DATETIME (min '31/01/2020 10:00')", 0));
    NativeLibApi.closeDatabase(db);
    // the date format alone is accepted: only the datetime format makes the minimum unreadable
    assertRejected(0, Map.of("arcadedb.dateFormat", "yyyy.MM.dd", "arcadedb.dateTimeFormat", "yyyy.MM.dd HH:mm", WAL_FLUSH, 2L),
        "T.d");

    final long again = NativeLibApi.openDatabase(path, 0);
    assertThat(engine(again).getSchema().getDateFormat()).isEqualTo(dateFormat);
    assertThat(engine(again).getSchema().getDateTimeFormat()).isEqualTo("dd/MM/yyyy HH:mm");
    assertThat(walFlush(again)).isEqualTo(WALFile.FlushType.NO);
    NativeLibApi.closeDatabase(again);

    final long accepted = open(path, 0, Map.of("arcadedb.dateFormat", "yyyy.MM.dd"));
    assertThat(engine(accepted).getSchema().getDateFormat()).isEqualTo("yyyy.MM.dd");
  }

  @Test
  void settingsHandleZeroMeansNoneAndAFreedHandleFails() {
    NativeLibApi.closeDatabase(NativeLibApi.openDatabase(path, NativeLibApi.OPEN_CREATE, 0));
    final long p = NativeLibApi.paramsNew();
    NativeLibApi.paramsFree(p);
    assertThatThrownBy(() -> NativeLibApi.openDatabase(path, 0, p)).isInstanceOf(ArgumentException.class);
  }

  private static long updateThenRead(final long s) {
    NativeLibApi.begin(s);
    NativeLibApi.closeCursor(NativeLibApi.command(s, "sql", "UPDATE T SET n = n + 1", 0));
    final long n = read(s);
    NativeLibApi.commit(s);
    return n;
  }

  private static long read(final long s) {
    final long c = NativeLibApi.query(s, "sql", "SELECT n FROM T", 0);
    final long n = NativeLibApi.valueInt(NativeLibApi.mapGet(NativeLibApi.next(c), "n"));
    NativeLibApi.closeCursor(c);
    return n;
  }

  @Test
  void readYourWritesCanBeTurnedOffAndOn() {
    final long db = NativeLibApi.openDatabase(path, NativeLibApi.OPEN_CREATE);
    final long s = NativeLibApi.openSession(db);
    NativeLibApi.closeCursor(NativeLibApi.command(s, "sql", "CREATE DOCUMENT TYPE T", 0));
    NativeLibApi.closeCursor(NativeLibApi.command(s, "sql", "INSERT INTO T SET n = 0", 0));
    assertThat(engine(db).isReadYourWrites()).isTrue();
    NativeLibApi.setReadYourWrites(db, false);
    assertThat(engine(db).isReadYourWrites()).isFalse();
    updateThenRead(s);
    assertThat(read(s)).as("the update is committed").isEqualTo(1);
    NativeLibApi.setReadYourWrites(db, true);
    assertThat(engine(db).isReadYourWrites()).isTrue();
    assertThat(updateThenRead(s)).isEqualTo(2);

    NativeLibApi.closeDatabase(db);
    assertThatThrownBy(() -> NativeLibApi.setReadYourWrites(db, false)).isInstanceOf(ArgumentException.class);
  }

  private static void run(final long s, final String sql) {
    NativeLibApi.closeCursor(NativeLibApi.command(s, "sql", sql, 0));
  }

  @Test
  void readYourWritesCanChangeDuringATransaction() {
    final long db = NativeLibApi.openDatabase(path, NativeLibApi.OPEN_CREATE);
    final long s = NativeLibApi.openSession(db);
    run(s, "CREATE DOCUMENT TYPE T");
    for (final boolean first : new boolean[] { true, false }) {
      run(s, "INSERT INTO T SET n = 0");
      NativeLibApi.setReadYourWrites(db, first);
      NativeLibApi.begin(s);
      run(s, "UPDATE T SET n = 10");
      NativeLibApi.setReadYourWrites(db, !first);
      run(s, "UPDATE T SET n = 20");
      NativeLibApi.commit(s);
      assertThat(read(s)).as("the last write is committed, first %s", first).isEqualTo(20);

      NativeLibApi.setReadYourWrites(db, first);
      NativeLibApi.begin(s);
      run(s, "UPDATE T SET n = 30");
      NativeLibApi.setReadYourWrites(db, !first);
      run(s, "DELETE FROM T");
      NativeLibApi.commit(s);
      assertThat(engine(db).countType("T", false)).as("the delete is committed, first %s", first).isZero();
    }
  }

  @Test
  void readYourWritesFailsWhenTheOwnerClosedAnAdoptedDatabase() {
    try (final DatabaseFactory factory = new DatabaseFactory(path)) {
      final Database owned = factory.create();
      final long db = NativeLibApi.adoptDatabase(owned);
      owned.close();
      assertThatThrownBy(() -> NativeLibApi.setReadYourWrites(db, false)).isInstanceOf(ArgumentException.class)
          .hasMessage("database is closed");
    }
  }
}
