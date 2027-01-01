package com.arcadedb.nativelib.entry;

import com.arcadedb.nativelib.ArgumentException;
import com.arcadedb.nativelib.ErrorInfo;
import com.arcadedb.nativelib.NativeLibApi;
import com.arcadedb.nativelib.RowBatch;
import com.arcadedb.nativelib.ValueKind;

import org.graalvm.nativeimage.UnmanagedMemory;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.c.type.CCharPointerPointer;
import org.graalvm.nativeimage.c.type.CFloatPointer;
import org.graalvm.nativeimage.c.type.CLongPointer;
import org.graalvm.nativeimage.c.type.CTypeConversion;
import org.graalvm.word.UnsignedWord;
import org.graalvm.word.WordFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * C string and buffer conversion for the entry layer. Every caller-owned or row-owned copy is allocated with
 * {@link UnmanagedMemory#malloc}, which is the C library's malloc (the image is built without native memory tracking),
 * so the shim's {@code arcadedb_free_string} is plain {@code free()}.
 */
final class CStrings {
  /** Copy slots of a value: its string form, its bytes, its record type, its zone; a map key uses its index (0 and up). */
  static final int SLOT_TEXT        = -1;
  static final int SLOT_BYTES       = -2;
  static final int SLOT_RECORD_TYPE = -3;
  static final int SLOT_ZONE        = -4;

  private static final String FALLBACK_ERROR = "{\"category\":\"INTERNAL\",\"retryable\":false,\"exception\":\"\",\"message\":\"error detail unavailable\"}";

  /** Row-owned native copies, keyed by value handle and slot: address and length. Freed when the row is released. */
  private static final ConcurrentHashMap<CopyKey, long[]> COPIES = new ConcurrentHashMap<>();

  private record CopyKey(long value, int slot) {
  }

  private CStrings() {
  }

  /** A NUL-terminated UTF-8 string, or null for a NULL pointer. */
  static String utf8(final CCharPointer p) {
    if (p.isNull())
      return null;
    int n = 0;
    while (p.read(n) != 0)
      n++;
    return decode(CTypeConversion.asByteBuffer(p, n));
  }

  /** A UTF-8 string of {@code len} bytes (NUL bytes included), or null for a NULL pointer with length 0. */
  static String utf8(final CCharPointer p, final UnsignedWord len) {
    return p.isNull() && checkNullLength(len) ? null : decode(CTypeConversion.asByteBuffer(p, length(len)));
  }

  /** A copy of {@code len} bytes, or null for a NULL pointer with length 0. */
  static byte[] bytes(final CCharPointer p, final UnsignedWord len) {
    if (p.isNull() && checkNullLength(len))
      return null;
    final byte[] b = new byte[length(len)];
    CTypeConversion.asByteBuffer(p, b.length).get(b);
    return b;
  }

  /** A copy of {@code dim} floats, or null for a NULL pointer with dimension 0. */
  static float[] floats(final CFloatPointer p, final UnsignedWord dim) {
    if (p.isNull() && checkNullLength(dim))
      return null;
    final int n = length(dim);
    if (n > Integer.MAX_VALUE / Float.BYTES)
      throw new ArgumentException("vector dimension too large: " + dim.rawValue());
    final float[] f = new float[n];
    CTypeConversion.asByteBuffer(p, n * Float.BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer().get(f);
    return f;
  }

  /** A malloc'ed NUL-terminated copy of the bytes. */
  static CCharPointer mallocCopy(final byte[] b) {
    final CCharPointer m = UnmanagedMemory.malloc(b.length + 1);
    CTypeConversion.asByteBuffer(m, b.length + 1).put(b).put((byte) 0);
    return m;
  }

  /** Writes a malloc'ed copy of the error JSON of {@code t} to {@code errorOut}, when it is not NULL. Never throws. */
  static void writeError(final CCharPointerPointer errorOut, final Throwable t) {
    try {
      if (errorOut.isNull())
        return;
      String json;
      try {
        json = ErrorInfo.toJson(t);
      } catch (final Throwable e) {
        json = FALLBACK_ERROR;
      }
      errorOut.write(mallocCopy(json.getBytes(StandardCharsets.UTF_8)));
    } catch (final Throwable ignored) {
      // out of native memory: the status alone reports the failure
    }
  }

  /**
   * The row-owned native copy of a value's bytes for {@code slot}, made once per value and freed when the row is released.
   * The handle and its kind are validated on every call, cached or not: the kind must be one of {@code kinds}.
   * Writes the length to {@code len} when it is not NULL. A null {@code source} result is returned as NULL.
   */
  static CCharPointer rowOwned(final long value, final int slot, final Set<ValueKind> kinds, final Supplier<byte[]> source,
      final CLongPointer len) {
    final int code = NativeLibApi.valueKind(value);
    boolean allowed = false;
    for (final ValueKind k : kinds)
      if (k.code() == code)
        allowed = true;
    if (!allowed)
      throw new ArgumentException("value kind " + code + " is not one of " + kinds);
    final CopyKey key = new CopyKey(value, slot);
    long[] copy = COPIES.get(key);
    if (copy == null) {
      final byte[] b = source.get();
      if (b == null) {
        writeLength(len, 0);
        return WordFactory.nullPointer();
      }
      final long address = mallocCopy(b).rawValue();
      try {
        NativeLibApi.attachNative(value, () -> {
          COPIES.remove(key);
          UnmanagedMemory.free(WordFactory.pointer(address));
        });
      } catch (final RuntimeException e) {
        UnmanagedMemory.free(WordFactory.pointer(address));
        throw e;
      }
      copy = new long[] { address, b.length };
      COPIES.put(key, copy);
    }
    writeLength(len, copy[1]);
    return WordFactory.pointer(copy[0]);
  }

  /** A malloc'ed copy of an encoded batch, freed when the result moves on or is closed. */
  static CCharPointer rowsOwned(final long result, final RowBatch batch) {
    final CCharPointer m = UnmanagedMemory.malloc(batch.length());
    final long address = m.rawValue();
    try {
      CTypeConversion.asByteBuffer(m, batch.length()).put(batch.bytes(), 0, batch.length());
      NativeLibApi.attachToRows(result, () -> UnmanagedMemory.free(WordFactory.pointer(address)));
    } catch (final RuntimeException e) {
      UnmanagedMemory.free(m);
      throw e;
    }
    return m;
  }

  static void writeLength(final CLongPointer len, final long n) {
    if (len.isNonNull())
      len.write(n);
  }

  private static boolean checkNullLength(final UnsignedWord len) {
    if (len.notEqual(0))
      throw new ArgumentException("NULL pointer with a non-zero length");
    return true;
  }

  private static int length(final UnsignedWord len) {
    if (len.aboveThan(Integer.MAX_VALUE - 1))
      throw new ArgumentException("length too large: " + len.rawValue());
    return (int) len.rawValue();
  }

  private static String decode(final ByteBuffer buffer) {
    try {
      return StandardCharsets.UTF_8.newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(buffer)
          .toString();
    } catch (final CharacterCodingException e) {
      throw new ArgumentException("invalid UTF-8");
    }
  }
}
