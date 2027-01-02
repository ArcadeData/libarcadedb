package com.arcadedb.nativelib.entry;

import com.arcadedb.database.RID;
import com.arcadedb.nativelib.ArgumentException;
import com.arcadedb.nativelib.DateTimeParts;
import com.arcadedb.nativelib.NativeLibApi;
import com.arcadedb.nativelib.RowBatch;
import com.arcadedb.nativelib.TimeParts;
import com.arcadedb.nativelib.ValueKind;

import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.c.type.CCharPointerPointer;
import org.graalvm.nativeimage.c.type.CDoublePointer;
import org.graalvm.nativeimage.c.type.CFloatPointer;
import org.graalvm.nativeimage.c.type.CIntPointer;
import org.graalvm.nativeimage.c.type.CLongPointer;
import org.graalvm.word.PointerBase;
import org.graalvm.word.UnsignedWord;
import org.graalvm.word.WordFactory;

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Set;

/**
 * The {@code arcadedb__raw_*} entry points behind the public C API: C type conversion only, every behavior lives in
 * {@link NativeLibApi}. Each takes the {@link IsolateThread} first (the shim supplies it) and otherwise has the public
 * signature. Nothing is thrown across the boundary: a status call returns 1 and writes the error JSON, any other call
 * returns its failure sentinel.
 */
final class RawEntryPoints {
  private static final int OK    = 0;
  private static final int ERROR = 1;

  /** Kinds each row-owned copy may be read from; checked on every call, also when the copy is cached. */
  private static final Set<ValueKind> TEXT_KINDS    = EnumSet.of(ValueKind.STRING, ValueKind.DECIMAL, ValueKind.OTHER);
  private static final Set<ValueKind> BYTES_KIND    = EnumSet.of(ValueKind.BYTES);
  private static final Set<ValueKind> DATETIME_KIND = EnumSet.of(ValueKind.DATETIME);
  private static final Set<ValueKind> RECORD_KIND   = EnumSet.of(ValueKind.RECORD);
  private static final Set<ValueKind> MAP_KIND      = EnumSet.of(ValueKind.MAP);

  private RawEntryPoints() {
  }

  private static <T extends PointerBase> T required(final T out, final String name) {
    if (out.isNull())
      throw new ArgumentException(name + " is NULL");
    return out;
  }

  private static int index(final UnsignedWord i) {
    if (i.aboveThan(Integer.MAX_VALUE))
      throw new ArgumentException("index out of range: " + i.rawValue());
    return (int) i.rawValue();
  }

  private static void writeRid(final RID rid, final CIntPointer bucket, final CLongPointer position) {
    if (bucket.isNonNull())
      bucket.write(rid.getBucketId());
    if (position.isNonNull())
      position.write(rid.getPosition());
  }

  // ---- version and lifetime ----

  @CEntryPoint(name = "arcadedb__raw_abi_version")
  static int abiVersion(final IsolateThread thread) {
    return NativeLibApi.ABI_VERSION;
  }

  @CEntryPoint(name = "arcadedb__raw_shutdown")
  static int shutdown(final IsolateThread thread) {
    try {
      NativeLibApi.shutdown();
      return OK;
    } catch (final Throwable t) {
      return ERROR;
    }
  }

  // ---- databases and sessions ----

  @CEntryPoint(name = "arcadedb__raw_database_open")
  static int databaseOpen(final IsolateThread thread, final CCharPointer path, final int flags, final CLongPointer out,
      final CCharPointerPointer errorOut) {
    try {
      required(out, "out").write(NativeLibApi.openDatabase(CStrings.utf8(path), flags));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_database_open_with")
  static int databaseOpenWith(final IsolateThread thread, final CCharPointer path, final int flags, final long settings,
      final CLongPointer out, final CCharPointerPointer errorOut) {
    try {
      required(out, "out").write(NativeLibApi.openDatabase(CStrings.utf8(path), flags, settings));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_database_set_read_your_writes")
  static int databaseSetReadYourWrites(final IsolateThread thread, final long db, final byte enabled,
      final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.setReadYourWrites(db, enabled != 0);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_database_close")
  static int databaseClose(final IsolateThread thread, final long db, final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.closeDatabase(db);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_database_restore")
  static int databaseRestore(final IsolateThread thread, final CCharPointer archive, final CCharPointer path,
      final CCharPointer encryptionKey, final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.restoreDatabase(CStrings.utf8(archive), CStrings.utf8(path), CStrings.utf8(encryptionKey));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_session_open")
  static int sessionOpen(final IsolateThread thread, final long db, final CLongPointer out, final CCharPointerPointer errorOut) {
    try {
      required(out, "out").write(NativeLibApi.openSession(db));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_session_close")
  static int sessionClose(final IsolateThread thread, final long session, final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.closeSession(session);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_begin")
  static int begin(final IsolateThread thread, final long session, final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.begin(session);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_commit")
  static int commit(final IsolateThread thread, final long session, final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.commit(session);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_rollback")
  static int rollback(final IsolateThread thread, final long session, final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.rollback(session);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  // ---- statements and results ----

  @CEntryPoint(name = "arcadedb__raw_query")
  static int query(final IsolateThread thread, final long session, final CCharPointer language, final CCharPointer text,
      final long params, final CLongPointer out, final CCharPointerPointer errorOut) {
    try {
      required(out, "out").write(NativeLibApi.query(session, CStrings.utf8(language), CStrings.utf8(text), params));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_command")
  static int command(final IsolateThread thread, final long session, final CCharPointer language, final CCharPointer text,
      final long params, final CLongPointer out, final CCharPointerPointer errorOut) {
    try {
      required(out, "out").write(NativeLibApi.command(session, CStrings.utf8(language), CStrings.utf8(text), params));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_command_batch")
  static int commandBatch(final IsolateThread thread, final long session, final CCharPointer language, final CCharPointer text,
      final CLongPointer params, final UnsignedWord count, final CCharPointerPointer errorOut) {
    try {
      final int n = index(count);
      if (n > 0 && params.isNull())
        throw new ArgumentException("params is NULL");
      final long[] handles = new long[n];
      for (int i = 0; i < n; i++)
        handles[i] = params.read(i);
      NativeLibApi.commandBatch(session, CStrings.utf8(language), CStrings.utf8(text), handles);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_result_next")
  static int resultNext(final IsolateThread thread, final long result, final CLongPointer row, final CCharPointerPointer errorOut) {
    try {
      required(row, "row").write(NativeLibApi.next(result));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_result_next_rows")
  static int resultNextRows(final IsolateThread thread, final long result, final UnsignedWord maxRows, final CCharPointerPointer buf,
      final CLongPointer len, final CLongPointer nRows, final CCharPointerPointer errorOut) {
    try {
      required(buf, "buf");
      required(len, "len");
      required(nRows, "n_rows");
      final int max = maxRows.aboveThan(Integer.MAX_VALUE) ? Integer.MAX_VALUE : (int) maxRows.rawValue();
      final RowBatch batch = NativeLibApi.nextRows(result, max);
      if (batch.rows() > 0)
        buf.write(CStrings.rowsOwned(result, batch));
      len.write(batch.length());
      nRows.write(batch.rows());
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_result_close")
  static void resultClose(final IsolateThread thread, final long result) {
    try {
      if (result != 0)
        NativeLibApi.closeCursor(result);
    } catch (final Throwable ignored) {
      // void call: an invalid or already closed result is a no-op
    }
  }

  // ---- values ----

  @CEntryPoint(name = "arcadedb__raw_value_kind")
  static int valueKind(final IsolateThread thread, final long v) {
    try {
      return NativeLibApi.valueKind(v);
    } catch (final Throwable t) {
      return -1;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_bool")
  static int valueBool(final IsolateThread thread, final long v, final CCharPointer out, final CCharPointerPointer errorOut) {
    try {
      final boolean b = NativeLibApi.valueBool(v);
      if (out.isNonNull())
        out.write((byte) (b ? 1 : 0));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_int")
  static int valueInt(final IsolateThread thread, final long v, final CLongPointer out, final CCharPointerPointer errorOut) {
    try {
      final long i = NativeLibApi.valueInt(v);
      if (out.isNonNull())
        out.write(i);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_float")
  static int valueFloat(final IsolateThread thread, final long v, final CDoublePointer out, final CCharPointerPointer errorOut) {
    try {
      final double d = NativeLibApi.valueFloat(v);
      if (out.isNonNull())
        out.write(d);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_string")
  static CCharPointer valueString(final IsolateThread thread, final long v, final CLongPointer len) {
    try {
      return CStrings.rowOwned(v, CStrings.SLOT_TEXT, TEXT_KINDS, () -> NativeLibApi.valueUtf8(v), len);
    } catch (final Throwable t) {
      CStrings.writeLength(len, 0);
      return WordFactory.nullPointer();
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_bytes")
  static CCharPointer valueBytes(final IsolateThread thread, final long v, final CLongPointer len) {
    try {
      return CStrings.rowOwned(v, CStrings.SLOT_BYTES, BYTES_KIND, () -> NativeLibApi.valueBytes(v), len);
    } catch (final Throwable t) {
      CStrings.writeLength(len, 0);
      return WordFactory.nullPointer();
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_date")
  static int valueDate(final IsolateThread thread, final long v, final CIntPointer year, final CIntPointer month, final CIntPointer day,
      final CCharPointerPointer errorOut) {
    try {
      final int[] d = NativeLibApi.valueDate(v);
      if (year.isNonNull())
        year.write(d[0]);
      if (month.isNonNull())
        month.write(d[1]);
      if (day.isNonNull())
        day.write(d[2]);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_datetime")
  static int valueDateTime(final IsolateThread thread, final long v, final CLongPointer epochSeconds, final CIntPointer nanos,
      final CIntPointer offsetSeconds, final CCharPointer hasOffset, final CCharPointerPointer errorOut) {
    try {
      final DateTimeParts p = NativeLibApi.valueDateTime(v);
      if (epochSeconds.isNonNull())
        epochSeconds.write(p.epochSeconds());
      if (nanos.isNonNull())
        nanos.write(p.nanos());
      if (offsetSeconds.isNonNull())
        offsetSeconds.write(p.offsetSeconds());
      if (hasOffset.isNonNull())
        hasOffset.write((byte) (p.hasOffset() ? 1 : 0));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_zone")
  static CCharPointer valueZone(final IsolateThread thread, final long v) {
    try {
      return CStrings.rowOwned(v, CStrings.SLOT_ZONE, DATETIME_KIND, () -> {
        final String zone = NativeLibApi.valueDateTime(v).zoneId();
        return zone == null ? null : zone.getBytes(StandardCharsets.UTF_8);
      }, WordFactory.nullPointer());
    } catch (final Throwable t) {
      return WordFactory.nullPointer();
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_time")
  static int valueTime(final IsolateThread thread, final long v, final CLongPointer nanosOfDay, final CIntPointer offsetSeconds,
      final CCharPointer hasOffset, final CCharPointerPointer errorOut) {
    try {
      final TimeParts p = NativeLibApi.valueTime(v);
      if (nanosOfDay.isNonNull())
        nanosOfDay.write(p.nanosOfDay());
      if (offsetSeconds.isNonNull())
        offsetSeconds.write(p.offsetSeconds());
      if (hasOffset.isNonNull())
        hasOffset.write((byte) (p.hasOffset() ? 1 : 0));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_duration")
  static int valueDuration(final IsolateThread thread, final long v, final CLongPointer seconds, final CIntPointer nanos,
      final CCharPointerPointer errorOut) {
    try {
      final long[] d = NativeLibApi.valueDuration(v);
      if (seconds.isNonNull())
        seconds.write(d[0]);
      if (nanos.isNonNull())
        nanos.write((int) d[1]);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_rid")
  static int valueRid(final IsolateThread thread, final long v, final CIntPointer bucket, final CLongPointer position,
      final CCharPointerPointer errorOut) {
    try {
      writeRid(NativeLibApi.valueRid(v), bucket, position);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_record_type")
  static CCharPointer valueRecordType(final IsolateThread thread, final long v) {
    try {
      return CStrings.rowOwned(v, CStrings.SLOT_RECORD_TYPE, RECORD_KIND, () -> NativeLibApi.recordType(v).getBytes(StandardCharsets.UTF_8),
          WordFactory.nullPointer());
    } catch (final Throwable t) {
      return WordFactory.nullPointer();
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_record_kind")
  static int valueRecordKind(final IsolateThread thread, final long v) {
    try {
      return NativeLibApi.recordKind(v);
    } catch (final Throwable t) {
      return -1;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_record_properties")
  static long valueRecordProperties(final IsolateThread thread, final long v) {
    try {
      return NativeLibApi.recordProperties(v);
    } catch (final Throwable t) {
      return 0;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_edge_out")
  static int valueEdgeOut(final IsolateThread thread, final long v, final CIntPointer bucket, final CLongPointer position,
      final CCharPointerPointer errorOut) {
    try {
      writeRid(NativeLibApi.edgeOut(v), bucket, position);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_edge_in")
  static int valueEdgeIn(final IsolateThread thread, final long v, final CIntPointer bucket, final CLongPointer position,
      final CCharPointerPointer errorOut) {
    try {
      writeRid(NativeLibApi.edgeIn(v), bucket, position);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_list_len")
  static long valueListLen(final IsolateThread thread, final long v) {
    try {
      return NativeLibApi.listLen(v);
    } catch (final Throwable t) {
      return 0;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_list_get")
  static long valueListGet(final IsolateThread thread, final long v, final UnsignedWord i) {
    try {
      return NativeLibApi.listGet(v, index(i));
    } catch (final Throwable t) {
      return 0;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_map_len")
  static long valueMapLen(final IsolateThread thread, final long v) {
    try {
      return NativeLibApi.mapLen(v);
    } catch (final Throwable t) {
      return 0;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_map_key")
  static CCharPointer valueMapKey(final IsolateThread thread, final long v, final UnsignedWord i, final CLongPointer len) {
    try {
      final int index = index(i);
      return CStrings.rowOwned(v, index, MAP_KIND, () -> NativeLibApi.mapKey(v, index), len);
    } catch (final Throwable t) {
      CStrings.writeLength(len, 0);
      return WordFactory.nullPointer();
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_map_value")
  static long valueMapValue(final IsolateThread thread, final long v, final UnsignedWord i) {
    try {
      return NativeLibApi.mapValue(v, index(i));
    } catch (final Throwable t) {
      return 0;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_map_get")
  static long valueMapGet(final IsolateThread thread, final long v, final CCharPointer key) {
    try {
      return NativeLibApi.mapGet(v, CStrings.utf8(key));
    } catch (final Throwable t) {
      return 0;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_vector_dim")
  static long valueVectorDim(final IsolateThread thread, final long v) {
    try {
      return NativeLibApi.vectorDim(v);
    } catch (final Throwable t) {
      return 0;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_value_vector_copy")
  static int valueVectorCopy(final IsolateThread thread, final long v, final CFloatPointer dst, final UnsignedWord dim,
      final CCharPointerPointer errorOut) {
    try {
      final float[] f = NativeLibApi.vectorData(v);
      if (dim.belowThan(f.length))
        throw new ArgumentException("destination holds " + dim.rawValue() + " floats, the vector has " + f.length);
      required(dst, "dst");
      for (int i = 0; i < f.length; i++)
        dst.write(i, f[i]);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  // ---- params ----

  @CEntryPoint(name = "arcadedb__raw_params_new")
  static long paramsNew(final IsolateThread thread) {
    try {
      return NativeLibApi.paramsNew();
    } catch (final Throwable t) {
      return 0;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_free")
  static void paramsFree(final IsolateThread thread, final long p) {
    try {
      if (p != 0)
        NativeLibApi.paramsFree(p);
    } catch (final Throwable ignored) {
      // void call: an invalid or already freed handle is a no-op
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_null")
  static int putNull(final IsolateThread thread, final long p, final CCharPointer name, final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.putNull(p, CStrings.utf8(name));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_bool")
  static int putBool(final IsolateThread thread, final long p, final CCharPointer name, final byte value, final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.putBool(p, CStrings.utf8(name), value != 0);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_int")
  static int putInt(final IsolateThread thread, final long p, final CCharPointer name, final long value, final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.putInt(p, CStrings.utf8(name), value);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_float")
  static int putFloat(final IsolateThread thread, final long p, final CCharPointer name, final double value,
      final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.putFloat(p, CStrings.utf8(name), value);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_decimal")
  static int putDecimal(final IsolateThread thread, final long p, final CCharPointer name, final CCharPointer text,
      final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.putDecimal(p, CStrings.utf8(name), CStrings.utf8(text));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_string")
  static int putString(final IsolateThread thread, final long p, final CCharPointer name, final CCharPointer value, final UnsignedWord len,
      final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.putString(p, CStrings.utf8(name), CStrings.utf8(value, len));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_bytes")
  static int putBytes(final IsolateThread thread, final long p, final CCharPointer name, final CCharPointer value, final UnsignedWord len,
      final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.putBytes(p, CStrings.utf8(name), CStrings.bytes(value, len));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_date")
  static int putDate(final IsolateThread thread, final long p, final CCharPointer name, final int year, final int month, final int day,
      final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.putDate(p, CStrings.utf8(name), year, month, day);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_datetime")
  static int putDateTime(final IsolateThread thread, final long p, final CCharPointer name, final long epochSeconds, final int nanos,
      final int offsetSeconds, final byte hasOffset, final CCharPointer zoneId, final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.putDateTime(p, CStrings.utf8(name), epochSeconds, nanos, offsetSeconds, hasOffset != 0, CStrings.utf8(zoneId));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_rid")
  static int putRid(final IsolateThread thread, final long p, final CCharPointer name, final int bucket, final long position,
      final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.putRid(p, CStrings.utf8(name), bucket, position);
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_vector")
  static int putVector(final IsolateThread thread, final long p, final CCharPointer name, final CFloatPointer value, final UnsignedWord dim,
      final CCharPointerPointer errorOut) {
    try {
      NativeLibApi.putVector(p, CStrings.utf8(name), CStrings.floats(value, dim));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_list")
  static int putList(final IsolateThread thread, final long p, final CCharPointer name, final CLongPointer child,
      final CCharPointerPointer errorOut) {
    try {
      required(child, "child").write(NativeLibApi.putList(p, CStrings.utf8(name)));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }

  @CEntryPoint(name = "arcadedb__raw_params_put_map")
  static int putMap(final IsolateThread thread, final long p, final CCharPointer name, final CLongPointer child,
      final CCharPointerPointer errorOut) {
    try {
      required(child, "child").write(NativeLibApi.putMap(p, CStrings.utf8(name)));
      return OK;
    } catch (final Throwable t) {
      CStrings.writeError(errorOut, t);
      return ERROR;
    }
  }
}
