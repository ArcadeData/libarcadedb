package com.arcadedb.nativelib;

import java.nio.file.Path;

/** Test helper: database paths under a JUnit temp directory. */
public final class TempDirs {
  private TempDirs() {
  }

  public static String newDbPath(final Path tempDir) {
    return tempDir.resolve("db").toString();
  }
}
