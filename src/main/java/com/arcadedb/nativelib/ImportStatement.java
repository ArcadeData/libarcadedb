// SPDX-License-Identifier: Apache-2.0
package com.arcadedb.nativelib;

import com.arcadedb.database.Database;
import com.arcadedb.database.DatabaseInternal;
import com.arcadedb.database.Identifiable;
import com.arcadedb.query.sql.executor.BasicCommandContext;
import com.arcadedb.query.sql.parser.Expression;
import com.arcadedb.query.sql.parser.ImportDatabaseStatement;
import com.arcadedb.utility.FileUtils;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Recognizes the SQL statement IMPORT DATABASE and refuses its remote sources. */
final class ImportStatement {
  /** IMPORT as the first word, after spaces and comments. */
  private static final Pattern     FIRST_WORD      = Pattern.compile("(?:\\s|/\\*(?s:.*?)\\*/|-- [^\\r\\n]*+)*+import\\b",
      Pattern.CASE_INSENSITIVE);
  private static final Set<String> SOURCE_SETTINGS = Set.of("url", "documents", "vertices", "edges");

  private ImportStatement() {
  }

  /**
   * Whether the statement is an IMPORT DATABASE.
   *
   * @throws ArgumentException if it is one that names an http or https source
   */
  static boolean check(final Database db, final String language, final String text, final Map<String, Object> args) {
    if (!"sql".equalsIgnoreCase(language) || !FIRST_WORD.matcher(text).lookingAt())
      return false;
    if (!(((DatabaseInternal) db).getStatementCache().get(text) instanceof ImportDatabaseStatement statement))
      return false;
    if (statement.url != null)
      checkLocal(statement.url.getUrlString());
    final BasicCommandContext context = new BasicCommandContext();
    context.setDatabase(db);
    context.setInputParameters(args);
    for (final Map.Entry<Expression, Expression> setting : statement.settings.entrySet()) {
      final Expression key = setting.getKey();
      if (SOURCE_SETTINGS.contains(key.isBaseIdentifier() ? key.getDefaultAlias().getStringValue() : key.toString()))
        checkLocal(FileUtils.getStringContent(setting.getValue().execute((Identifiable) null, context)));
    }
    return true;
  }

  private static void checkLocal(final String source) {
    if (source != null && (source.regionMatches(true, 0, "http://", 0, 7) || source.regionMatches(true, 0, "https://", 0, 8)))
      throw new ArgumentException("IMPORT DATABASE reads local files only: http and https sources are not supported");
  }
}
