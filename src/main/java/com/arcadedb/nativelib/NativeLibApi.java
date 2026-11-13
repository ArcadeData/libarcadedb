package com.arcadedb.nativelib;

import com.arcadedb.database.Database;
import com.arcadedb.database.DatabaseFactory;
import com.arcadedb.engine.ComponentFile;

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
    if (path == null)
      throw new ArgumentException("database path is null");
    final boolean create = (flags & OPEN_CREATE) != 0;
    final boolean readOnly = (flags & OPEN_READ_ONLY) != 0;
    final DatabaseFactory factory = new DatabaseFactory(path);
    try {
      final Database db;
      if (factory.exists())
        db = readOnly ? factory.open(ComponentFile.MODE.READ_ONLY) : factory.open();
      else if (!create)
        throw new ArgumentException("database not found: " + path);
      else if (readOnly)
        throw new ArgumentException("cannot create a database in read-only mode: " + path);
      else
        db = factory.create();
      final NativeDatabase nd = new NativeDatabase(factory, db);
      DATABASES.add(nd);
      return Handles.register(nd);
    } catch (final RuntimeException e) {
      factory.close();
      throw e;
    }
  }

  public static void closeDatabase(final long db) {
    final NativeDatabase nd = Handles.remove(db, NativeDatabase.class);
    DATABASES.remove(nd);
    nd.close();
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
