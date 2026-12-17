package com.arcadedb.nativelib;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Owns the value handles minted for one row and the release hooks attached to them. */
final class RowScope {
  private long[]           handles = new long[8];
  private int              count;
  private List<Runnable>   hooks;
  private volatile boolean alive   = true;
  // a row is minted by Cursor.next, which runs only on the session's own thread
  private final Thread     owner   = Thread.currentThread();

  long mint(final Object raw) {
    final Value value = new Value(raw, this);
    synchronized (this) {
      if (!alive)
        throw new ArgumentException("value handle outlived its row");
      final long handle = Handles.register(value);
      if (count == handles.length)
        handles = Arrays.copyOf(handles, count * 2);
      handles[count++] = handle;
      return handle;
    }
  }

  void onRelease(final Runnable hook) {
    synchronized (this) {
      if (!alive)
        throw new ArgumentException("value handle outlived its row");
      if (hooks == null)
        hooks = new ArrayList<>(2);
      hooks.add(hook);
    }
  }

  boolean isAlive() {
    return alive;
  }

  void checkThread() {
    if (Thread.currentThread() != owner)
      throw new ArgumentException("value used from a thread other than the one that opened its session");
  }

  void release() {
    final long[] toRemove;
    final int n;
    final List<Runnable> toRun;
    synchronized (this) {
      if (!alive)
        return;
      alive = false;
      toRemove = handles;
      n = count;
      toRun = hooks;
      handles = new long[0];
      count = 0;
      hooks = null;
    }
    for (int i = 0; i < n; i++) {
      try {
        Handles.remove(toRemove[i], Value.class);
      } catch (final ArgumentException ignored) {
        // already gone, for example after shutdown
      }
    }
    RuntimeException failure = null;
    if (toRun != null)
      for (final Runnable hook : toRun) {
        try {
          hook.run();
        } catch (final RuntimeException e) {
          if (failure == null)
            failure = e;
          else if (failure != e) // Throwable.addSuppressed rejects self-suppression
            failure.addSuppressed(e);
        }
      }
    if (failure != null)
      throw failure;
  }
}
