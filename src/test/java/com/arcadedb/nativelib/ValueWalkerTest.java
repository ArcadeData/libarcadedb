package com.arcadedb.nativelib;

import com.arcadedb.database.Database;
import com.arcadedb.database.MutableDocument;
import com.arcadedb.database.RID;
import com.arcadedb.graph.Edge;
import com.arcadedb.graph.MutableVertex;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ValueWalkerTest {
  @AfterEach
  void tearDown() {
    NativeLibApi.shutdown();
  }

  private static long mint(final Object raw) {
    return new RowScope().mint(raw);
  }

  @Test
  void scalarsMapToTheirKinds() {
    assertThat(NativeLibApi.valueKind(mint(null))).isEqualTo(0);
    final long b = mint(true);
    assertThat(NativeLibApi.valueKind(b)).isEqualTo(1);
    assertThat(NativeLibApi.valueBool(b)).isTrue();
    for (final Object n : new Object[] { (byte) 7, (short) 7, 7, 7L }) {
      assertThat(NativeLibApi.valueKind(mint(n))).isEqualTo(2);
      assertThat(NativeLibApi.valueInt(mint(n))).isEqualTo(7L);
    }
    assertThat(NativeLibApi.valueInt(mint(Long.MIN_VALUE))).isEqualTo(Long.MIN_VALUE);
    assertThat(NativeLibApi.valueKind(mint(1.5f))).isEqualTo(3);
    assertThat(NativeLibApi.valueFloat(mint(1.5f))).isEqualTo(1.5);
    assertThat(NativeLibApi.valueFloat(mint(Double.NaN))).isNaN();
    assertThat(NativeLibApi.valueFloat(mint(Double.POSITIVE_INFINITY))).isEqualTo(Double.POSITIVE_INFINITY);
    final long dec = mint(new BigDecimal("1.10"));
    assertThat(NativeLibApi.valueKind(dec)).isEqualTo(4);
    assertThat(new String(NativeLibApi.valueUtf8(dec), StandardCharsets.UTF_8)).isEqualTo("1.10");
    final long s = mint("hello");
    assertThat(NativeLibApi.valueKind(s)).isEqualTo(5);
    assertThat(new String(NativeLibApi.valueUtf8(s), StandardCharsets.UTF_8)).isEqualTo("hello");
    final long by = mint(new byte[] { 1, 0, -1 });
    assertThat(NativeLibApi.valueKind(by)).isEqualTo(6);
    assertThat(NativeLibApi.valueBytes(by)).containsExactly(1, 0, -1);
  }

  @Test
  void utf8AndNulRoundTripByLength() {
    final String text = "a\u0000é漢";
    final byte[] utf8 = NativeLibApi.valueUtf8(mint(text));
    assertThat(utf8).isEqualTo(text.getBytes(StandardCharsets.UTF_8)).hasSize(7);
  }

  @Test
  void temporalsAreLossless() {
    assertThat(NativeLibApi.valueDate(mint(LocalDate.of(1990, 5, 17)))).containsExactly(1990, 5, 17);

    final LocalDateTime ldt = LocalDateTime.of(2026, 11, 13, 10, 0, 0, 5);
    final long l = mint(ldt);
    assertThat(NativeLibApi.valueKind(l)).isEqualTo(8);
    final DateTimeParts lp = NativeLibApi.valueDateTime(l);
    assertThat(lp.hasOffset()).isFalse();
    assertThat(lp.epochSeconds()).isEqualTo(ldt.toEpochSecond(ZoneOffset.UTC));
    assertThat(lp.nanos()).isEqualTo(5);
    assertThat(lp.zoneId()).isNull();

    final DateTimeParts op = NativeLibApi.valueDateTime(mint(OffsetDateTime.of(ldt, ZoneOffset.ofHours(2))));
    assertThat(op.offsetSeconds()).isEqualTo(7200);
    assertThat(op.hasOffset()).isTrue();
    assertThat(op.zoneId()).isNull();

    final DateTimeParts zp = NativeLibApi.valueDateTime(mint(ZonedDateTime.of(ldt, ZoneId.of("Europe/Rome"))));
    assertThat(zp.zoneId()).isEqualTo("Europe/Rome");
    assertThat(zp.hasOffset()).isTrue();

    final DateTimeParts dp = NativeLibApi.valueDateTime(mint(new Date(1500)));
    assertThat(dp.epochSeconds()).isEqualTo(1);
    assertThat(dp.nanos()).isEqualTo(500_000_000);
    assertThat(dp.hasOffset()).isTrue();
    assertThat(dp.offsetSeconds()).isZero();

    final TimeParts tp = NativeLibApi.valueTime(mint(LocalTime.of(1, 2, 3)));
    assertThat(tp.nanosOfDay()).isEqualTo(LocalTime.of(1, 2, 3).toNanoOfDay());
    assertThat(tp.hasOffset()).isFalse();
    final TimeParts otp = NativeLibApi.valueTime(mint(OffsetTime.of(LocalTime.of(1, 2, 3), ZoneOffset.ofHours(-1))));
    assertThat(otp.offsetSeconds()).isEqualTo(-3600);
    assertThat(otp.hasOffset()).isTrue();

    final long d = mint(Duration.ofSeconds(90061, 7));
    assertThat(NativeLibApi.valueKind(d)).isEqualTo(10);
    assertThat(NativeLibApi.valueDuration(d)).containsExactly(90061L, 7L);
  }

  @Test
  void nestedTemporalStaysTyped() {
    final long root = mint(Map.of("l", List.of(Map.of("d", LocalDate.of(2000, 1, 1)))));
    assertThat(NativeLibApi.valueKind(root)).isEqualTo(14);
    final long list = NativeLibApi.mapGet(root, "l");
    assertThat(NativeLibApi.valueKind(list)).isEqualTo(13);
    final long inner = NativeLibApi.listGet(list, 0);
    final long d = NativeLibApi.mapValue(inner, 0);
    assertThat(NativeLibApi.valueKind(d)).isEqualTo(7);
    assertThat(NativeLibApi.valueDate(d)).containsExactly(2000, 1, 1);
    assertThat(new String(NativeLibApi.mapKey(inner, 0), StandardCharsets.UTF_8)).isEqualTo("d");
    assertThat(NativeLibApi.mapGet(root, "missing")).isZero();
  }

  @Test
  void wrongKindIsArgumentError() {
    final long s = mint("x");
    assertThatThrownBy(() -> NativeLibApi.valueInt(s)).isInstanceOf(ArgumentException.class);
    final long list = mint(List.of(1));
    assertThatThrownBy(() -> NativeLibApi.listGet(list, 1)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.listGet(list, -1)).isInstanceOf(ArgumentException.class);
    final long map = mint(Map.of("a", 1));
    assertThatThrownBy(() -> NativeLibApi.mapValue(map, 1)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.mapKey(map, 1)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.valueKind(0)).isInstanceOf(ArgumentException.class);
  }

  @Test
  void recordsExposeTypeKindRidAndProperties(@TempDir final Path dir) {
    final long dbh = NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE);
    final Database db = Handles.get(NativeLibApi.openSession(dbh), Session.class).database();
    db.getSchema().createVertexType("Person");
    db.getSchema().createEdgeType("LivesIn");
    db.getSchema().createVertexType("City");
    db.getSchema().createDocumentType("Note");
    final MutableVertex[] vs = new MutableVertex[2];
    final Edge[] edge = new com.arcadedb.graph.Edge[1];
    final MutableDocument[] note = new MutableDocument[1];
    db.transaction(() -> {
      vs[0] = db.newVertex("Person").set("name", "Ann").save();
      vs[1] = db.newVertex("City").set("name", "Rome").save();
      edge[0] = vs[0].newEdge("LivesIn", vs[1]).save();
      note[0] = db.newDocument("Note").set("name", "n1").save();
    });

    final long v = mint(vs[0]);
    assertThat(NativeLibApi.valueKind(v)).isEqualTo(12);
    assertThat(NativeLibApi.recordKind(v)).isEqualTo(1);
    assertThat(NativeLibApi.recordType(v)).isEqualTo("Person");
    assertThat(NativeLibApi.valueRid(v)).isEqualTo(vs[0].getIdentity());
    final long props = NativeLibApi.recordProperties(v);
    assertThat(NativeLibApi.valueKind(props)).isEqualTo(14);
    final long name = NativeLibApi.mapGet(props, "name");
    assertThat(new String(NativeLibApi.valueUtf8(name), StandardCharsets.UTF_8)).isEqualTo("Ann");

    final long e = mint(edge[0]);
    assertThat(NativeLibApi.valueKind(e)).isEqualTo(12);
    assertThat(NativeLibApi.recordKind(e)).isEqualTo(2);
    assertThat(NativeLibApi.recordType(e)).isEqualTo("LivesIn");
    final RID out = NativeLibApi.edgeOut(e);
    assertThat(out).isEqualTo(vs[0].getIdentity());
    assertThat(NativeLibApi.edgeIn(e)).isEqualTo(vs[1].getIdentity());
    assertThatThrownBy(() -> NativeLibApi.edgeOut(v)).isInstanceOf(ArgumentException.class);

    final long d = mint(note[0]);
    assertThat(NativeLibApi.recordKind(d)).isEqualTo(0);
    assertThat(NativeLibApi.recordType(d)).isEqualTo("Note");
    assertThat(NativeLibApi.valueRid(d)).isEqualTo(note[0].getIdentity());

    final long ridValue = mint(vs[0].getIdentity());
    assertThat(NativeLibApi.valueKind(ridValue)).isEqualTo(11);
    assertThat(NativeLibApi.valueRid(ridValue)).isEqualTo(vs[0].getIdentity());
  }

  @Test
  void vectorIsCopiedExactly() {
    final float[] data = { 0.5f, -1f, 3.25f };
    final long v = mint(data);
    assertThat(NativeLibApi.valueKind(v)).isEqualTo(15);
    assertThat(NativeLibApi.vectorDim(v)).isEqualTo(3);
    final float[] copy = NativeLibApi.vectorData(v);
    assertThat(copy).containsExactly(data);
    assertThat(copy).isNotSameAs(data);
  }

  @Test
  void releasedScopeInvalidatesValuesAndRunsHooks() {
    final RowScope scope = new RowScope();
    final long parent = scope.mint(List.of("a", "b"));
    final long child = NativeLibApi.listGet(parent, 1);
    final AtomicInteger counter = new AtomicInteger();
    NativeLibApi.attachNative(child, counter::incrementAndGet);
    scope.release();
    scope.release();
    assertThatThrownBy(() -> NativeLibApi.valueKind(parent)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.valueKind(child)).isInstanceOf(ArgumentException.class);
    assertThat(counter.get()).isEqualTo(1);
  }
}
