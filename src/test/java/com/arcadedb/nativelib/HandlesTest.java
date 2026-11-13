package com.arcadedb.nativelib;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HandlesTest {
  @Test
  void zeroAbsentAndWrongTypeAreArgumentErrors() {
    assertThatThrownBy(() -> Handles.get(0, String.class)).isInstanceOf(ArgumentException.class);
    assertThatThrownBy(() -> Handles.get(999_999, String.class)).isInstanceOf(ArgumentException.class);
    final long h = Handles.register(42);
    assertThatThrownBy(() -> Handles.get(h, String.class)).isInstanceOf(ArgumentException.class)
        .hasMessage("invalid String handle");
    assertThatThrownBy(() -> Handles.remove(h, String.class)).isInstanceOf(ArgumentException.class);
    assertThat(Handles.remove(h, Integer.class)).isEqualTo(42);
    assertThatThrownBy(() -> Handles.remove(h, Integer.class)).isInstanceOf(ArgumentException.class);
  }

  @Test
  void registerGetAndClear() {
    final long h = Handles.register("a");
    assertThat(h).isPositive();
    assertThat(Handles.get(h, String.class)).isEqualTo("a");
    Handles.clear();
    assertThatThrownBy(() -> Handles.get(h, String.class)).isInstanceOf(ArgumentException.class);
  }
}
