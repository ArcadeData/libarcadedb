package com.arcadedb.nativelib;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The full-text (Lucene) and vector (jvector) indexes through the library facade; the trace profile records their metadata here. */
class IndexSearchTest {
  @AfterEach
  void shutdown() {
    NativeLibApi.shutdown();
  }

  private static long session(final Path dir) {
    return NativeLibApi.openSession(NativeLibApi.openDatabase(TempDirs.newDbPath(dir), NativeLibApi.OPEN_CREATE));
  }

  private static void run(final long session, final String text, final long params) {
    NativeLibApi.closeCursor(NativeLibApi.command(session, "sql", text, params));
  }

  private static List<String> strings(final long session, final String text, final long params, final String column) {
    final List<String> out = new ArrayList<>();
    final long c = NativeLibApi.query(session, "sql", text, params);
    for (long row = NativeLibApi.next(c); row != 0; row = NativeLibApi.next(c))
      out.add(new String(NativeLibApi.valueUtf8(NativeLibApi.mapGet(row, column)), StandardCharsets.UTF_8));
    NativeLibApi.closeCursor(c);
    return out;
  }

  @Test
  void fullTextIndexIsSearchable(@TempDir final Path dir) {
    final long s = session(dir);
    run(s, "CREATE DOCUMENT TYPE Article", 0);
    run(s, "CREATE PROPERTY Article.title STRING", 0);
    run(s, "CREATE PROPERTY Article.content STRING", 0);
    run(s, "CREATE INDEX ON Article (content) FULL_TEXT", 0);
    run(s, "INSERT INTO Article SET title = 'one', content = 'Java is a programming language'", 0);
    run(s, "INSERT INTO Article SET title = 'two', content = 'ArcadeDB is a multi-model database'", 0);
    run(s, "INSERT INTO Article SET title = 'three', content = 'Java database drivers'", 0);
    final long p = NativeLibApi.paramsNew();
    NativeLibApi.putString(p, "q", "+java +database");
    assertThat(strings(s, "SELECT title FROM Article WHERE SEARCH_INDEX('Article[content]', :q) = true", p, "title")).containsExactly(
        "three");
    NativeLibApi.paramsFree(p);
    assertThat(strings(s, "SELECT title FROM Article WHERE SEARCH_INDEX('Article[content]', 'java') = true ORDER BY title", 0,
        "title")).containsExactly("one", "three");
  }

  @Test
  void namedAnalyzerIndexStemsEnglish(@TempDir final Path dir) {
    final long s = session(dir);
    run(s, "CREATE DOCUMENT TYPE Art", 0);
    run(s, "CREATE PROPERTY Art.content STRING", 0);
    run(s, "CREATE INDEX ON Art (content) FULL_TEXT METADATA {\"analyzer\":\"org.apache.lucene.analysis.en.EnglishAnalyzer\"}", 0);
    run(s, "INSERT INTO Art SET content = 'Databases are running'", 0);
    assertThat(strings(s, "SELECT content FROM Art WHERE SEARCH_INDEX('Art[content]', 'database') = true", 0, "content"))
        .containsExactly("Databases are running");
  }

  private static long firstInt(final long session, final String text, final String column) {
    final long c = NativeLibApi.query(session, "sql", text, 0);
    final long row = NativeLibApi.next(c);
    final long value = NativeLibApi.valueInt(NativeLibApi.mapGet(row, column));
    NativeLibApi.closeCursor(c);
    return value;
  }

  @Test
  void mathFunctionsCallJavaLangMath(@TempDir final Path dir) {
    final long s = session(dir);
    assertThat(firstInt(s, "SELECT math_abs(-7) AS n", "n")).isEqualTo(7L);
    assertThat(firstInt(s, "SELECT math_max(3, 9) AS n", "n")).isEqualTo(9L);
  }

  @Test
  void vectorIndexAnswersNearestNeighbours(@TempDir final Path dir) {
    final long s = session(dir);
    run(s, "CREATE DOCUMENT TYPE Doc", 0);
    run(s, "CREATE PROPERTY Doc.name STRING", 0);
    run(s, "CREATE PROPERTY Doc.embedding ARRAY_OF_FLOATS", 0);
    run(s, "CREATE INDEX ON Doc (embedding) LSM_VECTOR METADATA {dimensions: 3, similarity: 'COSINE'}", 0);
    final String[] names = { "x", "y", "z" };
    final float[][] vectors = { { 1f, 0f, 0f }, { 0f, 1f, 0f }, { 0f, 0f, 1f } };
    for (int i = 0; i < names.length; i++) {
      final long p = NativeLibApi.paramsNew();
      NativeLibApi.putString(p, "n", names[i]);
      NativeLibApi.putVector(p, "e", vectors[i]);
      run(s, "INSERT INTO Doc SET name = :n, embedding = :e", p);
      NativeLibApi.paramsFree(p);
    }
    final long p = NativeLibApi.paramsNew();
    NativeLibApi.putVector(p, "q", new float[] { 0.1f, 0.9f, 0.0f });
    assertThat(strings(s, "SELECT name, distance FROM (SELECT expand(vectorNeighbors('Doc[embedding]', :q, 2)))", p, "name"))
        .containsExactly("y", "x");
    NativeLibApi.paramsFree(p);
  }
}
