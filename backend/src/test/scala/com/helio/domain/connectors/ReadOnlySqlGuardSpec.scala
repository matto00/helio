package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets

/** HEL-547: the shared read-only guard. Compat corpus (old-regex oracle accepts AND the guard accepts, per dialect),
 *  evasion corpus (guard rejects), the owner-approved mysql executable-comment deviation list, the superset property
 *  and the rule-by-rule tests the mutation runs (tasks.md 3.3) target. Each case is one dialect-tagged test entry. */
class ReadOnlySqlGuardSpec extends AnyWordSpec with Matchers {

  private val Pg    = "postgresql"
  private val Mysql = "mysql"

  /** The previous `SqlConnectorDriver.checkQuery`, copied verbatim as the compat oracle. */
  private val oldRegex = """(?i)\b(CREATE|DROP|ALTER|DELETE|INSERT|UPDATE|TRUNCATE)\b""".r
  private def oldAccepts(q: String): Boolean = oldRegex.findFirstIn(q).isEmpty

  private val oldMessage =
    "Query contains DDL/DML keywords (CREATE, DROP, ALTER, DELETE, INSERT, UPDATE, TRUNCATE) which are not permitted"
  private val stackedMessage = "Query must be a single statement: statements separated by ';' are not permitted"
  private val intoMessage    = "Query must be read-only: SELECT ... INTO and other INTO clauses are not permitted"
  private val unterminatedMessage =
    "Query could not be checked: it contains an unterminated string, quoted identifier or comment"
  private val execCommentMessage =
    "Query contains a MySQL executable comment (/*! or /*M!), which is not permitted: remove the comment"
  private def keywordMessage(k: String) = s"Query must be read-only: $k statements are not permitted"

  private def compat(dialect: String, queries: Seq[String]): Unit =
    queries.foreach { q =>
      s"[$dialect] keeps accepting (old accepts AND new accepts): $q" in {
        withClue("the compat corpus entry must be one the OLD regex accepted: ") { oldAccepts(q) shouldBe true }
        ReadOnlySqlGuard.check(q, dialect) shouldBe Right(())
      }
    }

  private def evasion(dialect: String, queries: Seq[String]): Unit =
    queries.foreach { q =>
      s"[$dialect] rejects: $q" in {
        ReadOnlySqlGuard.check(q, dialect).isLeft shouldBe true
      }
    }

  private def rejectedWith(dialect: String, message: String, queries: Seq[String]): Unit =
    queries.foreach { q =>
      s"[$dialect] rejects with '${message.take(40)}...': $q" in {
        ReadOnlySqlGuard.check(q, dialect) shouldBe Left(message)
      }
    }

  "ReadOnlySqlGuard superset of the old keyword check" should {
    val oldRejected = Seq(
      "CREATE TABLE foo (id INT)", "DROP TABLE foo", "ALTER TABLE foo ADD COLUMN bar TEXT", "DELETE FROM foo WHERE id = 1",
      "INSERT INTO foo VALUES (1)", "UPDATE foo SET bar = 1", "TRUNCATE TABLE foo", "create table foo (id int)",
      "drop table foo", "Delete From foo", "SELECT 'please delete me' AS note", "SELECT 1 /* drop */",
      "SELECT 1 -- delete", "SELECT \"update\" FROM t"
    )
    for (d <- Seq(Pg, Mysql, "oracle"); q <- oldRejected)
      s"[$d] still rejects with the identical old message: $q" in {
        ReadOnlySqlGuard.check(q, d) shouldBe Left(oldMessage)
      }

    "[mysql] rejects SELECT 1 /*!50000 DELETE */ with the OLD message (raw regex runs first)" in {
      ReadOnlySqlGuard.check("SELECT 1 /*!50000 DELETE */", Mysql) shouldBe Left(oldMessage)
    }

    val oldAccepted = Seq(
      "SELECT id, name FROM users", "SELECT updated_at FROM events", "SELECT deleted_flag FROM records",
      "SELECT inserted_by FROM logs", "SELECT truncate_id FROM archive_truncates"
    )
    for (d <- Seq(Pg, Mysql); q <- oldAccepted)
      s"[$d] keeps accepting word-boundary look-alikes: $q" in { ReadOnlySqlGuard.check(q, d) shouldBe Right(()) }
  }

  "ReadOnlySqlGuard stacked statements (D3)" should {
    for (d <- Seq(Pg, Mysql)) {
      s"[$d] rejects two statements" in { ReadOnlySqlGuard.check("SELECT 1; SELECT 2", d) shouldBe Left(stackedMessage) }
      s"[$d] rejects a comment-hidden stacked write" in {
        ReadOnlySqlGuard.check("SELECT 1 /* x */ ; grant all on t to public", d).isLeft shouldBe true
      }
      s"[$d] rejects SET ...; SELECT" in { ReadOnlySqlGuard.check("SET search_path = a; SELECT 1", d).isLeft shouldBe true }
      s"[$d] does not treat ; inside a literal, quoted identifier or comment as a separator" in {
        ReadOnlySqlGuard.check("SELECT ';' AS s /* ; */ FROM t;", d) shouldBe Right(())
        ReadOnlySqlGuard.check("SELECT 'a;b' AS s -- ; x", d) shouldBe Right(())
      }
      s"[$d] accepts a trailing ; and trailing blank statements" in {
        ReadOnlySqlGuard.check("SELECT 1;", d) shouldBe Right(())
        ReadOnlySqlGuard.check("SELECT 1; ; /* c */ ;", d) shouldBe Right(())
      }
    }
    "[postgresql] nested comments hide a ; the way the server reads them" in {
      ReadOnlySqlGuard.check("SELECT 1 /* /* */ ; SELECT 2 */", Pg) shouldBe Right(())
    }
    "[mysql] comments do not nest: the first */ ends the comment, exposing the stacked statement" in {
      ReadOnlySqlGuard.check("SELECT 1 /* /* */ ; SELECT 2 */", Mysql) shouldBe Left(stackedMessage)
    }
  }

  "ReadOnlySqlGuard leading keyword denylist (D4)" should {
    val leading = Seq(
      "MERGE", "COPY", "GRANT", "REVOKE", "REASSIGN", "DO", "VACUUM", "CLUSTER", "REINDEX", "REFRESH", "COMMENT",
      "SECURITY", "IMPORT", "LOAD", "REPLACE", "RENAME", "LOCK", "UNLOCK", "FLUSH", "KILL", "SHUTDOWN", "INSTALL",
      "UNINSTALL", "CHECKPOINT", "PURGE", "OPTIMIZE", "REPAIR", "EXECUTE", "DEALLOCATE", "FETCH", "MOVE", "CLOSE",
      "HANDLER", "RELEASE", "SET", "RESET", "PREPARE", "BEGIN", "START", "COMMIT", "ROLLBACK", "SAVEPOINT", "DECLARE",
      "DISCARD", "LISTEN", "NOTIFY", "UNLISTEN", "USE", "SIGNAL", "RESIGNAL"
    )
    for (d <- Seq(Pg, Mysql); k <- leading)
      s"[$d] rejects a leading $k with the curated message" in {
        ReadOnlySqlGuard.check(s"${k.toLowerCase} x y", d) shouldBe Left(keywordMessage(k))
      }
    for (d <- Seq(Pg, Mysql)) {
      s"[$d] rejects a leading keyword regardless of case and after a leading (" in {
        ReadOnlySqlGuard.check("CoPy (SELECT 1) TO '/tmp/x'", d) shouldBe Left(keywordMessage("COPY"))
        ReadOnlySqlGuard.check("((grant all on t to u))", d) shouldBe Left(keywordMessage("GRANT"))
      }
      s"[$d] accepts an unreserved new keyword used as a column or after the first word" in {
        ReadOnlySqlGuard.check("SELECT copy, merge, grant_id FROM t", d) shouldBe Right(())
      }
    }
    "[postgresql] rejects ANALYZE (no result set)" in {
      ReadOnlySqlGuard.check("ANALYZE t", Pg) shouldBe Left(keywordMessage("ANALYZE"))
      ReadOnlySqlGuard.check("ANALYZE SELECT 1", Pg) shouldBe Left(keywordMessage("ANALYZE"))
    }
    "[mysql] keeps CHECK TABLE, CHECKSUM TABLE and CALL accepted" in {
      for (q <- Seq("CHECK TABLE t", "CHECKSUM TABLE t", "CALL p()")) ReadOnlySqlGuard.check(q, Mysql) shouldBe Right(())
    }
    for (d <- Seq(Pg, Mysql))
      s"[$d] keeps SHOW, EXPLAIN, VALUES, TABLE and WITH accepted" in {
        for (q <- Seq("SHOW TABLES", "EXPLAIN SELECT 1", "VALUES (1), (2)", "TABLE t", "WITH x AS (SELECT id FROM t) SELECT * FROM x"))
          ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
  }

  "ReadOnlySqlGuard INTO rule (D4) and its exemptions" should {
    for (d <- Seq(Pg, Mysql)) {
      s"[$d] rejects SELECT ... INTO with the curated message" in {
        ReadOnlySqlGuard.check("SELECT * INTO new_t FROM t", d) shouldBe Left(intoMessage)
        ReadOnlySqlGuard.check("SELECT name INTO t FROM a", d) shouldBe Left(intoMessage)
      }
    }
    evasion(Mysql, Seq("SELECT 1 INTO OUTFILE '/tmp/x'", "SELECT 1 INTO DUMPFILE '/tmp/x'", "SELECT 1 INTO @v"))
    evasion(Pg, Seq("WITH a AS (SELECT 1) MERGE INTO t USING a ON true WHEN MATCHED THEN DO NOTHING"))
    // (a) AS
    compat(Pg, Seq("SELECT 1 AS into"))
    // (b) qualifier dot
    compat(Pg, Seq(
      "SELECT (r).into FROM t", "SELECT t.into FROM t", "SELECT arr[1].into FROM a", "SELECT copy.into FROM t AS copy",
      "SELECT name.into FROM t AS name", "SELECT public.into.into FROM public.into", "SELECT t .into FROM t",
      "SELECT 1 /*! note */"
    ))
    compat(Mysql, Seq("SELECT t.into FROM t", "SELECT 1 AS into", "SELECT copy.into FROM t AS copy", "SELECT name.into FROM t AS name"))
    // (b) quoted-identifier qualifier
    compat(Pg, Seq("SELECT \"t\".into FROM (SELECT 1 AS into) AS \"t\""))
    compat(Mysql, Seq("SELECT `t`.into FROM t"))
    // (c) XMLELEMENT / XMLPI NAME
    compat(Pg, Seq("SELECT xmlelement(name into)", "SELECT xmlpi(name into)"))
    evasion(Pg, Seq("SELECT name INTO t9 FROM a", "SELECT xmlforest(name) INTO t FROM a", "SELECT foo(name into)"))
    "[postgresql] still rejects an INTO inside a literal-free query that merely follows an exempt one" in {
      ReadOnlySqlGuard.check("SELECT t.into INTO u FROM t", Pg) shouldBe Left(intoMessage)
      ReadOnlySqlGuard.check("SELECT 1 AS into INTO u", Pg) shouldBe Left(intoMessage)
    }
    "[postgresql] a keyword inside literals, identifiers and comments does not trigger the new checks" in {
      ReadOnlySqlGuard.check("SELECT \"copy\", 'grant into merge' AS s, t.into FROM t -- merge into", Pg) shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT \"into\" FROM t", Pg) shouldBe Right(())
    }
    "[mysql] a keyword inside literals, backtick identifiers and comments does not trigger the new checks" in {
      ReadOnlySqlGuard.check("SELECT `copy`, 'grant into merge' AS s, t.into FROM t # merge into", Mysql) shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT `into` FROM t -- into", Mysql) shouldBe Right(())
    }
  }

  "ReadOnlySqlGuard numeric literal tokenisation (both dialects, D2)" should {
    evasion(Pg, Seq(
      "SELECT 1. INTO t", "SELECT a, 2. INTO t FROM y", "SELECT 1into t", "SELECT 1.5into t FROM y", "SELECT 1e1into t",
      "SELECT x, 2into t FROM y", "SELECT 1_0. INTO t", "SELECT a, 1_000. INTO t FROM y", "SELECT 1_0.5 AS a, 2_0. INTO t",
      "SELECT 1e+1into t", "SELECT 1e-1into t", "SELECT .5into t", "SELECT 1.e3into t",
      "SELECT 1 .into t", "SELECT 2e.into t", "SELECT 1.x.into t", "SELECT 1e'\\'' , 2 INTO t -- '",
      "SELECT 1_0into t", "SELECT 1$a$, 2 INTO t -- $a$"
    ))
    evasion(Mysql, Seq(
      "SELECT 1. INTO OUTFILE '/tmp/x'", "SELECT 1e+1into t", "SELECT 1e-1into t", "SELECT 1e1into OUTFILE '/tmp/x'",
      "SELECT 1e1into @v", "SELECT 1e+1into @v", "SELECT 1.5into t", "SELECT 1.5e1into t", "SELECT .5 INTO @v",
      "SELECT 1 .into t", "SELECT 1.x.into t"
    ))
    compat(Mysql, Seq(
      "SELECT 1into FROM t", "SELECT t2.1e1into FROM t2", "SELECT 0x1F FROM t", "SELECT 1einto FROM t"
    ))
    compat(Pg, Seq("SELECT 1 AS x, 1_000 AS y, 1.5 AS z, 1e5 AS w, .5 AS v FROM t", "SELECT 1_0.5 AS a FROM t"))
    "[postgresql] 1_0. is a number (pg 16+) so the following INTO is a SELECT INTO" in {
      ReadOnlySqlGuard.check("SELECT 1_0. INTO t", Pg) shouldBe Left(intoMessage)
    }
  }

  "ReadOnlySqlGuard postgresql string and identifier boundaries (D2)" should {
    evasion(Pg, Seq(
      "SELECT e'\\'' AS a, 1 AS b INTO t -- '",
      "SELECT E'\\'' AS a, 1 AS b INTO t -- '",
      "SELECT name'\\' AS a, 1 INTO t4 -- '",
      "SELECT 1 AS x$a$, 2 INTO t2 FROM y -- $a$",
      "SELECT $1, 2 INTO t FROM y"
    ))
    compat(Pg, Seq(
      "SELECT e'\\'' AS a, ' INTO t' AS b",
      "SELECT $$ ; into $$ AS x, $tag$ skip-free ; INTO $tag$ AS y",
      "SELECT 'it''s INTO' AS a",
      "SELECT \"a\"\"b\" FROM t",
      "SELECT $1 FROM t WHERE a = $2",
      "SELECT U&'d\\0061t' AS x"
    ))
    "[postgresql] an E prefix preceded by an identifier char does not open an escape string" in {
      // name'\' is the identifier `name` followed by the standard literal '\' -- the INTO is real code.
      ReadOnlySqlGuard.check("SELECT name'\\' AS a, 1 INTO t4 -- '", Pg) shouldBe Left(intoMessage)
    }
    "[postgresql] an uppercase and lowercase E prefix both open an escape string" in {
      ReadOnlySqlGuard.check("SELECT E'\\'' , 'x INTO y' AS a", Pg) shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT e'\\'' , 'x INTO y' AS a", Pg) shouldBe Right(())
    }
    "[postgresql] an e directly after an identifier char is refused as unterminated, not read either way" in {
      ReadOnlySqlGuard.check("SELECT 1e'\\' , 2 INTO t -- '", Pg) shouldBe Left(unterminatedMessage)
    }
    "[postgresql] a dollar quote preceded by an identifier char does not open a quote" in {
      ReadOnlySqlGuard.check("SELECT 1 AS x$a$, 2 INTO t2 FROM y -- $a$", Pg) shouldBe Left(intoMessage)
    }
    "[postgresql] a dollar tag may not start with a digit ($1 is a parameter)" in {
      ReadOnlySqlGuard.check("SELECT $1$, 2 INTO t FROM y -- $1$", Pg).isLeft shouldBe true
    }
    "[postgresql] a standard literal does not take backslash escapes in the default mode" in {
      ReadOnlySqlGuard.check("SELECT 'a\\' AS a, 2 INTO t -- '", Pg) shouldBe Left(intoMessage)
    }
  }

  "ReadOnlySqlGuard mysql lexical rules (D2)" should {
    evasion(Mysql, Seq(
      "ANALYZE TABLE t", "ANALYZE LOCAL TABLE t", "ANALYZE NO_WRITE_TO_BINLOG TABLE t", "ANALYZE SELECT 1 INTO @v",
      "REASSIGN OWNED BY a TO b", "OPTIMIZE TABLE t", "REPAIR TABLE t"
    ))
    compat(Mysql, Seq(
      "ANALYZE SELECT * FROM t", "ANALYZE FORMAT=JSON SELECT a FROM t", "ANALYZE (SELECT 1)", "ANALYZE VALUES (1)",
      "ANALYZE WITH x AS (SELECT 1 AS a) SELECT a FROM x",
      "SELECT 'a\\' x INTO y' AS a FROM t", "SELECT `a``b` FROM t", "SELECT 'it''s' FROM t", "SELECT 1 # note INTO",
      "SELECT 1 -- note INTO", "SELECT 1 --x"
    ))
    "[mysql] --x (no whitespace after the dashes) is code, not a comment" in {
      ReadOnlySqlGuard.check("SELECT 1 --x INTO t", Mysql) shouldBe Left(intoMessage)
    }
    "[mysql] a double-quoted string takes backslash escapes by default (the INTO is inside the literal)" in {
      ReadOnlySqlGuard.check("SELECT \"a\\\" INTO t\" AS c", Mysql) shouldBe Right(())
    }
    "[mysql] a single-quoted string takes backslash escapes by default (the INTO is inside the literal)" in {
      ReadOnlySqlGuard.check("SELECT 'a\\' INTO t' AS c", Mysql) shouldBe Right(())
    }
    // user variables (task 3.3: the mysql user-variable token rule)
    evasion(Mysql, Seq(
      "SELECT @v. INTO OUTFILE '/tmp/x'", "SELECT a, @v. INTO OUTFILE '/tmp/x' FROM t", "SELECT 1, @a.b. INTO OUTFILE '/tmp/x'",
      "SELECT @v./* c */INTO OUTFILE '/tmp/x'", "SELECT @v.x. INTO OUTFILE '/tmp/x'",
      "SELECT 1 FROM t WHERE @v.$. INTO OUTFILE '/tmp/x'", "SELECT @vé. INTO OUTFILE '/tmp/x'"
    ))
    compat(Mysql, Seq("SELECT @a.b FROM t", "SELECT @@session.sql_mode", "SELECT @x := 1"))
    // optimizer hints are ordinary comments ending at the first */
    compat(Mysql, Seq(
      "SELECT /*+ don't */ 1", "SELECT /*+ it's a note */ a FROM t", "SELECT a /*+ owner's */ FROM t",
      "SELECT /*+ it's */ 'b */ INTO z' AS c FROM t /* ' */", "SELECT /*+ it's */ 'a */ ; b' AS c FROM t -- '"
    ))
  }

  "ReadOnlySqlGuard non-ASCII characters are identifier characters, never whitespace (final-gate CR1/CR2)" should {
    // MySQL/MariaDB apply my_isspace/my_iscntrl to the lead byte: after `--` only ASCII whitespace/control starts a comment.
    for (cp <- Seq("\u2003", "\u3000", "\u0085", "\u1680", "\u00A0")) {
      val label = f"U+${cp.codePointAt(0)}%04X"
      s"[mysql] rejects --$label hiding an INTO OUTFILE (mid-statement)" in {
        val q = s"SELECT 1 --$cp FROM (SELECT 0 AS `$cp`) t INTO OUTFILE '/x/o'"
        ReadOnlySqlGuard.check(q, Mysql) shouldBe Left(intoMessage)
      }
      s"[mysql] rejects --$label hiding an INTO OUTFILE (before FROM)" in {
        ReadOnlySqlGuard.check(s"SELECT 1 --$cp INTO OUTFILE '/x' FROM t", Mysql) shouldBe Left(intoMessage)
      }
      s"[mysql] still treats ASCII-whitespace -- as a comment after a $label char elsewhere" in {
        ReadOnlySqlGuard.check(s"SELECT 1 AS `$cp` -- INTO x", Mysql) shouldBe Right(())
      }
    }
    for (d <- Seq(Pg, Mysql))
      s"[$d] keeps accepting a non-ASCII character as part of an alias (old accepts AND new accepts)" in {
        val q = "SELECT (a)\u2003into FROM t"
        oldAccepts(q) shouldBe true
        ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
    "[postgresql] a non-ASCII space after -- is still a comment (pg -- is unconditional)" in {
      ReadOnlySqlGuard.check("SELECT 1 --\u2003 INTO t", Pg) shouldBe Right(())
    }
  }

  "ReadOnlySqlGuard checks the text the driver sends (UTF-8 round trip; lone surrogates become ?)" should {
    // pgjdbc encodes the query with String.getBytes(UTF_8), which writes an unpaired surrogate as `?` (a pg operator char), so
    // the server can read E'..' or a dollar quote the guard would otherwise see as part of a word. Not rejected as such: normalised.
    val payloads = for (sur <- Seq("\uD800", "\uDC00"); body <- Seq("E'a\\' ' INTO t_e -- '", "$a$ ' $a$ INTO t_d -- '"))
      yield s"SELECT '{}'::jsonb $sur$body"
    for (q <- payloads) {
      val shown = q.map(c => if (c >= 0xD800 && c <= 0xDFFF) f"<U+${c.toInt}%04X>" else c.toString).mkString
      s"[postgresql] rejects (default mode): $shown" in { ReadOnlySqlGuard.check(q, Pg) shouldBe Left(intoMessage) }
      for (scs <- Seq(true, false))
        s"[postgresql] rejects (session scs=$scs): $shown" in {
          ReadOnlySqlGuard.checkInSession(q, Pg, SessionModeReading.Known(PgSessionMode(scs))) shouldBe Left(intoMessage)
        }
    }
    "[mysql] also checks the normalised text (a lone surrogate is ? on the wire there too)" in {
      // raw text reads `t<D800>` as a qualifier word; the wire text `t?.into` has no qualifier before the dot
      val q = "SELECT t\uD800.into FROM t"
      ReadOnlySqlGuard.check(q, Mysql) shouldBe Left(intoMessage)
      ReadOnlySqlGuard.check(q.replace('\uD800', '?'), Mysql) shouldBe Left(intoMessage)
    }
    for (d <- Seq(Pg, Mysql); q <- Seq("SELECT a FROM t", "SELECT 1 AS \uD83D\uDE00 FROM t", "SELECT '\uD83D\uDE00' AS e"))
      s"[$d] keeps accepting a surrogate-free or valid-pair query unchanged: $q" in {
        oldAccepts(q) shouldBe true
        new String(q.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8) shouldBe q
        ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
  }

  "ReadOnlySqlGuard ASCII whitespace handling (pins on already-correct code)" should {
    for (d <- Seq(Pg, Mysql); (label, q, kw) <- Seq(
        ("tab", "\tGRANT ALL ON t TO u", "GRANT"), ("LF", "\nCOPY t TO '/tmp/x'", "COPY"), ("CRLF", "\r\nSET x = 1", "SET"),
        ("VT", "\u000BGRANT ALL ON t TO u", "GRANT"), ("FF", "\fGRANT ALL ON t TO u", "GRANT")
      ))
      s"[$d] rejects a leading $label before the keyword" in {
        ReadOnlySqlGuard.check(q, d) shouldBe Left(keywordMessage(kw))
      }
    for (d <- Seq(Pg, Mysql); q <- Seq("SELECT 1;\n", "SELECT\ta\r\nFROM t;\t", "SELECT t.\ninto FROM t", "SELECT\u000Ba\fFROM t"))
      s"[$d] keeps accepting ASCII whitespace (old accepts AND new accepts): ${q.replace("\n", "\\n").replace("\t", "\\t").replace("\r", "\\r")}" in {
        oldAccepts(q) shouldBe true
        ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
  }

  "ReadOnlySqlGuard keywords match ASCII-only (final-gate round 2 CR1/CR2)" should {
    // Unicode case folding maps U+017F (long s) to S and U+0131 (dotless i) to I; both servers match keywords ASCII-only, so
    // `a<U+017F>` is an identifier, not AS, and cannot exempt the INTO that follows it.
    for (d <- Seq(Pg, Mysql, "oracle"); q <- Seq(
        "SELECT 1 a\u017F INTO OUTFILE '/x'", "SELECT 1 a\u017F INTO t", "SELECT x a\u017F INTO OUTFILE '/x' FROM (SELECT 42 AS x) t"
      ))
      s"[$d] rejects a non-ASCII look-alike of AS before INTO: $q" in {
        ReadOnlySqlGuard.check(q, d) shouldBe Left(intoMessage)
      }
    for (d <- Seq(Pg, Mysql); q <- Seq("SELECT x \u0131nto FROM t", "SELECT \u0131nto FROM t"))
      s"[$d] keeps accepting a dotless-i identifier (old accepts AND new accepts): $q" in {
        oldAccepts(q) shouldBe true
        ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
    for (d <- Seq(Pg, Mysql); q <- Seq("SELECT \u00DF AS a FROM t", "\u017Fet x", "SELECT x \uFB01 FROM t"))
      s"[$d] never folds multi-character or look-alike expansions into keywords: $q" in {
        ReadOnlySqlGuard.check(q, d) shouldBe Right(())
      }
  }

  "ReadOnlySqlGuard mysql executable comments (OWNER-APPROVED back-compat DEVIATION, D2/D5)" should {
    val deviation = Seq("SELECT /*!40001 SQL_NO_CACHE */ * FROM t", "SELECT 1 /*!50000 AS x */", "SELECT '/*!'")
    rejectedWith(Mysql, execCommentMessage, deviation)
    // every /*! and /*M! evasion from the design rounds is refused up front
    rejectedWith(Mysql, execCommentMessage, Seq(
      "SELECT 1 /*!999999 AS */ INTO OUTFILE '/tmp/x'", "SELECT 2 /*M!999999 AS */ INTO OUTFILE '/tmp/x'",
      "SELECT 4 /*!999999 AS */ /*!50000 INTO OUTFILE '/tmp/x' */", "SELECT 6 /*!999999 t.*/ INTO OUTFILE '/tmp/x'",
      "SELECT 3 /*!999999 ' */ INTO OUTFILE '/tmp/x' -- '*/", "SELECT 1 /*M! AS */ INTO OUTFILE '/tmp/x'",
      "/*!999999 SELECT */ OPTIMIZE TABLE t", "SELECT /*!1. INTO OUTFILE '/tmp/x' */", "SELECT /*!1234e1into @v */",
      "SELECT 1 /*!100000into OUTFILE '/tmp/x' */", "SELECT 2 /*M!100000into OUTFILE '/tmp/x' */",
      "SELECT /*!500001. INTO OUTFILE '/tmp/x' */", "SELECT /*!500001e1into OUTFILE '/tmp/x' */",
      "/*!50000 OPTIMIZE TABLE t */"
    ))
    "an UNKNOWN dialect is refused the same way, after the old keyword check" in {
      ReadOnlySqlGuard.check("SELECT /*!40001 SQL_NO_CACHE */ * FROM t", "oracle") shouldBe Left(execCommentMessage)
      ReadOnlySqlGuard.check("SELECT /*!50000 DELETE */ 1", "oracle") shouldBe Left(oldMessage)
    }
    "[postgresql] a comment that starts with ! is an ordinary comment, even around an INTO-free query" in {
      ReadOnlySqlGuard.check("SELECT 1 /*! note */", Pg) shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT '/*!' AS x", Pg) shouldBe Right(())
    }
    "[mysql] /*+ ... */ and ordinary comments stay accepted" in {
      ReadOnlySqlGuard.check("SELECT /*+ MAX_EXECUTION_TIME(1000) */ 1", Mysql) shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT 1 /* ! not executable */", Mysql) shouldBe Right(())
    }
  }

  "ReadOnlySqlGuard unterminated input (D2 fail closed)" should {
    for (d <- Seq(Pg, Mysql)) {
      for (q <- Seq("SELECT 'abc", "SELECT \"abc", "SELECT 1 /* abc")) {
        s"[$d] rejects an unterminated token: $q" in { ReadOnlySqlGuard.check(q, d) shouldBe Left(unterminatedMessage) }
      }
    }
    "[mysql] rejects an unterminated backtick identifier" in {
      ReadOnlySqlGuard.check("SELECT `abc", Mysql) shouldBe Left(unterminatedMessage)
    }
    "[postgresql] rejects an unterminated dollar quote and unterminated nested comment" in {
      ReadOnlySqlGuard.check("SELECT $a$ abc", Pg) shouldBe Left(unterminatedMessage)
      ReadOnlySqlGuard.check("SELECT 1 /* /* */", Pg) shouldBe Left(unterminatedMessage)
    }
  }

  "ReadOnlySqlGuard messages and ordering (D5)" should {
    "never echo the query text in any rejection" in {
      val secret = "hunter2-pw-marker"
      val queries = Seq(
        s"SELECT '$secret'; SELECT 2", s"copy $secret", s"SELECT '$secret' INTO t", s"SELECT '$secret", s"SELECT '$secret' /*! x */"
      )
      for (d <- Seq(Pg, Mysql, "oracle"); q <- queries; msg <- ReadOnlySqlGuard.check(q, d).left.toOption)
        msg should not include secret
    }
    "an unknown dialect is checked under both dialects and rejected if either rejects" in {
      ReadOnlySqlGuard.check("SELECT 1", "oracle") shouldBe Right(())
      ReadOnlySqlGuard.check("SELECT 1; SELECT 2", "oracle") shouldBe Left(stackedMessage)
      // mysql lexing reads `# '` as a comment and sees the INTO; pg lexing reads a literal and does not
      val mysqlOnly = "SELECT 1 # '\n INTO t -- '"
      ReadOnlySqlGuard.check(mysqlOnly, Pg) shouldBe Right(())
      ReadOnlySqlGuard.check(mysqlOnly, Mysql) shouldBe Left(intoMessage)
      ReadOnlySqlGuard.check(mysqlOnly, "oracle") shouldBe Left(intoMessage)
      // and the other way round: a backslash-escaped quote is a literal end only under pg's standard strings
      val pgOnly = "SELECT 'a\\', 'b' INTO t -- '"
      ReadOnlySqlGuard.check(pgOnly, Pg) shouldBe Left(intoMessage)
      ReadOnlySqlGuard.check(pgOnly, Mysql) shouldBe Right(())
      ReadOnlySqlGuard.check(pgOnly, "oracle") shouldBe Left(intoMessage)
    }
    "message order: raw keyword check, then executable comment, then lexing, then stacked, leading keyword, INTO" in {
      ReadOnlySqlGuard.check("SELECT 'drop' /*! x */", Mysql) shouldBe Left(oldMessage)
      ReadOnlySqlGuard.check("grant x; SELECT 'a", Pg) shouldBe Left(unterminatedMessage)
      ReadOnlySqlGuard.check("grant x; SELECT 1 INTO t", Pg) shouldBe Left(stackedMessage)
      ReadOnlySqlGuard.check("grant x INTO t", Pg) shouldBe Left(keywordMessage("GRANT"))
    }
    "a CTE and basic selects are accepted in every dialect" in {
      for (d <- Seq(Pg, Mysql, "oracle")) {
        ReadOnlySqlGuard.check("WITH x AS (SELECT id FROM t) SELECT * FROM x", d) shouldBe Right(())
        ReadOnlySqlGuard.check("NOT VALID SQL AT ALL", d) shouldBe Right(())
        ReadOnlySqlGuard.check("", d) shouldBe Right(())
      }
    }
  }
}
