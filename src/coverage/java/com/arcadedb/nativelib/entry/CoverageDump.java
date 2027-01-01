// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib.entry;

import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.jacoco.agent.rt.RT;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Only in the coverage build (the native-coverage profile): writes the JaCoCo counters to the file that
 * {@code ARCADEDB_COVERAGE_FILE} names. JaCoCo's own exit hook writes no file when the library shuts down, so the shim calls
 * this in {@code arcadedb_shutdown}.
 */
final class CoverageDump {
  private CoverageDump() {
  }

  @CEntryPoint(name = "arcadedb__raw_coverage_dump")
  static int dump(final IsolateThread thread) {
    try {
      final String file = System.getenv("ARCADEDB_COVERAGE_FILE");
      if (file != null)
        Files.write(Path.of(file), RT.getAgent().getExecutionData(false));
      return 0;
    } catch (final Throwable t) {
      t.printStackTrace();
      return 1;
    }
  }
}
