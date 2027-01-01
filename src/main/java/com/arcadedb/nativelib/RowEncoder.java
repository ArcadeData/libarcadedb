// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib;

import com.arcadedb.database.RID;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Encodes rows into one buffer, in the layout include/arcadedb.h documents under ROWS ENCODING. Every value is read
 * through {@link Value}, so a batch holds exactly what the value accessors return.
 */
final class RowEncoder {
  /** Largest array the VM is sure to allocate. */
  private static final int MAX_CAPACITY = Integer.MAX_VALUE - 8;

  private final RowScope             scope;
  private final Map<String, Integer> names = new HashMap<>();
  private ByteBuffer                 out   = allocate(8192);
  private int                        rows;

  RowEncoder(final RowScope scope) {
    this.scope = scope;
  }

  private static ByteBuffer allocate(final int capacity) {
    return ByteBuffer.allocate(capacity).order(ByteOrder.LITTLE_ENDIAN);
  }

  /** Appends one row. When it fails, the buffer is as if the row had never been added. */
  void add(final Object row) {
    final int start = out.position();
    final int knownNames = names.size();
    boolean done = false;
    try {
      value(row);
      rows++;
      done = true;
    } finally {
      if (!done) {
        out.position(start);
        names.values().removeIf(id -> id >= knownNames);
      }
    }
  }

  int rows() {
    return rows;
  }

  int length() {
    return out.position();
  }

  RowBatch toBatch() {
    return new RowBatch(out.array(), out.position(), rows);
  }

  private ByteBuffer room(final int bytes) {
    if (out.remaining() < bytes) {
      final long needed = (long) out.position() + bytes;
      if (needed > MAX_CAPACITY)
        throw new IllegalStateException("row is too large to encode in one buffer");
      final ByteBuffer larger = allocate((int) Math.min(MAX_CAPACITY, Math.max(needed, 2L * out.capacity())));
      larger.put(out.flip());
      out = larger;
    }
    return out;
  }

  private void bytes(final byte[] b) {
    room(Integer.BYTES).putInt(b.length);
    room(b.length).put(b);
  }

  /** The id of a map key or type name in this buffer; its first use carries the text. */
  private void name(final String name) {
    final Integer known = names.get(name);
    if (known != null) {
      room(Integer.BYTES).putInt(known);
      return;
    }
    final int id = names.size();
    names.put(name, id);
    room(Integer.BYTES).putInt(id);
    bytes(name.getBytes(StandardCharsets.UTF_8));
  }

  private void rid(final RID rid) {
    room(Integer.BYTES + Long.BYTES).putInt(rid.getBucketId()).putLong(rid.getPosition());
  }

  private void value(final Object raw) {
    final Value v = new Value(raw, scope);
    final ValueKind kind = v.kind();
    room(1).put((byte) kind.code());
    switch (kind) {
    case NULL -> {
      // the kind says it all
    }
    case BOOL -> room(1).put((byte) (v.asBool() ? 1 : 0));
    case INT -> room(Long.BYTES).putLong(v.asInt());
    case FLOAT -> room(Double.BYTES).putDouble(v.asFloat());
    case DECIMAL, STRING, OTHER -> bytes(v.asUtf8());
    case BYTES -> bytes(v.asBytes());
    case DATE -> {
      final int[] d = v.asDate();
      room(Integer.BYTES + 2).putInt(d[0]).put((byte) d[1]).put((byte) d[2]);
    }
    case DATETIME -> {
      final DateTimeParts p = v.asDateTime();
      room(Long.BYTES + 2 * Integer.BYTES + 1).putLong(p.epochSeconds()).putInt(p.nanos()).put((byte) (p.hasOffset() ? 1 : 0))
          .putInt(p.offsetSeconds());
      bytes(p.zoneId() == null ? new byte[0] : p.zoneId().getBytes(StandardCharsets.UTF_8));
    }
    case TIME -> {
      final TimeParts p = v.asTime();
      room(Long.BYTES + 1 + Integer.BYTES).putLong(p.nanosOfDay()).put((byte) (p.hasOffset() ? 1 : 0)).putInt(p.offsetSeconds());
    }
    case DURATION -> {
      final long[] d = v.asDuration();
      room(Long.BYTES + Integer.BYTES).putLong(d[0]).putInt((int) d[1]);
    }
    case RID -> rid(v.asRid());
    case RECORD -> {
      final int recordKind = v.recordKind();
      room(1).put((byte) recordKind);
      name(v.recordType());
      rid(v.asRid());
      if (recordKind == ValueKind.RECORD_EDGE) {
        rid(v.edgeOut());
        rid(v.edgeIn());
      }
      entries(new Value(v.rawProperties(), scope));
    }
    case LIST -> {
      final Object[] items = v.items();
      room(Integer.BYTES).putInt(items.length);
      for (final Object item : items)
        value(item);
    }
    case MAP -> entries(v);
    case VECTOR -> {
      final float[] f = v.vectorData();
      room(Integer.BYTES).putInt(f.length);
      if (f.length > MAX_CAPACITY / Float.BYTES)
        throw new IllegalStateException("vector is too large to encode in one buffer");
      room(f.length * Float.BYTES).slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(f);
      out.position(out.position() + f.length * Float.BYTES);
    }
    }
  }

  private void entries(final Value map) {
    final int n = map.mapLen();
    room(Integer.BYTES).putInt(n);
    for (int i = 0; i < n; i++) {
      name(map.rawKey(i));
      value(map.rawValue(i));
    }
  }
}
