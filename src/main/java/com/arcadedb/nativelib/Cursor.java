package com.arcadedb.nativelib;

import com.arcadedb.query.sql.executor.Result;
import com.arcadedb.query.sql.executor.ResultSet;

import java.util.Iterator;
import java.util.List;

/** A forward-only cursor over statement results; each row, or batch of encoded rows, lives in its own {@link RowScope}. */
final class Cursor {
  /** A batch ends after the row that reaches this many encoded bytes; part of the contract in include/arcadedb.h. */
  static final int BATCH_BYTES = 16 * 1024 * 1024;

  private final Session           session;
  private final ResultSet         lazy;
  private final Iterator<Result>  drained;
  private final long              epoch;
  private RowScope                current;
  // the failure of a row that came after the rows of the last batch: the next fetch reports it
  private Throwable               pending;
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
    startFetch();
    final Result row = fetch();
    if (row == null)
      return 0;
    final RowScope scope = new RowScope();
    current = scope;
    return scope.mint(row);
  }

  RowBatch nextRows(final int maxRows) {
    return nextRows(maxRows, BATCH_BYTES);
  }

  /**
   * Releases the previous row or batch and encodes up to {@code maxRows} rows, stopping early after the row that reaches
   * {@code maxBytes}; 0 rows means the end. When a row fails after others were encoded, those are returned and the
   * next fetch reports the failure.
   */
  RowBatch nextRows(final int maxRows, final int maxBytes) {
    if (maxRows <= 0)
      throw new ArgumentException("max_rows must be at least 1");
    startFetch();
    final RowScope scope = new RowScope();
    current = scope;
    final RowEncoder encoder = new RowEncoder(scope);
    try {
      while (encoder.rows() < maxRows && encoder.length() < maxBytes) {
        final Result row = fetch();
        if (row == null)
          break;
        encoder.add(row);
      }
    } catch (final Throwable t) {
      if (encoder.rows() == 0)
        throw t;
      pending = t;
    }
    return encoder.toBatch();
  }

  /** Runs {@code release} when the current row or batch is released. */
  void onRelease(final Runnable release) {
    final RowScope scope = current;
    if (scope == null)
      throw new ArgumentException("result has no current rows");
    scope.onRelease(release);
  }

  /** Checks the cursor may fetch, releases what the last fetch returned and reports a failure it left behind. */
  private void startFetch() {
    if (closed)
      throw new ArgumentException("cursor is closed");
    session.checkUsable();
    session.checkNoForeignTransaction();
    if (session.epoch() != epoch)
      throw new ArgumentException("result outlived its transaction");
    releaseCurrent();
    final Throwable failure = pending;
    pending = null;
    if (failure instanceof Error e)
      throw e;
    if (failure != null)
      throw (RuntimeException) failure;
  }

  private Result fetch() {
    if (lazy != null)
      return lazy.hasNext() ? lazy.next() : null;
    return drained.hasNext() ? drained.next() : null;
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
