// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RowScopeTest {
  @Test
  void sameExceptionFromTwoHooksStillRunsEveryHook() {
    final RowScope scope = new RowScope();
    final IllegalStateException shared = new IllegalStateException("shared");
    final AtomicInteger ran = new AtomicInteger();
    scope.onRelease(() -> {
      ran.incrementAndGet();
      throw shared;
    });
    scope.onRelease(() -> {
      ran.incrementAndGet();
      throw shared;
    });
    scope.onRelease(ran::incrementAndGet);

    assertThatThrownBy(scope::release).isSameAs(shared);
    assertThat(ran).hasValue(3);
    assertThat(shared.getSuppressed()).isEmpty();
  }

  @Test
  void differentExceptionsAreSuppressedOntoTheFirst() {
    final RowScope scope = new RowScope();
    final IllegalStateException first = new IllegalStateException("first");
    final IllegalArgumentException second = new IllegalArgumentException("second");
    scope.onRelease(() -> {
      throw first;
    });
    scope.onRelease(() -> {
      throw second;
    });

    assertThatThrownBy(scope::release).isSameAs(first);
    assertThat(first.getSuppressed()).containsExactly(second);
  }
}
