package com.arcadedb.nativelib;

/** A date-time split into UTC-style epoch seconds, nanos and an optional offset or zone id. */
public record DateTimeParts(long epochSeconds, int nanos, int offsetSeconds, boolean hasOffset, String zoneId) {
}
