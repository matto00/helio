package com.helio.domain.connectors

import com.helio.domain.connectors.SessionModeReading.{Known, Unreadable}
import org.scalatest.EitherValues
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class SqlCursorQuerySpec extends AnyWordSpec with Matchers with EitherValues {

  private val Pg    = "postgresql"
  private val My    = "mysql"
  private val Both  = Vector(Pg, My)

  private def statement(query: String, dialect: String): String = SqlCursorQuery.parse(query, dialect).value.statement
  private def refusal(query: String, dialect: String): String   = SqlCursorQuery.parse(query, dialect).left.value

  "a wrapped query" should {
    "stand on lines of its own, with the column quoted in the dialect's way and the value as a parameter" in {
      val pg = SqlCursorQuery.parse("SELECT * FROM t", Pg).value
      pg.probe shouldBe "SELECT * FROM (\nSELECT * FROM t\n) helio_rows WHERE 1 = 0"
      pg.nulls("id") shouldBe "SELECT 1 FROM (\nSELECT * FROM t\n) helio_rows WHERE \"id\" IS NULL LIMIT 1"
      pg.newest("id", 5) shouldBe "SELECT * FROM (\nSELECT * FROM t\n) helio_rows ORDER BY \"id\" DESC LIMIT 5"
      pg.from("id", 5) shouldBe "SELECT * FROM (\nSELECT * FROM t\n) helio_rows WHERE \"id\" >= ? ORDER BY \"id\" ASC LIMIT 5"
      SqlCursorQuery.parse("SELECT * FROM t", My).value.from("id", 5) shouldBe
        "SELECT * FROM (\nSELECT * FROM t\n) helio_rows WHERE `id` >= ? ORDER BY `id` ASC LIMIT 5"
    }

    "double the quote character inside a column name" in {
      SqlCursorQuery.parse("SELECT 1", Pg).value.nulls("a\"b`c") should include("WHERE \"a\"\"b`c\" IS NULL")
      SqlCursorQuery.parse("SELECT 1", My).value.nulls("a\"b`c") should include("WHERE `a\"b``c` IS NULL")
    }

    "pass the read-only guard in every form" in Both.foreach { dialect =>
      val q = SqlCursorQuery.parse("WITH a AS (SELECT 1 AS id) SELECT * FROM a; -- newest", dialect).value
      Vector(q.probe, q.nulls("id"), q.newest("id", 3), q.from("id", 3)).foreach(sql => ReadOnlySqlGuard.check(sql, dialect) shouldBe Right(()))
    }
  }

  "a trailing semicolon or comment" should {
    "be cut or left harmless" in Both.foreach { dialect =>
      statement("SELECT 1;", dialect) shouldBe "SELECT 1"
      statement("SELECT 1 ; \n", dialect) shouldBe "SELECT 1  \n"
      statement("SELECT 1; -- newest orders", dialect) shouldBe "SELECT 1 -- newest orders"
      statement("SELECT 1 -- newest; orders", dialect) shouldBe "SELECT 1 -- newest; orders"
      statement("SELECT ';' AS a /* ; */;", dialect) shouldBe "SELECT ';' AS a /* ; */"
    }

    "not let a second semicolon through" in {
      refusal("SELECT 1;;", Pg) shouldBe ReadOnlySqlGuard.StackedMessage
      refusal("SELECT 1; SELECT 2", My) shouldBe ReadOnlySqlGuard.StackedMessage
    }

    "be read in the session's own escape mode" in {
      // In mysql's default mode the backslash escapes the quote, so the `;` is inside the literal; without escapes it ends the statement.
      val query = "SELECT 'a\\';' AS x;"
      SqlCursorQuery.parse(query, My).value.statement shouldBe "SELECT 'a\\';' AS x"
      SqlCursorQuery.parse("SELECT 'a\\';", My, Some(Known(MysqlSessionMode(noBackslashEscapes = true, ansiQuotes = false, mssql = false))))
        .value.statement shouldBe "SELECT 'a\\'"
      SqlCursorQuery.parse("SELECT 'a\\';", My).left.value shouldBe ReadOnlySqlGuard.UnterminatedMessage
      // An unread mode: every mode that can lex the text has to agree.
      SqlCursorQuery.parse("SELECT 1;", My, Some(Unreadable)).value.statement shouldBe "SELECT 1"
      SqlCursorQuery.parse("SELECT 'a\\'';' LIMIT 1 -- '", My, Some(Unreadable)).isLeft shouldBe true
    }
  }

  "a top-level LIMIT, OFFSET or FETCH" should {
    "be refused, also when the whole statement stands in parentheses" in {
      Vector("SELECT * FROM t LIMIT 100", "select * from t order by id limit 100;", "((SELECT * FROM t LIMIT 1))",
        "SELECT * FROM t FETCH FIRST 5 ROWS ONLY", "(SELECT 1) UNION (SELECT 2) LIMIT 1", "((SELECT 1) UNION (SELECT 2) LIMIT 1)").foreach { q =>
        Both.foreach(d => withClue(s"$d $q: ")(refusal(q, d) shouldBe SqlSyncMessages.Limited))
      }
      refusal("SELECT * FROM t OFFSET 5", Pg) shouldBe SqlSyncMessages.Limited
    }

    "be allowed inside a subquery, a literal, a comment or a quoted name" in {
      Vector("SELECT * FROM (SELECT * FROM t LIMIT 5) s", "WITH a AS (SELECT 1 LIMIT 1) SELECT * FROM a ORDER BY 1",
        "(SELECT 1) UNION (SELECT 2 LIMIT 1)", "SELECT 'limit' AS a -- limit 1", "SELECT limited, fetched FROM t").foreach { q =>
        Both.foreach(d => withClue(s"$d $q: ")(SqlCursorQuery.parse(q, d).isRight shouldBe true))
      }
      SqlCursorQuery.parse("SELECT \"offset\" FROM t", Pg).isRight shouldBe true
      // mysql has no OFFSET without LIMIT, and `offset` is an ordinary column name there.
      SqlCursorQuery.parse("SELECT offset FROM t", My).isRight shouldBe true
    }
  }

  "parentheses around the whole statement" should {
    "count only as far as they wrap all of it, however they are nested" in Both.foreach { d =>
      Vector("(((SELECT 1 LIMIT 1)))", "((SELECT 1) LIMIT 1)", "(((SELECT 1 LIMIT 1) ))", "((SELECT 1 LIMIT (1)))",
        "(((SELECT 1) UNION (SELECT 2)) LIMIT 1)", "((SELECT 1) UNION (SELECT 2)) LIMIT 1", "(((SELECT 1) LIMIT 1) )").foreach(q =>
        withClue(s"$d $q: ")(refusal(q, d) shouldBe SqlSyncMessages.Limited))
      Vector("((SELECT 1 LIMIT 1) UNION (SELECT 2))", "((SELECT 1) UNION (SELECT 2 LIMIT 1))", "(SELECT 1) UNION ((SELECT 2 LIMIT 1))",
        "((SELECT 1 LIMIT 1)) UNION SELECT 2", "SELECT (SELECT (SELECT 1 LIMIT 1))", "((SELECT 1 FROM (SELECT 2 LIMIT 1) s))",
        "(((SELECT 1 LIMIT 1) ) UNION ((SELECT 2)))", "((SELECT (1)))", "()", "((()))").foreach(q =>
        withClue(s"$d $q: ")(SqlCursorQuery.parse(q, d).isRight shouldBe true))
      Vector("((SELECT 1)", "(SELECT 1))", "(SELECT 1)) ((", "(((", "((SELECT 1 LIMIT 1)))").foreach(q =>
        withClue(s"$d $q: ")(refusal(q, d) shouldBe SqlSyncMessages.Parentheses))
      refusal(")SELECT 1(", d) shouldBe SqlSyncMessages.NotPlainSelect
    }
  }

  "a limiting word after a qualifier dot" should {
    "be a column's name" in {
      Vector("SELECT t.offset, t.limit, t.fetch FROM t", "SELECT t . offset FROM t", "SELECT \"t\".offset FROM t ORDER BY t.limit").foreach(q =>
        withClue(s"$q: ")(SqlCursorQuery.parse(q, Pg).isRight shouldBe true))
      SqlCursorQuery.parse("SELECT `t`.limit FROM t", My).isRight shouldBe true
    }

    "stay a limit after a number" in Both.foreach { d =>
      Vector("SELECT 1.LIMIT 5", "SELECT 1 .LIMIT 5").foreach(q => withClue(s"$d $q: ")(refusal(q, d) shouldBe SqlSyncMessages.Limited))
    }
  }

  "a query that cannot be wrapped" should {
    "be refused when it does not start with SELECT, WITH or a parenthesis" in Both.foreach { d =>
      Vector("SHOW TABLES", "VALUES (1)", "TABLE t", "EXPLAIN SELECT 1", "", "  -- only a comment").foreach(q =>
        withClue(s"$d '$q': ")(refusal(q, d) shouldBe SqlSyncMessages.NotPlainSelect))
      SqlCursorQuery.parse("  /* a */ (SELECT 1)", d).isRight shouldBe true
    }

    "be refused when its parentheses do not match" in Both.foreach { d =>
      Vector("SELECT (1", "SELECT 1)", "SELECT 1) AS x, (2", "SELECT 1) helio_rows WHERE (1=1").foreach(q =>
        withClue(s"$d $q: ")(refusal(q, d) shouldBe SqlSyncMessages.Parentheses))
      SqlCursorQuery.parse("SELECT ')' AS a", d).isRight shouldBe true
    }

    "be refused when it is unterminated" in Both.foreach { d =>
      refusal("SELECT 1 /* open", d) shouldBe ReadOnlySqlGuard.UnterminatedMessage
    }
  }

  "column names of a result" should {
    "count as double only when they are the same" in {
      SqlCursorQuery.duplicateName(Vector("id", "a", "id")) shouldBe true
      SqlCursorQuery.duplicateName(Vector("id", "ID", "a")) shouldBe false
      SqlCursorQuery.duplicateName(Vector.empty) shouldBe false
    }
  }
}
