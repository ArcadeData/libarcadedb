package com.arcadedb.nativelib;

import com.arcadedb.query.sql.executor.Result;
import com.arcadedb.query.sql.executor.ResultSet;

import java.util.Iterator;
import java.util.List;

/** A forward-only cursor over statement results; each row lives in its own {@link RowScope}. */
final class Cursor {
  private final Session           session;
  private final ResultSet         lazy;
  private final Iterator<Result>  drained;
  private final long              epoch;
  private RowScope                current;
  private volatile boolean        closed;
  private volatile long           handle;

  Cursor(final Session session, final ResultSet lazy) {
    this.session = session;
    this.lazy = lazy;
    this.drained = null;
    this.epoch = session.epoch();
  }

  Cursor(final Session session, final List<Result> rows) {
    this.session = session;
    this.lazy = null;
    this.drained = rows.iterator();
    this.epoch = session.epoch();
  }

  void setHandle(final long handle) {
    this.handle = handle;
  }

  /** Releases the previous row and returns the next one minted into a fresh scope, or 0 at the end. */
  long next() {
    if (closed)
      throw new ArgumentException("cursor is closed");
    session.checkUsable();
    session.checkNoForeignTransaction();
    if (session.epoch() != epoch)
      throw new ArgumentException("result outlived its transaction");
    releaseCurrent();
    final Result row;
    if (lazy != null)
      row = lazy.hasNext() ? lazy.next() : null;
    else
      row = drained.hasNext() ? drained.next() : null;
    if (row == null)
      return 0;
    final RowScope scope = new RowScope();
    current = scope;
    return scope.mint(row);
  }

  /** Fails unless the caller is the session's thread; a cursor of a closed session or database may be closed anywhere. */
  void checkCloseThread() {
    session.checkOwnerThread();
  }

  /** Releases the current row, closes the engine result set and untracks the cursor. Idempotent. */
  void close() {
    if (closed)
      return;
    closed = true;
    session.untrack(this);
    try {
      releaseCurrent();
    } finally {
      if (lazy != null)
        lazy.close();
    }
  }

  /** Closes the cursor and drops its handle from the table, if still there. */
  void closeAndReleaseHandle() {
    try {
      close();
    } finally {
      final long h = handle;
      if (h != 0)
        try {
          Handles.remove(h, Cursor.class);
        } catch (final ArgumentException ignored) {
          // already released
        }
    }
  }

  private void releaseCurrent() {
    final RowScope scope = current;
    current = null;
    if (scope != null)
      scope.release();
  }
}
