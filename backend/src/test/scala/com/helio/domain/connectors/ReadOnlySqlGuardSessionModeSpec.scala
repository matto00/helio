package com.helio.domain.connectors

import com.helio.domain.connectors.SessionModeReading.{Known, Unmodelled, Unreadable}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-547 task 3.7 (pure part): the guard lexing in the session's actual escape mode (D2a) and the mysql
 *  `sql_mode` reader. mysql cannot be run in tests, so the reader is exercised through its seam. */
class ReadOnlySqlGuardSessionModeSpec extends AnyWordSpec with Matchers {

  private val Pg    = "postgresql"
  private val Mysql = "mysql"

  private val intoMessage = "Query must be read-only: SELECT ... INTO and other INTO clauses are not permitted"
  private val unmodelledMessage =
    "Query could not be checked: the database session uses an SQL mode the guard cannot analyse"

  private def mysqlMode(nbe: Boolean = false, ansi: Boolean = false, mssql: Boolean = false) =
    Known(MysqlSessionMode(noBackslashEscapes = nbe, ansiQuotes = ansi, mssql = mssql))

  // The real @@SESSION.sql_mode shapes: a comma list with every implied flag expanded.
  private val mssqlModeString =
    "PIPES_AS_CONCAT,ANSI_QUOTES,IGNORE_SPACE,MSSQL,NO_KEY_OPTIONS,NO_TABLE_OPTIONS,NO_FIELD_OPTIONS,NO_AUTO_CREATE_USER"

  "SqlSessionModeReader.parseMysqlSqlMode (the real @@SESSION.sql_mode shape)" should {
    "read the MSSQL comma list, expanded with ANSI_QUOTES, as ansiQuotes + mssql" in {
      SqlSessionModeReader.parseMysqlSqlMode(mssqlModeString) shouldBe mysqlMode(ansi = true, mssql = true)
    }
    "not trust the MSSQL token alone: ANSI_QUOTES is implied" in {
      SqlSessionModeReader.parseMysqlSqlMode("MSSQL") shouldBe mysqlMode(ansi = true, mssql = true)
    }
    "read MSSQL combined with NO_BACKSLASH_ESCAPES" in {
      SqlSessionModeReader.parseMysqlSqlMode(s"$mssqlModeString,NO_BACKSLASH_ESCAPES") shouldBe
        mysqlMode(nbe = true, ansi = true, mssql = true)
    }
    "read ANSI_QUOTES alone and NO_BACKSLASH_ESCAPES alone" in {
      SqlSessionModeReader.parseMysqlSqlMode("ANSI_QUOTES") shouldBe mysqlMode(ansi = true)
      SqlSessionModeReader.parseMysqlSqlMode("NO_BACKSLASH_ESCAPES") shouldBe mysqlMode(nbe = true)
    }
    "read the common server defaults as the plain default mode, case-insensitively" in {
      SqlSessionModeReader.parseMysqlSqlMode("STRICT_TRANS_TABLES,NO_ENGINE_SUBSTITUTION") shouldBe mysqlMode()
      SqlSessionModeReader.parseMysqlSqlMode("only_full_group_by, strict_trans_tables") shouldBe mysqlMode()
      SqlSessionModeReader.parseMysqlSqlMode("") shouldBe mysqlMode()
    }
    "reject (Unmodelled) a flag the guard does not know, naming it in the reading only" in {
      SqlSessionModeReader.parseMysqlSqlMode("STRICT_ALL_TABLES,FUTURE_LEXING_FLAG") shouldBe Unmodelled(Set("FUTURE_LEXING_FLAG"))
    }
    "treat a null or unreadable mode as Unreadable, via the seam" in {
      SqlSessionModeReader.readMysqlWith(() => None) shouldBe Unreadable
      SqlSessionModeReader.readMysqlWith(() => throw new RuntimeException("boom")) shouldBe Unreadable
      SqlSessionModeReader.readMysqlWith(() => Some("ANSI_QUOTES")) shouldBe mysqlMode(ansi = true)
    }
  }

  "ReadOnlySqlGuard.checkInSession mysql MSSQL bracket identifiers" should {
    val mssql = mysqlMode(ansi = true, mssql = true)
    "reject the MSSQL evasion SELECT 1 AS [b'], 2 INTO OUTFILE '/x' -- ']" in {
      val q = "SELECT 1 AS [b'], 2 INTO OUTFILE '/x' -- ']"
      ReadOnlySqlGuard.check(q, Mysql) shouldBe Right(()) // default mode: [ is punctuation and the INTO sits inside a literal
      ReadOnlySqlGuard.checkInSession(q, Mysql, mssql) shouldBe Left(intoMessage)
    }
    "accept the compat bracket identifiers SELECT [it's] FROM t and SELECT 1 AS [a]]b]" in {
      ReadOnlySqlGuard.checkInSession("SELECT [it's] FROM t", Mysql, mssql) shouldBe Right(())
      ReadOnlySqlGuard.checkInSession("SELECT 1 AS [a]]b]", Mysql, mssql) shouldBe Right(())
    }
    "reject the ]] evasion SELECT 1 AS [a]] '] , 2 INTO OUTFILE '/x' -- '" in {
      ReadOnlySqlGuard.checkInSession("SELECT 1 AS [a]] '] , 2 INTO OUTFILE '/x' -- '", Mysql, mssql) shouldBe Left(intoMessage)
    }
    "treat a backslash in a bracket identifier as an ordinary character" in {
      ReadOnlySqlGuard.checkInSession("SELECT [a\\] , 2 INTO OUTFILE '/x' -- ", Mysql, mssql) shouldBe Left(intoMessage)
    }
    "reject an unterminated bracket identifier" in {
      ReadOnlySqlGuard.checkInSession("SELECT [abc", Mysql, mssql).isLeft shouldBe true
    }
    "not open a bracket identifier outside MSSQL mode" in {
      ReadOnlySqlGuard.checkInSession("SELECT a[1] FROM t", Mysql, mysqlMode()) shouldBe Right(())
      ReadOnlySqlGuard.checkInSession("SELECT [b'], 2 INTO OUTFILE '/x' -- ']", Mysql, mysqlMode()) shouldBe Right(())
    }
  }

  "ReadOnlySqlGuard.checkInSession mysql ANSI_QUOTES" should {
    val ansi = mysqlMode(ansi = true)
    "reject the ANSI_QUOTES evasion SELECT 1 AS \"a\\\", 2 INTO OUTFILE '/x' -- \" (no backslash escape in a \"-identifier)" in {
      val q = "SELECT 1 AS \"a\\\", 2 INTO OUTFILE '/x' -- \""
      ReadOnlySqlGuard.check(q, Mysql) shouldBe Right(()) // default mode: one backslash-escaped string -- the old regex also accepts
      ReadOnlySqlGuard.checkInSession(q, Mysql, ansi) shouldBe Left(intoMessage)
    }
    "reject the same evasion under MSSQL, which implies ANSI_QUOTES" in {
      val q = "SELECT 1 AS \"a\\\", 2 INTO OUTFILE '/x' -- \""
      ReadOnlySqlGuard.checkInSession(q, Mysql, mysqlMode(ansi = true, mssql = true)) shouldBe Left(intoMessage)
    }
    "double the quote inside a \"-identifier" in {
      ReadOnlySqlGuard.checkInSession("SELECT 1 AS \"a\"\"b\", 2 FROM t", Mysql, ansi) shouldBe Right(())
    }
  }

  "ReadOnlySqlGuard.checkInSession mysql NO_BACKSLASH_ESCAPES" should {
    val nbe = mysqlMode(nbe = true)
    "reject SELECT 'a\\' INTO OUTFILE '/tmp/x' -- ' (the backslash does not escape the quote)" in {
      val q = "SELECT 'a\\' INTO OUTFILE '/tmp/x' -- '"
      ReadOnlySqlGuard.check(q, Mysql) shouldBe Right(()) // default mode: backslash escapes, the INTO is inside the literal
      ReadOnlySqlGuard.checkInSession(q, Mysql, nbe) shouldBe Left(intoMessage)
    }
    "accept SELECT 'a\\' AS a in this mode" in {
      ReadOnlySqlGuard.checkInSession("SELECT 'a\\' AS a", Mysql, nbe) shouldBe Right(())
    }
  }

  "ReadOnlySqlGuard.checkInSession postgresql standard_conforming_strings" should {
    val off = Known(PgSessionMode(standardConformingStrings = false))
    val on  = Known(PgSessionMode(standardConformingStrings = true))
    val q   = "SELECT 'a\\', ' INTO t5 -- '"
    "accept the query in the default mode (one literal then an output literal)" in {
      ReadOnlySqlGuard.check(q, Pg) shouldBe Right(())
      ReadOnlySqlGuard.checkInSession(q, Pg, on) shouldBe Right(())
    }
    "reject it when backslash escapes apply (scs=off)" in {
      ReadOnlySqlGuard.checkInSession(q, Pg, off) shouldBe Left(intoMessage)
    }
  }

  "ReadOnlySqlGuard.checkInSession with a mode it cannot read" should {
    val combo = "SELECT 1 AS [a'] , 'b\\' , 2 INTO OUTFILE '/x' -- '"
    "reject the MSSQL x NO_BACKSLASH_ESCAPES combination evasion by trying every COMBINATION of modelled flags" in {
      ReadOnlySqlGuard.checkInSession(combo, Mysql, mysqlMode(ansi = true, mssql = true, nbe = true)) shouldBe Left(intoMessage)
      ReadOnlySqlGuard.checkInSession(combo, Mysql, Unreadable) shouldBe Left(intoMessage)
    }
    "have the combination evasion look clean in every other single mode (so a per-flag loop is not enough)" in {
      val others = Seq(mysqlMode(), mysqlMode(nbe = true), mysqlMode(ansi = true), mysqlMode(ansi = true, mssql = true))
      for (m <- others) withClue(s"$m: ") { ReadOnlySqlGuard.checkInSession(combo, Mysql, m) shouldBe Right(()) }
    }
    "reject the postgresql scs=off evasion when the setting is unreadable" in {
      ReadOnlySqlGuard.checkInSession("SELECT 'a\\', ' INTO t5 -- '", Pg, Unreadable) shouldBe Left(intoMessage)
    }
    "accept a clean query under every mode" in {
      ReadOnlySqlGuard.checkInSession("SELECT a, b FROM t", Mysql, Unreadable) shouldBe Right(())
      ReadOnlySqlGuard.checkInSession("SELECT a, b FROM t", Pg, Unreadable) shouldBe Right(())
    }
    "ignore a mode that does not lex the query cleanly, but reject if none does" in {
      // 'a\' is unterminated unless backslashes do not escape; the NO_BACKSLASH_ESCAPES lexing is the clean one
      ReadOnlySqlGuard.checkInSession("SELECT 'a\\'", Mysql, Unreadable) shouldBe Right(())
      ReadOnlySqlGuard.checkInSession("SELECT 'abc", Mysql, Unreadable).isLeft shouldBe true
    }
    "reject on a flag the guard does not model (fail closed), whatever the query" in {
      ReadOnlySqlGuard.checkInSession("SELECT 1", Mysql, Unmodelled(Set("FUTURE_LEXING_FLAG"))) shouldBe Left(unmodelledMessage)
    }
    "still apply the raw keyword check first" in {
      ReadOnlySqlGuard.checkInSession("DROP TABLE t", Mysql, Unreadable).left.toOption.exists(_.startsWith("Query contains DDL/DML")) shouldBe true
    }
  }
}
