package com.arcadedb.nativelib;

import com.arcadedb.database.Database;
import com.arcadedb.database.DatabaseFactory;
import com.arcadedb.query.sql.executor.Result;
import com.arcadedb.query.sql.executor.ResultSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class EngineSmokeTest {
  @Test
  void createsAndQueriesADatabase(@TempDir final Path dir) {
    final DatabaseFactory factory = new DatabaseFactory(TempDirs.newDbPath(dir));
    final Database db = factory.create();
    try {
      db.command("sql", "CREATE DOCUMENT TYPE T");
      db.transaction(() -> db.newDocument("T").set("name", "x").save());
      try (final ResultSet rs = db.query("sql", "SELECT count(*) AS c FROM T")) {
        final Result row = rs.next();
        assertThat(row.<Long>getProperty("c")).isEqualTo(1L);
      }
    } finally {
      db.close();
      factory.close();
    }
  }
}
