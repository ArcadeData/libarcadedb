package com.arcadedb.nativelib;

import com.arcadedb.exception.CommandExecutionException;
import com.arcadedb.exception.ConcurrentModificationException;
import com.arcadedb.exception.DuplicatedKeyException;
import com.arcadedb.serializer.json.JSONObject;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorInfoTest {
  @Test
  void retryCategoryIsRetryable() {
    final JSONObject j = new JSONObject(ErrorInfo.toJson(new ConcurrentModificationException("x")));
    assertThat(j.getString("category")).isEqualTo("RETRY");
    assertThat(j.getBoolean("retryable")).isTrue();
    assertThat(j.getString("exception")).isEqualTo("ConcurrentModificationException");
    assertThat(j.getString("message")).isEqualTo("x");
  }

  @Test
  void wrappedCauseIsNamed() {
    final JSONObject j = new JSONObject(ErrorInfo.toJson(
        new CommandExecutionException("wrapper", new DuplicatedKeyException("idx", "k", null))));
    assertThat(j.getString("category")).isEqualTo("DUPLICATED_KEY");
    assertThat(j.getString("exception")).isEqualTo("DuplicatedKeyException");
    assertThat(j.getBoolean("retryable")).isFalse();
  }

  @Test
  void unclassifiedIsInternal() {
    final JSONObject j = new JSONObject(ErrorInfo.toJson(new IllegalStateException((String) null)));
    assertThat(j.getString("category")).isEqualTo("INTERNAL");
    assertThat(j.getString("message")).isEmpty();
  }

  @Test
  void argumentIsArgument() {
    final JSONObject j = new JSONObject(ErrorInfo.toJson(new ArgumentException("bad")));
    assertThat(j.getString("category")).isEqualTo("ARGUMENT");
    assertThat(j.getBoolean("retryable")).isFalse();
    assertThat(j.getString("message")).isEqualTo("bad");
  }
}
