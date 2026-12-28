// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib;

import com.arcadedb.database.Database;
import com.arcadedb.database.DatabaseFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdoptDatabaseTest {
  private DatabaseFactory factory;
  private Database        owned;

  @BeforeEach
  void setUp(@TempDir final Path dir) {
    factory = new DatabaseFactory(TempDirs.newDbPath(dir));
    owned = factory.create();
    owned.getSchema().createDocumentType("T");
  }

  @AfterEach
  void tearDown() {
    NativeLibApi.shutdown();
    if (owned.isOpen())
      owned.close();
    factory.close();
  }

  private static long count(final long session) {
    final long c = NativeLibApi.query(session, "sql", "SELECT count(*) AS c FROM T", 0);
    final long row = NativeLibApi.next(c);
    final long n = NativeLibApi.valueInt(NativeLibApi.mapGet(row, "c"));
    NativeLibApi.closeCursor(c);
    return n;
  }

  @Test
  void queryThroughAdoptedHandleAndCloseLeavesDatabaseOpen() {
    owned.transaction(() -> owned.newDocument("T").set("name", "x").save());
    final long db = NativeLibApi.adoptDatabase(owned);
    final long s = NativeLibApi.openSession(db);
    assertThat(count(s)).isEqualTo(1);
    final long open = NativeLibApi.query(s, "sql", "SELECT FROM T", 0);
    NativeLibApi.closeDatabase(db);
    assertThat(owned.isOpen()).isTrue();
    assertThat(owned.countType("T", true)).isEqualTo(1);
    assertThatThrownBy(() -> NativeLibApi.next(open)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.openSession(db)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.begin(s)).isInstanceOf(ArgumentException.class);
  }

  @Test
  void ownerAndAdoptedSessionSeeEachOthersCommitsAcrossThreads() throws Exception {
    final long db = NativeLibApi.adoptDatabase(owned);
    final var worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory());
    try {
      final long session = worker.submit(() -> NativeLibApi.openSession(db)).get(30, TimeUnit.SECONDS);
      assertThat(worker.submit(() -> count(session)).get(30, TimeUnit.SECONDS)).isZero();
      owned.transaction(() -> owned.newDocument("T").set("name", "owner").save());
      worker.submit(() -> {
        assertThat(count(session)).isEqualTo(1);
        NativeLibApi.begin(session);
        NativeLibApi.closeCursor(NativeLibApi.command(session, "sql", "INSERT INTO T SET name = 'session'", 0));
        NativeLibApi.commit(session);
      }).get(30, TimeUnit.SECONDS);
      try (final var rows = owned.query("sql", "SELECT name FROM T ORDER BY name")) {
        assertThat(rows.next().<String>getProperty("name")).isEqualTo("owner");
        assertThat(rows.next().<String>getProperty("name")).isEqualTo("session");
        assertThat(rows.hasNext()).isFalse();
      }
      worker.submit(() -> NativeLibApi.closeSession(session)).get(30, TimeUnit.SECONDS);
    } finally {
      worker.shutdownNow();
    }
    NativeLibApi.closeDatabase(db);
    owned.transaction(() -> owned.newDocument("T").set("name", "after close").save());
    assertThat(owned.countType("T", true)).isEqualTo(3);
  }

  @Test
  void closeRollsBackTheOpenTransactionOfThisThread() {
    final long db = NativeLibApi.adoptDatabase(owned);
    final long s = NativeLibApi.openSession(db);
    NativeLibApi.begin(s);
    owned.newDocument("T").set("name", "x").save();
    NativeLibApi.closeDatabase(db);
    assertThat(owned.isTransactionActive()).isFalse();
    assertThat(owned.countType("T", true)).isZero();
    owned.transaction(() -> owned.newDocument("T").set("name", "y").save());
    assertThat(owned.countType("T", true)).isEqualTo(1);
  }

  @Test
  void ownerClosesFirst() {
    final long db = NativeLibApi.adoptDatabase(owned);
    final long s = NativeLibApi.openSession(db);
    final long c = NativeLibApi.query(s, "sql", "SELECT FROM T", 0);
    owned.close();
    assertThatThrownBy(() -> NativeLibApi.query(s, "sql", "SELECT FROM T", 0)).isInstanceOf(ArgumentException.class)
        .hasMessage("session is closed");
    assertThatThrownBy(() -> NativeLibApi.next(c)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.openSession(db)).isInstanceOf(ArgumentException.class)
        .hasMessage("database is closed");
    NativeLibApi.closeCursor(c);
    NativeLibApi.closeDatabase(db);
    assertThatThrownBy(() -> NativeLibApi.closeSession(s)).isInstanceOf(ArgumentException.class)
        .hasMessage("invalid Session handle");
  }

  @Test
  void adoptingTheSameDatabaseTwiceIsRejectedUntilTheHandleIsClosed() {
    final long db = NativeLibApi.adoptDatabase(owned);
    assertThatThrownBy(() -> NativeLibApi.adoptDatabase(owned)).isInstanceOf(ArgumentException.class)
        .hasMessage("database is already registered");
    NativeLibApi.closeDatabase(db);
    final long again = NativeLibApi.adoptDatabase(owned);
    assertThat(again).isNotEqualTo(db);
    NativeLibApi.closeDatabase(again);
  }

  @Test
  void nullAndClosedDatabasesAreRejected() {
    assertThatThrownBy(() -> NativeLibApi.adoptDatabase(null)).isInstanceOf(ArgumentException.class)
        .hasMessage("database is null");
    owned.close();
    assertThatThrownBy(() -> NativeLibApi.adoptDatabase(owned)).isInstanceOf(ArgumentException.class)
        .hasMessage("database is closed");
  }

  @Test
  void shutdownLeavesAdoptedDatabasesOpen() {
    NativeLibApi.adoptDatabase(owned);
    NativeLibApi.shutdown();
    assertThat(owned.isOpen()).isTrue();
  }
}
