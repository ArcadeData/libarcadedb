package com.arcadedb.nativelib;

import com.arcadedb.query.sql.executor.Result;
import com.arcadedb.query.sql.executor.ResultInternal;
import com.arcadedb.query.sql.executor.ResultSet;
import com.arcadedb.serializer.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StatementTest {
  private static final int KIND_RECORD = ValueKind.RECORD.code();
  private static final int KIND_MAP    = ValueKind.MAP.code();

  @AfterEach
  void shutdown() {
    NativeLibApi.shutdown();
  }

  private static long openDb(final Path dir) {
    return NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
  }

  private static void run(final long session, final String language, final String text) {
    NativeLibApi.closeCursor(NativeLibApi.command(session, language, text, 0));
  }

  private static long count(final long session, final String type) {
    final long c = NativeLibApi.query(session, "sql", "SELECT count(*) AS c FROM " + type, 0);
    final long row = NativeLibApi.next(c);
    final long n = NativeLibApi.valueInt(NativeLibApi.mapGet(row, "c"));
    NativeLibApi.closeCursor(c);
    return n;
  }

  private static List<String> keys(final long map) {
    final List<String> keys = new ArrayList<>();
    for (int i = 0; i < NativeLibApi.mapLen(map); i++)
      keys.add(new String(NativeLibApi.mapKey(map, i), StandardCharsets.UTF_8));
    return keys;
  }

  private static String category(final Throwable t) {
    return new JSONObject(ErrorInfo.toJson(t)).getString("category");
  }

  @Test
  void implicitCommandCommits(@TempDir final Path dir) {
    final long db = openDb(dir);
    final long s = NativeLibApi.openSession(db);
    run(s, "sql", "CREATE VERTEX TYPE Person");
    final long p = NativeLibApi.paramsNew();
    NativeLibApi.putString(p, "n", "Ann");
    NativeLibApi.closeCursor(NativeLibApi.command(s, "opencypher", "CREATE (:Person {name:$n})", p));
    NativeLibApi.paramsFree(p);
    final long other = NativeLibApi.openSession(db);
    assertThat(count(other, "Person")).isEqualTo(1);
  }

  /** The statements tests/c/smoke.c uses to get TIME and DURATION values: no parameter can have these kinds. */
  @Test
  void statementsReturnTimesAndDurations(@TempDir final Path dir) {
    final long s = NativeLibApi.openSession(openDb(dir));
    run(s, "opencypher",
        "CREATE (:Clock {local: localtime('12:34:56.123456789'), at_offset: time('23:59:59.000000001-03:30')})");
    final long c = NativeLibApi.query(s, "sql", "SELECT local, at_offset, duration(90061000000007, 'nanosecond') AS pos, "
        + "duration(-1500, 'millisecond') AS neg FROM Clock", 0);
    final long row = NativeLibApi.next(c);
    assertThat(NativeLibApi.valueTime(NativeLibApi.mapGet(row, "local"))).isEqualTo(new TimeParts(45_296_123_456_789L, 0, false));
    assertThat(NativeLibApi.valueTime(NativeLibApi.mapGet(row, "at_offset"))).isEqualTo(
        new TimeParts(86_399_000_000_001L, -12600, true));
    assertThat(NativeLibApi.valueDuration(NativeLibApi.mapGet(row, "pos"))).containsExactly(90061L, 7L);
    assertThat(NativeLibApi.valueDuration(NativeLibApi.mapGet(row, "neg"))).containsExactly(-2L, 500_000_000L);
    NativeLibApi.closeCursor(c);
  }

  @Test
  void failedImplicitCommandRollsBack(@TempDir final Path dir) {
    final long s = NativeLibApi.openSession(openDb(dir));
    run(s, "sql", "CREATE DOCUMENT TYPE Doc");
    run(s, "sql", "CREATE PROPERTY Doc.id INTEGER");
    run(s, "sql", "CREATE INDEX ON Doc (id) UNIQUE");
    final String script = "INSERT INTO Doc SET id = 1; INSERT INTO Doc SET id = 1;";
    final Throwable[] thrown = new Throwable[1];
    assertThatThrownBy(() -> {
      try {
        NativeLibApi.command(s, "sqlscript", script, 0);
      } catch (final RuntimeException e) {
        thrown[0] = e;
        throw e;
      }
    }).isInstanceOf(RuntimeException.class);
    assertThat(category(thrown[0])).isEqualTo("DUPLICATED_KEY");
    assertThat(count(s, "Doc")).isZero();
  }

  private static long[] intRows(final int... values) {
    final long[] rows = new long[values.length];
    for (int i = 0; i < values.length; i++) {
      rows[i] = NativeLibApi.paramsNew();
      NativeLibApi.putInt(rows[i], "id", values[i]);
    }
    return rows;
  }

  private static long docSession(final Path dir, final boolean unique) {
    final long s = NativeLibApi.openSession(openDb(dir));
    run(s, "sql", "CREATE DOCUMENT TYPE Doc");
    if (unique) {
      run(s, "sql", "CREATE PROPERTY Doc.id INTEGER");
      run(s, "sql", "CREATE INDEX ON Doc (id) UNIQUE");
    }
    return s;
  }

  @Test
  void emptyCommandBatchDoesNotCommitEvenAnEmptyTransaction(@TempDir final Path dir) {
    final long s = docSession(dir, false);
    final var db = Handles.get(s, Session.class).database();
    final Object reads = db.getStats().get("readTx");
    assertThat(reads).isNotNull();
    NativeLibApi.commandBatch(s, "sql", "INSERT INTO Doc SET id = 0", new long[0]);
    assertThat(db.getStats().get("readTx")).isEqualTo(reads);
  }

  @Test
  void commandBatchRunsOncePerParameterSet(@TempDir final Path dir) {
    final long s = docSession(dir, false);
    NativeLibApi.commandBatch(s, "sql", "INSERT INTO Doc SET id = :id", intRows(1, 2, 3));
    assertThat(count(s, "Doc")).isEqualTo(3);
    NativeLibApi.commandBatch(s, "sql", "INSERT INTO Doc SET id = 0", new long[0]);
    assertThat(count(s, "Doc")).isEqualTo(3);
    NativeLibApi.commandBatch(s, "sql", "INSERT INTO Doc SET id = 0", new long[] { 0, 0 });
    assertThat(count(s, "Doc")).isEqualTo(5);
  }

  @Test
  void failedImplicitCommandBatchChangesNothing(@TempDir final Path dir) {
    final long s = docSession(dir, true);
    final Throwable[] thrown = new Throwable[1];
    assertThatThrownBy(() -> {
      try {
        NativeLibApi.commandBatch(s, "sql", "INSERT INTO Doc SET id = :id", intRows(1, 2, 1));
      } catch (final RuntimeException e) {
        thrown[0] = e;
        throw e;
      }
    }).isInstanceOf(RuntimeException.class);
    assertThat(category(thrown[0])).isEqualTo("DUPLICATED_KEY");
    assertThat(count(s, "Doc")).isZero();
  }

  @Test
  void commandBatchJoinsTheExplicitTransaction(@TempDir final Path dir) {
    final long s = docSession(dir, false);
    NativeLibApi.begin(s);
    NativeLibApi.commandBatch(s, "sql", "INSERT INTO Doc SET id = :id", intRows(1, 2));
    assertThat(count(s, "Doc")).isEqualTo(2);
    NativeLibApi.rollback(s);
    assertThat(count(s, "Doc")).isZero();
  }

  @Test
  void commandBatchRejectsBadArguments(@TempDir final Path dir) {
    final long s = docSession(dir, false);
    assertThatThrownBy(() -> NativeLibApi.commandBatch(s, null, "SELECT 1", new long[0])).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.commandBatch(s, "sql", null, new long[0])).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.commandBatch(s, "sql", "SELECT 1", null)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.commandBatch(s, "sql", "SELECT 1", new long[] { 987654 }))
        .isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.commandBatch(0, "sql", "SELECT 1", new long[0])).isInstanceOf(ArgumentException.class);
  }

  @Test
  void queryInsideTransactionSeesUncommittedWrites(@TempDir final Path dir) {
    final long s = NativeLibApi.openSession(openDb(dir));
    run(s, "sql", "CREATE DOCUMENT TYPE Doc");
    NativeLibApi.begin(s);
    run(s, "sql", "INSERT INTO Doc SET id = 1");
    assertThat(count(s, "Doc")).isEqualTo(1);
    NativeLibApi.rollback(s);
    assertThat(count(s, "Doc")).isZero();
  }

  private static long personSession(final Path dir) {
    final long s = NativeLibApi.openSession(openDb(dir));
    run(s, "sql", "CREATE VERTEX TYPE Person");
    run(s, "sql", "INSERT INTO Person SET name = 'Ann'");
    return s;
  }

  @Test
  void rowsArePropertyMapsInOrder(@TempDir final Path dir) {
    final long s = personSession(dir);
    final long c = NativeLibApi.query(s, "sql", "SELECT name, 1 AS one FROM Person", 0);
    final long row = NativeLibApi.next(c);
    assertThat(NativeLibApi.valueKind(row)).isEqualTo(KIND_MAP);
    assertThat(keys(row)).containsExactly("name", "one");
    assertThat(NativeLibApi.next(c)).isZero();
  }

  @Test
  void bareElementRowIsRecord(@TempDir final Path dir) {
    final long s = personSession(dir);
    final long c = NativeLibApi.query(s, "opencypher", "MATCH (p:Person) RETURN p, 1 AS one", 0);
    final long row = NativeLibApi.next(c);
    assertThat(NativeLibApi.valueKind(row)).isEqualTo(KIND_MAP);
    assertThat(keys(row)).containsExactly("p", "one");
    assertThat(NativeLibApi.valueKind(NativeLibApi.mapGet(row, "p"))).isEqualTo(KIND_RECORD);
    final long c2 = NativeLibApi.query(s, "sql", "SELECT FROM Person", 0);
    assertThat(NativeLibApi.valueKind(NativeLibApi.next(c2))).isEqualTo(KIND_RECORD);
  }

  @Test
  void previousRowValuesDieOnNext(@TempDir final Path dir) {
    final long s = personSession(dir);
    run(s, "sql", "INSERT INTO Person SET name = 'Bob'");
    final long c = NativeLibApi.query(s, "sql", "SELECT name FROM Person", 0);
    final long first = NativeLibApi.next(c);
    final long child = NativeLibApi.mapGet(first, "name");
    assertThat(NativeLibApi.next(c)).isNotZero();
    assertThatThrownBy(() -> NativeLibApi.valueKind(first)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.valueKind(child)).isInstanceOf(ArgumentException.class);
  }

  @Test
  void cursorDiesWithItsTransaction(@TempDir final Path dir) {
    final long s = personSession(dir);
    NativeLibApi.begin(s);
    final long c = NativeLibApi.query(s, "sql", "SELECT FROM Person", 0);
    NativeLibApi.commit(s);
    assertThatThrownBy(() -> NativeLibApi.next(c)).isInstanceOf(ArgumentException.class)
        .hasMessage("result outlived its transaction");
    NativeLibApi.closeCursor(c);
    assertThatThrownBy(() -> NativeLibApi.closeCursor(c)).isInstanceOf(ArgumentException.class);
  }

  @Test
  void cursorDiesWithSessionAndDatabase(@TempDir final Path dir) {
    final long db = openDb(dir);
    final long s = NativeLibApi.openSession(db);
    run(s, "sql", "CREATE VERTEX TYPE Person");
    run(s, "sql", "INSERT INTO Person SET name = 'Ann'");
    final long c1 = NativeLibApi.query(s, "sql", "SELECT FROM Person", 0);
    NativeLibApi.closeSession(s);
    assertThatThrownBy(() -> NativeLibApi.next(c1)).isInstanceOf(ArgumentException.class);
    final long s2 = NativeLibApi.openSession(db);
    final long c2 = NativeLibApi.query(s2, "sql", "SELECT FROM Person", 0);
    final long row = NativeLibApi.next(c2);
    NativeLibApi.closeDatabase(db);
    assertThatThrownBy(() -> NativeLibApi.next(c2)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.valueKind(row)).isInstanceOf(ArgumentException.class);
  }

  @Test
  void shutdownWithOpenCursorsIsClean(@TempDir final Path dir) {
    final long s = personSession(dir);
    NativeLibApi.query(s, "sql", "SELECT FROM Person", 0);
    NativeLibApi.shutdown();
  }

  @Test
  void foreignTransactionBlocksStatements(@TempDir final Path dir) {
    final long db = openDb(dir);
    final long a = NativeLibApi.openSession(db);
    final long b = NativeLibApi.openSession(db);
    NativeLibApi.begin(a);
    assertThatThrownBy(() -> NativeLibApi.query(b, "sql", "SELECT 1", 0)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.command(b, "sql", "CREATE DOCUMENT TYPE T", 0)).isInstanceOf(ArgumentException.class);
  }

  @Test
  void lazyCursorDoesNotRunInsideForeignTransaction(@TempDir final Path dir) {
    final long db = openDb(dir);
    final long a = NativeLibApi.openSession(db);
    final long b = NativeLibApi.openSession(db);
    run(a, "sql", "CREATE DOCUMENT TYPE Doc");
    run(a, "sql", "INSERT INTO Doc SET id = 1");
    final long c = NativeLibApi.query(a, "sql", "SELECT FROM Doc", 0);
    NativeLibApi.begin(b);
    run(b, "sql", "INSERT INTO Doc SET id = 2");
    assertThatThrownBy(() -> NativeLibApi.next(c)).isInstanceOf(ArgumentException.class)
        .hasMessageContaining("another session of this database holds a transaction");
    NativeLibApi.rollback(b);
    assertThat(NativeLibApi.next(c)).isNotZero();
    assertThat(NativeLibApi.next(c)).isZero();
  }

  @Test
  void valuesAndResultCloseFromAnotherThreadAreRejected(@TempDir final Path dir) throws InterruptedException {
    final long s = personSession(dir);
    final long c = NativeLibApi.query(s, "sql", "SELECT name FROM Person", 0);
    final long row = NativeLibApi.next(c);
    final long name = NativeLibApi.mapGet(row, "name");
    final List<Runnable> calls = List.of(//
        () -> NativeLibApi.valueKind(row),//
        () -> NativeLibApi.mapLen(row),//
        () -> NativeLibApi.mapKey(row, 0),//
        () -> NativeLibApi.mapValue(row, 0),//
        () -> NativeLibApi.mapGet(row, "name"),//
        () -> NativeLibApi.valueUtf8(name),//
        () -> NativeLibApi.valueInt(name),//
        () -> NativeLibApi.attachNative(name, () -> {
        }),//
        () -> NativeLibApi.closeCursor(c));
    final List<Throwable> errors = new ArrayList<>();
    final Thread t = new Thread(() -> {
      for (final Runnable call : calls)
        errors.add(catchThrowable(call));
    });
    t.start();
    t.join();
    assertThat(errors).hasSize(calls.size());
    for (final Throwable e : errors)
      assertThat(e).isInstanceOf(ArgumentException.class).hasMessageContaining("thread other than the one that opened");
    // the owner thread still reads the row and closes the result
    assertThat(NativeLibApi.valueUtf8(name)).isEqualTo("Ann".getBytes(StandardCharsets.UTF_8));
    NativeLibApi.closeCursor(c);
    assertThatThrownBy(() -> NativeLibApi.valueKind(row)).isInstanceOf(ArgumentException.class);
  }

  private static long numbers(final Path dir, final int count) {
    final long s = NativeLibApi.openSession(openDb(dir));
    run(s, "sql", "CREATE DOCUMENT TYPE N");
    NativeLibApi.begin(s);
    for (int i = 0; i < count; i++)
      run(s, "sql", "INSERT INTO N SET n = " + i);
    NativeLibApi.commit(s);
    return s;
  }

  private static List<Object> numberRows(final int from, final int to) {
    final List<Object> rows = new ArrayList<>();
    for (long i = from; i < to; i++)
      rows.add(List.of(KIND_MAP, "n", List.of(ValueKind.INT.code(), i)));
    return rows;
  }

  private static final String NUMBERS = "SELECT n FROM N ORDER BY n";

  @Test
  void nextRowsReadsInBatchesUntilAnEmptyOne(@TempDir final Path dir) {
    final long s = numbers(dir, 7);
    final long c = NativeLibApi.query(s, "sql", NUMBERS, 0);
    assertThat(RowDecoder.decode(NativeLibApi.nextRows(c, 3))).isEqualTo(numberRows(0, 3));
    assertThat(RowDecoder.decode(NativeLibApi.nextRows(c, 3))).isEqualTo(numberRows(3, 6));
    assertThat(RowDecoder.decode(NativeLibApi.nextRows(c, 3))).isEqualTo(numberRows(6, 7));
    for (int i = 0; i < 2; i++) {
      final RowBatch end = NativeLibApi.nextRows(c, 3);
      assertThat(end.rows()).isZero();
      assertThat(end.length()).isZero();
    }
    // a materialized result, and a batch far larger than it
    final long m = NativeLibApi.command(s, "sql", NUMBERS, 0);
    assertThat(RowDecoder.decode(NativeLibApi.nextRows(m, Integer.MAX_VALUE))).isEqualTo(numberRows(0, 7));
    assertThat(NativeLibApi.nextRows(m, 1).rows()).isZero();
  }

  @Test
  void nextAndNextRowsShareOnePosition(@TempDir final Path dir) {
    final long s = numbers(dir, 5);
    final long c = NativeLibApi.query(s, "sql", NUMBERS, 0);
    final long first = NativeLibApi.next(c);
    assertThat(RowDecoder.walk(first)).isEqualTo(numberRows(0, 1).getFirst());
    final AtomicInteger freed = new AtomicInteger();
    assertThat(RowDecoder.decode(NativeLibApi.nextRows(c, 2))).isEqualTo(numberRows(1, 3));
    assertThatThrownBy(() -> NativeLibApi.valueKind(first)).isInstanceOf(ArgumentException.class);
    NativeLibApi.attachToRows(c, freed::incrementAndGet);
    assertThat(RowDecoder.walk(NativeLibApi.next(c))).isEqualTo(numberRows(3, 4).getFirst());
    assertThat(freed).hasValue(1);
    NativeLibApi.nextRows(c, 9);
    NativeLibApi.attachToRows(c, freed::incrementAndGet);
    NativeLibApi.closeCursor(c);
    assertThat(freed).hasValue(2);
  }

  @Test
  void nextRowsStopsAfterTheRowThatPassesTheByteLimit(@TempDir final Path dir) {
    final long s = numbers(dir, 4);
    final Cursor c = Handles.get(NativeLibApi.query(s, "sql", NUMBERS, 0), Cursor.class);
    final int firstRow = c.nextRows(1, 1).length();
    final RowBatch two = c.nextRows(100, firstRow + 1);
    assertThat(two.rows()).isEqualTo(2);
    assertThat(c.nextRows(100, 1).rows()).isEqualTo(1);
    assertThat(c.nextRows(100, 1).rows()).isZero();
  }

  /** Rows 0, 1, then a failure in place of row 2, then row 3. */
  private static long failingCursor(final long session, final boolean whileFetching) {
    final Object broken = new Object() {
      @Override
      public String toString() {
        throw new IllegalStateException("row 2 is broken");
      }
    };
    final Iterator<Integer> numbers = List.of(0, 1, 2, 3).iterator();
    final ResultSet rows = new ResultSet() {
      @Override
      public boolean hasNext() {
        return numbers.hasNext();
      }

      @Override
      public Result next() {
        final int n = numbers.next();
        if (n == 2 && whileFetching)
          throw new IllegalStateException("row 2 is broken");
        return new ResultInternal(Map.of("n", n == 2 ? broken : n));
      }
    };
    return Handles.register(new Cursor(Handles.get(session, Session.class), rows));
  }

  @Test
  void aFailedRowIsReportedAfterTheRowsBeforeIt(@TempDir final Path dir) {
    final long s = NativeLibApi.openSession(openDb(dir));
    for (final boolean whileFetching : new boolean[] { true, false }) {
      final long c = failingCursor(s, whileFetching);
      assertThat(RowDecoder.decode(NativeLibApi.nextRows(c, 10))).isEqualTo(numberRows(0, 2));
      assertThatThrownBy(() -> NativeLibApi.nextRows(c, 10)).isInstanceOf(IllegalStateException.class).hasMessage("row 2 is broken");
      assertThat(RowDecoder.decode(NativeLibApi.nextRows(c, 10))).isEqualTo(numberRows(3, 4));
      assertThat(NativeLibApi.nextRows(c, 10).rows()).isZero();

      // the row-by-row call reports it too
      final long mixed = failingCursor(s, whileFetching);
      NativeLibApi.nextRows(mixed, 10);
      assertThatThrownBy(() -> NativeLibApi.next(mixed)).isInstanceOf(IllegalStateException.class).hasMessage("row 2 is broken");
      assertThat(RowDecoder.walk(NativeLibApi.next(mixed))).isEqualTo(numberRows(3, 4).getFirst());

      // nothing to return before it: reported at once
      final long first = failingCursor(s, whileFetching);
      NativeLibApi.nextRows(first, 2);
      assertThatThrownBy(() -> NativeLibApi.nextRows(first, 10)).isInstanceOf(IllegalStateException.class);
    }
  }

  @Test
  void nextRowsFollowsTheRulesOfNext(@TempDir final Path dir) throws InterruptedException {
    final long s = numbers(dir, 3);
    final long c = NativeLibApi.query(s, "sql", NUMBERS, 0);
    assertThatThrownBy(() -> NativeLibApi.nextRows(c, 0)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.nextRows(c, -1)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.nextRows(0, 1)).isInstanceOf(ArgumentException.class);
    final List<Throwable> errors = new ArrayList<>();
    final Thread t = new Thread(() -> errors.add(catchThrowable(() -> NativeLibApi.nextRows(c, 1))));
    t.start();
    t.join();
    assertThat(errors).singleElement().isInstanceOf(ArgumentException.class);
    // none of the failed calls consumed a row
    assertThat(RowDecoder.decode(NativeLibApi.nextRows(c, 9))).isEqualTo(numberRows(0, 3));
    NativeLibApi.closeCursor(c);
    assertThatThrownBy(() -> NativeLibApi.nextRows(c, 1)).isInstanceOf(ArgumentException.class);

    NativeLibApi.begin(s);
    final long inTx = NativeLibApi.query(s, "sql", NUMBERS, 0);
    NativeLibApi.commit(s);
    assertThatThrownBy(() -> NativeLibApi.nextRows(inTx, 1)).isInstanceOf(ArgumentException.class)
        .hasMessage("result outlived its transaction");
  }

  @Test
  void nullLanguageOrTextIsAnArgumentError(@TempDir final Path dir) {
    final long s = NativeLibApi.openSession(openDb(dir));
    assertThatThrownBy(() -> NativeLibApi.query(s, null, "SELECT 1", 0)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.query(s, "sql", null, 0)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.command(s, null, "SELECT 1", 0)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.command(s, "sql", null, 0)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.openDatabase(null, NativeLibApi.OPEN_CREATE)).isInstanceOf(ArgumentException.class);
    assertThat(category(catchThrowable(() -> NativeLibApi.query(s, "sql", null, 0)))).isEqualTo("ARGUMENT");
  }

  @Test
  void parseErrorIsClassified(@TempDir final Path dir) {
    final long s = NativeLibApi.openSession(openDb(dir));
    final Throwable t = catchThrowable(() -> NativeLibApi.query(s, "sql", "SELEC x", 0));
    assertThat(t).isNotNull();
    assertThat(category(t)).isEqualTo("PARSING");
  }

  @Test
  void readOnlyQueryRejectsWrites(@TempDir final Path dir) {
    final long s = NativeLibApi.openSession(openDb(dir));
    run(s, "sql", "CREATE DOCUMENT TYPE Doc");
    assertThatThrownBy(() -> NativeLibApi.query(s, "sql", "INSERT INTO Doc SET id = 1", 0)).isInstanceOf(RuntimeException.class);
    assertThat(count(s, "Doc")).isZero();
  }

  @Test
  void utf8AndNulParamsRoundTrip(@TempDir final Path dir) {
    final long s = NativeLibApi.openSession(openDb(dir));
    run(s, "sql", "CREATE DOCUMENT TYPE Doc");
    final String text = "a\u0000é漢";
    final long p = NativeLibApi.paramsNew();
    NativeLibApi.putString(p, "v", text);
    final long m = NativeLibApi.putMap(p, "m");
    NativeLibApi.putInt(m, "é漢", 7);
    NativeLibApi.closeCursor(NativeLibApi.command(s, "sql", "INSERT INTO Doc SET s = :v, m = :m", p));
    NativeLibApi.paramsFree(p);
    final long c = NativeLibApi.query(s, "sql", "SELECT s, m FROM Doc", 0);
    final long row = NativeLibApi.next(c);
    final byte[] bytes = NativeLibApi.valueUtf8(NativeLibApi.mapGet(row, "s"));
    assertThat(bytes).isEqualTo(text.getBytes(StandardCharsets.UTF_8)).hasSize(7);
    final long map = NativeLibApi.mapGet(row, "m");
    assertThat(keys(map)).containsExactly("é漢");
    assertThat(NativeLibApi.valueInt(NativeLibApi.mapValue(map, 0))).isEqualTo(7);
  }

  private static Throwable catchThrowable(final Runnable r) {
    try {
      r.run();
      return null;
    } catch (final Throwable t) {
      return t;
    }
  }
}
