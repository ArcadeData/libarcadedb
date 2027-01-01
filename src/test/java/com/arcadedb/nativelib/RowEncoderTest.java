// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib;

import com.arcadedb.database.Database;
import com.arcadedb.database.RID;
import com.arcadedb.graph.Edge;
import com.arcadedb.graph.MutableVertex;
import com.arcadedb.query.sql.executor.ResultInternal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RowEncoderTest {
  @AfterEach
  void tearDown() {
    NativeLibApi.shutdown();
  }

  private static RowBatch encode(final Object... rows) {
    final RowEncoder encoder = new RowEncoder(new RowScope());
    for (final Object row : rows)
      encoder.add(row);
    return encoder.toBatch();
  }

  private static void assertSameAsAccessors(final Object... rows) {
    final List<Object> walked = Arrays.stream(rows).map(r -> (Object) RowDecoder.walk(new RowScope().mint(r))).toList();
    assertThat(RowDecoder.decode(encode(rows))).isEqualTo(walked);
  }

  @Test
  void everyKindDecodesToWhatTheAccessorsReturn() {
    final LocalDateTime ldt = LocalDateTime.of(1960, 11, 13, 10, 0, 0, 5);
    assertSameAsAccessors(null, true, false,//
        (byte) -7, (short) 7, 7, Long.MIN_VALUE, Long.MAX_VALUE,//
        1.5f, -0.0, Double.NaN, Double.NEGATIVE_INFINITY,//
        new BigDecimal("1.10"), new BigDecimal("1E+3"), new BigInteger("123456789012345678901234567890"),//
        "", "a\u0000é漢😀", 'c', ZoneOffset.UTC,//
        new byte[0], new byte[] { 1, 0, -1 },//
        LocalDate.of(1990, 5, 17), LocalDate.of(-44, 3, 15),//
        ldt, OffsetDateTime.of(ldt, ZoneOffset.ofHours(-2)), ZonedDateTime.of(ldt, ZoneId.of("Europe/Rome")), Instant.ofEpochSecond(-1, 7),
        new Date(1500),//
        LocalTime.of(1, 2, 3, 4), OffsetTime.of(LocalTime.of(23, 2, 3), ZoneOffset.ofHours(-1)),//
        Duration.ofSeconds(-90061, 7), new RID(3, 1L << 40),//
        new float[0], new float[] { 0.5f, -1f, Float.NaN },//
        List.of(), new int[] { 1, 2 }, new double[] { 0.5 }, new Object[] { "x", null }, Map.of());
  }

  @Test
  void nestedValuesKeepKindsAndOrder() {
    final Map<String, Object> inner = new LinkedHashMap<>();
    inner.put("z", LocalDate.of(2000, 1, 1));
    inner.put("", null);
    inner.put("k\u0000é", List.of(List.of(1, "x"), Map.of("z", new float[] { 1f })));
    assertSameAsAccessors(Map.of("l", Arrays.asList(inner, null, inner)));
  }

  @Test
  void rowsWithDifferentColumnsShareTheNameTable() {
    final Object[] rows = { new ResultInternal(Map.of("alpha", 1)), new ResultInternal(Map.of("beta", 2)),
        new ResultInternal(Map.of("alpha", 3)) };
    assertSameAsAccessors(rows);
    // kind, count, name id, [length + name], kind, int
    assertThat(encode(rows).length()).isEqualTo(3 * (1 + 4 + 4 + 1 + 8) + (4 + 5) + (4 + 4));
  }

  @Test
  void theLayoutIsTheDocumentedOne() {
    final RowBatch batch = encode(Map.of("ab", 258L), "é");
    assertThat(Arrays.copyOf(batch.bytes(), batch.length())).containsExactly(//
        14, 1, 0, 0, 0, 0, 0, 0, 0, 2, 0, 0, 0, 'a', 'b', 2, 2, 1, 0, 0, 0, 0, 0, 0,//
        5, 2, 0, 0, 0, 0xC3, 0xA9);
  }

  @Test
  void recordsCarryTypeRidEdgeEndsAndProperties(@TempDir final Path dir) {
    final long dbh = NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
    final Database db = Handles.get(NativeLibApi.openSession(dbh), Session.class).database();
    db.getSchema().createVertexType("Person");
    db.getSchema().createEdgeType("Knows");
    db.getSchema().createDocumentType("Note");
    final Object[] rows = new Object[4];
    db.transaction(() -> {
      final MutableVertex a = db.newVertex("Person").set("name", "Ann").save();
      final MutableVertex b = db.newVertex("Person").set("name", "Bob").set("friend", a.getIdentity()).save();
      final Edge e = a.newEdge("Knows", b, "since", 2020).save();
      rows[0] = a;
      rows[1] = e;
      rows[2] = db.newDocument("Note").set("nested", Map.of("x", List.of(1))).save();
      rows[3] = Map.of("b", b, "path", List.of(a, e, b));
    });
    assertSameAsAccessors(rows);
  }

  @Test
  void aFailedRowLeavesNothingBehind() {
    final Object broken = new Object() {
      @Override
      public String toString() {
        throw new IllegalStateException("no text form");
      }
    };
    final Map<String, Object> bad = new LinkedHashMap<>();
    bad.put("first", 1);
    bad.put("lost", 2);
    bad.put("broken", broken);
    final RowEncoder encoder = new RowEncoder(new RowScope());
    encoder.add(Map.of("first", 1));
    assertThatThrownBy(() -> encoder.add(bad)).isInstanceOf(IllegalStateException.class);
    encoder.add(Map.of("lost", 3));
    final List<Object> expected = List.of(List.of(14, "first", List.of(2, 1L)), List.of(14, "lost", List.of(2, 3L)));
    assertThat(RowDecoder.decode(encoder.toBatch())).isEqualTo(expected);
  }

  @Test
  void largeValuesGrowTheBuffer() {
    assertSameAsAccessors("x".repeat(100_000), new float[50_000], Collections.nCopies(20_000, 1));
  }
}
