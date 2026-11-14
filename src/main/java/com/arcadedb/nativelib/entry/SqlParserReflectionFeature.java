package com.arcadedb.nativelib.entry;

import com.arcadedb.query.sql.parser.SimpleNode;

import org.graalvm.nativeimage.hosted.Feature;
import org.graalvm.nativeimage.hosted.RuntimeReflection;

/**
 * Registers every reachable class of the SQL parse tree, with all its declared fields, for reflection.
 *
 * <p>The engine's {@code SqlAstInspector} walks a parsed statement reflectively, through {@code getDeclaredFields()} of
 * every node (a {@link SimpleNode}) and of the plain holder classes the parser keeps between nodes, all in package
 * {@code com.arcadedb.query.sql.parser}. A native image answers that for a registered class only, and a field an engine
 * release adds (26.12.1 added {@code SelectStatement.facets}) failed every SELECT with
 * {@code MissingReflectionRegistrationError} while the metadata listed fields by name. Driven by reachability instead,
 * the registration follows whatever the engine version on the class path declares.
 */
public final class SqlParserReflectionFeature implements Feature {
  static final String PARSER_PACKAGE = "com.arcadedb.query.sql.parser.";

  @Override
  public String getDescription() {
    return "Registers the SQL parse tree classes and their declared fields for the engine's reflective AST walk";
  }

  @Override
  public void beforeAnalysis(final BeforeAnalysisAccess access) {
    // Object, not SimpleNode: the holder classes the walk also visits are not nodes
    access.registerSubtypeReachabilityHandler(SqlParserReflectionFeature::onReachable, Object.class);
  }

  static boolean isParseTreeClass(final Class<?> type) {
    return !type.isArray() && (type.getName().startsWith(PARSER_PACKAGE) || SimpleNode.class.isAssignableFrom(type));
  }

  private static void onReachable(final DuringAnalysisAccess access, final Class<?> type) {
    if (!isParseTreeClass(type))
      return;
    RuntimeReflection.register(type);
    RuntimeReflection.registerAllDeclaredFields(type);
    RuntimeReflection.register(type.getDeclaredFields());
  }
}
