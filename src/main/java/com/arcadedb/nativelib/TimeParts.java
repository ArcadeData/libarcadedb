package com.arcadedb.nativelib;

/** A time of day as nanoseconds since midnight with an optional offset. */
public record TimeParts(long nanosOfDay, int offsetSeconds, boolean hasOffset) {
}
