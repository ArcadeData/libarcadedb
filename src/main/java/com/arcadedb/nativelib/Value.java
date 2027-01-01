package com.arcadedb.nativelib;

import com.arcadedb.database.Binary;
import com.arcadedb.database.Document;
import com.arcadedb.database.RID;
import com.arcadedb.graph.Edge;
import com.arcadedb.graph.Vertex;
import com.arcadedb.query.sql.executor.Result;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/** A value bound to the row scope that minted it; every access checks the scope is still alive and the caller is its thread. */
final class Value {
  private final Object      raw;
  private final RowScope    scope;
  private final ValueKind   kind;
  private Object[]          items;
  private String[]          keys;
  private Map<String, Object> map;

  Value(final Object rawValue, final RowScope scope) {
    this.raw = rawValue instanceof Result r && r.isElement() ? r.getElement().get() : rawValue;
    this.scope = scope;
    this.kind = ValueKind.of(this.raw);
  }

  ValueKind kind() {
    check();
    return kind;
  }

  RowScope scope() {
    check();
    return scope;
  }

  private void check() {
    if (!scope.isAlive())
      throw new ArgumentException("value handle outlived its row");
    scope.checkThread();
  }

  private Object expect(final ValueKind expected) {
    check();
    if (kind != expected)
      throw new ArgumentException("value is " + kind + ", not " + expected);
    return raw;
  }

  boolean asBool() {
    return (Boolean) expect(ValueKind.BOOL);
  }

  long asInt() {
    return ((Number) expect(ValueKind.INT)).longValue();
  }

  double asFloat() {
    return ((Number) expect(ValueKind.FLOAT)).doubleValue();
  }

  byte[] asUtf8() {
    check();
    final String s = switch (kind) {
      case STRING, OTHER -> raw.toString();
      case DECIMAL -> raw instanceof BigDecimal bd ? bd.toPlainString() : raw.toString();
      default -> throw new ArgumentException("value is " + kind + ", not STRING, DECIMAL or OTHER");
    };
    return s.getBytes(StandardCharsets.UTF_8);
  }

  byte[] asBytes() {
    final Object o = expect(ValueKind.BYTES);
    return o instanceof Binary b ? b.toByteArray() : ((byte[]) o).clone();
  }

  int[] asDate() {
    final LocalDate d = (LocalDate) expect(ValueKind.DATE);
    return new int[] { d.getYear(), d.getMonthValue(), d.getDayOfMonth() };
  }

  DateTimeParts asDateTime() {
    final Object o = expect(ValueKind.DATETIME);
    if (o instanceof LocalDateTime l)
      return new DateTimeParts(l.toEpochSecond(ZoneOffset.UTC), l.getNano(), 0, false, null);
    if (o instanceof OffsetDateTime d)
      return new DateTimeParts(d.toEpochSecond(), d.getNano(), d.getOffset().getTotalSeconds(), true, null);
    if (o instanceof ZonedDateTime z)
      return new DateTimeParts(z.toEpochSecond(), z.getNano(), z.getOffset().getTotalSeconds(), true, z.getZone().getId());
    if (o instanceof Instant i)
      return new DateTimeParts(i.getEpochSecond(), i.getNano(), 0, true, null);
    final Instant i = ((Date) o).toInstant();
    return new DateTimeParts(i.getEpochSecond(), i.getNano(), 0, true, null);
  }

  TimeParts asTime() {
    final Object o = expect(ValueKind.TIME);
    if (o instanceof LocalTime t)
      return new TimeParts(t.toNanoOfDay(), 0, false);
    final OffsetTime t = (OffsetTime) o;
    return new TimeParts(t.toLocalTime().toNanoOfDay(), t.getOffset().getTotalSeconds(), true);
  }

  long[] asDuration() {
    final Duration d = (Duration) expect(ValueKind.DURATION);
    return new long[] { d.getSeconds(), d.getNano() };
  }

  RID asRid() {
    check();
    if (kind == ValueKind.RID)
      return (RID) raw;
    if (kind == ValueKind.RECORD)
      return ((Document) raw).getIdentity();
    throw new ArgumentException("value is " + kind + ", not RID or RECORD");
  }

  private Document record() {
    return (Document) expect(ValueKind.RECORD);
  }

  String recordType() {
    return record().getTypeName();
  }

  int recordKind() {
    final Document d = record();
    if (d instanceof Edge)
      return ValueKind.RECORD_EDGE;
    return d instanceof Vertex ? ValueKind.RECORD_VERTEX : ValueKind.RECORD_DOCUMENT;
  }

  /** The properties as a map, without a handle. */
  Map<String, Object> rawProperties() {
    return record().toMap(false);
  }

  long recordProperties() {
    return scope.mint(rawProperties());
  }

  RID edgeOut() {
    if (record() instanceof Edge e)
      return e.getOut();
    throw new ArgumentException("record is not an edge");
  }

  RID edgeIn() {
    if (record() instanceof Edge e)
      return e.getIn();
    throw new ArgumentException("record is not an edge");
  }

  /** The raw list elements, without handles; not to be modified. */
  Object[] items() {
    final Object o = expect(ValueKind.LIST);
    if (items == null) {
      if (o instanceof Object[] a)
        items = a;
      else if (o instanceof Collection<?> c)
        items = c.toArray();
      else {
        final int n = Array.getLength(o);
        final Object[] r = new Object[n];
        for (int i = 0; i < n; i++)
          r[i] = Array.get(o, i);
        items = r;
      }
    }
    return items;
  }

  int listLen() {
    return items().length;
  }

  long listGet(final int i) {
    final Object[] a = items();
    if (i < 0 || i >= a.length)
      throw new ArgumentException("list index out of range: " + i);
    return scope.mint(a[i]);
  }

  private void entries() {
    final Object o = expect(ValueKind.MAP);
    if (map != null)
      return;
    final Map<String, Object> m = new LinkedHashMap<>();
    if (o instanceof Map<?, ?> src)
      for (final Map.Entry<?, ?> e : src.entrySet())
        m.put(String.valueOf(e.getKey()), e.getValue());
    else if (o instanceof Result r)
      for (final String name : r.getPropertyNames())
        m.put(name, r.getProperty(name));
    else {
      final Document d = (Document) o;
      for (final String name : d.getPropertyNames())
        m.put(name, d.get(name));
    }
    keys = m.keySet().toArray(new String[0]);
    map = m;
  }

  int mapLen() {
    entries();
    return keys.length;
  }

  private void checkIndex(final int i) {
    if (i < 0 || i >= keys.length)
      throw new ArgumentException("map index out of range: " + i);
  }

  String rawKey(final int i) {
    entries();
    checkIndex(i);
    return keys[i];
  }

  byte[] mapKey(final int i) {
    return rawKey(i).getBytes(StandardCharsets.UTF_8);
  }

  /** The raw value of entry i, without a handle. */
  Object rawValue(final int i) {
    final String key = rawKey(i); // fills map
    return map.get(key);
  }

  long mapValue(final int i) {
    return scope.mint(rawValue(i));
  }

  long mapGet(final String key) {
    entries();
    if (key == null || !map.containsKey(key))
      return 0;
    return scope.mint(map.get(key));
  }

  int vectorDim() {
    return ((float[]) expect(ValueKind.VECTOR)).length;
  }

  float[] vectorData() {
    return ((float[]) expect(ValueKind.VECTOR)).clone();
  }

  void attachNative(final Runnable release) {
    check();
    scope.onRelease(release);
  }
}
