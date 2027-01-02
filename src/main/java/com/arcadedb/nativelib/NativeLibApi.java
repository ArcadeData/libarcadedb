package com.arcadedb.nativelib;

import com.arcadedb.database.Database;
import com.arcadedb.database.DatabaseFactory;
import com.arcadedb.database.LocalDatabase;
import com.arcadedb.database.RID;
import com.arcadedb.engine.ComponentFile;
import com.arcadedb.query.sql.executor.Result;
import com.arcadedb.query.sql.executor.ResultSet;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Facade of the native library: plain Java behavior, every failure is a throw. */
public final class NativeLibApi {
  public static final int ABI_VERSION   = 1;
  public static final int OPEN_CREATE    = 1;
  public static final int OPEN_READ_ONLY = 2;

  private static final Set<NativeDatabase> DATABASES = ConcurrentHashMap.newKeySet();

  private NativeLibApi() {
  }

  public static long openDatabase(final String path, final int flags) {
    return openDatabase(path, flags, 0);
  }

  /**
   * Opens a database with the engine settings of the params root {@code settings}, by their engine key; 0 means none. They
   * are checked before the open, apply to this database only, and are saved with it, unless the open is read-only.
   */
  public static long openDatabase(final String path, final int flags, final long settings) {
    if (path == null)
      throw new ArgumentException("database path is null");
    final boolean create = (flags & OPEN_CREATE) != 0;
    final boolean readOnly = (flags & OPEN_READ_ONLY) != 0;
    final DatabaseSettings checked = new DatabaseSettings(args(settings), path, readOnly);
    final DatabaseFactory factory = new DatabaseFactory(path);
    Database db = null;
    try {
      if (factory.exists()) {
        db = readOnly ? factory.open(ComponentFile.MODE.READ_ONLY) : factory.open();
        checked.applyTo((LocalDatabase) db, readOnly);
      } else if (!create)
        throw new ArgumentException("database not found: " + path);
      else if (readOnly)
        throw new ArgumentException("cannot create a database in read-only mode: " + path);
      else {
        checked.applyTo(factory.getContextConfiguration());
        db = factory.create();
        checked.applyFormats((LocalDatabase) db);
      }
      final NativeDatabase nd = new NativeDatabase(factory, db);
      synchronized (DATABASES) {
        DATABASES.add(nd);
      }
      return Handles.register(nd);
    } catch (final RuntimeException e) {
      try {
        if (db != null)
          db.close();
      } catch (final RuntimeException closing) {
        e.addSuppressed(closing);
      }
      factory.close();
      throw e;
    }
  }

  /** Turns read-your-writes on or off for every session of the database. The engine does not save it. */
  public static void setReadYourWrites(final long db, final boolean enabled) {
    final NativeDatabase nd = Handles.get(db, NativeDatabase.class);
    if (nd.isClosed())
      throw new ArgumentException("database is closed");
    nd.database().setReadYourWrites(enabled);
  }

  /**
   * Registers a database the caller opened and keeps owning, and returns its handle. Sessions, queries and cursors work as
   * on a handle from {@link #openDatabase}. {@link #closeDatabase} releases the sessions and the handle but leaves the
   * database open. A transaction the closing thread holds through a session is rolled back; one held by another thread
   * stays with that thread. If the owner closes the database first, calls on its sessions fail with an
   * {@link ArgumentException} and {@link #closeDatabase} still succeeds. A database that is already registered, adopted
   * or opened by this library, is rejected until its handle is closed.
   *
   * @throws ArgumentException if the database is null, closed, or already registered
   */
  public static long adoptDatabase(final Database database) {
    if (database == null)
      throw new ArgumentException("database is null");
    if (!database.isOpen())
      throw new ArgumentException("database is closed");
    synchronized (DATABASES) {
      for (final NativeDatabase registered : DATABASES)
        if (registered.database() == database)
          throw new ArgumentException("database is already registered");
      final NativeDatabase nd = new NativeDatabase(null, database);
      DATABASES.add(nd);
      return Handles.register(nd);
    }
  }

  public static void closeDatabase(final long db) {
    final NativeDatabase nd = Handles.remove(db, NativeDatabase.class);
    synchronized (DATABASES) {
      DATABASES.remove(nd);
    }
    nd.close();
  }

  /**
   * Restores the backup archive, a local file, to a new database at {@code path} and does not open it. Nothing may exist at
   * {@code path}. {@code encryptionKey} is the key of an encrypted archive, or null.
   */
  public static void restoreDatabase(final String archive, final String path, final String encryptionKey) {
    DatabaseRestore.run(archive, path, encryptionKey);
  }

  public static long openSession(final long db) {
    final Session s = Handles.get(db, NativeDatabase.class).openSession();
    final long handle = Handles.register(s);
    s.setHandle(handle);
    return handle;
  }

  public static void closeSession(final long session) {
    final Session s = Handles.get(session, Session.class);
    try {
      s.close();
    } finally {
      // a wrong-thread call leaves the session open and its handle intact
      if (s.isClosed())
        s.releaseHandle();
    }
  }

  public static void begin(final long session) {
    Handles.get(session, Session.class).begin();
  }

  public static void commit(final long session) {
    Handles.get(session, Session.class).commit();
  }

  public static void rollback(final long session) {
    Handles.get(session, Session.class).rollback();
  }

  public static long query(final long session, final String language, final String text, final long params) {
    final Session s = Handles.get(session, Session.class);
    checkStatement(language, text);
    s.checkUsable();
    s.checkNoForeignTransaction();
    final ResultSet rs = s.database().query(language, text, args(params));
    return register(s, new Cursor(s, rs));
  }

  public static long command(final long session, final String language, final String text, final long params) {
    final Session s = Handles.get(session, Session.class);
    checkStatement(language, text);
    s.checkUsable();
    s.checkNoForeignTransaction();
    final Map<String, Object> args = args(params);
    final Database db = s.database();
    // the importer commits its own batches: a transaction around it would hold the whole import in memory
    final boolean implicit = !ImportStatement.check(db, language, text, args);
    if (s.inTransaction())
      return register(s, new Cursor(s, db.command(language, text, args)));
    final List<Result> rows = new ArrayList<>();
    if (implicit)
      db.begin();
    try {
      try (final ResultSet rs = db.command(language, text, args)) {
        while (rs.hasNext())
          rows.add(rs.next());
      }
      if (implicit)
        db.commit();
    } catch (final Throwable t) {
      try {
        if (db.isTransactionActive())
          db.rollback();
      } catch (final RuntimeException e) {
        t.addSuppressed(e);
      }
      throw t;
    }
    return register(s, new Cursor(s, rows));
  }

  /**
   * Runs one statement once per entry of {@code params} and discards the results. Outside an explicit transaction the
   * whole batch is one implicit transaction: committed when every run succeeded, rolled back on the first failure.
   * Inside an explicit transaction the runs join it, and a failure leaves the earlier runs in it for the caller to
   * roll back. A handle of 0 runs the statement without parameters.
   */
  public static void commandBatch(final long session, final String language, final String text, final long[] params) {
    final Session s = Handles.get(session, Session.class);
    checkStatement(language, text);
    if (params == null)
      throw new ArgumentException("params is null");
    s.checkUsable();
    s.checkNoForeignTransaction();
    if (params.length == 0)
      return;
    final List<Map<String, Object>> batch = new ArrayList<>(params.length);
    for (final long p : params)
      batch.add(args(p));
    final Database db = s.database();
    for (final Map<String, Object> args : batch)
      if (!ImportStatement.check(db, language, text, args))
        break;
    final boolean implicit = !s.inTransaction();
    if (implicit)
      db.begin();
    try {
      for (final Map<String, Object> args : batch)
        try (final ResultSet rs = db.command(language, text, args)) {
          while (rs.hasNext())
            rs.next();
        }
      if (implicit)
        db.commit();
    } catch (final Throwable t) {
      if (implicit)
        try {
          if (db.isTransactionActive())
            db.rollback();
        } catch (final RuntimeException e) {
          t.addSuppressed(e);
        }
      throw t;
    }
  }

  private static void checkStatement(final String language, final String text) {
    if (language == null)
      throw new ArgumentException("language is null");
    if (text == null)
      throw new ArgumentException("statement text is null");
  }

  public static long next(final long cursor) {
    return Handles.get(cursor, Cursor.class).next();
  }

  /** Up to {@code maxRows} rows in one buffer; see {@link RowEncoder} for the layout. */
  public static RowBatch nextRows(final long cursor, final int maxRows) {
    return Handles.get(cursor, Cursor.class).nextRows(maxRows);
  }

  /** Runs {@code release} when the rows the last fetch returned are released. */
  public static void attachToRows(final long cursor, final Runnable release) {
    Handles.get(cursor, Cursor.class).onRelease(release);
  }

  public static void closeCursor(final long cursor) {
    Handles.get(cursor, Cursor.class).checkCloseThread();
    Handles.remove(cursor, Cursor.class).close();
  }

  private static Map<String, Object> args(final long params) {
    return params == 0 ? Map.of() : Params.of(params).toArgs();
  }

  private static long register(final Session s, final Cursor c) {
    s.track(c);
    final long h = Handles.register(c);
    c.setHandle(h);
    return h;
  }

  private static Value value(final long v) {
    return Handles.get(v, Value.class);
  }

  public static int valueKind(final long v) {
    return value(v).kind().code();
  }

  public static boolean valueBool(final long v) {
    return value(v).asBool();
  }

  public static long valueInt(final long v) {
    return value(v).asInt();
  }

  public static double valueFloat(final long v) {
    return value(v).asFloat();
  }

  public static byte[] valueUtf8(final long v) {
    return value(v).asUtf8();
  }

  public static byte[] valueBytes(final long v) {
    return value(v).asBytes();
  }

  public static int[] valueDate(final long v) {
    return value(v).asDate();
  }

  public static DateTimeParts valueDateTime(final long v) {
    return value(v).asDateTime();
  }

  public static TimeParts valueTime(final long v) {
    return value(v).asTime();
  }

  public static long[] valueDuration(final long v) {
    return value(v).asDuration();
  }

  public static RID valueRid(final long v) {
    return value(v).asRid();
  }

  public static String recordType(final long v) {
    return value(v).recordType();
  }

  public static int recordKind(final long v) {
    return value(v).recordKind();
  }

  public static long recordProperties(final long v) {
    return value(v).recordProperties();
  }

  public static RID edgeOut(final long v) {
    return value(v).edgeOut();
  }

  public static RID edgeIn(final long v) {
    return value(v).edgeIn();
  }

  public static int listLen(final long v) {
    return value(v).listLen();
  }

  public static long listGet(final long v, final int i) {
    return value(v).listGet(i);
  }

  public static int mapLen(final long v) {
    return value(v).mapLen();
  }

  public static byte[] mapKey(final long v, final int i) {
    return value(v).mapKey(i);
  }

  public static long mapValue(final long v, final int i) {
    return value(v).mapValue(i);
  }

  public static long mapGet(final long v, final String key) {
    return value(v).mapGet(key);
  }

  public static int vectorDim(final long v) {
    return value(v).vectorDim();
  }

  public static float[] vectorData(final long v) {
    return value(v).vectorData();
  }

  public static long paramsNew() {
    return Params.newRoot();
  }

  public static void paramsFree(final long p) {
    Params.free(p);
  }

  public static void putNull(final long p, final String name) {
    Params.of(p).put(name, null);
  }

  public static void putBool(final long p, final String name, final boolean v) {
    Params.of(p).put(name, v);
  }

  public static void putInt(final long p, final String name, final long v) {
    Params.of(p).put(name, v);
  }

  public static void putFloat(final long p, final String name, final double v) {
    Params.of(p).put(name, v);
  }

  public static void putDecimal(final long p, final String name, final String text) {
    Params.of(p).put(name, Params.decimal(text));
  }

  public static void putString(final long p, final String name, final String v) {
    Params.of(p).put(name, v);
  }

  public static void putBytes(final long p, final String name, final byte[] v) {
    Params.of(p).put(name, v == null ? null : v.clone());
  }

  public static void putDate(final long p, final String name, final int y, final int m, final int d) {
    Params.of(p).put(name, Params.date(y, m, d));
  }

  public static void putDateTime(final long p, final String name, final long epochSeconds, final int nanos,
      final int offsetSeconds, final boolean hasOffset, final String zoneId) {
    Params.of(p).put(name, Params.dateTime(epochSeconds, nanos, offsetSeconds, hasOffset, zoneId));
  }

  public static void putRid(final long p, final String name, final int bucket, final long position) {
    Params.of(p).put(name, Params.rid(bucket, position));
  }

  public static void putVector(final long p, final String name, final float[] v) {
    Params.of(p).put(name, v == null ? null : v.clone());
  }

  public static long putList(final long p, final String name) {
    return Params.of(p).putChild(name, true);
  }

  public static long putMap(final long p, final String name) {
    return Params.of(p).putChild(name, false);
  }

  public static void attachNative(final long v, final Runnable release) {
    value(v).attachNative(release);
  }

  public static void shutdown() {
    try {
      for (final NativeDatabase nd : DATABASES) {
        try {
          nd.close();
        } catch (final RuntimeException ignored) {
          // keep closing the remaining databases
        }
      }
    } finally {
      DATABASES.clear();
      Handles.clear();
    }
  }
}
