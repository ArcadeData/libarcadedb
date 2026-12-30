package com.arcadedb.nativelib;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ParamsTest {
  @AfterEach
  void tearDown() {
    NativeLibApi.shutdown();
  }

  private static Map<String, Object> args(final long root) {
    return Params.of(root).toArgs();
  }

  @Test
  void buildsNestedArgs() {
    final long root = NativeLibApi.paramsNew();
    NativeLibApi.putInt(root, "n", 5);
    final long list = NativeLibApi.putList(root, "l");
    NativeLibApi.putString(list, null, "a");
    NativeLibApi.putString(list, null, "b");
    final long map = NativeLibApi.putMap(root, "m");
    NativeLibApi.putDate(map, "d", 2000, 1, 1);
    assertThat(args(root)).isEqualTo(Map.of("n", 5L, "l", List.of("a", "b"), "m", Map.of("d", LocalDate.of(2000, 1, 1))));
  }

  @Test
  void datetimeRulesMatchTheWalker() {
    final long root = NativeLibApi.paramsNew();
    NativeLibApi.putDateTime(root, "local", 1_000_000L, 5, 0, false, null);
    NativeLibApi.putDateTime(root, "offset", 1_000_000L, 5, 3600, true, null);
    NativeLibApi.putDateTime(root, "zoned", 1_000_000L, 5, 3600, true, "Europe/Rome");
    final Map<String, Object> a = args(root);
    final DateTimeParts local = NativeLibApi.valueDateTime(new RowScope().mint(a.get("local")));
    assertThat(local.hasOffset()).isFalse();
    assertThat(local.epochSeconds()).isEqualTo(1_000_000L);
    assertThat(local.nanos()).isEqualTo(5);
    final DateTimeParts off = NativeLibApi.valueDateTime(new RowScope().mint(a.get("offset")));
    assertThat(off).isEqualTo(new DateTimeParts(1_000_000L, 5, 3600, true, null));
    final DateTimeParts zoned = NativeLibApi.valueDateTime(new RowScope().mint(a.get("zoned")));
    assertThat(zoned.zoneId()).isEqualTo("Europe/Rome");
    assertThat(zoned.epochSeconds()).isEqualTo(1_000_000L);
    assertThat(zoned.hasOffset()).isTrue();
  }

  @Test
  void datetimeNanosAreAFieldOfTheSecondForAllThreeForms() {
    final long root = NativeLibApi.paramsNew();
    for (final int nanos : new int[] { 0, 999_999_999 }) {
      NativeLibApi.putDateTime(root, "local", -1, nanos, 0, false, null);
      NativeLibApi.putDateTime(root, "offset", -1, nanos, 3600, true, null);
      NativeLibApi.putDateTime(root, "zoned", -1, nanos, 0, true, "UTC");
      for (final Object value : args(root).values()) {
        final DateTimeParts parts = NativeLibApi.valueDateTime(new RowScope().mint(value));
        assertThat(parts.epochSeconds()).isEqualTo(-1);
        assertThat(parts.nanos()).isEqualTo(nanos);
      }
    }
    final Map<String, Object> before = args(root);
    for (final int nanos : new int[] { -1, 1_000_000_000 }) {
      assertThatThrownBy(() -> NativeLibApi.putDateTime(root, "local", 0, nanos, 0, false, null))
          .isInstanceOf(ArgumentException.class);
      assertThatThrownBy(() -> NativeLibApi.putDateTime(root, "offset", 0, nanos, 3600, true, null))
          .isInstanceOf(ArgumentException.class);
      assertThatThrownBy(() -> NativeLibApi.putDateTime(root, "zoned", 0, nanos, 0, true, "UTC"))
          .isInstanceOf(ArgumentException.class);
    }
    assertThat(args(root)).isEqualTo(before);
  }

  @Test
  void nameRulesAreEnforced() {
    final long root = NativeLibApi.paramsNew();
    final long list = NativeLibApi.putList(root, "l");
    assertThatThrownBy(() -> NativeLibApi.putInt(root, null, 1)).isInstanceOf(ArgumentException.class)
        .hasMessage("a map entry needs a name");
    assertThatThrownBy(() -> NativeLibApi.putInt(list, "x", 1)).isInstanceOf(ArgumentException.class)
        .hasMessage("a list element takes no name");
  }

  @Test
  void badDecimalAndZoneAreArgumentErrors() {
    final long root = NativeLibApi.paramsNew();
    assertThatThrownBy(() -> NativeLibApi.putDecimal(root, "d", "1.x")).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.putDateTime(root, "t", 0, 0, 0, true, "Nowhere/Land")).isInstanceOf(ArgumentException.class);
  }

  @Test
  void inputsAreCopied() {
    final long root = NativeLibApi.paramsNew();
    final byte[] bytes = { 1, 2, 3 };
    final float[] vec = { 1f, 2f };
    NativeLibApi.putBytes(root, "b", bytes);
    NativeLibApi.putVector(root, "v", vec);
    bytes[0] = 9;
    vec[0] = 9f;
    assertThat((byte[]) args(root).get("b")).containsExactly(1, 2, 3);
    assertThat((float[]) args(root).get("v")).containsExactly(1f, 2f);
  }

  @Test
  void replacingAnExistingNameKeepsTheLastValue() {
    final long root = NativeLibApi.paramsNew();
    NativeLibApi.putInt(root, "n", 1);
    NativeLibApi.putString(root, "n", "x");
    assertThat(args(root)).isEqualTo(Map.of("n", "x"));
  }

  @Test
  void freeingAChildIsRejectedAndRootFreesAll() {
    final long root = NativeLibApi.paramsNew();
    final long list = NativeLibApi.putList(root, "l");
    final long inner = NativeLibApi.putMap(list, null);
    assertThatThrownBy(() -> NativeLibApi.paramsFree(inner)).isInstanceOf(ArgumentException.class);
    NativeLibApi.paramsFree(root);
    assertThatThrownBy(() -> NativeLibApi.putInt(list, null, 1)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.putInt(inner, "x", 1)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> NativeLibApi.paramsFree(root)).isInstanceOf(ArgumentException.class);
  }
}
