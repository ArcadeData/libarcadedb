package com.arcadedb.nativelib;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Table mapping opaque uint64 handles to live objects. Handle 0 means none. */
public final class Handles {
  private static final AtomicLong                    NEXT  = new AtomicLong(1);
  private static final ConcurrentHashMap<Long, Object> TABLE = new ConcurrentHashMap<>();

  private Handles() {
  }

  public static long register(final Object o) {
    final long id = NEXT.getAndIncrement();
    TABLE.put(id, o);
    return id;
  }

  public static <T> T get(final long handle, final Class<T> type) {
    return cast(handle, type, handle == 0 ? null : TABLE.get(handle));
  }

  public static <T> T remove(final long handle, final Class<T> type) {
    if (handle == 0)
      throw invalid(type);
    final Object o = TABLE.get(handle);
    if (!type.isInstance(o))
      throw invalid(type);
    // remove only if still the same object, so a racing double close succeeds once
    if (!TABLE.remove(handle, o))
      throw invalid(type);
    return type.cast(o);
  }

  public static void clear() {
    TABLE.clear();
  }

  private static <T> T cast(final long handle, final Class<T> type, final Object o) {
    if (!type.isInstance(o))
      throw invalid(type);
    return type.cast(o);
  }

  private static ArgumentException invalid(final Class<?> type) {
    return new ArgumentException("invalid " + type.getSimpleName() + " handle");
  }
}
