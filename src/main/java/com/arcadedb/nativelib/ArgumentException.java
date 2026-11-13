package com.arcadedb.nativelib;

/** A caller mistake (bad handle, bad argument), reported with category ARGUMENT. */
public final class ArgumentException extends RuntimeException {
  public ArgumentException(final String message) {
    super(message);
  }
}
