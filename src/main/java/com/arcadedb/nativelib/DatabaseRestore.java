// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib;

import com.arcadedb.integration.restore.Restore;
import com.arcadedb.integration.restore.RestoreException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.regex.Pattern;

/** Restores a local backup archive to a new database directory. */
final class DatabaseRestore {
  /** At least two letters before the colon: "C:/" is a Windows drive. */
  private static final Pattern URL = Pattern.compile("[a-zA-Z][a-zA-Z0-9+.-]+:/.*", Pattern.DOTALL);

  /** The salt and the IV at the start of an encrypted archive. */
  private static final int ENCRYPTION_HEADER_SIZE = 32;

  private DatabaseRestore() {
  }

  static void run(final String archive, final String path, final String encryptionKey) {
    if (archive == null)
      throw new ArgumentException("archive path is null");
    if (path == null)
      throw new ArgumentException("database path is null");
    if (encryptionKey != null && encryptionKey.isEmpty())
      throw new ArgumentException("encryption key is empty: pass NULL for an archive that is not encrypted");
    if (URL.matcher(archive).matches())
      throw new ArgumentException("the archive must be the path of a local file, not a URL");
    if (Files.exists(Path.of(path).toAbsolutePath(), LinkOption.NOFOLLOW_LINKS))
      throw new ArgumentException("the restore does not overwrite: '" + path + "' already exists");

    // the engine refuses an absolute path and "..", but not the file:// form of a resolved path
    final String source = "file://" + resolve(archive, encryptionKey == null ? 0 : ENCRYPTION_HEADER_SIZE);
    if (source.contains(".."))
      throw new ArgumentException("the archive path has a name that contains '..': " + archive);
    final Restore restore = encryptionKey == null ?
        new Restore(source, path) :
        new Restore(new String[] { "-f", source, "-d", path, "-encryptionKey", encryptionKey });
    try {
      // -1: the engine prints its progress to stdout at level 0
      restore.setVerboseLevel(-1).restoreDatabase();
    } catch (final RestoreException e) {
      // the engine wraps every failure in an exception whose message does not say what failed
      final Throwable cause = e.getCause();
      if (cause instanceof RestoreException reason)
        throw reason;
      throw cause == null ? e : new RestoreException(e.getMessage() + ": " + cause.getMessage(), cause);
    }
  }

  private static Path resolve(final String archive, final int minimumSize) {
    try {
      final Path file = Path.of(archive).toRealPath();
      if (!Files.isRegularFile(file))
        throw new RestoreException("the backup archive '" + archive + "' is not a file");
      // the engine reports this one as a failure to read, not as an incomplete archive
      if (Files.size(file) < minimumSize)
        throw new RestoreException("the backup archive '" + archive + "' is incomplete");
      return file;
    } catch (final NoSuchFileException e) {
      throw new RestoreException("the backup archive '" + archive + "' does not exist");
    } catch (final IOException e) {
      throw new RestoreException("the backup archive '" + archive + "' cannot be read: " + e.getMessage(), e);
    }
  }
}
