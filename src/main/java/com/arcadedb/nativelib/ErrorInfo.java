package com.arcadedb.nativelib;

import com.arcadedb.exception.ErrorCategory;
import com.arcadedb.serializer.json.JSONObject;

/** Turns a thrown exception into the error JSON returned across the C ABI. */
public final class ErrorInfo {
  private ErrorInfo() {
  }

  public static String toJson(final Throwable t) {
    final String category;
    final Throwable named;
    if (t instanceof ArgumentException) {
      category = "ARGUMENT";
      named = t;
    } else {
      final ErrorCategory c = ErrorCategory.of(t);
      category = c == ErrorCategory.SERVER ? "INTERNAL" : c.name();
      final Throwable cause = ErrorCategory.classifiedCause(t);
      named = cause != null ? cause : t;
    }
    final String message = named.getMessage();
    return new JSONObject().put("category", category)
        .put("retryable", "RETRY".equals(category))
        .put("exception", named.getClass().getSimpleName())
        .put("message", message == null ? "" : message)
        .toString();
  }
}
