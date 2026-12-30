package com.arcadedb.nativelib;

import com.arcadedb.database.RID;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typed query parameters: a root map with nested list and map children, each addressable by handle. */
final class Params {
  private final Params             root;
  private final List<Object>       list;
  private final Map<String, Object> map;
  private final List<Long>         childHandles;

  private Params(final Params root, final boolean isList) {
    this.root = root;
    this.list = isList ? new ArrayList<>() : null;
    this.map = isList ? null : new LinkedHashMap<>();
    this.childHandles = root == null ? new ArrayList<>() : null;
  }

  static long newRoot() {
    return Handles.register(new Params(null, false));
  }

  static void free(final long handle) {
    final Params p = Handles.get(handle, Params.class);
    if (p.root != null)
      throw new ArgumentException("only a root params handle can be freed");
    Handles.remove(handle, Params.class);
    for (final long child : p.childHandles)
      try {
        Handles.remove(child, Params.class);
      } catch (final ArgumentException ignored) {
        // already gone
      }
  }

  static Params of(final long handle) {
    return Handles.get(handle, Params.class);
  }

  /** Engine-ready arguments, root only. */
  Map<String, Object> toArgs() {
    if (root != null)
      throw new ArgumentException("toArgs needs a root params handle");
    return convertMap(map);
  }

  void put(final String name, final Object value) {
    if (list != null) {
      if (name != null)
        throw new ArgumentException("a list element takes no name");
      list.add(value);
    } else {
      if (name == null)
        throw new ArgumentException("a map entry needs a name");
      map.put(name, value);
    }
  }

  long putChild(final String name, final boolean isList) {
    final Params child = new Params(root == null ? this : root, isList);
    put(name, child);
    final long handle = Handles.register(child);
    (root == null ? this : root).childHandles.add(handle);
    return handle;
  }

  static BigDecimal decimal(final String text) {
    if (text == null)
      throw new ArgumentException("decimal text is null");
    try {
      return new BigDecimal(text);
    } catch (final NumberFormatException e) {
      throw new ArgumentException("malformed decimal: " + text);
    }
  }

  static LocalDate date(final int y, final int m, final int d) {
    try {
      return LocalDate.of(y, m, d);
    } catch (final DateTimeException e) {
      throw new ArgumentException("invalid date: " + e.getMessage());
    }
  }

  static Object dateTime(final long epochSeconds, final int nanos, final int offsetSeconds, final boolean hasOffset,
      final String zoneId) {
    try {
      // Instant.ofEpochSecond treats nanos as an adjustment and can silently change the second.
      ChronoField.NANO_OF_SECOND.checkValidValue(nanos);
      if (!hasOffset)
        return LocalDateTime.ofEpochSecond(epochSeconds, nanos, ZoneOffset.UTC);
      final Instant instant = Instant.ofEpochSecond(epochSeconds, nanos);
      if (zoneId != null)
        return ZonedDateTime.ofInstant(instant, ZoneId.of(zoneId));
      return OffsetDateTime.ofInstant(instant, ZoneOffset.ofTotalSeconds(offsetSeconds));
    } catch (final DateTimeException e) {
      throw new ArgumentException("invalid date-time: " + e.getMessage());
    }
  }

  static RID rid(final int bucket, final long position) {
    return new RID(bucket, position);
  }

  private static Object convert(final Object o) {
    if (o instanceof Params p)
      return p.list != null ? convertList(p.list) : convertMap(p.map);
    return o;
  }

  private static Map<String, Object> convertMap(final Map<String, Object> src) {
    final Map<String, Object> out = new LinkedHashMap<>();
    for (final Map.Entry<String, Object> e : src.entrySet())
      out.put(e.getKey(), convert(e.getValue()));
    return out;
  }

  private static List<Object> convertList(final List<Object> src) {
    final List<Object> out = new ArrayList<>(src.size());
    for (final Object o : src)
      out.add(convert(o));
    return out;
  }
}
