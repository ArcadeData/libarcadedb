// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib;

/** {@code rows} encoded rows in the first {@code length} bytes of {@code bytes}; 0 rows at the end of the result. */
public record RowBatch(byte[] bytes, int length, int rows) {
}
