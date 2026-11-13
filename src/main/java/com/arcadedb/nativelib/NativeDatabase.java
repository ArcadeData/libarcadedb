package com.arcadedb.nativelib;

import com.arcadedb.database.Database;
import com.arcadedb.database.DatabaseFactory;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** An open engine database with its sessions and the explicit-transaction owner of each thread. */
final class NativeDatabase {
  private final DatabaseFactory                    factory;
  private final Database                           database;
  private final Set<Session>                       sessions      = ConcurrentHashMap.newKeySet();
  private final ConcurrentHashMap<Thread, Session> threadOwners  = new ConcurrentHashMap<>();
  private volatile boolean                         closed;

  NativeDatabase(final DatabaseFactory factory, final Database database) {
    this.factory = factory;
    this.database = database;
  }

  Database database() {
    return database;
  }

  boolean isClosed() {
    return closed;
  }

  Session openSession() {
    if (closed)
      throw new ArgumentException("database is closed");
    final Session session = new Session(this);
    sessions.add(session);
    return session;
  }

  void removeSession(final Session session) {
    sessions.remove(session);
  }

  ConcurrentHashMap<Thread, Session> threadOwners() {
    return threadOwners;
  }

  /** Marks every session closed without touching their transactions, then closes the engine database. */
  void close() {
    closed = true;
    for (final Session s : sessions) {
      s.markClosed();
      s.releaseHandle();
    }
    sessions.clear();
    threadOwners.clear();
    try {
      database.close();
    } finally {
      factory.close();
    }
  }
}
