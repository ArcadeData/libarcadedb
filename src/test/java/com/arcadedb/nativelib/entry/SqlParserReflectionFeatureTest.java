package com.arcadedb.nativelib.entry;

import com.arcadedb.query.sql.executor.ResultSet;
import com.arcadedb.query.sql.parser.AlterTypeStatement;
import com.arcadedb.query.sql.parser.OrderByItem;
import com.arcadedb.query.sql.parser.SelectStatement;
import com.arcadedb.query.sql.parser.SimpleNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SqlParserReflectionFeatureTest {
  @Test
  void selectsTheNodesAndHoldersOfTheParseTree() {
    assertThat(SqlParserReflectionFeature.isParseTreeClass(SimpleNode.class)).isTrue();
    assertThat(SqlParserReflectionFeature.isParseTreeClass(SelectStatement.class)).isTrue();
    // holders the AST walk visits that are not nodes, one of them nested
    assertThat(SimpleNode.class.isAssignableFrom(OrderByItem.class)).isFalse();
    assertThat(SqlParserReflectionFeature.isParseTreeClass(OrderByItem.class)).isTrue();
    assertThat(SqlParserReflectionFeature.isParseTreeClass(AlterTypeStatement.Item.class)).isTrue();
  }

  @Test
  void leavesEverythingElseAlone() {
    assertThat(SqlParserReflectionFeature.isParseTreeClass(String.class)).isFalse();
    assertThat(SqlParserReflectionFeature.isParseTreeClass(ResultSet.class)).isFalse();
    assertThat(SqlParserReflectionFeature.isParseTreeClass(SelectStatement[].class)).isFalse();
  }
}
