package com.arcadedb.nativelib;

import com.arcadedb.exception.ArcadeDBException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SessionTest {
  @AfterEach
  void tearDown() {
    NativeLibApi.shutdown();
  }

  private static Session session(final long handle) {
    return Handles.get(handle, Session.class);
  }

  @Test
  void openWithoutCreateOnMissingPathFails(@TempDir final Path dir) {
    final String path = TempDirs.newDbPath(dir);
    assertThatThrownBy(() -> NativeLibApi.openDatabase(path, 0)).isInstanceOf(ArgumentException.class)
        .hasMessageContaining("database not found");
    assertThatThrownBy(() -> NativeLibApi.openDatabase(path, NativeLibApi.OPEN_CREATE | NativeLibApi.OPEN_READ_ONLY)).isInstanceOf(
        ArgumentException.class);
  }

  @Test
  void readOnlyRejectsWrites(@TempDir final Path dir) {
    final String path = TempDirs.newDbPath(dir);
    final long created = NativeLibApi.openDatabase(path, NativeLibApi.OPEN_CREATE);
    NativeLibApi.closeDatabase(created);
    final long db = NativeLibApi.openDatabase(path, NativeLibApi.OPEN_READ_ONLY);
    final Session s = session(NativeLibApi.openSession(db));
    assertThatThrownBy(() -> s.database().command("sql", "CREATE DOCUMENT TYPE T")).isInstanceOf(ArcadeDBException.class);
  }

  @Test
  void beginCommitAndRollback(@TempDir final Path dir) {
    final long db = NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
    final long sh = NativeLibApi.openSession(db);
    final Session s = session(sh);
    assertThatThrownBy(() -> NativeLibApi.commit(sh)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.rollback(sh)).isInstanceOf(ArgumentException.class);
    NativeLibApi.begin(sh);
    assertThat(s.inTransaction()).isTrue();
    assertThatThrownBy(() -> NativeLibApi.begin(sh)).isInstanceOf(ArgumentException.class);
    NativeLibApi.commit(sh);
    assertThat(s.inTransaction()).isFalse();
    final long epoch = s.epoch();
    NativeLibApi.begin(sh);
    NativeLibApi.rollback(sh);
    assertThat(s.inTransaction()).isFalse();
    assertThat(s.epoch()).isEqualTo(epoch + 2);
    assertThatThrownBy(() -> NativeLibApi.commit(sh)).isInstanceOf(ArgumentException.class);
  }

  @Test
  void sessionFromAnotherThreadIsRejected(@TempDir final Path dir) throws InterruptedException {
    final long db = NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
    final long sh = NativeLibApi.openSession(db);
    final AtomicReference<Throwable> error = new AtomicReference<>();
    final Thread t = new Thread(() -> {
      try {
        NativeLibApi.begin(sh);
      } catch (final Throwable e) {
        error.set(e);
      }
    });
    t.start();
    t.join();
    assertThat(error.get()).isInstanceOf(ArgumentException.class)
        .hasMessage("session used from a thread other than the one that opened it");
  }

  @Test
  void secondSessionOnSameThreadCannotJoinTransaction(@TempDir final Path dir) {
    final long db = NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
    final long a = NativeLibApi.openSession(db);
    final long b = NativeLibApi.openSession(db);
    NativeLibApi.begin(a);
    assertThatThrownBy(() -> NativeLibApi.begin(b)).isInstanceOf(ArgumentException.class)
        .hasMessageContaining("another session of this database holds a transaction");
    assertThatThrownBy(() -> session(b).checkNoForeignTransaction()).isInstanceOf(ArgumentException.class);
    NativeLibApi.commit(a);
    NativeLibApi.begin(b);
    assertThat(session(b).inTransaction()).isTrue();
  }

  private static long counter(final long session) {
    final long cursor = NativeLibApi.query(session, "sql", "SELECT n FROM Counter", 0);
    final long n = NativeLibApi.valueInt(NativeLibApi.mapGet(NativeLibApi.next(cursor), "n"));
    NativeLibApi.closeCursor(cursor);
    return n;
  }

  @Test
  void conflictBetweenTwoSessionsIsRetryableAndTheRetrySucceeds(@TempDir final Path dir) throws InterruptedException {
    final long db = NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
    final long sh = NativeLibApi.openSession(db);
    NativeLibApi.command(sh, "sql", "CREATE DOCUMENT TYPE Counter", 0);
    NativeLibApi.command(sh, "sql", "INSERT INTO Counter SET n = 0", 0);

    // updated before the other session commits: an UPDATE that runs later reads the committed value and does not conflict
    NativeLibApi.begin(sh);
    assertThat(counter(sh)).isZero();
    NativeLibApi.command(sh, "sql", "UPDATE Counter SET n = n + 10", 0);

    final AtomicReference<Throwable> error = new AtomicReference<>();
    final Thread other = new Thread(() -> {
      try {
        final long oh = NativeLibApi.openSession(db);
        NativeLibApi.begin(oh);
        assertThat(counter(oh)).isZero();
        NativeLibApi.command(oh, "sql", "UPDATE Counter SET n = n + 1", 0);
        NativeLibApi.commit(oh);
        NativeLibApi.closeSession(oh);
      } catch (final Throwable e) {
        error.set(e);
      }
    });
    other.start();
    other.join();
    assertThat(error.get()).isNull();

    assertThatThrownBy(() -> NativeLibApi.commit(sh)).satisfies(
        e -> assertThat(ErrorInfo.toJson(e)).contains("\"category\":\"RETRY\"", "\"retryable\":true"));
    assertThat(counter(sh)).isEqualTo(1);

    NativeLibApi.begin(sh);
    NativeLibApi.command(sh, "sql", "UPDATE Counter SET n = n + 10", 0);
    NativeLibApi.commit(sh);
    assertThat(counter(sh)).isEqualTo(11);
  }

  @Test
  void closeDatabaseInvalidatesSessions(@TempDir final Path dir) {
    final long db = NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
    final long sh = NativeLibApi.openSession(db);
    NativeLibApi.begin(sh);
    NativeLibApi.closeDatabase(db);
    assertThatThrownBy(() -> NativeLibApi.begin(sh)).isInstanceOf(ArgumentException.class)
        .hasMessage("invalid Session handle");
    assertThatThrownBy(() -> NativeLibApi.closeSession(sh)).isInstanceOf(ArgumentException.class)
        .hasMessage("invalid Session handle");
    assertThatThrownBy(() -> NativeLibApi.closeDatabase(db)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.openSession(db)).isInstanceOf(ArgumentException.class);
  }

  @Test
  void closeSessionRollsBack(@TempDir final Path dir) {
    final long db = NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
    final long sh = NativeLibApi.openSession(db);
    final Session s = session(sh);
    s.database().getSchema().createDocumentType("T");
    NativeLibApi.begin(sh);
    s.database().newDocument("T").set("name", "x").save();
    NativeLibApi.closeSession(sh);
    assertThatThrownBy(() -> NativeLibApi.closeSession(sh)).isInstanceOf(ArgumentException.class);

    final long oh = NativeLibApi.openSession(db);
    final Session other = session(oh);
    assertThat(other.database().countType("T", true)).isZero();
    // the closed session no longer blocks transactions of other sessions on this thread
    NativeLibApi.begin(oh);
  }

  @Test
  void closeSessionRollsBackEvenWhenACursorFailsToClose(@TempDir final Path dir) {
    final long db = NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
    final long sh = NativeLibApi.openSession(db);
    final Session s = session(sh);
    s.database().getSchema().createDocumentType("T");
    NativeLibApi.begin(sh);
    s.database().newDocument("T").set("name", "x").save();
    final long c = NativeLibApi.query(sh, "sql", "SELECT FROM T", 0);
    final long row = NativeLibApi.next(c);
    NativeLibApi.attachNative(row, () -> {
      throw new IllegalStateException("release hook failed");
    });
    assertThatThrownBy(() -> NativeLibApi.closeSession(sh)).isInstanceOf(IllegalStateException.class)
        .hasMessage("release hook failed");
    assertThat(s.database().isTransactionActive()).isFalse();

    final long oh = NativeLibApi.openSession(db);
    NativeLibApi.begin(oh);
    assertThat(session(oh).database().countType("T", true)).isZero();
    NativeLibApi.rollback(oh);
  }

  @Test
  void closeSessionReleasesEveryCursorWhenHooksThrowTheSameException(@TempDir final Path dir) {
    final long db = NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
    final long sh = NativeLibApi.openSession(db);
    final IllegalStateException shared = new IllegalStateException("release hook failed");
    final long[] cursors = new long[3];
    final long[] rows = new long[cursors.length];
    for (int i = 0; i < cursors.length; i++) {
      cursors[i] = NativeLibApi.query(sh, "sql", "SELECT 1 AS n", 0);
      rows[i] = NativeLibApi.next(cursors[i]);
      NativeLibApi.attachNative(rows[i], () -> {
        throw shared;
      });
    }

    assertThatThrownBy(() -> NativeLibApi.closeSession(sh)).isSameAs(shared);
    assertThat(shared.getSuppressed()).isEmpty();
    for (final long cursor : cursors)
      assertThatThrownBy(() -> NativeLibApi.next(cursor)).hasMessage("invalid Cursor handle");
    for (final long row : rows)
      assertThatThrownBy(() -> NativeLibApi.valueKind(row)).hasMessage("invalid Value handle");
  }

  @Test
  void shutdownClosesEverything(@TempDir final Path dir) {
    final String p1 = dir.resolve("one").toString();
    final String p2 = dir.resolve("two").toString();
    final long d1 = NativeLibApi.openDatabase(p1, NativeLibApi.OPEN_CREATE);
    final long d2 = NativeLibApi.openDatabase(p2, NativeLibApi.OPEN_CREATE);
    final long sh = NativeLibApi.openSession(d1);
    NativeLibApi.openSession(d2);
    NativeLibApi.begin(sh);
    NativeLibApi.shutdown();
    assertThatThrownBy(() -> NativeLibApi.begin(sh)).isInstanceOf(ArgumentException.class);
    NativeLibApi.closeDatabase(NativeLibApi.openDatabase(p1, 0));
    NativeLibApi.closeDatabase(NativeLibApi.openDatabase(p2, 0));
  }

  @Test
  void closeSessionFromAnotherThreadLeavesSessionUsable(@TempDir final Path dir) throws InterruptedException {
    final long db = NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
    final long sh = NativeLibApi.openSession(db);
    final AtomicReference<Throwable> error = new AtomicReference<>();
    final Thread t = new Thread(() -> {
      try {
        NativeLibApi.closeSession(sh);
      } catch (final Throwable e) {
        error.set(e);
      }
    });
    t.start();
    t.join();
    assertThat(error.get()).isInstanceOf(ArgumentException.class);
    NativeLibApi.begin(sh);
    NativeLibApi.commit(sh);
    NativeLibApi.closeSession(sh);
  }
}
