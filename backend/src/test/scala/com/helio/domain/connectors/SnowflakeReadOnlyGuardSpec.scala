package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-542 D5 layer 1: the Snowflake mode of the read-only guard. Each refusal names its own message, so a rule that stops firing is visible even when
 *  another rule would still refuse the text. */
class SnowflakeReadOnlyGuardSpec extends AnyWordSpec with Matchers {

  import SnowflakeSqlGuard._

  private def check(q: String) = ReadOnlySqlGuard.check(q, ReadOnlySqlGuard.Snowflake)

  private def refused(message: String, queries: String*): Unit =
    queries.foreach(q => withClue(s"<$q>: ")(check(q) shouldBe Left(message)))

  private def accepted(queries: String*): Unit =
    queries.foreach(q => withClue(s"<$q>: ")(check(q) shouldBe Right(())))

  "the snowflake guard" should {
    "accept a SELECT, a WITH and a parenthesised query, with the Snowflake forms an ordinary read uses" in {
      accepted(
        "SELECT 1",
        "select * from db.sch.tbl",
        "WITH a AS (SELECT 1 AS x) SELECT x FROM a",
        "(SELECT 1) UNION ALL (SELECT 2)",
        "SELECT \"Weird ; Name\" FROM \"my \"\"db\"\"\".t",
        "SELECT a::VARCHAR, b:path.sub[0] FROM t QUALIFY ROW_NUMBER() OVER (PARTITION BY a ORDER BY b) = 1",
        "SELECT 1;",
        "SELECT 1; -- done",
        "SELECT 1 -- trailing comment with ; and ( and @",
        "SELECT /* ; @ CALL INTO */ 1",
        "SELECT * FROM t WHERE handle = '@bob'",
        "SELECT EXTRACT(YEAR FROM '2024-01-01'::DATE)",
        "SELECT 'it''s', 'back\\'slash ; still inside', $$dollar ; ' text$$ FROM t",
        "SELECT $1, $2 FROM t",
        "SELECT 'a // b -- c /* d', \"x//y\" FROM t",
        "SELECT * FROM TABLE(my_table_function(1))",
        "SELECT * FROM t WHERE url = 'https://example.com/a'",
        "SELECT TABLE_NAME FROM t"
      )
    }

    "keep the seven DDL and DML words refused anywhere in the text" in {
      refused(ReadOnlySqlGuard.DdlDmlMessage, "SELECT 1; DROP TABLE t", "SELECT 'delete' FROM t", "SELECT 1 /* insert */", "CREATE TABLE t (a INT)")
    }

    "refuse ->> anywhere, inside a string and a comment too" in {
      refused(
        ChainMessage,
        "SELECT 1 ->> GRANT ROLE r TO USER u",
        "SELECT '->>' FROM t",
        "SELECT 1 /* ->> */",
        "SELECT 1 -- ->> SELECT 2",
        "SELECT $$ ->> $$",
        "SELECT \"->>\" FROM t"
      )
    }

    "refuse SYSTEM$ anywhere in any case, inside a string and a comment too" in {
      refused(
        SystemFunctionMessage,
        "SELECT SYSTEM$CANCEL_QUERY('x')",
        "SELECT system$typeof(1)",
        "SELECT 'SYSTEM$WAIT' FROM t",
        "SELECT 1 /* System$abort */",
        "SELECT \"SYSTEM$X\"(1)"
      )
    }

    "accept only a statement that starts with SELECT, WITH or an opening parenthesis" in {
      refused(StartMessage, "EXECUTE IMMEDIATE $$ x $$", "SHOW TABLES", "DESCRIBE TABLE t", "CALL p()", "USE ROLE r", "GRANT ROLE r TO USER u", "", "  -- only a comment", "'SELECT'", "EXPLAIN SELECT 1")
    }

    "require balanced parentheses, never closing below the statement" in {
      refused(ParenthesesMessage, "SELECT 1) , (SELECT 2", "SELECT (1", "SELECT 1)", "(SELECT 1))", "SELECT ')' , (1")
    }

    "refuse a second statement" in {
      refused(ReadOnlySqlGuard.StackedMessage, "SELECT 1; SELECT 2", "SELECT 1;;", "SELECT 1; -- c\n SELECT 2", "SELECT 'a'; SELECT 'b'")
    }

    "refuse CALL, AS PROCEDURE and INTO as code" in {
      refused(CallMessage, "WITH x AS (SELECT 1) CALL p()", "SELECT call FROM t")
      refused(ProcedureMessage, "WITH p AS PROCEDURE () RETURNS INT LANGUAGE SQL AS $$ x $$ SELECT 1", "WITH p AS /* c */ procedure () SELECT 1")
      refused(ReadOnlySqlGuard.IntoMessage, "SELECT a INTO b FROM t", "SELECT 1 AS into FROM t")
    }

    "refuse IDENTIFIER( and TABLE( with a string or a variable" in {
      refused(IdentifierMessage, "SELECT * FROM IDENTIFIER('t')", "SELECT * FROM identifier ($v)", "SELECT identifier /* c */ (1)")
      refused(TableLiteralMessage, "SELECT * FROM TABLE('t')", "SELECT * FROM table ( $$t$$ )", "SELECT * FROM TABLE($v)", "SELECT * FROM TABLE(:v)", "SELECT * FROM TABLE(?)", "SELECT * FROM TABLE\u00a0('t')")
    }

    "refuse staged files: @ as code, or a stage or cloud URL string directly after FROM or JOIN" in {
      refused(
        StageMessage,
        "SELECT * FROM @stage/file.csv",
        "SELECT $1 FROM @~/staged",
        "SELECT * FROM t, @other",
        "SELECT * FROM '@my stage/file.csv'",
        "SELECT * FROM t JOIN '@s/f' ON 1 = 1",
        "SELECT * FROM 's3://bucket/key'",
        "SELECT * FROM 'azure://acct.blob.core.windows.net/c/f'",
        "SELECT * FROM $$gcs://bucket/key$$",
        "SELECT * FROM /* c */ '@s/f'"
      )
    }

    "refuse text it cannot read with certainty" in {
      refused(
        UnsureMessage,
        "SELECT 1 // comment",
        "SELECT 1 /* a /* nested */ */",
        "SELECT 1 -- c\rDELETE_ME",
        "SELECT a$$ x $$",
        "SELECT 1$$x$$"
      )
      refused(ReadOnlySqlGuard.UnterminatedMessage, "SELECT 'a", "SELECT \"a", "SELECT $$a", "SELECT /* a", "SELECT 'a\\'")
    }

    "read strings, comments and dollar quotes as Snowflake does, so a second statement cannot hide behind them" in {
      refused(ReadOnlySqlGuard.StackedMessage, "SELECT $$a$$; SELECT 2", "SELECT 'a\\\\'; SELECT 2", "SELECT 'a'''; SELECT 2", "SELECT \"a\"\"\"; SELECT 2", "SELECT /* ' */ 1; SELECT 2", "SELECT 1 -- '\n; SELECT 2")
    }

    "give back the statement to send without its trailing semicolon, otherwise as written" in {
      statement("SELECT 1;") shouldBe Right("SELECT 1")
      statement("SELECT ';' ; -- c") shouldBe Right("SELECT ';'  -- c")
      statement("  SELECT\n 1  ") shouldBe Right("  SELECT\n 1  ")
      statement("SELECT 1 ->> x").isLeft shouldBe true
    }

    "never quote the query in a refusal" in {
      for (q <- Seq("SELECT 'SECRETVALUE' ->> x", "SELECT SECRETVALUE FROM @SECRETVALUE", "SECRETVALUE"))
        check(q).left.toOption.get should not include "SECRETVALUE"
    }
  }
}
