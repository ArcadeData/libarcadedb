package com.arcadedb.nativelib;

import com.arcadedb.database.Database;
import com.arcadedb.database.DatabaseFactory;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An open engine database with its sessions and the explicit-transaction owner of each thread. An adopted database has
 * no factory: its owner opened it and closes it.
 */
final class NativeDatabase {
  private final DatabaseFactory                    factory; // null when adopted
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

  boolean isAdopted() {
    return factory == null;
  }

  /** True once this handle is closed, or, for an adopted database, once its owner closed it. */
  boolean isClosed() {
    return closed || (isAdopted() && !database.isOpen());
  }

  Session openSession() {
    if (isClosed())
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
    if (isAdopted()) {
      release();
      return;
    }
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

  /**
   * Closes an adopted database's handle and sessions and leaves the database open. A transaction the closing thread holds
   * through a session is rolled back, as the close of an owned database would; one held by another thread cannot be
   * reached from here and stays with that thread.
   */
  private void release() {
    final Session holder = threadOwners.get(Thread.currentThread());
    closed = true;
    try {
      if (holder != null && holder.inTransaction() && database.isOpen() && database.isTransactionActive())
        database.rollback();
    } finally {
      for (final Session s : sessions) {
        s.markClosed();
        s.releaseHandle();
      }
      sessions.clear();
      threadOwners.clear();
    }
  }
}
