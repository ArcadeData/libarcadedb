package com.arcadedb.nativelib;

import com.arcadedb.database.Database;

/** A thread-bound session of a database, owning at most one explicit transaction. */
final class Session {
  private final NativeDatabase owner;
  private final Thread         thread = Thread.currentThread();
  private volatile boolean     closed;
  private boolean              inTransaction;
  private long                 epoch;
  private volatile long        handle;

  Session(final NativeDatabase owner) {
    this.owner = owner;
  }

  void setHandle(final long handle) {
    this.handle = handle;
  }

  boolean isClosed() {
    return closed;
  }

  /** Drops this session's handle from the table, if it is still there. */
  void releaseHandle() {
    final long h = handle;
    if (h == 0)
      return;
    try {
      Handles.remove(h, Session.class);
    } catch (final ArgumentException ignored) {
      // already released
    }
  }

  Database database() {
    return owner.database();
  }

  NativeDatabase nativeDatabase() {
    return owner;
  }

  void checkUsable() {
    if (closed || owner.isClosed())
      throw new ArgumentException("session is closed");
    if (Thread.currentThread() != thread)
      throw new ArgumentException("session used from a thread other than the one that opened it");
  }

  boolean inTransaction() {
    return inTransaction;
  }

  long epoch() {
    return epoch;
  }

  void checkNoForeignTransaction() {
    final Session holder = owner.threadOwners().get(Thread.currentThread());
    if (holder != null && holder != this)
      throw new ArgumentException("another session of this database holds a transaction on this thread");
  }

  void begin() {
    checkUsable();
    checkNoForeignTransaction();
    if (inTransaction)
      throw new ArgumentException("a transaction is already active");
    owner.database().begin();
    inTransaction = true;
    owner.threadOwners().put(thread, this);
    epoch++;
  }

  void commit() {
    checkUsable();
    if (!inTransaction)
      throw new ArgumentException("no active transaction");
    try {
      owner.database().commit();
    } finally {
      endTransaction();
    }
  }

  void rollback() {
    checkUsable();
    if (!inTransaction)
      throw new ArgumentException("no active transaction");
    try {
      owner.database().rollback();
    } finally {
      endTransaction();
    }
  }

  /** Rolls back an open transaction and closes the session. Must run on the owning thread. */
  void close() {
    checkUsable();
    try {
      if (inTransaction)
        owner.database().rollback();
    } finally {
      endTransaction();
      closed = true;
      owner.removeSession(this);
    }
  }

  /** Called by the database on close; never touches the transaction. */
  void markClosed() {
    closed = true;
  }

  private void endTransaction() {
    inTransaction = false;
    owner.threadOwners().remove(thread, this);
    epoch++;
  }
}
