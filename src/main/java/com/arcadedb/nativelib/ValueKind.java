package com.arcadedb.nativelib;

import com.arcadedb.database.Binary;
import com.arcadedb.database.Document;
import com.arcadedb.database.RID;
import com.arcadedb.query.sql.executor.Result;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.Date;
import java.util.Map;

/** Kind of a value exposed through the C ABI. The codes are part of the ABI and never change. */
public enum ValueKind {
  NULL(0), BOOL(1), INT(2), FLOAT(3), DECIMAL(4), STRING(5), BYTES(6), DATE(7), DATETIME(8), TIME(9), DURATION(10), RID(11), RECORD(12), LIST(
      13), MAP(14), VECTOR(15), OTHER(16);

  /** Record kind codes reported by {@code recordKind}. */
  public static final int RECORD_DOCUMENT = 0;
  public static final int RECORD_VERTEX   = 1;
  public static final int RECORD_EDGE     = 2;

  private final int code;

  ValueKind(final int code) {
    this.code = code;
  }

  public int code() {
    return code;
  }

  public static ValueKind of(final Object raw) {
    if (raw == null)
      return NULL;
    if (raw instanceof Boolean)
      return BOOL;
    if (raw instanceof Byte || raw instanceof Short || raw instanceof Integer || raw instanceof Long)
      return INT;
    if (raw instanceof Float || raw instanceof Double)
      return FLOAT;
    if (raw instanceof BigDecimal || raw instanceof BigInteger)
      return DECIMAL;
    if (raw instanceof CharSequence || raw instanceof Enum || raw instanceof Character)
      return STRING;
    if (raw instanceof byte[] || raw instanceof Binary)
      return BYTES;
    if (raw instanceof LocalDate)
      return DATE;
    if (raw instanceof LocalDateTime || raw instanceof OffsetDateTime || raw instanceof ZonedDateTime || raw instanceof Date || raw instanceof Instant)
      return DATETIME;
    if (raw instanceof LocalTime || raw instanceof OffsetTime)
      return TIME;
    if (raw instanceof Duration)
      return DURATION;
    if (raw instanceof RID)
      return RID;
    if (raw instanceof Result result)
      return result.isElement() ? RECORD : MAP;
    if (raw instanceof Document doc)
      return doc.getIdentity() != null ? RECORD : MAP;
    if (raw instanceof float[])
      return VECTOR;
    if (raw instanceof Map)
      return MAP;
    if (raw instanceof Collection || raw instanceof Object[] || raw instanceof int[] || raw instanceof long[] || raw instanceof double[]
        || raw instanceof short[] || raw instanceof boolean[] || raw instanceof char[])
      return LIST;
    return OTHER;
  }
}
