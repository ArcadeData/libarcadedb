// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Two independent readers of a value that give the same tree: {@link #decode} reads the rows encoding of
 * include/arcadedb.h from a buffer, {@link #walk} uses the value accessors. Every node is a list that starts with the kind.
 */
final class RowDecoder {
  private final ByteBuffer   in;
  private final List<String> names = new ArrayList<>();

  private RowDecoder(final RowBatch batch) {
    in = ByteBuffer.wrap(batch.bytes(), 0, batch.length()).order(ByteOrder.LITTLE_ENDIAN);
  }

  static List<Object> decode(final RowBatch batch) {
    final RowDecoder d = new RowDecoder(batch);
    final List<Object> rows = new ArrayList<>();
    for (int i = 0; i < batch.rows(); i++)
      rows.add(d.value());
    if (d.in.hasRemaining())
      throw new AssertionError(d.in.remaining() + " bytes left after the last row");
    return rows;
  }

  private byte[] bytes() {
    final byte[] b = new byte[in.getInt()];
    in.get(b);
    return b;
  }

  private String text() {
    return new String(bytes(), StandardCharsets.UTF_8);
  }

  private String name() {
    final int id = in.getInt();
    if (id == names.size())
      names.add(text());
    return names.get(id);
  }

  private String rid() {
    return "#" + in.getInt() + ":" + in.getLong();
  }

  private List<Object> value() {
    final int kind = in.get();
    final List<Object> node = new ArrayList<>(List.of(kind));
    switch (kind) {
    case 0 -> {
    }
    case 1 -> node.add(in.get() != 0);
    case 2 -> node.add(in.getLong());
    case 3 -> node.add(in.getDouble());
    case 4, 5, 16 -> node.add(text());
    case 6 -> node.add(Arrays.toString(bytes()));
    case 7 -> node.addAll(List.of(in.getInt(), (int) in.get(), (int) in.get()));
    case 8 -> {
      node.addAll(List.of(in.getLong(), in.getInt(), in.get() != 0, in.getInt()));
      node.add(text());
    }
    case 9 -> node.addAll(List.of(in.getLong(), in.get() != 0, in.getInt()));
    case 10 -> node.addAll(List.of(in.getLong(), (long) in.getInt()));
    case 11 -> node.add(rid());
    case 12 -> {
      final int recordKind = in.get();
      node.add(recordKind);
      node.add(name());
      node.add(rid());
      if (recordKind == 2) {
        node.add(rid());
        node.add(rid());
      }
      entries(node);
    }
    case 13 -> {
      final int n = in.getInt();
      for (int i = 0; i < n; i++)
        node.add(value());
    }
    case 14 -> entries(node);
    case 15 -> {
      final int n = in.getInt();
      for (int i = 0; i < n; i++)
        node.add(in.getFloat());
    }
    default -> throw new AssertionError("unknown kind " + kind);
    }
    return node;
  }

  private void entries(final List<Object> node) {
    final int n = in.getInt();
    for (int i = 0; i < n; i++) {
      node.add(name());
      node.add(value());
    }
  }

  static List<Object> walk(final long v) {
    final int kind = NativeLibApi.valueKind(v);
    final List<Object> node = new ArrayList<>(List.of(kind));
    switch (kind) {
    case 0 -> {
    }
    case 1 -> node.add(NativeLibApi.valueBool(v));
    case 2 -> node.add(NativeLibApi.valueInt(v));
    case 3 -> node.add(NativeLibApi.valueFloat(v));
    case 4, 5, 16 -> node.add(new String(NativeLibApi.valueUtf8(v), StandardCharsets.UTF_8));
    case 6 -> node.add(Arrays.toString(NativeLibApi.valueBytes(v)));
    case 7 -> {
      for (final int part : NativeLibApi.valueDate(v))
        node.add(part);
    }
    case 8 -> {
      final DateTimeParts p = NativeLibApi.valueDateTime(v);
      node.addAll(List.of(p.epochSeconds(), p.nanos(), p.hasOffset(), p.offsetSeconds(), p.zoneId() == null ? "" : p.zoneId()));
    }
    case 9 -> {
      final TimeParts p = NativeLibApi.valueTime(v);
      node.addAll(List.of(p.nanosOfDay(), p.hasOffset(), p.offsetSeconds()));
    }
    case 10 -> {
      for (final long part : NativeLibApi.valueDuration(v))
        node.add(part);
    }
    case 11 -> node.add(NativeLibApi.valueRid(v).toString());
    case 12 -> {
      node.addAll(List.of(NativeLibApi.recordKind(v), NativeLibApi.recordType(v), NativeLibApi.valueRid(v).toString()));
      if (NativeLibApi.recordKind(v) == 2) {
        node.add(NativeLibApi.edgeOut(v).toString());
        node.add(NativeLibApi.edgeIn(v).toString());
      }
      walkEntries(node, NativeLibApi.recordProperties(v));
    }
    case 13 -> {
      for (int i = 0; i < NativeLibApi.listLen(v); i++)
        node.add(walk(NativeLibApi.listGet(v, i)));
    }
    case 14 -> walkEntries(node, v);
    case 15 -> {
      for (final float f : NativeLibApi.vectorData(v))
        node.add(f);
    }
    default -> throw new AssertionError("unknown kind " + kind);
    }
    return node;
  }

  private static void walkEntries(final List<Object> node, final long map) {
    for (int i = 0; i < NativeLibApi.mapLen(map); i++) {
      node.add(new String(NativeLibApi.mapKey(map, i), StandardCharsets.UTF_8));
      node.add(walk(NativeLibApi.mapValue(map, i)));
    }
  }
}
