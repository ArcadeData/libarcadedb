package com.arcadedb.nativelib;

import com.arcadedb.exception.ErrorCategory;
import com.arcadedb.integration.backup.BackupException;
import com.arcadedb.integration.exporter.ExportException;
import com.arcadedb.integration.importer.ImportException;
import com.arcadedb.integration.restore.RestoreException;
import com.arcadedb.serializer.json.JSONObject;

import java.io.EOFException;
import java.util.zip.ZipException;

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
      final Throwable tool = c == ErrorCategory.SERVER ? integrationCause(t) : null;
      if (tool != null) {
        // the SQL statement wraps it in an exception whose message does not say what failed
        category = tool instanceof ImportException || isUnusableArchive(tool) ? "VALIDATION" : "INTERNAL";
        named = tool;
      } else {
        category = c == ErrorCategory.SERVER ? "INTERNAL" : c.name();
        final Throwable cause = ErrorCategory.classifiedCause(t);
        named = cause != null ? cause : t;
      }
    }
    final String message = named.getMessage();
    return new JSONObject().put("category", category)
        .put("retryable", "RETRY".equals(category))
        .put("exception", named.getClass().getSimpleName())
        .put("message", message == null ? "" : message)
        .toString();
  }

  /** The first import, export, backup or restore failure of the cause chain, or null. */
  private static Throwable integrationCause(final Throwable t) {
    for (Throwable c = t; c != null; c = c.getCause())
      if (c instanceof ImportException || c instanceof ExportException || c instanceof BackupException
          || c instanceof RestoreException)
        return c;
    return null;
  }

  /** Whether a restore failed because of its archive: the engine then gives no cause, or the zip reader is the cause. */
  private static boolean isUnusableArchive(final Throwable t) {
    final Throwable cause = t.getCause();
    return t instanceof RestoreException && (cause == null || cause instanceof ZipException || cause instanceof EOFException);
  }
}
